package io.github.jiangyulin1.dsonandr.core.safety

import io.github.jiangyulin1.dsonandr.core.model.ApprovalDecision
import io.github.jiangyulin1.dsonandr.core.model.GateDecision
import java.util.concurrent.ConcurrentHashMap

interface ApprovalRecordStore {
    suspend fun initialize() {}
    suspend fun save(request: GateDecision.ConfirmRequired, createdAt: Long)
    suspend fun resolve(approvalId: String, decision: ApprovalDecision, resolvedAt: Long)
}

class InMemoryApprovalRecordStore : ApprovalRecordStore {
    data class Record(val request: GateDecision.ConfirmRequired, val createdAt: Long,
                      val decision: ApprovalDecision? = null, val resolvedAt: Long? = null)
    val records = ConcurrentHashMap<String, Record>()
    override suspend fun save(request: GateDecision.ConfirmRequired, createdAt: Long) {
        check(records.putIfAbsent(request.approvalId, Record(request, createdAt)) == null)
    }
    override suspend fun resolve(approvalId: String, decision: ApprovalDecision, resolvedAt: Long) {
        records.compute(approvalId) { _, old ->
            checkNotNull(old)
            check(old.decision == null)
            old.copy(decision = decision, resolvedAt = resolvedAt)
        }
    }
}
