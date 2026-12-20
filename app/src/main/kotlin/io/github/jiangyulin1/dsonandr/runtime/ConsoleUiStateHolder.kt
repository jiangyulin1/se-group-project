package io.github.jiangyulin1.dsonandr.runtime

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.jiangyulin1.dsonandr.core.agent.AgentRuntimeCoordinator
import io.github.jiangyulin1.dsonandr.core.model.AgentEvent
import io.github.jiangyulin1.dsonandr.core.model.GateDecision
import io.github.jiangyulin1.dsonandr.core.model.MentionEntity
import io.github.jiangyulin1.dsonandr.core.model.SessionState
import io.github.jiangyulin1.dsonandr.core.model.SubAgentTrace
import io.github.jiangyulin1.dsonandr.data.ChatMessageEntity
import io.github.jiangyulin1.dsonandr.data.RoomPersistenceModule
import io.github.jiangyulin1.dsonandr.data.SessionEntity
import io.github.jiangyulin1.dsonandr.ui.UiAutomationOverlay
import io.github.jiangyulin1.dsonandr.ui.humanizeToolName
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class UiMessageItem(
    val id: String,
    val isUser: Boolean,
    val text: String,
    val mentions: List<MentionEntity> = emptyList(),
    val skillBadge: String? = null,
)

data class UiToolLogItem(
    val callId: String,
    val toolName: String,
    val target: String?,
    val finished: Boolean = false,
    val ok: Boolean = true,
    val summary: String = "正在处理...",
)

data class UiSessionMeta(
    val sessionId: String,
    val title: String,
    val updatedAt: Long,
)

/**
 * 进程级控制台状态托管器：
 * 绑定至 Application 生命周期，持续消费 `AgentRuntimeCoordinator.events` 并同步落盘至 Room，
 * 实现冷重启历史对话恢复、首句自动命名、多会话状态同步与流式输出托管。
 */
