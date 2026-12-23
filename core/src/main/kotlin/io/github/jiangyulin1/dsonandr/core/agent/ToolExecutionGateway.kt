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
    private val configurationProvider: suspend () -> SafetyConfiguration = { SafetyConfiguration() },
) {
    init { require(approvalTimeoutMs > 0) }

    suspend fun runToolCall(call: LlmToolCall, env: AgentRunEnv): ToolResult = runCheckedCall(call, env, false)

    private suspend fun runCheckedCall(call: LlmToolCall, env: AgentRunEnv, rawOrigin: Boolean): ToolResult {
        val tool = toolRegistry.get(call.name)
            ?: return ToolResult(false, "ERR_UNKNOWN_TOOL", "未注册的工具: " + call.name)
        var args = try {
            Json.parseToJsonElement(call.argumentsJson).jsonObject
        } catch (_: Exception) {
            return ToolResult(false, "ERR_INVALID_ARGS", "工具参数必须是 JSON 对象")
        }
        val rawPlan = if (tool.name == "shizuku_raw_shell") try {
            RawShellPolicy.check(requireNotNull(args["command"]?.jsonPrimitive?.contentOrNull))
        } catch (e: Exception) {
            return ToolResult(false, "ERR_RAW_COMMAND_POLICY", e.message ?: "无法校验命令")
        } else null
        if (rawPlan?.toolName != null) {
            return runCheckedCall(call.copy(name = rawPlan.toolName, argumentsJson = rawPlan.arguments.toString()), env, true)
        }
        var target = try {
            rawPlan?.target ?: tool.extractTargetEntity(args)
        } catch (_: Exception) {
            return ToolResult(false, "ERR_INVALID_ARGS", "目标参数格式错误")
        }
        val pathKey = when (tool.name) {
            "file_list", "file_read_text", "file_patch_apply", "file_delete" -> "path"
            "file_stat_storage" -> "root_path"
            "pkg_download_install" -> "apk_path"
            else -> null
        }
        if (pathKey != null || rawPlan?.pathArgument != null) {
            val original = target ?: return ToolResult(false, "ERR_INVALID_ARGS", "缺少目标路径")
            if (BlacklistPolicy().isTargetForbidden(original, true)) return ToolResult(false, "ERR_SAFETY_BLOCKED_BLACKLIST", "操作路径受保护")
            val resolved = channel.resolvePathJson(original)
            if (!resolved.ok || !resolved.stdout.startsWith('/') || BlacklistPolicy().isTargetForbidden(resolved.stdout, true)) {
                return ToolResult(false, "ERR_SAFETY_BLOCKED_PATH", "无法解析安全目标路径")
            }
            target = resolved.stdout
            args = if (pathKey != null) JsonObject(args + (pathKey to JsonPrimitive(target))) else {
                val words = requireNotNull(rawPlan).tokens.toMutableList()
                words[requireNotNull(rawPlan.pathArgument)] = target
                JsonObject(args + ("command" to JsonPrimitive(words.joinToString(" ") { ShellArguments.quote(it) })))
            }
        }
        approvalStore.initialize()
        env.emitEvent(AgentEvent.ToolStarted(env.sessionId, call.id, tool.name, target))
        var snapshotId: String? = null
        var executionStarted = false
        val result = try {
            arbitrator.withResourceLock(tool.lockKind, target) {
                val policy = configurationProvider().policy()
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
                val uiAssessment = screen?.let { UiSafetyGuard.assess(it, tool.name, args, policy) }
                val sensitive = uiAssessment?.sensitive == true
                // Sensitive input must reach the handoff branch before collecting any mutation state.
                val prepared = if (screen != null) PreparedMutation(Json.encodeToString(UiNodeTree.serializer(), screen), arguments = args)
                else if ((tool.riskLevel != RiskLevel.LOW || rawOrigin) && !sensitive) {
                    MutationAudit(channel).prepare(tool.name, args)
                } else PreparedMutation("{}", arguments = args)
                val invocation = ToolInvocation(
                    callId = call.id, toolName = tool.name, arguments = args, targetEntity = target,
                    isSensitiveUiDetected = sensitive,
                    diffPreview = prepared.preview ?: uiAssessment?.preview?.takeIf { it.isNotBlank() },
                    riskOverride = if (uiAssessment?.confirmation == true || rawOrigin) RiskLevel.HIGH else null,
                    forceConfirmation = uiAssessment?.confirmation == true || rawOrigin || tool.name == "shizuku_raw_shell",
                )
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
                        val startedAt = clock()
                        val request = decision.copy(createdAt = startedAt, expiresAt = startedAt + approvalTimeoutMs)
                        approvalStore.save(request, startedAt)
                        var answer = ApprovalDecision.DENY
                        try {
                            env.emitEvent(AgentEvent.ApprovalRequested(env.sessionId, request))
                            answer = withTimeoutOrNull((request.expiresAt - clock()).coerceAtLeast(1L)) {
                                env.approvalPrompter.requestApproval(request)
                            } ?: ApprovalDecision.TIMEOUT
                        } finally {
                            withContext(NonCancellable) {
                                try { approvalStore.resolve(request.approvalId, answer, clock()) }
                                finally { env.emitEvent(AgentEvent.ApprovalResolved(env.sessionId, request.approvalId, answer)) }
                            }
                        }
                        when (answer) {
                            ApprovalDecision.DENY, ApprovalDecision.TIMEOUT -> {
                                safetyGate.markSnapshotOutcome(snapshotId, AuditStatus.REJECTED)
                                return@withResourceLock ToolResult(false, "ERR_SAFETY_USER_DENIED",
                                    if (answer == ApprovalDecision.TIMEOUT) "审批已超时取消" else "操作已被用户拒绝")
                            }
                            ApprovalDecision.ALLOW_FOR_SESSION_DOMAIN -> {
                                if (request.riskLevel == RiskLevel.MEDIUM && tool.riskLevel == RiskLevel.MEDIUM && target != null) {
                                    env.sessionWaivers.add(tool.name + ":" + target)
                                }
                            }
                            ApprovalDecision.ALLOW_ONCE -> Unit
                        }
                    }
                }
                if (screen != null) {
                    val current = channel.dumpUiTreeJson()
                    if (!current.ok || UiSafetyGuard.fingerprint(current) != UiSafetyGuard.fingerprint(screen)) {
                        safetyGate.markSnapshotOutcome(snapshotId, AuditStatus.REJECTED)
                        return@withResourceLock ToolResult(false, "ERR_UI_CHANGED", "界面已变化，已停止本次输入，请重新核对目标")
                    }
                }
                val audit = MutationAudit(channel)
                val latestPolicy = configurationProvider().policy()
                if (screen != null && UiSafetyGuard.assess(screen,tool.name,args,latestPolicy).sensitive) {
                    safetyGate.markSnapshotOutcome(snapshotId,AuditStatus.REJECTED)
                    return@withResourceLock ToolResult(false,"ERR_SAFETY_SENSITIVE_UI","界面或受保护应用策略已变化，请人工接管")
                }
                if (latestPolicy.isTargetForbidden(target,tool.riskLevel != RiskLevel.LOW || tool.name == "ui_launch_app")) {
                    safetyGate.markSnapshotOutcome(snapshotId,AuditStatus.REJECTED)
                    return@withResourceLock ToolResult(false,"ERR_SAFETY_BLOCKED_BLACKLIST","安全策略已更新，目标受保护")
                }
                if (!audit.unchanged(prepared)) {
                    safetyGate.markSnapshotOutcome(snapshotId, AuditStatus.REJECTED)
                    return@withResourceLock ToolResult(false, "ERR_TARGET_CHANGED", "审批期间目标状态已变化，请重新核对真实变更预览")
                }
                val mutating = tool.riskLevel != RiskLevel.LOW || tool.name in setOf("ui_launch_app","ui_tap","ui_input","ui_gesture_key") || rawOrigin
                if (!mutating) contextAssembler.cachedObservation(tool.name,args,env)?.let { return@withResourceLock it }
                val cacheGeneration = contextAssembler.cacheGeneration()
                if (mutating) contextAssembler.beginMutation()
                executionStarted = true
                val raw = try { tool.execute(prepared.arguments, channel) }
                finally { if (mutating) withContext(NonCancellable) { contextAssembler.endMutation() } }
                if (!mutating) contextAssembler.rememberObservation(tool.name,args,env,raw,cacheGeneration)
                val plan = prepared.rollbackActionJson?.let { Json.decodeFromString<RollbackPlan>(it) }
                val verified = raw.ok && when {
                    plan != null -> audit.matchesExpected(plan)
                    tool.name == "file_delete" -> channel.inspectPathJson(requireNotNull(target)).let { it.ok && !it.exists }
                    else -> true
                }
                safetyGate.markSnapshotOutcome(snapshotId,
                    if (verified) AuditStatus.APPLIED else AuditStatus.UNKNOWN,
                    buildJsonObject {
                        put("ok", raw.ok)
                        put("verified", verified)
                        put("message", raw.message)
                        raw.errorCode?.let { put("errorCode", it) }
                    }.toString(),
                )
                if (raw.ok && !verified) raw.copy(ok = false, errorCode = "ERR_OUTCOME_UNKNOWN", message = "命令已返回，但目标状态未能核实，请查看审计记录") else raw
            }
        } catch (e: CancellationException) {
            withContext(NonCancellable) {
                safetyGate.markSnapshotOutcome(snapshotId, if (executionStarted) AuditStatus.UNKNOWN else AuditStatus.FAILED)
            }
            throw e
        } catch (e: Exception) {
            safetyGate.markSnapshotOutcome(snapshotId, if (executionStarted) AuditStatus.UNKNOWN else AuditStatus.FAILED)
            ToolResult(false, "ERR_SAFETY_PREPARATION_FAILED", e.message ?: "状态采集或执行失败，已停止操作")
        }
        val (message, truncated) = contextAssembler.truncateToolOutput(result.message)
        val finalResult = result.copy(snapshotId = snapshotId, message = message, truncated = truncated)
        env.emitEvent(AgentEvent.ToolFinished(env.sessionId, call.id, tool.name, finalResult))
        return finalResult
    }
}
