package com.tvstandby.core.util

import android.content.ComponentName
import android.content.Context
import android.os.Build
import android.os.PowerManager

/**
 * 权限/系统能力检测。全部使用 try-catch 包裹，个别 TV 定制系统会直接抛异常。
 */
object Permissions {

    /** 悬浮窗（显示在其他应用上层）。Android 6.0 以下默认拥有。 */
    fun canDrawOverlay(context: Context): Boolean = try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            android.provider.Settings.canDrawOverlays(context)
        } else {
            true
        }
    } catch (t: Throwable) {
        Logs.e("Permissions", "检测悬浮窗权限失败", t)
        false
    }

    /** 设备管理器是否已激活。 */
    fun isDeviceAdminActive(context: Context, component: ComponentName): Boolean = try {
        val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as? android.app.admin.DevicePolicyManager
        dpm?.isAdminActive(component) ?: false
    } catch (t: Throwable) {
        Logs.e("Permissions", "检测设备管理器失败", t)
        false
    }

    /** 无障碍服务是否在系统的已启用列表中。 */
    fun isAccessibilityEnabled(context: Context, component: ComponentName): Boolean {
        // 注意：这里必须是 block body —— 表达式体函数里不允许出现 return。
        return try {
            val enabled = android.provider.Settings.Secure.getString(
                context.contentResolver,
                android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
            )
            if (enabled == null) {
                false
            } else {
                val full = component.flattenToString()
                val short = component.flattenToShortString()
                enabled.split(':').any { it.equals(full, true) || it.equals(short, true) }
            }
        } catch (t: Throwable) {
            Logs.e("Permissions", "检测无障碍服务失败", t)
            false
        }
    }

    /** 是否已加入电池优化白名单。 */
    fun isIgnoringBatteryOptimizations(context: Context): Boolean = try {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) {
            true
        } else {
            val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
            pm.isIgnoringBatteryOptimizations(context.packageName)
        }
    } catch (t: Throwable) {
        Logs.e("Permissions", "检测电池优化失败", t)
        false
    }
}
