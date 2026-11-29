package com.tvstandby.standby.strategy

import android.content.Context
import android.view.KeyEvent
import com.tvstandby.core.model.StandbyMode
import com.tvstandby.core.util.Logs
import com.tvstandby.standby.StandbyStrategy
import java.util.concurrent.TimeUnit

/**
 * root 方案：`su -c input keyevent 223`（KEYCODE_SLEEP）。
 *
 * 适用：已 root 的电视盒子 / 工程机。这是 Android TV 上最接近“电源键待机”的做法。
 * 注意：调用会阻塞，必须在后台线程执行；`su` 可能等待用户授权，因此加了 4 秒超时守护线程。
 */
class RootStrategy : StandbyStrategy {

    override val mode: StandbyMode = StandbyMode.ROOT

    @Volatile
    private var rootAvailable: Boolean? = null

    override fun isAvailable(context: Context): Boolean {
        rootAvailable?.let { return it }
        val available = runCatching { exec("id") }.getOrDefault(false)
        rootAvailable = available
        Logs.i(TAG, "root 可用性: $available")
        return available
    }

    override fun execute(context: Context) {
        val keyCode = KeyEvent.KEYCODE_SLEEP
        if (!exec("input keyevent $keyCode")) {
            throw IllegalStateException("root 执行 input keyevent 失败")
        }
    }

    private fun exec(command: String): Boolean {
        var process: Process? = null
        var killer: Thread? = null
        return try {
            val started = Runtime.getRuntime().exec(arrayOf("su", "-c", command))
            process = started
            killer = Thread {
                try {
                    TimeUnit.MILLISECONDS.sleep(TIMEOUT_MS)
                    started.destroy()
                } catch (_: InterruptedException) {
                    // 正常退出，无需处理
                }
            }.apply {
                isDaemon = true
                start()
            }
            started.waitFor() == 0
        } catch (t: Throwable) {
            Logs.w(TAG, "root 命令执行异常: ${t.message}")
            false
        } finally {
            killer?.interrupt()
            runCatching { process?.destroy() }
        }
    }

    companion object {
        private const val TAG = "RootStrategy"
        private const val TIMEOUT_MS = 4_000L
    }
}
