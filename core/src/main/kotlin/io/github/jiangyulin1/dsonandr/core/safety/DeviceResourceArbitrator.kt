package io.github.jiangyulin1.dsonandr.core.safety

import io.github.jiangyulin1.dsonandr.core.tools.ResourceLockKind
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.ConcurrentHashMap

/**
 * 物理设备资源仲裁器。
 * 保证并发多会话与多子智能体环境下：
 * 1. 前台物理屏幕焦点（UI 模拟点击）全局串行互斥，并支持悬浮控制条“暂停 / 我来点”人机协同接管；
 * 2. 同一应用包名的权限/配置写入动作串行排队；
 * 3. 只读探针与跨包操作保持完全并发。
 */
class DeviceResourceArbitrator {
    private val uiScreenMutex = Mutex()
    private val packageWriteLocks = ConcurrentHashMap<String, Mutex>()
    private val _uiPaused = MutableStateFlow(false)
    val uiPaused: StateFlow<Boolean> = _uiPaused.asStateFlow()

    fun pauseUi() {
        _uiPaused.value = true
    }

    fun resumeUi() {
        _uiPaused.value = false
    }

    suspend fun <T> withUiLock(block: suspend () -> T): T {
        _uiPaused.first { !it }
        return uiScreenMutex.withLock {
            _uiPaused.first { !it }
            block()
        }
    }

    suspend fun <T> withPackageWriteLock(packageName: String, block: suspend () -> T): T {
        val key = if (packageName.startsWith('/')) "_filesystem_" else packageName
        val lock = packageWriteLocks.computeIfAbsent(key) { Mutex() }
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
