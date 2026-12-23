package io.github.jiangyulin1.dsonandr.core

import io.github.jiangyulin1.dsonandr.core.agent.AgentRuntimeCoordinator
import io.github.jiangyulin1.dsonandr.core.agent.ContextAssembler
import io.github.jiangyulin1.dsonandr.core.agent.CoordinatorAgent
import io.github.jiangyulin1.dsonandr.core.agent.LlmClient
import io.github.jiangyulin1.dsonandr.core.agent.LlmMessage
import io.github.jiangyulin1.dsonandr.core.agent.LlmStreamEvent
import io.github.jiangyulin1.dsonandr.core.agent.LlmToolCall
import io.github.jiangyulin1.dsonandr.core.agent.ProbeConnectionResult
import io.github.jiangyulin1.dsonandr.core.agent.SkillLoader
import io.github.jiangyulin1.dsonandr.core.agent.ToolExecutionGateway
import io.github.jiangyulin1.dsonandr.core.channel.MockShizukuChannel
import io.github.jiangyulin1.dsonandr.core.model.AgentEvent
import io.github.jiangyulin1.dsonandr.core.model.ApprovalDecision
import io.github.jiangyulin1.dsonandr.core.model.ChannelState
import io.github.jiangyulin1.dsonandr.core.model.ChannelStatus
import io.github.jiangyulin1.dsonandr.core.model.DevicePrerequisite
import io.github.jiangyulin1.dsonandr.core.model.ModelProfile
import io.github.jiangyulin1.dsonandr.core.model.SessionState
import io.github.jiangyulin1.dsonandr.core.model.ShellResult
import io.github.jiangyulin1.dsonandr.core.safety.DefaultSafetyGate
import io.github.jiangyulin1.dsonandr.core.safety.DeviceResourceArbitrator
import io.github.jiangyulin1.dsonandr.core.tools.BuiltinToolCatalog
import io.github.jiangyulin1.dsonandr.core.tools.ToolSchema
import kotlinx.coroutines.async
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CoordinatorAgentTest {

    private val profile = ModelProfile("p1", "DeepSeek", "deepseek", "https://api.deepseek.com", "deepseek-v4-flash")
    private val prerequisite = DevicePrerequisite(
        deviceModel = "Xiaomi 15",
        androidApiLevel = 35,
        channelStatus = ChannelStatus(ChannelState.READY, uid = 2000),
    )

    private class ScriptedLlmClient(
        private val responder: (messages: List<LlmMessage>, toolNames: Set<String>) -> LlmMessage,
    ) : LlmClient {
        override fun streamChat(
            profile: ModelProfile,
            apiKey: String,
            messages: List<LlmMessage>,
            tools: List<ToolSchema>,
        ): Flow<LlmStreamEvent> = flow {
            val names = tools.map { it.name }.toSet()
            val msg = responder(messages, names)
            msg.content?.let { emit(LlmStreamEvent.ContentDelta(it)) }
            emit(LlmStreamEvent.Completed(msg))
        }

        override suspend fun probeConnection(profile: ModelProfile, apiKey: String) =
            ProbeConnectionResult(true, 200, 12L, true, "OK")
    }

    private fun CoroutineScope.newRuntime(
        llm: LlmClient,
        channel: MockShizukuChannel,
    ): Pair<AgentRuntimeCoordinator, SkillLoader> {
        val loader = SkillLoader().apply {
            registerMarkdown("---\nid: storage-clean\nslash: /存储清理\ntitle: 存储清理\ntrigger: 清理缓存\n---\n先扫后删")
            registerMarkdown("---\nid: perm-audit\nslash: /权限审计\ntitle: 权限审计\ntrigger: 查权限\n---\n先查后改")
        }
        val registry = BuiltinToolCatalog.createDefaultRegistry()
        val assembler = ContextAssembler(loader)
        val arbitrator = DeviceResourceArbitrator()
        val safetyGate = DefaultSafetyGate()
        val gateway = ToolExecutionGateway(registry, channel, safetyGate, arbitrator, assembler)
        val coordinator = CoordinatorAgent(llm, assembler, registry, loader, gateway)
        return AgentRuntimeCoordinator(coordinator, channel, parentScope = this) to loader
    }

    @Test
    fun `coordinator delegates parallel subagents and aggregates findings`() = runTest {
        val channel = MockShizukuChannel().apply {
            whenCommand("cmd appops get 'com.demo.app'", ShellResult(true, 0, "READ_CLIPBOARD: allow"))
        }
        val llm = ScriptedLlmClient { messages, toolNames ->
            val last = messages.last()
            when {
                // Coordinator initial turn -> delegate 2 sub-agents
                "delegate_subagents" in toolNames && last.role == "user" -> LlmMessage(
                    role = "assistant",
                    toolCalls = listOf(
                        LlmToolCall(
                            id = "call_delegate",
                            name = "delegate_subagents",
                            argumentsJson = """{"tasks":[{"role":"storage_inspector","goal":"查看 /sdcard/Download"},{"role":"permission_auditor","goal":"检查 com.demo.app"}]}""",
                        ),
                    ),
                )
                // Storage subagent turn
                "delegate_subagents" !in toolNames && "file_list" in toolNames && last.role == "user" -> LlmMessage(
                    role = "assistant",
                    toolCalls = listOf(LlmToolCall("c_ls", "file_list", """{"path":"/sdcard/Download"}""")),
                )
                // Permission subagent turn
                "delegate_subagents" !in toolNames && "app_perm_inspect" in toolNames && last.role == "user" -> LlmMessage(
                    role = "assistant",
                    toolCalls = listOf(LlmToolCall("c_perm", "app_perm_inspect", """{"package_name":"com.demo.app"}""")),
                )
                // Subagent after tool output
                "delegate_subagents" !in toolNames && last.role == "tool" -> LlmMessage(
                    role = "assistant",
                    content = "子任务观测结果：${last.content}",
                )
                else -> LlmMessage(role = "assistant", content = "汇总完成：目录已扫描且发现 READ_CLIPBOARD=allow")
            }
        }

        val (runtime, _) = newRuntime(llm, channel)
        val events = mutableListOf<AgentEvent>()
        val collectJob = launch { runtime.events.collect { events.add(it) } }

        val s1 = runtime.createSession("复合巡检")
        runtime.foregroundSessionId = s1
        runtime.submitPrompt(s1, "帮我顺便查目录和权限", profile, "k", prerequisite).join()
        collectJob.cancel()

        assertTrue(channel.recordedCommands.any { it.contains("ls:/sdcard/Download") })
        assertTrue(channel.recordedCommands.any { it.contains("cmd appops get 'com.demo.app'") })
        assertTrue(events.any { it is AgentEvent.SubAgentUpdated && it.trace.status.name == "COMPLETED" })
        assertEquals(SessionState.COMPLETED, runtime.sessionSummaries.value.first { it.sessionId == s1 }.state)
    }

    @Test
    fun `background session requests non-disruptive approval and resumes after user confirms`() = runTest {
        val channel = MockShizukuChannel()
        val llm = ScriptedLlmClient { messages, _ ->
            val last = messages.last()
            if (last.role == "user") {
                LlmMessage(
                    role = "assistant",
                    toolCalls = listOf(LlmToolCall("c_del", "file_delete", """{"path":"/sdcard/Download/old.tmp"}""")),
                )
            } else {
                LlmMessage(role = "assistant", content = "已清理 old.tmp")
            }
        }
        val (runtime, _) = newRuntime(llm, channel)
        val fgSession = runtime.createSession("前台会话")
        val bgSession = runtime.createSession("后台清理")
        runtime.foregroundSessionId = fgSession

        val bgJob = runtime.submitPrompt(bgSession, "删掉 old.tmp", profile, "k", prerequisite)

        val approvalReq = runtime.events.first { it is AgentEvent.ApprovalRequested } as AgentEvent.ApprovalRequested
        assertFalse(approvalReq.request.foreground)
        assertEquals(bgSession, approvalReq.sessionId)
        assertEquals(SessionState.WAITING_APPROVAL, runtime.sessionSummaries.value.first { it.sessionId == bgSession }.state)

        runtime.resolveApproval(approvalReq.request.approvalId, ApprovalDecision.ALLOW_ONCE)
        bgJob.join()

        assertTrue(channel.recordedCommands.any { it.contains("rm -rf -- '/sdcard/Download/old.tmp'") })
        assertEquals(SessionState.COMPLETED, runtime.sessionSummaries.value.first { it.sessionId == bgSession }.state)
    }

    @Test
    fun `arbitrator serializes concurrent ui locks and emergency stop aborts channel`() = runTest {
        val channel = MockShizukuChannel(commandDelayMs = 20L)
        val arbitrator = DeviceResourceArbitrator()
        val concurrentCounter = AtomicInteger(0)
        val maxConcurrent = AtomicInteger(0)

        val jobs = (1..3).map {
            async {
                arbitrator.withUiLock {
                    val cur = concurrentCounter.incrementAndGet()
                    maxConcurrent.updateAndGet { prev -> maxOf(prev, cur) }
                    delay(20L)
                    concurrentCounter.decrementAndGet()
                }
            }
        }
        jobs.awaitAll()
        assertEquals(1, maxConcurrent.get())

        val (runtime, _) = newRuntime(
            ScriptedLlmClient { _, _ -> LlmMessage(role = "assistant", content = "done") },
            channel,
        )
        runtime.emergencyStopAllUiTasks()
        assertEquals(1, channel.abortedCount)
    }

    @Test
    fun `getOrCreateEmptySession keeps at most one blank draft and deletion never multiplies drafts`() = runTest {
        val channel = MockShizukuChannel()
        val llm = ScriptedLlmClient { _, _ -> LlmMessage(role = "assistant", content = "已收到") }
        val (runtime, _) = newRuntime(llm, channel)

        val draft1 = runtime.getOrCreateEmptySession("新对话")
        val draft2 = runtime.getOrCreateEmptySession("新对话")
        val draft3 = runtime.getOrCreateEmptySession("新对话")
        assertEquals(draft1, draft2)
        assertEquals(draft1, draft3)
        assertTrue(runtime.isSessionEmpty(draft1))
        assertEquals(1, runtime.sessionSummaries.value.size)

        // Once the draft has real content, a single new draft can be created and reused.
        runtime.submitPrompt(draft1, "你好", profile, "k", prerequisite).join()
        assertFalse(runtime.isSessionEmpty(draft1))

        val nextDraft = runtime.getOrCreateEmptySession("新对话")
        assertTrue(nextDraft != draft1)
        assertEquals(nextDraft, runtime.getOrCreateEmptySession("新对话"))
        assertEquals(2, runtime.sessionSummaries.value.size)

        // Deleting the draft leaves only the real conversation with no duplicate drafts spawned.
        runtime.deleteSession(nextDraft)
        assertEquals(listOf(draft1), runtime.sessionSummaries.value.map { it.sessionId })
    }
}
