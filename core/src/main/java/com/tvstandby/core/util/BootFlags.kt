package com.tvstandby.core.util

import android.content.Context
import android.content.SharedPreferences
import android.os.Build

/**
 * 开机相关标记，固定存放在「设备加密存储」（device-protected storage, DPS）。
 *
 * 为什么要单独放一份，而不是直接用 [com.tvstandby.core.data.SettingsRepository]：
 *
 * 1. **Direct Boot 时间窗**：`LOCKED_BOOT_COMPLETED` / `QUICKBOOT_POWERON` 可能在用户解锁前就到达，
 *    这时普通（凭据加密）SharedPreferences 根本读不到内容，会读成空值。
 *    如果拿这个空值去判断「是否允许自启」，就会误判成关闭状态而不启动 —— 这正是「自启失效」的典型成因。
 *    DPS 在解锁前也可读写，因此把自启开关镜像到这里。
 * 2. **可观测性**：顺带记录「上次收到哪个开机广播、累计几次、上次启动服务的结果」，
 *    设置页会把这些原样显示出来，用来区分「广播没来」和「来了但服务起不来」两种完全不同的故障。
 */
object BootFlags {

    private const val FILE = "tv_standby_boot"
    private const val KEY_AUTOSTART = "autostart"
    private const val KEY_BOOT_EVENTS = "boot_events"
    private const val KEY_LAST_ACTION = "last_boot_action"
    private const val KEY_LAST_AT = "last_boot_at"
    private const val KEY_LAST_START = "last_start_result"
    private const val KEY_LAST_START_AT = "last_start_at"
    private const val TAG = "BootFlags"

    private fun store(context: Context): SharedPreferences {
        val target = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                context.createDeviceProtectedStorageContext()
            } else {
                context.applicationContext
            }
        } catch (t: Throwable) {
            // 极少数机型 createDeviceProtectedStorageContext 会抛异常，退回普通存储
            context.applicationContext
        }
        return target.getSharedPreferences(FILE, Context.MODE_PRIVATE)
    }

    /** 自启开关的镜像值，默认开（与 [com.tvstandby.core.model.Settings] 的默认值保持一致）。 */
    fun autostart(context: Context): Boolean = try {
        store(context).getBoolean(KEY_AUTOSTART, true)
    } catch (t: Throwable) {
        true
    }

    fun setAutostart(context: Context, enabled: Boolean) {
        runCatching {
            store(context).edit().putBoolean(KEY_AUTOSTART, enabled).commit()
        }.onFailure { Logs.w(TAG, "写入自启镜像失败: ${it.message}") }
    }

    /** 记录一次开机类广播（每次开机只调用一次）。 */
    fun recordBoot(context: Context, action: String) {
        runCatching {
            val prefs = store(context)
            val events = prefs.getInt(KEY_BOOT_EVENTS, 0) + 1
            prefs.edit()
                .putString(KEY_LAST_ACTION, action)
                .putLong(KEY_LAST_AT, System.currentTimeMillis())
                .putInt(KEY_BOOT_EVENTS, events)
                .commit()
        }.onFailure { Logs.w(TAG, "记录开机广播失败: ${it.message}") }
    }

    /** 记录一次启动服务的结果，便于事后判断是不是「广播来了但起不来」。 */
    fun recordStart(context: Context, result: String) {
        runCatching {
            store(context).edit()
                .putString(KEY_LAST_START, result)
                .putLong(KEY_LAST_START_AT, System.currentTimeMillis())
                .commit()
        }
    }

    fun bootEvents(context: Context): Int = try {
        store(context).getInt(KEY_BOOT_EVENTS, 0)
    } catch (t: Throwable) {
        0
    }

    /** 「上次开机广播」的人类可读文本；从未收到过则返回空串。 */
    fun lastBootText(context: Context): String {
        val prefs = runCatching { store(context) }.getOrNull() ?: return ""
        val action = prefs.getString(KEY_LAST_ACTION, null) ?: return ""
        val at = prefs.getLong(KEY_LAST_AT, 0L)
        val count = prefs.getInt(KEY_BOOT_EVENTS, 0)
        val short = action.substringAfterLast('.')
        return "$short @ ${TimeFormat.clock(at)}（累计 $count 次）"
    }

    /** 上次启动服务的结果文本；没有记录则返回空串。 */
    fun lastStartText(context: Context): String {
        val prefs = runCatching { store(context) }.getOrNull() ?: return ""
        val result = prefs.getString(KEY_LAST_START, null) ?: return ""
        val at = prefs.getLong(KEY_LAST_START_AT, 0L)
        return "$result @ ${TimeFormat.clock(at)}"
    }
}
