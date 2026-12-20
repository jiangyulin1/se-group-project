package io.github.jiangyulin1.dsonandr.core.channel

import io.github.jiangyulin1.dsonandr.core.model.ChannelState
import io.github.jiangyulin1.dsonandr.core.model.ChannelStatus
import io.github.jiangyulin1.dsonandr.core.model.ShellResult
import io.github.jiangyulin1.dsonandr.core.model.UiInputEvent
import io.github.jiangyulin1.dsonandr.core.model.UiNodeTree
import kotlinx.coroutines.delay
import java.util.concurrent.CopyOnWriteArrayList

/**
 * 确定性模拟通道，供 JVM 智能体决策回归、并发互斥测试与无真机调试使用。
 */
class MockShizukuChannel(
    private val channelStatus: ChannelStatus = ChannelStatus(
        state = ChannelState.READY,
        uid = 2000,
        selinuxContext = "u:r:shell:s0",
        message = "Mock Shizuku Ready",
    ),
    private val commandDelayMs: Long = 0L,
) : PrivilegedChannel {

    val recordedCommands = CopyOnWriteArrayList<String>()
    val recordedInputs = CopyOnWriteArrayList<UiInputEvent>()
    val recordedFileWrites = CopyOnWriteArrayList<Triple<String, String, String>>()
    val resolvedPaths = java.util.concurrent.ConcurrentHashMap<String, String>()
    @Volatile var abortedCount: Int = 0
        private set

    private val scriptedShell = mutableMapOf<String, ShellResult>()
    private val scriptedDirs = mutableMapOf<String, ShellResult>()
    var scriptedUiTree: UiNodeTree = UiNodeTree(ok = true, packageName = "com.example.demo")

    fun whenCommand(prefixOrExact: String, result: ShellResult) {
        scriptedShell[prefixOrExact] = result
    }

    fun whenListDir(path: String, result: ShellResult) {
        scriptedDirs[path] = result
    }

    override suspend fun status(): ChannelStatus = channelStatus

    override suspend fun probeIdentity(): ShellResult =
        ShellResult(ok = true, exitCode = 0, stdout = "uid=${channelStatus.uid ?: 2000}(shell)")

    override suspend fun resolvePathJson(path: String): ShellResult = ShellResult(true, 0, resolvedPaths[path] ?: path)

    override suspend fun execCommandJson(
        command: String,
        timeoutMs: Long,
        maxOutputBytes: Int,
    ): ShellResult {
        if (commandDelayMs > 0) delay(commandDelayMs)
        recordedCommands.add(command)
        val matched = scriptedShell.entries.firstOrNull { (k, _) ->
            command == k || command.startsWith(k)
        }?.value
        return matched ?: ShellResult(ok = true, exitCode = 0, stdout = "{\"mock\":true,\"cmd\":\"$command\"}")
    }

    override suspend fun listDirectoryJson(
        path: String,
        maxEntries: Int,
        sortBySize: Boolean,
    ): ShellResult {
        if (commandDelayMs > 0) delay(commandDelayMs)
        recordedCommands.add("ls:$path")
        return scriptedDirs[path] ?: ShellResult(
            ok = true,
            exitCode = 0,
            stdout = """{"path":"$path","entries":[{"name":"cache","isDir":true,"size":1048576}]}""",
        )
    }

    override suspend fun dumpUiTreeJson(includeBase64Preview: Boolean): UiNodeTree {
        if (commandDelayMs > 0) delay(commandDelayMs)
        recordedCommands.add("dumpUiTree")
        return scriptedUiTree
    }

    override suspend fun injectInput(event: UiInputEvent): Boolean {
        if (commandDelayMs > 0) delay(commandDelayMs)
        recordedInputs.add(event)
        return channelStatus.state == ChannelState.READY
    }

    override suspend fun installApkJson(apkPath: String, grantRuntimePerms: Boolean): ShellResult {
        recordedCommands.add("install:$apkPath:grant=$grantRuntimePerms")
        return ShellResult(ok = true, exitCode = 0, stdout = """{"installed":true,"apk":"$apkPath"}""")
    }

    override suspend fun writeFileWithBackupJson(
        targetPath: String,
        newContentUtf8: String,
        backupPath: String,
    ): ShellResult {
        recordedFileWrites.add(Triple(targetPath, newContentUtf8, backupPath))
        return ShellResult(ok = true, exitCode = 0, stdout = """{"written":"$targetPath","backup":"$backupPath"}""")
    }

    override suspend fun abortActiveOperations() {
        abortedCount += 1
    }
}
