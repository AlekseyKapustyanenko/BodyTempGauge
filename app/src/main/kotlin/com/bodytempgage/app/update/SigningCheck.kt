package com.bodytempgage.app.update

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import java.io.File

/** Compares the signing certificates of a downloaded APK with the installed app's. */
internal object SigningCheck {

    /**
     * True when [apk] is signed by the same certificate(s) as this app, or when that can't
     * be determined (then the system installer has the final word).
     */
    fun sameSigner(context: Context, apk: File): Boolean {
        val pm = context.packageManager
        val installed = runCatching {
            signers(pm.getPackageInfo(context.packageName, flags()))
        }.getOrNull()
        val downloaded = runCatching {
            pm.getPackageArchiveInfo(apk.absolutePath, flags())?.let(::signers)
        }.getOrNull()
        if (installed.isNullOrEmpty() || downloaded.isNullOrEmpty()) return true
        // Overlap rather than equality, so a key rotation (history includes the old cert) passes.
        return installed.intersect(downloaded).isNotEmpty()
    }

    @Suppress("DEPRECATION")
    private fun flags(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            PackageManager.GET_SIGNING_CERTIFICATES
        } else {
            PackageManager.GET_SIGNATURES
        }

    @Suppress("DEPRECATION")
    private fun signers(info: PackageInfo): Set<String> {
        val sigs = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            info.signingInfo?.let {
                if (it.hasMultipleSigners()) it.apkContentsSigners else it.signingCertificateHistory
            }
        } else {
            info.signatures
        }
        return sigs.orEmpty().map { it.toCharsString() }.toSet()
    }
}
