package com.bodytempgage.core

/**
 * Raises a single "signal from the gauge lost" event per outage.
 *
 * Only a gauge that has been heard can be lost: until the first reading nothing fires (so
 * turning monitoring on without a gauge nearby doesn't ring). Once readings stop for
 * [lostAfterMillis] the event fires once; a newer reading re-arms it.
 */
class SignalLossMonitor(private val lostAfterMillis: Long = DEFAULT_LOST_AFTER_MILLIS) {

    /** Timestamp of the reading the last event was raised for, so one outage rings once. */
    private var firedForReadingAt: Long? = null

    /**
     * @param lastReadingMillis time of the latest reading, or null if none was received
     * @return true when the signal-lost alarm should go off now
     */
    fun check(lastReadingMillis: Long?, nowMillis: Long): Boolean {
        if (lastReadingMillis == null) return false
        if (nowMillis - lastReadingMillis < lostAfterMillis) return false
        if (firedForReadingAt == lastReadingMillis) return false
        firedForReadingAt = lastReadingMillis
        return true
    }

    companion object {
        const val DEFAULT_LOST_AFTER_MILLIS = 5 * 60_000L
    }
}
