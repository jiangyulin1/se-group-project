package io.github.jiangyulin1.dsonandr.data

import io.github.jiangyulin1.dsonandr.core.agent.DecisionCacheStore
import io.github.jiangyulin1.dsonandr.core.safety.AuditSnapshotStore

/** Room 数据库与安全存储接口边界契约。 */
interface PersistenceModuleContract {
    fun auditSnapshotStore(): AuditSnapshotStore
    fun decisionCacheStore(): DecisionCacheStore
}
