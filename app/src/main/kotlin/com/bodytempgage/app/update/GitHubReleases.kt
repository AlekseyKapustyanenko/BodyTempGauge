package com.bodytempgage.app.update

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import com.bodytempgage.core.AppVersion
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/** The release notes of one published version, as written by the release workflow. */
data class VersionNotes(val version: String, val body: String)

/** The newest published release and its phone APK. */
data class ReleaseInfo(
    /** Version from the tag, without the leading `v`. */
    val version: String,
    /**
     * Notes of the recent published releases, newest first (this one included), so the app
     * can show everything that changed since the installed version. Raw bodies: see
     * [com.bodytempgage.core.ReleaseNotes] for picking the language.
     */
    val history: List<VersionNotes>,
    val apkName: String,
    val apkUrl: String,
    /** `SHA256SUMS` asset, when the release has one. */
    val checksumsUrl: String?,
    /** Watch APK of the same release, when it has one. */
    val wearApkName: String?,
    val wearApkUrl: String?,
    val pageUrl: String,
) {
    /** Notes of the versions newer than [installed], newest first. */
    fun changesSince(installed: String): List<VersionNotes> {
        val from = AppVersion.parse(installed) ?: return history.take(1)
        return history.filter { AppVersion.parse(it.version)?.let { v -> v > from } == true }
    }
}

/** Minimal GitHub Releases client: the only network access the app makes. */
object GitHubReleases {

    private const val REPO = "AlekseyKapustyanenko/BodyTempGauge"
    private const val RELEASES_URL = "https://api.github.com/repos/$REPO/releases?per_page=30"

    /** Asset name prefix of the phone APK, as published by the release workflow. */
    private const val PHONE_APK_PREFIX = "BodyTempGage-phone-"
    private const val WEAR_APK_PREFIX = "BodyTempGage-wear-"

    private const val TIMEOUT_MILLIS = 15_000

    /**
     * Newest non-draft, non-prerelease release that carries a phone APK, with the notes of
     * the recent releases. One request: the release list, not `releases/latest`, so the
     * notes of versions the user skipped come along.
     */
    suspend fun fetchLatest(): ReleaseInfo = withContext(Dispatchers.IO) {
        val list = JSONArray(get(RELEASES_URL, accept = "application/vnd.github+json"))
        val published = (0 until list.length())
            .map { list.getJSONObject(it) }
            .filter { !it.optBoolean("draft") && !it.optBoolean("prerelease") }
            .mapNotNull { json ->
                val version = json.getString("tag_name").removePrefix("v")
                AppVersion.parse(version)?.let { Triple(it, version, json) }
            }
            .sortedByDescending { it.first }
        val history = published.map { (_, version, json) ->
            VersionNotes(version, json.optString("body").takeUnless { it == "null" }.orEmpty())
        }
        val (_, version, json) = published.firstOrNull { (_, _, json) -> hasPhoneApk(json) }
            ?: throw IOException("No published release with a phone APK")

        val assets = json.getJSONArray("assets")
        var apkName: String? = null
        var apkUrl: String? = null
        var sumsUrl: String? = null
        var wearName: String? = null
        var wearUrl: String? = null
        for (i in 0 until assets.length()) {
            val asset = assets.getJSONObject(i)
            val name = asset.getString("name")
            val url = asset.getString("browser_download_url")
            when {
                isPhoneApk(name) -> {
                    apkName = name
                    apkUrl = url
                }
                name.startsWith(WEAR_APK_PREFIX) && name.endsWith(".apk") -> {
                    wearName = name
                    wearUrl = url
                }
                name == "SHA256SUMS" -> sumsUrl = url
            }
        }
        ReleaseInfo(
            version = version,
            history = history.dropWhile { it.version != version },
            apkName = apkName!!,
            apkUrl = apkUrl!!,
            checksumsUrl = sumsUrl,
            wearApkName = wearName,
            wearApkUrl = wearUrl,
            pageUrl = json.optString("html_url"),
        )
    }

    private fun isPhoneApk(name: String) = name.startsWith(PHONE_APK_PREFIX) && name.endsWith(".apk")

    private fun hasPhoneApk(json: JSONObject): Boolean {
        val assets = json.optJSONArray("assets") ?: return false
        return (0 until assets.length()).any { isPhoneApk(assets.getJSONObject(it).optString("name")) }
    }

    /** The checksum listed for [fileName] in a `sha256sum`-format file, if any. */
    suspend fun expectedSha256(sumsUrl: String, fileName: String): String? =
        withContext(Dispatchers.IO) {
            get(sumsUrl, accept = "text/plain").lineSequence()
                .map { it.trim().split(Regex("\\s+"), limit = 2) }
                .firstOrNull { it.size == 2 && it[1].removePrefix("*") == fileName }
                ?.get(0)
        }

    /** Download [url] into [target], reporting progress 0..1 (null while the size is unknown). */
    suspend fun download(url: String, target: File, onProgress: (Float?) -> Unit) =
        withContext(Dispatchers.IO) {
            val conn = open(url, accept = "application/octet-stream")
            try {
                val total = conn.contentLengthLong
                var done = 0L
                var lastReported = -1
                conn.inputStream.use { input ->
                    target.outputStream().use { output ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            ensureActive()
                            val n = input.read(buffer)
                            if (n < 0) break
                            output.write(buffer, 0, n)
                            done += n
                            if (total > 0) {
                                val percent = (done * 100 / total).toInt()
                                if (percent != lastReported) {
                                    lastReported = percent
                                    onProgress(percent / 100f)
                                }
                            }
                        }
                    }
                }
                if (total > 0 && done != total) throw IOException("Download incomplete")
            } finally {
                conn.disconnect()
            }
        }

    /**
     * Download asset [name] from [url] into [target] and check it against the release's
     * `SHA256SUMS` ([checksumsUrl]) when there is one; a mismatch deletes the file and throws.
     */
    suspend fun downloadVerified(
        url: String,
        name: String,
        checksumsUrl: String?,
        target: File,
        onProgress: (Float?) -> Unit,
    ) {
        download(url, target, onProgress)
        if (checksumsUrl == null) return
        val expected = expectedSha256(checksumsUrl, name) ?: return
        if (!expected.equals(sha256(target), ignoreCase = true)) {
            target.delete()
            throw IOException("Checksum mismatch")
        }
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

    private fun get(url: String, accept: String): String {
        val conn = open(url, accept)
        try {
            return conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }

    private fun open(url: String, accept: String): HttpURLConnection {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = TIMEOUT_MILLIS
        conn.readTimeout = TIMEOUT_MILLIS
        conn.instanceFollowRedirects = true
        conn.setRequestProperty("Accept", accept)
        conn.setRequestProperty("User-Agent", "BodyTempGage-Android")
        val code = conn.responseCode
        if (code !in 200..299) {
            conn.disconnect()
            throw IOException("HTTP $code")
        }
        return conn
    }
}
