package io.github.jiangyulin1.dsonandr.data

import androidx.room.withTransaction
import io.github.jiangyulin1.dsonandr.core.model.ApprovalDecision
import io.github.jiangyulin1.dsonandr.core.model.GateDecision
import io.github.jiangyulin1.dsonandr.core.safety.ApprovalRecordStore
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** No in-memory approval from a previous process is valid after a restart. */
class RoomApprovalRecordStore(
    private val database: AppDatabase,
    private val clock: () -> Long = System::currentTimeMillis,
) : ApprovalRecordStore {
    private val initialization = Mutex()
    private var initialized = false

    override suspend fun initialize() = recoverInterrupted()

    suspend fun recoverInterrupted() {
        initialization.withLock {
            if (!initialized) {
                database.withTransaction {
                    database.approvalRecordDao().resolveInterrupted(clock())
                    database.auditSnapshotDao().failInterrupted()
                }
                initialized = true
            }
        }
    }

    override suspend fun save(request: GateDecision.ConfirmRequired, createdAt: Long) {
        recoverInterrupted()
        database.withTransaction {
            // Approval events may arrive before the UI's asynchronous session write.
            database.sessionDao().insertIfMissing(
                SessionEntity(request.sessionId, "运维会话", "WAITING_APPROVAL",
                    pendingApprovalId = request.approvalId, updatedAt = createdAt),
            )
            database.approvalRecordDao().insert(
                ApprovalRecordEntity(
                    request.approvalId, request.sessionId, request.riskLevel.name,
                    request.foreground, request.previewTitle, request.previewDetail, createdAt = createdAt,
                ),
            )
        }
    }

    override suspend fun resolve(approvalId: String, decision: ApprovalDecision, resolvedAt: Long) {
        check(database.approvalRecordDao().resolve(approvalId, decision.name, resolvedAt) == 1) {
            "审批记录不存在或已经裁决"
        }
    }
}
