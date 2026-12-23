package io.github.jiangyulin1.dsonandr.core.model

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

/** 并行任务会话运行状态机 */
enum class SessionState {
    IDLE,
    PLANNING,
    RUNNING,
    WAITING_LOCK,
    WAITING_APPROVAL,
    COMPLETED,
    CANCELLED,
    FAILED,
}

/** Shizuku 特权守护通道状态机 */
enum class ChannelState {
    NOT_INSTALLED,
    SERVICE_STOPPED,
    UNAUTHORIZED,
    BINDING_DAEMON,
    READY,
}

/** 工具风险等级 */
enum class RiskLevel {
    LOW,
    MEDIUM,
    HIGH,
}

/** 安全门控审批结论 */
enum class ApprovalDecision {
    ALLOW_ONCE,
    ALLOW_FOR_SESSION_DOMAIN,
    DENY,
    TIMEOUT,
}

/** 通用通道状态快照 */
@Serializable
data class ChannelStatus(
    val state: ChannelState,
    val uid: Int? = null,
    val selinuxContext: String? = null,
    val message: String = "",
)

/** Shell 命令行执行结果 */
@Serializable
data class ShellResult(
    val ok: Boolean,
    val exitCode: Int,
    val stdout: String = "",
    val stderr: String = "",
    val timedOut: Boolean = false,
    val errorCode: String? = null,
)

/** 精简界面控件节点 */
@Serializable
data class UiNode(
    val id: Int,
    val role: String,
    val text: String,
    val resourceId: String? = null,
    val clickable: Boolean = false,
    val editable: Boolean = false,
    val isPassword: Boolean = false,
    val centerX: Int,
    val centerY: Int,
    val left: Int? = null,
    val top: Int? = null,
    val right: Int? = null,
    val bottom: Int? = null,
)

/** 当前屏幕控件树快照 */
@Serializable
data class UiNodeTree(
    val ok: Boolean,
    val packageName: String? = null,
    val activityName: String? = null,
    val isSensitiveScreen: Boolean = false,
    val nodes: List<UiNode> = emptyList(),
    val screenshotBase64: String? = null,
    val errorCode: String? = null,
)

/** 输入注入事件抽象 */
sealed interface UiInputEvent {
    data class Tap(val x: Int, val y: Int) : UiInputEvent
    data class Swipe(val x1: Int, val y1: Int, val x2: Int, val y2: Int, val durationMs: Int = 300) : UiInputEvent
    data class Key(val keyCode: Int) : UiInputEvent
    data class TextViaClipboard(val text: String) : UiInputEvent
}

/** `@` 设备实体引用 */
@Serializable
sealed interface MentionEntity {
    val label: String

    @Serializable
    data class AppMention(
        override val label: String,
        val packageName: String,
        val versionName: String = "",
        val targetSdk: Int = 0,
        val permissionSummary: String = "",
    ) : MentionEntity

    @Serializable
    data class PathMention(
        override val label: String,
        val absolutePath: String,
        val isDirectory: Boolean,
        val entryPreview: String = "",
    ) : MentionEntity
}

/** 模块化技能规范描述 (`SKILL.md`) */
@Serializable
data class SkillSpec(
    val id: String,
    val slashCmd: String,
    val title: String,
    val triggerSummary: String,
    val markdownBody: String,
    val allowedTools: Set<String> = emptySet(),
    val isBuiltin: Boolean = true,
    val enabled: Boolean = true,
)

/** L1 前提系统上下文 */
@Serializable
data class DevicePrerequisite(
    val deviceModel: String,
    val androidApiLevel: Int,
    val channelStatus: ChannelStatus,
    val hyperOsSecurityDebuggingHint: Boolean = true,
    val protectedPackages: Set<String> = emptySet(),
    val protectedPathPrefixes: Set<String> = setOf("/data/data", "/system", "/vendor"),
)

/** 模型配置方案 (不含明文 API Key) */
@Serializable
data class ModelProfile(
    val id: String,
    val name: String,
    val presetId: String,
    val baseUrl: String,
    val modelId: String,
    val maxContextTurns: Int = 12,
    val isActive: Boolean = false,
)

/** 统一工具执行返回信封 */
@Serializable
data class ToolResult(
    val ok: Boolean,
    val errorCode: String? = null,
    val message: String,
    val snapshotId: String? = null,
    val truncated: Boolean = false,
    val data: JsonObject? = null,
)

/** 单次工具调用记录 */
@Serializable
data class ToolInvocation(
    val callId: String,
    val toolName: String,
    val arguments: JsonObject,
    val targetEntity: String? = null,
    val isSensitiveUiDetected: Boolean = false,
    val diffPreview: String? = null,
    val riskOverride: RiskLevel? = null,
    val forceConfirmation: Boolean = false,
)

