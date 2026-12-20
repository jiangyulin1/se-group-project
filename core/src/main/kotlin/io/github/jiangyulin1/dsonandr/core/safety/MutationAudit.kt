package io.github.jiangyulin1.dsonandr.core.safety

import io.github.jiangyulin1.dsonandr.core.channel.PrivilegedChannel
import io.github.jiangyulin1.dsonandr.core.model.AuditStatus
import io.github.jiangyulin1.dsonandr.core.model.ToolResult
import io.github.jiangyulin1.dsonandr.core.model.PathInspection
import io.github.jiangyulin1.dsonandr.core.model.contentDigest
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
    val expectedAfter: String? = null,
    val previousContentHash: String? = null,
)

data class PreparedMutation(
    val beforeStateJson: String,
    val rollbackActionJson: String? = null,
    val arguments: JsonObject,
    val preview: String? = null,
    val inspection: PathInspection? = null,
    val recursiveInspection: Boolean = false,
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
        if (toolName == "file_delete") {
            val state = channel.inspectPathJson(arg("path"), recursive = true)
            check(state.ok && state.exists) { "无法生成完整待删清单，请检查权限或缩小范围后重试" }
            return PreparedMutation(json.encodeToString(state), arguments = args, inspection = state, recursiveInspection = true,
                preview = "待删目标：${state.path}\n总字节数：${state.sizeBytes}\n清单：\n" +
                    state.entries.joinToString("\n") { "${it.path} (${it.kind}, ${it.sizeBytes} bytes)" })
        }
        val fileState = if (toolName == "file_patch_apply") channel.inspectPathJson(arg("path"), includeContent = true) else null
        val plan = when (toolName) {
            "app_op_set" -> {
                val target = identifier(arg("package_name"))
                val op = identifier(arg("op"))
                require(arg("mode") in setOf("allow", "ignore", "deny", "default"))
                RollbackPlan(toolName, target, op, readAppOp(target, op), expectedAfter = arg("mode"))
            }
            "app_perm_set" -> {
                val target = identifier(arg("package_name"))
                val permission = identifier(arg("permission"))
                require(args["grant"]?.jsonPrimitive?.booleanOrNull != null)
                RollbackPlan(toolName, target, permission, readPermission(target, permission),
                    expectedAfter = if (args["grant"]!!.jsonPrimitive.boolean) "granted" else "denied")
            }
            "app_toggle_enabled" -> {
                val target = identifier(arg("package_name"))
                require(args["enabled"]?.jsonPrimitive?.booleanOrNull != null)
                RollbackPlan(toolName, target, previous = readEnabled(target),
                    expectedAfter = if (args["enabled"]!!.jsonPrimitive.boolean) "1" else "3")
            }
            "file_patch_apply" -> {
                val target = arg("path")
                require(target.startsWith("/") && '\u0000' !in target)
                val state = requireNotNull(fileState)
                check(state.ok && !state.isDirectory && (!state.exists || state.content != null)) { "无法读取完整原文，已停止配置修改" }
                val newContent = arg("new_content")
                require(newContent.toByteArray().size <= 65_536) { "配置内容超过 64 KiB，请缩小修改范围" }
                // One backup per change; repeated edits must not overwrite older snapshots.
                RollbackPlan(toolName, target, previous = state.exists.toString(),
                    backupPath = target + ".bak_" + UUID.randomUUID().toString(),
                    expectedAfter = contentDigest(newContent.toByteArray()), previousContentHash = state.contentSha256)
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
            JsonObject(args + ("_backup_path" to JsonPrimitive(plan.backupPath)) +
                ("_expected_revision" to JsonPrimitive(requireNotNull(fileState).revision)))
        } else args
        return PreparedMutation(
            beforeStateJson = if (fileState != null) json.encodeToString(fileState) else json.encodeToString(plan),
            rollbackActionJson = json.encodeToString(plan),
            arguments = actualArgs,
            inspection = fileState,
            preview = fileState?.let { unifiedDiff(it.content.orEmpty(), arg("new_content")) },
        )
    }

    suspend fun unchanged(prepared: PreparedMutation): Boolean {
        prepared.inspection?.let {
            val current = channel.inspectPathJson(it.path, includeContent = !prepared.recursiveInspection, recursive = prepared.recursiveInspection)
            return current.ok && current.revision == it.revision
        }
        val plan = prepared.rollbackActionJson?.let { json.decodeFromString<RollbackPlan>(it) } ?: return true
        return observedValue(plan) == plan.previous
    }

    suspend fun matchesExpected(plan: RollbackPlan): Boolean = plan.expectedAfter?.let { observedValue(plan) == it } ?: false

    suspend fun matchesPrevious(plan: RollbackPlan): Boolean = if (plan.toolName == "file_patch_apply") {
        val state = channel.inspectPathJson(plan.target, includeContent = true)
        state.ok && if (plan.previous == "false") !state.exists else state.exists && state.contentSha256 == plan.previousContentHash
    } else observedValue(plan) == plan.previous

    private suspend fun observedValue(plan: RollbackPlan): String = when (plan.toolName) {
        "app_op_set" -> readAppOp(plan.target, plan.parameter)
        "app_perm_set" -> readPermission(plan.target, plan.parameter)
        "app_toggle_enabled" -> readEnabled(plan.target)
        "file_patch_apply" -> {
            val current = channel.inspectPathJson(plan.target, includeContent = true)
            check(current.ok)
            if (!current.exists) "absent" else requireNotNull(current.contentSha256)
        }
        else -> error("该操作无法校验当前状态")
    }

    private fun unifiedDiff(before: String, after: String): String {
        val old = before.split('\n'); val fresh = after.split('\n')
        var prefix = 0
        while (prefix < minOf(old.size, fresh.size) && old[prefix] == fresh[prefix]) prefix++
        var suffix = 0
        while (suffix < minOf(old.size, fresh.size) - prefix && old[old.lastIndex - suffix] == fresh[fresh.lastIndex - suffix]) suffix++
        if (before == after) return "文件内容没有变化"
        return buildString {
            appendLine("--- 当前设备原文"); appendLine("+++ 将要写入的内容")
            appendLine("@@ -${prefix + 1},${old.size - prefix - suffix} +${prefix + 1},${fresh.size - prefix - suffix} @@")
            old.subList(prefix, old.size - suffix).forEach { appendLine("-$it") }
            fresh.subList(prefix, fresh.size - suffix).forEach { appendLine("+$it") }
        }
    }

    suspend fun restore(plan: RollbackPlan): Boolean {
        if (plan.toolName == "file_patch_apply" && plan.previous == "true") {
            val backup = channel.inspectPathJson(requireNotNull(plan.backupPath), includeContent = true)
            if (!backup.ok || !backup.exists || plan.previousContentHash == null || backup.contentSha256 != plan.previousContentHash) return false
        }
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
            else -> matchesPrevious(plan)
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
    private val onMutationStart: suspend () -> Unit = {},
    private val onMutationEnd: suspend () -> Unit = {},
    private val policyProvider: suspend () -> BlacklistPolicy = { BlacklistPolicy() },
) {
    suspend fun rollback(snapshotId: String): ToolResult {
        val initial = store.getById(snapshotId)
            ?: return ToolResult(false, "ERR_ROLLBACK_MISSING", "审计记录不存在")
        return arbitrator.withPackageWriteLock(initial.targetEntity) {
            val record = store.getById(snapshotId)
                ?: return@withPackageWriteLock ToolResult(false, "ERR_ROLLBACK_MISSING", "审计记录不存在")
            if (record.status !in setOf(AuditStatus.APPLIED, AuditStatus.UNKNOWN) || record.rollbackActionJson == null) {
                return@withPackageWriteLock ToolResult(false, "ERR_ROLLBACK_UNAVAILABLE", "此记录没有可用的恢复快照")
            }
            try {
                val plan = Json.decodeFromString<RollbackPlan>(record.rollbackActionJson)
                check(plan.target == record.targetEntity && plan.toolName == record.toolName)
                check(!policyProvider().isTargetForbidden(plan.target, true))
                if (plan.target.startsWith('/')) {
                    val resolved = channel.resolvePathJson(plan.target)
                    check(resolved.ok && resolved.stdout == plan.target) { "目标路径指向已变化，无法自动恢复" }
                }
                val mutation = MutationAudit(channel)
                val alreadyRestored = mutation.matchesPrevious(plan)
                if (!alreadyRestored && !mutation.matchesExpected(plan)) {
                    return@withPackageWriteLock ToolResult(false, "ERR_ROLLBACK_CONFLICT", "当前状态已不同于该次变更结果，已停止恢复以保护后续修改")
                }
                val restored = if (alreadyRestored) true else {
                    onMutationStart()
                    try { mutation.restore(plan) }
                    finally { kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) { onMutationEnd() } }
                }
                if (!restored) {
                    return@withPackageWriteLock ToolResult(false, "ERR_ROLLBACK_FAILED", "恢复或校验失败，未标记为已回滚")
                }
                val previousOutcome = record.afterStateJson?.let { runCatching { Json.parseToJsonElement(it) }.getOrNull() }
                store.updateStatus(snapshotId, AuditStatus.ROLLED_BACK, buildJsonObject {
                    if (previousOutcome is JsonObject) previousOutcome.forEach { (key, value) -> put(key,value) }
                    else previousOutcome?.let { put("execution",it) }
                    put("rollbackVerified",true); put("rolledBackAt",System.currentTimeMillis()); put("alreadyRestored",alreadyRestored)
                }.toString())
                ToolResult(true, message = "已恢复并验证原始状态", snapshotId = snapshotId)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                ToolResult(false, "ERR_ROLLBACK_FAILED", e.message ?: "恢复失败")
            }
        }
    }
}
