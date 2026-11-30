package com.tvstandby.core.data

import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import android.os.UserManager
import com.tvstandby.core.model.Settings
import com.tvstandby.core.model.StandbyMode
import com.tvstandby.core.util.BootFlags
import com.tvstandby.core.util.Logs
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.CopyOnWriteArrayList

/**
 * 配置持久化。
 *
 * 相比最初版本，这里针对「重启后配置全部重置」做了四层加固：
 *
 * 1. **同步落盘**：所有写入改用 `commit()`（带 fsync）而不是 `apply()`。
 *    电视被直接断电/深睡杀进程时，`apply()` 的异步队列可能还没落盘，配置就丢了。
 * 2. **双副本**：每次用户改配置，额外在 `filesDir` 和外部私有目录各写一份 JSON 备份（临时文件 + 原子改名 + fsync）。
 *    如果 `shared_prefs` 下的 xml 因为断电被写坏（Android 会静默丢弃损坏的 prefs 文件 → 全部回到默认值），
 *    下次启动会自动从备份恢复。
 * 3. **空库才恢复**：只有在「主存储里一个键都没有」时才用备份覆盖，避免把旧配置误盖到新配置上。
 * 4. **锁屏期禁写**：Direct Boot 阶段（用户尚未解锁）读到的必然是空配置，
 *    这时**绝对不允许**把默认值写回磁盘 —— 否则一次开机就会把真实配置冲掉。这一点是「配置重置」最隐蔽的成因。
 */
class SettingsRepository private constructor(private val appContext: Context) {

    private val prefs: SharedPreferences =
        appContext.getSharedPreferences(FILE_NAME, Context.MODE_PRIVATE)

    private val listeners = CopyOnWriteArrayList<(Settings) -> Unit>()

    /** 用户空间是否可用（Direct Boot 未解锁时为 false，此时读到的 prefs 是空视图）。 */
    @Volatile
    private var storageReady: Boolean = isUnlocked()

    // ---- 以下计数必须在 cached 之前初始化，因为 loadInitial() 会读写它们 ----

    @Volatile
    var writeCount: Int = prefs.getInt(KEY_WRITE_COUNT, 0)
        private set

    @Volatile
    var writeFailed: Int = 0
        private set

    @Volatile
    var lastWriteOk: Boolean = true
        private set

    @Volatile
    var restoredFromBackup: Boolean = false
        private set

    @Volatile
    var appStarts: Int = prefs.getInt(KEY_APP_STARTS, 0)
        private set

    @Volatile
    private var cached: Settings = loadInitial()

    /**
     * 外部私有目录。故意做成函数而不是 lazy 字段：
     * [cached] 的初始化过程可能就要访问它，而 `by lazy` 的委托字段要到声明处才赋值。
     */
    private fun externalDir(): File? = runCatching { appContext.getExternalFilesDir(null) }.getOrNull()

    val current: Settings
        get() {
            if (!storageReady && isUnlocked()) {
                storageReady = true
                cached = loadInitial()
                Logs.i(TAG, "用户已解锁，重新读取配置")
            }
            return cached
        }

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

    /** 拖动结束才调用，不是每一帧 —— 但即便频繁也走同步落盘，避免位置丢失。 */
    fun updateBallPosition(x: Int, y: Int) {
        val updated = cached.copy(ballX = x, ballY = y)
        cached = updated
        persist(updated, withBackup = false)
    }

    /**
     * 只更新时间戳，不通知监听器（倒计时每秒刷新，不能每次都派发配置变更）。
     * 目标时间戳丢了不影响正确性（重启后按整周期重新计时），因此不写备份副本。
     */
    fun updateNextTriggerAt(atMillis: Long) {
        cached = cached.copy(nextTriggerAtMillis = atMillis)
        persist(cached, withBackup = false)
    }

    /** 每次进程启动调一次，用于自检「配置库是否跟着进程一起重置」。 */
    fun noteProcessStart() {
        if (!storageReady) return
        val next = appStarts + 1
        val ok = runCatching {
            prefs.edit().putInt(KEY_APP_STARTS, next).commit()
        }.getOrDefault(false)
        if (ok) appStarts = next
    }

    fun hasBackup(): Boolean = backupFiles().any { it.exists() && it.length() > 0L }

    /** 供设置页做自检展示：当前进程是否已经能正常读写配置。 */
    fun isStorageReady(): Boolean = storageReady

    // ---------------------------------------------------------------- 读