class ConsoleUiStateHolder(
    private val runtimeCoordinator: AgentRuntimeCoordinator,
    private val persistence: RoomPersistenceModule,
    private val uiOverlay: UiAutomationOverlay? = null,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    var activeSessionId by mutableStateOf(runtimeCoordinator.createSession("新对话"))
        private set

    val sessionTitles = mutableStateMapOf<String, String>()
    val persistedSessions = mutableStateListOf<UiSessionMeta>()
    val sessionMessages = mutableStateMapOf<String, MutableList<UiMessageItem>>()
    val sessionTraces = mutableStateMapOf<String, MutableList<SubAgentTrace>>()
    val sessionToolLogs = mutableStateMapOf<String, MutableList<UiToolLogItem>>()
    val sessionStreamingText = mutableStateMapOf<String, String>()
    val sessionRunning = mutableStateMapOf<String, Boolean>()
    val pendingApprovals = mutableStateMapOf<String, GateDecision.ConfirmRequired>()

    init {
        sessionTitles[activeSessionId] = "新对话"
        runtimeCoordinator.foregroundSessionId = activeSessionId
        restorePersistedHistory()
        observeRuntimeEvents()
    }

    private fun restorePersistedHistory() {
        scope.launch {
            val saved = withContext(Dispatchers.IO) {
                runCatching { persistence.sessionDao.observeAll().first() }.getOrDefault(emptyList())
            }
            persistedSessions.clear()
            saved.forEach { entity ->
                persistedSessions.add(UiSessionMeta(entity.id, entity.title, entity.updatedAt))
                sessionTitles[entity.id] = entity.title
            }
        }
    }

    private fun observeRuntimeEvents() {
        scope.launch {
            runtimeCoordinator.events.collect { ev ->
                when (ev) {
                    is AgentEvent.StateChanged -> {
                        sessionRunning[ev.sessionId] = ev.state == SessionState.RUNNING
                    }
                    is AgentEvent.SubAgentUpdated -> {
                        val list = sessionTraces.getOrPut(ev.sessionId) { mutableStateListOf() }
                        val idx = list.indexOfFirst { it.taskId == ev.trace.taskId }
                        if (idx >= 0) list[idx] = ev.trace else list.add(ev.trace)
                    }
                    is AgentEvent.ToolStarted -> {
                        val list = sessionToolLogs.getOrPut(ev.sessionId) { mutableStateListOf() }
                        list.add(UiToolLogItem(ev.callId, ev.toolName, ev.target))
                        if (ev.toolName.startsWith("ui_")) {
                            uiOverlay?.showOrUpdate("正在${humanizeToolName(ev.toolName)}...")
                        }
                    }
                    is AgentEvent.ToolFinished -> {
                        val list = sessionToolLogs.getOrPut(ev.sessionId) { mutableStateListOf() }
                        val idx = list.indexOfFirst { it.callId == ev.callId }
                        val updated = UiToolLogItem(
                            callId = ev.callId,
                            toolName = ev.toolName,
                            target = list.getOrNull(idx)?.target,
                            finished = true,
                            ok = ev.result.ok,
                            summary = if (ev.result.ok) {
                                ev.result.message.take(120).ifBlank { "已完成" }
                            } else {
                                ev.result.message.take(100).ifBlank { "执行未通过" }
                            },
                        )
                        if (idx >= 0) list[idx] = updated else list.add(updated)
                    }
                    is AgentEvent.ApprovalRequested -> {
                        pendingApprovals[ev.sessionId] = ev.request
                    }
                    is AgentEvent.AssistantDelta -> {
                        val prev = sessionStreamingText[ev.sessionId].orEmpty()
                        sessionStreamingText[ev.sessionId] = prev + ev.delta
                    }
                    is AgentEvent.TurnCompleted -> {
                        sessionRunning[ev.sessionId] = false
                        sessionStreamingText.remove(ev.sessionId)
                        pendingApprovals.remove(ev.sessionId)
                        uiOverlay?.hide()
                        val msgId = "a_${System.nanoTime()}"
                        val msgs = sessionMessages.getOrPut(ev.sessionId) { mutableStateListOf() }
                        msgs.add(UiMessageItem(msgId, isUser = false, text = ev.finalText))
                        persistMessage(ev.sessionId, msgId, isUser = false, text = ev.finalText)
                    }
                    is AgentEvent.ErrorOccurred -> {
                        sessionRunning[ev.sessionId] = false
                        sessionStreamingText.remove(ev.sessionId)
                        uiOverlay?.hide()
                        val msgId = "e_${System.nanoTime()}"
                        val friendly = "抱歉，刚才处理时遇到一点问题：${ev.message}"
                        val msgs = sessionMessages.getOrPut(ev.sessionId) { mutableStateListOf() }
                        msgs.add(UiMessageItem(msgId, isUser = false, text = friendly))
                        persistMessage(ev.sessionId, msgId, isUser = false, text = friendly)
                    }
                    else -> Unit
                }
            }
        }
    }

    fun selectSession(sessionId: String) {
        activeSessionId = sessionId
        runtimeCoordinator.foregroundSessionId = sessionId
        if (sessionMessages[sessionId].isNullOrEmpty()) {
            scope.launch {
                val rows = withContext(Dispatchers.IO) {
                    runCatching { persistence.chatMessageDao.getForSession(sessionId) }.getOrDefault(emptyList())
                }
                if (rows.isNotEmpty()) {
                    val list = sessionMessages.getOrPut(sessionId) { mutableStateListOf() }
                    list.clear()
                    rows.forEach { row ->
                        list.add(UiMessageItem(row.id, isUser = row.role == "USER", text = row.content))
                    }
                }
            }
        }
    }

    fun createAndSelectSession(title: String = "新对话"): String {
        val id = runtimeCoordinator.createSession(title)
        sessionTitles[id] = title
        selectSession(id)
        return id
    }

    fun deleteSession(sessionId: String) {
        runtimeCoordinator.cancelSession(sessionId)
        sessionMessages.remove(sessionId)
        sessionTraces.remove(sessionId)
        sessionToolLogs.remove(sessionId)
        sessionStreamingText.remove(sessionId)
        pendingApprovals.remove(sessionId)
        sessionTitles.remove(sessionId)
        persistedSessions.removeAll { it.sessionId == sessionId }
        scope.launch(Dispatchers.IO) {
            runCatching { persistence.sessionDao.deleteById(sessionId) }
        }
        if (activeSessionId == sessionId) {
            val next = persistedSessions.firstOrNull()?.sessionId ?: createAndSelectSession("新对话")
            selectSession(next)
        }
    }

    fun appendUserMessage(
        sessionId: String,
        text: String,
        mentions: List<MentionEntity>,
        skillBadge: String?,
    ) {
        val msgs = sessionMessages.getOrPut(sessionId) { mutableStateListOf() }
        val isFirst = msgs.isEmpty()
        val msgId = "u_${System.nanoTime()}"
        msgs.add(UiMessageItem(msgId, isUser = true, text = text, mentions = mentions, skillBadge = skillBadge))
        if (isFirst) {
            val autoTitle = text.replace('\n', ' ').trim().take(16).ifBlank { "新对话" }
            sessionTitles[sessionId] = autoTitle
        }
        sessionRunning[sessionId] = true
        persistMessage(sessionId, msgId, isUser = true, text = text)
    }

    private fun persistMessage(sessionId: String, msgId: String, isUser: Boolean, text: String) {
        val now = System.currentTimeMillis()
        val title = sessionTitles[sessionId] ?: "新对话"
        val existingIdx = persistedSessions.indexOfFirst { it.sessionId == sessionId }
        val meta = UiSessionMeta(sessionId, title, now)
        if (existingIdx >= 0) {
            persistedSessions.removeAt(existingIdx)
        }
        persistedSessions.add(0, meta)

        scope.launch(Dispatchers.IO) {
            runCatching {
                persistence.sessionDao.upsert(
                    SessionEntity(
                        id = sessionId,
                        title = title,
                        state = if (sessionRunning[sessionId] == true) "RUNNING" else "COMPLETED",
                        updatedAt = now,
                    ),
                )
                persistence.chatMessageDao.insert(
                    ChatMessageEntity(
                        id = msgId,
                        sessionId = sessionId,
                        role = if (isUser) "USER" else "ASSISTANT",
                        content = text,
                        createdAt = now,
                    ),
                )
            }
        }
    }
}
