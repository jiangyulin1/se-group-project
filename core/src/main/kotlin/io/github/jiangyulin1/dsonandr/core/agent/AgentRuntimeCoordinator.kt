package io.github.jiangyulin1.dsonandr.core.agent

import io.github.jiangyulin1.dsonandr.core.channel.PrivilegedChannel
import io.github.jiangyulin1.dsonandr.core.model.*
import io.github.jiangyulin1.dsonandr.core.safety.PendingApprovalQueue
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** Owns execution and durable state independently of screen event collectors. */
class AgentRuntimeCoordinator(
    private val coordinatorAgent: CoordinatorAgent,
    private val channel: PrivilegedChannel,
    private val parentScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    private val sessionPersistence: SessionPersistence = NoSessionPersistence,
    private val beforeTurn: suspend () -> Unit = {},
) {
    private class SessionSlot(val id: String, var title: String) {
        var state = SessionState.IDLE
        var pendingApprovalId: String? = null
        var activeSubAgents = 0
        var updatedAt = System.currentTimeMillis()
        val history = mutableListOf<ChatMessage>()
        val changes = Mutex()
        val waivers: MutableSet<String> = ConcurrentHashMap.newKeySet()
        val traces = linkedMapOf<String, SubAgentTrace>()
        val skills = linkedSetOf<String>()
        var assistantId: String? = null
        var assistantCreatedAt = 0L
        var assistantText = ""
        var lastMessageTime = 0L
        fun summary() = SessionSummary(id,title,state,activeSubAgents,pendingApprovalId,updatedAt)
        fun nextMessageTime(): Long = maxOf(System.currentTimeMillis(),lastMessageTime + 1).also { lastMessageTime = it }
    }

    private val sessions = ConcurrentHashMap<String,SessionSlot>()
    private val runningJobs = ConcurrentHashMap<String,Job>()
    private val deleted = ConcurrentHashMap.newKeySet<String>()
    private val approvals = PendingApprovalQueue()
    val pendingApprovalRequests = approvals.requests
    private val summaries = MutableStateFlow<List<SessionSummary>>(emptyList())
    val sessionSummaries = summaries.asStateFlow()
    private val eventBus = MutableSharedFlow<AgentEvent>(extraBufferCapacity=128)
    val events = eventBus.asSharedFlow()
    private val storageError = MutableStateFlow<String?>(null)
    val persistenceError = storageError.asStateFlow()
    private val restored = CompletableDeferred<Unit>()
    private var restoreFailed = false

    @Volatile var foregroundSessionId: String? = null
        set(value) { field = value; approvals.setForeground(value) }

    init {
        parentScope.launch {
            try {
                sessionPersistence.restore().forEach { stored ->
                    if (stored.summary.sessionId !in deleted) {
                        val slot = SessionSlot(stored.summary.sessionId,stored.summary.title)
                        slot.state = if (stored.summary.state in setOf(SessionState.IDLE,SessionState.COMPLETED,SessionState.CANCELLED,SessionState.FAILED))
                            stored.summary.state else SessionState.CANCELLED
                        slot.updatedAt = stored.summary.updatedAt
                        val messages = stored.messages.map { message ->
                            message.copy(subAgentTraces=message.subAgentTraces.map { trace ->
                                if (trace.status in setOf(SubAgentStatus.COMPLETED,SubAgentStatus.FAILED)) trace
                                else trace.copy(status=SubAgentStatus.FAILED,summary="进程重启前任务未完成")
                            })
                        }
                        slot.history.addAll(messages)
                        slot.lastMessageTime = messages.maxOfOrNull { it.createdAt } ?: 0L
                        if (sessions.putIfAbsent(slot.id,slot) == null) {
                            sessionPersistence.save(slot.summary())
                            messages.filterIndexed { index, value -> value != stored.messages[index] }.forEach {
                                sessionPersistence.save(slot.summary(),it)
                            }
                        }
                    }
                }
                publishSummaries()
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                restoreFailed = true
                storageError.value = "无法完整恢复历史记录，请检查本地数据库后重试"
            } finally { restored.complete(Unit) }
        }
    }

    suspend fun awaitRestored() {
        restored.await()
        check(!restoreFailed) { "历史记录恢复失败，已停止启动新任务以免丢失上下文" }
    }

    fun acknowledgePersistenceError() { storageError.value = null }

    fun createSession(title: String = "新运维任务"): String {
        val id = UUID.randomUUID().toString()
        sessions[id] = SessionSlot(id,title)
        publishSummaries()
        return id
    }

    /** Returns true when the session has no messages, no active turn, and no streamed output yet. */
    fun isSessionEmpty(sessionId: String): Boolean {
        val slot = sessions[sessionId] ?: return false
        return slot.history.isEmpty() &&
            runningJobs[sessionId] == null &&
            slot.assistantId == null &&
            slot.assistantText.isEmpty() &&
            slot.state == SessionState.IDLE
    }

    /** Reuses an existing empty idle session so at most one blank draft session exists at a time. */
    @Synchronized
    fun getOrCreateEmptySession(title: String = "新对话"): String {
        val existing = sessions.values
            .filter { isSessionEmpty(it.id) }
            .maxByOrNull { it.updatedAt }
        if (existing != null) {
            existing.updatedAt = System.currentTimeMillis()
            publishSummaries()
            return existing.id
        }
        return createSession(title)
    }

    suspend fun history(sessionId: String): List<ChatMessage> {
        awaitRestored()
        val slot = sessions[sessionId] ?: return emptyList()
        return slot.changes.withLock { slot.history.toList() }
    }

    fun submitPrompt(
        sessionId: String, userPrompt: String, profile: ModelProfile, apiKey: String,
        prerequisite: DevicePrerequisite, mentions: List<MentionEntity> = emptyList(),
        explicitSlashCmd: String? = null,
    ): Job {
        var previous: Job? = null
        val job = parentScope.launch(start=CoroutineStart.LAZY) {
            var slot: SessionSlot? = null
            try {
                previous?.cancelAndJoin()
                awaitRestored()
                beforeTurn()
                check(sessionId !in deleted) { "该会话已经删除，请新建对话" }
                val active = sessions.computeIfAbsent(sessionId) { SessionSlot(sessionId,userPrompt.take(24).ifBlank { "运维会话" }) }
                slot = active
                val historySnapshot = active.changes.withLock {
                    if (active.title in setOf("新运维任务","新对话","运维会话")) active.title = userPrompt.replace('\n',' ').take(24)
                    active.traces.clear(); active.skills.clear()
                    active.assistantId = UUID.randomUUID().toString()
                    active.assistantText = ""
                    active.state = SessionState.PLANNING
                    active.updatedAt = System.currentTimeMillis()
                    val prior = active.history.filter { it.content.isNotBlank() }.toList()
                    val user = ChatMessage(UUID.randomUUID().toString(),sessionId,ChatRole.USER,userPrompt,mentions,
                        loadedSkills=listOfNotNull(explicitSlashCmd),createdAt=active.nextMessageTime())
                    persist(active,user)
                    active.history.add(user)
                    active.assistantCreatedAt = active.nextMessageTime()
                    persistProgress(active)
                    prior
                }
                publishSummaries()
                val env = AgentRunEnv(sessionId,profile,apiKey,prerequisite,
                    isForeground={foregroundSessionId == sessionId},sessionWaivers=active.waivers,
                    emitEvent={ event -> handleInternalEvent(active,event); eventBus.emit(event) },
                    approvalPrompter={ request ->
                        val answer = approvals.register(request)
                        refreshApprovalState(active)
                        try { answer.await() } finally { approvals.remove(request.approvalId); refreshApprovalState(active) }
                    })
                updateState(active,SessionState.RUNNING)
                val answer = coordinatorAgent.runTurn(userPrompt,historySnapshot,mentions,explicitSlashCmd,env)
                active.changes.withLock {
                    val assistant = ChatMessage(requireNotNull(active.assistantId),sessionId,ChatRole.ASSISTANT,answer,
                        loadedSkills=active.skills.toList(),subAgentTraces=active.traces.values.toList(),createdAt=active.assistantCreatedAt)
                    persist(active,assistant)
                    active.history.add(assistant)
                }
                updateState(active,SessionState.COMPLETED)
                eventBus.emit(AgentEvent.TurnCompleted(sessionId,answer))
            } catch (_: CancellationException) {
                slot?.let { active -> withContext(NonCancellable) { finishAfterFailure(active,SessionState.CANCELLED) } }
            } catch (e: Exception) {
                slot?.let { active -> withContext(NonCancellable) { finishAfterFailure(active,SessionState.FAILED) } }
                eventBus.emit(AgentEvent.ErrorOccurred(sessionId,"ERR_AGENT_RUNTIME",e.message ?: "运行时异常"))
            } finally {
                slot?.let { active ->
                    withContext(NonCancellable) {
                        active.changes.withLock {
                            active.activeSubAgents = 0
                            active.assistantId = null
                            runCatching { persist(active) }
                        }
                    }
                }
                runningJobs.remove(sessionId,currentCoroutineContext()[Job])
                publishSummaries()
            }
        }
        runningJobs.compute(sessionId) { _, old -> previous = old; old?.cancel(); job }
        job.start()
        return job
    }

    fun resolveApproval(approvalId: String, decision: ApprovalDecision) = approvals.resolve(approvalId,decision)

    fun cancelSession(sessionId: String) {
        approvals.rejectSession(sessionId)
        runningJobs[sessionId]?.cancel()
        sessions[sessionId]?.let { slot ->
            if (slot.state !in setOf(SessionState.COMPLETED,SessionState.FAILED,SessionState.CANCELLED)) {
                slot.state = SessionState.CANCELLED
                publishSummaries()
                eventBus.tryEmit(AgentEvent.StateChanged(sessionId,SessionState.CANCELLED))
            }
        }
    }

    suspend fun deleteSession(sessionId: String) {
        awaitRestored()
        deleted += sessionId
        try {
            val job = runningJobs[sessionId]
            cancelSession(sessionId)
            job?.join()
            sessionPersistence.delete(sessionId)
            sessions.remove(sessionId)
            publishSummaries()
        } catch (e: Exception) { deleted -= sessionId; throw e }
    }

    suspend fun emergencyStopAllUiTasks() {
        runningJobs.keys.toList().forEach(::cancelSession)
        channel.abortActiveOperations()
        publishSummaries()
    }

    private suspend fun handleInternalEvent(slot: SessionSlot, event: AgentEvent) {
        when(event) {
            is AgentEvent.SubAgentUpdated -> slot.changes.withLock {
                slot.traces[event.trace.taskId] = event.trace
                slot.activeSubAgents = slot.traces.values.count { it.status in setOf(SubAgentStatus.RUNNING,SubAgentStatus.WAITING_LOCK,SubAgentStatus.WAITING_APPROVAL) }
                persistProgress(slot)
            }
            is AgentEvent.SkillLoaded -> slot.changes.withLock { slot.skills += event.skillId; persistProgress(slot) }
            is AgentEvent.AssistantDelta -> slot.changes.withLock { slot.assistantText += event.delta }
            is AgentEvent.ApprovalRequested -> { approvals.register(event.request); refreshApprovalState(slot) }
            is AgentEvent.ApprovalResolved -> { approvals.remove(event.approvalId); refreshApprovalState(slot) }
            else -> Unit
        }
        publishSummaries()
    }

    private suspend fun refreshApprovalState(slot: SessionSlot) {
        slot.changes.withLock {
            slot.pendingApprovalId = approvals.forSession(slot.id).firstOrNull()?.approvalId
            if (slot.state !in setOf(SessionState.CANCELLED,SessionState.FAILED)) {
                slot.state = if (slot.pendingApprovalId != null) SessionState.WAITING_APPROVAL else SessionState.RUNNING
            }
            slot.updatedAt = System.currentTimeMillis()
            persist(slot)
        }
        publishSummaries()
    }

    private suspend fun persistProgress(slot: SessionSlot) {
        val id = slot.assistantId
        persist(slot,if (id == null) null else ChatMessage(id,slot.id,ChatRole.ASSISTANT,slot.assistantText,
            loadedSkills=slot.skills.toList(),subAgentTraces=slot.traces.values.toList(),createdAt=slot.assistantCreatedAt))
    }

    private suspend fun persist(slot: SessionSlot, message: ChatMessage? = null) {
        try { sessionPersistence.save(slot.summary(),message) }
        catch (e: Exception) {
            if (e is CancellationException) throw e
            storageError.value = "本地记录保存失败，已停止当前任务"
            throw IllegalStateException("本地记录保存失败，已停止当前任务")
        }
    }

    private suspend fun updateState(slot: SessionSlot, state: SessionState) {
        slot.changes.withLock { slot.state=state; slot.updatedAt=System.currentTimeMillis(); persist(slot) }
        publishSummaries()
        eventBus.emit(AgentEvent.StateChanged(slot.id,state))
    }

    private suspend fun finishAfterFailure(slot: SessionSlot, state: SessionState) {
        slot.changes.withLock {
            slot.state=state; slot.updatedAt=System.currentTimeMillis(); slot.activeSubAgents=0
            slot.pendingApprovalId = approvals.forSession(slot.id).firstOrNull()?.approvalId
            slot.traces.replaceAll { _, trace ->
                if (trace.status in setOf(SubAgentStatus.COMPLETED,SubAgentStatus.FAILED)) trace
                else trace.copy(status=SubAgentStatus.FAILED,summary="任务已中断")
            }
            val notice = if (state == SessionState.CANCELLED) "本轮任务已取消。已执行的工具请以审计记录为准。" else "本轮任务失败。已执行的工具请以审计记录为准。"
            val id = slot.assistantId
            if (id != null) {
                val existing = slot.history.firstOrNull { it.id == id }
                val content = (existing?.content ?: slot.assistantText).let { if (it.isBlank()) notice else "$it\n\n$notice" }
                val interrupted = ChatMessage(id,slot.id,ChatRole.ASSISTANT,content,loadedSkills=slot.skills.toList(),
                    subAgentTraces=slot.traces.values.toList(),createdAt=slot.assistantCreatedAt)
                runCatching { persist(slot,interrupted) }
                slot.history.removeAll { it.id == id }
                slot.history += interrupted
            } else runCatching { persist(slot) }
        }
        publishSummaries()
        eventBus.emit(AgentEvent.StateChanged(slot.id,state))
    }

    @Synchronized private fun publishSummaries() {
        summaries.value = sessions.values.map { it.summary() }.sortedWith(
            compareByDescending<SessionSummary> { it.pendingApprovalId != null }
                .thenByDescending { it.state == SessionState.RUNNING }
                .thenByDescending { it.updatedAt })
    }
}
