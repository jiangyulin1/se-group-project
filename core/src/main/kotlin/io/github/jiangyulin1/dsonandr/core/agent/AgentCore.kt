package io.github.jiangyulin1.dsonandr.core.agent

import io.github.jiangyulin1.dsonandr.core.channel.PrivilegedChannel
import io.github.jiangyulin1.dsonandr.core.model.AgentEvent
import io.github.jiangyulin1.dsonandr.core.model.ApprovalDecision
import io.github.jiangyulin1.dsonandr.core.model.AuditStatus
import io.github.jiangyulin1.dsonandr.core.model.DevicePrerequisite
import io.github.jiangyulin1.dsonandr.core.model.GateDecision
import io.github.jiangyulin1.dsonandr.core.model.MentionEntity
import io.github.jiangyulin1.dsonandr.core.model.ModelProfile
import io.github.jiangyulin1.dsonandr.core.model.SubAgentResult
import io.github.jiangyulin1.dsonandr.core.model.SubAgentRole
import io.github.jiangyulin1.dsonandr.core.model.SubAgentStatus
import io.github.jiangyulin1.dsonandr.core.model.SubAgentTrace
import io.github.jiangyulin1.dsonandr.core.model.ToolInvocation
import io.github.jiangyulin1.dsonandr.core.model.ToolResult
import io.github.jiangyulin1.dsonandr.core.safety.DeviceResourceArbitrator
import io.github.jiangyulin1.dsonandr.core.safety.GateEvaluationContext
import io.github.jiangyulin1.dsonandr.core.safety.SafetyGate
import io.github.jiangyulin1.dsonandr.core.tools.ToolRegistry
import io.github.jiangyulin1.dsonandr.core.tools.ToolSchema
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import java.util.UUID

/** 当 SafetyGate 触发确认时，挂起等待用户决策的回调契约 */
fun interface ApprovalPrompter {
    suspend fun requestApproval(request: GateDecision.ConfirmRequired): ApprovalDecision
}

/** 每次智能体执行回合的隔离运行环境 */
data class AgentRunEnv(
    val sessionId: String,
    val profile: ModelProfile,
    val apiKey: String,
    val prerequisite: DevicePrerequisite,
    val isForeground: () -> Boolean,
    val sessionWaivers: MutableSet<String>,
    val emitEvent: suspend (AgentEvent) -> Unit,
    val approvalPrompter: ApprovalPrompter,
)

/**
 * 领域子智能体：拥有隔离上下文与受限工具白名单，完成专项子任务后向主控返回结构化结论。
 */
class SubAgent(
    val role: SubAgentRole,
    private val allowedTools: Set<String>,
    private val boundSkillId: String,
    private val llmClient: LlmClient,
    private val toolRegistry: ToolRegistry,
    private val skillLoader: SkillLoader,
    private val gateway: ToolExecutionGateway,
    private val maxSteps: Int = 6,
) {
    suspend fun execute(taskId: String, goal: String, env: AgentRunEnv): SubAgentResult {
        val start = System.currentTimeMillis()
        env.emitEvent(
            AgentEvent.SubAgentUpdated(
                env.sessionId,
                SubAgentTrace(taskId, role, goal, SubAgentStatus.RUNNING, 0L, "开始执行"),
            ),
        )

        val boundSkill = skillLoader.getById(boundSkillId)
        boundSkill?.let { env.emitEvent(AgentEvent.SkillLoaded(env.sessionId,it.id,it.title)) }
        val skillText = boundSkill?.markdownBody.orEmpty()
        val sysPrompt = buildString {
            appendLine("你是专用子智能体 ${role.displayName}。")
            appendLine("设备前提: ${env.prerequisite.deviceModel}, API=${env.prerequisite.androidApiLevel}, Shizuku UID=${env.prerequisite.channelStatus.uid}")
            if (skillText.isNotBlank()) {
                appendLine("遵循规范:\n$skillText")
            }
            appendLine("仅在分配的工具范围内完成任务并返回简明、结构化的实测结论。")
        }

        val history = mutableListOf(
            LlmMessage(role = "system", content = sysPrompt),
            LlmMessage(role = "user", content = goal),
        )
        val schemas = toolRegistry.schemasFor(allowedTools)
        var finalSummary = "未得到有效结果"
        var succeeded = false

        try {
            for (step in 1..maxSteps) {
                var completed: LlmMessage? = null
                llmClient.streamChat(env.profile, env.apiKey, history, schemas).collect { ev ->
                    if (ev is LlmStreamEvent.Completed) completed = ev.message
                }
                val reply = completed ?: break
                history.add(reply)

                if (reply.toolCalls.isEmpty()) {
                    finalSummary = reply.content ?: "子任务完成"
                    succeeded = true
                    break
                }

                for (tc in reply.toolCalls) {
                    val toolRes = if (tc.name !in allowedTools) {
                        ToolResult(false, "ERR_TOOL_SCOPE", "${role.displayName} 无权调用 ${tc.name}")
                    } else {
                        gateway.runToolCall(tc, env)
                    }
                    history.add(
                        LlmMessage(
                            role = "tool",
                            toolCallId = tc.id,
                            content = """{"ok":${toolRes.ok},"error_code":${toolRes.errorCode?.let { "\"$it\"" } ?: "null"},"message":${Json.encodeToString(kotlinx.serialization.serializer<String>(), toolRes.message)}}""",
                        ),
                    )
                }
            }
        } catch (e: Exception) {
            finalSummary = "子智能体异常: ${e.message}"
            succeeded = false
        }

        val elapsed = System.currentTimeMillis() - start
        env.emitEvent(
            AgentEvent.SubAgentUpdated(
                env.sessionId,
                SubAgentTrace(
                    taskId = taskId,
                    role = role,
                    goal = goal,
                    status = if (succeeded) SubAgentStatus.COMPLETED else SubAgentStatus.FAILED,
                    elapsedMs = elapsed,
                    summary = finalSummary.take(160),
                ),
            ),
        )
        return SubAgentResult(taskId, role, succeeded, finalSummary, elapsed)
    }
}

