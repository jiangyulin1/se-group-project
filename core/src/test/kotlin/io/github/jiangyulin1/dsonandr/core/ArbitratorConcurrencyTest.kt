package io.github.jiangyulin1.dsonandr.core

import io.github.jiangyulin1.dsonandr.core.agent.AgentRunEnv
import io.github.jiangyulin1.dsonandr.core.agent.ContextAssembler
import io.github.jiangyulin1.dsonandr.core.agent.LlmToolCall
import io.github.jiangyulin1.dsonandr.core.agent.SkillLoader
import io.github.jiangyulin1.dsonandr.core.agent.ToolExecutionGateway
import io.github.jiangyulin1.dsonandr.core.channel.MockShizukuChannel
import io.github.jiangyulin1.dsonandr.core.model.ApprovalDecision
import io.github.jiangyulin1.dsonandr.core.model.ChannelState
import io.github.jiangyulin1.dsonandr.core.model.ChannelStatus
import io.github.jiangyulin1.dsonandr.core.model.DevicePrerequisite
import io.github.jiangyulin1.dsonandr.core.model.ModelProfile
import io.github.jiangyulin1.dsonandr.core.model.ShellResult
import io.github.jiangyulin1.dsonandr.core.model.UiInputEvent
import io.github.jiangyulin1.dsonandr.core.model.UiNodeTree
import io.github.jiangyulin1.dsonandr.core.safety.DefaultSafetyGate
import io.github.jiangyulin1.dsonandr.core.safety.DeviceResourceArbitrator
import io.github.jiangyulin1.dsonandr.core.tools.BuiltinToolCatalog
import io.github.jiangyulin1.dsonandr.core.tools.ResourceLockKind
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class ArbitratorConcurrencyTest {

    private val profile = ModelProfile("p1", "DeepSeek", "deepseek", "https://api.deepseek.com", "deepseek-chat")
    private val prerequisite = DevicePrerequisite(
        deviceModel = "Xiaomi 15",
        androidApiLevel = 36,
        channelStatus = ChannelStatus(ChannelState.READY, uid = 2000),
    )

    @Test
    fun `two concurrent sessions executing ui_tap are strictly serialized`() = runTest {
        val activeUiCalls = AtomicInteger(0)
        val maxConcurrentUiCalls = AtomicInteger(0)

        val channel = object : io.github.jiangyulin1.dsonandr.core.channel.PrivilegedChannel {
            val recorded = mutableListOf<UiInputEvent>()

            override suspend fun status() = prerequisite.channelStatus
            override suspend fun probeIdentity() = ShellResult(true, 0, "uid=2000(shell)")
            override suspend fun execCommandJson(command: String, timeoutMs: Long, maxOutputBytes: Int) =
                ShellResult(true, 0)
            override suspend fun listDirectoryJson(path: String, maxEntries: Int, sortBySize: Boolean) =
                ShellResult(true, 0)
            override suspend fun dumpUiTreeJson(includeBase64Preview: Boolean) = UiNodeTree(true)
            override suspend fun installApkJson(apkPath: String, grantRuntimePerms: Boolean) = ShellResult(true, 0)
            override suspend fun writeFileWithBackupJson(targetPath: String, newContentUtf8: String, backupPath: String) =
                ShellResult(true, 0)
            override suspend fun abortActiveOperations() = Unit

            override suspend fun injectInput(event: UiInputEvent): Boolean {
                val cur = activeUiCalls.incrementAndGet()
                maxConcurrentUiCalls.updateAndGet { prev -> maxOf(prev, cur) }
                delay(25L)
                recorded.add(event)
                activeUiCalls.decrementAndGet()
                return true
            }
        }

        val registry = BuiltinToolCatalog.createDefaultRegistry()
        val gateway = ToolExecutionGateway(
            toolRegistry = registry,
            channel = channel,
            safetyGate = DefaultSafetyGate(),
            arbitrator = DeviceResourceArbitrator(),
            contextAssembler = ContextAssembler(SkillLoader()),
        )

        fun envFor(sid: String) = AgentRunEnv(
            sessionId = sid,
            profile = profile,
            apiKey = "k",
            prerequisite = prerequisite,
            isForeground = { true },
            sessionWaivers = mutableSetOf(),
            emitEvent = {},
            approvalPrompter = { ApprovalDecision.ALLOW_ONCE },
        )

        val results = withContext(Dispatchers.Default) {
            listOf(
                async { gateway.runToolCall(LlmToolCall("c1", "ui_tap", """{"x":100,"y":200}"""), envFor("s1")) },
                async { gateway.runToolCall(LlmToolCall("c2", "ui_tap", """{"x":300,"y":400}"""), envFor("s2")) },
                async { gateway.runToolCall(LlmToolCall("c3", "ui_tap", """{"x":500,"y":600}"""), envFor("s3")) },
            ).awaitAll()
        }

        assertTrue(results.all { it.ok })
        assertEquals(1, maxConcurrentUiCalls.get())
        assertEquals(3, channel.recorded.size)
    }

    @Test
    fun `package write lock serializes same package but allows cross package and readonly parallelism`() = runTest {
        val arbitrator = DeviceResourceArbitrator()

        val samePkgActive = AtomicInteger(0)
        val samePkgMax = AtomicInteger(0)

        withContext(Dispatchers.Default) {
            (1..4).map {
                async {
                    arbitrator.withResourceLock(ResourceLockKind.PACKAGE_WRITE, "com.example.target") {
                        val cur = samePkgActive.incrementAndGet()
                        samePkgMax.updateAndGet { prev -> maxOf(prev, cur) }
                        delay(20L)
                        samePkgActive.decrementAndGet()
                    }
                }
            }.awaitAll()
        }
        assertEquals(1, samePkgMax.get())

        val pkgABarrier = CompletableDeferred<Unit>()
        val pkgBEntered = CompletableDeferred<Unit>()
        withContext(Dispatchers.Default) {
            val j1 = async {
                arbitrator.withResourceLock(ResourceLockKind.PACKAGE_WRITE, "com.alpha.app") {
                    pkgBEntered.await()
                    pkgABarrier.complete(Unit)
                }
            }
            val j2 = async {
                arbitrator.withResourceLock(ResourceLockKind.PACKAGE_WRITE, "com.beta.app") {
                    pkgBEntered.complete(Unit)
                    pkgABarrier.await()
                }
            }
            val j3 = async {
                arbitrator.withResourceLock(ResourceLockKind.NONE, null) {
                    pkgABarrier.await()
                }
            }
            awaitAll(j1, j2, j3)
        }
    }

    @Test
    fun `locks are released when critical section throws exception`() = runTest {
        val arbitrator = DeviceResourceArbitrator()

        assertFailsWith<IllegalStateException> {
            arbitrator.withUiLock {
                error("ui failure")
            }
        }
        val uiRecovered = arbitrator.withUiLock { "ok" }
        assertEquals("ok", uiRecovered)

        assertFailsWith<IllegalStateException> {
            arbitrator.withPackageWriteLock("com.demo.app") {
                error("pkg failure")
            }
        }
        val pkgRecovered = arbitrator.withPackageWriteLock("com.demo.app") { "ok" }
        assertEquals("ok", pkgRecovered)
    }
}
