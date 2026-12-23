package io.github.jiangyulin1.dsonandr.core.safety

import io.github.jiangyulin1.dsonandr.core.model.AuditSnapshotRecord
import io.github.jiangyulin1.dsonandr.core.model.AuditStatus
import io.github.jiangyulin1.dsonandr.core.model.GateDecision
import io.github.jiangyulin1.dsonandr.core.model.RiskLevel
import io.github.jiangyulin1.dsonandr.core.model.ToolInvocation
import io.github.jiangyulin1.dsonandr.core.tools.AgentTool
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** 安全黑名单与越权路径策略 */
data class BlacklistPolicy(
    val protectedPackages: Set<String> = setOf(
        "com.android.systemui",
        "com.android.settings",
        "com.eg.android.AlipayGphone",
        "com.unionpay",
    ),
    val forbiddenPathPrefixes: Set<String> = setOf(
        "/data/data",
        "/data/user",
        "/system",
        "/vendor",
    ),
) {
    fun isTargetForbidden(target: String?, isWriteOrReadRestricted: Boolean): Boolean {
        if (target.isNullOrBlank()) return false
        val normalized = target.trim().replace('\\', '/')
        val pathSegments = normalized.split('/')
        if (pathSegments.any { it == ".." }) {
            return true
        }
        val canonicalPath = normalizeAbsolutePath(normalized)
        if (canonicalPath != null && forbiddenPathPrefixes.any {
                val prefix = it.replace('\\', '/')
                canonicalPath == prefix || canonicalPath.startsWith("$prefix/")
            }
        ) {
            return true
        }
        if (isWriteOrReadRestricted && protectedPackages.any { it.equals(normalized, ignoreCase = true) }) {
            return true
        }
        return false
    }

    private fun normalizeAbsolutePath(path: String): String? {
        if (!path.startsWith('/')) return null
        val segments = mutableListOf<String>()
        path.split('/').forEach { segment ->
            when (segment) {
                "", "." -> Unit
                ".." -> {
                    if (segments.isNotEmpty()) segments.removeAt(segments.lastIndex)
                }
                else -> segments += segment
            }
        }
        return "/" + segments.joinToString("/")
    }
}

/** 供持久化层（Room DAO）实现的审计快照仓储契约 */
interface AuditSnapshotStore {
    suspend fun save(record: AuditSnapshotRecord)
    suspend fun updateStatus(snapshotId: String, status: AuditStatus, afterStateJson: String? = null)
    suspend fun getById(snapshotId: String): AuditSnapshotRecord?
}

/** 内存默认快照存储（供无数据库单测使用，Android 层由 Room 实现替换） */
class InMemoryAuditSnapshotStore : AuditSnapshotStore {
    private val map = ConcurrentHashMap<String, AuditSnapshotRecord>()

    override suspend fun save(record: AuditSnapshotRecord) {
        map[record.id] = record
    }

    override suspend fun updateStatus(snapshotId: String, status: AuditStatus, afterStateJson: String?) {
        map.computeIfPresent(snapshotId) { _, old ->
            old.copy(status = status, afterStateJson = afterStateJson ?: old.afterStateJson)
        }
    }

    override suspend fun getById(snapshotId: String): AuditSnapshotRecord? = map[snapshotId]
}

data class GateEvaluationContext(
    val sessionId: String,
    val isForegroundSession: Boolean,
    val autoAllowReadOnly: Boolean = true,
    val sessionDomainWaivers: Set<String> = emptySet(),
    val blacklistPolicy: BlacklistPolicy = BlacklistPolicy(),
    val fullAutoAuthorize: Boolean = false,
)

/** 安全门控接口，明确四分支规则决策契约 */
interface SafetyGate {
    suspend fun evaluate(
        tool: AgentTool,
        invocation: ToolInvocation,
        context: GateEvaluationContext,
        beforeStateJson: String = "{}",
        rollbackActionJson: String? = null,
    ): GateDecision

    suspend fun markSnapshotOutcome(snapshotId: String?, status: AuditStatus, afterStateJson: String? = null)
}

/**
 * 确定性四分支安全门控默认实现（对应第 7 号文档白盒控制流图的 7 条独立路径）。
 */
