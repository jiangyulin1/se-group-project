package io.github.jiangyulin1.dsonandr.data

import android.content.Context
import io.github.jiangyulin1.dsonandr.core.agent.CachedToolDecision
import io.github.jiangyulin1.dsonandr.core.agent.DecisionCacheStore
import io.github.jiangyulin1.dsonandr.core.model.AuditSnapshotRecord
import io.github.jiangyulin1.dsonandr.core.model.AuditStatus
import io.github.jiangyulin1.dsonandr.core.model.RiskLevel
import io.github.jiangyulin1.dsonandr.core.safety.AuditSnapshotStore

class RoomAuditSnapshotStore(private val dao: AuditSnapshotDao) : AuditSnapshotStore {
    override suspend fun save(record: AuditSnapshotRecord) {
        dao.insert(record.toEntity())
    }

    override suspend fun updateStatus(snapshotId: String, status: AuditStatus, afterStateJson: String?) {
        dao.updateStatus(snapshotId, status.name, afterStateJson)
    }

    override suspend fun getById(snapshotId: String): AuditSnapshotRecord? =
        dao.getById(snapshotId)?.toRecord()
}

class RoomDecisionCacheStore(private val dao: ToolDecisionCacheDao) : DecisionCacheStore {
    override suspend fun clear() { dao.clear() }
    override suspend fun lookup(cacheKey: String, nowMs: Long): CachedToolDecision? =
        dao.lookupAndIncrement(cacheKey, nowMs)?.toDecision()

    override suspend fun put(entry: CachedToolDecision) {
        dao.put(entry.toEntity())
    }

    override suspend fun evictExpired(nowMs: Long) {
        dao.deleteExpired(nowMs)
    }
}

class RoomPersistenceModule(val database: AppDatabase) : PersistenceModuleContract {
    val approvalStore = RoomApprovalRecordStore(database)
    val sessions = RoomSessionStore(database)
    private val auditStore = RoomAuditSnapshotStore(database.auditSnapshotDao())
    private val decisionCacheStore = RoomDecisionCacheStore(database.toolDecisionCacheDao())
    val sessionDao: SessionDao = database.sessionDao()
    val chatMessageDao: ChatMessageDao = database.chatMessageDao()
    val auditSnapshotDao: AuditSnapshotDao = database.auditSnapshotDao()
    val modelProfileDao: ModelProfileDao = database.modelProfileDao()
    val approvalRecordDao: ApprovalRecordDao = database.approvalRecordDao()

    override fun auditSnapshotStore(): AuditSnapshotStore = auditStore
    override fun decisionCacheStore(): DecisionCacheStore = decisionCacheStore

    companion object {
        fun create(context: Context): RoomPersistenceModule =
            RoomPersistenceModule(AppDatabase.getInstance(context))
    }
}

private fun AuditSnapshotRecord.toEntity() = AuditSnapshotEntity(
    id = id,
    sessionId = sessionId,
    toolName = toolName,
    targetEntity = targetEntity,
    riskLevel = riskLevel.name,
    beforeStateJson = beforeStateJson,
    afterStateJson = afterStateJson,
    rollbackActionJson = rollbackActionJson,
    status = status.name,
    createdAt = createdAt,
)

private fun AuditSnapshotEntity.toRecord() = AuditSnapshotRecord(
    id = id,
    sessionId = sessionId,
    toolName = toolName,
    targetEntity = targetEntity,
    riskLevel = RiskLevel.valueOf(riskLevel),
    beforeStateJson = beforeStateJson,
    afterStateJson = afterStateJson,
    rollbackActionJson = rollbackActionJson,
    status = AuditStatus.valueOf(status),
    createdAt = createdAt,
)

private fun CachedToolDecision.toEntity() = ToolDecisionCacheEntity(
    cacheKey = cacheKey,
    intentHash = intentHash,
    contextSignature = contextSignature,
    toolPlanSummary = toolPlanSummary,
    hitCount = hitCount,
    expiresAt = expiresAt,
)

private fun ToolDecisionCacheEntity.toDecision() = CachedToolDecision(
    cacheKey = cacheKey,
    intentHash = intentHash,
    contextSignature = contextSignature,
    toolPlanSummary = toolPlanSummary,
    hitCount = hitCount,
    expiresAt = expiresAt,
)
