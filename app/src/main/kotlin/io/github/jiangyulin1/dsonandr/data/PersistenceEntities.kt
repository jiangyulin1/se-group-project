package io.github.jiangyulin1.dsonandr.data

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "app_settings")
data class AppSettingEntity(@PrimaryKey val key: String, val valueJson: String, val updatedAt: Long)

@Entity(tableName = "sessions", indices = [Index(value = ["updatedAt"])])
data class SessionEntity(
    @PrimaryKey val id: String,
    val title: String,
    val state: String,
    val activeSubAgentCount: Int = 0,
    val pendingApprovalId: String? = null,
    val updatedAt: Long,
)

@Entity(
    tableName = "chat_messages",
    indices = [Index(value = ["sessionId", "createdAt"])],
    foreignKeys = [
        ForeignKey(
            entity = SessionEntity::class,
            parentColumns = ["id"],
            childColumns = ["sessionId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
data class ChatMessageEntity(
    @PrimaryKey val id: String,
    val sessionId: String,
    val role: String,
    val content: String,
    val mentionsJson: String = "[]",
    val loadedSkillsJson: String = "[]",
    val subAgentTracesJson: String = "[]",
    val createdAt: Long,
)

@Entity(
    tableName = "audit_snapshots",
    indices = [Index(value = ["sessionId"]), Index(value = ["status"]), Index(value = ["createdAt"])],
)
data class AuditSnapshotEntity(
    @PrimaryKey val id: String,
    val sessionId: String,
    val toolName: String,
    val targetEntity: String,
    val riskLevel: String,
    val beforeStateJson: String,
    val afterStateJson: String? = null,
    val rollbackActionJson: String? = null,
    val status: String = "PENDING",
    val createdAt: Long,
)

@Entity(tableName = "skills", indices = [Index(value = ["slashCmd"]), Index(value = ["enabled"])])
data class SkillEntity(
    @PrimaryKey val id: String,
    val slashCmd: String,
    val title: String,
    val triggerSummary: String,
    val markdownBody: String,
    val allowedToolsJson: String = "[]",
    val isBuiltin: Boolean = true,
    val enabled: Boolean = true,
)

@Entity(tableName = "tool_decision_cache", indices = [Index(value = ["expiresAt"])])
data class ToolDecisionCacheEntity(
    @PrimaryKey val cacheKey: String,
    val intentHash: String,
    val contextSignature: String,
    val toolPlanSummary: String,
    val hitCount: Int,
    val expiresAt: Long,
)

@Entity(
    tableName = "approval_records",
    indices = [Index(value = ["sessionId"]), Index(value = ["createdAt"]), Index(value = ["decision"])],
    foreignKeys = [
        ForeignKey(
            entity = SessionEntity::class,
            parentColumns = ["id"],
            childColumns = ["sessionId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
data class ApprovalRecordEntity(
    @PrimaryKey val approvalId: String,
    val sessionId: String,
    val riskLevel: String,
    val foreground: Boolean,
    val previewTitle: String,
    val previewDetail: String,
    val decision: String? = null,
    val createdAt: Long,
    val resolvedAt: Long? = null,
)

@Entity(tableName = "model_profiles", indices = [Index(value = ["isActive"])])
data class ModelProfileEntity(
    @PrimaryKey val id: String,
    val name: String,
    val presetId: String,
    val baseUrl: String,
    val modelId: String,
    val maxContextTurns: Int = 12,
    val isActive: Boolean = false,
    val updatedAt: Long,
)
