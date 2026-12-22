package com.bodytempgage.core

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SignalLossMonitorTest {

    private val minute = 60_000L

    @Test
    fun `nothing fires before the gauge was ever heard`() {
        val m = SignalLossMonitor(lostAfterMillis = 5 * minute)
        assertFalse(m.check(null, 60 * minute))
    }

    @Test
    fun `fires once when readings stop for the timeout`() {
        val m = SignalLossMonitor(lostAfterMillis = 5 * minute)
        assertFalse(m.check(0L, 4 * minute))
        assertTrue(m.check(0L, 5 * minute))
        assertFalse(m.check(0L, 6 * minute))
        assertFalse(m.check(0L, 60 * minute))
    }

    @Test
    fun `a new reading re-arms it for the next outage`() {
        val m = SignalLossMonitor(lostAfterMillis = 5 * minute)
        assertTrue(m.check(0L, 5 * minute))
        // Signal back at 10 min, lost again.
        assertFalse(m.check(10 * minute, 11 * minute))
        assertTrue(m.check(10 * minute, 15 * minute))
    }
}
