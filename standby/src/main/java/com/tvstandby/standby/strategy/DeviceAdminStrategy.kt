package com.tvstandby.standby.strategy

import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import com.tvstandby.core.model.StandbyMode
import com.tvstandby.standby.StandbyStrategy
import com.tvstandby.standby.admin.TvDeviceAdminReceiver

/**
 * 设备管理器锁屏（兼容性最好、无需 root）。
 *
 * 权限：用户在系统设置中手动激活“设备管理器”（force-lock 策略）。
 * 行为：lockNow() → 系统锁屏并熄屏，Android TV 上表现为待机。
 */
class DeviceAdminStrategy : StandbyStrategy {

    override val mode: StandbyMode = StandbyMode.ADMIN

    override fun isAvailable(context: Context): Boolean {
        val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as? DevicePolicyManager
            ?: return false
        return runCatching { dpm.isAdminActive(component(context)) }.getOrDefault(false)
    }

    override fun execute(context: Context) {
        val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as? DevicePolicyManager
            ?: throw IllegalStateException("系统不支持设备管理器")
        if (!dpm.isAdminActive(component(context))) {
            throw IllegalStateException("设备管理器未激活")
        }
        dpm.lockNow()
    }

    private fun component(context: Context): ComponentName =
        ComponentName(context, TvDeviceAdminReceiver::class.java)
}
