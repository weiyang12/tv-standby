package com.tvstandby.standby.strategy

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.content.Context
import android.os.Build
import com.tvstandby.core.model.StandbyMode
import com.tvstandby.standby.StandbyStrategy
import com.tvstandby.standby.accessibility.TvLockAccessibilityService

/**
 * 无障碍服务执行锁屏（GLOBAL_ACTION_LOCK_SCREEN，Android 9+）。
 *
 * 为什么需要它：部分 TV 定制系统没有“添加设备管理器”入口，但一定有无障碍开关。
 * 安全性：服务配置里 canRetrieveWindowContent=false，不读屏、不监听按键。
 */
class AccessibilityStrategy : StandbyStrategy {

    override val mode: StandbyMode = StandbyMode.ACCESSIBILITY

    override fun isAvailable(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return false
        val component = ComponentName(context, TvLockAccessibilityService::class.java)
        val enabled = android.provider.Settings.Secure.getString(
            context.contentResolver,
            android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
        ) ?: return false
        val full = component.flattenToString()
        val short = component.flattenToShortString()
        return enabled.split(':').any { it.equals(full, true) || it.equals(short, true) }
    }

    override fun execute(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
            throw UnsupportedOperationException("系统版本低于 Android 9，不支持无障碍锁屏")
        }
        val service = TvLockAccessibilityService.instance
            ?: throw IllegalStateException("无障碍服务未运行，请在系统设置中开启")
        if (!service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN)) {
            throw IllegalStateException("执行锁屏动作失败")
        }
    }
}
