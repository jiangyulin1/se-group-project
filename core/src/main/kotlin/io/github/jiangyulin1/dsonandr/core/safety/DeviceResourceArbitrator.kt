package io.github.jiangyulin1.dsonandr.core.safety

import io.github.jiangyulin1.dsonandr.core.tools.ResourceLockKind
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.ConcurrentHashMap

/**
 * 物理设备资源仲裁器。
 * 保证并发多会话与多子智能体环境下：
 * 1. 前台物理屏幕焦点（UI 模拟点击）全局串行互斥；
 * 2. 同一应用包名的权限/配置写入动作串行排队；
 * 3. 只读探针与跨包操作保持完全并发。
 */
class DeviceResourceArbitrator {
    private val uiScreenMutex = Mutex()
    private val packageWriteLocks = ConcurrentHashMap<String, Mutex>()

    suspend fun <T> withUiLock(block: suspend () -> T): T = uiScreenMutex.withLock { block() }

    suspend fun <T> withPackageWriteLock(packageName: String, block: suspend () -> T): T {
        val lock = packageWriteLocks.computeIfAbsent(packageName) { Mutex() }
        return lock.withLock { block() }
    }

    suspend fun <T> withResourceLock(
        lockKind: ResourceLockKind,
        targetEntity: String?,
        block: suspend () -> T,
    ): T = when (lockKind) {
        ResourceLockKind.NONE -> block()
        ResourceLockKind.UI_SCREEN -> withUiLock(block)
        ResourceLockKind.PACKAGE_WRITE -> withPackageWriteLock(targetEntity.orEmpty().ifBlank { "_global_" }, block)
    }
}
