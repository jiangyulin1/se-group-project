package io.github.jiangyulin1.dsonandr.core.safety

import io.github.jiangyulin1.dsonandr.core.channel.PrivilegedChannel
import io.github.jiangyulin1.dsonandr.core.model.AuditStatus
import io.github.jiangyulin1.dsonandr.core.model.ToolResult
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*
import java.util.UUID

@Serializable
data class RollbackPlan(
    val toolName: String,
    val target: String,
    val parameter: String = "",
    val previous: String,
    val backupPath: String? = null,
)

data class PreparedMutation(
    val beforeStateJson: String,
    val rollbackActionJson: String? = null,
    val arguments: JsonObject,
)

/** Collect state inside the same resource lock used for execution and recovery. */
class MutationAudit(private val channel: PrivilegedChannel) {
    private val json = Json

    suspend fun prepare(toolName: String, args: JsonObject): PreparedMutation {
        fun arg(name: String): String = requireNotNull(args[name]?.jsonPrimitive?.contentOrNull) { "缺少 $name" }
        fun identifier(value: String): String {
            require(Regex("[A-Za-z0-9_.:]+").matches(value)) { "无效的包名或权限标识" }
            return value
        }
        val plan = when (toolName) {
            "app_op_set" -> {
                val target = identifier(arg("package_name"))
                val op = identifier(arg("op"))
                require(arg("mode") in setOf("allow", "ignore", "deny", "default"))
                RollbackPlan(toolName, target, op, readAppOp(target, op))
            }
            "app_perm_set" -> {
                val target = identifier(arg("package_name"))
                val permission = identifier(arg("permission"))
                require(args["grant"]?.jsonPrimitive?.booleanOrNull != null)
                RollbackPlan(toolName, target, permission, readPermission(target, permission))
            }
            "app_toggle_enabled" -> {
                val target = identifier(arg("package_name"))
                require(args["enabled"]?.jsonPrimitive?.booleanOrNull != null)
                RollbackPlan(toolName, target, previous = readEnabled(target))
            }
            "file_patch_apply" -> {
                val target = arg("path")
                require(target.startsWith("/") && '\u0000' !in target)
                val existed = fileExists(target)
                // One backup per change; repeated edits must not overwrite older snapshots.
                RollbackPlan(toolName, target, previous = existed.toString(),
                    backupPath = target + ".bak_" + UUID.randomUUID().toString())
            }
            else -> return PreparedMutation(
                buildJsonObject {
                    put("toolName", toolName)
                    put("recoverable", false)
                    put("reason", "该操作未提供可验证的逆向恢复方式")
                }.toString(),
                arguments = args,
            )
        }
        val actualArgs = if (toolName == "file_patch_apply") {
            JsonObject(args + ("_backup_path" to JsonPrimitive(plan.backupPath)))
        } else args
        return PreparedMutation(
            beforeStateJson = json.encodeToString(plan),
            rollbackActionJson = json.encodeToString(plan),
            arguments = actualArgs,
        )
    }

    suspend fun restore(plan: RollbackPlan): Boolean {
        val target = quote(plan.target)
        val parameter = quote(plan.parameter)
        val command = when (plan.toolName) {
            "app_op_set" -> {
                require(plan.previous in setOf("allow", "ignore", "deny", "default", "foreground"))
                "cmd appops set $target $parameter " + quote(plan.previous)
            }
            "app_perm_set" -> {
                require(plan.previous in setOf("granted", "denied"))
                "pm " + (if (plan.previous == "granted") "grant" else "revoke") + " $target $parameter"
            }
            "app_toggle_enabled" -> {
                val verb = mapOf("0" to "default-state", "1" to "enable", "2" to "disable",
                    "3" to "disable-user", "4" to "disable-until-used")[plan.previous]
                requireNotNull(verb) { "未知启用状态" }
                "pm $verb --user 0 $target"
            }
            "file_patch_apply" -> {
                require(plan.previous in setOf("true", "false"))
                if (plan.previous == "true") {
                    val backup = quote(requireNotNull(plan.backupPath))
                    // Missing backup is an error. Verify bytes before declaring recovery complete.
                    "test -f $backup && cp $backup $target && cmp -s $backup $target"
                } else {
                    "rm -f $target && test ! -e $target"
                }
            }
            else -> error("不支持该操作回滚")
        }
        val result = channel.execCommandJson(command)
        if (!result.ok) return false
        return when (plan.toolName) {
            "app_op_set" -> readAppOp(plan.target, plan.parameter) == plan.previous
            "app_perm_set" -> readPermission(plan.target, plan.parameter) == plan.previous
            "app_toggle_enabled" -> readEnabled(plan.target) == plan.previous
            else -> true // file commands above include existence/byte verification
        }
    }

