package io.github.jiangyulin1.dsonandr.core

import io.github.jiangyulin1.dsonandr.core.agent.*
import io.github.jiangyulin1.dsonandr.core.channel.MockShizukuChannel
import io.github.jiangyulin1.dsonandr.core.model.*
import io.github.jiangyulin1.dsonandr.core.safety.*
import io.github.jiangyulin1.dsonandr.core.tools.BuiltinToolCatalog
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlin.test.*

class SafetyIntegrationTest {
    private val profile = ModelProfile("p","test","custom","https://example.com","test")
    private val prerequisite = DevicePrerequisite("test",34,ChannelStatus(ChannelState.READY))
    private val snapshots = InMemoryAuditSnapshotStore()
    private val approvals = InMemoryApprovalRecordStore()
    private val locks = DeviceResourceArbitrator()

    private fun gateway(channel: MockShizukuChannel, fullAuto: Boolean = false) = ToolExecutionGateway(
        BuiltinToolCatalog.createDefaultRegistry(), channel,
        DefaultSafetyGate(snapshots, fullAutoAuthorizeProvider = { fullAuto }), locks,
        ContextAssembler(SkillLoader()), approvals, approvalTimeoutMs = 100,
    )
    private fun env(approve: suspend () -> ApprovalDecision = { ApprovalDecision.ALLOW_ONCE }) = AgentRunEnv(
        "s",profile,"",prerequisite,{ true },mutableSetOf(),{},
        ApprovalPrompter { approve() },
    )

    @Test
    fun sensitiveScreenDetectedByGatewayNeverReceivesInputEvenWithFullAuthorization() = runTest {
        val channel = MockShizukuChannel()
        channel.scriptedUiTree = UiNodeTree(ok=true,isSensitiveScreen=true)
        val result = gateway(channel, fullAuto=true).runToolCall(
            LlmToolCall("c","ui_input","""{"text":"secret"}"""),env())
        assertEquals("ERR_SAFETY_SENSITIVE_UI",result.errorCode)
        assertTrue(channel.recordedInputs.isEmpty())
        assertEquals(listOf("dumpUiTree"),channel.recordedCommands.toList())
    }

    @Test
    fun unreadableScreenAndProtectedForegroundBothPreventClicks() = runTest {
        val channel = MockShizukuChannel()
        val gate = gateway(channel)
        channel.scriptedUiTree = UiNodeTree(ok=false)
        assertEquals("ERR_UI_DUMP_FAILED",
            gate.runToolCall(LlmToolCall("c1","ui_tap","""{"x":1,"y":2}"""),env()).errorCode)
        channel.scriptedUiTree = UiNodeTree(ok=true,packageName="com.eg.android.AlipayGphone")
        assertEquals("ERR_SAFETY_SENSITIVE_UI",
            gate.runToolCall(LlmToolCall("c2","ui_tap","""{"x":1,"y":2}"""),env()).errorCode)
        assertTrue(channel.recordedInputs.isEmpty())
    }

    @Test
    fun ordinaryScreenAllowsInputAfterProbe() = runTest {
        val channel = MockShizukuChannel()
        val result = gateway(channel).runToolCall(
            LlmToolCall("c","ui_input","""{"text":"hello"}"""),env())
        assertTrue(result.ok)
        assertEquals(listOf("dumpUiTree", "dumpUiTree"),channel.recordedCommands.toList())
        assertEquals(UiInputEvent.TextViaClipboard("hello"),channel.recordedInputs.single())
    }

    @Test
    fun appOpChangeStoresOriginalStateApprovalAndVerifiedRollback() = runTest {
        val channel = MockShizukuChannel().apply {
            whenCommand("cmd appops get",ShellResult(true,0,"READ_CLIPBOARD: allow"))
        }
        val result = gateway(channel).runToolCall(
            LlmToolCall("c","app_op_set",
                """{"package_name":"com.demo","op":"READ_CLIPBOARD","mode":"ignore"}"""),env())
        assertTrue(result.ok)
        val record = assertNotNull(snapshots.getById(assertNotNull(result.snapshotId)))
        val plan = Json.decodeFromString<RollbackPlan>(assertNotNull(record.rollbackActionJson))
        assertEquals("allow",plan.previous)
        assertEquals(AuditStatus.APPLIED,record.status)
        assertEquals(ApprovalDecision.ALLOW_ONCE,approvals.records.values.single().decision)
        assertTrue(AuditRecoveryService(snapshots,channel,locks).rollback(record.id).ok)
        assertEquals(AuditStatus.ROLLED_BACK,snapshots.getById(record.id)!!.status)
        assertTrue(channel.recordedCommands.any { it.startsWith("cmd appops set") && it.endsWith("'allow'") })
    }

    @Test
    fun failedStateCapturePreventsMutation() = runTest {
        val channel = MockShizukuChannel().apply {
            whenCommand("cmd appops get",ShellResult(false,1,stderr="denied"))
        }
        val result = gateway(channel).runToolCall(
            LlmToolCall("c","app_op_set",
                """{"package_name":"com.demo","op":"READ_CLIPBOARD","mode":"ignore"}"""),env())
        assertFalse(result.ok)
        assertFalse(channel.recordedCommands.any { it.startsWith("cmd appops set") })
        assertTrue(approvals.records.isEmpty())
    }

