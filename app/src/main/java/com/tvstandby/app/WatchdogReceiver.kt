package com.tvstandby.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.tvstandby.core.util.Logs
import com.tvstandby.overlay.FloatingBallService

/**
 * 看门狗：
 * 到达目标时间点后如果发现前台服务已经不在了（被 ROM 清理），立刻重新拉起。
 * 服务重建后会读取持久化的目标时间，发现“已到期”就马上执行一次待机。
 */
class WatchdogReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (FloatingBallService.running) {
            Logs.d(TAG, "看门狗触发，但服务仍在运行，忽略")
            return
        }
        Logs.w(TAG, "看门狗触发：服务已消失，重新拉起")
        FloatingBallService.start(context)
    }

    private companion object {
        const val TAG = "Watchdog"
    }
}
