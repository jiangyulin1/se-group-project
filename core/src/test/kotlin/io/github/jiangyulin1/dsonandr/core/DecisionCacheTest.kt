package io.github.jiangyulin1.dsonandr.core

import io.github.jiangyulin1.dsonandr.core.agent.CachedToolDecision
import io.github.jiangyulin1.dsonandr.core.agent.ContextAssembler
import io.github.jiangyulin1.dsonandr.core.agent.DecisionCacheStore
import io.github.jiangyulin1.dsonandr.core.agent.InMemoryDecisionCacheStore
import io.github.jiangyulin1.dsonandr.core.agent.SkillLoader
import io.github.jiangyulin1.dsonandr.core.model.ChannelState
import io.github.jiangyulin1.dsonandr.core.model.ChannelStatus
import io.github.jiangyulin1.dsonandr.core.model.DevicePrerequisite
import io.github.jiangyulin1.dsonandr.core.model.MentionEntity
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DecisionCacheTest {

    private val prerequisite = DevicePrerequisite(
        deviceModel = "Xiaomi 15",
        androidApiLevel = 36,
        channelStatus = ChannelStatus(ChannelState.READY, uid = 2000),
    )

    @Test
    fun `computeKey is deterministic and sensitive to intent or context changes`() {
        val k1 = DecisionCacheStore.computeKey("检查剪贴板权限", "api=36|uid=2000|mentions=1")
        val k2 = DecisionCacheStore.computeKey("检查剪贴板权限", "api=36|uid=2000|mentions=1")
        val kDiffIntent = DecisionCacheStore.computeKey("清理下载目录", "api=36|uid=2000|mentions=1")
        val kDiffContext = DecisionCacheStore.computeKey("检查剪贴板权限", "api=35|uid=2000|mentions=1")

        assertEquals(k1, k2)
        assertEquals(64, k1.length)
        assertNotEquals(k1, kDiffIntent)
        assertNotEquals(k1, kDiffContext)
    }

    @Test
    fun `lookup increments hit count and evicts expired entries`() = runTest {
        val store = InMemoryDecisionCacheStore()
        val activeKey = DecisionCacheStore.computeKey("scan storage", "api=36|uid=2000|mentions=0")
        val expiredKey = DecisionCacheStore.computeKey("read logcat", "api=36|uid=2000|mentions=0")

        store.put(
            CachedToolDecision(
                cacheKey = activeKey,
                intentHash = "scan storage",
                contextSignature = "api=36|uid=2000|mentions=0",
                toolPlanSummary = "file_stat_storage(/sdcard)",
                hitCount = 1,
                expiresAt = 2_000L,
            ),
        )
        store.put(
            CachedToolDecision(
                cacheKey = expiredKey,
                intentHash = "read logcat",
                contextSignature = "api=36|uid=2000|mentions=0",
                toolPlanSummary = "debug_read_logcat",
                hitCount = 1,
                expiresAt = 1_000L,
            ),
        )

        assertNull(store.lookup("non-existent", nowMs = 500L))

        val hit2 = assertNotNull(store.lookup(activeKey, nowMs = 1_500L))
        assertEquals(2, hit2.hitCount)
        val hit3 = assertNotNull(store.lookup(activeKey, nowMs = 1_999L))
        assertEquals(3, hit3.hitCount)

        // expiresAt <= nowMs removes the stale entry immediately
        assertNull(store.lookup(expiredKey, nowMs = 1_000L))
        assertNull(store.lookup(expiredKey, nowMs = 999L))

        store.evictExpired(nowMs = 2_000L)
        assertNull(store.lookup(activeKey, nowMs = 1_999L))
    }

    @Test
    fun `context assembler hits cache for normalized intent and misses on context change`() = runTest {
        val cache = InMemoryDecisionCacheStore()
        val intent = "检查后台自启动权限"
        val assembler = ContextAssembler(SkillLoader(), cache)
        val sig = assembler.contextSignature(prerequisite,emptyList(),emptyList(),null)
        val key = DecisionCacheStore.computeKey(intent, sig)
        cache.put(
            CachedToolDecision(
                cacheKey = key,
                intentHash = intent,
                contextSignature = sig,
                toolPlanSummary = "app_perm_inspect -> app_op_set",
                hitCount = 0,
                expiresAt = System.currentTimeMillis() + 60_000L,
            ),
        )

        val first = assembler.assemble(
            prerequisite = prerequisite,
            history = emptyList(),
            userPrompt = "  检查后台自启动权限  ",
            mentions = emptyList(),
            explicitSlashCmd = null,
        )
        assertEquals(1, assertNotNull(first.cacheHint).hitCount)
        assertTrue(first.messages.first().content.orEmpty().contains("L3 命中历史决策参考（命中 1 次）"))

        val second = assembler.assemble(
            prerequisite = prerequisite,
            history = emptyList(),
            userPrompt = intent,
            mentions = emptyList(),
            explicitSlashCmd = null,
        )
        assertEquals(2, assertNotNull(second.cacheHint).hitCount)
        assertTrue(second.messages.first().content.orEmpty().contains("L3 命中历史决策参考（命中 2 次）"))

        val withMention = assembler.assemble(
            prerequisite = prerequisite,
            history = emptyList(),
            userPrompt = intent,
            mentions = listOf(MentionEntity.AppMention("演示应用", "com.demo.app")),
            explicitSlashCmd = null,
        )
        assertNull(withMention.cacheHint)
        assertFalse(withMention.messages.first().content.orEmpty().contains("L3 命中历史决策参考"))
    }
}
