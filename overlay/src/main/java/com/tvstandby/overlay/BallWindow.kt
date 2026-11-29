package com.tvstandby.overlay

import android.content.Context
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.TextView
import com.tvstandby.core.util.Logs
import kotlin.math.abs

/**
 * 全局悬浮球（系统级 Window，覆盖在所有应用之上）。
 *
 * 交互：
 * - 拖动：移动位置，松手后坐标持久化（下次开机回到原处）；
 * - 单击：立即待机（可在设置中关闭，关闭后单击打开设置）；
 * - 长按 700ms：打开设置页（电视遥控器点不到悬浮球时，也可以用通知栏或桌面入口进入设置）。
 *
 * 注意：窗口带 FLAG_NOT_FOCUSABLE，因此**不会抢遥控器焦点**，也不会影响电视的正常按键操作。
 */
class BallWindow(
    private val context: Context,
    private val initialX: Int,
    private val initialY: Int,
    private val onTap: () -> Unit,
    private val onLongTap: () -> Unit,
    private val onPositionChanged: (Int, Int) -> Unit,
) {

    private val windowManager: WindowManager =
        context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val handler = Handler(Looper.getMainLooper())

    private var rootView: View? = null
    private var label: TextView? = null
    private var layoutParams: WindowManager.LayoutParams? = null
    private var attached = false
    private var alertState = false

    fun show(): Boolean {
        if (attached) return true

        val size = dp(BALL_SIZE_DP)
        val view = LayoutInflater.from(context).inflate(R.layout.view_floating_ball, null)
        val text = view.findViewById<TextView>(R.id.ball_text)

        val params = WindowManager.LayoutParams(
            size,
            size,
            windowType(),
            windowFlags(),
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            val metrics = context.resources.displayMetrics
            x = if (initialX == Int.MIN_VALUE) {
                (metrics.widthPixels - size - dp(MARGIN_DP)).coerceAtLeast(0)
            } else {
                initialX.coerceIn(0, (metrics.widthPixels - size).coerceAtLeast(0))
            }
            y = if (initialY == Int.MIN_VALUE) {
                (metrics.heightPixels / 3).coerceAtLeast(0)
            } else {
                initialY.coerceIn(0, (metrics.heightPixels - size).coerceAtLeast(0))
            }
        }

        attachGesture(view, params, size)

        return try {
            windowManager.addView(view, params)
            rootView = view
            label = text
            layoutParams = params
            attached = true
            Logs.i(TAG, "悬浮球已显示 @(${params.x}, ${params.y})")
            true
        } catch (t: Throwable) {
            // 权限被回收（revoke）或系统禁止叠加窗口时会走到这里
            Logs.e(TAG, "添加悬浮球失败", t)
            attached = false
            false
        }
    }

    fun remove() {
        val view = rootView ?: return
        runCatching { windowManager.removeView(view) }
            .onFailure { Logs.w(TAG, "移除悬浮球失败: ${it.message}") }
        rootView = null
        label = null
        layoutParams = null
        attached = false
        alertState = false
    }

    fun isAttached(): Boolean = attached

    /** 每秒调用一次；文本与状态都未变化时不做任何 View 操作。 */
    fun render(text: String, alert: Boolean) {
        val view = label ?: return
        if (view.text.toString() != text) {
            view.text = text
        }
        if (alertState != alert) {
            alertState = alert
            view.setBackgroundResource(if (alert) R.drawable.bg_ball_alert else R.drawable.bg_ball)
        }
    }

    private fun attachGesture(view: View, params: WindowManager.LayoutParams, size: Int) {
        val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
        var downRawX = 0f
        var downRawY = 0f
        var originX = 0
        var originY = 0
        var dragging = false
        var longPressFired = false
        var pressStartAt = 0L

        val longPressRunnable = Runnable {
            longPressFired = true
            Logs.i(TAG, "悬浮球长按")
            onLongTap()
        }

        view.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = event.rawX
                    downRawY = event.rawY
                    originX = params.x
                    originY = params.y
                    dragging = false
                    longPressFired = false
                    pressStartAt = System.currentTimeMillis()
                    handler.postDelayed(longPressRunnable, LONG_PRESS_MS)
                    true
                }

                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - downRawX
                    val dy = event.rawY - downRawY
                    if (!dragging && (abs(dx) > touchSlop || abs(dy) > touchSlop)) {
                        dragging = true
                        handler.removeCallbacks(longPressRunnable)
                    }
                    if (dragging) {
                        val metrics = context.resources.displayMetrics
                        val maxX = (metrics.widthPixels - size).coerceAtLeast(0)
                        val maxY = (metrics.heightPixels - size).coerceAtLeast(0)
                        params.x = (originX + dx.toInt()).coerceIn(0, maxX)
                        params.y = (originY + dy.toInt()).coerceIn(0, maxY)
                        runCatching { windowManager.updateViewLayout(view, params) }
                    }
                    true
                }

                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    handler.removeCallbacks(longPressRunnable)
                    if (dragging) {
                        onPositionChanged(params.x, params.y)
                    } else if (!longPressFired &&
                        event.actionMasked == MotionEvent.ACTION_UP &&
                        System.currentTimeMillis() - pressStartAt < LONG_PRESS_MS
                    ) {
                        onTap()
                    }
                    true
                }

                else -> false
            }
        }
    }

    private fun windowType(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

    private fun windowFlags(): Int =
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS

    private fun dp(value: Float): Int = (value * context.resources.displayMetrics.density).toInt()

    companion object {
        private const val TAG = "BallWindow"
        private const val BALL_SIZE_DP = 68f
        private const val MARGIN_DP = 24f
        private const val LONG_PRESS_MS = 700L
    }
}
