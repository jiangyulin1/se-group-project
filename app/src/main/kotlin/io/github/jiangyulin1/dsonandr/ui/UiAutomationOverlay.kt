package io.github.jiangyulin1.dsonandr.ui

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView

enum class OverlayRunState(val dotColorHex: String, val badgeText: String) {
    RUNNING("#4D6BFE", "正在推进"),
    PAUSED("#F59E0B", "已暂停"),
    BLOCKED("#E5484D", "无法推进"),
    COMPLETED("#10B981", "已完成"),
}

/**
 * 极简悬浮人机接管控制条（增强状态与进度版）：
 * 平时完全隐藏零打扰；在 AI 执行界面模拟点击（ui_*）期间浮现于屏幕顶部安全区，
 * 实时展示「正在推进 / 已暂停 / 无法推进 / 已完成」状态灯、当前步数进度与具体动作或受阻原因，
 * 支持用户无需切屏即可原地「暂停 / 继续」手动接管或 0.1 秒「停止」。
 */
class UiAutomationOverlay(
    private val context: Context,
    private val onPauseToggle: (Boolean) -> Unit,
    private val onEmergencyStop: () -> Unit,
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager

    private var rootView: LinearLayout? = null
    private var dotView: View? = null
    private var titleText: TextView? = null
    private var detailText: TextView? = null
    private var pauseButton: TextView? = null
    private var isPaused: Boolean = false
    private var pendingAutoHide: Runnable? = null

    fun updateState(
        runState: OverlayRunState,
        stepCount: Int,
        detail: String,
        autoHideDelayMs: Long? = null,
    ) {
        mainHandler.post {
            if (!canDrawOverlay()) return@post
            cancelAutoHide()

            val effectiveState = if (isPaused && runState == OverlayRunState.RUNNING) OverlayRunState.PAUSED else runState
            val stepSuffix = if (stepCount > 0) " · 第 $stepCount 步" else ""
            val header = "${effectiveState.badgeText}$stepSuffix"
            val body = if (effectiveState == OverlayRunState.PAUSED) "请直接在当前界面手动操作，完成后点继续" else detail

            if (rootView == null) {
                attachOverlay(effectiveState, header, body)
            } else {
                applyVisualState(effectiveState, header, body)
            }

            if (autoHideDelayMs != null && autoHideDelayMs > 0L) {
                val r = Runnable { hideInternal() }
                pendingAutoHide = r
                mainHandler.postDelayed(r, autoHideDelayMs)
            }
        }
    }

    fun hide() {
        mainHandler.post {
            cancelAutoHide()
            hideInternal()
        }
    }

    private fun hideInternal() {
        isPaused = false
        rootView?.let { v ->
            runCatching { windowManager.removeView(v) }
        }
        rootView = null
        dotView = null
        titleText = null
        detailText = null
        pauseButton = null
    }

    private fun cancelAutoHide() {
        pendingAutoHide?.let { mainHandler.removeCallbacks(it) }
        pendingAutoHide = null
    }

    private fun applyVisualState(state: OverlayRunState, header: String, body: String) {
        (dotView?.background as? GradientDrawable)?.setColor(Color.parseColor(state.dotColorHex))
        titleText?.text = header
        titleText?.setTextColor(
            if (state == OverlayRunState.BLOCKED) Color.parseColor("#BE123C") else Color.parseColor("#111827"),
        )
        detailText?.text = body
        (rootView?.background as? GradientDrawable)?.setStroke(
            dp(1),
            if (state == OverlayRunState.BLOCKED) Color.parseColor("#FECDD3") else Color.parseColor("#E2E8F0"),
        )
        pauseButton?.visibility = if (state == OverlayRunState.COMPLETED) View.GONE else View.VISIBLE
        if (state == OverlayRunState.BLOCKED && !isPaused) {
            pauseButton?.text = "接管"
        } else if (!isPaused) {
            pauseButton?.text = "暂停"
        }
    }

    private fun canDrawOverlay(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(context)

    private fun dp(v: Int): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), context.resources.displayMetrics).toInt()

    private fun attachOverlay(initialState: OverlayRunState, header: String, body: String) {
        val container = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(8), dp(10), dp(8))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(20).toFloat()
                setColor(Color.parseColor("#FAFFFFFF"))
                setStroke(dp(1), Color.parseColor("#E2E8F0"))
            }
            elevation = dp(6).toFloat()
        }

        val dot = View(context).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor(initialState.dotColorHex))
            }
            layoutParams = LinearLayout.LayoutParams(dp(9), dp(9)).apply {
                marginEnd = dp(8)
            }
        }

        val textColumn = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                marginEnd = dp(10)
            }
        }

        val title = TextView(context).apply {
            text = header
            setTextColor(Color.parseColor("#111827"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTypeface(null, Typeface.BOLD)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            maxWidth = dp(165)
        }

        val detail = TextView(context).apply {
            text = body
            setTextColor(Color.parseColor("#6B7280"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            maxWidth = dp(165)
        }

        textColumn.addView(title)
        textColumn.addView(detail)

        val pauseBtn = TextView(context).apply {
            text = "暂停"
            setTextColor(Color.parseColor("#4D6BFE"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(dp(10), dp(6), dp(10), dp(6))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(14).toFloat()
                setColor(Color.parseColor("#EEF2FF"))
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                marginEnd = dp(6)
            }
            setOnClickListener {
                isPaused = !isPaused
                text = if (isPaused) "继续" else "暂停"
                if (isPaused) {
                    applyVisualState(OverlayRunState.PAUSED, "已暂停 · 手动接管", "请直接在当前界面操作，完成后点继续")
                } else {
                    applyVisualState(OverlayRunState.RUNNING, "正在推进", "正在恢复界面操作...")
                }
                onPauseToggle(isPaused)
            }
        }

        val stopBtn = TextView(context).apply {
            text = "停止"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(dp(10), dp(6), dp(10), dp(6))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(14).toFloat()
                setColor(Color.parseColor("#E5484D"))
            }
            setOnClickListener {
                onEmergencyStop()
                hideInternal()
            }
        }

        container.addView(dot)
        container.addView(textColumn)
        container.addView(pauseBtn)
        container.addView(stopBtn)

        val windowType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            windowType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = dp(44)
        }

        runCatching {
            windowManager.addView(container, params)
            rootView = container
            dotView = dot
            titleText = title
            detailText = detail
            pauseButton = pauseBtn
            applyVisualState(initialState, header, body)
        }
    }
}