/**
 * 主控协调智能体：实现 Sense-Decide-Act 闭环、Skill 按需加载及多 SubAgent 并发编排。
 */
class CoordinatorAgent(
    private val llmClient: LlmClient,
    private val contextAssembler: ContextAssembler,
    private val toolRegistry: ToolRegistry,
    private val skillLoader: SkillLoader,
    private val gateway: ToolExecutionGateway,
    private val maxSteps: Int = 12,
) {
    private val json = Json { ignoreUnknownKeys = true }

    private val metaLoadSkillSchema = ToolSchema(
        name = "load_skill",
        description = "按需加载指定技能的完整操作规范（perm-audit / storage-clean / log-debug / pkg-deploy-patch）",
        parameters = buildJsonObject {
            put("type", "object")
            putJsonObject("properties") {
                putJsonObject("skill_id") {
                    put("type", "string")
                    put("description", "技能 ID")
                }
            }
            put("required", buildJsonArray { add(kotlinx.serialization.json.JsonPrimitive("skill_id")) })
        },
    )

    private val metaDelegateSchema = ToolSchema(
        name = "delegate_subagents",
        description = "将跨领域复合任务拆解并并行派发给专用子智能体（storage_inspector / permission_auditor / debug_diagnoser / ui_automator / package_ops）",
        parameters = buildJsonObject {
            put("type", "object")
            putJsonObject("properties") {
                putJsonObject("tasks") {
                    put("type", "array")
                    putJsonObject("items") {
                        put("type", "object")
                        putJsonObject("properties") {
                            putJsonObject("role") { put("type", "string") }
                            putJsonObject("goal") { put("type", "string") }
                        }
                    }
                }
            }
            put("required", buildJsonArray { add(kotlinx.serialization.json.JsonPrimitive("tasks")) })
        },
    )

    suspend fun runTurn(
        userPrompt: String,
        history: List<io.github.jiangyulin1.dsonandr.core.model.ChatMessage>,
        mentions: List<MentionEntity>,
        explicitSlashCmd: String?,
        env: AgentRunEnv,
    ): String {
        val loadedSkillIds = mutableSetOf<String>()
        val assembled = contextAssembler.assemble(
            prerequisite = env.prerequisite,
            history = history,
            userPrompt = userPrompt,
            mentions = mentions,
            explicitSlashCmd = explicitSlashCmd,
            maxContextTurns = env.profile.maxContextTurns,
            extraActiveSkillIds = loadedSkillIds,
            modelSignature = "${env.profile.id}|${env.profile.baseUrl}|${env.profile.modelId}",
        )
        assembled.activatedSkills.forEach { s ->
            loadedSkillIds.add(s.id)
            env.emitEvent(AgentEvent.SkillLoaded(env.sessionId, s.id, s.title))
        }

        val conversation = assembled.messages.toMutableList()
        val allSchemas = listOf(metaLoadSkillSchema, metaDelegateSchema) + toolRegistry.schemasFor()
        var finalReply = ""
        val successfulReadTools = mutableListOf<String>()
        var cachePlan = true

        for (step in 1..maxSteps) {
            var completed: LlmMessage? = null
            llmClient.streamChat(env.profile, env.apiKey, conversation, allSchemas).collect { ev ->
                when (ev) {
                    is LlmStreamEvent.ReasoningDelta -> env.emitEvent(AgentEvent.ThinkingDelta(env.sessionId, ev.text))
                    is LlmStreamEvent.ContentDelta -> env.emitEvent(AgentEvent.AssistantDelta(env.sessionId, ev.text))
                    is LlmStreamEvent.Completed -> completed = ev.message
                }
            }
            val msg = completed ?: break
            conversation.add(msg)

            if (msg.toolCalls.isEmpty()) {
                finalReply = msg.content.orEmpty()
                break
            }

            for (tc in msg.toolCalls) {
                val toolOutputText = when (tc.name) {
                    "load_skill" -> handleLoadSkill(tc, loadedSkillIds, env)
                    "delegate_subagents" -> { cachePlan=false; handleDelegateSubAgents(tc, env) }
                    else -> {
                        val res = gateway.runToolCall(tc, env)
                        if (toolRegistry.get(tc.name)?.riskLevel != io.github.jiangyulin1.dsonandr.core.model.RiskLevel.LOW) cachePlan=false
                        if (res.ok && toolRegistry.get(tc.name)?.riskLevel == io.github.jiangyulin1.dsonandr.core.model.RiskLevel.LOW) successfulReadTools += tc.name
                        """{"ok":${res.ok},"error_code":${res.errorCode?.let { "\"$it\"" } ?: "null"},"snapshot_id":${res.snapshotId?.let { "\"$it\"" } ?: "null"},"message":${Json.encodeToString(kotlinx.serialization.serializer<String>(), res.message)}}"""
                    }
                }
                conversation.add(
                    LlmMessage(
                        role = "tool",
                        toolCallId = tc.id,
                        content = toolOutputText,
                    ),
                )
            }
        }
        if (cachePlan) contextAssembler.rememberPlan(assembled,userPrompt,successfulReadTools)
        return finalReply.ifBlank { "任务已执行结束。" }
    }

    private suspend fun handleLoadSkill(
        call: LlmToolCall,
        loadedSkillIds: MutableSet<String>,
        env: AgentRunEnv,
    ): String {
        val args = runCatching { json.parseToJsonElement(call.argumentsJson).jsonObject }.getOrNull()
        val skillId = args?.get("skill_id")?.jsonPrimitive?.contentOrNull
            ?: return """{"ok":false,"message":"缺少 skill_id"}"""
        val skill = skillLoader.getById(skillId)
            ?: return """{"ok":false,"message":"未找到启用的技能: $skillId"}"""
        loadedSkillIds.add(skill.id)
        env.emitEvent(AgentEvent.SkillLoaded(env.sessionId, skill.id, skill.title))
        return """{"ok":true,"skill_id":"${skill.id}","title":"${skill.title}","spec":${Json.encodeToString(kotlinx.serialization.serializer<String>(), skill.markdownBody)}}"""
    }

    private suspend fun handleDelegateSubAgents(call: LlmToolCall, env: AgentRunEnv): String {
        val args = runCatching { json.parseToJsonElement(call.argumentsJson).jsonObject }.getOrNull()
        val tasks = args?.get("tasks")?.jsonArray
            ?: return """{"ok":false,"message":"缺少 tasks 数组"}"""

        val results = coroutineScope {
            tasks.map { elem ->
                async {
                    val obj = elem.jsonObject
                    val roleKey = obj["role"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    val goal = obj["goal"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    val role = SubAgentRole.entries.firstOrNull { it.roleKey == roleKey }
                        ?: SubAgentRole.DEBUG_DIAGNOSER
                    val sub = buildSubAgent(role)
                    sub.execute(UUID.randomUUID().toString(), goal, env)
                }
            }.awaitAll()
        }

        val encoded = results.joinToString(",") { r ->
            """{"role":"${r.role.roleKey}","ok":${r.ok},"elapsed_ms":${r.elapsedMs},"summary":${Json.encodeToString(kotlinx.serialization.serializer<String>(), r.summary)}}"""
        }
        return """{"ok":true,"results":[$encoded]}"""
    }

    fun buildSubAgent(role: SubAgentRole): SubAgent {
        val (tools, skillId) = when (role) {
            SubAgentRole.STORAGE_INSPECTOR ->
                setOf("file_list", "file_stat_storage", "file_read_text", "file_delete") to "storage-clean"
            SubAgentRole.PERMISSION_AUDITOR ->
                setOf("app_perm_inspect", "app_perm_set", "app_op_set", "app_toggle_enabled") to "perm-audit"
            SubAgentRole.DEBUG_DIAGNOSER ->
                setOf("debug_read_logcat", "debug_top_activity", "debug_meminfo") to "log-debug"
            SubAgentRole.UI_AUTOMATOR ->
                setOf("ui_launch_app", "ui_read_screen", "ui_tap", "ui_input", "ui_gesture_key") to "log-debug"
            SubAgentRole.PACKAGE_OPS ->
                setOf("pkg_download_install", "app_perm_inspect", "app_perm_set", "file_read_text", "file_patch_apply") to "pkg-deploy-patch"
        }
        return SubAgent(role, tools, skillId, llmClient, toolRegistry, skillLoader, gateway)
    }
}
