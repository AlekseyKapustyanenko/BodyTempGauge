package com.bodytempgage.app.update

import android.content.Context
import android.net.Uri
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import com.bodytempgage.common.update.WearUpdateContract
import com.bodytempgage.core.AppVersion
import com.bodytempgage.core.UpdatePolicy
import com.google.android.gms.tasks.Tasks
import com.google.android.gms.wearable.CapabilityClient
import com.google.android.gms.wearable.ChannelClient
import com.google.android.gms.wearable.Wearable
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** A connected watch running our app, and the version installed there. */
data class WatchInfo(val nodeId: String, val name: String, val version: String)

sealed interface WatchUpdateState {
    data object Idle : WatchUpdateState

    /** [watch] runs an older version than [release]: send it, later, or skip. */
    data class Available(val release: ReleaseInfo, val watch: WatchInfo) : WatchUpdateState

    /** Downloading the watch APK from GitHub; [progress] 0..1 or null. */
    data class Downloading(val release: ReleaseInfo, val watch: WatchInfo, val progress: Float?) : WatchUpdateState

    /** Sending the APK to the watch over Bluetooth. */
    data class Sending(val release: ReleaseInfo, val watch: WatchInfo) : WatchUpdateState

    /** The watch has the APK: the user confirms the installation there. */
    data class Sent(val release: ReleaseInfo, val watch: WatchInfo) : WatchUpdateState

    data class Failed(val release: ReleaseInfo, val watch: WatchInfo, val message: String?) : WatchUpdateState
}

/**
 * Updates the watch app from the phone, like the phone app updates itself: the watch
 * advertises its installed version over the Data Layer ([WearUpdateContract]); when the
 * latest GitHub release is newer, the phone offers to download the release's watch APK and
 * stream it to the watch over Bluetooth, where the system installer asks for confirmation.
 */
class WatchUpdater(context: Context, private val scope: CoroutineScope) {

    private val appContext = context.applicationContext
    private val store = appContext.updateStore

    private object Keys {
        val skipped = stringPreferencesKey("watch_skipped_version")
        val snoozedUntil = longPreferencesKey("watch_snoozed_until")
    }

    private val _state = MutableStateFlow<WatchUpdateState>(WatchUpdateState.Idle)
    val state: StateFlow<WatchUpdateState> = _state.asStateFlow()

    /** Connected watches with our app, as of the last check. */
    private val _watches = MutableStateFlow<List<WatchInfo>>(emptyList())
    val watches: StateFlow<List<WatchInfo>> = _watches.asStateFlow()

    private var job: Job? = null

    /**
     * Look at the connected watches and offer [release] to one that runs an older version.
     * [manual] ignores "Later" and "Skip this version".
     */
    suspend fun evaluate(release: ReleaseInfo, manual: Boolean) {
        val found = runCatching { connectedWatches() }.getOrNull() ?: return
        _watches.value = found
        if (release.wearApkUrl == null || release.wearApkName == null) return
        if (_state.value !is WatchUpdateState.Idle) return
        val prefs = store.data.first()
        val target = found.firstOrNull { watch ->
            UpdatePolicy.shouldOffer(
                latest = release.version,
                installed = watch.version,
                skippedVersion = prefs[Keys.skipped],
                snoozedUntilMillis = prefs[Keys.snoozedUntil] ?: 0L,
                nowMillis = System.currentTimeMillis(),
                manual = manual,
            )
        } ?: return
        _state.value = WatchUpdateState.Available(release, target)
    }

    fun later() {
        scope.launch {
            store.edit { it[Keys.snoozedUntil] = System.currentTimeMillis() + UpdatePolicy.SNOOZE_MILLIS }
        }
        dismiss()
    }

    fun skip(release: ReleaseInfo) {
        scope.launch { store.edit { it[Keys.skipped] = release.version } }
        dismiss()
    }

    fun dismiss() {
        job?.cancel()
        _state.value = WatchUpdateState.Idle
    }

