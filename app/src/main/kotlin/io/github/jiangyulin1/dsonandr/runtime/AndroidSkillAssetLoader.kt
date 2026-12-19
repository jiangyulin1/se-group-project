package io.github.jiangyulin1.dsonandr.runtime

import android.content.Context
import io.github.jiangyulin1.dsonandr.core.agent.SkillLoader
import io.github.jiangyulin1.dsonandr.core.model.SkillSpec

/** 从 APK assets/skills 目录加载全部内置 SKILL.md 模块化技能包。 */
object AndroidSkillAssetLoader {
    private const val SKILLS_DIR = "skills"

    fun loadBuiltinSkills(context: Context, loader: SkillLoader): List<SkillSpec> {
        val loaded = mutableListOf<SkillSpec>()
        val assetManager = context.assets
        val files = runCatching { assetManager.list(SKILLS_DIR).orEmpty() }.getOrDefault(emptyArray())
        files.filter { it.endsWith(".md") }.sorted().forEach { name ->
            runCatching {
                val raw = assetManager.open("$SKILLS_DIR/$name").bufferedReader(Charsets.UTF_8).use { it.readText() }
                loaded.add(loader.registerMarkdown(raw, isBuiltin = true))
            }
        }
        return loaded
    }
}
