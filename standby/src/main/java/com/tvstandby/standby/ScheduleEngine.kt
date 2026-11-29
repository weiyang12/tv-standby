package com.tvstandby.standby

import android.os.Handler
import android.os.Looper
import com.tvstandby.core.data.SettingsRepository
import com.tvstandby.core.util.Logs

/**
 * 倒计时引擎（核心时序逻辑）。
 *
 * 三条设计原则：
 * 1. **绝对时间驱动**：只保存“目标时间戳”，每次 tick 都用 now 重新计算剩余时间，
 *    因此不存在 Handler postDelayed(1000) 的累积误差，也不会因为一次 GC/卡顿而“越走越慢”。
 * 2. **只在秒数变化时回调**：UI 每秒最多刷新一次；即使 tick 被延迟到 1.3s 后，
 *    显示的时间依然正确（不会跳秒），只是刷新时刻略有偏移。
 * 3. **目标持久化**：每次重置都写入 SharedPreferences，进程被杀/重启后从剩余时间续算，
 *    而不是“从头再来 15 分钟”。
 *
 * 时钟跳变处理：
 * - 系统时间被大幅回拨（剩余时间 > 总时长 + 5s）→ 判定为时钟异常，重新计时；
 * - 开关机、休眠恢复导致的时间前跳 → 剩余时间直接变负 → 立即触发一次待机。
 */
class ScheduleEngine(private val repository: SettingsRepository) {

    interface Listener {
        /** 每秒（秒数变化时）回调，[remainingMs] 已归零保护 */
        fun onTick(remainingMs: Long, totalMs: Long)

        /** 到点回调，同一次倒计时只会回调一次 */
        fun onDue()
    }

    /** 目标时间变化（重置/启动）时回调，用于更新看门狗闹钟 */
    var onTargetChanged: ((Long) -> Unit)? = null

    private val handler = Handler(Looper.getMainLooper())

    private var listener: Listener? = null
    private var targetAt = 0L
    private var totalMs = 0L
    private var running = false
    private var paused = false
    private var dueFired = false
    private var lastRenderedSecond = -1L

    val targetAtMillis: Long get() = targetAt

    /** 当前周期的总时长（毫秒），进度条/调试用 */
    fun periodMs(): Long = totalMs

    fun remainingMs(): Long = (targetAt - System.currentTimeMillis()).coerceAtLeast(0L)

    fun isPaused(): Boolean = paused

    fun attach(listener: Listener) {
        this.listener = listener
    }

    fun detach() {
        listener = null
        stop()
    }

    /**
     * 启动倒计时：如果持久化的目标时间仍然合理（在未来且不超过一个周期），就续算；否则重新计时。
     */
    fun start() {
        totalMs = intervalMs()
        val now = System.currentTimeMillis()
        val saved = repository.current.nextTriggerAtMillis
        targetAt = if (saved > now && saved - now <= totalMs + GRACE_MS) {
            Logs.i(TAG, "续算上次剩余的倒计时 ${(saved - now) / 1000}s")
            saved
        } else {
            now + totalMs
        }
        running = true
        paused = false
        dueFired = false
        lastRenderedSecond = -1L
        persistTarget()
        Logs.i(TAG, "倒计时启动：间隔=${totalMs / 1000}s")
        handler.removeCallbacks(ticker)
        ticker.run()
    }

    /** 从当前时间重新计时（用户点“重新计时”、屏幕点亮、待机成功之后调用） */
    fun reset() {
        totalMs = intervalMs()
        targetAt = System.currentTimeMillis() + totalMs
        running = true
        paused = false
        dueFired = false
        lastRenderedSecond = -1L
        persistTarget()
        handler.removeCallbacks(ticker)
        ticker.run()
    }

    /** 用户在设置页修改了间隔 */
    fun onIntervalChanged() {
        Logs.i(TAG, "间隔已修改为 ${repository.current.intervalMinutes} 分钟，重新计时")
        reset()
    }

    /** 暂停（待机反复失败时停表，避免无限重试） */
    fun pause() {
        paused = true
        handler.removeCallbacks(ticker)
        Logs.w(TAG, "倒计时已暂停")
    }

    /** 恢复（用户重新授权后） */
    fun resume() {
        if (running && paused) {
            paused = false
            dueFired = false
            if (targetAt <= System.currentTimeMillis()) {
                targetAt = System.currentTimeMillis() + intervalMs()
            }
            persistTarget()
            handler.removeCallbacks(ticker)
            ticker.run()
        } else {
            start()
        }
    }

    fun stop() {
        running = false
        paused = false
        handler.removeCallbacksAndMessages(null)
    }

    private val ticker = object : Runnable {
        override fun run() {
            if (!running || paused) return

            val remaining = targetAt - System.currentTimeMillis()

            // 时钟被大幅回拨：目标时间变得比一个完整周期还远，说明系统时间不可信
            if (remaining > totalMs + CLOCK_JUMP_TOLERANCE_MS) {
                Logs.w(TAG, "检测到系统时间回拨（剩余 ${remaining / 1000}s），重置倒计时")
                reset()
                return
            }

            val displayMs = remaining.coerceAtLeast(0L)
            val second = (displayMs + 999L) / 1000L
            if (second != lastRenderedSecond) {
                lastRenderedSecond = second
                listener?.onTick(displayMs, totalMs)
            }

            if (remaining <= 0L) {
                if (!dueFired) {
                    dueFired = true
                    Logs.i(TAG, "倒计时结束，触发待机")
                    listener?.onDue()
                }
                return
            }

            // 对齐到下一个整秒边界：误差只来自系统调度，不累积
            val delay = (1000L - (remaining % 1000L)).coerceIn(150L, 1000L)
            handler.postDelayed(this, delay)
        }
    }

    private fun persistTarget() {
        repository.updateNextTriggerAt(targetAt)
        onTargetChanged?.invoke(targetAt)
    }

    private fun intervalMs(): Long =
        repository.current.intervalMinutes.coerceAtLeast(1) * 60_000L

    companion object {
        private const val TAG = "ScheduleEngine"

        /** 允许续算的宽限：目标时间晚于“一个周期 + 60s”就认为配置已过期 */
        private const val GRACE_MS = 60_000L

        /** 时钟回拨容忍度 */
        private const val CLOCK_JUMP_TOLERANCE_MS = 5_000L
    }
}
