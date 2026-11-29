package com.tvstandby.app

import android.app.Application
import com.tvstandby.core.data.SettingsRepository
import com.tvstandby.core.util.Logs

/**
 * 只做两件事：预热配置缓存（避免服务启动时读盘抖动）、打印一次版本信息。
 */
class TvStandbyApplication : Application() {

    override fun onCreate() {
        super.onCreate()
        val settings = SettingsRepository.get(this).current
        Logs.i(
            TAG,
            "启动：间隔=${settings.intervalMinutes}分钟 方式=${settings.standbyMode.id} 自启=${settings.autostartOnBoot}",
        )
    }

    private companion object {
        const val TAG = "App"
    }
}
