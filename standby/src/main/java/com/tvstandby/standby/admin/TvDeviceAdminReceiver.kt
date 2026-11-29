package com.tvstandby.standby.admin

import android.app.admin.DeviceAdminReceiver
import android.content.Context
import android.content.Intent
import com.tvstandby.core.util.Logs

/**
 * 设备管理器接收器：只用于 lockNow()，不涉及任何数据操作。
 * 系统会在用户激活/取消时回调这里，便于日志排查“为什么待机没生效”。
 */
class TvDeviceAdminReceiver : DeviceAdminReceiver() {

    override fun onEnabled(context: Context, intent: Intent) {
        super.onEnabled(context, intent)
        Logs.i(TAG, "设备管理器已激活")
    }

    override fun onDisabled(context: Context, intent: Intent) {
        super.onDisabled(context, intent)
        Logs.w(TAG, "设备管理器已被取消，锁屏方式将不可用")
    }
}

private const val TAG = "TvDeviceAdmin"
