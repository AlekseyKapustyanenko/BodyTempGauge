package com.bodytempgage.wear.update

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import com.bodytempgage.common.update.WearUpdateContract
import com.bodytempgage.wear.R
import com.google.android.gms.wearable.ChannelClient
import com.google.android.gms.wearable.Wearable
import com.google.android.gms.wearable.WearableListenerService
import java.io.File

/**
 * Receives a new version of the watch app streamed by the phone app over the Data Layer
 * ([WearUpdateContract.CHANNEL_PATH]) and offers to install it ([InstallActivity]).
 */
class WearUpdateReceiver : WearableListenerService() {

    override fun onChannelOpened(channel: ChannelClient.Channel) {
        if (channel.path != WearUpdateContract.CHANNEL_PATH) return
        val file = updateFile(this).apply {
            parentFile?.mkdirs()
            delete()
        }
        val client = Wearable.getChannelClient(this)
        client.registerChannelCallback(
            channel,
            object : ChannelClient.ChannelCallback() {
                override fun onInputClosed(c: ChannelClient.Channel, closeReason: Int, appErrorCode: Int) {
                    client.unregisterChannelCallback(c, this)
                    if (closeReason == CLOSE_REASON_NORMAL && file.length() > 0) {
                        onReceived(applicationContext)
                    } else {
                        Log.w(TAG, "Update transfer failed: reason=$closeReason error=$appErrorCode")
                        file.delete()
                    }
                }
            },
        )
        client.receiveFile(channel, Uri.fromFile(file), false)
    }

    companion object {
        private const val TAG = "WearUpdate"
        private const val CHANNEL_UPDATES = "updates"
        const val NOTIFICATION_ID = 100
        private const val PREFS = "wear_update"
        private const val KEY_ADVERTISED = "advertised_capability"

        fun updateFile(context: Context): File = File(context.cacheDir, "update/update.apk")

        /**
         * Tell the phone which version is installed here, as a Data Layer capability. The
         * previously advertised one is withdrawn so only the current version is visible.
         */
        fun advertiseVersion(context: Context) {
            val code = runCatching {
                val info = context.packageManager.getPackageInfo(context.packageName, 0)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    info.longVersionCode
                } else {
                    @Suppress("DEPRECATION")
                    info.versionCode.toLong()
                }
            }.getOrNull() ?: return
            val capability = WearUpdateContract.versionCapability(code)
            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val previous = prefs.getString(KEY_ADVERTISED, null)
            val client = Wearable.getCapabilityClient(context)
            if (previous != null && previous != capability) {
                client.removeLocalCapability(previous)
            }
            client.addLocalCapability(capability).addOnSuccessListener {
                prefs.edit().putString(KEY_ADVERTISED, capability).apply()
            }
        }

        private fun onReceived(context: Context) {
            val intent = Intent(context, InstallActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val manager = context.getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_UPDATES,
                    context.getString(R.string.update_channel),
                    NotificationManager.IMPORTANCE_HIGH,
                ),
            )
            val notification = NotificationCompat.Builder(context, CHANNEL_UPDATES)
                .setSmallIcon(R.drawable.ic_stat_thermometer)
                .setContentTitle(context.getString(R.string.update_received_title))
                .setContentText(context.getString(R.string.update_received_text))
                .setContentIntent(
                    PendingIntent.getActivity(
                        context,
                        0,
                        intent,
                        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                    ),
                )
                .setAutoCancel(true)
                .build()
            runCatching { manager.notify(NOTIFICATION_ID, notification) }
            // Open the install screen right away where the system allows it; otherwise the
            // notification stays.
            runCatching { context.startActivity(intent) }
        }
    }
}
