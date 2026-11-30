package com.tvstandby.core.util

import android.content.Context
import android.util.Log
import java.io.File
import java.io.FileWriter
import java.util.ArrayDeque

/**
 * 轻量日志：Logcat + 内存环形缓冲 + 文件环形缓冲。
 *
 * 为什么要有文件缓冲：
 * 「配置被重置」「开机没自启」这类问题都发生在重启之后，而内存缓冲一重启就没了。
 * 把日志同时落一份到 `filesDir/tvstandby.log`，重启后设置页仍能看到上一次开机的记录，
 * 插不上 adb 的电视也能直接截图排查。
 */
object Logs {

    private const val MAX_LINES = 120
    private const val PRELOAD_LINES = 60
    private const val FILE_LIMIT_BYTES = 48L * 1024L
    private const val FILE_NAME = "tvstandby.log"
    private const val APP_TAG = "TvStandby"

    private val buffer = ArrayDeque<String>(MAX_LINES)

    @Volatile
    private var logFile: File? = null

    /** 由 Application / 服务调用一次即可，重复调用无副作用。 */
    fun init(context: Context) {
        if (logFile != null) return
        val file = runCatching { File(context.applicationContext.filesDir, FILE_NAME) }.getOrNull()
        logFile = file
        if (file != null) {
            runCatching { preload(file) }.onFailure { Log.w(APP_TAG, "读取历史日志失败", it) }
        }
    }

    fun d(tag: String, message: String) = write(Log.DEBUG, tag, message)

    fun i(tag: String, message: String) = write(Log.INFO, tag, message)

    fun w(tag: String, message: String) = write(Log.WARN, tag, message)

    fun e(tag: String, message: String, throwable: Throwable? = null) {
        Log.e("$APP_TAG/$tag", message, throwable)
        push("E/$tag: $message${throwable?.let { " (${it.javaClass.simpleName}: ${it.message})" } ?: ""}")
    }

    fun dump(): String = synchronized(buffer) {
        if (buffer.isEmpty()) "暂无日志" else buffer.joinToString("\n")
    }

    fun clear() = synchronized(buffer) { buffer.clear() }

    private fun preload(file: File) {
        if (!file.exists()) return
        val lines = file.readLines()
        if (lines.isEmpty()) return
        val from = if (lines.size > PRELOAD_LINES) lines.size - PRELOAD_LINES else 0
        synchronized(buffer) {
            buffer.clear()
            for (index in from until lines.size) {
                buffer.addLast(lines[index])
            }
        }
    }

    private fun write(priority: Int, tag: String, message: String) {
        Log.println(priority, "$APP_TAG/$tag", message)
        val level = when (priority) {
            Log.DEBUG -> "D"
            Log.INFO -> "I"
            Log.WARN -> "W"
            else -> "E"
        }
        push("$level/$tag: $message")
    }

    private fun push(line: String) {
        val stamped = "${TimeFormat.clock(System.currentTimeMillis())} $line"
        synchronized(buffer) {
            if (buffer.size >= MAX_LINES) buffer.removeFirst()
            buffer.addLast(stamped)
        }
        append(stamped)
    }

    /** 追加到文件；超过上限就整份重建，避免无限增长。失败静默（日志不能反过来把 App 弄崩）。 */
    private fun append(line: String) {
        val file = logFile ?: return
        runCatching {
            if (file.exists() && file.length() > FILE_LIMIT_BYTES) {
                file.delete()
            }
            FileWriter(file, true).use { writer ->
                writer.append(line).append('\n')
            }
        }
    }
}
