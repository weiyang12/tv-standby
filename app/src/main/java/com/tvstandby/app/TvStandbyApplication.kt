package com.tvstandby.app

import android.app.Application
import com.tvstandby.core.data.SettingsRepository
import com.tvstandby.core.util.Logs

/**
 * 进程入口。
 *
 * 顺序很重要：
 * 1. 先 [Logs.init]，后面所有日志才能落盘（重启后仍可在设置页看到上一次开机的记录）；
 * 2. 再取配置仓库：如果此时用户空间还没解锁，仓库会以「只读默认值」状态存在，绝不写盘；
 * 3. 排一次持久化守护任务，保证即使开机广播被 ROM 拦掉，也有一条自恢复通道。
 */
class TvStandbyApplication : Application() {

    override fun onCreate() {
        super.onCreate()
        Logs.init(this)

        val repository = SettingsRepository.get(this)
        repository.noteProcessStart()
        BootCheckJobService.schedule(this)

        val settings = repository.current
        Logs.i(
            TAG,
            "进程启动：间隔=${settings.intervalMinutes}分钟 方式=${settings.standbyMode.id} " +
                "自启=${settings.autostartOnBoot} 存储就绪=${repository.isStorageReady()} " +
                "累计写盘=${repository.writeCount} 进程启动=${repository.appStarts}",
        )
    }

    private companion object {
        const val TAG = "App"
    }
}
