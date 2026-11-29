package com.tvstandby.core.data

import android.content.Context
import android.content.SharedPreferences
import com.tvstandby.core.model.Settings
import com.tvstandby.core.model.StandbyMode
import java.util.concurrent.CopyOnWriteArrayList

/**
 * 配置持久化（SharedPreferences 单例）。
 *
 * 设计要点：
 * - 使用内存缓存 + 监听器，避免反复读盘；
 * - 高频写（例如下一次待机时间戳）走 [updateNextTriggerAt]，不触发监听器通知，防止 UI 抖动；
 * - 单例持有 applicationContext，不会泄漏 Activity。
 */
class SettingsRepository private constructor(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(FILE_NAME, Context.MODE_PRIVATE)
    private val listeners = CopyOnWriteArrayList<(Settings) -> Unit>()

    @Volatile
    private var cached: Settings = read()

    val current: Settings get() = cached

    fun addListener(listener: (Settings) -> Unit) {
        listeners.addIfAbsent(listener)
    }

    fun removeListener(listener: (Settings) -> Unit) {
        listeners.remove(listener)
    }

    fun setIntervalMinutes(minutes: Int) = mutate {
        it.copy(
            intervalMinutes = minutes.coerceIn(
                Settings.MIN_INTERVAL_MINUTES,
                Settings.MAX_INTERVAL_MINUTES,
            )
        )
    }

    fun setStandbyMode(mode: StandbyMode) = mutate { it.copy(standbyMode = mode) }

    fun setClickToStandby(enabled: Boolean) = mutate { it.copy(clickToStandby = enabled) }

    fun setResetOnWake(enabled: Boolean) = mutate { it.copy(resetOnWake = enabled) }

    fun setAutostartOnBoot(enabled: Boolean) = mutate { it.copy(autostartOnBoot = enabled) }

    fun setBallVisible(visible: Boolean) = mutate { it.copy(ballVisible = visible) }

    fun setSetupDone(done: Boolean) = mutate { it.copy(setupDone = done) }

    fun updateBallPosition(x: Int, y: Int) {
        val updated = cached.copy(ballX = x, ballY = y)
        cached = updated
        prefs.edit().putInt(KEY_BALL_X, x).putInt(KEY_BALL_Y, y).apply()
    }

    /**
     * 只更新时间戳，不通知监听器（倒计时每秒刷新，不能每次都派发配置变更）。
     */
    fun updateNextTriggerAt(atMillis: Long) {
        cached = cached.copy(nextTriggerAtMillis = atMillis)
        prefs.edit().putLong(KEY_NEXT_AT, atMillis).apply()
    }

    private fun mutate(transform: (Settings) -> Settings) {
        val updated = transform(cached)
        if (updated == cached) return
        cached = updated
        write(updated)
        listeners.forEach { listener ->
            runCatching { listener(updated) }
        }
    }

    private fun write(settings: Settings) {
        prefs.edit()
            .putInt(KEY_INTERVAL, settings.intervalMinutes)
            .putString(KEY_MODE, settings.standbyMode.id)
            .putBoolean(KEY_CLICK_STANDBY, settings.clickToStandby)
            .putBoolean(KEY_RESET_ON_WAKE, settings.resetOnWake)
            .putBoolean(KEY_AUTOSTART, settings.autostartOnBoot)
            .putBoolean(KEY_BALL_VISIBLE, settings.ballVisible)
            .putLong(KEY_NEXT_AT, settings.nextTriggerAtMillis)
            .putInt(KEY_BALL_X, settings.ballX)
            .putInt(KEY_BALL_Y, settings.ballY)
            .putBoolean(KEY_SETUP_DONE, settings.setupDone)
            .apply()
    }

    private fun read(): Settings = Settings(
        intervalMinutes = prefs.getInt(KEY_INTERVAL, Settings.DEFAULT_INTERVAL_MINUTES),
        standbyMode = StandbyMode.fromId(prefs.getString(KEY_MODE, null)),
        clickToStandby = prefs.getBoolean(KEY_CLICK_STANDBY, true),
        resetOnWake = prefs.getBoolean(KEY_RESET_ON_WAKE, true),
        autostartOnBoot = prefs.getBoolean(KEY_AUTOSTART, true),
        ballVisible = prefs.getBoolean(KEY_BALL_VISIBLE, true),
        nextTriggerAtMillis = prefs.getLong(KEY_NEXT_AT, 0L),
        ballX = prefs.getInt(KEY_BALL_X, Int.MIN_VALUE),
        ballY = prefs.getInt(KEY_BALL_Y, Int.MIN_VALUE),
        setupDone = prefs.getBoolean(KEY_SETUP_DONE, false),
    )

    companion object {
        private const val FILE_NAME = "tv_standby_prefs"
        private const val KEY_INTERVAL = "interval_minutes"
        private const val KEY_MODE = "standby_mode"
        private const val KEY_CLICK_STANDBY = "click_to_standby"
        private const val KEY_RESET_ON_WAKE = "reset_on_wake"
        private const val KEY_AUTOSTART = "autostart_on_boot"
        private const val KEY_BALL_VISIBLE = "ball_visible"
        private const val KEY_NEXT_AT = "next_trigger_at"
        private const val KEY_BALL_X = "ball_x"
        private const val KEY_BALL_Y = "ball_y"
        private const val KEY_SETUP_DONE = "setup_done"

        @Volatile
        private var instance: SettingsRepository? = null

        fun get(context: Context): SettingsRepository =
            instance ?: synchronized(this) {
                instance ?: SettingsRepository(context.applicationContext).also { instance = it }
            }
    }
}
