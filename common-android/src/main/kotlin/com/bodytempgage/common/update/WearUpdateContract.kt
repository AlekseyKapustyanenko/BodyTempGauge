package com.bodytempgage.common.update

/**
 * Wire contract for updating the watch app from the phone over the Wearable Data Layer.
 *
 * The watch advertises its installed versionCode as a capability ([versionCapability]); the
 * phone compares it with the latest release and, on the user's go-ahead, streams the watch
 * APK over a channel at [CHANNEL_PATH]. The watch installs it with the system installer,
 * which asks the user to confirm on the watch.
 */
object WearUpdateContract {

    const val CHANNEL_PATH = "/update/wear-apk"

    const val CAPABILITY_PREFIX = "bodytempgage_wear_version_"

    fun versionCapability(versionCode: Long): String = CAPABILITY_PREFIX + versionCode

    /** The versionCode in a capability name, or null if it is not one of ours. */
    fun parseVersionCapability(name: String): Long? =
        name.takeIf { it.startsWith(CAPABILITY_PREFIX) }?.removePrefix(CAPABILITY_PREFIX)?.toLongOrNull()
}
