package com.tvstandby.overlay

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import com.tvstandby.core.Actions
import com.tvstandby.core.util.Logs

/**
 * 前台服务通知（Android 8.0+ 前台服务必须常驻通知）。
 *
 * 因为“不显示主界面”，这个通知是用户唯一能看到服务状态的系统入口，
 * 同时提供“立即待机 / 重新计时 / 设置 / 退出”四个动作，弥补电视遥控器点不到悬浮球的场景。
 */
object NotificationHelper {

    const val CHANNEL_ID = "tv_standby_status"
    const val NOTIFICATION_ID = 1001

    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            context.getString(R.string.notif_channel_name),
            NotificationManager.IMPORTANCE_LOW, // 不响铃、不弹窗，只做状态展示
        ).apply {
            setShowBadge(false)
            lockscreenVisibility = Notification.VISIBILITY_PRIVATE
        }
        manager.createNotificationChannel(channel)
    }

    fun build(context: Context, title: String, text: String): Notification {
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(context, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(context)
        }

        builder
            .setSmallIcon(R.drawable.ic_stat_timer)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setContentIntent(settingsIntent(context))

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            @Suppress("DEPRECATION")
            builder.setPriority(Notification.PRIORITY_LOW)
        }

        builder.addAction(
            Notification.Action.Builder(
                0,
                context.getString(R.string.notif_action_standby),
                serviceIntent(context, Actions.STANDBY_NOW, 201),
            ).build()
        )
        builder.addAction(
            Notification.Action.Builder(
                0,
                context.getString(R.string.notif_action_reset),
                serviceIntent(context, Actions.RESET_TIMER, 202),
            ).build()
        )
        builder.addAction(
            Notification.Action.Builder(
                0,
                context.getString(R.string.notif_action_settings),
                settingsIntent(context),
            ).build()
        )
        builder.addAction(
            Notification.Action.Builder(
                0,
                context.getString(R.string.notif_action_stop),
                serviceIntent(context, Actions.STOP_SERVICE, 203),
            ).build()
        )

        return builder.build()
    }

    fun update(context: Context, title: String, text: String) {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        runCatching { manager.notify(NOTIFICATION_ID, build(context, title, text)) }
            .onFailure { Logs.w(TAG, "更新通知失败: ${it.message}") }
    }

    private fun serviceIntent(context: Context, action: String, requestCode: Int): PendingIntent {
        val intent = Intent(context, FloatingBallService::class.java).setAction(action)
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or immutableFlag()
        return PendingIntent.getService(context, requestCode, intent, flags)
    }

    private fun settingsIntent(context: Context): PendingIntent {
        val intent = Intent(Actions.OPEN_SETTINGS)
            .setPackage(context.packageName)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or immutableFlag()
        return PendingIntent.getActivity(context, 204, intent, flags)
    }

    private fun immutableFlag(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE else 0

    private const val TAG = "NotificationHelper"
}
