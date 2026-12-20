package io.github.jiangyulin1.dsonandr.core.tools

import io.github.jiangyulin1.dsonandr.core.channel.PrivilegedChannel
import io.github.jiangyulin1.dsonandr.core.model.RiskLevel
import io.github.jiangyulin1.dsonandr.core.model.ToolResult
import io.github.jiangyulin1.dsonandr.core.model.UiInputEvent
import io.github.jiangyulin1.dsonandr.core.safety.ShellArguments
import io.github.jiangyulin1.dsonandr.core.safety.RawShellPolicy
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

private fun JsonObject.str(key: String): String? = this[key]?.jsonPrimitive?.contentOrNull
private fun JsonObject.int(key: String): Int? = this[key]?.jsonPrimitive?.intOrNull

/**
 * 构建默认 5 大领域工具集（共 16 个结构化工具，与《05-接口与工具协议设计》契约对齐）。
 * 面向团队接口边界：先提供经由 PrivilegedChannel 透传的标准实现，后续底层工程师可细化命令参数解析与异常映射。
 */
object BuiltinToolCatalog {

    fun createDefaultRegistry(): ToolRegistry = ToolRegistry(
        listOf(
            // 1. 文件与存储工具族 (FileTool)
            fileListTool(),
            fileStatStorageTool(),
            fileReadTextTool(),
            filePatchApplyTool(),
            fileDeleteTool(),
            // 2. 应用权限与治理工具族 (AppPermTool)
            appPermInspectTool(),
            appPermSetTool(),
            appOpSetTool(),
            appToggleEnabledTool(),
            // 3. 调试诊断工具族 (DebugTool)
            debugReadLogcatTool(),
            debugTopActivityTool(),
            debugMeminfoTool(),
            // 4. 纯 Shizuku 模拟点击工具族 (UiActionTool)
            uiLaunchAppTool(),
            uiReadScreenTool(),
            uiTapTool(),
            uiInputTool(),
            uiGestureKeyTool(),
            // 5. 部署安装与兜底命令工具族 (PackageOpsTool)
            pkgDownloadInstallTool(),
            shizukuRawShellTool(),
        ),
    )

    private fun simpleObjSchema(
        required: List<String> = emptyList(),
        propsBuilder: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit,
    ): JsonObject = buildJsonObject {
        put("type", "object")
        putJsonObject("properties", propsBuilder)
        if (required.isNotEmpty()) {
            putJsonArray("required") { required.forEach { add(kotlinx.serialization.json.JsonPrimitive(it)) } }
        }
    }

    private fun propStr(desc: String) = buildJsonObject {
        put("type", "string")
        put("description", desc)
    }

    private fun propInt(desc: String) = buildJsonObject {
        put("type", "integer")
        put("description", desc)
    }

    private fun propBool(desc: String) = buildJsonObject {
        put("type", "boolean")
        put("description", desc)
    }

    private fun fileListTool() = object : AgentTool {
        override val name = "file_list"
        override val riskLevel = RiskLevel.LOW
        override val schema = ToolSchema(
            name = name,
            description = "列出指定目录条目与字节大小，支持 /sdcard/Android/data（禁止访问 /data/data）",
            parameters = simpleObjSchema(listOf("path")) {
                put("path", propStr("目标目录绝对路径"))
                put("sort_by", propStr("排序方式: name | size | time"))
                put("limit", propInt("返回条目上限"))
            },
        )
        override fun extractTargetEntity(args: JsonObject) = args.str("path")
        override suspend fun execute(args: JsonObject, channel: PrivilegedChannel): ToolResult {
            val path = args.str("path") ?: return ToolResult(false, "ERR_INVALID_ARGS", "缺少 path 参数")
            val sortBySize = args.str("sort_by") == "size"
            val limit = args.int("limit") ?: 100
            val res = channel.listDirectoryJson(path, maxEntries = limit, sortBySize = sortBySize)
            return ToolResult(res.ok, res.errorCode, res.stdout.ifBlank { res.stderr })
        }
    }

