package io.github.jiangyulin1.dsonandr.core.channel

import io.github.jiangyulin1.dsonandr.core.model.ChannelStatus
import io.github.jiangyulin1.dsonandr.core.model.ShellResult
import io.github.jiangyulin1.dsonandr.core.model.UiInputEvent
import io.github.jiangyulin1.dsonandr.core.model.UiNodeTree
import io.github.jiangyulin1.dsonandr.core.model.PathInspection

/**
 * 特权底层通道抽象接口。
 * 生产环境由 Android 层的 `ShizukuChannel` 经 AIDL 绑定 `ShizukuUserService` 实现，
 * JVM 单元测试环境注入 `MockShizukuChannel`。
 */
interface PrivilegedChannel {
    suspend fun status(): ChannelStatus

    suspend fun probeIdentity(): ShellResult

    suspend fun resolvePathJson(path: String): ShellResult =
        ShellResult(false, -1, errorCode = "ERR_PATH_RESOLUTION_UNAVAILABLE")

    suspend fun inspectPathJson(path: String, includeContent: Boolean = false, recursive: Boolean = false): PathInspection =
        PathInspection(false, path, errorCode = "ERR_PATH_INSPECTION_UNAVAILABLE")

    suspend fun execCommandJson(
        command: String,
        timeoutMs: Long = 30_000L,
        maxOutputBytes: Int = 65_536,
    ): ShellResult

    suspend fun listDirectoryJson(
        path: String,
        maxEntries: Int = 100,
        sortBySize: Boolean = false,
    ): ShellResult

    suspend fun dumpUiTreeJson(includeBase64Preview: Boolean = false): UiNodeTree

    suspend fun injectInput(event: UiInputEvent): Boolean

    suspend fun installApkJson(apkPath: String, grantRuntimePerms: Boolean = false): ShellResult

    suspend fun writeFileWithBackupJson(
        targetPath: String,
        newContentUtf8: String,
        backupPath: String,
    ): ShellResult

    suspend fun writeFileWithBackupCheckedJson(targetPath: String, newContentUtf8: String, backupPath: String, expectedRevision: String): ShellResult =
        ShellResult(false, -1, errorCode = "ERR_CHECKED_WRITE_UNAVAILABLE")

    suspend fun abortActiveOperations()
}
