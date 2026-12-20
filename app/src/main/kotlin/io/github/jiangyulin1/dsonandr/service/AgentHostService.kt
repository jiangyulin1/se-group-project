package io.github.jiangyulin1.dsonandr.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import io.github.jiangyulin1.dsonandr.DsOnAndrApp
import io.github.jiangyulin1.dsonandr.core.model.AgentEvent
import io.github.jiangyulin1.dsonandr.core.model.SessionState
import io.github.jiangyulin1.dsonandr.ui.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * 多会话并发运行时前台托管服务：
 * 1. 维护低打扰常驻通知，实时呈现并行会话数与“急停全部任务”快捷操作；
 * 2. 监听后台会话触发的 ApprovalRequested 事件并发送非打扰待审批通知；
 * 3. 与 Shizuku 常驻守护进程协同实现后台保活。
 */
class AgentHostService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureNotificationChannels()
        startForeground(ONGOING_NOTIFICATION_ID, buildOngoingNotification(runningCount = 0, pendingApprovals = 0))
        observeRuntime()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_EMERGENCY_STOP) {
            val container = (application as DsOnAndrApp).container
            serviceScope.launch {
                container.runtimeCoordinator.emergencyStopAllUiTasks()
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun observeRuntime() {
        val runtime = (application as DsOnAndrApp).container.runtimeCoordinator
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        serviceScope.launch {
            runtime.sessionSummaries.collect { summaries ->
                val running = summaries.count { it.state == SessionState.RUNNING || it.state == SessionState.PLANNING }
                val pending = runtime.pendingApprovalRequests.value.size
                nm.notify(ONGOING_NOTIFICATION_ID, buildOngoingNotification(running, pending))
            }
        }

        serviceScope.launch {
            var notified = emptySet<String>()
            runtime.pendingApprovalRequests.collect { requests ->
                val background = requests.filter { !it.foreground }
                val currentIds = background.map { it.approvalId }.toSet()
                (notified - currentIds).forEach { nm.cancel(it,APPROVAL_NOTIFICATION_ID) }
                notified = currentIds
                for (request in background) {
                    val openIntent = approvalIntent(this@AgentHostService,request.sessionId,request.approvalId)
                    val pi = PendingIntent.getActivity(
                        this@AgentHostService,
                        0,
                        openIntent,
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                    )
                    val notification = NotificationCompat.Builder(this@AgentHostService, CHANNEL_APPROVAL_ID)
                        .setSmallIcon(android.R.drawable.ic_dialog_alert)
                        .setContentTitle("后台任务等待审批：${request.previewTitle}")
                        .setContentText(request.previewDetail.take(120))
                        .setPriority(NotificationCompat.PRIORITY_HIGH)
                        .setAutoCancel(true)
                        .setOnlyAlertOnce(true)
                        .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                        .setContentIntent(pi)
                        .build()
                    nm.notify(request.approvalId,APPROVAL_NOTIFICATION_ID,notification)
                }
            }
        }
    }

    private fun buildOngoingNotification(runningCount: Int, pendingApprovals: Int): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_NEW_TASK
        }
        val openPi = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val stopIntent = Intent(this, AgentHostService::class.java).apply {
            action = ACTION_EMERGENCY_STOP
        }
        val stopPi = PendingIntent.getService(
            this,
            1,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val statusText = when {
            pendingApprovals > 0 -> "运行中 $runningCount 个会话 · $pendingApprovals 项待审批"
            runningCount > 0 -> "正在后台并发执行 $runningCount 个任务"
            else -> "常驻就绪 · Shizuku 运维运行时在线"
        }
        return NotificationCompat.Builder(this, CHANNEL_ONGOING_ID)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle("ds-on-andr 运行时服务")
            .setContentText(statusText)
            .setOngoing(true)
            .setContentIntent(openPi)
            .addAction(android.R.drawable.ic_media_pause, "急停全部任务", stopPi)
            .build()
    }

    private fun ensureNotificationChannels() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ONGOING_ID,
                    "常驻运维运行时",
                    NotificationManager.IMPORTANCE_LOW,
                ),
            )
            nm.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_APPROVAL_ID,
                    "后台任务待审批提醒",
                    NotificationManager.IMPORTANCE_HIGH,
                ),
            )
        }
    }

    companion object {
        const val ACTION_EMERGENCY_STOP = "io.github.jiangyulin1.dsonandr.action.EMERGENCY_STOP"
        const val EXTRA_SESSION_ID = "extra_session_id"
        private const val CHANNEL_ONGOING_ID = "ds_on_andr_ongoing"
        private const val CHANNEL_APPROVAL_ID = "ds_on_andr_approval"
        private const val ONGOING_NOTIFICATION_ID = 1001
        private const val APPROVAL_NOTIFICATION_ID = 1002

        internal fun approvalIntent(context: Context, sessionId: String, approvalId: String): Intent =
            Intent(context,MainActivity::class.java).apply {
                flags=Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_NEW_TASK
                data=android.net.Uri.Builder().scheme("dsonandr").authority("approval").appendPath(approvalId).build()
                putExtra(EXTRA_SESSION_ID,sessionId)
            }
    }
}
