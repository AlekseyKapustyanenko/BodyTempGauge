package com.bodytempgage.common.alarm

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.core.app.NotificationCompat

/** What an alarm is about; each kind has its own notification and is dismissed on its own. */
enum class AlarmKind(val notificationId: Int) {
    /** Body temperature at or beyond the HH or LL threshold. */
    TEMPERATURE(100),

    /** The gauge came off the body. */
    OFF_BODY(101),

    /** No signal from the gauge. */
    SIGNAL_LOST(102),
}

/**
 * Alarm-clock style alerts: the alarm sound loops (on the alarm stream, so it is heard in
 * silent mode) and the device vibrates until the user taps "Dismiss" on the notification.
 * The sound is played by the app rather than by the notification, so pulling down the
 * notification shade doesn't silence it.
 *
 * Process-wide: one sound and vibration for any number of active alarms.
 */
object Alarm {

    const val CHANNEL_ID = "alarm"

    private val active = mutableSetOf<AlarmKind>()
    private var player: MediaPlayer? = null
    private var vibrator: Vibrator? = null

    /** Create the alarm channel: high importance, silent (the app plays the sound itself). */
    fun createChannel(context: Context, name: String) {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, name, NotificationManager.IMPORTANCE_HIGH).apply {
                setSound(null, null)
                enableVibration(false)
                setBypassDnd(true)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            },
        )
    }

    /**
     * Post the alarm notification for [kind] and start ringing. Raising a kind that is
     * already ringing just updates its text. Pass [ongoing] = false on Wear OS.
     */
    @Synchronized
    fun raise(
        context: Context,
        kind: AlarmKind,
        smallIcon: Int,
        title: String,
        text: String,
        dismissLabel: String,
        contentIntent: PendingIntent,
        ongoing: Boolean = true,
    ) {
        val appContext = context.applicationContext
        val dismiss = dismissIntent(appContext, kind)
        val notification = NotificationCompat.Builder(appContext, CHANNEL_ID)
            .setSmallIcon(smallIcon)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(contentIntent)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            // Can't be swiped away on a phone; Wear OS hides ongoing notifications, so there it
            // stays swipeable and a swipe dismisses the alarm (delete intent).
            .setOngoing(ongoing)
            .setAutoCancel(false)
            .setDeleteIntent(dismiss)
            .addAction(0, dismissLabel, dismiss)
            .build()
        appContext.getSystemService(NotificationManager::class.java)
            .notify(kind.notificationId, notification)
        active += kind
        startRinging(appContext)
    }

    /** Stop the alarm for [kind]; the sound stops once no alarm is left. */
    @Synchronized
    fun dismiss(context: Context, kind: AlarmKind) {
        val appContext = context.applicationContext
        appContext.getSystemService(NotificationManager::class.java).cancel(kind.notificationId)
        active -= kind
        if (active.isEmpty()) stopRinging()
    }

    /** Stop every alarm, e.g. when monitoring is turned off. */
    @Synchronized
    fun dismissAll(context: Context) {
        AlarmKind.entries.forEach { dismiss(context, it) }
    }

    /** True while any alarm is ringing. */
    @Synchronized
    fun isRinging(): Boolean = active.isNotEmpty()

    private fun dismissIntent(context: Context, kind: AlarmKind): PendingIntent =
        PendingIntent.getBroadcast(
            context,
            kind.notificationId,
            Intent(context, AlarmDismissReceiver::class.java)
                .putExtra(AlarmDismissReceiver.EXTRA_KIND, kind.name),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    private fun startRinging(context: Context) {
        if (player == null) player = createPlayer(context)
        if (vibrator == null) {
            vibrator = vibratorOf(context)?.also { v ->
                val attrs = AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ALARM)
                    .build()
                @Suppress("DEPRECATION")
                runCatching { v.vibrate(VibrationEffect.createWaveform(VIBRATION_PATTERN, 0), attrs) }
            }
        }
    }

    private fun stopRinging() {
        player?.let { p -> runCatching { p.stop() }; p.release() }
        player = null
        vibrator?.let { runCatching { it.cancel() } }
        vibrator = null
    }

    /** A looping player on the alarm stream; null when the device has nothing to play. */
    private fun createPlayer(context: Context): MediaPlayer? {
        val uri = listOf(
            RingtoneManager.TYPE_ALARM,
            RingtoneManager.TYPE_RINGTONE,
            RingtoneManager.TYPE_NOTIFICATION,
        ).firstNotNullOfOrNull { RingtoneManager.getDefaultUri(it) } ?: return null
        return runCatching {
            MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ALARM)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build(),
                )
                setDataSource(context, uri)
                isLooping = true
                prepare()
                start()
            }
        }.getOrNull()
    }

    private fun vibratorOf(context: Context): Vibrator? {
        val v = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            context.getSystemService(VibratorManager::class.java)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        }
        return v?.takeIf { it.hasVibrator() }
    }

    /** Off/on pairs in ms, repeated: alarm-like pulses. */
    private val VIBRATION_PATTERN = longArrayOf(0, 800, 400, 800, 1200)
}

/** Handles the alarm notification's "Dismiss" action (and its removal by the system). */
class AlarmDismissReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val kind = intent.getStringExtra(EXTRA_KIND)
            ?.let { name -> AlarmKind.entries.firstOrNull { it.name == name } }
            ?: return
        Alarm.dismiss(context, kind)
    }

    companion object {
        const val EXTRA_KIND = "kind"
    }
}