    private fun fileStatStorageTool() = object : AgentTool {
        override val name = "file_stat_storage"
        override val riskLevel = RiskLevel.LOW
        override val schema = ToolSchema(
            name = name,
            description = "统计指定目录下占用空间最大的前 N 个子目录或文件",
            parameters = simpleObjSchema(listOf("root_path")) {
                put("root_path", propStr("扫描根目录"))
                put("top_n", propInt("返回条数，默认 10"))
            },
        )
        override fun extractTargetEntity(args: JsonObject) = args.str("root_path")
        override suspend fun execute(args: JsonObject, channel: PrivilegedChannel): ToolResult {
            val root = args.str("root_path") ?: return ToolResult(false, "ERR_INVALID_ARGS", "缺少 root_path")
            val n = (args.int("top_n") ?: 10).coerceIn(1, 50)
            val res = channel.execCommandJson("du -sk ${ShellArguments.path(root)}/* 2>/dev/null | sort -rn | head -n $n")
            return ToolResult(res.ok, res.errorCode, res.stdout.ifBlank { res.stderr })
        }
    }

    private fun fileReadTextTool() = object : AgentTool {
        override val name = "file_read_text"
        override val riskLevel = RiskLevel.LOW
        override val schema = ToolSchema(
            name = name,
            description = "读取指定配置文件或文本文件内容（上限 64 KiB）",
            parameters = simpleObjSchema(listOf("path")) {
                put("path", propStr("文件绝对路径"))
                put("max_bytes", propInt("最大读取字节数"))
            },
        )
        override fun extractTargetEntity(args: JsonObject) = args.str("path")
        override suspend fun execute(args: JsonObject, channel: PrivilegedChannel): ToolResult {
            val path = args.str("path") ?: return ToolResult(false, "ERR_INVALID_ARGS", "缺少 path")
            val max = (args.int("max_bytes") ?: 65_536).coerceIn(128, 65_536)
            val res = channel.execCommandJson("head -c $max ${ShellArguments.path(path)}")
            return ToolResult(res.ok, res.errorCode, res.stdout.ifBlank { res.stderr })
        }
    }

    private fun filePatchApplyTool() = object : AgentTool {
        override val name = "file_patch_apply"
        override val riskLevel = RiskLevel.HIGH
        override val lockKind = ResourceLockKind.PACKAGE_WRITE
        override val schema = ToolSchema(
            name = name,
            description = "写回修改后的配置文件内容，执行前自动创建 .bak 备份并需 Diff 确认",
            parameters = simpleObjSchema(listOf("path", "new_content")) {
                put("path", propStr("目标文件路径"))
                put("new_content", propStr("修改后的完整文本内容"))
                put("diff_summary", propStr("变更差异摘要"))
            },
        )
        override fun extractTargetEntity(args: JsonObject) = args.str("path")
        override suspend fun execute(args: JsonObject, channel: PrivilegedChannel): ToolResult {
            val path = args.str("path") ?: return ToolResult(false, "ERR_INVALID_ARGS", "缺少 path")
            val content = args.str("new_content") ?: return ToolResult(false, "ERR_INVALID_ARGS", "缺少 new_content")
            val backupPath = args.str("_backup_path") ?: return ToolResult(false,"ERR_MISSING_PREVIEW","修改必须先经过真实差异预览")
            val revision = args.str("_expected_revision") ?: return ToolResult(false,"ERR_MISSING_PREVIEW","缺少预览版本")
            val res = channel.writeFileWithBackupCheckedJson(path, content, backupPath, revision)
            return ToolResult(res.ok, res.errorCode, res.stdout.ifBlank { res.stderr })
        }
    }

    private fun fileDeleteTool() = object : AgentTool {
        override val name = "file_delete"
        override val riskLevel = RiskLevel.HIGH
        override val lockKind = ResourceLockKind.PACKAGE_WRITE
        override val schema = ToolSchema(
            name = name,
            description = "删除指定缓存文件或目录；默认高危确认，始终核对实际目标与完整清单",
            parameters = simpleObjSchema(listOf("path")) {
                put("path", propStr("待删除路径"))
            },
        )
        override fun extractTargetEntity(args: JsonObject) = args.str("path")
        override suspend fun execute(args: JsonObject, channel: PrivilegedChannel): ToolResult {
            val path = args.str("path") ?: return ToolResult(false, "ERR_INVALID_ARGS", "缺少 path")
            val res = channel.execCommandJson("rm -rf -- ${ShellArguments.path(path)}")
            return ToolResult(res.ok, res.errorCode, res.stdout.ifBlank { "已删除 $path" })
        }
    }