    @Test
    fun approvalTimeoutIsRecordedAndDoesNotExecuteTheChange() = runTest {
        val channel = MockShizukuChannel()
        val result = gateway(channel).runToolCall(
            LlmToolCall("c","file_delete","""{"path":"/sdcard/Download/demo"}"""),
            env { awaitCancellation() })
        assertEquals("ERR_SAFETY_USER_DENIED",result.errorCode)
        assertEquals(ApprovalDecision.TIMEOUT,approvals.records.values.single().decision)
        assertEquals(AuditStatus.REJECTED,snapshots.getById(assertNotNull(result.snapshotId))!!.status)
        assertTrue(channel.recordedCommands.isEmpty())
    }

    @Test
    fun rejectedApprovalLeavesNoAppliedMutation() = runTest {
        val channel = MockShizukuChannel()
        val result = gateway(channel).runToolCall(
            LlmToolCall("c","file_delete","""{"path":"/sdcard/Download/demo"}"""),
            env { ApprovalDecision.DENY })
        assertEquals(ApprovalDecision.DENY,approvals.records.values.single().decision)
        assertEquals(AuditStatus.REJECTED,snapshots.getById(assertNotNull(result.snapshotId))!!.status)
        assertTrue(channel.recordedCommands.isEmpty())
    }

    @Test
    fun successiveFileEditsHaveDistinctBackupsAndMissingBackupCannotSucceed() = runTest {
        val channel = MockShizukuChannel().apply {
            whenCommand("if [ -f",ShellResult(true,0,"exists"))
            whenCommand("test -f",ShellResult(false,1,stderr="missing backup"))
        }
        val gate = gateway(channel)
        val first = gate.runToolCall(LlmToolCall("c1","file_patch_apply",
            """{"path":"/sdcard/demo.conf","new_content":"one"}"""),env())
        val second = gate.runToolCall(LlmToolCall("c2","file_patch_apply",
            """{"path":"/sdcard/demo.conf","new_content":"two"}"""),env())
        assertTrue(first.ok)
        assertTrue(second.ok)
        assertEquals(2,channel.recordedFileWrites.map { it.third }.toSet().size)
        val id = assertNotNull(second.snapshotId)
        val result = AuditRecoveryService(snapshots,channel,locks).rollback(id)
        assertFalse(result.ok)
        assertEquals(AuditStatus.APPLIED,snapshots.getById(id)!!.status)
        assertTrue(channel.recordedCommands.last().contains("cmp -s"))
    }

    @Test
    fun cancellingApprovalClosesRecordAndDoesNotLeavePendingSnapshot() = runTest {
        val channel = MockShizukuChannel()
        val gate = gateway(channel)
        val job = launch {
            gate.runToolCall(LlmToolCall("c","file_delete","""{"path":"/sdcard/Download/demo"}"""),
                env { awaitCancellation() })
        }
        runCurrent()
        val request = approvals.records.values.single().request
        job.cancelAndJoin()
        assertEquals(ApprovalDecision.DENY,approvals.records.values.single().decision)
        assertEquals(AuditStatus.FAILED,snapshots.getById(assertNotNull(request.snapshotId))!!.status)
        assertTrue(channel.recordedCommands.isEmpty())
    }

    @Test
    fun failedRollbackVerificationKeepsAppliedStatus() = runTest {
        val channel = MockShizukuChannel().apply {
            whenCommand("cmd appops get",ShellResult(true,0,"READ_CLIPBOARD: allow"))
        }
        val result = gateway(channel,fullAuto=true).runToolCall(LlmToolCall("c","app_op_set",
            """{"package_name":"com.demo","op":"READ_CLIPBOARD","mode":"ignore"}"""),env())
        assertTrue(result.ok)
        assertTrue(approvals.records.isEmpty())
        channel.whenCommandSequence("cmd appops get",ShellResult(true,0,"READ_CLIPBOARD: ignore"),
            ShellResult(true,0,"READ_CLIPBOARD: ignore"),ShellResult(true,0,"READ_CLIPBOARD: ignore"))
        val id = assertNotNull(result.snapshotId)
        assertFalse(AuditRecoveryService(snapshots,channel,locks).rollback(id).ok)
        assertEquals(AuditStatus.APPLIED,snapshots.getById(id)!!.status)
    }

    @Test
    fun permissionAndEnabledStateRestoreTheirOriginalValues() = runTest {
        val channel = MockShizukuChannel().apply {
            whenCommand("cmd package check-permission",ShellResult(true,0,"denied"))
            whenCommand("dumpsys package",ShellResult(true,0,"  User 0: installed=true enabled=3"))
        }
        val gate = gateway(channel)
        val permission = gate.runToolCall(LlmToolCall("p","app_perm_set",
            """{"package_name":"com.demo","permission":"android.permission.CAMERA","grant":true}"""),env())
        val enabled = gate.runToolCall(LlmToolCall("e","app_toggle_enabled",
            """{"package_name":"com.demo","enabled":true}"""),env())
        val recovery = AuditRecoveryService(snapshots,channel,locks)
        assertTrue(recovery.rollback(assertNotNull(permission.snapshotId)).ok)
        assertTrue(recovery.rollback(assertNotNull(enabled.snapshotId)).ok)
        assertTrue(channel.recordedCommands.any { it.startsWith("pm revoke") })
        assertTrue(channel.recordedCommands.any { it.startsWith("pm disable-user --user 0") })
    }
}
