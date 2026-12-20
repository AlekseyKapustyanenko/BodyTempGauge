package com.bodytempgage.core

/**
 * A dotted numeric version such as `1.2.3`, parsed leniently from a release tag or a
 * versionName: a leading `v` is dropped, and so is any `-suffix` / `+build` part.
 */
data class AppVersion(val parts: List<Int>) : Comparable<AppVersion> {

    override fun compareTo(other: AppVersion): Int {
        for (i in 0 until maxOf(parts.size, other.parts.size)) {
            val diff = parts.getOrElse(i) { 0 } - other.parts.getOrElse(i) { 0 }
            if (diff != 0) return diff
        }
        return 0
    }

    override fun toString(): String = parts.joinToString(".")

    companion object {
        fun parse(text: String): AppVersion? {
            val core = text.trim().removePrefix("v").removePrefix("V")
                .substringBefore('-').substringBefore('+')
            if (core.isEmpty()) return null
            val parts = core.split('.').map { it.toIntOrNull() ?: return null }
            return if (parts.any { it < 0 }) null else AppVersion(parts)
        }
    }
}

/** Decides whether a newer release should be offered to the user. */
object UpdatePolicy {

    /** How long "Later" hides the update prompt. */
    const val SNOOZE_MILLIS = 24 * 60 * 60_000L

    /** Minimum spacing between automatic checks (GitHub allows 60 anonymous calls an hour). */
    const val AUTO_CHECK_INTERVAL_MILLIS = 60 * 60_000L

    /**
     * @param latest           version of the newest published release
     * @param installed        versionName of the running app
     * @param skippedVersion   version the user chose to skip, if any
     * @param snoozedUntilMillis "Later" hides the prompt until this time
     * @param manual           the user pressed "Check now": skip and snooze don't apply
     */
    fun shouldOffer(
        latest: String,
        installed: String,
        skippedVersion: String?,
        snoozedUntilMillis: Long,
        nowMillis: Long,
        manual: Boolean = false,
    ): Boolean {
        val latestV = AppVersion.parse(latest) ?: return false
        val installedV = AppVersion.parse(installed) ?: return false
        if (latestV <= installedV) return false
        if (manual) return true
        if (skippedVersion != null && AppVersion.parse(skippedVersion)?.compareTo(latestV) == 0) {
            return false
        }
        return nowMillis >= snoozedUntilMillis
    }
}
