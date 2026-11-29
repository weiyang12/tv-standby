package com.tvstandby.standby.strategy

import android.content.Context
import android.os.PowerManager
import android.os.SystemClock
import com.tvstandby.core.model.StandbyMode
import com.tvstandby.standby.StandbyStrategy

/**
 * 反射调用 PowerManager.goToSleep()。
 *
 * 前提：DEVICE_POWER（signature 级权限）。普通应用会拿到 SecurityException，
 * 只有作为系统应用（或已 root 且被授予权限）时才可用，故放在策略链最后。
 */
class SystemSleepStrategy : StandbyStrategy {

    override val mode: StandbyMode = StandbyMode.SYSTEM_API

    override fun isAvailable(context: Context): Boolean = true

    override fun execute(context: Context) {
        val powerManager = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
            ?: throw IllegalStateException("PowerManager 不可用")
        val method = PowerManager::class.java.getMethod(
            "goToSleep",
            Long::class.javaPrimitiveType,
        )
        method.invoke(powerManager, SystemClock.uptimeMillis())
    }
}
