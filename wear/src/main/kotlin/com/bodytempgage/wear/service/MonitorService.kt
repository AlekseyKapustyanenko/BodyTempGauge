package com.bodytempgage.wear.service

import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import androidx.wear.tiles.TileService
import androidx.wear.watchface.complications.datasource.ComplicationDataSourceUpdateRequester
import com.bodytempgage.common.TempFormat
import com.bodytempgage.common.ble.BleEngine
import com.bodytempgage.common.data.AppSettings
import com.bodytempgage.common.alarm.Alarm
import com.bodytempgage.common.alarm.AlarmKind
import com.bodytempgage.core.OffBodyMonitor
import com.bodytempgage.core.SignalLossMonitor
import com.bodytempgage.core.TempEvent
import com.bodytempgage.core.ThresholdMonitor
import com.bodytempgage.wear.R
import com.bodytempgage.wear.WearApp
import com.bodytempgage.wear.complication.TempComplicationService
import com.bodytempgage.wear.tile.TempTileService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.sample
import kotlinx.coroutines.launch

/**
 * Foreground service that keeps the BLE scan alive with the app closed, mirrors the latest
 * reading into a persistent notification, and raises warnings/alerts when the estimated body
 * temperature crosses the configured thresholds. Advertisement-only (no GATT).
 */
class MonitorService : LifecycleService() {

    private val thresholdMonitor = ThresholdMonitor(
        rearmHysteresisC = REARM_HYSTERESIS_C,
        cooldownMillis = ALERT_COOLDOWN_MILLIS,
    )

    /** Notify about a low gauge battery once per discharge, re-armed on recovery. */
    private var lowBatteryNotified = false

    /** Notify once per wear session when the gauge comes off the skin. */
    private val offBodyMonitor = OffBodyMonitor()

    /** Ring once per outage when the gauge stops being heard. */
    private val signalLossMonitor = SignalLossMonitor()

    override fun onCreate() {
        super.onCreate()
        val container = WearApp.container(this)

        ServiceCompat.startForeground(
            this,
            Notifications.STATUS_NOTIFICATION_ID,
            Notifications.statusNotification(this, getString(R.string.notif_waiting)),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE,
        )
        container.bleEngine.start(BleEngine.Client.SERVICE)
        _isRunning.value = true
        // Monitoring just turned on: refresh the tile so its Monitor toggle shows "On".
        refreshTile()

        val startMillis = System.currentTimeMillis()
        val manager = getSystemService(NotificationManager::class.java)
        // Clear any stale "monitoring paused" notice from a previous auto-disable.
        manager.cancel(Notifications.PAUSED_NOTIFICATION_ID)

        // Advertisements arrive several times a second; posting a Wear notification that often
        // (and on the main thread) starves the UI. Run off the main thread and sample so the
        // status notification refreshes at most a few times a minute, only when the text changes.
        lifecycleScope.launch(Dispatchers.Default) {
            var lastText: String? = null
            combine(container.readings.latest, container.settings.flow, ::Pair)
                .sample(NOTIFY_THROTTLE_MILLIS)
                .collect { (reading, settings) ->
                    reading ?: return@collect
                    val bodyTempC = reading.bodyTempC
                    val text = if (bodyTempC != null) {
                        getString(
                            R.string.notif_status_text,
                            TempFormat.format(bodyTempC, settings.useFahrenheit),
                            TempFormat.format(reading.gaugeTempC, settings.useFahrenheit),
                            reading.batteryPercent,
                        )
                    } else {
                        // Gauge visible but off the body: no valid body estimate.
                        getString(
                            R.string.notif_status_gauge_only,
                            TempFormat.format(reading.gaugeTempC, settings.useFahrenheit),
                            reading.batteryPercent,
                        )
                    }
                    if (text != lastText) {
                        lastText = text
                        manager.notify(
                            Notifications.STATUS_NOTIFICATION_ID,
                            Notifications.statusNotification(this@MonitorService, text),
                        )
                        // Keep the temperature tile and watch-face complication in step.
                        refreshTile()
                        refreshComplication()
                    }

                    if (settings.alertEnabled && bodyTempC != null) {
                        checkThresholds(manager, bodyTempC, reading.timestampMillis, settings)
                    }
                    checkBattery(manager, reading.batteryPercent)
                    checkOffBody(manager, bodyTempC != null, reading.timestampMillis)
                }
        }

        // Flag stale data in the notification when the gauge disappears, and auto-disable
        // monitoring entirely once the gauge has been silent for the user-configured number of
        // minutes so a watch that's wandered out of range doesn't scan (and drain) all day.
        lifecycleScope.launch(Dispatchers.Default) {
            while (true) {
                delay(STALE_CHECK_MILLIS)
                val lastReading = container.readings.latest.value?.timestampMillis ?: 0L
                val now = System.currentTimeMillis()
                // Only readings from this run: a stale one from before must not ring at start.
                checkSignalLoss(lastReading.takeIf { it >= startMillis }, now)
                if (now - lastReading > STALE_AFTER_MILLIS) {
                    manager.notify(
                        Notifications.STATUS_NOTIFICATION_ID,
                        Notifications.statusNotification(
                            this@MonitorService,
                            getString(R.string.notif_waiting),
                        ),
                    )
                }

                val autoDisableMinutes = container.settings.flow.first().autoDisableMinutes
                // Never stop monitoring (and with it the alarm) while an alarm is ringing:
                // auto-disable waits until the user has dismissed it.
                if (autoDisableMinutes > 0 && !Alarm.isRinging()) {
                    // Count silence from service start so a stale reading from a previous run
                    // can't trip the timer the moment monitoring turns back on.
                    val lastData = maxOf(startMillis, lastReading)
                    if (now - lastData >= autoDisableMinutes * 60_000L) {
                        // Its own notification id (not the foreground one) so it outlives the
                        // service being torn down and tells the user monitoring turned off.
                        manager.notify(
                            Notifications.PAUSED_NOTIFICATION_ID,
                            Notifications.monitoringPausedNotification(
                                this@MonitorService,
                                autoDisableMinutes,
                            ),
                        )
                        container.settings.setMonitoringEnabled(false)
                        stopSelf()
                        break
                    }
                }
            }
        }
    }