    /** Download the watch APK and send it to [watch]. */
    fun send(release: ReleaseInfo, watch: WatchInfo) {
        val url = release.wearApkUrl ?: return
        val name = release.wearApkName ?: return
        job?.cancel()
        _state.value = WatchUpdateState.Downloading(release, watch, null)
        job = scope.launch {
            runCatching {
                val dir = File(appContext.cacheDir, WEAR_UPDATE_DIR).apply {
                    deleteRecursively()
                    mkdirs()
                }
                val apk = File(dir, name)
                GitHubReleases.downloadVerified(url, name, release.checksumsUrl, apk) { progress ->
                    _state.value = WatchUpdateState.Downloading(release, watch, progress)
                }
                _state.value = WatchUpdateState.Sending(release, watch)
                val delivered = sendOverDataLayer(watch.nodeId, apk)
                apk.delete()
                if (!delivered) error("Transfer to the watch failed")
            }.fold(
                onSuccess = { _state.value = WatchUpdateState.Sent(release, watch) },
                onFailure = { e ->
                    if (e !is kotlinx.coroutines.CancellationException) {
                        _state.value = WatchUpdateState.Failed(release, watch, e.message)
                    }
                },
            )
        }
    }

    private suspend fun connectedWatches(): List<WatchInfo> = withContext(Dispatchers.IO) {
        val nodes = Tasks.await(Wearable.getNodeClient(appContext).connectedNodes, TIMEOUT_SEC, TimeUnit.SECONDS)
        val capabilities = Tasks.await(
            Wearable.getCapabilityClient(appContext).getAllCapabilities(CapabilityClient.FILTER_REACHABLE),
            TIMEOUT_SEC,
            TimeUnit.SECONDS,
        )
        val codes = HashMap<String, Long>()
        for ((name, info) in capabilities) {
            val code = WearUpdateContract.parseVersionCapability(name) ?: continue
            for (node in info.nodes) codes[node.id] = maxOf(codes[node.id] ?: 0L, code)
        }
        nodes.mapNotNull { node ->
            // Watches without our app, or with a version from before updates over Bluetooth,
            // advertise nothing and are left out.
            val version = codes[node.id]?.let(AppVersion::fromWearVersionCode) ?: return@mapNotNull null
            WatchInfo(node.id, node.displayName, version.toString())
        }
    }

    /** Stream [apk] to the watch; true once the watch has received all of it. */
    private suspend fun sendOverDataLayer(nodeId: String, apk: File): Boolean = withContext(Dispatchers.IO) {
        val client = Wearable.getChannelClient(appContext)
        val channel = Tasks.await(client.openChannel(nodeId, WearUpdateContract.CHANNEL_PATH), TIMEOUT_SEC, TimeUnit.SECONDS)
        val done = CountDownLatch(1)
        var ok = false
        val callback = object : ChannelClient.ChannelCallback() {
            override fun onOutputClosed(c: ChannelClient.Channel, closeReason: Int, appErrorCode: Int) {
                if (c.nodeId == channel.nodeId && c.path == channel.path) {
                    ok = closeReason == CLOSE_REASON_NORMAL
                    done.countDown()
                }
            }

            override fun onChannelClosed(c: ChannelClient.Channel, closeReason: Int, appErrorCode: Int) {
                if (c.nodeId == channel.nodeId && c.path == channel.path) done.countDown()
            }
        }
        Tasks.await(client.registerChannelCallback(channel, callback))
        try {
            Tasks.await(client.sendFile(channel, Uri.fromFile(apk)))
            done.await(TRANSFER_TIMEOUT_MIN, TimeUnit.MINUTES)
        } finally {
            client.unregisterChannelCallback(channel, callback)
        }
        ok
    }

    private companion object {
        const val WEAR_UPDATE_DIR = "wear-update"
        const val TIMEOUT_SEC = 20L
        const val TRANSFER_TIMEOUT_MIN = 5L
    }
}
