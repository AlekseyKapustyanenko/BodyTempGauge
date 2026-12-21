package com.bodytempgage.wear.service

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import com.bodytempgage.common.alarm.Alarm
import com.bodytempgage.common.alarm.AlarmKind
import com.bodytempgage.wear.R
import com.bodytempgage.wear.ui.MainActivity

/** Notification channels and builders for the watch (mirrors the phone app's set). */
object Notifications {

    const val CHANNEL_STATUS = "status"
    const val CHANNEL_ALERTS = "alerts"
    const val CHANNEL_WARNINGS = "warnings"

    const val STATUS_NOTIFICATION_ID = 1
    const val ALERT_NOTIFICATION_ID = 2
    const val WARNING_NOTIFICATION_ID = 3
    const val PAUSED_NOTIFICATION_ID = 4
    const val BATTERY_NOTIFICATION_ID = 5
    const val NOT_WORN_NOTIFICATION_ID = 6

    fun createChannels(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_STATUS,
                context.getString(R.string.notif_channel_status),
                NotificationManager.IMPORTANCE_LOW,
            ),
        )
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ALERTS,
                context.getString(R.string.notif_channel_alerts),
                NotificationManager.IMPORTANCE_HIGH,
            ).apply { enableVibration(true) },
        )
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_WARNINGS,
                context.getString(R.string.notif_channel_warnings),
                NotificationManager.IMPORTANCE_DEFAULT,
            ),
        )
        Alarm.createChannel(context, context.getString(R.string.notif_channel_alarm))
    }

    /** Ring an alarm-clock style alert for [kind] until the user dismisses it. */
    fun raiseAlarm(context: Context, kind: AlarmKind, title: String, text: String) {
        Alarm.raise(
            context = context,
            kind = kind,
            smallIcon = R.drawable.ic_stat_thermometer,
            title = title,
            text = text,
            dismissLabel = context.getString(R.string.alarm_dismiss),
            contentIntent = contentIntent(context),
            ongoing = false,
        )
    }

    private fun contentIntent(context: Context): PendingIntent =
        PendingIntent.getActivity(
            context,
            0,
            Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    fun statusNotification(context: Context, text: String): android.app.Notification =
        NotificationCompat.Builder(context, CHANNEL_STATUS)
            .setSmallIcon(R.drawable.ic_stat_thermometer)
            .setContentTitle(context.getString(R.string.notif_monitoring_title))
            .setContentText(text)
            .setContentIntent(contentIntent(context))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()

    fun alertNotification(context: Context, title: String, tempText: String): android.app.Notification =
        NotificationCompat.Builder(context, CHANNEL_ALERTS)
            .setSmallIcon(R.drawable.ic_stat_thermometer)
            .setContentTitle(title)
            .setContentText(context.getString(R.string.notif_temp_text, tempText))
            .setContentIntent(contentIntent(context))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setAutoCancel(true)
            .build()

    /** Shown when background monitoring auto-disables after the gauge goes silent. */
    fun monitoringPausedNotification(context: Context, minutes: Int): android.app.Notification =
        NotificationCompat.Builder(context, CHANNEL_ALERTS)
            .setSmallIcon(R.drawable.ic_stat_thermometer)
            .setContentTitle(context.getString(R.string.notif_paused_title))
            .setContentText(context.getString(R.string.notif_paused_text, minutes))
            .setContentIntent(contentIntent(context))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setAutoCancel(true)
            .build()

    /** Shown once when a worn gauge stops producing a body estimate (came off the skin). */
    fun notWornNotification(context: Context): android.app.Notification =
        NotificationCompat.Builder(context, CHANNEL_WARNINGS)
            .setSmallIcon(R.drawable.ic_stat_thermometer)
            .setContentTitle(context.getString(R.string.notif_not_worn_title))
            .setContentText(context.getString(R.string.notif_not_worn_text))
            .setContentIntent(contentIntent(context))
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setAutoCancel(true)
            .build()

    /** Shown once when the gauge battery drops below the low threshold. */
    fun batteryNotification(context: Context, batteryPercent: Int): android.app.Notification =
        NotificationCompat.Builder(context, CHANNEL_WARNINGS)
            .setSmallIcon(R.drawable.ic_stat_thermometer)
            .setContentTitle(context.getString(R.string.notif_battery_title))
            .setContentText(context.getString(R.string.notif_battery_text, batteryPercent))
            .setContentIntent(contentIntent(context))
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setAutoCancel(true)
            .build()

    fun warningNotification(context: Context, title: String, tempText: String): android.app.Notification =
        NotificationCompat.Builder(context, CHANNEL_WARNINGS)
            .setSmallIcon(R.drawable.ic_stat_thermometer)
            .setContentTitle(title)
            .setContentText(context.getString(R.string.notif_temp_text, tempText))
            .setContentIntent(contentIntent(context))
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setAutoCancel(true)
            .build()
}
