package com.tvstandby.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.tvstandby.core.data.SettingsRepository
import com.tvstandby.core.util.Logs
import com.tvstandby.core.util.Permissions
import com.tvstandby.overlay.FloatingBallService

/**
 * 开机自启。
 *
 * 触发源：
 * - BOOT_COMPLETED：标准开机广播；
 * - QUICKBOOT_POWERON（含 HTC 变体）：部分电视盒子“快速开机/待机唤醒”走这个广播；
 * - MY_PACKAGE_REPLACED：应用被覆盖安装后系统会杀掉进程，这里恢复悬浮球。
 *
 * 注意：Android 12+ 对后台启动前台服务有限制，BOOT_COMPLETED 属于豁免场景；
 * 若个别 ROM 仍然拦截，会捕获异常并记录日志，用户可手动点一次桌面图标恢复。
 */
class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        val repository = SettingsRepository.get(context)

        val isBoot = action == Intent.ACTION_BOOT_COMPLETED ||
            action == "android.intent.action.QUICKBOOT_POWERON" ||
            action == "com.htc.intent.action.QUICKBOOT_POWERON"
        val isUpdate = action == Intent.ACTION_MY_PACKAGE_REPLACED

        Logs.i(TAG, "收到广播 $action")

        if (isBoot && !repository.current.autostartOnBoot) {
            Logs.i(TAG, "已关闭开机自启，忽略")
            return
        }
        if (isUpdate && !repository.current.setupDone) {
            return
        }

        if (!Permissions.canDrawOverlay(context)) {
            // 没有悬浮窗权限也照常计时：用户至少在通知栏能看到倒计时
            Logs.w(TAG, "开机自启：缺少悬浮窗权限，降级为后台计时")
        }

        FloatingBallService.start(context)
    }

    private companion object {
        const val TAG = "BootReceiver"
    }
}
