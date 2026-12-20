package io.github.jiangyulin1.dsonandr.core

import io.github.jiangyulin1.dsonandr.core.agent.*
import io.github.jiangyulin1.dsonandr.core.channel.MockShizukuChannel
import io.github.jiangyulin1.dsonandr.core.model.*
import io.github.jiangyulin1.dsonandr.core.safety.*
import io.github.jiangyulin1.dsonandr.core.tools.BuiltinToolCatalog
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.*
import kotlin.test.*

class ToolBoundaryTest {
    private val profile = ModelProfile("p", "test", "custom", "https://example.com", "test")
    private fun screen(label: String) = UiNodeTree(true, packageName = "com.demo", nodes = listOf(
        UiNode(1,"按钮",label,clickable=true,centerX=50,centerY=50,left=0,top=0,right=100,bottom=100)))
    private fun gateway(channel: MockShizukuChannel, fullAuto: Boolean = false) = ToolExecutionGateway(
        BuiltinToolCatalog.createDefaultRegistry(),channel,DefaultSafetyGate(fullAutoAuthorizeProvider={fullAuto}),
        DeviceResourceArbitrator(),ContextAssembler(SkillLoader()))
    private fun env(approval: suspend (GateDecision.ConfirmRequired) -> ApprovalDecision) = AgentRunEnv(
        "s",profile,"",DevicePrerequisite("test",34,ChannelStatus(ChannelState.READY)),{true},mutableSetOf(),{},
        ApprovalPrompter { approval(it) })

    @Test fun destructiveButtonRequiresConfirmationEvenInAutomaticMode() = runTest {
        val channel = MockShizukuChannel().apply { scriptedUiTree = screen("删除记录") }
        var requests = 0
        val result = gateway(channel,true).runToolCall(LlmToolCall("c","ui_tap","""{"x":50,"y":50}"""),env {
            requests++; assertEquals(RiskLevel.HIGH,it.riskLevel); assertTrue("删除记录" in it.previewDetail)
            ApprovalDecision.DENY
        })
        assertFalse(result.ok)
        assertEquals(1,requests)
        assertTrue(channel.recordedInputs.isEmpty())
    }

    @Test fun changedScreenAfterApprovalNeverReceivesTheOldCoordinates() = runTest {
        val channel = MockShizukuChannel().apply { scriptedUiTree = screen("卸载应用") }
        val result = gateway(channel).runToolCall(LlmToolCall("c","ui_tap","""{"x":50,"y":50}"""),env {
            channel.scriptedUiTree = screen("完全不同的页面")
            ApprovalDecision.ALLOW_ONCE
        })
        assertEquals("ERR_UI_CHANGED",result.errorCode)
        assertTrue(channel.recordedInputs.isEmpty())
    }

    @Test fun ordinaryClickableNodeDoesNotRequestApproval() = runTest {
        val channel = MockShizukuChannel().apply { scriptedUiTree = screen("下一页") }
        val result = gateway(channel).runToolCall(LlmToolCall("c","ui_tap","""{"x":50,"y":50}"""),env {
            fail("ordinary click should not request approval")
        })
        assertTrue(result.ok)
        assertEquals(1,channel.recordedInputs.size)
    }

    @Test fun filesystemAliasIntoProtectedPathIsRejectedBeforeExecution() = runTest {
        val channel = MockShizukuChannel().apply { resolvedPaths["/sdcard/link"] = "/data/user/0/com.demo/private" }
        val result = gateway(channel).runToolCall(LlmToolCall("c","file_read_text","""{"path":"/sdcard/link"}"""),env { fail("must not approve") })
        assertEquals("ERR_SAFETY_BLOCKED_PATH",result.errorCode)
        assertTrue(channel.recordedCommands.isEmpty())
    }

    @Test fun rawMutationsAreTranslatedAndStillRequireApproval() = runTest {
        val channel = MockShizukuChannel().apply { whenCommand("cmd appops get",ShellResult(true,0,"READ_CLIPBOARD: allow")) }
        var requests = 0
        val result = gateway(channel,true).runToolCall(LlmToolCall("c","shizuku_raw_shell",
            """{"command":"cmd appops set com.demo READ_CLIPBOARD ignore"}"""),env {
            requests++; assertTrue("app_op_set" in it.previewDetail); ApprovalDecision.DENY
        })
        assertEquals(1,requests)
        assertFalse(result.ok)
        assertFalse(channel.recordedCommands.any { it.startsWith("cmd appops set") })
    }

    @Test fun rawCommandGrammarRejectsUninspectableExecutionAndProtectsTargets() {
        for (command in listOf("sh -c id", "id; getprop", "cat /data/data/com.demo/private", "unknown-command")) {
            assertFails { RawShellPolicy.check(command) }
        }
        val plan = RawShellPolicy.check("cat '/sdcard/path with spaces/file.txt'")
        assertEquals("/sdcard/path with spaces/file.txt",plan.target)
        assertEquals("'cat' '/sdcard/path with spaces/file.txt'",plan.command)
        assertEquals("'a'\\''b'",ShellArguments.quote("a'b"))
    }
}
