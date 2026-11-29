package com.tvstandby.standby

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.tvstandby.core.model.StandbyMode
import com.tvstandby.core.util.Logs
import com.tvstandby.standby.strategy.AccessibilityStrategy
import com.tvstandby.standby.strategy.DeviceAdminStrategy
import com.tvstandby.standby.strategy.KeyInjectStrategy
import com.tvstandby.standby.strategy.RootStrategy
import com.tvstandby.standby.strategy.SystemSleepStrategy
import java.util.concurrent.Executors
import java.util.concurrent.ExecutorService

/**
 * 待机执行器：把「用户选择的模式」映射为「策略链」，串行尝试直到成功。
 *
 * 线程模型：所有策略在单线程池中执行（root/无障碍调用可能阻塞），结果回调切回主线程，
 * 这样调用方（前台服务）不需要关心线程问题。
 */
class StandbyController private constructor(context: Context) {

    private val appContext: Context = context.applicationContext

    private val executor: ExecutorService = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "standby-dispatch").apply { isDaemon = true }
    }

    private val mainHandler = Handler(Looper.getMainLooper())

    /** 顺序即自动模式的优先级：设备管理器 → 无障碍 → root → 注入按键 → PowerManager。 */
    private val strategies: List<StandbyStrategy> = listOf(
        DeviceAdminStrategy(),
        AccessibilityStrategy(),
        RootStrategy(),
        KeyInjectStrategy(),
        SystemSleepStrategy(),
    )

    /**
     * 异步执行一次待机，[callback] 一定在主线程回调且一定被调用一次。
     */
    fun dispatch(mode: StandbyMode, callback: (StandbyResult) -> Unit) {
        executor.execute {
            val result = try {
                executeBlocking(mode)
            } catch (t: Throwable) {
                Logs.e(TAG, "待机执行异常", t)
                StandbyResult.failure(mode.id, t.javaClass.simpleName + ": " + (t.message ?: ""))
            }
            mainHandler.post { callback(result) }
        }
    }

    private fun executeBlocking(mode: StandbyMode): StandbyResult {
        val candidates = if (mode == StandbyMode.AUTO) {
            strategies
        } else {
            strategies.filter { it.mode == mode }
        }
        if (candidates.isEmpty()) {
            return StandbyResult.failure(mode.id, "未知的待机方式: ${mode.id}")
        }

        val errors = StringBuilder()
        for (strategy in candidates) {
            val available = try {
                strategy.isAvailable(appContext)
            } catch (t: Throwable) {
                false
            }
            if (!available) {
                errors.append(strategy.mode.id).append("=不可用; ")
                continue
            }
            try {
                strategy.execute(appContext)
                Logs.i(TAG, "待机成功，策略=${strategy.mode.id}")
                return StandbyResult.success(strategy.mode.id)
            } catch (t: Throwable) {
                Logs.w(TAG, "策略 ${strategy.mode.id} 执行失败: ${t.message}")
                errors.append(strategy.mode.id).append('=').append(t.message ?: t.javaClass.simpleName).append("; ")
            }
        }

        return StandbyResult.failure(
            mode.id,
            if (errors.isBlank()) "没有可用的待机方式" else errors.toString().trim(),
        )
    }

    companion object {
        private const val TAG = "StandbyController"

        @Volatile
        private var instance: StandbyController? = null

        fun get(context: Context): StandbyController =
            instance ?: synchronized(this) {
                instance ?: StandbyController(context.applicationContext).also { instance = it }
            }
    }
}