class DefaultSafetyGate(
    private val snapshotStore: AuditSnapshotStore = InMemoryAuditSnapshotStore(),
    private val clock: () -> Long = System::currentTimeMillis,
    private val fullAutoAuthorizeProvider: () -> Boolean = { false },
    private val configurationProvider: suspend () -> SafetyConfiguration = { SafetyConfiguration() },
) : SafetyGate {

    override suspend fun evaluate(
        tool: AgentTool,
        invocation: ToolInvocation,
        context: GateEvaluationContext,
        beforeStateJson: String,
        rollbackActionJson: String?,
    ): GateDecision {
        val target = invocation.targetEntity ?: tool.extractTargetEntity(invocation.arguments)
        val configuration = configurationProvider()
        val policy = configuration.policy(context.blacklistPolicy)
        val risk = invocation.riskOverride ?: tool.riskLevel
        val checkPackageBlacklist = risk != RiskLevel.LOW || tool.name == "ui_launch_app"
        if (policy.isTargetForbidden(target, checkPackageBlacklist)) {
            return GateDecision.HardBlock(
                errorCode = "ERR_SAFETY_BLOCKED_BLACKLIST",
                reason = "目标 [$target] 命中系统核心包、金融应用或受限分区黑名单，已拦截。",
            )
        }

        if (invocation.isSensitiveUiDetected || tool.name == "ui_input" && target == "password") {
            return GateDecision.SensitiveHandoff(
                errorCode = "ERR_SAFETY_SENSITIVE_UI",
                reason = "检测到密码、验证码或支付敏感界面，已暂停自动操作并交还人工接管。",
            )
        }

        if (risk == RiskLevel.LOW) {
            if (context.autoAllowReadOnly && configuration.autoAllowReadOnly) {
                return GateDecision.AutoAllow
            }
            return GateDecision.ConfirmRequired(
                approvalId = UUID.randomUUID().toString(),
                sessionId = context.sessionId,
                riskLevel = RiskLevel.LOW,
                foreground = context.isForegroundSession,
                previewTitle = "确认执行只读工具 ${tool.name}",
                previewDetail = "工具：${tool.name}\n目标：${target ?: "当前环境"}\n参数：${invocation.arguments}\n${invocation.diffPreview.orEmpty()}",
            )
        }

        val snapshotId = UUID.randomUUID().toString()
        snapshotStore.save(
            AuditSnapshotRecord(
                id = snapshotId,
                sessionId = context.sessionId,
                toolName = tool.name,
                targetEntity = target ?: "-",
                riskLevel = risk,
                beforeStateJson = beforeStateJson,
                rollbackActionJson = rollbackActionJson,
                status = AuditStatus.PENDING,
                createdAt = clock(),
            ),
        )

        if (!invocation.forceConfirmation && (context.fullAutoAuthorize || fullAutoAuthorizeProvider() || configuration.fullAutoAuthorize)) {
            return GateDecision.AllowWithSnapshot(snapshotId)
        }

        val domainKey = "${tool.name}:${target.orEmpty()}"
        if (!invocation.forceConfirmation && configuration.allowSessionWaivers && risk == RiskLevel.MEDIUM &&
            context.isForegroundSession &&
            domainKey in context.sessionDomainWaivers
        ) {
            return GateDecision.AllowWithSnapshot(snapshotId)
        }

        val detail = buildString {
            append("工具：${tool.name}\n")
            if (!target.isNullOrBlank()) append("目标：$target\n")
            if (!invocation.diffPreview.isNullOrBlank()) {
                append("差异预览：\n${invocation.diffPreview}\n")
            }
            append("参数：${invocation.arguments}")
        }

        return GateDecision.ConfirmRequired(
            approvalId = UUID.randomUUID().toString(),
            sessionId = context.sessionId,
            riskLevel = risk,
            foreground = context.isForegroundSession,
            previewTitle = if (risk == RiskLevel.HIGH) "高危操作确认" else "变更操作确认",
            previewDetail = detail,
            snapshotId = snapshotId,
        )
    }

    override suspend fun markSnapshotOutcome(snapshotId: String?, status: AuditStatus, afterStateJson: String?) {
        if (snapshotId != null) {
            snapshotStore.updateStatus(snapshotId, status, afterStateJson)
        }
    }
}