    private suspend fun readAppOp(target: String, op: String): String {
        val result = channel.execCommandJson("cmd appops get " + quote(target) + " " + quote(op))
        check(result.ok) { "无法采集 AppOps 原始状态" }
        if (result.stdout.trim() == "No operations.") return "default"
        return Regex(Regex.escape(op) + ":\\s*(allow|ignore|deny|default|foreground)\\b")
            .find(result.stdout)?.groupValues?.get(1) ?: error("无法解析 AppOps 原始状态")
    }

    private suspend fun readPermission(target: String, permission: String): String {
        val result = channel.execCommandJson("cmd package check-permission " +
            quote(permission) + " " + quote(target) + " 0")
        check(!result.timedOut && result.stdout.trim() in setOf("granted", "denied")) {
            "无法采集权限原始状态"
        }
        return result.stdout.trim()
    }

    private suspend fun readEnabled(target: String): String {
        val result = channel.execCommandJson("dumpsys package " + quote(target))
        check(result.ok) { "无法采集应用启用状态" }
        return Regex("User 0:[^\\n]*\\benabled=([0-4])\\b")
            .find(result.stdout)?.groupValues?.get(1) ?: error("无法解析应用启用状态")
    }

    private suspend fun fileExists(target: String): Boolean {
        val path = quote(target)
        val result = channel.execCommandJson(
            "if [ -f $path ]; then printf exists; elif [ ! -e $path ]; then printf absent; else exit 1; fi")
        check(result.ok && result.stdout in setOf("exists", "absent")) { "无法采集目标文件状态" }
        return result.stdout == "exists"
    }

    private fun quote(value: String): String {
        require('\u0000' !in value)
        return "'" + value.replace("'", "'\\''") + "'"
    }
}

/** Restore only an applied, recoverable record and mark success after verification. */
class AuditRecoveryService(
    private val store: AuditSnapshotStore,
    private val channel: PrivilegedChannel,
    private val arbitrator: DeviceResourceArbitrator,
) {
    suspend fun rollback(snapshotId: String): ToolResult {
        val initial = store.getById(snapshotId)
            ?: return ToolResult(false, "ERR_ROLLBACK_MISSING", "审计记录不存在")
        return arbitrator.withPackageWriteLock(initial.targetEntity) {
            val record = store.getById(snapshotId)
                ?: return@withPackageWriteLock ToolResult(false, "ERR_ROLLBACK_MISSING", "审计记录不存在")
            if (record.status != AuditStatus.APPLIED || record.rollbackActionJson == null) {
                return@withPackageWriteLock ToolResult(false, "ERR_ROLLBACK_UNAVAILABLE", "此记录没有可用的恢复快照")
            }
            try {
                val plan = Json.decodeFromString<RollbackPlan>(record.rollbackActionJson)
                check(plan.target == record.targetEntity && plan.toolName == record.toolName)
                check(!BlacklistPolicy().isTargetForbidden(plan.target, true))
                if (!MutationAudit(channel).restore(plan)) {
                    return@withPackageWriteLock ToolResult(false, "ERR_ROLLBACK_FAILED", "恢复或校验失败，未标记为已回滚")
                }
                store.updateStatus(snapshotId, AuditStatus.ROLLED_BACK)
                ToolResult(true, message = "已恢复并验证原始状态", snapshotId = snapshotId)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                ToolResult(false, "ERR_ROLLBACK_FAILED", e.message ?: "恢复失败")
            }
        }
    }
}
