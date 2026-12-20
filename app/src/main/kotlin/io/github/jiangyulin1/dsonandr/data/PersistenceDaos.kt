package io.github.jiangyulin1.dsonandr.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface AppSettingsDao {
    @Query("SELECT * FROM app_settings WHERE `key` = :key")
    suspend fun get(key: String): AppSettingEntity?

    @Upsert
    suspend fun put(setting: AppSettingEntity)

    @Query("SELECT * FROM app_settings WHERE `key` LIKE 'pending_key_cleanup:%' ORDER BY updatedAt")
    suspend fun pendingKeyCleanup(): List<AppSettingEntity>

    @Query("DELETE FROM app_settings WHERE `key`=:key")
    suspend fun delete(key: String)
}

@Dao
interface SessionDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIfMissing(session: SessionEntity)

    @Upsert
    suspend fun upsert(session: SessionEntity)

    @Query("SELECT * FROM sessions WHERE id = :sessionId")
    suspend fun getById(sessionId: String): SessionEntity?

    @Query("SELECT * FROM sessions ORDER BY updatedAt DESC")
    fun observeAll(): Flow<List<SessionEntity>>

    @Query("SELECT * FROM sessions ORDER BY updatedAt DESC")
    suspend fun getAll(): List<SessionEntity>

    @Query("DELETE FROM sessions WHERE id = :sessionId")
    suspend fun deleteById(sessionId: String)
}

@Dao
interface ChatMessageDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(message: ChatMessageEntity)

    @Query("SELECT * FROM chat_messages WHERE sessionId = :sessionId ORDER BY createdAt ASC")
    suspend fun getForSession(sessionId: String): List<ChatMessageEntity>

    @Query("DELETE FROM chat_messages WHERE sessionId = :sessionId")
    suspend fun deleteForSession(sessionId: String)
}

@Dao
interface AuditSnapshotDao {
    @Query("UPDATE audit_snapshots SET status = 'UNKNOWN' WHERE status = 'PENDING'")
    suspend fun failInterrupted(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(snapshot: AuditSnapshotEntity)

    @Query("UPDATE audit_snapshots SET status = :status, afterStateJson = COALESCE(:afterStateJson, afterStateJson) WHERE id = :snapshotId")
    suspend fun updateStatus(snapshotId: String, status: String, afterStateJson: String?): Int

    @Query("SELECT * FROM audit_snapshots WHERE id = :snapshotId")
    suspend fun getById(snapshotId: String): AuditSnapshotEntity?

    @Query("SELECT * FROM audit_snapshots WHERE sessionId = :sessionId ORDER BY createdAt DESC")
    suspend fun getForSession(sessionId: String): List<AuditSnapshotEntity>

    @Query("SELECT * FROM audit_snapshots ORDER BY createdAt DESC LIMIT 30")
    suspend fun getRecent(): List<AuditSnapshotEntity>

    @Query("SELECT * FROM audit_snapshots WHERE (:sessionId IS NULL OR sessionId=:sessionId) AND (createdAt<:beforeTime OR (createdAt=:beforeTime AND id<:beforeId)) ORDER BY createdAt DESC, id DESC LIMIT :limit")
    suspend fun getPage(sessionId: String?, beforeTime: Long = Long.MAX_VALUE, beforeId: String = "\uffff", limit: Int = 30): List<AuditSnapshotEntity>
}

@Dao
interface SkillDao {
    @Query("SELECT * FROM skills ORDER BY title, id")
    suspend fun getAll(): List<SkillEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(skill: SkillEntity)

    @Query("SELECT * FROM skills WHERE id = :skillId")
    suspend fun getById(skillId: String): SkillEntity?

    @Query("SELECT * FROM skills WHERE enabled = 1 ORDER BY title")
    suspend fun getEnabled(): List<SkillEntity>

    @Query("UPDATE skills SET enabled = :enabled WHERE id = :skillId")
    suspend fun setEnabled(skillId: String, enabled: Boolean): Int
}

@Dao
interface ToolDecisionCacheDao {
    @Query("DELETE FROM tool_decision_cache")
    suspend fun clear()

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun put(entry: ToolDecisionCacheEntity)

    @Query("SELECT * FROM tool_decision_cache WHERE cacheKey = :cacheKey")
    suspend fun getByKey(cacheKey: String): ToolDecisionCacheEntity?

    @Query("UPDATE tool_decision_cache SET hitCount = hitCount + 1 WHERE cacheKey = :cacheKey")
    suspend fun incrementHitCount(cacheKey: String): Int

    @Query("DELETE FROM tool_decision_cache WHERE cacheKey = :cacheKey AND expiresAt <= :nowMs")
    suspend fun deleteIfExpired(cacheKey: String, nowMs: Long): Int

    @Query("DELETE FROM tool_decision_cache WHERE expiresAt <= :nowMs")
    suspend fun deleteExpired(nowMs: Long): Int

    @Transaction
    suspend fun lookupAndIncrement(cacheKey: String, nowMs: Long): ToolDecisionCacheEntity? {
        deleteIfExpired(cacheKey, nowMs)
        val entry = getByKey(cacheKey) ?: return null
        incrementHitCount(cacheKey)
        return entry.copy(hitCount = entry.hitCount + 1)
    }
}

@Dao
interface ApprovalRecordDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(record: ApprovalRecordEntity)

    @Query("SELECT * FROM approval_records WHERE approvalId = :approvalId")
    suspend fun getById(approvalId: String): ApprovalRecordEntity?

    @Query("SELECT * FROM approval_records WHERE decision IS NULL ORDER BY createdAt DESC")
    fun observePending(): Flow<List<ApprovalRecordEntity>>

    @Query("UPDATE approval_records SET decision = :decision, resolvedAt = :resolvedAt WHERE approvalId = :approvalId AND decision IS NULL")
    suspend fun resolve(approvalId: String, decision: String, resolvedAt: Long): Int

    @Query("UPDATE approval_records SET decision = 'TIMEOUT', resolvedAt = :resolvedAt WHERE decision IS NULL")
    suspend fun resolveInterrupted(resolvedAt: Long): Int
}

@Dao
interface ModelProfileDao {
    @Upsert
    suspend fun upsert(profile: ModelProfileEntity)

    @Query("SELECT * FROM model_profiles WHERE id = :profileId")
    suspend fun getById(profileId: String): ModelProfileEntity?

    @Query("SELECT * FROM model_profiles ORDER BY isActive DESC, updatedAt DESC")
    suspend fun getAll(): List<ModelProfileEntity>

    @Query("SELECT * FROM model_profiles WHERE isActive = 1 ORDER BY updatedAt DESC, id ASC LIMIT 1")
    suspend fun getActive(): ModelProfileEntity?

    @Query("UPDATE model_profiles SET isActive = CASE WHEN id = :profileId THEN 1 ELSE 0 END")
    suspend fun setActive(profileId: String)

    @Query("DELETE FROM model_profiles WHERE id = :profileId")
    suspend fun deleteById(profileId: String)
}
