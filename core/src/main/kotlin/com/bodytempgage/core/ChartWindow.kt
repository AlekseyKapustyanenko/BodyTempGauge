package com.bodytempgage.core

/**
 * The visible time range of the history chart: [spanMillis] wide, ending at [endMillis],
 * or at "now" while [endMillis] is null (the window follows new readings).
 *
 * Immutable: pan and zoom return a new window, clamped so it never shows the future and
 * never scrolls past the oldest sample.
 */
data class ChartWindow(
    val spanMillis: Long,
    /** Right edge of the window; null = follow the current time. */
    val endMillis: Long? = null,
) {
    val isFollowingNow: Boolean get() = endMillis == null

    fun end(nowMillis: Long): Long = endMillis ?: nowMillis

    fun start(nowMillis: Long): Long = end(nowMillis) - spanMillis

    /** The preset this window shows exactly (live, at a preset span), or null. */
    val preset: Preset?
        get() = if (isFollowingNow) Preset.entries.firstOrNull { it.spanMillis == spanMillis } else null

    /**
     * Move the window by [deltaMillis] (negative = back in time). [earliestMillis] is the
     * oldest sample; the window can't start much before it.
     */
    fun pan(deltaMillis: Long, nowMillis: Long, earliestMillis: Long?): ChartWindow =
        copy(endMillis = end(nowMillis) + deltaMillis).clamped(nowMillis, earliestMillis)

    /**
     * Zoom by [factor] (> 1 zooms in) keeping the time under [focusFraction] (0 = left
     * edge, 1 = right edge) in place. A live window stays live and zooms around its
     * right edge, so the latest reading stays in view.
     */
    fun zoom(
        factor: Float,
        focusFraction: Float,
        nowMillis: Long,
        earliestMillis: Long?,
    ): ChartWindow {
        if (factor <= 0f || factor.isNaN()) return this
        val newSpan = (spanMillis / factor).toLong().coerceIn(MIN_SPAN_MILLIS, MAX_SPAN_MILLIS)
        if (isFollowingNow) return copy(spanMillis = newSpan)
        val fraction = focusFraction.coerceIn(0f, 1f)
        val focusTime = start(nowMillis) + (fraction * spanMillis).toLong()
        val newEnd = focusTime + ((1f - fraction) * newSpan).toLong()
        return ChartWindow(newSpan, newEnd).clamped(nowMillis, earliestMillis)
    }

    /** Keep the window within [earliestMillis, now]; snap back to live at the right edge. */
    fun clamped(nowMillis: Long, earliestMillis: Long?): ChartWindow {
        val end = endMillis ?: return this
        if (end >= nowMillis - SNAP_TO_NOW_MILLIS) return copy(endMillis = null)
        val minEnd = earliestMillis?.let { it + spanMillis } ?: nowMillis
        if (minEnd >= nowMillis) return copy(endMillis = null)
        return copy(endMillis = end.coerceAtLeast(minEnd))
    }

    /** Standard ranges offered as buttons above the chart. */
    enum class Preset(val spanMillis: Long) {
        MIN_15(15 * MINUTE),
        HOUR_1(60 * MINUTE),
        HOUR_3(3 * 60 * MINUTE),
        HOUR_12(12 * 60 * MINUTE),
        HOUR_24(24 * 60 * MINUTE),
    }

    companion object {
        private const val MINUTE = 60_000L

        /** Closest zoom: a couple of minutes still shows several 15-s samples. */
        const val MIN_SPAN_MILLIS = 2 * MINUTE

        /** Widest zoom: the whole retained history. */
        const val MAX_SPAN_MILLIS = 24 * 60 * MINUTE

        /** A pan ending this close to now returns to following live readings. */
        const val SNAP_TO_NOW_MILLIS = 5_000L

        private val TICK_STEPS = longArrayOf(
            1, 2, 5, 10, 15, 30, 60, 2 * 60, 3 * 60, 6 * 60, 12 * 60,
        ).map { it * MINUTE }

        /** The smallest "round" tick step that puts at most [maxTicks] ticks in [spanMillis]. */
        fun tickStepMillis(spanMillis: Long, maxTicks: Int): Long =
            TICK_STEPS.firstOrNull { spanMillis / it <= maxTicks } ?: TICK_STEPS.last()

        /**
         * Tick times in [startMillis, endMillis], on multiples of [stepMillis] in local
         * time ([utcOffsetMillis] = the zone's offset from UTC), so labels read 10:00,
         * 10:15… rather than arbitrary minutes.
         */
        fun ticks(startMillis: Long, endMillis: Long, stepMillis: Long, utcOffsetMillis: Long): List<Long> {
            val localStart = startMillis + utcOffsetMillis
            var t = Math.floorDiv(localStart, stepMillis) * stepMillis
            if (t < localStart) t += stepMillis
            return buildList {
                while (t - utcOffsetMillis <= endMillis) {
                    add(t - utcOffsetMillis)
                    t += stepMillis
                }
            }
        }
    }
}