    private fun loadInitial(): Settings {
        val loaded = read()
        // 锁屏期（Direct Boot）：prefs 是空视图，只能先返回默认值，绝不能回写
        if (!storageReady) {
            Logs.w(TAG, "用户空间未解锁，暂用默认配置（不写盘）")
            return loaded
        }
        if (prefs.contains(KEY_INTERVAL)) return loaded

        val backup = restoreBackup()
        if (backup == null) {
            Logs.i(TAG, "配置库为空（首次安装）")
            return loaded
        }
        restoredFromBackup = true
        Logs.w(TAG, "配置库为空或已损坏，已从备份副本恢复")
        writeToPrefs(backup, writeCount)
        return backup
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

    // ---------------------------------------------------------------- 写

    private fun mutate(transform: (Settings) -> Settings) {
        val updated = transform(cached)
        if (updated == cached) return
        cached = updated
        persist(updated, withBackup = true)
        listeners.forEach { listener ->
            runCatching { listener(updated) }
        }
    }

    private fun persist(settings: Settings, withBackup: Boolean) {
        if (!storageReady) {
            // 解锁前写盘等于用默认值覆盖真实配置，宁可跳过
            Logs.w(TAG, "用户空间未解锁，跳过写盘")
            return
        }
        val nextCount = writeCount + 1
        val ok = writeToPrefs(settings, nextCount)
        lastWriteOk = ok
        if (ok) {
            writeCount = nextCount
            // 自启开关镜像到设备加密存储，保证 Direct Boot 阶段也能读到
            BootFlags.setAutostart(appContext, settings.autostartOnBoot)
        } else {
            writeFailed++
            Logs.e(TAG, "配置写入失败（commit 返回 false），可能是磁盘满或权限异常")
        }
        if (withBackup) writeBackup(settings)
    }

    private fun writeToPrefs(settings: Settings, count: Int): Boolean = try {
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
            .putInt(KEY_WRITE_COUNT, count)
            .putLong(KEY_LAST_WRITE_AT, System.currentTimeMillis())
            .commit()
    } catch (t: Throwable) {
        Logs.e(TAG, "写配置异常", t)
        false
    }

    // ---------------------------------------------------------------- 备份副本

    private fun backupFiles(): List<File> {
        val files = ArrayList<File>(2)
        runCatching { files.add(File(appContext.filesDir, BACKUP_NAME)) }
        externalDir()?.let { dir -> runCatching { files.add(File(dir, BACKUP_NAME)) } }
        return files
    }

    private fun writeBackup(settings: Settings) {
        val payload = encode(settings).toByteArray(Charsets.UTF_8)
        for (target in backupFiles()) {
            runCatching {
                val dir = target.parentFile
                if (dir != null && !dir.exists()) dir.mkdirs()
                val tmp = File(dir, target.name + ".tmp")
                FileOutputStream(tmp).use { out ->
                    out.write(payload)
                    out.flush()
                    out.fd.sync()
                }
                if (target.exists()) target.delete()
                if (!tmp.renameTo(target)) {
                    target.writeBytes(payload)
                    tmp.delete()
                }
            }.onFailure { Logs.w(TAG, "写备份失败 ${target.name}: ${it.message}") }
        }
    }

    private fun restoreBackup(): Settings? {
        for (file in backupFiles()) {
            val text = runCatching {
                if (file.exists() && file.length() > 0L) file.readText() else null
            }.getOrNull() ?: continue
            val parsed = runCatching { decode(text) }.getOrNull() ?: continue
            Logs.i(TAG, "从备份恢复配置：${file.absolutePath}")
            return parsed
        }
        return null
    }

    private fun encode(settings: Settings): String = JSONObject().apply {
        put("version", 1)
        put("interval", settings.intervalMinutes)
        put("mode", settings.standbyMode.id)
        put("click", settings.clickToStandby)
        put("wake", settings.resetOnWake)
        put("boot", settings.autostartOnBoot)
        put("ball", settings.ballVisible)
        put("x", settings.ballX)
        put("y", settings.ballY)
        put("setup", settings.setupDone)
        put("savedAt", System.currentTimeMillis())
    }.toString()

    private fun decode(text: String): Settings {
        val json = JSONObject(text)
        return Settings(
            intervalMinutes = json.optInt("interval", Settings.DEFAULT_INTERVAL_MINUTES),
            standbyMode = StandbyMode.fromId(json.optString("mode", StandbyMode.AUTO.id)),
            clickToStandby = json.optBoolean("click", true),
            resetOnWake = json.optBoolean("wake", true),
            autostartOnBoot = json.optBoolean("boot", true),
            ballVisible = json.optBoolean("ball", true),
            // 目标时间戳不参与备份：恢复后按整周期重新计时更安全
            nextTriggerAtMillis = 0L,
            ballX = json.optInt("x", Int.MIN_VALUE),
            ballY = json.optInt("y", Int.MIN_VALUE),
            setupDone = json.optBoolean("setup", false),
        )
    }

    // ---------------------------------------------------------------- 环境判断

    private fun isUnlocked(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return true
        return try {
            val manager = appContext.getSystemService(Context.USER_SERVICE) as? UserManager
            manager?.isUserUnlocked ?: true
        } catch (t: Throwable) {
            true
        }
    }

    companion object {
        private const val TAG = "SettingsRepository"
        private const val FILE_NAME = "tv_standby_prefs"
        private const val BACKUP_NAME = "tv_standby_settings.json"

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
        private const val KEY_WRITE_COUNT = "write_count"
        private const val KEY_LAST_WRITE_AT = "last_write_at"
        private const val KEY_APP_STARTS = "app_starts"

        @Volatile
        private var instance: SettingsRepository? = null

        fun get(context: Context): SettingsRepository =
            instance ?: synchronized(this) {
                instance ?: SettingsRepository(context.applicationContext).also { instance = it }
            }
    }
}
