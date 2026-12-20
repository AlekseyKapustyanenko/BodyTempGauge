package com.bodytempgage.core

/**
 * Keeps BLE scan (re)starts under Android's rate limit.
 *
 * Since Android 7 the Bluetooth stack refuses a scan start when the app has already started
 * [maxStarts] scans within the last [windowMillis] (5 in 30 s). The refusal is silent on most
 * versions — no `onScanFailed` — so an app that restarts its scan too eagerly ends up not
 * scanning at all, while believing it is. This tracks recent starts and tells the caller how
 * long to wait before the next one is allowed.
 */
class ScanStartLimiter(
    private val maxStarts: Int = DEFAULT_MAX_STARTS,
    private val windowMillis: Long = DEFAULT_WINDOW_MILLIS,
) {
    private val starts = ArrayDeque<Long>()

    /** Milliseconds to wait before a start at [nowMillis] is allowed; 0 when allowed now. */
    fun delayBeforeNextStart(nowMillis: Long): Long {
        prune(nowMillis)
        if (starts.size < maxStarts) return 0L
        return (starts.first() + windowMillis - nowMillis).coerceAtLeast(1L)
    }

    /** Record a scan start made at [nowMillis]. */
    fun recordStart(nowMillis: Long) {
        prune(nowMillis)
        starts.addLast(nowMillis)
    }

    private fun prune(nowMillis: Long) {
        while (starts.isNotEmpty() && nowMillis - starts.first() >= windowMillis) {
            starts.removeFirst()
        }
    }

    companion object {
        /** One below the platform's 5, leaving headroom for starts made outside our control. */
        const val DEFAULT_MAX_STARTS = 4

        /** The platform's 30 s window plus a margin for clock skew between us and the stack. */
        const val DEFAULT_WINDOW_MILLIS = 32_000L
    }
}
