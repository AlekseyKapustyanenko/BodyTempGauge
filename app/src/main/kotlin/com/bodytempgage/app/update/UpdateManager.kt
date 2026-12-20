package com.bodytempgage.app.update

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.bodytempgage.core.UpdatePolicy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest

private val Context.updateStore by preferencesDataStore(name = "updates")

/** What the update UI should show. */
sealed interface UpdateState {
    /** Nothing to show. */
    data object Idle : UpdateState

    /** A manual check is running. */
    data object Checking : UpdateState

    /** A manual check found nothing newer. */
    data object UpToDate : UpdateState

    /** A newer release is available: install, later or skip. */
    data class Available(val release: ReleaseInfo) : UpdateState

    /** Downloading the APK; [progress] is 0..1, or null while the size is unknown. */
    data class Downloading(val release: ReleaseInfo, val progress: Float?) : UpdateState

    /** Something went wrong; [release] is set when the failure was during the download. */
    data class Failed(val release: ReleaseInfo?, val message: String?) : UpdateState

    /**
     * The downloaded APK is signed with a different key than the installed app, so Android
     * would refuse to install it over this one: the user has to uninstall first.
     */
    data class SignatureMismatch(val release: ReleaseInfo) : UpdateState
}

/**
 * Checks GitHub Releases for a newer phone APK, downloads it, verifies it against the
 * release's SHA256SUMS and hands it to the system package installer.
 *
 * Automatic checks run when the app comes to the foreground, at most once an hour, and
 * respect the user's "Later" / "Skip this version" choices; "Check now" ignores both.
 */
class UpdateManager(context: Context, private val scope: CoroutineScope) {

    private val appContext = context.applicationContext
    private val store = appContext.updateStore

    private object Keys {
        val enabled = booleanPreferencesKey("check_enabled")
        val skipped = stringPreferencesKey("skipped_version")
        val snoozedUntil = longPreferencesKey("snoozed_until")
    }

    /** Whether to check for updates automatically when the app opens. On by default. */
    val checkEnabled: Flow<Boolean> = store.data.map { it[Keys.enabled] ?: true }

    private val _state = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val state: StateFlow<UpdateState> = _state.asStateFlow()

    /** Last successful fetch, reused by automatic checks within the interval. */
    private var cached: ReleaseInfo? = null
    private var cachedAtMillis = 0L
    private var job: Job? = null

    val installedVersion: String =
        runCatching {
            appContext.packageManager.getPackageInfo(appContext.packageName, 0).versionName
        }.getOrNull() ?: "0"

    suspend fun setCheckEnabled(value: Boolean) {
        store.edit { it[Keys.enabled] = value }
    }

    /** Automatic check, e.g. when the app opens. Silent unless an update should be offered. */
    fun checkOnOpen() {
        if (job?.isActive == true || _state.value !is UpdateState.Idle) return
        job = scope.launch {
            if (!checkEnabled.first()) return@launch
            val now = System.currentTimeMillis()
            val release = cached?.takeIf { now - cachedAtMillis < UpdatePolicy.AUTO_CHECK_INTERVAL_MILLIS }
                ?: runCatching { fetch() }.getOrNull()
                ?: return@launch
            val prefs = store.data.first()
            if (UpdatePolicy.shouldOffer(
                    latest = release.version,
                    installed = installedVersion,
                    skippedVersion = prefs[Keys.skipped],
                    snoozedUntilMillis = prefs[Keys.snoozedUntil] ?: 0L,
                    nowMillis = now,
                ) && _state.value is UpdateState.Idle
            ) {
                _state.value = UpdateState.Available(release)
            }
        }
    }

    /** "Check now" from Settings: always reports a result, ignores skip and snooze. */
    fun checkNow() {
        if (_state.value is UpdateState.Downloading) return
        job?.cancel()
        _state.value = UpdateState.Checking
        job = scope.launch {
            _state.value = runCatching { fetch() }.fold(
                onSuccess = { release ->
                    val newer = UpdatePolicy.shouldOffer(
                        latest = release.version,
                        installed = installedVersion,
                        skippedVersion = null,
                        snoozedUntilMillis = 0L,
                        nowMillis = System.currentTimeMillis(),
                        manual = true,
                    )
                    if (newer) UpdateState.Available(release) else UpdateState.UpToDate
                },
                onFailure = { UpdateState.Failed(null, it.message) },
            )
        }
    }

    /** "Later": hide the prompt for a day. */
    fun later() {
        scope.launch {
            store.edit { it[Keys.snoozedUntil] = System.currentTimeMillis() + UpdatePolicy.SNOOZE_MILLIS }
        }
        dismiss()
    }

    /** "Skip this version": never offer this version again (a newer one will be). */
    fun skip(release: ReleaseInfo) {
        scope.launch { store.edit { it[Keys.skipped] = release.version } }
        dismiss()
    }

    /** Close the dialog / result without remembering anything (and stop a download). */
    fun dismiss() {
        job?.cancel()
        _state.value = UpdateState.Idle
    }

    /** Download the APK, verify it and open the system installer. */
    fun install(release: ReleaseInfo) {
        job?.cancel()
        _state.value = UpdateState.Downloading(release, null)
        job = scope.launch {
            val result = runCatching {
                val dir = File(appContext.cacheDir, UPDATE_DIR).apply {
                    deleteRecursively()
                    mkdirs()
                }
                val apk = File(dir, release.apkName.substringAfterLast('/').ifEmpty { "update.apk" })
                GitHubReleases.download(release.apkUrl, apk) { progress ->
                    _state.value = UpdateState.Downloading(release, progress)
                }
                release.checksumsUrl?.let { url ->
                    val expected = GitHubReleases.expectedSha256(url, release.apkName)
                    if (expected != null && !expected.equals(sha256(apk), ignoreCase = true)) {
                        apk.delete()
                        error("Checksum mismatch")
                    }
                }
                if (!SigningCheck.sameSigner(appContext, apk)) {
                    apk.delete()
                    throw SignatureMismatchException()
                }
                apk
            }
            result.fold(
                onSuccess = { apk ->
                    _state.value = UpdateState.Idle
                    withContext(Dispatchers.Main) { launchInstaller(apk) }
                },
                onFailure = { e ->
                    when (e) {
                        is kotlinx.coroutines.CancellationException -> Unit
                        is SignatureMismatchException -> _state.value = UpdateState.SignatureMismatch(release)
                        else -> _state.value = UpdateState.Failed(release, e.message)
                    }
                },
            )
        }
    }

    private suspend fun fetch(): ReleaseInfo {
        val release = GitHubReleases.fetchLatest()
        cached = release
        cachedAtMillis = System.currentTimeMillis()
        return release
    }

    private fun launchInstaller(apk: File) {
        val uri = FileProvider.getUriForFile(appContext, "${appContext.packageName}.updates", apk)
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        appContext.startActivity(intent)
    }

    private suspend fun sha256(file: File): String = withContext(Dispatchers.IO) {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                digest.update(buffer, 0, n)
            }
        }
        digest.digest().joinToString("") { "%02x".format(it) }
    }

    private class SignatureMismatchException : Exception("Signed with a different key")

    private companion object {
        const val UPDATE_DIR = "updates"
    }
}
