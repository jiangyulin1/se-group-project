package io.github.jiangyulin1.dsonandr.core.safety

import io.github.jiangyulin1.dsonandr.core.model.ApprovalDecision
import io.github.jiangyulin1.dsonandr.core.model.GateDecision
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Each request has its own lifetime; a session may have several independent pending requests. */
class PendingApprovalQueue(private val clock: () -> Long = System::currentTimeMillis) {
    private data class Pending(val request: GateDecision.ConfirmRequired, val answer: CompletableDeferred<ApprovalDecision>)
    private val pending = linkedMapOf<String, Pending>()
    private var foregroundSessionId: String? = null
    private val state = MutableStateFlow<List<GateDecision.ConfirmRequired>>(emptyList())
    val requests = state.asStateFlow()

    @Synchronized fun register(request: GateDecision.ConfirmRequired): CompletableDeferred<ApprovalDecision> {
        val entry = pending.getOrPut(request.approvalId) { Pending(request, CompletableDeferred()) }
        publish()
        return entry.answer
    }

    @Synchronized fun remove(approvalId: String) { pending.remove(approvalId); publish() }

    @Synchronized fun resolve(approvalId: String, answer: ApprovalDecision): Boolean {
        val entry = pending[approvalId] ?: return false
        if (clock() >= entry.request.expiresAt && answer != ApprovalDecision.TIMEOUT) {
            entry.answer.complete(ApprovalDecision.TIMEOUT)
            return false
        }
        return entry.answer.complete(answer)
    }

    @Synchronized fun rejectSession(sessionId: String) {
        pending.values.filter { it.request.sessionId == sessionId }.forEach { it.answer.complete(ApprovalDecision.DENY) }
    }

    @Synchronized fun forSession(sessionId: String): List<GateDecision.ConfirmRequired> =
        pending.values.map { it.request }.filter { it.sessionId == sessionId }

    @Synchronized fun setForeground(sessionId: String?) { foregroundSessionId = sessionId; publish() }

    private fun publish() {
        state.value = pending.values.map { it.request.copy(foreground = it.request.sessionId == foregroundSessionId) }
            .sortedWith(compareBy<GateDecision.ConfirmRequired> { it.createdAt }.thenBy { it.approvalId })
    }
}
