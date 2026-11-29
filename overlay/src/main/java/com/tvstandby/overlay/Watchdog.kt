package com.tvstandby.overlay

import android.content.Context
import android.content.Intent
import android.os.Build
import android.app.AlarmManager
import android.app.PendingIntent
import com.tvstandby.core.Actions
import com.tvstandby.core.util.Logs

/**
 * 看门狗闹钟。
 *
 * 作用：前台服务被 ROM 杀掉（省电策略、内存回收）后，到达目标时间点仍能收到一次广播，
 * 由 WatchdogReceiver 判断服务是否存活并重新拉起，避免“倒计时跑着跑着没了”。
 *
 * 注意用的是 setAndAllowWhileIdle（非精确闹钟），不需要 SCHEDULE_EXACT_ALARM 权限，
 * 代价是可能延迟几十秒——作为兜底足够，正常路径仍然是前台服务里的实时倒计时。
 */
object Watchdog {

    private const val REQUEST_CODE = 2001

    /** 目标时间之后再多等一会儿，尽量让服务自身的定时先触发，闹钟只做兜底 */
    private const val GRACE_MS = 10_000L

    fun arm(context: Context, triggerAtMillis: Long) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val at = triggerAtMillis + GRACE_MS
        runCatching {
            val pending = pendingIntent(context)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pending)
            } else {
                alarmManager.set(AlarmManager.RTC_WAKEUP, at, pending)
            }
        }.onFailure { Logs.w(TAG, "设置看门狗失败: ${it.message}") }
    }

    fun cancel(context: Context) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        runCatching { alarmManager.cancel(pendingIntent(context)) }
    }

    private fun pendingIntent(context: Context): PendingIntent {
        // 显式指定包名：Android 8.0+ 隐式广播限制不影响“指定包”的广播
        val intent = Intent(Actions.WATCHDOG).setPackage(context.packageName)
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or
            (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE else 0)
        return PendingIntent.getBroadcast(context, REQUEST_CODE, intent, flags)
    }

    private const val TAG = "Watchdog"
}
