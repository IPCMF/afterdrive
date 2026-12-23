package app.afterdrive.service

import android.annotation.SuppressLint
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import app.afterdrive.obd.bluetoothAdapter
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Waits passively for the adapter's BLE advertisement. Listening doesn't touch the adapter at all,
 * so it can sleep; it only advertises once it wakes up on its own (engine started).
 */
object BleWatcher {
    private const val RESCAN_MS = 20 * 60_000L   // Android downgrades scans older than 30 min
    private const val TICK_MS = 60_000L

    /** Returns true when the adapter is seen (or we were poked), false if scanning isn't possible. */
    @SuppressLint("MissingPermission")
    suspend fun waitForAdvert(ctx: Context, address: String, poke: Channel<Unit>, eager: () -> Boolean, tick: () -> Unit): Boolean {
        val scanner = bluetoothAdapter(ctx)?.takeIf { it.isEnabled }?.bluetoothLeScanner ?: return false
        // A filter is required for scans to keep running with the screen off.
        val filters = listOf(ScanFilter.Builder().setDeviceAddress(address).build())
        while (true) {
            val settings = ScanSettings.Builder()
                .setScanMode(if (eager()) ScanSettings.SCAN_MODE_BALANCED else ScanSettings.SCAN_MODE_LOW_POWER).build()
            val seen = CompletableDeferred<Unit>()
            val cb = object : ScanCallback() {
                override fun onScanResult(type: Int, r: ScanResult) { seen.complete(Unit) }
                override fun onScanFailed(errorCode: Int) { seen.completeExceptionally(Exception("scan failed $errorCode")) }
            }
            try { scanner.startScan(filters, settings, cb) } catch (_: Exception) { return false }
            val started = System.currentTimeMillis()
            try {
                while (System.currentTimeMillis() - started < RESCAN_MS) {
                    val r = withTimeoutOrNull(TICK_MS) {
                        select<Boolean> {
                            seen.onAwait { true }
                            poke.onReceive { true }
                        }
                    }
                    if (r == true) return true
                    tick()
                }
            } catch (_: Exception) {
                return false
            } finally {
                try { scanner.stopScan(cb) } catch (_: Exception) {}
            }
        }
    }
}
