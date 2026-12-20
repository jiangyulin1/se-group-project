package io.github.jiangyulin1.dsonandr.core.agent

import io.github.jiangyulin1.dsonandr.core.channel.PrivilegedChannel
import io.github.jiangyulin1.dsonandr.core.model.AgentEvent
import io.github.jiangyulin1.dsonandr.core.model.ApprovalDecision
import io.github.jiangyulin1.dsonandr.core.model.ChatMessage
import io.github.jiangyulin1.dsonandr.core.model.ChatRole
import io.github.jiangyulin1.dsonandr.core.model.DevicePrerequisite
import io.github.jiangyulin1.dsonandr.core.model.MentionEntity
import io.github.jiangyulin1.dsonandr.core.model.ModelProfile
import io.github.jiangyulin1.dsonandr.core.model.SessionState
import io.github.jiangyulin1.dsonandr.core.model.SessionSummary
import io.github.jiangyulin1.dsonandr.core.safety.PendingApprovalQueue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * 多会话并行任务调度中心：
 * 托管于后台 ForegroundService，支持多个独立运维会话并发执行，
 * 并在后台会话触发审批时通过事件总线通知抽屉角标与系统通知栏（非打扰模式）。
 */
class AgentRuntimeCoordinator(
    private val coordinatorAgent: CoordinatorAgent,
    private val channel: PrivilegedChannel,
    private val parentScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
) {
    private data class SessionSlot(
        val sessionId: String,
        var title: String,
        var state: SessionState = SessionState.IDLE,
        var activeSubAgents: Int = 0,
        var pendingApprovalId: String? = null,
        var updatedAt: Long = System.currentTimeMillis(),
        val history: MutableList<ChatMessage> = mutableListOf(),
        val waivers: MutableSet<String> = ConcurrentHashMap.newKeySet(),
        var activeJob: Job? = null,
    )

    private val sessions = ConcurrentHashMap<String, SessionSlot>()
    private val pendingApprovals = PendingApprovalQueue()
    val pendingApprovalRequests = pendingApprovals.requests

    @Volatile
    var foregroundSessionId: String? = null
        set(value) { field = value; pendingApprovals.setForeground(value) }

    private val _sessionSummaries = MutableStateFlow<List<SessionSummary>>(emptyList())
    val sessionSummaries: StateFlow<List<SessionSummary>> = _sessionSummaries.asStateFlow()

    private val _events = MutableSharedFlow<AgentEvent>(extraBufferCapacity = 128)
    val events: SharedFlow<AgentEvent> = _events.asSharedFlow()

    fun createSession(title: String = "新运维任务"): String {
        val id = UUID.randomUUID().toString()
        sessions[id] = SessionSlot(sessionId = id, title = title)
        publishSummaries()
        return id
    }

    fun submitPrompt(
        sessionId: String,
        userPrompt: String,
        profile: ModelProfile,
        apiKey: String,
        prerequisite: DevicePrerequisite,
        mentions: List<MentionEntity> = emptyList(),
        explicitSlashCmd: String? = null,
    ): Job {
        val slot = sessions.computeIfAbsent(sessionId) {
            SessionSlot(sessionId = sessionId, title = userPrompt.take(24).ifBlank { "运维会话" })
        }
        slot.activeJob?.cancel()
        if (slot.title == "新运维任务" && userPrompt.isNotBlank()) {
            slot.title = userPrompt.take(24)
        }

        val job = parentScope.launch {
            updateState(slot, SessionState.PLANNING)
            val env = AgentRunEnv(
                sessionId = sessionId,
                profile = profile,
                apiKey = apiKey,
                prerequisite = prerequisite,
                isForeground = { foregroundSessionId == sessionId },
                sessionWaivers = slot.waivers,
                emitEvent = { ev ->
                    handleInternalEvent(slot, ev)
                    _events.emit(ev)
                },
                approvalPrompter = { req ->
                    val deferred = pendingApprovals.register(req)
                    refreshApprovalState(slot)
                    try {
                        deferred.await()
                    } finally {
                        pendingApprovals.remove(req.approvalId)
                        refreshApprovalState(slot)
                    }
                },
            )

            try {
                updateState(slot, SessionState.RUNNING)
                val historySnapshot = slot.history.toList()
                slot.history.add(
                    ChatMessage(
                        id = UUID.randomUUID().toString(),
                        sessionId = sessionId,
                        role = ChatRole.USER,
                        content = userPrompt,
                        mentions = mentions,
                        createdAt = System.currentTimeMillis(),
                    ),
                )

                val answer = coordinatorAgent.runTurn(userPrompt, historySnapshot, mentions, explicitSlashCmd, env)
                slot.history.add(
                    ChatMessage(
                        id = UUID.randomUUID().toString(),
                        sessionId = sessionId,
                        role = ChatRole.ASSISTANT,
                        content = answer,
                        createdAt = System.currentTimeMillis(),
                    ),
                )
                updateState(slot, SessionState.COMPLETED)
                _events.emit(AgentEvent.TurnCompleted(sessionId, answer))
            } catch (_: CancellationException) {
                updateState(slot, SessionState.CANCELLED)
            } catch (e: Exception) {
                updateState(slot, SessionState.FAILED)
                _events.emit(
                    AgentEvent.ErrorOccurred(
                        sessionId = sessionId,
                        errorCode = "ERR_AGENT_RUNTIME",
                        message = e.message ?: "运行时异常",
                    ),
                )
            } finally {
                slot.activeSubAgents = 0
                publishSummaries()
            }
        }
        slot.activeJob = job
        return job
    }

    fun resolveApproval(approvalId: String, decision: ApprovalDecision): Boolean {
        return pendingApprovals.resolve(approvalId, decision)
    }

    fun cancelSession(sessionId: String) {
        val slot = sessions[sessionId] ?: return
        pendingApprovals.rejectSession(sessionId)
        slot.activeJob?.cancel()
        updateStateSyncOrPublish(slot, SessionState.CANCELLED)
        _events.tryEmit(AgentEvent.StateChanged(slot.sessionId, SessionState.CANCELLED))
    }

    suspend fun emergencyStopAllUiTasks() {
        sessions.values.forEach { slot ->
            pendingApprovals.rejectSession(slot.sessionId)
            slot.activeJob?.cancel()
            if (slot.state == SessionState.RUNNING || slot.state == SessionState.WAITING_APPROVAL || slot.state == SessionState.PLANNING) {
                slot.state = SessionState.CANCELLED
                slot.activeSubAgents = 0
            }
        }
        channel.abortActiveOperations()
        publishSummaries()
    }

    private fun handleInternalEvent(slot: SessionSlot, event: AgentEvent) {
        when (event) {
            is AgentEvent.SubAgentUpdated -> {
                when (event.trace.status) {
                    io.github.jiangyulin1.dsonandr.core.model.SubAgentStatus.RUNNING -> slot.activeSubAgents += 1
                    io.github.jiangyulin1.dsonandr.core.model.SubAgentStatus.COMPLETED,
                    io.github.jiangyulin1.dsonandr.core.model.SubAgentStatus.FAILED -> {
                        slot.activeSubAgents = (slot.activeSubAgents - 1).coerceAtLeast(0)
                    }
                    else -> Unit
                }
                publishSummaries()
            }
            is AgentEvent.ApprovalRequested -> {
                pendingApprovals.register(event.request)
                refreshApprovalState(slot)
            }
            is AgentEvent.ApprovalResolved -> {
                pendingApprovals.remove(event.approvalId)
                refreshApprovalState(slot)
            }
            else -> Unit
        }
    }

    private fun refreshApprovalState(slot: SessionSlot) {
        val remaining = pendingApprovals.forSession(slot.sessionId)
        slot.pendingApprovalId = remaining.firstOrNull()?.approvalId
        if (remaining.isNotEmpty()) slot.state = SessionState.WAITING_APPROVAL
        else if (slot.state == SessionState.WAITING_APPROVAL) slot.state = SessionState.RUNNING
        slot.updatedAt = System.currentTimeMillis()
        publishSummaries()
    }

    private suspend fun updateState(slot: SessionSlot, newState: SessionState) {
        slot.state = newState
        slot.updatedAt = System.currentTimeMillis()
        publishSummaries()
        _events.emit(AgentEvent.StateChanged(slot.sessionId, newState))
    }

    private fun updateStateSyncOrPublish(slot: SessionSlot, newState: SessionState) {
        slot.state = newState
        slot.updatedAt = System.currentTimeMillis()
        publishSummaries()
    }

    private fun publishSummaries() {
        _sessionSummaries.value = sessions.values
            .map {
                SessionSummary(
                    sessionId = it.sessionId,
                    title = it.title,
                    state = it.state,
                    activeSubAgentCount = it.activeSubAgents,
                    pendingApprovalId = it.pendingApprovalId,
                    updatedAt = it.updatedAt,
                )
            }
            .sortedWith(
                compareByDescending<SessionSummary> { it.pendingApprovalId != null }
                    .thenByDescending { it.state == SessionState.RUNNING }
                    .thenByDescending { it.updatedAt },
            )
    }
}
