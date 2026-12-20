package com.bodytempgage.wear.update

import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Text
import com.bodytempgage.wear.R

/**
 * Installs an update received from the phone through a [PackageInstaller] session; the
 * system asks the user to confirm. Needs "install unknown apps" for this app, which it
 * asks for on first use.
 */
class InstallActivity : ComponentActivity() {

    private val message = mutableStateOf("")
    private var askedPermission = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        message.value = getString(R.string.update_installing)
        setContent {
            MaterialTheme {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(24.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(text = message.value, textAlign = TextAlign.Center)
                }
            }
        }
        getSystemService(NotificationManager::class.java).cancel(WearUpdateReceiver.NOTIFICATION_ID)
        if (savedInstanceState == null) handle(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    override fun onResume() {
        super.onResume()
        // Back from the "install unknown apps" settings screen.
        if (askedPermission && packageManager.canRequestPackageInstalls()) {
            askedPermission = false
            install()
        }
    }

    private fun handle(intent: Intent) {
        if (intent.action == ACTION_STATUS) {
            onStatus(intent)
            return
        }
        if (!packageManager.canRequestPackageInstalls()) {
            message.value = getString(R.string.update_allow_install)
            askedPermission = true
            runCatching {
                startActivity(
                    Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName")),
                )
            }.onFailure { message.value = getString(R.string.update_allow_install_manually) }
            return
        }
        install()
    }

    private fun install() {
        val file = WearUpdateReceiver.updateFile(this)
        if (!file.exists()) {
            message.value = getString(R.string.update_file_missing)
            return
        }
        runCatching {
            val installer = packageManager.packageInstaller
            val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
                .apply { setAppPackageName(packageName) }
            val sessionId = installer.createSession(params)
            installer.openSession(sessionId).use { session ->
                session.openWrite("base.apk", 0, file.length()).use { out ->
                    file.inputStream().use { it.copyTo(out) }
                    session.fsync(out)
                }
                val callback = Intent(this, InstallActivity::class.java).setAction(ACTION_STATUS)
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                    (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0)
                session.commit(PendingIntent.getActivity(this, sessionId, callback, flags).intentSender)
            }
        }.onFailure {
            Log.w(TAG, "Install failed", it)
            message.value = getString(R.string.update_install_failed, it.message ?: "")
        }
    }

    private fun onStatus(intent: Intent) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                // The status can arrive twice: don't show the confirmation a second time.
                val sessionId = intent.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, -1)
                if (sessionId == confirmedSession) return
                confirmedSession = sessionId
                @Suppress("DEPRECATION")
                val confirm = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
                if (confirm != null) startActivity(confirm)
            }

            PackageInstaller.STATUS_SUCCESS -> {
                message.value = getString(R.string.update_installed)
                WearUpdateReceiver.updateFile(this).delete()
            }

            PackageInstaller.STATUS_FAILURE_CONFLICT -> {
                message.value = getString(R.string.update_install_conflict)
                WearUpdateReceiver.updateFile(this).delete()
            }

            PackageInstaller.STATUS_FAILURE_ABORTED -> {
                message.value = getString(R.string.update_install_cancelled)
            }

            else -> {
                val detail = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: status.toString()
                Log.w(TAG, "Install status $status: $detail")
                message.value = getString(R.string.update_install_failed, detail)
            }
        }
    }

    companion object {
        private const val TAG = "WearUpdate"
        private const val ACTION_STATUS = "com.bodytempgage.wear.INSTALL_STATUS"
        private var confirmedSession = -1
    }
}
