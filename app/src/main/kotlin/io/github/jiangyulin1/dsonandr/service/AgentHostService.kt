package io.github.jiangyulin1.dsonandr.service

import android.app.Service
import android.content.Intent
import android.os.IBinder

/**
 * 多会话并发引擎前台托管服务骨架（由核心运行时与 Shizuku 通道联调接入）。
 */
class AgentHostService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        return START_STICKY
    }
}
