package io.github.jiangyulin1.dsonandr.ui

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView

/**
 * 极简悬浮人机接管控制条：
 * 平时完全隐藏零打扰；仅在 AI 执行界面模拟点击（ui_*）时浮现于屏幕顶部安全区，
 * 允许用户无需切出当前屏幕即可一键「暂停 / 我来点」（原地手动纠偏后再继续）或「停止」。
 */
class UiAutomationOverlay(
    private val context: Context,
    private val onPauseToggle: (Boolean) -> Unit,
    private val onEmergencyStop: () -> Unit,
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager

    private var rootView: LinearLayout? = null
    private var statusText: TextView? = null
    private var pauseButton: TextView? = null
    private var isPaused: Boolean = false

    fun showOrUpdate(actionLabel: String) {
        mainHandler.post {
            if (!canDrawOverlay()) return@post
            if (rootView == null) {
                attachOverlay(actionLabel)
            } else {
                statusText?.text = if (isPaused) "已暂停 · 请手动操作" else actionLabel
            }
        }
    }

    fun hide() {
        mainHandler.post {
            isPaused = false
            rootView?.let { v ->
                runCatching { windowManager.removeView(v) }
            }
            rootView = null
            statusText = null
            pauseButton = null
        }
    }

    private fun canDrawOverlay(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(context)

    private fun attachOverlay(initialLabel: String) {
        val dp = { v: Int ->
            TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), context.resources.displayMetrics).toInt()
        }

        val container = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(8), dp(10), dp(8))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(24).toFloat()
                setColor(Color.parseColor("#F7FFFFFF"))
                setStroke(dp(1), Color.parseColor("#E2E8F0"))
            }
            elevation = dp(6).toFloat()
        }

        val dot = View(context).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#4D6BFE"))
            }
            layoutParams = LinearLayout.LayoutParams(dp(8), dp(8)).apply {
                marginEnd = dp(8)
            }
        }

        val label = TextView(context).apply {
            text = initialLabel
            setTextColor(Color.parseColor("#111827"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            maxLines = 1
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                marginEnd = dp(10)
            }
        }

        val pauseBtn = TextView(context).apply {
            text = "暂停"
            setTextColor(Color.parseColor("#4D6BFE"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(dp(10), dp(5), dp(10), dp(5))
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
                label.text = if (isPaused) "已暂停 · 请手动操作" else "正在恢复..."
                onPauseToggle(isPaused)
            }
        }

        val stopBtn = TextView(context).apply {
            text = "停止"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(dp(10), dp(5), dp(10), dp(5))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(14).toFloat()
                setColor(Color.parseColor("#E5484D"))
            }
            setOnClickListener {
                onEmergencyStop()
                hide()
            }
        }

        container.addView(dot)
        container.addView(label)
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
            statusText = label
            pauseButton = pauseBtn
        }
    }
}
