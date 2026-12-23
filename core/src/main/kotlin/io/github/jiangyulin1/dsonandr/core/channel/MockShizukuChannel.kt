package io.github.jiangyulin1.dsonandr.core.channel

import io.github.jiangyulin1.dsonandr.core.model.ChannelState
import io.github.jiangyulin1.dsonandr.core.model.ChannelStatus
import io.github.jiangyulin1.dsonandr.core.model.ShellResult
import io.github.jiangyulin1.dsonandr.core.model.UiInputEvent
import io.github.jiangyulin1.dsonandr.core.model.UiNodeTree
import io.github.jiangyulin1.dsonandr.core.model.PathInspection
import io.github.jiangyulin1.dsonandr.core.model.contentDigest
import io.github.jiangyulin1.dsonandr.core.safety.ShellArguments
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
    val inspections = java.util.concurrent.ConcurrentHashMap<String, PathInspection>()
    private val shellSequences = java.util.concurrent.ConcurrentHashMap<String, java.util.concurrent.ConcurrentLinkedQueue<ShellResult>>()
    private val appOps = java.util.concurrent.ConcurrentHashMap<Pair<String,String>,String>()
    private val permissions = java.util.concurrent.ConcurrentHashMap<Pair<String,String>,String>()
    private val enabledStates = java.util.concurrent.ConcurrentHashMap<String,String>()
    @Volatile var abortedCount: Int = 0
        private set

    private val scriptedShell = mutableMapOf<String, ShellResult>()
    private val scriptedDirs = mutableMapOf<String, ShellResult>()
    var scriptedUiTree: UiNodeTree = UiNodeTree(ok = true, packageName = "com.example.demo")

    fun whenCommand(prefixOrExact: String, result: ShellResult) {
        shellSequences.remove(prefixOrExact)
        scriptedShell[prefixOrExact] = result
    }

    fun whenCommandSequence(prefix: String, vararg results: ShellResult) {
        shellSequences[prefix] = java.util.concurrent.ConcurrentLinkedQueue(results.toList())
        results.lastOrNull()?.let { scriptedShell[prefix] = it }
    }

    fun whenListDir(path: String, result: ShellResult) {
        scriptedDirs[path] = result
    }

    override suspend fun status(): ChannelStatus = channelStatus

    override suspend fun probeIdentity(): ShellResult =
        ShellResult(ok = true, exitCode = 0, stdout = "uid=${channelStatus.uid ?: 2000}(shell)")

    override suspend fun resolvePathJson(path: String): ShellResult = ShellResult(true, 0, resolvedPaths[path] ?: path)

    override suspend fun inspectPathJson(path: String, includeContent: Boolean, recursive: Boolean): PathInspection =
        inspections[path] ?: PathInspection(true,path,exists=true,content="",contentSha256=contentDigest(byteArrayOf()),revision="initial")

    override suspend fun execCommandJson(
        command: String,
        timeoutMs: Long,
        maxOutputBytes: Int,
    ): ShellResult {
        if (commandDelayMs > 0) delay(commandDelayMs)
        recordedCommands.add(command)
        val queued = shellSequences.entries.firstOrNull { command.startsWith(it.key) }?.value?.poll()
        val matched = scriptedShell.entries.firstOrNull { (k, _) ->
            command == k || command.startsWith(k)
        }?.value
        if (queued?.ok == false || matched?.ok == false) return requireNotNull(queued ?: matched)
        simulateMutation(command)
        return queued ?: simulateStateRead(command) ?: matched ?: ShellResult(ok = true, exitCode = 0, stdout = "{\"mock\":true,\"cmd\":\"$command\"}")
    }

    private fun simulateMutation(command: String) {
        val words = command.split(' ').filter { it.isNotBlank() }.map { it.removeSurrounding("'") }
        if (words.take(3) == listOf("cmd","appops","set") && words.size == 6) appOps[words[3] to words[4]] = words[5]
        if (words.firstOrNull() == "pm" && words.size >= 3) when (words[1]) {
            "grant", "revoke" -> if (words.size == 4) permissions[words[2] to words[3]] = if (words[1] == "grant") "granted" else "denied"
            "default-state", "enable", "disable", "disable-user", "disable-until-used" -> {
                enabledStates[words.last()] = mapOf("default-state" to "0", "enable" to "1", "disable" to "2", "disable-user" to "3", "disable-until-used" to "4").getValue(words[1])
            }
        }
        if (command.startsWith("rm -")) {
            inspections.keys.filter { command.endsWith(ShellArguments.quote(it)) || command.contains(ShellArguments.quote(it) + " &&") }.forEach {
                inspections[it] = PathInspection(true,it)
            }
            // A previously uninspected target may use the mock's default existing-file state.
            Regex("'([^']*)'").findAll(command).firstOrNull()?.groupValues?.get(1)?.let { inspections[it] = PathInspection(true,it) }
        }
        if (command.startsWith("test -f ") && " && cp " in command) {
            recordedFileWrites.lastOrNull { command.contains(ShellArguments.quote(it.third)) }?.let { write ->
                inspections[write.third]?.let { inspections[write.first] = it.copy(path=write.first) }
            }
        }
    }

    private fun simulateStateRead(command: String): ShellResult? {
        val words = command.split(' ').filter { it.isNotBlank() }.map { it.removeSurrounding("'") }
        if (words.take(3) == listOf("cmd","appops","get") && words.size == 5) {
            appOps[words[3] to words[4]]?.let { return ShellResult(true,0,"${words[4]}: $it") }
        }
        if (words.take(3) == listOf("cmd","package","check-permission") && words.size == 6) {
            permissions[words[4] to words[3]]?.let { return ShellResult(true,0,it) }
        }
        if (words.take(2) == listOf("dumpsys","package") && words.size == 3) {
            enabledStates[words[2]]?.let { return ShellResult(true,0,"User 0: installed=true enabled=$it") }
        }
        return null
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
        inspections[backupPath] = (inspections[targetPath] ?: inspectPathJson(targetPath,true)).copy(path=backupPath)
        inspections[targetPath] = PathInspection(true,targetPath,exists=true,sizeBytes=newContentUtf8.toByteArray().size.toLong(),
            revision=contentDigest(newContentUtf8.toByteArray()),contentSha256=contentDigest(newContentUtf8.toByteArray()),content=newContentUtf8)
        return ShellResult(ok = true, exitCode = 0, stdout = """{"written":"$targetPath","backup":"$backupPath"}""")
    }

    override suspend fun writeFileWithBackupCheckedJson(targetPath: String, newContentUtf8: String, backupPath: String, expectedRevision: String): ShellResult {
        if (inspectPathJson(targetPath,true).revision != expectedRevision) return ShellResult(false,1,errorCode="ERR_TARGET_CHANGED")
        return writeFileWithBackupJson(targetPath,newContentUtf8,backupPath)
    }

    override suspend fun abortActiveOperations() {
        abortedCount += 1
    }
}
