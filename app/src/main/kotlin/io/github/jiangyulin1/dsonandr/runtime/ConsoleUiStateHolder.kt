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
import io.github.jiangyulin1.dsonandr.core.model.SubAgentTrace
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
    val summary: String = "执行中...",
)

/**
 * 进程级控制台状态托管器：
 * 绑定至 Application 生命周期，持续消费 `AgentRuntimeCoordinator.events`，
 * 确保 Activity 重建、切后台或多会话切换时对话消息、流式输出、工具日志与审批卡片完整保留。
 */
class ConsoleUiStateHolder(
    private val runtimeCoordinator: AgentRuntimeCoordinator,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    var activeSessionId by mutableStateOf(runtimeCoordinator.createSession("新运维任务"))
        private set

    val sessionMessages = mutableStateMapOf<String, MutableList<UiMessageItem>>()
    val sessionTraces = mutableStateMapOf<String, MutableList<SubAgentTrace>>()
    val sessionToolLogs = mutableStateMapOf<String, MutableList<UiToolLogItem>>()
    val sessionStreamingText = mutableStateMapOf<String, String>()
    val pendingApprovals = mutableStateMapOf<String, GateDecision.ConfirmRequired>()

    init {
        runtimeCoordinator.foregroundSessionId = activeSessionId
        scope.launch {
            runtimeCoordinator.events.collect { ev ->
                when (ev) {
                    is AgentEvent.SubAgentUpdated -> {
                        val list = sessionTraces.getOrPut(ev.sessionId) { mutableStateListOf() }
                        val idx = list.indexOfFirst { it.taskId == ev.trace.taskId }
                        if (idx >= 0) list[idx] = ev.trace else list.add(ev.trace)
                    }
                    is AgentEvent.ToolStarted -> {
                        val list = sessionToolLogs.getOrPut(ev.sessionId) { mutableStateListOf() }
                        list.add(UiToolLogItem(ev.callId, ev.toolName, ev.target))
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
                                ev.result.message.take(120).ifBlank { "执行成功" }
                            } else {
                                "失败(${ev.result.errorCode ?: "ERR"}): ${ev.result.message.take(100)}"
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
                        sessionStreamingText.remove(ev.sessionId)
                        pendingApprovals.remove(ev.sessionId)
                        val msgs = sessionMessages.getOrPut(ev.sessionId) { mutableStateListOf() }
                        msgs.add(UiMessageItem("a_${System.nanoTime()}", isUser = false, text = ev.finalText))
                    }
                    is AgentEvent.ErrorOccurred -> {
                        sessionStreamingText.remove(ev.sessionId)
                        val msgs = sessionMessages.getOrPut(ev.sessionId) { mutableStateListOf() }
                        msgs.add(UiMessageItem("e_${System.nanoTime()}", isUser = false, text = "[错误 ${ev.errorCode}] ${ev.message}"))
                    }
                    else -> Unit
                }
            }
        }
    }

    fun selectSession(sessionId: String) {
        activeSessionId = sessionId
        runtimeCoordinator.foregroundSessionId = sessionId
    }

    fun createAndSelectSession(title: String = "新运维任务"): String {
        val id = runtimeCoordinator.createSession(title)
        selectSession(id)
        return id
    }

    fun appendUserMessage(
        sessionId: String,
        text: String,
        mentions: List<MentionEntity>,
        skillBadge: String?,
    ) {
        val msgs = sessionMessages.getOrPut(sessionId) { mutableStateListOf() }
        msgs.add(UiMessageItem("u_${System.nanoTime()}", isUser = true, text = text, mentions = mentions, skillBadge = skillBadge))
    }
}
