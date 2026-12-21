package com.bodytempgage.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ChartWindowTest {

    private val minute = 60_000L
    private val hour = 60 * minute
    private val now = 100 * hour

    @Test
    fun liveWindowEndsAtNow() {
        val w = ChartWindow(hour)
        assertEquals(now, w.end(now))
        assertEquals(now - hour, w.start(now))
        assertEquals(ChartWindow.Preset.HOUR_1, w.preset)
    }

    @Test
    fun panBackStopsFollowingAndForwardSnapsBack() {
        val earliest = now - 10 * hour
        val back = ChartWindow(hour).pan(-30 * minute, now, earliest)
        assertEquals(now - 30 * minute, back.endMillis)
        assertNull(back.preset)

        val forward = back.pan(40 * minute, now, earliest)
        assertTrue(forward.isFollowingNow)
    }

    @Test
    fun panCannotGoBeforeOldestSample() {
        val earliest = now - 2 * hour
        val w = ChartWindow(hour).pan(-10 * hour, now, earliest)
        assertEquals(earliest + hour, w.endMillis)
    }

    @Test
    fun panWithShortHistoryStaysLive() {
        val w = ChartWindow(hour).pan(-10 * minute, now, now - 20 * minute)
        assertTrue(w.isFollowingNow)
    }

    @Test
    fun zoomLiveWindowKeepsFollowing() {
        val w = ChartWindow(hour).zoom(2f, 0.2f, now, now - 10 * hour)
        assertTrue(w.isFollowingNow)
        assertEquals(30 * minute, w.spanMillis)
    }

    @Test
    fun zoomKeepsFocusTimeInPlace() {
        val earliest = now - 20 * hour
        val w = ChartWindow(2 * hour, now - 5 * hour)
        val focus = w.start(now) + hour // middle
        val zoomed = w.zoom(2f, 0.5f, now, earliest)
        assertEquals(hour, zoomed.spanMillis)
        assertEquals(focus, zoomed.start(now) + zoomed.spanMillis / 2)
    }

    @Test
    fun zoomIsClamped() {
        assertEquals(ChartWindow.MIN_SPAN_MILLIS, ChartWindow(hour).zoom(1000f, 1f, now, null).spanMillis)
        assertEquals(ChartWindow.MAX_SPAN_MILLIS, ChartWindow(hour).zoom(0.001f, 1f, now, null).spanMillis)
    }

    @Test
    fun tickStepFitsSpan() {
        assertEquals(5 * minute, ChartWindow.tickStepMillis(15 * minute, 5))
        assertEquals(15 * minute, ChartWindow.tickStepMillis(hour, 5))
        assertEquals(6 * hour, ChartWindow.tickStepMillis(24 * hour, 5))
    }

    @Test
    fun ticksAlignToLocalTime() {
        val offset = 3 * hour // UTC+3
        val start = 10 * hour + 7 * minute - offset // 10:07 local
        val end = start + hour
        val ticks = ChartWindow.ticks(start, end, 15 * minute, offset)
        val local = ticks.map { (it + offset) % (24 * hour) / minute }
        assertEquals(listOf(615L, 630L, 645L, 660L), local) // 10:15 … 11:00
    }
}
