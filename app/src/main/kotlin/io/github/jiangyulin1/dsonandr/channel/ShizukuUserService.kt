package io.github.jiangyulin1.dsonandr.channel

import android.os.Process
import io.github.jiangyulin1.dsonandr.IPrivilegedDaemon
import io.github.jiangyulin1.dsonandr.core.model.ShellResult
import io.github.jiangyulin1.dsonandr.core.model.UiNodeTree
import io.github.jiangyulin1.dsonandr.core.safety.BlacklistPolicy
import io.github.jiangyulin1.dsonandr.core.safety.ShellArguments
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * 运行于 Shizuku 独立特权进程（UID 2000 / Sui UID 0，daemon = true）中的底层守护服务实现。
 * 承担目录遍历、受控命令执行、纯 Shizuku 控件树解析与点击注入、APK 安装及配置原子写回。
 */
class ShizukuUserService : IPrivilegedDaemon.Stub() {

    private val json = Json { encodeDefaults = true }
    private val activeProcesses = ConcurrentHashMap.newKeySet<java.lang.Process>()
    private val abortEpoch = java.util.concurrent.atomic.AtomicLong()
    private val fileMutationLock = Any()

    override fun probeIdentity(): String {
        val uid = Process.myUid()
        val pid = Process.myPid()
        val idOut = runShell("id -Z 2>/dev/null || id", 5_000L, 4096)
        return json.encodeToString(
            ShellResult(
                ok = true,
                exitCode = 0,
                stdout = "uid=$uid pid=$pid ctx=${idOut.stdout.trim()}",
            ),
        )
    }

    override fun execCommandJson(command: String, timeoutMs: Long, maxOutputBytes: Int): String {
        val safeTimeout = timeoutMs.coerceIn(100L, 60_000L)
        val safeCap = maxOutputBytes.coerceIn(1024, 131_072)
        return json.encodeToString(runShell(command, safeTimeout, safeCap))
    }

    override fun resolvePathJson(path: String): String = try {
        ShellArguments.path(path)
        val canonical = File(path).canonicalPath
        check(!BlacklistPolicy().isTargetForbidden(canonical, true))
        json.encodeToString(ShellResult(true, 0, canonical))
    } catch (_: Exception) {
        json.encodeToString(ShellResult(false, 1, errorCode = "ERR_SAFETY_BLOCKED_PATH", stderr = "无法确认目标路径安全"))
    }

    override fun inspectPathJson(path: String, includeContent: Boolean, recursive: Boolean): String =
        json.encodeToString(PathInspector.inspect(path, includeContent, recursive))

    override fun listDirectoryJson(path: String, maxEntries: Int, sortBySize: Boolean): String {
        val dir = File(path)
        if (!dir.exists() || !dir.isDirectory) {
            return json.encodeToString(
                ShellResult(
                    ok = false,
                    exitCode = 1,
                    stderr = "目录不存在或无权限访问: $path",
                    errorCode = "ERR_DIR_UNAVAILABLE",
                ),
            )
        }
        val children = runCatching { dir.listFiles()?.toList().orEmpty() }.getOrElse {
            return json.encodeToString(
                ShellResult(ok = false, exitCode = 1, stderr = it.message ?: "读取失败", errorCode = "ERR_DIR_READ"),
            )
        }
        val sorted = if (sortBySize) {
            children.sortedByDescending { if (it.isDirectory) 0L else it.length() }
        } else {
            children.sortedWith(compareByDescending<File> { it.isDirectory }.thenBy { it.name.lowercase() })
        }
        val capped = sorted.take(maxEntries.coerceIn(1, 500))
        val payload = buildJsonObject {
            put("path", dir.absolutePath)
            put("total", children.size)
            put(
                "entries",
                buildJsonArray {
                    capped.forEach { f ->
                        add(
                            buildJsonObject {
                                put("name", f.name)
                                put("isDir", f.isDirectory)
                                put("size", if (f.isDirectory) 0L else f.length())
                                put("lastModified", f.lastModified())
                            },
                        )
                    }
                },
            )
        }
        return json.encodeToString(ShellResult(ok = true, exitCode = 0, stdout = payload.toString()))
    }

