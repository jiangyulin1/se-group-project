package io.github.jiangyulin1.dsonandr.data

import io.github.jiangyulin1.dsonandr.core.agent.DecisionCacheStore
import io.github.jiangyulin1.dsonandr.core.safety.AuditSnapshotStore

/**
 * Room 数据库与安全存储接口边界契约（Day 2 由 Carmi-mi 实现 6 张表 Entity/DAO 并对接核心接口）。
 */
interface PersistenceModuleContract {
    fun auditSnapshotStore(): AuditSnapshotStore
    fun decisionCacheStore(): DecisionCacheStore
}
