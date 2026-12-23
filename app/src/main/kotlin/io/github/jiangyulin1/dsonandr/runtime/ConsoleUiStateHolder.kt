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
import io.github.jiangyulin1.dsonandr.core.model.ChatRole
import io.github.jiangyulin1.dsonandr.data.RoomPersistenceModule
import io.github.jiangyulin1.dsonandr.ui.OverlayRunState
import io.github.jiangyulin1.dsonandr.ui.UiAutomationOverlay
import io.github.jiangyulin1.dsonandr.ui.humanizeToolName
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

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
    var persistenceFeedback by mutableStateOf("")
    private val uiStepCounts = mutableMapOf<String, Int>()
    private val deletingSessionIds = mutableSetOf<String>()
    private var appForeground = false

    init {
        sessionTitles[activeSessionId] = "新对话"
        restorePersistedHistory()
        observeRuntimeEvents()
        scope.launch {
            runtimeCoordinator.pendingApprovalRequests.collect { requests ->
                val ids = requests.map { it.approvalId }.toSet()
                pendingApprovals.keys.toList().filter { it !in ids }.forEach { pendingApprovals.remove(it) }
                requests.forEach { pendingApprovals[it.approvalId] = it }
            }
        }
    }

    fun setAppForeground(foreground: Boolean) {
        appForeground = foreground
        runtimeCoordinator.foregroundSessionId = if (foreground) activeSessionId else null
    }

    fun reportSubmissionFailure(sessionId: String) {
        sessionRunning[sessionId]=false
        persistenceFeedback="配置或本地记录不可用，本轮任务未启动，请修复后重试"
    }

    private fun restorePersistedHistory() {
        scope.launch {
            try {
                runtimeCoordinator.awaitRestored()
                persistence.sessionDao.observeAll().collect { saved ->
                    persistedSessions.clear()
                    saved.forEach { entity ->
                        persistedSessions.add(UiSessionMeta(entity.id, entity.title, entity.updatedAt))
                        sessionTitles[entity.id] = entity.title
                    }
                }
            } catch (_: Exception) {
                persistenceFeedback = "无法读取完整历史记录，请检查本地数据库"
            }
        }
    }

    private fun observeRuntimeEvents() {
        scope.launch {
            runtimeCoordinator.events.collect { ev ->
                when (ev) {
                    is AgentEvent.StateChanged -> {
                        sessionRunning[ev.sessionId] = ev.state in setOf(SessionState.PLANNING,SessionState.RUNNING,SessionState.WAITING_LOCK,SessionState.WAITING_APPROVAL)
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
                            val step = (uiStepCounts[ev.sessionId] ?: 0) + 1
                            uiStepCounts[ev.sessionId] = step
                            uiOverlay?.updateState(
                                runState = OverlayRunState.RUNNING,
                                stepCount = step,
                                detail = "正在${humanizeToolName(ev.toolName)}...",
                            )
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
                        if (ev.toolName.startsWith("ui_") && !ev.result.ok) {
                            val step = uiStepCounts[ev.sessionId] ?: 1
                            val reason = when (ev.result.errorCode) {
                                "ERR_SAFETY_SENSITIVE_UI" -> "检测到密码或支付界面，请手动处理"
                                "ERR_SHIZUKU_INJECT_DENIED" -> "模拟点击被拒，请确认开启 USB 安全调试"
                                "ERR_SAFETY_USER_DENIED" -> "已按你的决定取消该步操作"
                                else -> ev.result.message.take(24).ifBlank { "操作未生效，可点接管手动修正" }
                            }
                            uiOverlay?.updateState(
                                runState = OverlayRunState.BLOCKED,
                                stepCount = step,
                                detail = reason,
                            )
                        }
                    }
                    is AgentEvent.ApprovalRequested -> {
                        val step = uiStepCounts[ev.sessionId] ?: 0
                        if (step > 0) {
                            uiOverlay?.updateState(
                                runState = OverlayRunState.BLOCKED,
                                stepCount = step,
                                detail = "需要你的确认，请切回应用批准",
                            )
                        }
                    }
                    is AgentEvent.AssistantDelta -> {
                        val prev = sessionStreamingText[ev.sessionId].orEmpty()
                        sessionStreamingText[ev.sessionId] = prev + ev.delta
                    }
                    is AgentEvent.TurnCompleted -> {
                        sessionRunning[ev.sessionId] = false
                        sessionStreamingText.remove(ev.sessionId)
                        val steps = uiStepCounts.remove(ev.sessionId) ?: 0
                        if (steps > 0) {
                            uiOverlay?.updateState(
                                runState = OverlayRunState.COMPLETED,
                                stepCount = steps,
                                detail = "界面任务已全部完成",
                                autoHideDelayMs = 2_200L,
                            )
                        } else {
                            uiOverlay?.hide()
                        }
                        val msgId = "a_${System.nanoTime()}"
                        val msgs = sessionMessages.getOrPut(ev.sessionId) { mutableStateListOf() }
                        msgs.add(UiMessageItem(msgId, isUser = false, text = ev.finalText))
                        updateSessionList(ev.sessionId)
                    }
                    is AgentEvent.ErrorOccurred -> {
                        sessionRunning[ev.sessionId] = false
                        sessionStreamingText.remove(ev.sessionId)
                        val steps = uiStepCounts.remove(ev.sessionId) ?: 0
                        if (steps > 0) {
                            uiOverlay?.updateState(
                                runState = OverlayRunState.BLOCKED,
                                stepCount = steps,
                                detail = ev.message.take(24).ifBlank { "任务异常中断" },
                                autoHideDelayMs = 4_500L,
                            )
                        } else {
                            uiOverlay?.hide()
                        }
                        val msgId = "e_${System.nanoTime()}"
                        val friendly = "抱歉，刚才处理时遇到一点问题：${ev.message}"
                        val msgs = sessionMessages.getOrPut(ev.sessionId) { mutableStateListOf() }
                        msgs.add(UiMessageItem(msgId, isUser = false, text = friendly))
                        updateSessionList(ev.sessionId)
                    }
                    else -> Unit
                }
            }
        }
    }

    fun selectSession(sessionId: String) {
        activeSessionId = sessionId
        runtimeCoordinator.foregroundSessionId = if (appForeground) sessionId else null
        if (sessionMessages[sessionId].isNullOrEmpty()) {
            scope.launch {
                try {
                    val rows = runtimeCoordinator.history(sessionId)
                    if (rows.isNotEmpty()) {
                        val list = sessionMessages.getOrPut(sessionId) { mutableStateListOf() }
                        list.clear()
                        rows.filter { it.content.isNotBlank() }.forEach { row ->
                            list.add(UiMessageItem(row.id, isUser = row.role == ChatRole.USER, text = row.content,
                                mentions = row.mentions, skillBadge = row.loadedSkills.firstOrNull()))
                        }
                        sessionTraces[sessionId] = mutableStateListOf<SubAgentTrace>().apply {
                            addAll(rows.flatMap { it.subAgentTraces }.associateBy { it.taskId }.values)
                        }
                    }
                } catch (_: Exception) {
                    persistenceFeedback = "历史记录恢复失败，无法安全继续该对话"
                }
            }
        }
    }

    fun isSessionEmpty(sessionId: String): Boolean {
        if (!sessionMessages[sessionId].isNullOrEmpty()) return false
        if (!sessionStreamingText[sessionId].isNullOrEmpty()) return false
        if (sessionRunning[sessionId] == true) return false
        if (persistedSessions.any { it.sessionId == sessionId }) return false
        return runtimeCoordinator.isSessionEmpty(sessionId)
    }

    fun createAndSelectSession(title: String = "新对话"): String {
        if (isSessionEmpty(activeSessionId)) {
            sessionTitles[activeSessionId] = title
            return activeSessionId
        }
        val existingEmpty = runtimeCoordinator.sessionSummaries.value
            .firstOrNull { isSessionEmpty(it.sessionId) }
            ?.sessionId
        val id = existingEmpty ?: runtimeCoordinator.getOrCreateEmptySession(title)
        sessionTitles[id] = title
        selectSession(id)
        return id
    }

    fun deleteSession(sessionId: String) {
        if (!deletingSessionIds.add(sessionId)) return
        runtimeCoordinator.cancelSession(sessionId)
        scope.launch {
            try {
                runtimeCoordinator.deleteSession(sessionId)
                sessionMessages.remove(sessionId)
                sessionTraces.remove(sessionId)
                sessionToolLogs.remove(sessionId)
                sessionStreamingText.remove(sessionId)
                sessionRunning.remove(sessionId)
                sessionTitles.remove(sessionId)
                persistedSessions.removeAll { it.sessionId == sessionId }
                if (activeSessionId == sessionId) {
                    val remaining = runtimeCoordinator.sessionSummaries.value
                        .firstOrNull { it.sessionId != sessionId }?.sessionId
                        ?: persistedSessions.firstOrNull { it.sessionId != sessionId }?.sessionId
                    if (remaining != null) {
                        selectSession(remaining)
                    } else {
                        createAndSelectSession("新对话")
                    }
                }
            } catch (_: Exception) {
                persistenceFeedback = "删除未成功，已保留原会话记录"
            } finally {
                deletingSessionIds.remove(sessionId)
            }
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
        updateSessionList(sessionId)
    }

    private fun updateSessionList(sessionId: String) {
        val meta = UiSessionMeta(sessionId, sessionTitles[sessionId] ?: "新对话", System.currentTimeMillis())
        persistedSessions.removeAll { it.sessionId == sessionId }
        persistedSessions.add(0, meta)
    }
}