    override fun dumpUiTreeJson(includeBase64Preview: Boolean): String {
        val dumpPath = "/data/local/tmp/ds_on_andr_ui.xml"
        val dumpRes = runShell("uiautomator dump $dumpPath && cat $dumpPath", 10_000L, 262_144)
        if (!dumpRes.ok || dumpRes.stdout.isBlank()) {
            return json.encodeToString(
                UiNodeTree(ok = false, errorCode = dumpRes.errorCode ?: "ERR_UI_DUMP_FAILED"),
            )
        }
        val xmlStart = dumpRes.stdout.indexOf("<?xml")
        val xmlBody = if (xmlStart >= 0) dumpRes.stdout.substring(xmlStart) else dumpRes.stdout
        val tree = parseUiXml(xmlBody)
        return json.encodeToString(tree)
    }

    override fun injectTap(x: Int, y: Int): Boolean {
        val res = runShell("input tap $x $y", 5_000L, 4096)
        return res.ok && res.exitCode == 0 && !res.stderr.contains("INJECT_EVENTS", ignoreCase = true)
    }

    override fun injectSwipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Int): Boolean {
        val dur = durationMs.coerceIn(50, 3000)
        val res = runShell("input swipe $x1 $y1 $x2 $y2 $dur", 5_000L, 4096)
        return res.ok && res.exitCode == 0
    }

    override fun injectKeyEvent(keyCode: Int): Boolean {
        val res = runShell("input keyevent $keyCode", 5_000L, 4096)
        return res.ok && res.exitCode == 0
    }

    override fun injectTextViaClipboard(text: String): Boolean {
        val escaped = text.replace("'", "'\\''")
        val clipRes = runShell("cmd clipboard set-text '$escaped' && input keyevent 279", 5_000L, 4096)
        if (clipRes.ok && clipRes.exitCode == 0) return true
        val safeAscii = text.replace(" ", "%s").replace("'", "")
        val fallback = runShell("input text '$safeAscii'", 5_000L, 4096)
        return fallback.ok && fallback.exitCode == 0
    }

    override fun installApkJson(apkPath: String, grantRuntimePerms: Boolean): String {
        val escaped = apkPath.replace("'", "'\\''")
        val flags = if (grantRuntimePerms) "-r -g" else "-r"
        val res = runShell("pm install $flags '$escaped'", 60_000L, 16_384)
        return json.encodeToString(res)
    }

    override fun writeFileWithBackupJson(targetPath: String, newContentUtf8: String, backupPath: String): String {
        return json.encodeToString(ShellResult(false,1,stderr="写入缺少已确认的文件版本",errorCode="ERR_MISSING_PREVIEW"))
    }

    override fun writeFileWithBackupCheckedJson(targetPath: String, newContentUtf8: String, backupPath: String, expectedRevision: String): String {
        val epoch = abortEpoch.get()
        return synchronized(fileMutationLock) {
            var temporary: File? = null
            try {
                check(epoch == abortEpoch.get())
                val original = PathInspector.inspect(targetPath,true,false)
                check(original.ok && original.revision == expectedRevision && original.path == targetPath)
                require(newContentUtf8.toByteArray().size <= 65_536)
                val target = File(targetPath)
                val backup = File(backupPath)
                require(backup.canonicalPath == backupPath && backup.parentFile == target.parentFile && backupPath.startsWith(targetPath + ".bak_"))
                check(!backup.exists())
                target.parentFile?.mkdirs()
                if (original.exists) {
                    java.nio.file.Files.copy(target.toPath(),backup.toPath())
                    check(PathInspector.inspect(backupPath,true,false).contentSha256 == original.contentSha256)
                }
                val tmp = File(target.parentFile, target.name + ".tmp_" + java.util.UUID.randomUUID())
                temporary = tmp
                tmp.writeText(newContentUtf8,Charsets.UTF_8)
                check(epoch == abortEpoch.get())
                check(PathInspector.inspect(targetPath,true,false).revision == expectedRevision)
                check(tmp.renameTo(target)) { "文件系统未完成原子替换，原文件未作覆盖写入" }
                json.encodeToString(ShellResult(true,0,buildJsonObject {
                    put("written",targetPath); put("backup",if (original.exists) backupPath else ""); put("bytes",newContentUtf8.toByteArray().size)
                }.toString()))
            } catch (_: Exception) {
                json.encodeToString(ShellResult(false,1,stderr="写入失败或预览版本已失效，请核对目标状态",errorCode="ERR_CHECKED_WRITE_FAILED"))
            } finally { temporary?.delete() }
        }
    }

    override fun abortActiveOperations() {
        abortEpoch.incrementAndGet()
        activeProcesses.forEach { proc ->
            runCatching { proc.destroyForcibly() }
        }
    }

    private fun runShell(command: String, timeoutMs: Long, maxOutputBytes: Int): ShellResult {
        var proc: java.lang.Process? = null
        return try {
            val started = ProcessBuilder("/system/bin/sh", "-c", command).start()
            proc = started
            activeProcesses.add(started)

            // 持续排空 stdout/stderr，只保留上限内的内容，避免大输出填满管道后与 waitFor 互等。
            val stdout = AtomicReference(ByteArray(0))
            val stderr = AtomicReference(ByteArray(0))
            val readFailure = AtomicReference<Throwable?>(null)
            val stdoutReader = readOutputAsync(started.inputStream, maxOutputBytes, "stdout", stdout, readFailure)
            val stderrReader = readOutputAsync(started.errorStream, maxOutputBytes / 2, "stderr", stderr, readFailure)

            val finished = started.waitFor(timeoutMs, TimeUnit.MILLISECONDS)
            if (!finished) {
                started.destroyForcibly()
                started.waitFor(1, TimeUnit.SECONDS)
                runCatching { started.inputStream.close() }
                runCatching { started.errorStream.close() }
                stdoutReader.join(1_000)
                stderrReader.join(1_000)
                return ShellResult(
                    ok = false,
                    exitCode = -1,
                    stderr = "命令执行超时 (${timeoutMs}ms)",
                    timedOut = true,
                    errorCode = "ERR_CMD_TIMEOUT",
                )
            }

            stdoutReader.join()
            stderrReader.join()
            readFailure.get()?.let { throw it }
            val code = started.exitValue()
            val stdoutText = stdout.get().toString(Charsets.UTF_8)
            val stderrText = stderr.get().toString(Charsets.UTF_8)
            val injectDenied = stderrText.contains("INJECT_EVENTS", ignoreCase = true)
            ShellResult(
                ok = code == 0 && !injectDenied,
                exitCode = code,
                stdout = stdoutText,
                stderr = stderrText,
                errorCode = when {
                    injectDenied -> "ERR_SHIZUKU_INJECT_DENIED"
                    code != 0 -> "ERR_SHELL_NON_ZERO"
                    else -> null
                },
            )
        } catch (e: Exception) {
            ShellResult(ok = false, exitCode = -1, stderr = e.message ?: "执行异常", errorCode = "ERR_SHELL_EXCEPTION")
        } finally {
            proc?.let { activeProcesses.remove(it) }
        }
    }

    private fun readOutputAsync(
        input: InputStream,
        maxRetainedBytes: Int,
        streamName: String,
        output: AtomicReference<ByteArray>,
        failure: AtomicReference<Throwable?>,
    ): Thread = Thread {
        try {
            output.set(drainOutput(input, maxRetainedBytes))
        } catch (e: Exception) {
            failure.compareAndSet(null, e)
        }
    }.apply {
        name = "ds-on-andr-$streamName"
        isDaemon = true
        start()
    }

    private fun drainOutput(input: InputStream, maxRetainedBytes: Int): ByteArray {
        val output = ByteArrayOutputStream(maxRetainedBytes.coerceAtLeast(0))
        val buffer = ByteArray(8192)
        var remaining = maxRetainedBytes
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            if (remaining > 0) {
                val retained = minOf(count, remaining)
                output.write(buffer, 0, retained)
                remaining -= retained
            }
        }
        return output.toByteArray()
    }

    private fun parseUiXml(xml: String): UiNodeTree = UiTreeParser.parse(xml)
}
