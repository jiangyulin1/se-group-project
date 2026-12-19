package io.github.jiangyulin1.dsonandr.channel

import io.github.jiangyulin1.dsonandr.core.channel.PrivilegedChannel
import io.github.jiangyulin1.dsonandr.core.model.ChannelState
import io.github.jiangyulin1.dsonandr.core.model.ChannelStatus
import io.github.jiangyulin1.dsonandr.core.model.ShellResult
import io.github.jiangyulin1.dsonandr.core.model.UiInputEvent
import io.github.jiangyulin1.dsonandr.core.model.UiNodeTree

/**
 * Shizuku 通道宿主接口边界占位实现（Sprint 1 Day 2 由 Wa1Wai 替换为真实 UserService AIDL 绑定与保活自举）。
 */
class ShizukuChannelPlaceholder : PrivilegedChannel {
    override suspend fun status(): ChannelStatus =
        ChannelStatus(state = ChannelState.SERVICE_STOPPED, message = "待接入 Shizuku UserService")

    override suspend fun probeIdentity(): ShellResult =
        ShellResult(ok = false, exitCode = -1, errorCode = "ERR_SHIZUKU_NOT_READY", stderr = "尚未绑定 Shizuku")

    override suspend fun execCommandJson(command: String, timeoutMs: Long, maxOutputBytes: Int): ShellResult =
        probeIdentity()

    override suspend fun listDirectoryJson(path: String, maxEntries: Int, sortBySize: Boolean): ShellResult =
        probeIdentity()

    override suspend fun dumpUiTreeJson(includeBase64Preview: Boolean): UiNodeTree =
        UiNodeTree(ok = false, errorCode = "ERR_SHIZUKU_NOT_READY")

    override suspend fun injectInput(event: UiInputEvent): Boolean = false

    override suspend fun installApkJson(apkPath: String, grantRuntimePerms: Boolean): ShellResult =
        probeIdentity()

    override suspend fun writeFileWithBackupJson(targetPath: String, newContentUtf8: String, backupPath: String): ShellResult =
        probeIdentity()

    override suspend fun abortActiveOperations() = Unit
}
