package com.bodytempgage.core

/** The four user-configurable body temperature thresholds, in °C. */
data class AlertThresholds(
    val alertHighC: Double,
    val warnHighC: Double,
    val warnLowC: Double,
    val alertLowC: Double,
)

/** A threshold crossing that should be reported to the user. */
enum class TempEvent {
    HIGH_ALERT,
    HIGH_WARNING,
    LOW_WARNING,
    LOW_ALERT,
}

/**
 * Decides when a body-temperature reading should raise a warning or an alert.
 *
 * Each event fires once when its threshold is crossed and re-arms only after the
 * temperature retreats past the threshold by [rearmHysteresisC], so readings that
 * oscillate around a threshold don't spam notifications. A per-event cooldown
 * additionally spaces out repeats. Entering an alert zone silences the matching
 * warning: a jump straight from normal to high-alert raises one alert, and the
 * way back down through the warning band stays quiet.
 *
 * In "crossing only" mode an event additionally needs the temperature to have been on the
 * normal side of its threshold first, so a gauge that was just put on and is still warming
 * up doesn't raise the low events. Putting the gauge on anew (after [onGaugeRemoved], or
 * [sessionGapMillis] without readings) starts that wait over for the low events. The high
 * ones keep what they saw: warming up can't fake them, and forgetting it could hide a fever
 * that developed while the gauge was out of range.
 */
class ThresholdMonitor(
    private val rearmHysteresisC: Double = 0.2,
    private val cooldownMillis: Long = 5 * 60_000L,
    private val sessionGapMillis: Long = 5 * 60_000L,
) {
    private val armed = TempEvent.entries.associateWith { true }.toMutableMap()
    private val lastFiredAtMillis = mutableMapOf<TempEvent, Long>()

    /** Events whose threshold has been seen from its normal side. */
    private val seenNormal = mutableSetOf<TempEvent>()
    private var lastCheckMillis: Long? = null

    /** The gauge came off the body: the next readings are a new warm-up. */
    fun onGaugeRemoved() {
        seenNormal -= TempEvent.LOW_WARNING
        seenNormal -= TempEvent.LOW_ALERT
    }

    /**
     * Feed one body-temperature reading taken at [nowMillis]; returns the event to report, if
     * any. With [crossingOnly], only an actual crossing from the normal side is reported.
     */
    fun check(
        tempC: Double,
        thresholds: AlertThresholds,
        nowMillis: Long,
        crossingOnly: Boolean = false,
    ): TempEvent? {
        // Tracked in both modes, so switching the setting on takes effect mid-session.
        lastCheckMillis?.let { if (nowMillis - it >= sessionGapMillis) onGaugeRemoved() }
        lastCheckMillis = nowMillis
        if (tempC < thresholds.alertHighC) seenNormal += TempEvent.HIGH_ALERT
        if (tempC < thresholds.warnHighC) seenNormal += TempEvent.HIGH_WARNING
        // The low side needs the hysteresis margin: jitter while warming up through the
        // threshold is not a drop.
        if (tempC >= thresholds.warnLowC + rearmHysteresisC) seenNormal += TempEvent.LOW_WARNING
        if (tempC >= thresholds.alertLowC + rearmHysteresisC) seenNormal += TempEvent.LOW_ALERT

        if (tempC <= thresholds.alertHighC - rearmHysteresisC) armed[TempEvent.HIGH_ALERT] = true
        if (tempC <= thresholds.warnHighC - rearmHysteresisC) armed[TempEvent.HIGH_WARNING] = true
        if (tempC >= thresholds.warnLowC + rearmHysteresisC) armed[TempEvent.LOW_WARNING] = true
        if (tempC >= thresholds.alertLowC + rearmHysteresisC) armed[TempEvent.LOW_ALERT] = true

        val event = when {
            tempC >= thresholds.alertHighC -> TempEvent.HIGH_ALERT
            tempC >= thresholds.warnHighC -> TempEvent.HIGH_WARNING
            tempC <= thresholds.alertLowC -> TempEvent.LOW_ALERT
            tempC <= thresholds.warnLowC -> TempEvent.LOW_WARNING
            else -> return null
        }

        when (event) {
            TempEvent.HIGH_ALERT -> armed[TempEvent.HIGH_WARNING] = false
            TempEvent.LOW_ALERT -> armed[TempEvent.LOW_WARNING] = false
            else -> Unit
        }

        if (armed[event] != true) return null
        if (crossingOnly && event !in seenNormal) return null
        val lastFired = lastFiredAtMillis[event]
        if (lastFired != null && nowMillis - lastFired < cooldownMillis) return null
        armed[event] = false
        lastFiredAtMillis[event] = nowMillis
        return event
    }
}
