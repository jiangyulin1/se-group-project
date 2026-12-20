package io.github.jiangyulin1.dsonandr.core.safety

/** Quote data as exactly one POSIX shell argument. Never quote an entire command as data. */
object ShellArguments {
    fun quote(value: String): String {
        require('\u0000' !in value) { "参数包含空字符" }
        return "'" + value.replace("'", "'\\''") + "'"
    }

    fun identifier(value: String): String {
        require(Regex("[A-Za-z0-9_.:]+").matches(value)) { "无效的包名或权限标识" }
        return quote(value)
    }

    fun path(value: String): String {
        require(value.startsWith('/') && '\u0000' !in value && '\n' !in value && '\r' !in value) { "需要有效的绝对路径" }
        require(!BlacklistPolicy().isTargetForbidden(value, true)) { "目标路径受保护" }
        return quote(value)
    }
}
