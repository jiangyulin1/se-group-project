package io.github.jiangyulin1.dsonandr.core

import io.github.jiangyulin1.dsonandr.core.model.AuditStatus
import io.github.jiangyulin1.dsonandr.core.model.GateDecision
import io.github.jiangyulin1.dsonandr.core.model.RiskLevel
import io.github.jiangyulin1.dsonandr.core.model.ToolInvocation
import io.github.jiangyulin1.dsonandr.core.safety.DefaultSafetyGate
import io.github.jiangyulin1.dsonandr.core.safety.GateEvaluationContext
import io.github.jiangyulin1.dsonandr.core.safety.InMemoryAuditSnapshotStore
import io.github.jiangyulin1.dsonandr.core.tools.BuiltinToolCatalog
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class SafetyGateContractTest {

    private val registry = BuiltinToolCatalog.createDefaultRegistry()

    @Test
    fun `covers all 7 independent paths of SafetyGate evaluate`() = runTest {
        val store = InMemoryAuditSnapshotStore()
        val gate = DefaultSafetyGate(store)

        val fileList = registry.get("file_list")!!
        val uiInput = registry.get("ui_input")!!
        val appOpSet = registry.get("app_op_set")!!
        val fileDelete = registry.get("file_delete")!!

        // Path 1: /data/data hard block
        val p1 = gate.evaluate(
            fileList,
            ToolInvocation("c1", "file_list", buildJsonObject { put("path", "/data/data/com.tencent.mm") }),
            GateEvaluationContext("s1", isForegroundSession = true),
        )
        assertIs<GateDecision.HardBlock>(p1)

        // Path 2: sensitive UI handoff
        val p2 = gate.evaluate(
            uiInput,
            ToolInvocation("c2", "ui_input", buildJsonObject { put("text", "123456") }, isSensitiveUiDetected = true),
            GateEvaluationContext("s1", isForegroundSession = true),
        )
        assertIs<GateDecision.SensitiveHandoff>(p2)

        // Path 3: low risk auto allow
        val p3 = gate.evaluate(
            fileList,
            ToolInvocation("c3", "file_list", buildJsonObject { put("path", "/sdcard/Download") }),
            GateEvaluationContext("s1", isForegroundSession = true, autoAllowReadOnly = true),
        )
        assertEquals(GateDecision.AutoAllow, p3)

        // Path 4: low risk confirm when autoAllowReadOnly=false
        val p4 = gate.evaluate(
            fileList,
            ToolInvocation("c4", "file_list", buildJsonObject { put("path", "/sdcard/Download") }),
            GateEvaluationContext("s1", isForegroundSession = true, autoAllowReadOnly = false),
        )
        assertIs<GateDecision.ConfirmRequired>(p4)

        // Path 5: medium risk + foreground + waiver -> AllowWithSnapshot
        val p5 = gate.evaluate(
            appOpSet,
            ToolInvocation(
                "c5",
                "app_op_set",
                buildJsonObject {
                    put("package_name", "com.example.app")
                    put("op", "READ_CLIPBOARD")
                    put("mode", "ignore")
                },
            ),
            GateEvaluationContext(
                "s1",
                isForegroundSession = true,
                sessionDomainWaivers = setOf("app_op_set:com.example.app"),
            ),
            beforeStateJson = """{"mode":"allow"}""",
        )
        val allowSnap = assertIs<GateDecision.AllowWithSnapshot>(p5)
        assertNotNull(store.getById(allowSnap.snapshotId))
        gate.markSnapshotOutcome(allowSnap.snapshotId, AuditStatus.APPLIED)
        assertEquals(AuditStatus.APPLIED, store.getById(allowSnap.snapshotId)?.status)

        // Path 6: high risk ignores waiver and prompts foreground confirm
        val p6 = gate.evaluate(
            fileDelete,
            ToolInvocation("c6", "file_delete", buildJsonObject { put("path", "/sdcard/Download/tmp.apk") }),
            GateEvaluationContext(
                "s1",
                isForegroundSession = true,
                sessionDomainWaivers = setOf("file_delete:/sdcard/Download/tmp.apk"),
            ),
        )
        val fgConfirm = assertIs<GateDecision.ConfirmRequired>(p6)
        assertEquals(RiskLevel.HIGH, fgConfirm.riskLevel)
        assertTrue(fgConfirm.foreground)

        // Path 7: background session returns foreground=false for badge/notification
        val p7 = gate.evaluate(
            fileDelete,
            ToolInvocation("c7", "file_delete", buildJsonObject { put("path", "/sdcard/Download/tmp.apk") }),
            GateEvaluationContext("s2", isForegroundSession = false),
        )
        val bgConfirm = assertIs<GateDecision.ConfirmRequired>(p7)
        assertFalse(bgConfirm.foreground)
    }

    @Test
    fun `fullAutoAuthorize auto-allows regular writes with snapshot while preserving hard blocks`() = runTest {
        val store = InMemoryAuditSnapshotStore()
        val gate = DefaultSafetyGate(store, fullAutoAuthorizeProvider = { true })

        val fileDelete = registry.get("file_delete")!!
        val uiInput = registry.get("ui_input")!!

        // 常规高危写操作免弹窗放行，但照常写入快照
        val allowed = gate.evaluate(
            fileDelete,
            ToolInvocation("c_auto", "file_delete", buildJsonObject { put("path", "/sdcard/Download/old.apk") }),
            GateEvaluationContext("s1", isForegroundSession = true),
        )
        val snap = assertIs<GateDecision.AllowWithSnapshot>(allowed)
        assertNotNull(store.getById(snap.snapshotId))

        // 系统受保护路径依然硬拦截
        val blocked = gate.evaluate(
            fileDelete,
            ToolInvocation("c_blk", "file_delete", buildJsonObject { put("path", "/system/bin/sh") }),
            GateEvaluationContext("s1", isForegroundSession = true),
        )
        assertIs<GateDecision.HardBlock>(blocked)

        // 敏感界面依然强制交还人工
        val handoff = gate.evaluate(
            uiInput,
            ToolInvocation("c_sens", "ui_input", buildJsonObject { put("text", "secret") }, isSensitiveUiDetected = true),
            GateEvaluationContext("s1", isForegroundSession = true),
        )
        assertIs<GateDecision.SensitiveHandoff>(handoff)
    }
}