/** 子智能体领域角色 */
enum class SubAgentRole(val roleKey: String, val displayName: String) {
    STORAGE_INSPECTOR("storage_inspector", "StorageInspectorAgent"),
    PERMISSION_AUDITOR("permission_auditor", "PermissionAuditorAgent"),
    DEBUG_DIAGNOSER("debug_diagnoser", "DebugDiagAgent"),
    UI_AUTOMATOR("ui_automator", "UiAutomatorAgent"),
    PACKAGE_OPS("package_ops", "PackageOpsAgent"),
}

enum class SubAgentStatus {
    QUEUED,
    RUNNING,
    WAITING_LOCK,
    WAITING_APPROVAL,
    COMPLETED,
    FAILED,
}

/** 供折叠调度面板渲染的子智能体轨迹 */
@Serializable
data class SubAgentTrace(
    val taskId: String,
    val role: SubAgentRole,
    val goal: String,
    val status: SubAgentStatus,
    val elapsedMs: Long = 0L,
    val summary: String = "",
)

@Serializable
data class SubAgentResult(
    val taskId: String,
    val role: SubAgentRole,
    val ok: Boolean,
    val summary: String,
    val elapsedMs: Long,
)

/** 安全门控判定结论 */
sealed interface GateDecision {
    data object AutoAllow : GateDecision
    data class AllowWithSnapshot(val snapshotId: String) : GateDecision
    data class ConfirmRequired(
        val approvalId: String,
        val sessionId: String,
        val riskLevel: RiskLevel,
        val foreground: Boolean,
        val previewTitle: String,
        val previewDetail: String,
        val snapshotId: String? = null,
        val createdAt: Long = System.currentTimeMillis(),
        val expiresAt: Long = createdAt + 30_000L,
    ) : GateDecision

    data class HardBlock(val errorCode: String, val reason: String) : GateDecision
    data class SensitiveHandoff(val errorCode: String, val reason: String) : GateDecision
}

enum class AuditStatus {
    PENDING,
    APPLIED,
    REJECTED,
    ROLLED_BACK,
    FAILED,
    UNKNOWN,
}

/** Room 审计与回滚快照领域模型 */
@Serializable
data class AuditSnapshotRecord(
    val id: String,
    val sessionId: String,
    val toolName: String,
    val targetEntity: String,
    val riskLevel: RiskLevel,
    val beforeStateJson: String,
    val afterStateJson: String? = null,
    val rollbackActionJson: String? = null,
    val status: AuditStatus = AuditStatus.PENDING,
    val createdAt: Long,
)

enum class ChatRole {
    USER,
    ASSISTANT,
    SYSTEM_NOTICE,
}

@Serializable
data class ChatMessage(
    val id: String,
    val sessionId: String,
    val role: ChatRole,
    val content: String,
    val mentions: List<MentionEntity> = emptyList(),
    val loadedSkills: List<String> = emptyList(),
    val subAgentTraces: List<SubAgentTrace> = emptyList(),
    val createdAt: Long,
)

/** 供抽屉渲染的并行会话摘要 */
@Serializable
data class SessionSummary(
    val sessionId: String,
    val title: String,
    val state: SessionState,
    val activeSubAgentCount: Int = 0,
    val pendingApprovalId: String? = null,
    val updatedAt: Long,
)

/** 智能体运行时向 UI 推送的增量事件 */
sealed interface AgentEvent {
    val sessionId: String

    data class StateChanged(override val sessionId: String, val state: SessionState) : AgentEvent
    data class ThinkingDelta(override val sessionId: String, val delta: String) : AgentEvent
    data class SkillLoaded(override val sessionId: String, val skillId: String, val title: String) : AgentEvent
    data class SubAgentUpdated(override val sessionId: String, val trace: SubAgentTrace) : AgentEvent
    data class ToolStarted(override val sessionId: String, val callId: String, val toolName: String, val target: String?) : AgentEvent
    data class ToolFinished(override val sessionId: String, val callId: String, val toolName: String, val result: ToolResult) : AgentEvent
    data class ApprovalRequested(override val sessionId: String, val request: GateDecision.ConfirmRequired) : AgentEvent
    data class ApprovalResolved(override val sessionId: String, val approvalId: String, val decision: ApprovalDecision) : AgentEvent
    data class AssistantDelta(override val sessionId: String, val delta: String) : AgentEvent
    data class TurnCompleted(override val sessionId: String, val finalText: String) : AgentEvent
    data class ErrorOccurred(override val sessionId: String, val errorCode: String, val message: String) : AgentEvent
}
