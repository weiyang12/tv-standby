package com.tvstandby.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.UserManager
import com.tvstandby.core.data.SettingsRepository
import com.tvstandby.core.util.BootFlags
import com.tvstandby.core.util.Logs
import com.tvstandby.overlay.FloatingBallService
import com.tvstandby.overlay.RetryScheduler

/**
 * 开机自启。
 *
 * 触发源：
 * - BOOT_COMPLETED：标准开机广播（用户解锁后）；
 * - LOCKED_BOOT_COMPLETED：Direct Boot 阶段（未解锁）就到达，配合 device-protected 存储里的自启标记使用；
 * - QUICKBOOT_POWERON（含 HTC 变体）：部分电视盒子「快速开机 / 待机唤醒」走这个广播；
 * - MY_PACKAGE_REPLACED：覆盖安装后恢复悬浮球。
 *
 * 关键点（上一版「自启失效」的原因就在这几条上）：
 * 1. 自启开关从 [BootFlags]（device-protected）读，而不是普通 SharedPreferences ——
 *    解锁前普通存储读到的是空值，会把「已开启」误判成「已关闭」。
 * 2. 解锁前不去启动服务（服务要用到凭据加密存储），改为排一个重试闹钟，解锁后自动拉起。
 * 3. 启动失败不再只记日志，交给 [RetryScheduler] 退避重试；同时排一个持久化守护任务兜底。
 */
class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return

        val isBoot = action == Intent.ACTION_BOOT_COMPLETED ||
            action == ACTION_LOCKED_BOOT_COMPLETED ||
            action == ACTION_QUICKBOOT ||
            action == ACTION_QUICKBOOT_HTC
        val isUpdate = action == Intent.ACTION_MY_PACKAGE_REPLACED
        if (!isBoot && !isUpdate) return

        // 先落一笔记录：设置页的自检区域会显示「上次开机广播」，用来判断广播到底有没有送达
        BootFlags.recordBoot(context, action)
        val enabled = BootFlags.autostart(context)
        Logs.i(TAG, "收到广播 $action，自启开关=$enabled，已解锁=${isUserUnlocked(context)}")

        if (!enabled) {
            Logs.i(TAG, "已关闭开机自启，忽略本次广播")
            return
        }

        if (!isUserUnlocked(context)) {
            Logs.w(TAG, "用户空间尚未解锁，30 秒后重试启动")
            RetryScheduler.schedule(context, 1)
            return
        }

        if (isUpdate && !SettingsRepository.get(context).current.setupDone) {
            Logs.i(TAG, "覆盖安装但尚未完成首次配置，忽略")
            return
        }

        // 持久化守护任务：即使本次广播被 ROM 拦掉或服务立刻被杀，之后也会被系统重新拉起
        BootCheckJobService.schedule(context)
        FloatingBallService.start(context)
    }

    private fun isUserUnlocked(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return true
        return try {
            val manager = context.getSystemService(Context.USER_SERVICE) as? UserManager
            manager?.isUserUnlocked ?: true
        } catch (t: Throwable) {
            true
        }
    }

    private companion object {
        const val TAG = "BootReceiver"
        const val ACTION_LOCKED_BOOT_COMPLETED = "android.intent.action.LOCKED_BOOT_COMPLETED"
        const val ACTION_QUICKBOOT = "android.intent.action.QUICKBOOT_POWERON"
        const val ACTION_QUICKBOOT_HTC = "com.htc.intent.action.QUICKBOOT_POWERON"
    }
}