    private fun appPermInspectTool() = object : AgentTool {
        override val name = "app_perm_inspect"
        override val riskLevel = RiskLevel.LOW
        override val schema = ToolSchema(
            name = name,
            description = "读取指定包名的运行时危险权限与 AppOps 隐私权限状态",
            parameters = simpleObjSchema(listOf("package_name")) {
                put("package_name", propStr("目标应用包名"))
            },
        )
        override fun extractTargetEntity(args: JsonObject) = args.str("package_name")
        override suspend fun execute(args: JsonObject, channel: PrivilegedChannel): ToolResult {
            val pkg = args.str("package_name") ?: return ToolResult(false, "ERR_INVALID_ARGS", "缺少 package_name")
            val safePkg = ShellArguments.identifier(pkg)
            val res = channel.execCommandJson("cmd appops get $safePkg && dumpsys package $safePkg | grep -E 'permission|granted=' | head -n 60")
            return ToolResult(res.ok, res.errorCode, res.stdout.ifBlank { res.stderr })
        }
    }

    private fun appPermSetTool() = object : AgentTool {
        override val name = "app_perm_set"
        override val riskLevel = RiskLevel.MEDIUM
        override val lockKind = ResourceLockKind.PACKAGE_WRITE
        override val schema = ToolSchema(
            name = name,
            description = "授予或撤销应用运行时权限（写入前采集快照支持回滚）",
            parameters = simpleObjSchema(listOf("package_name", "permission", "grant")) {
                put("package_name", propStr("目标包名"))
                put("permission", propStr("Android 权限常量，如 android.permission.CAMERA"))
                put("grant", propBool("true 为授予，false 为撤销"))
            },
        )
        override fun extractTargetEntity(args: JsonObject) = args.str("package_name")
        override suspend fun execute(args: JsonObject, channel: PrivilegedChannel): ToolResult {
            val pkg = args.str("package_name") ?: return ToolResult(false, "ERR_INVALID_ARGS", "缺少 package_name")
            val perm = args.str("permission") ?: return ToolResult(false, "ERR_INVALID_ARGS", "缺少 permission")
            val grant = args.str("grant") == "true"
            val verb = if (grant) "grant" else "revoke"
            val res = channel.execCommandJson("pm $verb ${ShellArguments.identifier(pkg)} ${ShellArguments.identifier(perm)}")
            return ToolResult(res.ok, res.errorCode, res.stdout.ifBlank { "pm $verb $pkg $perm 完成" })
        }
    }

    private fun appOpSetTool() = object : AgentTool {
        override val name = "app_op_set"
        override val riskLevel = RiskLevel.MEDIUM
        override val lockKind = ResourceLockKind.PACKAGE_WRITE
        override val schema = ToolSchema(
            name = name,
            description = "设置应用 AppOps 隐蔽权限模式（如 READ_CLIPBOARD、RUN_IN_BACKGROUND）",
            parameters = simpleObjSchema(listOf("package_name", "op", "mode")) {
                put("package_name", propStr("目标包名"))
                put("op", propStr("AppOps 操作名"))
                put("mode", propStr("allow | ignore | deny | default"))
            },
        )
        override fun extractTargetEntity(args: JsonObject) = args.str("package_name")
        override suspend fun execute(args: JsonObject, channel: PrivilegedChannel): ToolResult {
            val pkg = args.str("package_name") ?: return ToolResult(false, "ERR_INVALID_ARGS", "缺少 package_name")
            val op = args.str("op") ?: return ToolResult(false, "ERR_INVALID_ARGS", "缺少 op")
            val mode = args.str("mode") ?: return ToolResult(false, "ERR_INVALID_ARGS", "缺少 mode")
            require(mode in setOf("allow", "ignore", "deny", "default"))
            val res = channel.execCommandJson("cmd appops set ${ShellArguments.identifier(pkg)} ${ShellArguments.identifier(op)} ${ShellArguments.quote(mode)}")
            return ToolResult(res.ok, res.errorCode, res.stdout.ifBlank { "appops $pkg $op -> $mode 完成" })
        }
    }

