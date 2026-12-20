package io.github.jiangyulin1.dsonandr.data

import androidx.room.withTransaction
import io.github.jiangyulin1.dsonandr.core.agent.SessionPersistence
import io.github.jiangyulin1.dsonandr.core.agent.StoredSession
import io.github.jiangyulin1.dsonandr.core.model.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** One ordered writer makes a session/message transaction indivisible and prevents late resurrection. */
class RoomSessionStore(private val database: AppDatabase) : SessionPersistence {
    private val writes = Mutex()
    private val deleted = mutableSetOf<String>()
    private val json = Json { ignoreUnknownKeys = true }

    override suspend fun restore(): List<StoredSession> = writes.withLock {
        database.withTransaction {
            database.sessionDao().getAll().map { row ->
                StoredSession(SessionSummary(row.id,row.title,SessionState.valueOf(row.state),
                    row.activeSubAgentCount,row.pendingApprovalId,row.updatedAt),
                    database.chatMessageDao().getForSession(row.id).map { message ->
                        ChatMessage(message.id,message.sessionId,ChatRole.valueOf(message.role),message.content,
                            json.decodeFromString(message.mentionsJson),json.decodeFromString(message.loadedSkillsJson),
                            json.decodeFromString(message.subAgentTracesJson),message.createdAt)
                    })
            }
        }
    }

    override suspend fun save(summary: SessionSummary, message: ChatMessage?) = writes.withLock {
        check(summary.sessionId !in deleted) { "会话已删除，拒绝迟到的记录写入" }
        require(message == null || message.sessionId == summary.sessionId)
        database.withTransaction {
            database.sessionDao().upsert(SessionEntity(summary.sessionId,summary.title,summary.state.name,
                summary.activeSubAgentCount,summary.pendingApprovalId,summary.updatedAt))
            message?.let {
                database.chatMessageDao().insert(ChatMessageEntity(it.id,it.sessionId,it.role.name,it.content,
                    json.encodeToString(it.mentions),json.encodeToString(it.loadedSkills),json.encodeToString(it.subAgentTraces),it.createdAt))
            }
            Unit
        }
    }

    override suspend fun delete(sessionId: String) = writes.withLock {
        deleted += sessionId
        try { database.withTransaction { database.sessionDao().deleteById(sessionId) } }
        catch (e: Exception) { deleted -= sessionId; throw e }
    }
}
