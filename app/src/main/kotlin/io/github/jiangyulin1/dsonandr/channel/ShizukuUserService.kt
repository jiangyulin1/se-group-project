package io.github.jiangyulin1.dsonandr.channel

import android.os.Process
import io.github.jiangyulin1.dsonandr.IPrivilegedDaemon
import io.github.jiangyulin1.dsonandr.core.model.ShellResult
import io.github.jiangyulin1.dsonandr.core.model.UiNode
import io.github.jiangyulin1.dsonandr.core.model.UiNodeTree
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.StringReader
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
        return try {
            val target = File(targetPath)
            val backup = File(backupPath)
            target.parentFile?.mkdirs()
            if (target.exists()) {
                target.copyTo(backup, overwrite = true)
            }
            val tmp = File("${targetPath}.tmp_${System.currentTimeMillis()}")
            tmp.writeText(newContentUtf8, Charsets.UTF_8)
            if (!tmp.renameTo(target)) {
                target.writeText(newContentUtf8, Charsets.UTF_8)
                tmp.delete()
            }
            val out = buildJsonObject {
                put("written", target.absolutePath)
                put("backup", backup.absolutePath)
                put("bytes", newContentUtf8.toByteArray(Charsets.UTF_8).size)
            }
            json.encodeToString(ShellResult(ok = true, exitCode = 0, stdout = out.toString()))
        } catch (e: Exception) {
            json.encodeToString(
                ShellResult(ok = false, exitCode = 1, stderr = e.message ?: "写回失败", errorCode = "ERR_FILE_WRITE"),
            )
        }
    }

    override fun abortActiveOperations() {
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

    private fun parseUiXml(xml: String): UiNodeTree {
        val nodes = mutableListOf<UiNode>()
        var pkgName: String? = null
        var sensitive = false
        val boundsRegex = Regex("""\[(\d+),(\d+)]\[(\d+),(\d+)]""")
        val sensitiveKeywords = listOf("密码", "验证码", "支付密码", "安全码", "cvv", "password")

        runCatching {
            val parser = XmlPullParserFactory.newInstance().newPullParser()
            parser.setInput(StringReader(xml))
            var event = parser.eventType
            var seq = 1
            while (event != XmlPullParser.END_DOCUMENT) {
                if (event == XmlPullParser.START_TAG && parser.name == "node") {
                    val pkg = parser.getAttributeValue(null, "package")
                    if (pkgName == null && !pkg.isNullOrBlank()) pkgName = pkg
                    val text = parser.getAttributeValue(null, "text").orEmpty()
                    val desc = parser.getAttributeValue(null, "content-desc").orEmpty()
                    val resId = parser.getAttributeValue(null, "resource-id")
                    val clazz = parser.getAttributeValue(null, "class").orEmpty()
                    val clickable = parser.getAttributeValue(null, "clickable") == "true"
                    val editable = clazz.contains("EditText", ignoreCase = true)
                    val isPassword = parser.getAttributeValue(null, "password") == "true"
                    val bounds = parser.getAttributeValue(null, "bounds").orEmpty()

                    val label = text.ifBlank { desc }
                    val lowerLabel = label.lowercase()
                    if (isPassword || sensitiveKeywords.any { it in lowerLabel }) {
                        sensitive = true
                    }

                    if (clickable || editable || label.isNotBlank()) {
                        val m = boundsRegex.find(bounds)
                        if (m != null) {
                            val cx = (m.groupValues[1].toInt() + m.groupValues[3].toInt()) / 2
                            val cy = (m.groupValues[2].toInt() + m.groupValues[4].toInt()) / 2
                            val role = when {
                                editable -> "输入框"
                                clickable -> "按钮"
                                else -> "文本"
                            }
                            nodes.add(
                                UiNode(
                                    id = seq++,
                                    role = role,
                                    text = if (isPassword) "••••" else label.take(64),
                                    resourceId = resId,
                                    clickable = clickable,
                                    editable = editable,
                                    isPassword = isPassword,
                                    centerX = cx,
                                    centerY = cy,
                                ),
                            )
                        }
                    }
                }
                event = parser.next()
            }
        }
        return UiNodeTree(
            ok = true,
            packageName = pkgName,
            isSensitiveScreen = sensitive,
            nodes = nodes.take(120),
        )
    }
}
