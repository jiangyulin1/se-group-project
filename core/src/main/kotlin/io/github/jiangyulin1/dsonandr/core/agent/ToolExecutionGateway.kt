package io.github.jiangyulin1.dsonandr.core.agent

import io.github.jiangyulin1.dsonandr.core.channel.PrivilegedChannel
import io.github.jiangyulin1.dsonandr.core.model.*
import io.github.jiangyulin1.dsonandr.core.safety.*
import io.github.jiangyulin1.dsonandr.core.tools.ToolRegistry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.*

/** Hold the target resource across state capture, approval, execution and outcome recording. */
class ToolExecutionGateway(
    private val toolRegistry: ToolRegistry,
    private val channel: PrivilegedChannel,
    private val safetyGate: SafetyGate,
    private val arbitrator: DeviceResourceArbitrator,
    private val contextAssembler: ContextAssembler,
    private val approvalStore: ApprovalRecordStore = InMemoryApprovalRecordStore(),
    private val approvalTimeoutMs: Long = 30_000L,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    init { require(approvalTimeoutMs > 0) }

    suspend fun runToolCall(call: LlmToolCall, env: AgentRunEnv): ToolResult {
        val tool = toolRegistry.get(call.name)
            ?: return ToolResult(false, "ERR_UNKNOWN_TOOL", "未注册的工具: " + call.name)
        val args = try {
            Json.parseToJsonElement(call.argumentsJson).jsonObject
        } catch (_: Exception) {
            return ToolResult(false, "ERR_INVALID_ARGS", "工具参数必须是 JSON 对象")
        }
        val target = try {
            tool.extractTargetEntity(args)
        } catch (_: Exception) {
            return ToolResult(false, "ERR_INVALID_ARGS", "目标参数格式错误")
        }
        approvalStore.initialize()
        env.emitEvent(AgentEvent.ToolStarted(env.sessionId, call.id, tool.name, target))
        var snapshotId: String? = null
        val result = try {
            arbitrator.withResourceLock(tool.lockKind, target) {
                val policy = BlacklistPolicy()
                val protectedTarget = policy.isTargetForbidden(target,
                    tool.riskLevel != RiskLevel.LOW || tool.name == "ui_launch_app")
                if (protectedTarget) {
                    return@withResourceLock ToolResult(false, "ERR_SAFETY_BLOCKED_BLACKLIST", "操作目标受安全策略保护")
                }

                // Probe immediately before input while holding UI_SCREEN; never rely on LLM text.
                val screen = if (tool.name in setOf("ui_tap", "ui_input", "ui_gesture_key")) {
                    channel.dumpUiTreeJson()
                } else null
                if (screen != null && !screen.ok) {
                    return@withResourceLock ToolResult(false, "ERR_UI_DUMP_FAILED", "无法确认当前界面安全，已暂停输入")
                }
                val sensitive = screen?.isSensitiveScreen == true ||
                    screen?.nodes?.any { it.isPassword } == true ||
                    screen?.packageName?.let { policy.isTargetForbidden(it, true) } == true
                val invocation = ToolInvocation(
                    callId = call.id, toolName = tool.name, arguments = args, targetEntity = target,
                    isSensitiveUiDetected = sensitive,
                    diffPreview = args["diff_summary"]?.jsonPrimitive?.contentOrNull,
                )
                // Sensitive input must reach the handoff branch before collecting any mutation state.
                val prepared = if (tool.riskLevel != RiskLevel.LOW && !sensitive) {
                    MutationAudit(channel).prepare(tool.name, args)
                } else PreparedMutation("{}", arguments = args)
                val decision = safetyGate.evaluate(
                    tool, invocation,
                    GateEvaluationContext(env.sessionId, env.isForeground(), sessionDomainWaivers = env.sessionWaivers.toSet()),
                    prepared.beforeStateJson, prepared.rollbackActionJson,
                )
                when (decision) {
                    is GateDecision.HardBlock ->
                        return@withResourceLock ToolResult(false, decision.errorCode, decision.reason)
                    is GateDecision.SensitiveHandoff ->
                        return@withResourceLock ToolResult(false, decision.errorCode, decision.reason)
                    GateDecision.AutoAllow -> Unit
                    is GateDecision.AllowWithSnapshot -> snapshotId = decision.snapshotId
                    is GateDecision.ConfirmRequired -> {
                        snapshotId = decision.snapshotId
                        approvalStore.save(decision, clock())
                        var answer = ApprovalDecision.DENY
                        try {
                            env.emitEvent(AgentEvent.ApprovalRequested(env.sessionId, decision))
                            answer = withTimeoutOrNull(approvalTimeoutMs) {
                                env.approvalPrompter.requestApproval(decision)
                            } ?: ApprovalDecision.TIMEOUT
                        } finally {
                            withContext(NonCancellable) {
                                approvalStore.resolve(decision.approvalId, answer, clock())
                            }
                        }
                        when (answer) {
                            ApprovalDecision.DENY, ApprovalDecision.TIMEOUT -> {
                                safetyGate.markSnapshotOutcome(snapshotId, AuditStatus.REJECTED)
                                return@withResourceLock ToolResult(false, "ERR_SAFETY_USER_DENIED",
                                    if (answer == ApprovalDecision.TIMEOUT) "审批已超时取消" else "操作已被用户拒绝")
                            }
                            ApprovalDecision.ALLOW_FOR_SESSION_DOMAIN -> {
                                if (tool.riskLevel == RiskLevel.MEDIUM && target != null) {
                                    env.sessionWaivers.add(tool.name + ":" + target)
                                }
                            }
                            ApprovalDecision.ALLOW_ONCE -> Unit
                        }
                    }
                }
                val raw = tool.execute(prepared.arguments, channel)
                safetyGate.markSnapshotOutcome(snapshotId,
                    if (raw.ok) AuditStatus.APPLIED else AuditStatus.FAILED,
                    buildJsonObject {
                        put("ok", raw.ok)
                        put("message", raw.message)
                        raw.errorCode?.let { put("errorCode", it) }
                    }.toString(),
                )
                raw
            }
        } catch (e: CancellationException) {
            withContext(NonCancellable) {
                safetyGate.markSnapshotOutcome(snapshotId, AuditStatus.FAILED)
            }
            throw e
        } catch (e: Exception) {
            safetyGate.markSnapshotOutcome(snapshotId, AuditStatus.FAILED)
            ToolResult(false, "ERR_SAFETY_PREPARATION_FAILED", e.message ?: "状态采集或执行失败，已停止操作")
        }
        val (message, truncated) = contextAssembler.truncateToolOutput(result.message)
        val finalResult = result.copy(snapshotId = snapshotId, message = message, truncated = truncated)
        env.emitEvent(AgentEvent.ToolFinished(env.sessionId, call.id, tool.name, finalResult))
        return finalResult
    }
}
