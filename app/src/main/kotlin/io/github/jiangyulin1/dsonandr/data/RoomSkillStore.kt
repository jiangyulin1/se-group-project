package io.github.jiangyulin1.dsonandr.data

import androidx.room.withTransaction
import io.github.jiangyulin1.dsonandr.core.agent.SkillLoader
import io.github.jiangyulin1.dsonandr.core.model.SkillSpec
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

class RoomSkillStore(private val database: AppDatabase, private val loader: SkillLoader, private val knownTools: Set<String>) {
    private val changes=Mutex()
    private var initialized=false
    private val current=MutableStateFlow<List<SkillSpec>>(emptyList())
    val state=current.asStateFlow()

    suspend fun initialize() = changes.withLock {
        if (!initialized) {
            database.withTransaction {
                loader.all().filter { it.isBuiltin }.forEach { builtin ->
                    val saved=database.skillDao().getById(builtin.id)
                    require(saved == null || saved.isBuiltin) { "内置技能标识与自定义记录冲突" }
                    database.skillDao().upsert(builtin.copy(enabled=saved?.enabled ?: true).toEntity())
                }
            }
            refresh()
            initialized=true
        }
    }

    suspend fun setEnabled(id: String, enabled: Boolean) {
        initialize()
        changes.withLock {
            check(database.skillDao().setEnabled(id,enabled) == 1) { "技能不存在" }
            refresh()
        }
    }

    suspend fun importMarkdown(markdown: String) {
        require(markdown.toByteArray().size <= 131_072) { "技能文件超过 128 KiB" }
        require(markdown.trimStart().startsWith("---") && '\u0000' !in markdown) { "技能文件缺少元数据或包含无效文本" }
        val parsed=SkillLoader.parseMarkdown(markdown,isBuiltin=false)
        require(Regex("[a-z0-9][a-z0-9-]{0,63}").matches(parsed.id) && parsed.slashCmd.startsWith('/') && parsed.slashCmd.length <= 64)
        require(parsed.markdownBody.isNotBlank() && parsed.allowedTools.all { it in knownTools }) { "技能正文为空或包含未注册的工具" }
        initialize()
        changes.withLock {
            database.withTransaction {
                require(database.skillDao().getById(parsed.id)?.isBuiltin != true) { "不能覆盖内置技能，请使用新的 id" }
                require(database.skillDao().getAll().none { it.id != parsed.id && it.slashCmd == parsed.slashCmd }) { "斜杠命令已被其他技能使用" }
                database.skillDao().upsert(parsed.toEntity())
            }
            refresh()
        }
    }

    private suspend fun refresh() {
        val specs=database.skillDao().getAll().map { row -> SkillSpec(row.id,row.slashCmd,row.title,row.triggerSummary,row.markdownBody,
            Json.decodeFromString(row.allowedToolsJson),row.isBuiltin,row.enabled) }
        specs.forEach { loader.register(it) }
        current.value=specs
    }

    private fun SkillSpec.toEntity()=SkillEntity(id,slashCmd,title,triggerSummary,markdownBody,Json.encodeToString(allowedTools),isBuiltin,enabled)
}
