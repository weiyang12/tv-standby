package com.tvstandby.app

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.os.Build
import com.tvstandby.core.util.BootFlags
import com.tvstandby.core.util.Logs
import com.tvstandby.overlay.FloatingBallService

/**
 * 开机守护任务（JobScheduler 持久化任务）。
 *
 * 为什么需要它：开机广播是最容易被 ROM 拦掉的一环（自启白名单、省电策略、被 force-stop 过）。
 * JobScheduler 的 `setPersisted(true)` 任务由系统自己持久化，**重启后会继续存活**，
 * 时间到就回调本服务 —— 相当于绕开广播的第二条通道，也是服务被杀后的周期性兜底。
 *
 * 代价很小：每次回调只读一个布尔值和一个静态标记，不满足条件什么都不做。
 */
class BootCheckJobService : JobService() {

    override fun onStartJob(params: JobParameters?): Boolean {
        val enabled = BootFlags.autostart(this)
        Logs.i(TAG, "守护任务执行：自启=$enabled，服务运行中=${FloatingBallService.running}")
        if (enabled) {
            if (!FloatingBallService.running) {
                Logs.w(TAG, "服务不在运行，主动拉起")
                FloatingBallService.start(this)
            }
            // 继续排下一次，形成低频心跳
            schedule(this)
        }
        jobFinished(params, false)
        return false
    }

    override fun onStopJob(params: JobParameters?): Boolean = false

    companion object {
        private const val TAG = "BootCheckJob"
        private const val JOB_ID = 3001
        private const val LATENCY_MS = 10 * 60 * 1000L

        fun schedule(context: Context) {
            val scheduler = context.getSystemService(Context.JOB_SCHEDULER_SERVICE) as? JobScheduler ?: return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && scheduler.getPendingJob(JOB_ID) != null) {
                return
            }
            val component = ComponentName(context.packageName, BootCheckJobService::class.java.name)
            val info = JobInfo.Builder(JOB_ID, component)
                .setPersisted(true)
                .setMinimumLatency(LATENCY_MS)
                .setOverrideDeadline(LATENCY_MS + 60_000L)
                .build()
            runCatching { scheduler.schedule(info) }
                .onSuccess { Logs.i(TAG, "守护任务已排定（每 ${LATENCY_MS / 60_000} 分钟一次）") }
                .onFailure { Logs.w(TAG, "排定守护任务失败: ${it.message}") }
        }
    }
}
