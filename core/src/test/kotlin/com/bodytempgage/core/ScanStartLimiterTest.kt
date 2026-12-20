package com.bodytempgage.core

import kotlin.test.Test
import kotlin.test.assertEquals

class ScanStartLimiterTest {

    @Test
    fun `allows starts up to the limit`() {
        val l = ScanStartLimiter(maxStarts = 3, windowMillis = 30_000L)
        repeat(3) { i ->
            assertEquals(0L, l.delayBeforeNextStart(i * 1_000L))
            l.recordStart(i * 1_000L)
        }
    }

    @Test
    fun `defers the start that would exceed the limit until the oldest one expires`() {
        val l = ScanStartLimiter(maxStarts = 3, windowMillis = 30_000L)
        l.recordStart(0L)
        l.recordStart(1_000L)
        l.recordStart(2_000L)
        assertEquals(27_000L, l.delayBeforeNextStart(3_000L))
        assertEquals(0L, l.delayBeforeNextStart(30_000L))
    }

    @Test
    fun `old starts stop counting`() {
        val l = ScanStartLimiter(maxStarts = 2, windowMillis = 10_000L)
        l.recordStart(0L)
        l.recordStart(1_000L)
        assertEquals(9_000L, l.delayBeforeNextStart(1_000L))
        l.recordStart(10_500L)
        assertEquals(500L, l.delayBeforeNextStart(10_500L))
        assertEquals(0L, l.delayBeforeNextStart(11_000L))
    }
}