    private fun appToggleEnabledTool() = object : AgentTool {
        override val name = "app_toggle_enabled"
        override val riskLevel = RiskLevel.MEDIUM
        override val lockKind = ResourceLockKind.PACKAGE_WRITE
        override val schema = ToolSchema(
            name = name,
            description = "冻结或解冻非系统核心应用",
            parameters = simpleObjSchema(listOf("package_name", "enabled")) {
                put("package_name", propStr("目标包名"))
                put("enabled", propBool("true 为启用，false 为停用"))
            },
        )
        override fun extractTargetEntity(args: JsonObject) = args.str("package_name")
        override suspend fun execute(args: JsonObject, channel: PrivilegedChannel): ToolResult {
            val pkg = args.str("package_name") ?: return ToolResult(false, "ERR_INVALID_ARGS", "缺少 package_name")
            val enabled = args.str("enabled") == "true"
            val verb = if (enabled) "enable" else "disable-user --user 0"
            val res = channel.execCommandJson("pm $verb ${ShellArguments.identifier(pkg)}")
            return ToolResult(res.ok, res.errorCode, res.stdout.ifBlank { "pm $verb $pkg 完成" })
        }
    }

    private fun debugReadLogcatTool() = object : AgentTool {
        override val name = "debug_read_logcat"
        override val riskLevel = RiskLevel.LOW
        override val schema = ToolSchema(
            name = name,
            description = "按包名和日志级别抓取最近 logcat 输出",
            parameters = simpleObjSchema {
                put("package_name", propStr("目标包名，可省略"))
                put("min_level", propStr("W | E | F"))
                put("lines", propInt("抓取行数，默认 80"))
            },
        )
        override fun extractTargetEntity(args: JsonObject) = args.str("package_name")
        override suspend fun execute(args: JsonObject, channel: PrivilegedChannel): ToolResult {
            val pkg = args.str("package_name")
            val lines = (args.int("lines") ?: 80).coerceIn(10, 300)
            val level = args.str("min_level") ?: "E"
            require(level in setOf("W", "E", "F")) { "无效日志级别" }
            pkg?.takeIf { it.isNotBlank() }?.let { ShellArguments.identifier(it) }
            val cmd = if (pkg.isNullOrBlank()) "logcat -d -t $lines *:$level"
            else "PID=\$(pidof -s $pkg); if [ -n \"\$PID\" ]; then logcat -d --pid=\$PID -t $lines *:$level; else logcat -d -t $lines *:$level | grep -F \"$pkg\"; fi"
            val res = channel.execCommandJson(cmd)
            return ToolResult(res.ok, res.errorCode, res.stdout.ifBlank { res.stderr })
        }
    }

    private fun debugTopActivityTool() = object : AgentTool {
        override val name = "debug_top_activity"
        override val riskLevel = RiskLevel.LOW
        override val schema = ToolSchema(
            name = name,
            description = "查询当前前台 Activity 组件名与焦点窗口",
            parameters = simpleObjSchema {},
        )
        override suspend fun execute(args: JsonObject, channel: PrivilegedChannel): ToolResult {
            val res = channel.execCommandJson("dumpsys activity top | grep -E 'ACTIVITY|mResumedActivity' | head -n 10")
            return ToolResult(res.ok, res.errorCode, res.stdout.ifBlank { res.stderr })
        }
    }

    private fun debugMeminfoTool() = object : AgentTool {
        override val name = "debug_meminfo"
        override val riskLevel = RiskLevel.LOW
        override val schema = ToolSchema(
            name = name,
            description = "查询目标应用内存占用详情",
            parameters = simpleObjSchema(listOf("package_name")) {
                put("package_name", propStr("目标应用包名"))
            },
        )
        override fun extractTargetEntity(args: JsonObject) = args.str("package_name")
        override suspend fun execute(args: JsonObject, channel: PrivilegedChannel): ToolResult {
            val pkg = args.str("package_name") ?: return ToolResult(false, "ERR_INVALID_ARGS", "缺少 package_name")
            val res = channel.execCommandJson("dumpsys meminfo ${ShellArguments.identifier(pkg)} | head -n 40")
            return ToolResult(res.ok, res.errorCode, res.stdout.ifBlank { res.stderr })
        }
    }

