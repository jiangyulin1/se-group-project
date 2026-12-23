package io.github.jiangyulin1.dsonandr.core.safety

import kotlinx.serialization.json.*

data class CheckedRawCommand(val command: String? = null, val target: String? = null,
    val pathArgument: Int? = null, val tokens: List<String> = emptyList(),
    val toolName: String? = null, val arguments: JsonObject = JsonObject(emptyMap()))

/**
 * An arbitrary shell program cannot uphold target blacklists under the daemon's UID.
 * Accept explicit diagnostic forms and route mutations through their audited structured tools.
 * Operators, interpreters, redirects, substitutions and unknown command forms are not executed.
 */
object RawShellPolicy {
    fun check(command: String): CheckedRawCommand {
        require(command.toByteArray(Charsets.UTF_8).size <= 2048) { "命令超过 2048 字节上限" }
        val words = tokenize(command)
        require(words.isNotEmpty()) { "命令为空" }
        fun structured(name: String, args: JsonObjectBuilder.() -> Unit) =
            CheckedRawCommand(toolName = name, arguments = buildJsonObject(args))
        fun checked(pathIndex: Int? = null, target: String? = null): CheckedRawCommand {
            pathIndex?.let { ShellArguments.path(words[it]) }
            target?.let { require(!BlacklistPolicy().isTargetForbidden(it, true)) { "命令目标受保护" } }
            return CheckedRawCommand(words.joinToString(" ") { ShellArguments.quote(it) }, target,
                pathIndex, words)
        }
        when (words.first()) {
            "id" -> if (words.size == 1 || words == listOf("id", "-Z")) return checked()
            "getprop" -> if (words.size == 1 || words.size == 2 && Regex("[A-Za-z0-9_.-]+").matches(words[1])) return checked()
            "dumpsys" -> {
                if (words == listOf("dumpsys", "battery") || words == listOf("dumpsys", "activity", "top") ||
                    words == listOf("dumpsys", "window", "windows")) return checked()
                if (words.size == 3 && words[1] in setOf("package", "meminfo")) {
                    ShellArguments.identifier(words[2]); return checked(target = words[2])
                }
            }
            "ls", "cat", "stat", "du", "df" -> {
                val pathIndex = when {
                    words.size == 2 -> 1
                    words.size == 3 && words[0] == "ls" && words[1] in setOf("-l", "-a", "-la") -> 2
                    words.size == 3 && words[0] == "du" && words[1] == "-sk" -> 2
                    else -> null
                }
                if (pathIndex != null) return checked(pathIndex, words[pathIndex])
            }
            "pm" -> {
                if (words == listOf("pm", "list", "packages") || words.size == 4 &&
                    words.take(3) == listOf("pm", "list", "packages") && words[3] in setOf("-3", "-s")) return checked()
                if (words.size == 4 && words[1] in setOf("grant", "revoke")) return structured("app_perm_set") {
                    put("package_name", words[2]); put("permission", words[3]); put("grant", words[1] == "grant")
                }
                if (words.size == 3 && words[1] in setOf("enable", "disable-user")) return structured("app_toggle_enabled") {
                    put("package_name", words[2]); put("enabled", words[1] == "enable")
                }
                if (words.size in 3..5 && words[1] == "install" && words.drop(2).dropLast(1).all { it in setOf("-r", "-g") }) {
                    return structured("pkg_download_install") { put("apk_path", words.last()); put("auto_grant_perms", "-g" in words) }
                }
            }
            "cmd" -> {
                if (words.size == 6 && words.take(3) == listOf("cmd", "appops", "set")) return structured("app_op_set") {
                    put("package_name", words[3]); put("op", words[4]); put("mode", words[5])
                }
                if (words.size in 4..5 && words.take(3) == listOf("cmd", "appops", "get")) {
                    words.drop(3).forEach { ShellArguments.identifier(it) }
                    return checked(target = words[3])
                }
            }
            "rm" -> if (words.size == 3 && words[1] in setOf("-f", "-rf", "-r")) {
                return structured("file_delete") { put("path", words[2]) }
            }
        }
        error("该命令形式无法核验安全边界，请使用结构化工具或受支持的单条诊断命令")
    }

    private fun tokenize(command: String): List<String> {
        require(command.none { it == '\u0000' || it == '\n' || it == '\r' })
        val result = mutableListOf<String>()
        val word = StringBuilder()
        var quote: Char? = null
        var escaped = false
        var started = false
        for (char in command) {
            if (escaped) { word.append(char); escaped = false; started = true; continue }
            if (char == '\\' && quote != '\'') { escaped = true; started = true; continue }
            if (quote != null) {
                if (char == quote) quote = null else word.append(char)
                started = true
            } else when {
                char == '\'' || char == '"' -> { quote = char; started = true }
                char.isWhitespace() -> if (started) { result += word.toString(); word.clear(); started = false }
                char in ";|&<>`$(){}" -> error("命令包含不受支持的 shell 语法")
                else -> { word.append(char); started = true }
            }
        }
        require(quote == null && !escaped) { "命令引号未闭合" }
        if (started) result += word.toString()
        return result
    }
}
