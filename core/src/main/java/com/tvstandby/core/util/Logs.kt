package com.tvstandby.core.util

import android.util.Log
import java.util.ArrayDeque

/**
 * 轻量日志：Logcat + 内存环形缓冲。
 *
 * 环形缓冲用于“设置页 → 运行日志”区域，方便在没有 adb 的电视上排查问题（系统会自动裁剪 Logcat）。
 */
object Logs {

    private const val MAX_LINES = 120
    private const val APP_TAG = "TvStandby"

    private val buffer = ArrayDeque<String>(MAX_LINES)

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
        synchronized(buffer) {
            if (buffer.size >= MAX_LINES) buffer.removeFirst()
            buffer.addLast("${TimeFormat.clock(System.currentTimeMillis())} $line")
        }
    }
}
