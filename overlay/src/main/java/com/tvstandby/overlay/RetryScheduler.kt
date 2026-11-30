package com.tvstandby.overlay

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import com.tvstandby.core.Actions
import com.tvstandby.core.util.Logs

/**
 * 启动失败后的重试调度。
 *
 * 触发场景（都在真机上出现过）：
 * - Android 12+ 在开机阶段偶发抛 `ForegroundServiceStartNotAllowedException`；
 * - ROM 刚开机时内存紧张，`startForegroundService` 直接抛 `IllegalStateException`；
 * - 用户空间还没解锁，服务建不起来。
 *
 * 这些都属于「过十几秒再试一次就好了」，所以不放弃，改成按退避间隔重试。
 */
object RetryScheduler {

    private const val EXTRA_ATTEMPT = "attempt"
    private const val REQUEST_CODE = 2101

    fun schedule(context: Context, attempt: Int) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager
        if (alarmManager == null) {
            Logs.w(TAG, "拿不到 AlarmManager，无法安排重试")
            return
        }
        val delayMs = when {
            attempt <= 0 -> 10_000L
            attempt == 1 -> 30_000L
            attempt == 2 -> 60_000L
            else -> 120_000L
        }
        runCatching {
            alarmManager.set(
                AlarmManager.RTC_WAKEUP,
                System.currentTimeMillis() + delayMs,
                pendingIntent(context, attempt),
            )
        }.onFailure { Logs.w(TAG, "安排重试失败: ${it.message}") }
        Logs.w(TAG, "启动未成功，${delayMs / 1000}s 后重试（第 ${attempt + 1} 次）")
    }

    fun cancel(context: Context) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        runCatching { alarmManager.cancel(pendingIntent(context, 0)) }
        runCatching { alarmManager.cancel(pendingIntent(context, 1)) }
        runCatching { alarmManager.cancel(pendingIntent(context, 2)) }
        runCatching { alarmManager.cancel(pendingIntent(context, 3)) }
    }

    fun attemptOf(intent: Intent): Int = intent.getIntExtra(EXTRA_ATTEMPT, 0)

    private fun pendingIntent(context: Context, attempt: Int): PendingIntent {
        // 显式指定包名：Android 8.0+ 对隐式广播的限制不影响「指定包」的广播
        val intent = Intent(Actions.RETRY_START)
            .setPackage(context.packageName)
            .putExtra(EXTRA_ATTEMPT, attempt)
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or
            (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE else 0)
        return PendingIntent.getBroadcast(context, REQUEST_CODE, intent, flags)
    }

    private const val TAG = "RetryScheduler"
}

/**
 * 重试广播的接收器。放在 overlay 模块，避免 app 模块反向依赖。
 */
class StartRetryReceiver : android.content.BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (FloatingBallService.running) {
            Logs.i(TAG, "服务已在运行，忽略重试")
            return
        }
        val attempt = RetryScheduler.attemptOf(intent) + 1
        Logs.i(TAG, "第 $attempt 次重试启动服务")
        FloatingBallService.start(context, attempt)
    }

    private companion object {
        const val TAG = "StartRetry"
    }
}