    private fun uiLaunchAppTool() = object : AgentTool {
        override val name = "ui_launch_app"
        override val riskLevel = RiskLevel.LOW
        override val lockKind = ResourceLockKind.UI_SCREEN
        override val schema = ToolSchema(
            name = name,
            description = "通过 Shizuku 启动指定应用主界面",
            parameters = simpleObjSchema(listOf("package_name")) {
                put("package_name", propStr("目标应用包名"))
            },
        )
        override fun extractTargetEntity(args: JsonObject) = args.str("package_name")
        override suspend fun execute(args: JsonObject, channel: PrivilegedChannel): ToolResult {
            val pkg = args.str("package_name") ?: return ToolResult(false, "ERR_INVALID_ARGS", "缺少 package_name")
            val res = channel.execCommandJson("monkey -p ${ShellArguments.identifier(pkg)} -c android.intent.category.LAUNCHER 1")
            return ToolResult(res.ok, res.errorCode, res.stdout.ifBlank { "已拉起 $pkg" })
        }
    }

    private fun uiReadScreenTool() = object : AgentTool {
        override val name = "ui_read_screen"
        override val riskLevel = RiskLevel.LOW
        override val lockKind = ResourceLockKind.UI_SCREEN
        override val schema = ToolSchema(
            name = name,
            description = "纯 Shizuku 读取当前屏幕编号控件树（自动脱敏密码字段）",
            parameters = simpleObjSchema {
                put("include_preview", propBool("是否附带截图预览"))
            },
        )
        override suspend fun execute(args: JsonObject, channel: PrivilegedChannel): ToolResult {
            val includePreview = args.str("include_preview") == "true"
            val tree = channel.dumpUiTreeJson(includePreview)
            if (!tree.ok) return ToolResult(false, tree.errorCode ?: "ERR_UI_DUMP_FAILED", "读屏失败")
            val rendered = buildString {
                appendLine("package=${tree.packageName} activity=${tree.activityName} sensitive=${tree.isSensitiveScreen}")
                tree.nodes.forEach { n ->
                    val safeText = if (n.isPassword) "••••" else n.text
                    appendLine("[${n.id}] ${n.role} \"$safeText\" (${n.centerX},${n.centerY}) clickable=${n.clickable} editable=${n.editable}")
                }
            }
            return ToolResult(true, message = rendered.trim())
        }
    }

    private fun uiTapTool() = object : AgentTool {
        override val name = "ui_tap"
        override val riskLevel = RiskLevel.LOW
        override val lockKind = ResourceLockKind.UI_SCREEN
        override val schema = ToolSchema(
            name = name,
            description = "按坐标注入模拟点击事件（需要 HyperOS 开启 USB调试-安全设置）",
            parameters = simpleObjSchema(listOf("x", "y")) {
                put("x", propInt("点击横坐标 X"))
                put("y", propInt("点击纵坐标 Y"))
            },
        )
        override suspend fun execute(args: JsonObject, channel: PrivilegedChannel): ToolResult {
            val x = args.int("x") ?: return ToolResult(false, "ERR_INVALID_ARGS", "缺少 x")
            val y = args.int("y") ?: return ToolResult(false, "ERR_INVALID_ARGS", "缺少 y")
            val ok = channel.injectInput(UiInputEvent.Tap(x, y))
            return if (ok) ToolResult(true, message = "已点击 ($x, $y)")
            else ToolResult(false, "ERR_SHIZUKU_INJECT_DENIED", "点击注入被拒绝，请检查安全调试开关")
        }
    }

    private fun uiInputTool() = object : AgentTool {
        override val name = "ui_input"
        override val riskLevel = RiskLevel.LOW
        override val lockKind = ResourceLockKind.UI_SCREEN
        override val schema = ToolSchema(
            name = name,
            description = "向当前焦点输入文本（密码/验证码界面禁止调用）",
            parameters = simpleObjSchema(listOf("text")) {
                put("text", propStr("输入文本内容"))
            },
        )
        override suspend fun execute(args: JsonObject, channel: PrivilegedChannel): ToolResult {
            val text = args.str("text") ?: return ToolResult(false, "ERR_INVALID_ARGS", "缺少 text")
            val ok = channel.injectInput(UiInputEvent.TextViaClipboard(text))
            return if (ok) ToolResult(true, message = "已注入文本 (${text.length} 字符)")
            else ToolResult(false, "ERR_SHIZUKU_INJECT_DENIED", "文本注入失败")
        }
    }

