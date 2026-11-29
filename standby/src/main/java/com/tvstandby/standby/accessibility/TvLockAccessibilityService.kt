package com.tvstandby.standby.accessibility

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.view.accessibility.AccessibilityEvent
import com.tvstandby.core.util.Logs

/**
 * 最小化无障碍服务：只持有实例引用，供 [com.tvstandby.standby.strategy.AccessibilityStrategy]
 * 调用 performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN)。
 *
 * 不监听事件内容、不读取节点、不注入手势。
 */
class TvLockAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        Logs.i(TAG, "无障碍服务已连接")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // 仅用于维持服务连接，不处理任何事件
    }

    override fun onInterrupt() {
        // 无需处理
    }

    override fun onUnbind(intent: Intent?): Boolean {
        instance = null
        Logs.w(TAG, "无障碍服务已断开")
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        instance = null
        super.onDestroy()
    }

    companion object {
        private const val TAG = "TvLockA11y"

        @Volatile
        var instance: TvLockAccessibilityService? = null
            internal set
    }
}
