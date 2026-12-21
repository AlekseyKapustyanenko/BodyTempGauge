package com.bodytempgage.common.ble

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ParcelUuid
import android.os.SystemClock
import androidx.core.content.ContextCompat
import com.bodytempgage.common.data.ReadingRepository
import com.bodytempgage.core.AdvertisementFreshness
import com.bodytempgage.core.MiBeaconParser
import com.bodytempgage.core.ScanStartLimiter
import com.bodytempgage.core.T201Decoder
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Owns the BLE scan. The UI and the monitor service register as clients; scanning runs while
 * at least one client is active, in low-latency mode when the UI is among them.
 *
 * The scan filters on Xiaomi MiBeacon service data (0xFE95) — a hardware-level filter, which
 * Android requires for scanning to continue while the screen is off.
 */
class BleEngine(
    private val context: Context,
    private val readings: ReadingRepository,
    /**
     * Scan mode while the UI is visible. Scan callbacks are delivered on the main looper, so
     * low-power devices (watches) pass [ScanSettings.SCAN_MODE_BALANCED] to keep the callback
     * rate from starving the UI thread.
     */
    private val uiScanMode: Int = ScanSettings.SCAN_MODE_LOW_LATENCY,
) {
    enum class Client { UI, SERVICE }

    enum class ScanState { IDLE, SCANNING, BLUETOOTH_OFF, NO_PERMISSION, FAILED }

    private val clients = mutableSetOf<Client>()

    private val _state = MutableStateFlow(ScanState.IDLE)
    val state: StateFlow<ScanState> = _state.asStateFlow()

    private val appContext: Context = context.applicationContext ?: context
    private val manager get() = appContext.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
    private val handler = Handler(Looper.getMainLooper())
    private val startLimiter = ScanStartLimiter()
    private val freshness = AdvertisementFreshness()

    /** Scan mode of the scan currently running, or null when none is. */
    private var runningMode: Int? = null

    /** When the running scan started and when it last delivered anything (elapsed realtime). */
    @Volatile
    private var scanStartedAt = 0L
    @Volatile
    private var lastResultAt = 0L

    private var receiverRegistered = false

    private val callback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            handleResult(result)
        }

        override fun onBatchScanResults(results: List<ScanResult>) {
            results.forEach(::handleResult)
        }

        override fun onScanFailed(errorCode: Int) {
            // "Already started" means a scan with this callback is running: nothing to fix.
            if (errorCode == SCAN_FAILED_ALREADY_STARTED) return
            synchronized(this@BleEngine) {
                runningMode = null
                _state.value = ScanState.FAILED
                // Don't stay dead: try again shortly (the limiter spaces the attempts out).
                scheduleRestart(RETRY_AFTER_FAILURE_MILLIS)
            }
        }
    }

    private val restartRunnable = Runnable { synchronized(this) { restart(force = true) } }

    /**
     * Guards against a scan that silently stopped delivering: the stack can drop a scan
     * (rate limit, controller reset, vendor power management) without telling the app, which
     * used to leave background monitoring "on" but blind until the watch auto-disabled it.
     */
    private val watchdog = object : Runnable {
        override fun run() {
            synchronized(this@BleEngine) {
                if (clients.isEmpty()) return
                val now = SystemClock.elapsedRealtime()
                val lastActivity = maxOf(scanStartedAt, lastResultAt)
                if (runningMode == null || now - lastActivity >= WATCHDOG_SILENCE_MILLIS) {
                    restart(force = true)
                }
                handler.postDelayed(this, WATCHDOG_PERIOD_MILLIS)
            }
        }
    }

    /** Resume scanning when Bluetooth comes back on; mark the scan dead when it goes off. */
    private val bluetoothReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val btState = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR)
            synchronized(this@BleEngine) {
                when (btState) {
                    BluetoothAdapter.STATE_ON -> restart(force = true)
                    BluetoothAdapter.STATE_TURNING_OFF, BluetoothAdapter.STATE_OFF -> {
                        handler.removeCallbacks(restartRunnable)
                        runningMode = null
                        if (clients.isNotEmpty()) _state.value = ScanState.BLUETOOTH_OFF
                    }
                }
            }
        }
    }

    @Synchronized
    fun start(client: Client) {
        val wasIdle = clients.isEmpty()
        clients += client
        ensureReceiver()
        restart(force = false)
        if (wasIdle) {
            handler.removeCallbacks(watchdog)
            handler.postDelayed(watchdog, WATCHDOG_PERIOD_MILLIS)
        }
    }

    @Synchronized
    fun stop(client: Client) {
        clients -= client
        restart(force = false)
        if (clients.isEmpty()) handler.removeCallbacks(watchdog)
    }

    /** Re-evaluate permissions/adapter state and restart the scan, e.g. after a grant. */
    @Synchronized
    fun refresh() = restart(force = true)

    private fun ensureReceiver() {
        if (receiverRegistered) return
        receiverRegistered = runCatching {
            ContextCompat.registerReceiver(
                appContext,
                bluetoothReceiver,
                IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED),
                ContextCompat.RECEIVER_NOT_EXPORTED,
            )
        }.isSuccess
    }

    private fun scheduleRestart(delayMillis: Long) {
        handler.removeCallbacks(restartRunnable)
        handler.postDelayed(restartRunnable, delayMillis)
    }

    /**
     * Bring the scan in line with the current clients. Without [force] a scan that is already
     * running in the wanted mode is left alone: every stop/start counts against Android's
     * limit of 5 scan starts per 30 s, and opening/closing the UI (on a watch, every wrist
     * raise) used to burn through it, after which the stack silently ignored the restart and
     * background monitoring received nothing.
     */
    @SuppressLint("MissingPermission")
    private fun restart(force: Boolean) {
        handler.removeCallbacks(restartRunnable)
        val adapter = manager.adapter
        val wantedMode = if (Client.UI in clients) uiScanMode else ScanSettings.SCAN_MODE_BALANCED

        if (clients.isEmpty()) {
            stopRunningScan(adapter)
            _state.value = ScanState.IDLE
            return
        }
        if (!hasScanPermission(appContext)) {
            stopRunningScan(adapter)
            _state.value = ScanState.NO_PERMISSION
            return
        }
        if (adapter == null || !adapter.isEnabled) {
            runningMode = null
            _state.value = ScanState.BLUETOOTH_OFF
            return
        }
        val scanner = adapter.bluetoothLeScanner ?: run {
            runningMode = null
            _state.value = ScanState.BLUETOOTH_OFF
            return
        }
        if (!force && runningMode == wantedMode) {
            _state.value = ScanState.SCANNING
            return
        }

        val now = SystemClock.elapsedRealtime()
        val wait = startLimiter.delayBeforeNextStart(now)
        if (wait > 0) {
            // Over the platform's start budget: a start now would be silently dropped. Keep
            // the running scan (if any) and switch once the budget frees up.
            if (runningMode == null) _state.value = ScanState.SCANNING
            scheduleRestart(wait)
            return
        }

        stopRunningScan(adapter)
        val filters = listOf(
            ScanFilter.Builder()
                .setServiceData(MIBEACON_UUID, ByteArray(0))
                .build(),
        )
        val settings = ScanSettings.Builder()
            .setScanMode(wantedMode)
            .build()

        // Set before starting: results can arrive on a binder thread before startScan returns,
        // and anything received before this moment is a replay (see AdvertisementFreshness).
        scanStartedAt = now
        val started = runCatching { scanner.startScan(filters, settings, callback) }.isSuccess
        startLimiter.recordStart(now)
        if (!started) {
            _state.value = ScanState.FAILED
            scheduleRestart(RETRY_AFTER_FAILURE_MILLIS)
            return
        }
        runningMode = wantedMode
        _state.value = ScanState.SCANNING
    }

    @SuppressLint("MissingPermission")
    private fun stopRunningScan(adapter: BluetoothAdapter?) {
        if (runningMode == null) return
        runCatching { adapter?.bluetoothLeScanner?.stopScan(callback) }
        runningMode = null
    }

    private fun handleResult(result: ScanResult) {
        val record = result.scanRecord ?: return
        val serviceData = record.getServiceData(MIBEACON_UUID) ?: return
        val frame = MiBeaconParser.parse(serviceData) ?: return

        // When the radio actually received it (elapsed realtime). Stacks can hand back cached
        // advertisements on a scan restart; stamping those "now" kept a switched-off gauge
        // looking alive, so background monitoring never auto-disabled.
        val nowElapsed = SystemClock.elapsedRealtime()
        val receivedElapsed = (result.timestampNanos / 1_000_000L)
            .takeIf { it in 1..nowElapsed } ?: nowElapsed
        val fresh = freshness.isFresh(
            mac = result.device.address,
            frameCounter = frame.frameCounter,
            payload = serviceData,
            receivedAtMillis = receivedElapsed,
            scanStartedAtMillis = scanStartedAt,
        )
        if (!fresh) return
        lastResultAt = nowElapsed

        val receivedWallClock = System.currentTimeMillis() - (nowElapsed - receivedElapsed)
        // Any MiBeacon carrying object 0x2000 is a body thermometer (MMC-T201-1/-2).
        val reading = T201Decoder.decode(frame, receivedWallClock) ?: return
        readings.report(
            mac = result.device.address,
            name = record.deviceName,
            rssi = result.rssi,
            reading = reading,
        )
    }

    companion object {
        /** A scan silent for this long while clients want data is restarted. */
        private const val WATCHDOG_SILENCE_MILLIS = 90_000L
        private const val WATCHDOG_PERIOD_MILLIS = 30_000L
        private const val RETRY_AFTER_FAILURE_MILLIS = 15_000L

        val MIBEACON_UUID: ParcelUuid =
            ParcelUuid.fromString("0000fe95-0000-1000-8000-00805f9b34fb")

        fun scanPermissions(): Array<String> =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
            } else {
                arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
            }

        fun hasScanPermission(context: Context): Boolean =
            scanPermissions().all {
                ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
            }
    }
}
