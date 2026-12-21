package com.bodytempgage.core

/**
 * Tells real, newly received advertisements apart from stale ones the Bluetooth stack hands
 * back again.
 *
 * Some Android stacks deliver cached results when a scan (re)starts, or keep re-reporting the
 * last advertisement of a device that has gone quiet. Stamping those with the current time
 * made a switched-off gauge look alive, so background monitoring never auto-disabled.
 *
 * Two checks, per device:
 * - an advertisement received before the running scan started is a replay;
 * - a frame identical to the previous one (same MiBeacon frame counter and payload) for
 *   longer than [repeatLimitMillis] is a replay: a live gauge measures every few seconds,
 *   so its frame changes.
 */
class AdvertisementFreshness(
    private val repeatLimitMillis: Long = DEFAULT_REPEAT_LIMIT_MILLIS,
) {
    private class Seen(val frameCounter: Int, val payload: List<Byte>, val firstSeenMillis: Long)

    private val lastFrames = mutableMapOf<String, Seen>()

    /**
     * @param receivedAtMillis when the radio received the advertisement
     * @param scanStartedAtMillis when the running scan started, same clock as [receivedAtMillis]
     * @return true when the advertisement is fresh and should be used
     */
    @Synchronized
    fun isFresh(
        mac: String,
        frameCounter: Int,
        payload: ByteArray,
        receivedAtMillis: Long,
        scanStartedAtMillis: Long,
    ): Boolean {
        if (receivedAtMillis < scanStartedAtMillis - CLOCK_SLACK_MILLIS) return false
        val key = mac.uppercase()
        val bytes = payload.toList()
        val previous = lastFrames[key]
        if (previous != null && previous.frameCounter == frameCounter && previous.payload == bytes) {
            return receivedAtMillis - previous.firstSeenMillis < repeatLimitMillis
        }
        lastFrames[key] = Seen(frameCounter, bytes, receivedAtMillis)
        return true
    }

    companion object {
        /** An unchanged frame for this long is no longer taken as a sign of life. */
        const val DEFAULT_REPEAT_LIMIT_MILLIS = 2 * 60_000L

        /** Tolerance between the scan start time and the stack's receive timestamps. */
        const val CLOCK_SLACK_MILLIS = 1_000L
    }
}
