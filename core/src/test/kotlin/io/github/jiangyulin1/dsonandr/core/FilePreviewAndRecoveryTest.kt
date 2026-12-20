package io.github.jiangyulin1.dsonandr.core

import io.github.jiangyulin1.dsonandr.core.agent.*
import io.github.jiangyulin1.dsonandr.core.channel.*
import io.github.jiangyulin1.dsonandr.core.model.*
import io.github.jiangyulin1.dsonandr.core.safety.*
import io.github.jiangyulin1.dsonandr.core.tools.BuiltinToolCatalog
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlin.test.*

class FilePreviewAndRecoveryTest {
    private val snapshots = InMemoryAuditSnapshotStore()
    private val locks = DeviceResourceArbitrator()
    private fun gateway(channel: PrivilegedChannel) = ToolExecutionGateway(BuiltinToolCatalog.createDefaultRegistry(),channel,
        DefaultSafetyGate(snapshots),locks,ContextAssembler(SkillLoader()))
    private fun env(approve: suspend (GateDecision.ConfirmRequired) -> ApprovalDecision = { ApprovalDecision.ALLOW_ONCE }) = AgentRunEnv(
        "s",ModelProfile("p","test","custom","https://example.com","test"),"",
        DevicePrerequisite("test",34,ChannelStatus(ChannelState.READY)),{true},mutableSetOf(),{},ApprovalPrompter { approve(it) })

    @Test fun previewComesFromTheFileAndCannotBeReplacedWithAModelSummary() = runTest {
        val channel = MockShizukuChannel()
        channel.inspections["/sdcard/demo.conf"] = PathInspection(true,"/sdcard/demo.conf",true,
            revision="old",content="old=true\n",contentSha256=contentDigest("old=true\n".toByteArray()))
        val result = gateway(channel).runToolCall(LlmToolCall("c","file_patch_apply",
            """{"path":"/sdcard/demo.conf","new_content":"new=false\n","diff_summary":"invented-preview"}"""),env {
            assertTrue("-old=true" in it.previewDetail)
            assertTrue("+new=false" in it.previewDetail)
            // The untrusted original parameter remains visible in complete arguments, not as the actual diff.
            assertTrue("+++ 将要写入的内容" in it.previewDetail)
            ApprovalDecision.ALLOW_ONCE
        })
        assertTrue(result.ok)
        assertEquals("new=false\n",channel.recordedFileWrites.single().second)
    }

    @Test fun changedPreviewVersionPreventsTheWrite() = runTest {
        val channel = MockShizukuChannel()
        val result = gateway(channel).runToolCall(LlmToolCall("c","file_patch_apply",
            """{"path":"/sdcard/demo.conf","new_content":"new"}"""),env {
            channel.inspections["/sdcard/demo.conf"] = PathInspection(true,"/sdcard/demo.conf",true,revision="changed",content="external")
            ApprovalDecision.ALLOW_ONCE
        })
        assertEquals("ERR_TARGET_CHANGED",result.errorCode)
        assertTrue(channel.recordedFileWrites.isEmpty())
    }

    @Test fun deleteApprovalIncludesDeviceMeasuredSizeAndFullManifest() = runTest {
        val channel = MockShizukuChannel()
        channel.inspections["/sdcard/cache"] = PathInspection(true,"/sdcard/cache",true,true,42,
            entries=listOf(InspectedEntry("/sdcard/cache/file.dat","file",42,"original")))
        val result = gateway(channel).runToolCall(LlmToolCall("c","file_delete","""{"path":"/sdcard/cache"}"""),env {
            assertTrue("总字节数：42" in it.previewDetail)
            assertTrue("/sdcard/cache/file.dat" in it.previewDetail)
            ApprovalDecision.DENY
        })
        assertFalse(result.ok)
        assertFalse(channel.recordedCommands.any { it.startsWith("rm ") })
    }

    @Test fun oldSnapshotCannotOverwriteANewerSuccessfulChange() = runTest {
        val channel = MockShizukuChannel()
        val gate = gateway(channel)
        val first = gate.runToolCall(LlmToolCall("1","file_patch_apply","""{"path":"/sdcard/demo.conf","new_content":"one"}"""),env())
        assertTrue(first.ok)
        assertTrue(gate.runToolCall(LlmToolCall("2","file_patch_apply","""{"path":"/sdcard/demo.conf","new_content":"two"}"""),env()).ok)
        val recovery = AuditRecoveryService(snapshots,channel,locks).rollback(assertNotNull(first.snapshotId))
        assertEquals("ERR_ROLLBACK_CONFLICT",recovery.errorCode)
        assertEquals("two",channel.inspections["/sdcard/demo.conf"]!!.content)
        assertFalse(channel.recordedCommands.any { " && cp " in it })
    }

    @Test fun cancellationAfterRemoteWriteKeepsAnUnknownButRecoverableRecord() = runTest {
        val backing = MockShizukuChannel()
        val channel = object : PrivilegedChannel by backing {
            override suspend fun writeFileWithBackupCheckedJson(targetPath: String, newContentUtf8: String, backupPath: String, expectedRevision: String): ShellResult {
                backing.writeFileWithBackupCheckedJson(targetPath,newContentUtf8,backupPath,expectedRevision)
                awaitCancellation()
            }
        }
        var snapshotId: String? = null
        val job = launch { gateway(channel).runToolCall(LlmToolCall("1","file_patch_apply",
            """{"path":"/sdcard/demo.conf","new_content":"changed"}"""),env {
                snapshotId = it.snapshotId
                ApprovalDecision.ALLOW_ONCE
            }) }
        runCurrent()
        job.cancelAndJoin()
        val id = assertNotNull(snapshotId)
        assertEquals(AuditStatus.UNKNOWN,snapshots.getById(id)!!.status)
        assertEquals("changed",backing.inspections["/sdcard/demo.conf"]!!.content)
        assertTrue(AuditRecoveryService(snapshots,backing,locks).rollback(id).ok)
        assertEquals("",backing.inspections["/sdcard/demo.conf"]!!.content)
        assertEquals(AuditStatus.ROLLED_BACK,snapshots.getById(id)!!.status)
        assertTrue("rolledBackAt" in snapshots.getById(id)!!.afterStateJson.orEmpty())
    }
}
