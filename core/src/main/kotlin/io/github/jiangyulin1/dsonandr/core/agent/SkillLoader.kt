package io.github.jiangyulin1.dsonandr.core.agent

import io.github.jiangyulin1.dsonandr.core.model.MentionEntity
import io.github.jiangyulin1.dsonandr.core.model.SkillSpec

/**
 * 解析并路由 `SKILL.md` 模块化技能规范。
 * 支持前置 YAML 风格元数据头解析，以及基于 `/` 斜杠命令和自然语言意图的渐进式按需路由。
 */
class SkillLoader(initialSkills: List<SkillSpec> = emptyList()) {
    private val skills = java.util.concurrent.ConcurrentHashMap<String, SkillSpec>()

    init {
        initialSkills.forEach { register(it) }
    }

    fun register(spec: SkillSpec) {
        skills[spec.id] = spec
    }

    fun registerMarkdown(rawMarkdown: String, isBuiltin: Boolean = true): SkillSpec {
        val parsed = parseMarkdown(rawMarkdown, isBuiltin)
        register(parsed)
        return parsed
    }

    fun all(): List<SkillSpec> = skills.values.sortedBy { it.id }

    fun allEnabled(): List<SkillSpec> = all().filter { it.enabled }

    fun getById(id: String): SkillSpec? = skills[id]?.takeIf { it.enabled }

    fun findBySlashCommand(slashCmd: String?): SkillSpec? {
        if (slashCmd.isNullOrBlank()) return null
        val norm = slashCmd.trim().let { if (it.startsWith("/")) it else "/$it" }
        return allEnabled().firstOrNull { it.slashCmd.equals(norm, ignoreCase = true) || it.id.equals(slashCmd.trim(), ignoreCase = true) }
    }

    /**
     * 依据用户输入意图与 `@` 实体类型按需筛选待注入正文的 Skill 列表。
     */
    fun matchSkills(userText: String, mentions: List<MentionEntity>, explicitSlashCmd: String?): List<SkillSpec> {
        val matched = linkedSetOf<SkillSpec>()
        findBySlashCommand(explicitSlashCmd)?.let { matched.add(it) }

        val lower = userText.lowercase()
        allEnabled().forEach { skill ->
            val hitById = skill.id in matched.map { it.id }
            if (hitById) return@forEach
            val keywordHit = when (skill.id) {
                "perm-audit" -> listOf("权限", "appops", "剪贴板", "自启", "冻结", "permission").any { it in lower }
                "storage-clean" -> listOf("存储", "缓存", "清理", "大文件", "android/data", "目录", "文件夹").any { it in lower }
                "log-debug" -> listOf("logcat", "日志", "闪退", "崩溃", "报错", "activity", "点击", "打开").any { it in lower }
                "pkg-deploy-patch" -> listOf("安装", "apk", "下载", "配置", "修改", "diff", "写回").any { it in lower }
                else -> skill.triggerSummary.lowercase().split(" ", "、", "，").any { it.length >= 2 && it in lower }
            }
            if (keywordHit) matched.add(skill)
        }

        if (matched.isEmpty()) {
            if (mentions.any { it is MentionEntity.PathMention }) {
                getById("storage-clean")?.let { matched.add(it) }
            }
            if (mentions.any { it is MentionEntity.AppMention }) {
                getById("perm-audit")?.let { matched.add(it) }
            }
        }
        return matched.toList()
    }

    companion object {
        fun parseMarkdown(raw: String, isBuiltin: Boolean = true): SkillSpec {
            val lines = raw.lines()
            val meta = mutableMapOf<String, String>()
            var bodyStart = 0
            if (lines.firstOrNull()?.trim() == "---") {
                for (i in 1 until lines.size) {
                    val line = lines[i].trim()
                    if (line == "---") {
                        bodyStart = i + 1
                        break
                    }
                    val idx = line.indexOf(':')
                    if (idx > 0) {
                        val k = line.substring(0, idx).trim()
                        val v = line.substring(idx + 1).trim()
                        meta[k] = v
                    }
                }
            }
            val body = lines.drop(bodyStart).joinToString("\n").trim()
            val tools = meta["tools"]
                ?.split(',')
                ?.map { it.trim() }
                ?.filter { it.isNotEmpty() }
                ?.toSet()
                ?: emptySet()

            return SkillSpec(
                id = meta["id"] ?: "custom-skill",
                slashCmd = meta["slash"] ?: "/${meta["id"] ?: "skill"}",
                title = meta["title"] ?: meta["id"] ?: "Custom Skill",
                triggerSummary = meta["trigger"] ?: "通用设备系统辅助技能",
                markdownBody = body,
                allowedTools = tools,
                isBuiltin = isBuiltin,
                enabled = true,
            )
        }
    }
}
