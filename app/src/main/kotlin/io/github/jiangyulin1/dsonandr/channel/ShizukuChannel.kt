package io.github.jiangyulin1.dsonandr.channel

import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import io.github.jiangyulin1.dsonandr.IPrivilegedDaemon
import io.github.jiangyulin1.dsonandr.core.channel.PrivilegedChannel
import io.github.jiangyulin1.dsonandr.core.model.ChannelState
import io.github.jiangyulin1.dsonandr.core.model.ChannelStatus
import io.github.jiangyulin1.dsonandr.core.model.ShellResult
import io.github.jiangyulin1.dsonandr.core.model.UiInputEvent
import io.github.jiangyulin1.dsonandr.core.model.UiNodeTree
import io.github.jiangyulin1.dsonandr.core.model.PathInspection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import rikka.shizuku.Shizuku
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * 基于 Shizuku API (13.1.5) 的特权通道实现。
 * 参考 dsh-go 的 Binder 监听与异常清理模式，改造为 `daemon = true` 常驻守护进程模式，
 * 并提供电池白名单与后台运行权限的系统自举豁免能力。
 */
class ShizukuChannel(
    private val context: Context,
    private val onStateChanged: () -> Unit = {},
) : PrivilegedChannel {

    private val json = Json { ignoreUnknownKeys = true }
    private val mainHandler = Handler(Looper.getMainLooper())
    private val bindLock = Any()

    @Volatile
    private var daemon: IPrivilegedDaemon? = null
    private var activeConnection: ServiceConnection? = null
    private var activeArgs: Shizuku.UserServiceArgs? = null

    init {
        runCatching {
            Shizuku.addBinderReceivedListener { onStateChanged() }
            Shizuku.addBinderDeadListener {
                daemon = null
                onStateChanged()
            }
            Shizuku.addRequestPermissionResultListener { code, _ ->
                if (code == SHIZUKU_REQUEST_CODE) onStateChanged()
            }
        }
    }

    fun requestPermission(): Boolean = isBinderAlive() && runCatching {
        mainHandler.post { runCatching { Shizuku.requestPermission(SHIZUKU_REQUEST_CODE) } }
        true
    }.getOrDefault(false)

    override suspend fun status(): ChannelStatus = withContext(Dispatchers.IO) {
        if (!isShizukuInstalled()) {
            return@withContext ChannelStatus(ChannelState.NOT_INSTALLED, message = "未检测到 Shizuku 应用")
        }
        if (!isBinderAlive()) {
            return@withContext ChannelStatus(ChannelState.SERVICE_STOPPED, message = "Shizuku 服务未运行，请通过无线调试激活")
        }
        if (!isPermissionGranted()) {
            return@withContext ChannelStatus(ChannelState.UNAUTHORIZED, message = "已检测到 Shizuku 服务，等待授权")
        }
        val bound = ensureDaemonBound()
        if (bound == null) {
            return@withContext ChannelStatus(ChannelState.BINDING_DAEMON, message = "已授权，正在绑定常驻守护进程")
        }
        val uid = runCatching { Shizuku.getUid() }.getOrNull() ?: 2000
        ChannelStatus(
            state = ChannelState.READY,
            uid = uid,
            message = if (uid == 0) "Sui / Root 常驻守护就绪 (UID 0)" else "Shizuku 常驻守护就绪 (UID $uid)",
        )
    }

    /**
     * 利用已获 Shizuku UID 2000 权限为本应用执行系统保活自举豁免。
     * 同时放行 SYSTEM_ALERT_WINDOW，供四态悬浮接管条在模拟点击期间显示暂停、接管与停止入口。
     */
    suspend fun bootstrapKeepAlive(): ShellResult {
        val pkg = context.packageName
        val cmd = "dumpsys deviceidle whitelist +$pkg && cmd appops set $pkg RUN_IN_BACKGROUND allow && cmd appops set $pkg RUN_ANY_IN_BACKGROUND allow && cmd appops set $pkg SYSTEM_ALERT_WINDOW allow"
        return execCommandJson(cmd, timeoutMs = 10_000L)
    }

    override suspend fun probeIdentity(): ShellResult = withDaemon { it.probeIdentity() }

    override suspend fun resolvePathJson(path: String): ShellResult = withDaemon { it.resolvePathJson(path) }

    override suspend fun inspectPathJson(path: String, includeContent: Boolean, recursive: Boolean): PathInspection = withContext(Dispatchers.IO) {
        val service = ensureDaemonBound() ?: return@withContext PathInspection(false, path, errorCode = "ERR_SHIZUKU_NOT_READY")
        runCatching { json.decodeFromString<PathInspection>(service.inspectPathJson(path, includeContent, recursive)) }
            .getOrElse { PathInspection(false, path, errorCode = "ERR_PATH_INSPECTION_FAILED") }
    }

    override suspend fun execCommandJson(command: String, timeoutMs: Long, maxOutputBytes: Int): ShellResult =
        withDaemon { it.execCommandJson(command, timeoutMs, maxOutputBytes) }

    override suspend fun listDirectoryJson(path: String, maxEntries: Int, sortBySize: Boolean): ShellResult =
        withDaemon { it.listDirectoryJson(path, maxEntries, sortBySize) }

    override suspend fun dumpUiTreeJson(includeBase64Preview: Boolean): UiNodeTree = withContext(Dispatchers.IO) {
        val service = ensureDaemonBound() ?: return@withContext UiNodeTree(ok = false, errorCode = "ERR_SHIZUKU_NOT_READY")
        runCatching {
            val raw = service.dumpUiTreeJson(includeBase64Preview)
            json.decodeFromString<UiNodeTree>(raw)
        }.getOrElse {
            UiNodeTree(ok = false, errorCode = "ERR_UI_DUMP_FAILED")
        }
    }

    override suspend fun injectInput(event: UiInputEvent): Boolean = withContext(Dispatchers.IO) {
        val service = ensureDaemonBound() ?: return@withContext false
        runCatching {
            when (event) {
                is UiInputEvent.Tap -> service.injectTap(event.x, event.y)
                is UiInputEvent.Swipe -> service.injectSwipe(event.x1, event.y1, event.x2, event.y2, event.durationMs)
                is UiInputEvent.Key -> service.injectKeyEvent(event.keyCode)
                is UiInputEvent.TextViaClipboard -> {
                    val copied = withContext(Dispatchers.Main) {
                        runCatching {
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            cm.setPrimaryClip(ClipData.newPlainText("ds_on_andr_input", event.text))
                            true
                        }.getOrDefault(false)
                    }
                    if (copied) {
                        delay(120L)
                        if (service.injectKeyEvent(279)) return@withContext true
                    }
                    service.injectTextViaClipboard(event.text)
                }
            }
        }.getOrDefault(false)
    }

    override suspend fun installApkJson(apkPath: String, grantRuntimePerms: Boolean): ShellResult =
        withDaemon { it.installApkJson(apkPath, grantRuntimePerms) }

    override suspend fun writeFileWithBackupJson(
        targetPath: String,
        newContentUtf8: String,
        backupPath: String,
    ): ShellResult = withDaemon { it.writeFileWithBackupJson(targetPath, newContentUtf8, backupPath) }

    override suspend fun writeFileWithBackupCheckedJson(targetPath: String, newContentUtf8: String, backupPath: String, expectedRevision: String): ShellResult =
        withDaemon { it.writeFileWithBackupCheckedJson(targetPath, newContentUtf8, backupPath, expectedRevision) }

    override suspend fun abortActiveOperations() {
        withContext(Dispatchers.IO) {
            runCatching { daemon?.abortActiveOperations() }
        }
    }

    fun unbindDaemon() {
        synchronized(bindLock) {
            val args = activeArgs
            val conn = activeConnection
            daemon = null
            activeArgs = null
            activeConnection = null
            if (args != null && conn != null) {
                mainHandler.post {
                    runCatching { Shizuku.unbindUserService(args, conn, false) }
                }
            }
        }
    }

    private suspend fun withDaemon(block: (IPrivilegedDaemon) -> String): ShellResult = withContext(Dispatchers.IO) {
        val service = ensureDaemonBound()
            ?: return@withContext ShellResult(
                ok = false,
                exitCode = -1,
                stderr = "Shizuku 守护服务未就绪",
                errorCode = "ERR_SHIZUKU_NOT_READY",
            )
        runCatching {
            json.decodeFromString<ShellResult>(block(service))
        }.getOrElse { e ->
            ShellResult(ok = false, exitCode = -1, stderr = e.message ?: "IPC 异常", errorCode = "ERR_SHIZUKU_IPC")
        }
    }

    private fun ensureDaemonBound(): IPrivilegedDaemon? {
        daemon?.takeIf { it.asBinder().isBinderAlive }?.let { return it }
        if (!isPermissionGranted()) return null

        val latch = CountDownLatch(1)
        val serviceVersion = runCatching {
            @Suppress("DEPRECATION")
            context.packageManager.getPackageInfo(context.packageName, 0).versionCode
        }.getOrDefault(1)

        val args = Shizuku.UserServiceArgs(ComponentName(context, ShizukuUserService::class.java))
            .tag("ds_on_andr_daemon")
            .processNameSuffix("privileged_daemon")
            .version(serviceVersion)
            .daemon(true)

        val conn = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
                if (service != null) {
                    daemon = IPrivilegedDaemon.Stub.asInterface(service)
                }
                latch.countDown()
                onStateChanged()
            }

            override fun onServiceDisconnected(name: ComponentName?) {
                daemon = null
                onStateChanged()
            }
        }

        synchronized(bindLock) {
            activeArgs = args
            activeConnection = conn
        }
        mainHandler.post {
            runCatching { Shizuku.bindUserService(args, conn) }.onFailure { latch.countDown() }
        }
        latch.await(10, TimeUnit.SECONDS)
        return daemon?.takeIf { it.asBinder().isBinderAlive }
    }

    private fun isShizukuInstalled(): Boolean = runCatching {
        context.packageManager.getApplicationInfo("moe.shizuku.privileged.api", 0)
        true
    }.getOrDefault(false) || isBinderAlive()

    private fun isBinderAlive(): Boolean = runCatching { Shizuku.pingBinder() }.getOrDefault(false)

    private fun isPermissionGranted(): Boolean = runCatching {
        isBinderAlive() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
    }.getOrDefault(false)

    companion object {
        private const val SHIZUKU_REQUEST_CODE = 1042
    }
}