    private fun checkThresholds(
        manager: NotificationManager,
        bodyTempC: Double,
        timestampMillis: Long,
        settings: AppSettings,
    ) {
        // The reading's own time: a settings change re-delivers the last reading, however old.
        val event = thresholdMonitor.check(
            bodyTempC,
            settings.thresholds,
            timestampMillis,
            crossingOnly = settings.alertOnCrossingOnly,
        ) ?: return
        val tempText = TempFormat.format(bodyTempC, settings.useFahrenheit)
        when (event) {
            // HH / LL: ring like an alarm clock until dismissed.
            TempEvent.HIGH_ALERT -> Notifications.raiseAlarm(
                this,
                AlarmKind.TEMPERATURE,
                getString(R.string.notif_fever_title),
                getString(R.string.notif_temp_text, tempText),
            )

            TempEvent.LOW_ALERT -> Notifications.raiseAlarm(
                this,
                AlarmKind.TEMPERATURE,
                getString(R.string.notif_low_title),
                getString(R.string.notif_temp_text, tempText),
            )

            TempEvent.HIGH_WARNING -> manager.notify(
                Notifications.WARNING_NOTIFICATION_ID,
                Notifications.warningNotification(this, getString(R.string.notif_warn_high_title), tempText),
            )

            TempEvent.LOW_WARNING -> manager.notify(
                Notifications.WARNING_NOTIFICATION_ID,
                Notifications.warningNotification(this, getString(R.string.notif_warn_low_title), tempText),
            )
        }
    }

    private fun checkOffBody(
        manager: NotificationManager,
        hasBodyEstimate: Boolean,
        timestampMillis: Long,
    ) {
        if (offBodyMonitor.check(hasBodyEstimate, timestampMillis)) {
            thresholdMonitor.onGaugeRemoved()
            Notifications.raiseAlarm(
                this,
                AlarmKind.OFF_BODY,
                getString(R.string.notif_not_worn_title),
                getString(R.string.notif_not_worn_text),
            )
        }
    }

    /** Ring once per outage when the gauge heard during this run goes silent. */
    private fun checkSignalLoss(lastReadingMillis: Long?, nowMillis: Long) {
        if (signalLossMonitor.check(lastReadingMillis, nowMillis)) {
            Notifications.raiseAlarm(
                this,
                AlarmKind.SIGNAL_LOST,
                getString(R.string.alarm_signal_title),
                getString(
                    R.string.alarm_signal_text,
                    (SignalLossMonitor.DEFAULT_LOST_AFTER_MILLIS / 60_000L).toInt(),
                ),
            )
        }
    }

    private fun checkBattery(manager: NotificationManager, batteryPercent: Int) {
        if (batteryPercent < LOW_BATTERY_PERCENT) {
            if (!lowBatteryNotified) {
                lowBatteryNotified = true
                manager.notify(
                    Notifications.BATTERY_NOTIFICATION_ID,
                    Notifications.batteryNotification(this, batteryPercent),
                )
            }
        } else if (batteryPercent >= LOW_BATTERY_REARM_PERCENT) {
            // Hysteresis so a reading flapping around the threshold can't re-notify.
            lowBatteryNotified = false
        }
    }

    override fun onDestroy() {
        WearApp.container(this).bleEngine.stop(BleEngine.Client.SERVICE)
        _isRunning.value = false
        // Monitoring turned off: nothing left to ring about.
        Alarm.dismissAll(this)
        // Monitoring stopped (settings toggle, phone/app, or auto-disable): refresh the tile and
        // complication so the Monitor toggle drops back to "Off" and the stale temperature clears
        // right away instead of lingering until the freshness window expires.
        refreshTile()
        refreshComplication()
        super.onDestroy()
    }

    /** Ask the system to re-render the temperature tile so it reflects the latest state. */
    private fun refreshTile() {
        runCatching {
            TileService.getUpdater(this).requestUpdate(TempTileService::class.java)
        }
    }

    /** Ask the system to re-render the watch-face complication so it reflects the latest state. */
    private fun refreshComplication() {
        runCatching {
            ComplicationDataSourceUpdateRequester.create(
                applicationContext,
                ComponentName(this, TempComplicationService::class.java),
            ).requestUpdateAll()
        }
    }

    companion object {
        private const val STALE_AFTER_MILLIS = 5 * 60_000L

        /** Cadence of the stale-data / auto-disable check. */
        private const val STALE_CHECK_MILLIS = 30_000L
        private const val ALERT_COOLDOWN_MILLIS = 5 * 60_000L
        private const val REARM_HYSTERESIS_C = 0.2
        private const val LOW_BATTERY_PERCENT = 15
        private const val LOW_BATTERY_REARM_PERCENT = 20

        /** Minimum spacing between status-notification refreshes (advertisements are far faster). */
        private const val NOTIFY_THROTTLE_MILLIS = 10_000L

        private val _isRunning = MutableStateFlow(false)
        val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

        fun start(context: Context) {
            ContextCompat.startForegroundService(context, Intent(context, MonitorService::class.java))
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, MonitorService::class.java))
        }
    }
}
