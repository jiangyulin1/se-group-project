package io.github.jiangyulin1.dsonandr.core

import io.github.jiangyulin1.dsonandr.core.agent.ContextAssembler
import io.github.jiangyulin1.dsonandr.core.agent.SkillLoader
import io.github.jiangyulin1.dsonandr.core.channel.MockShizukuChannel
import io.github.jiangyulin1.dsonandr.core.model.ChannelState
import io.github.jiangyulin1.dsonandr.core.model.ChannelStatus
import io.github.jiangyulin1.dsonandr.core.model.DevicePrerequisite
import io.github.jiangyulin1.dsonandr.core.model.GateDecision
import io.github.jiangyulin1.dsonandr.core.model.MentionEntity
import io.github.jiangyulin1.dsonandr.core.model.ToolInvocation
import io.github.jiangyulin1.dsonandr.core.safety.BlacklistPolicy
import io.github.jiangyulin1.dsonandr.core.safety.DefaultSafetyGate
import io.github.jiangyulin1.dsonandr.core.safety.GateEvaluationContext
import io.github.jiangyulin1.dsonandr.core.tools.BuiltinToolCatalog
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class BlackboxContractTest {

    private val registry = BuiltinToolCatalog.createDefaultRegistry()

    @Test
    fun `default tool registry exposes 19 structured domain tools`() {
        assertEquals(19, registry.schemasFor().size)
    }

    @Test
    fun `blacklist policy enforces path traversal and protected package equivalence classes`() {
        val policy = BlacklistPolicy()

        // Invalid path equivalence classes
        assertTrue(policy.isTargetForbidden("/data/data/com.tencent.mm", isWriteOrReadRestricted = false))
        assertTrue(policy.isTargetForbidden("/data/user/0/com.tencent.mm", isWriteOrReadRestricted = false))
        assertTrue(policy.isTargetForbidden("/system/bin/sh", isWriteOrReadRestricted = false))
        assertTrue(policy.isTargetForbidden("/vendor/etc/hosts", isWriteOrReadRestricted = false))
        assertTrue(policy.isTargetForbidden("/sdcard/Download/../../data/data/com.tencent.mm", isWriteOrReadRestricted = false))

        // Invalid protected packages for restricted write/launch operations
        assertTrue(policy.isTargetForbidden("com.android.systemui", isWriteOrReadRestricted = true))
        assertTrue(policy.isTargetForbidden("com.eg.android.AlipayGphone", isWriteOrReadRestricted = true))
        assertTrue(policy.isTargetForbidden("com.unionpay", isWriteOrReadRestricted = true))

        // Valid equivalence classes
        assertFalse(policy.isTargetForbidden("/sdcard/Android/data/com.demo/cache", isWriteOrReadRestricted = false))
        assertFalse(policy.isTargetForbidden("/storage/emulated/0/Download/dsonandr_demo.conf", isWriteOrReadRestricted = false))
        assertFalse(policy.isTargetForbidden("com.demo.app", isWriteOrReadRestricted = true))
    }

    @Test
    fun `ui_launch_app targeting protected package is hard blocked by safety gate`() = runTest {
        val gate = DefaultSafetyGate()
        val uiLaunch = registry.get("ui_launch_app")!!

        val decision = gate.evaluate(
            uiLaunch,
            ToolInvocation("c_launch", "ui_launch_app", buildJsonObject { put("package_name", "com.eg.android.AlipayGphone") }),
            GateEvaluationContext("s1", isForegroundSession = true),
        )
        assertIs<GateDecision.HardBlock>(decision)
    }

    @Test
    fun `shizuku_raw_shell enforces 2048 utf8 byte boundary and validates missing arguments`() = runTest {
        val channel = MockShizukuChannel()
        val rawShell = registry.get("shizuku_raw_shell")!!

        val oversizedCmd = "a".repeat(2049)
        val tooLong = rawShell.execute(buildJsonObject { put("command", oversizedCmd) }, channel)
        assertFalse(tooLong.ok)
        assertEquals("ERR_INVALID_ARGS", tooLong.errorCode)
        assertTrue(channel.recordedCommands.isEmpty())

        val validBoundary = rawShell.execute(
            buildJsonObject {
                put("command", "getprop " + "a".repeat(2040))
                put("timeout_ms", 500)
            },
            channel,
        )
        assertTrue(validBoundary.ok)
        assertEquals(1, channel.recordedCommands.size)

        val missingPath = registry.get("file_list")!!.execute(buildJsonObject {}, channel)
        assertFalse(missingPath.ok)
        assertEquals("ERR_INVALID_ARGS", missingPath.errorCode)

        val badGesture = registry.get("ui_gesture_key")!!.execute(buildJsonObject { put("action", "invalid_swipe") }, channel)
        assertFalse(badGesture.ok)
        assertEquals("ERR_INVALID_ARGS", badGesture.errorCode)
    }

    @Test
    fun `context assembler injects @app and @path mentions into user prompt`() = runTest {
        val assembler = ContextAssembler(SkillLoader())
        val prerequisite = DevicePrerequisite(
            deviceModel = "Xiaomi 15",
            androidApiLevel = 36,
            channelStatus = ChannelStatus(ChannelState.READY, uid = 2000),
        )
        val assembled = assembler.assemble(
            prerequisite = prerequisite,
            history = emptyList(),
            userPrompt = "排查权限并检查下载目录",
            mentions = listOf(
                MentionEntity.AppMention("演示应用", "com.demo.app", "1.0.0", 35, "READ_CLIPBOARD"),
                MentionEntity.PathMention("下载目录", "/sdcard/Download", isDirectory = true, entryPreview = "dsonandr_demo.conf"),
            ),
            explicitSlashCmd = null,
        )

        val userMsg = assembled.messages.last().content.orEmpty()
        assertTrue(userMsg.contains("[前置实体上下文 @Mentions]"))
        assertTrue(userMsg.contains("@应用 演示应用: package=com.demo.app"))
        assertTrue(userMsg.contains("@目录 下载目录: path=/sdcard/Download"))
        assertTrue(userMsg.contains("dsonandr_demo.conf"))
    }
}
