package io.github.jiangyulin1.dsonandr.core.agent

import io.github.jiangyulin1.dsonandr.core.model.ChatMessage
import io.github.jiangyulin1.dsonandr.core.model.SessionSummary

data class StoredSession(val summary: SessionSummary, val messages: List<ChatMessage>)

/** The runtime, rather than a screen event collector, owns durable conversation state. */
interface SessionPersistence {
    suspend fun restore(): List<StoredSession>
    suspend fun save(summary: SessionSummary, message: ChatMessage? = null)
    suspend fun delete(sessionId: String)
}

object NoSessionPersistence : SessionPersistence {
    override suspend fun restore() = emptyList<StoredSession>()
    override suspend fun save(summary: SessionSummary, message: ChatMessage?) = Unit
    override suspend fun delete(sessionId: String) = Unit
}
