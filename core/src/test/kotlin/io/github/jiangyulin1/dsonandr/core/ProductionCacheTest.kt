package io.github.jiangyulin1.dsonandr.core

import io.github.jiangyulin1.dsonandr.core.agent.*
import io.github.jiangyulin1.dsonandr.core.channel.MockShizukuChannel
import io.github.jiangyulin1.dsonandr.core.model.*
import io.github.jiangyulin1.dsonandr.core.safety.*
import io.github.jiangyulin1.dsonandr.core.tools.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.test.runTest
import kotlin.test.*

class ProductionCacheTest {
    private val profile=ModelProfile("p","test","custom","https://example.com","test")
    private val prerequisite=DevicePrerequisite("test",34,ChannelStatus(ChannelState.READY,2000))
    private fun env(id: String="s")=AgentRunEnv(id,profile,"",prerequisite,{true},mutableSetOf(),{},ApprovalPrompter { ApprovalDecision.ALLOW_ONCE })

    @Test fun successfulReadIsCachedButExpiryAndAnyMutationRequireANewObservation() = runTest {
        var now=0L
        val channel=MockShizukuChannel().apply {
            whenListDir("/sdcard/Download",ShellResult(true,0,"original listing"))
            whenCommand("cmd appops get",ShellResult(true,0,"READ_CLIPBOARD: allow"))
        }
        val assembler=ContextAssembler(SkillLoader(),clock={now})
        val gateway=ToolExecutionGateway(BuiltinToolCatalog.createDefaultRegistry(),channel,DefaultSafetyGate(),DeviceResourceArbitrator(),assembler)
        val call=LlmToolCall("read","file_list","""{"path":"/sdcard/Download"}""")
        assertTrue(gateway.runToolCall(call,env()).ok)
        assertTrue("短时缓存" in gateway.runToolCall(call,env()).message)
        assertEquals(1,channel.recordedCommands.count { it.startsWith("ls:") })
        now=5_000
        assertFalse("短时缓存" in gateway.runToolCall(call,env()).message)
        assertEquals(2,channel.recordedCommands.count { it.startsWith("ls:") })
        channel.whenListDir("/sdcard/Download",ShellResult(true,0,"changed listing"))
        assertTrue(gateway.runToolCall(LlmToolCall("write","app_op_set",
            """{"package_name":"com.demo","op":"READ_CLIPBOARD","mode":"ignore"}"""),env()).ok)
        assertEquals("changed listing",gateway.runToolCall(call,env()).message)
        assertEquals(3,channel.recordedCommands.count { it.startsWith("ls:") })
    }

    @Test fun productionCoordinatorStoresAReadPlanThatCanBeReusedByAnotherMatchingSession() = runTest {
        val skills=SkillLoader(); val assembler=ContextAssembler(skills)
        val registry=BuiltinToolCatalog.createDefaultRegistry(); val channel=MockShizukuChannel()
        val gateway=ToolExecutionGateway(registry,channel,DefaultSafetyGate(),DeviceResourceArbitrator(),assembler)
        val seen=mutableListOf<List<LlmMessage>>()
        val client=object : LlmClient {
            override fun streamChat(profile: ModelProfile, apiKey: String, messages: List<LlmMessage>, tools: List<ToolSchema>): Flow<LlmStreamEvent> {
                seen+=messages.toList()
                val message=if (messages.last().role=="user") LlmMessage("assistant",toolCalls=listOf(
                    LlmToolCall("read","file_list","""{"path":"/sdcard/Download"}"""))) else LlmMessage("assistant","读取完成")
                return flowOf(LlmStreamEvent.Completed(message))
            }
            override suspend fun probeConnection(profile: ModelProfile, apiKey: String): ProbeConnectionResult=error("unused")
        }
        val coordinator=CoordinatorAgent(client,assembler,registry,skills,gateway)
        coordinator.runTurn("查看目录",emptyList(),emptyList(),null,env("one"))
        coordinator.runTurn("查看目录",emptyList(),emptyList(),null,env("two"))
        assertTrue(seen[2].first().content.orEmpty().contains("历史成功只读工具顺序：file_list"))
    }

    @Test fun equallySizedMentionListsDoNotSharePlansAcrossDifferentTargetsOrHistories() = runTest {
        var now=0L
        val cache=InMemoryDecisionCacheStore(); val assembler=ContextAssembler(SkillLoader(),cache,clock={now})
        val a=listOf<MentionEntity>(MentionEntity.AppMention("A","com.one"))
        val b=listOf<MentionEntity>(MentionEntity.AppMention("B","com.two"))
        val initial=assembler.assemble(prerequisite,emptyList(),"检查权限",a,null,modelSignature="model-one")
        assembler.rememberPlan(initial,"检查权限",listOf("app_perm_inspect"))
        assertNotNull(assembler.assemble(prerequisite,emptyList(),"检查权限",a,null,modelSignature="model-one").cacheHint)
        assertNull(assembler.assemble(prerequisite,emptyList(),"检查权限",b,null,modelSignature="model-one").cacheHint)
        assertNull(assembler.assemble(prerequisite,emptyList(),"检查权限",a,null,modelSignature="model-two").cacheHint)
        val history=listOf(ChatMessage("m","s",ChatRole.USER,"different history",createdAt=1))
        assertNull(assembler.assemble(prerequisite,history,"检查权限",a,null,modelSignature="model-one").cacheHint)
        now=60_000
        assertNull(assembler.assemble(prerequisite,emptyList(),"检查权限",a,null,modelSignature="model-one").cacheHint)
        assertNull(cache.lookup(initial.cacheKey,now))
    }
}
