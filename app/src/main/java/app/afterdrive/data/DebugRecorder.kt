package app.afterdrive.data

import android.content.Context
import android.os.Build
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.BufferedWriter
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Raw debug recording. While active, everything goes to a CSV: every adapter command and its raw reply,
 * every polling cycle's decoded values, GPS fixes, connection events. One row per line:
 *   wall_ms,elapsed_ms,type,data
 */
object DebugRecorder {
    val active = MutableStateFlow(false)
    private var writer: BufferedWriter? = null
    private var file: File? = null
    private val t0 = android.os.SystemClock.elapsedRealtime()
    private var lastFlush = 0L
    private var appCtx: Context? = null

    /** Makes a file visible straight away when the phone is plugged into a PC over USB. */
    fun makeVisible(ctx: Context, f: File) {
        try { android.media.MediaScannerConnection.scanFile(ctx, arrayOf(f.absolutePath), null, null) } catch (_: Exception) {}
    }

    @Synchronized
    fun start(ctx: Context): File {
        stopInternal()
        appCtx = ctx.applicationContext
        val dir = File(ctx.getExternalFilesDir(null) ?: ctx.filesDir, "debug").apply { mkdirs() }
        val f = File(dir, "afterdrive-debug-" + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.UK).format(Date()) + ".csv")
        writer = f.bufferedWriter()
        file = f
        Prefs.debugFile = f.absolutePath
        active.value = true
        writer!!.write("wall_ms,elapsed_ms,type,data\n")
        log("INFO", "Afterdrive debug recording. Device ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
        log("PREFS", "adapter=${Prefs.deviceName} car=${Prefs.carName} engine=${Prefs.engineLitres} fuel=${Prefs.fuelType} method=${Prefs.fuelMethod} ble=${Prefs.deviceIsBle} grace=${Prefs.graceMinutes} minTrip=${Prefs.minTripMiles} " +
            "tank=${Prefs.tankLitres} factor=${Prefs.fuelFactor} webPpl=${Prefs.webPricePpl} manualPpl=${Prefs.manualPricePpl} " +
            "totKm=${Prefs.totalKm} totRaw=${Prefs.totalRawFuelL} lastFuelPct=${Prefs.lastFuelPct} pids=${Prefs.supportedPids} proto=${Prefs.protocol} volt=${Prefs.lastVoltage}")
        Db.refuels().forEach { log("REFUEL", it.toString()) }
        Db.trips().take(20).forEach { log("TRIP", it.copy(preview = null).toString()) }
        DebugLog.lines.value.reversed().forEach { log("APPLOG", it) }
        return f
    }

    /** After the app was killed mid-recording: keep appending to the same file. */
    @Synchronized
    fun resumeIfRecording(ctx: Context) {
        val path = Prefs.debugFile ?: return
        if (active.value) return
        val f = File(path)
        if (!f.exists()) { Prefs.debugFile = null; return }
        appCtx = ctx.applicationContext
        writer = java.io.FileWriter(f, true).buffered()
        file = f
        active.value = true
        log("INFO", "Recording resumed: the app was restarted by Android")
        log("PREFS", "totKm=${Prefs.totalKm} totRaw=${Prefs.totalRawFuelL} lastFuelPct=${Prefs.lastFuelPct}")
    }

    fun log(type: String, data: String) {
        if (!active.value) return
        synchronized(this) {
            val w = writer ?: return
            val clean = data.replace("\"", "'")
            w.write("${System.currentTimeMillis()},${android.os.SystemClock.elapsedRealtime() - t0},$type,\"$clean\"\n")
            val now = System.currentTimeMillis()
            if (now - lastFlush > 2000) { w.flush(); lastFlush = now }
        }
    }

    /** Stops and returns the file (or null if nothing was recording). */
    @Synchronized
    fun stop(): File? {
        log("INFO", "Recording stopped")
        return stopInternal()?.also { f -> appCtx?.let { makeVisible(it, f) } }
    }

    private fun stopInternal(): File? {
        active.value = false
        Prefs.debugFile = null
        try { writer?.flush(); writer?.close() } catch (_: Exception) {}
        writer = null
        return file.also { file = null }
    }
}