    private fun uiGestureKeyTool() = object : AgentTool {
        override val name = "ui_gesture_key"
        override val riskLevel = RiskLevel.LOW
        override val lockKind = ResourceLockKind.UI_SCREEN
        override val schema = ToolSchema(
            name = name,
            description = "执行屏幕滑动或系统返回/主页按键",
            parameters = simpleObjSchema(listOf("action")) {
                put("action", propStr("swipe_up | swipe_down | back | home"))
            },
        )
        override suspend fun execute(args: JsonObject, channel: PrivilegedChannel): ToolResult {
            val action = args.str("action") ?: return ToolResult(false, "ERR_INVALID_ARGS", "缺少 action")
            val ok = when (action) {
                "swipe_up" -> channel.injectInput(UiInputEvent.Swipe(540, 1700, 540, 600))
                "swipe_down" -> channel.injectInput(UiInputEvent.Swipe(540, 600, 540, 1700))
                "back" -> channel.injectInput(UiInputEvent.Key(4))
                "home" -> channel.injectInput(UiInputEvent.Key(3))
                else -> return ToolResult(false, "ERR_INVALID_ARGS", "不支持的 action: $action")
            }
            return if (ok) ToolResult(true, message = "已执行 $action")
            else ToolResult(false, "ERR_SHIZUKU_INJECT_DENIED", "手势/按键注入被拒绝")
        }
    }

    private fun pkgDownloadInstallTool() = object : AgentTool {
        override val name = "pkg_download_install"
        override val riskLevel = RiskLevel.HIGH
        override val lockKind = ResourceLockKind.PACKAGE_WRITE
        override val schema = ToolSchema(
            name = name,
            description = "安装本地或已下载的 APK 安装包，并在安装后检查权限状态",
            parameters = simpleObjSchema(listOf("apk_path")) {
                put("apk_path", propStr("APK 本地路径"))
                put("auto_grant_perms", propBool("是否在安装时授予运行时权限"))
            },
        )
        override fun extractTargetEntity(args: JsonObject) = args.str("apk_path")
        override suspend fun execute(args: JsonObject, channel: PrivilegedChannel): ToolResult {
            val path = args.str("apk_path") ?: return ToolResult(false, "ERR_INVALID_ARGS", "缺少 apk_path")
            val grant = args.str("auto_grant_perms") == "true"
            val res = channel.installApkJson(path, grant)
            return ToolResult(res.ok, res.errorCode, res.stdout.ifBlank { res.stderr })
        }
    }

    private fun shizukuRawShellTool() = object : AgentTool {
        override val name = "shizuku_raw_shell"
        override val riskLevel = RiskLevel.HIGH
        override val schema = ToolSchema(
            name = name,
            description = "校验后执行单条诊断命令；常见写命令转入结构化工具审批。不支持解释器、组合命令或重定向，UTF-8 <= 2048 字节，始终逐条确认",
            parameters = simpleObjSchema(listOf("command")) {
                put("command", propStr("Android sh 命令"))
                put("timeout_ms", propInt("超时毫秒，100-60000"))
            },
        )
        override fun extractTargetEntity(args: JsonObject) = args.str("command")
        override suspend fun execute(args: JsonObject, channel: PrivilegedChannel): ToolResult {
            val cmd = args.str("command") ?: return ToolResult(false, "ERR_INVALID_ARGS", "缺少 command")
            if (cmd.toByteArray(Charsets.UTF_8).size > 2048) {
                return ToolResult(false, "ERR_INVALID_ARGS", "命令超过 2048 字节上限")
            }
            val timeout = (args.int("timeout_ms") ?: 30_000).toLong().coerceIn(100L, 60_000L)
            val checked = runCatching { RawShellPolicy.check(cmd) }.getOrElse {
                return ToolResult(false, "ERR_RAW_COMMAND_POLICY", it.message ?: "命令不符合安全策略")
            }
            if (checked.toolName != null) return ToolResult(false, "ERR_RAW_COMMAND_POLICY", "写命令必须经过工具网关的结构化审批")
            val res = channel.execCommandJson(requireNotNull(checked.command), timeoutMs = timeout)
            return ToolResult(res.ok, res.errorCode, res.stdout.ifBlank { res.stderr })
        }
    }
}
