package io.github.jiangyulin1.dsonandr.core

import io.github.jiangyulin1.dsonandr.core.agent.*
import io.github.jiangyulin1.dsonandr.core.channel.MockShizukuChannel
import io.github.jiangyulin1.dsonandr.core.model.*
import io.github.jiangyulin1.dsonandr.core.safety.*
import io.github.jiangyulin1.dsonandr.core.tools.BuiltinToolCatalog
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.*

class ApprovalQueueTest {
    @Test fun resolvingOneConcurrentRequestDoesNotClearAnotherInTheSameSession() = runTest {
        val queue = PendingApprovalQueue { testScheduler.currentTime }
        val records = InMemoryApprovalRecordStore()
        val channel = MockShizukuChannel().apply { whenCommand("cmd appops get",ShellResult(true,0,"READ_CLIPBOARD: allow")) }
        val gateway = ToolExecutionGateway(BuiltinToolCatalog.createDefaultRegistry(),channel,DefaultSafetyGate(),
            DeviceResourceArbitrator(),ContextAssembler(SkillLoader()),records,clock={testScheduler.currentTime})
        val env = AgentRunEnv("s",ModelProfile("p","test","custom","https://example.com","test"),"",
            DevicePrerequisite("test",34,ChannelStatus(ChannelState.READY)),{true},mutableSetOf(),{ event ->
                when(event) {
                    is AgentEvent.ApprovalRequested -> queue.register(event.request)
                    is AgentEvent.ApprovalResolved -> queue.remove(event.approvalId)
                    else -> Unit
                }
            },ApprovalPrompter { queue.register(it).await() })
        val first = async { gateway.runToolCall(LlmToolCall("one","app_op_set",
            """{"package_name":"com.one","op":"READ_CLIPBOARD","mode":"ignore"}"""),env) }
        val second = async { gateway.runToolCall(LlmToolCall("two","app_op_set",
            """{"package_name":"com.two","op":"READ_CLIPBOARD","mode":"ignore"}"""),env) }
        runCurrent()
        assertEquals(2,queue.requests.value.size)
        val one = queue.requests.value.single { "com.one" in it.previewDetail }
        val two = queue.requests.value.single { "com.two" in it.previewDetail }
        assertTrue(queue.resolve(two.approvalId,ApprovalDecision.DENY))
        runCurrent()
        assertEquals(listOf(one.approvalId),queue.requests.value.map { it.approvalId })
        assertTrue(queue.resolve(one.approvalId,ApprovalDecision.ALLOW_ONCE))
        assertTrue(first.await().ok)
        assertFalse(second.await().ok)
        assertTrue(queue.requests.value.isEmpty())
        assertEquals(ApprovalDecision.DENY,records.records[two.approvalId]!!.decision)
        assertEquals(ApprovalDecision.ALLOW_ONCE,records.records[one.approvalId]!!.decision)
    }

    @Test fun queueTracksForegroundChangesAndRejectsExpiredOrDuplicateDecisions() = runTest {
        var now = 0L
        val queue = PendingApprovalQueue { now }
        val request = GateDecision.ConfirmRequired("a","s",RiskLevel.HIGH,true,"title","detail",createdAt=0,expiresAt=100)
        val answer = queue.register(request)
        queue.setForeground("s")
        assertTrue(queue.requests.value.single().foreground)
        queue.setForeground(null)
        assertFalse(queue.requests.value.single().foreground)
        now = 100
        assertFalse(queue.resolve("a",ApprovalDecision.ALLOW_ONCE))
        assertEquals(ApprovalDecision.TIMEOUT,answer.await())
        assertFalse(queue.resolve("a",ApprovalDecision.ALLOW_ONCE))
        queue.remove("a")
        assertTrue(queue.requests.value.isEmpty())
    }
}
