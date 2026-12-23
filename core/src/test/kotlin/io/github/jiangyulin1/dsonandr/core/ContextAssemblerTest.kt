package io.github.jiangyulin1.dsonandr.core

import io.github.jiangyulin1.dsonandr.core.agent.CachedToolDecision
import io.github.jiangyulin1.dsonandr.core.agent.ContextAssembler
import io.github.jiangyulin1.dsonandr.core.agent.DecisionCacheStore
import io.github.jiangyulin1.dsonandr.core.agent.InMemoryDecisionCacheStore
import io.github.jiangyulin1.dsonandr.core.agent.SkillLoader
import io.github.jiangyulin1.dsonandr.core.model.ChannelState
import io.github.jiangyulin1.dsonandr.core.model.ChannelStatus
import io.github.jiangyulin1.dsonandr.core.model.ChatMessage
import io.github.jiangyulin1.dsonandr.core.model.ChatRole
import io.github.jiangyulin1.dsonandr.core.model.DevicePrerequisite
import io.github.jiangyulin1.dsonandr.core.model.MentionEntity
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class ContextAssemblerTest {

    private val permMd = """
        ---
        id: perm-audit
        slash: /权限审计
        title: 应用权限与 AppOps 审计规范
        trigger: 排查应用运行时权限与剪贴板后台状态
        tools: app_perm_inspect, app_op_set
        ---
        1. 先运行 app_perm_inspect，禁止直接停用系统核心包。
    """.trimIndent()

    private val storageMd = """
        ---
        id: storage-clean
        slash: /存储清理
        title: 存储与 Android/data 清理规范
        trigger: 扫描手机文件夹和大体积缓存
        tools: file_list, file_stat_storage, file_delete
        ---
        1. 先统计大小并输出待清理清单再确认删除。
    """.trimIndent()

    private val prerequisite = DevicePrerequisite(
        deviceModel = "Xiaomi 15",
        androidApiLevel = 35,
        channelStatus = ChannelStatus(ChannelState.READY, uid = 2000),
    )

    @Test
    fun `progressive skill loading expands only matched skill body`() = runTest {
        val loader = SkillLoader().apply {
            registerMarkdown(permMd)
            registerMarkdown(storageMd)
        }
        val assembler = ContextAssembler(loader)

        val assembled = assembler.assemble(
            prerequisite = prerequisite,
            history = emptyList(),
            userPrompt = "帮我查一下剪贴板权限",
            mentions = listOf(MentionEntity.AppMention("微信", "com.tencent.mm", "8.0.50", 34)),
            explicitSlashCmd = null,
        )

        assertEquals(listOf("perm-audit"), assembled.activatedSkills.map { it.id })
        val sysContent = assembled.messages.first().content.orEmpty()
        assertTrue(sysContent.contains("先运行 app_perm_inspect"))
        assertFalse(sysContent.contains("先统计大小并输出待清理清单再确认删除"))
        assertTrue(sysContent.contains("UID=2000"))
        assertTrue(sysContent.contains("/data/data"))

        val userContent = assembled.messages.last().content.orEmpty()
        assertTrue(userContent.contains("com.tencent.mm"))
    }

    @Test
    fun `sliding window truncates old history and preserves recent turns`() = runTest {
        val loader = SkillLoader().apply { registerMarkdown(storageMd) }
        val assembler = ContextAssembler(loader, maxToolOutputChars = 200)
        val history = (1..10).flatMap { i ->
            listOf(
                ChatMessage("u$i", "s1", ChatRole.USER, "问题 $i", createdAt = i.toLong()),
                ChatMessage("a$i", "s1", ChatRole.ASSISTANT, "回答 $i", createdAt = i.toLong()),
            )
        }

        val assembled = assembler.assemble(
            prerequisite = prerequisite,
            history = history,
            userPrompt = "继续",
            mentions = emptyList(),
            explicitSlashCmd = "/存储清理",
            maxContextTurns = 2,
        )

        // system + truncation notice + 4 recent history msgs + current user msg = 7
        assertEquals(7, assembled.messages.size)
        assertTrue(assembled.messages[1].content.orEmpty().contains("历史上下文裁剪"))

        val bigLog = "A".repeat(500)
        val (truncated, flag) = assembler.truncateToolOutput(bigLog, limit = 200)
        assertTrue(flag)
        assertTrue(truncated.contains("已按预算截断"))
    }

    @Test
    fun `decision cache lookup increments hit count for valid entry`() = runTest {
        val loader = SkillLoader().apply { registerMarkdown(permMd) }
        val cache = InMemoryDecisionCacheStore()
        val intent = "检查后台权限"
        val assembler = ContextAssembler(loader, cache)
        val sig = assembler.contextSignature(prerequisite,emptyList(),emptyList(),null)
        val key = DecisionCacheStore.computeKey(intent, sig)
        cache.put(
            CachedToolDecision(
                cacheKey = key,
                intentHash = intent,
                contextSignature = sig,
                toolPlanSummary = "建议先调用 app_perm_inspect",
                hitCount = 1,
                expiresAt = System.currentTimeMillis() + 60_000L,
            ),
        )

        val assembled = assembler.assemble(prerequisite, emptyList(), intent, emptyList(), null)
        val hint = assertNotNull(assembled.cacheHint)
        assertEquals(2, hint.hitCount)
        assertTrue(assembled.messages.first().content.orEmpty().contains("命中历史决策参考"))
    }
}
