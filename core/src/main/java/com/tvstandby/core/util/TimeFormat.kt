package com.tvstandby.core.util

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 倒计时文本格式化。
 *
 * 规则：不足 1 小时显示 mm:ss，超过 1 小时显示 h:mm:ss；毫秒向上取整（14:59.2 显示 15:00 而不是 14:59）。
 */
object TimeFormat {

    private val clockFormat = SimpleDateFormat("HH:mm:ss", Locale.US)

    fun countdown(remainingMs: Long): String {
        val totalSeconds = ((remainingMs.coerceAtLeast(0L) + 999L) / 1000L).toInt()
        val hours = totalSeconds / 3600
        val minutes = totalSeconds % 3600 / 60
        val seconds = totalSeconds % 60
        return if (hours > 0) {
            String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format(Locale.US, "%02d:%02d", minutes, seconds)
        }
    }

    fun clock(timestamp: Long): String = clockFormat.format(Date(timestamp))
}
