package com.bodytempgage.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ThresholdMonitorTest {

    private val thresholds = AlertThresholds(
        alertHighC = 37.5,
        warnHighC = 37.0,
        warnLowC = 35.5,
        alertLowC = 35.0,
    )

    private fun monitor() = ThresholdMonitor(rearmHysteresisC = 0.2, cooldownMillis = 300_000L)

    @Test
    fun `normal temperature fires nothing`() {
        val m = monitor()
        assertNull(m.check(36.6, thresholds, 0))
        assertNull(m.check(36.9, thresholds, 1_000))
        assertNull(m.check(35.6, thresholds, 2_000))
    }

    @Test
    fun `rising temperature escalates from warning to alert`() {
        val m = monitor()
        assertNull(m.check(36.8, thresholds, 0))
        assertEquals(TempEvent.HIGH_WARNING, m.check(37.1, thresholds, 1_000))
        assertEquals(TempEvent.HIGH_ALERT, m.check(37.6, thresholds, 2_000))
    }

    @Test
    fun `falling temperature escalates from warning to alert`() {
        val m = monitor()
        assertNull(m.check(36.0, thresholds, 0))
        assertEquals(TempEvent.LOW_WARNING, m.check(35.4, thresholds, 1_000))
        assertEquals(TempEvent.LOW_ALERT, m.check(34.9, thresholds, 2_000))
    }

    @Test
    fun `event does not refire while temperature stays past the threshold`() {
        val m = monitor()
        assertEquals(TempEvent.HIGH_ALERT, m.check(38.0, thresholds, 0))
        assertNull(m.check(38.2, thresholds, 400_000))
        assertNull(m.check(37.6, thresholds, 800_000))
    }

    @Test
    fun `event rearms after retreating past the hysteresis band`() {
        val m = monitor()
        assertEquals(TempEvent.HIGH_ALERT, m.check(37.6, thresholds, 0))
        // Back below threshold but within hysteresis: still disarmed.
        assertNull(m.check(37.4, thresholds, 400_000))
        // Past threshold - hysteresis: the alert rearms (the warning stays
        // suppressed on the way down after an alert).
        assertNull(m.check(37.2, thresholds, 500_000))
        assertEquals(TempEvent.HIGH_ALERT, m.check(37.6, thresholds, 700_000))
    }

    @Test
    fun `cooldown blocks a refire even after rearm`() {
        val m = monitor()
        assertEquals(TempEvent.HIGH_ALERT, m.check(37.6, thresholds, 0))
        assertNull(m.check(37.2, thresholds, 60_000)) // rearms (37.2 <= 37.3)
        assertNull(m.check(37.6, thresholds, 120_000)) // within cooldown
        assertEquals(TempEvent.HIGH_ALERT, m.check(37.6, thresholds, 301_000))
    }

    @Test
    fun `jump straight into alert suppresses the warning on the way down`() {
        val m = monitor()
        assertEquals(TempEvent.HIGH_ALERT, m.check(38.5, thresholds, 0))
        // Dropping back through the warning band stays quiet.
        assertNull(m.check(37.2, thresholds, 400_000))
        assertNull(m.check(36.9, thresholds, 500_000))
        // A fresh rise fires the warning again.
        assertNull(m.check(36.7, thresholds, 600_000))
        assertEquals(TempEvent.HIGH_WARNING, m.check(37.1, thresholds, 900_000))
    }

    @Test
    fun `low side mirrors the suppression`() {
        val m = monitor()
        assertEquals(TempEvent.LOW_ALERT, m.check(34.5, thresholds, 0))
        assertNull(m.check(35.3, thresholds, 400_000))
        assertNull(m.check(35.8, thresholds, 500_000))
        assertEquals(TempEvent.LOW_WARNING, m.check(35.4, thresholds, 900_000))
    }

    @Test
    fun `high and low events are independent`() {
        val m = monitor()
        assertEquals(TempEvent.HIGH_WARNING, m.check(37.1, thresholds, 0))
        assertEquals(TempEvent.LOW_WARNING, m.check(35.4, thresholds, 1_000))
        assertEquals(TempEvent.LOW_ALERT, m.check(34.8, thresholds, 2_000))
    }

    private fun ThresholdMonitor.crossing(tempC: Double, nowMillis: Long) =
        check(tempC, thresholds, nowMillis, crossingOnly = true)

    @Test
    fun `crossing only - warm-up after putting the gauge on is silent`() {
        val m = monitor()
        // Includes jitter around both low thresholds on the way up.
        listOf(33.0, 34.5, 35.1, 34.9, 35.3, 35.6, 35.4, 36.0, 36.6).forEachIndexed { i, t ->
            assertNull(m.crossing(t, i * 10_000L), "at $t")
        }
    }

    @Test
    fun `crossing only - a real drop fires both low events`() {
        val m = monitor()
        assertNull(m.crossing(34.0, 0))
        assertNull(m.crossing(36.6, 60_000))
        assertEquals(TempEvent.LOW_WARNING, m.crossing(35.4, 120_000))
        assertEquals(TempEvent.LOW_ALERT, m.crossing(34.9, 180_000))
    }

    @Test
    fun `crossing only - high events need a lower reading first`() {
        val m = monitor()
        assertNull(m.crossing(38.0, 0))
        assertNull(m.crossing(38.2, 60_000))
        assertNull(m.crossing(36.9, 120_000))
        assertEquals(TempEvent.HIGH_ALERT, m.crossing(37.6, 180_000))
    }

    @Test
    fun `crossing only - rise from just below the threshold fires`() {
        val m = monitor()
        assertNull(m.crossing(36.9, 0))
        assertEquals(TempEvent.HIGH_WARNING, m.crossing(37.0, 10_000))
    }

    @Test
    fun `crossing only - putting the gauge on again is a new warm-up`() {
        val m = monitor()
        assertNull(m.crossing(36.6, 0))
        m.onGaugeRemoved()
        assertNull(m.crossing(34.0, 120_000))
        assertNull(m.crossing(36.6, 180_000))
        assertEquals(TempEvent.LOW_ALERT, m.crossing(34.9, 240_000))
    }

    @Test
    fun `crossing only - long silence resets the low side but not the high one`() {
        val low = monitor()
        assertNull(low.crossing(36.6, 0))
        assertNull(low.crossing(34.0, 300_000))

        val high = monitor()
        assertNull(high.crossing(36.6, 0))
        assertEquals(TempEvent.HIGH_ALERT, high.crossing(38.5, 300_000))
    }

    @Test
    fun `switching crossing only on mid-session keeps what was seen`() {
        val m = monitor()
        assertNull(m.check(36.6, thresholds, 0))
        assertEquals(TempEvent.LOW_ALERT, m.crossing(34.9, 10_000))
    }

    @Test
    fun `default mode still fires on the first out-of-range reading`() {
        assertEquals(TempEvent.LOW_ALERT, monitor().check(34.0, thresholds, 0))
    }
}
