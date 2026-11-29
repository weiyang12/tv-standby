package com.tvstandby.standby.strategy

import android.app.Instrumentation
import android.content.Context
import android.view.KeyEvent
import com.tvstandby.core.model.StandbyMode
import com.tvstandby.standby.StandbyStrategy

/**
 * 注入休眠按键：通过隐藏 API ActivityThread#getInstrumentation() 拿到 Instrumentation，
 * 再 sendKeyDownUpSync(KEYCODE_SLEEP)。
 *
 * 前提：进程持有 INJECT_EVENTS（signature 级权限，仅系统签名/预装应用可用）。
 * 普通安装会在 sendKeyDownUpSync 抛 SecurityException，被控制器捕获后自动降级到下一个策略。
 *
 * 兼容性：Android 9 之后系统对非系统应用反射 ActivityThread 有额外限制，故排在 root 之后。
 */
class KeyInjectStrategy : StandbyStrategy {

    override val mode: StandbyMode = StandbyMode.KEY_INJECT

    override fun isAvailable(context: Context): Boolean = true

    override fun execute(context: Context) {
        val instrumentation = currentInstrumentation()
        instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_SLEEP)
    }

    private fun currentInstrumentation(): Instrumentation {
        val activityThreadClass = Class.forName("android.app.ActivityThread")
        val thread = activityThreadClass.getMethod("currentActivityThread").invoke(null)
            ?: throw IllegalStateException("ActivityThread 不可用")
        val instance = activityThreadClass.getMethod("getInstrumentation").invoke(thread)
            ?: throw IllegalStateException("Instrumentation 不可用")
        return instance as? Instrumentation
            ?: throw IllegalStateException("Instrumentation 类型不匹配")
    }
}
