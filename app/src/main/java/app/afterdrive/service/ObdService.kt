package app.afterdrive.service

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.bluetooth.BluetoothAdapter
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import app.afterdrive.App
import app.afterdrive.R
import app.afterdrive.data.Db
import app.afterdrive.data.DebugLog
import app.afterdrive.data.DebugRecorder
import app.afterdrive.data.TripStats
import app.afterdrive.data.FuelPrice
import app.afterdrive.data.Prefs
import app.afterdrive.obd.BleTransport
import app.afterdrive.obd.ClassicTransport
import app.afterdrive.obd.Elm327
import app.afterdrive.obd.FuelMethod
import app.afterdrive.obd.FuelModel
import app.afterdrive.obd.Reading
import app.afterdrive.data.Car
import app.afterdrive.obd.Pid
import app.afterdrive.obd.bluetoothAdapter
import app.afterdrive.ui.MainActivity
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Requests the UI can send to the live connection (fault codes). */
sealed class DiagRequest(val result: CompletableDeferred<Result<List<String>>> = CompletableDeferred()) {
    class ReadCodes : DiagRequest()
    class ClearCodes : DiagRequest()
    /** One step of the guided door/boot sensor search (see DoorFinder). */
    class DoorStep : DiagRequest()
}

/**
 * Runs all the time in the background. Keeps trying to reach the locked adapter; once the car's
 * ECU answers it polls the engine, records the trip and watches for refuels.
 */
class ObdService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val poke = Channel<Unit>(Channel.CONFLATED)
    @Volatile private var lat = 0.0
    @Volatile private var lon = 0.0
    @Volatile private var gpsAcc = 0f
    @Volatile private var lastFixMs = 0L
    private var lastNotifText = ""
    private var wakeLock: PowerManager.WakeLock? = null

    private val wakeReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) { poke.trySend(Unit) }
    }

    private val locListener = object : LocationListener {
        override fun onLocationChanged(l: Location) {
            DebugRecorder.log("GPS", "lat=${l.latitude} lon=${l.longitude} acc=${l.accuracy} speed=${l.speed} bearing=${l.bearing}")
            // Ignore poor fixes (indoors / just after start): they caused the "dashing around" near home.
            if (!l.hasAccuracy() || l.accuracy > 25f) return
            // While stationary, hold the position still instead of following GPS wander.
            val moving = LiveBus.state.value.speedKmh >= 3
            if (lat != 0.0 && !moving) return
            // Reject jumps faster than the car could possibly have moved.
            if (lat != 0.0 && lastFixMs > 0) {
                val d = FloatArray(1)
                Location.distanceBetween(lat, lon, l.latitude, l.longitude, d)
                val sec = ((System.currentTimeMillis() - lastFixMs) / 1000.0).coerceAtLeast(1.0)
                if (d[0] / sec > 60) return
            }
            lat = l.latitude; lon = l.longitude; gpsAcc = l.accuracy; lastFixMs = System.currentTimeMillis()
        }
        @Deprecated("old API") override fun onStatusChanged(p: String?, s: Int, e: Bundle?) {}
        override fun onProviderEnabled(p: String) {}
        override fun onProviderDisabled(p: String) {}
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        if (!startInForeground()) return
        Thread { app.afterdrive.widget.MonthlySummary.check(this); app.afterdrive.widget.FuelWidget.update(this) }.start()
        // Plugging in the charger or Bluetooth turning on usually means the car just started: retry now.
        val f = IntentFilter().apply {
            addAction(Intent.ACTION_POWER_CONNECTED)
            addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
        }
        registerReceiver(wakeReceiver, f)
        scope.launch { mainLoop() }
        scope.launch {
            while (isActive) {
                if (FuelPrice.needsRefresh()) FuelPrice.fetchAverage()
                delay(60 * 60_000L)
            }
        }
        running = true
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Again on every start: opening the app or granting location lets the service add what it couldn't use before.
        if (!startInForeground()) return START_NOT_STICKY
        if (intent?.getBooleanExtra(EXTRA_FORCE, false) == true) forceNow = true
        poke.trySend(Unit)
        return START_STICKY
    }

    override fun onDestroy() {
        running = false
        try { unregisterReceiver(wakeReceiver) } catch (_: Exception) {}
        recorder.pause()
        stopLocation(); releaseWake()
        scope.cancel()
        super.onDestroy()
    }

    // ------------------------------------------------------------------

    /**
     * Battery-safe connection strategy:
     *  - While the car is off we must NOT keep connecting: every connection keeps the adapter awake.
     *  - So once the engine is off we "park": tell the adapter to sleep (ATLP), disconnect, and for BLE
     *    only listen passively for its advertisement. The adapter only advertises when it wakes up,
     *    which it does by itself when the engine starts (battery voltage rises).
     */
    private suspend fun mainLoop() {
        while (scope.isActive) {
            drainDiag(null)
            val addr = Prefs.deviceAddress
            val bt = bluetoothAdapter(this)
            when {
                addr == null -> {
                    status(ConnStatus.NO_DEVICE, "Choose your adapter in Settings")
                    waitPoke(30_000); continue
                }
                bt == null || !bt.isEnabled -> {
                    status(ConnStatus.BT_OFF, "Bluetooth is off")
                    recorder.checkGrace(System.currentTimeMillis())
                    waitPoke(15_000); continue
                }
            }
            if (parked) {
                // Give the adapter time to fall asleep before listening for it again.
                // Back off if the adapter keeps waking without the engine (e.g. firmware ignores ATLP).
                val quietMs = parkQuietMs()
                val quiet = if (forceNow) 0 else parkedAt + quietMs - System.currentTimeMillis()
                if (forceNow) DebugLog.add("Retry pressed: trying the adapter now")
                if (quiet > 0) {
                    status(ConnStatus.SEARCHING, "Car off — adapter sleeping")
                    waitPoke(quiet); recorder.checkGrace(System.currentTimeMillis()); continue
                }
                status(ConnStatus.SEARCHING, "Car off — waiting for engine start")
                if (forceNow) {
                    // Straight to connecting.
                } else if (Prefs.deviceIsBle) {
                    val seen = BleWatcher.waitForAdvert(this, addr!!, poke,
                        // Listen harder on charge, or for an hour after a stop, so a restart is noticed within seconds.
                        eager = { charging() || System.currentTimeMillis() - lastDriveMs < 60 * 60_000L }) { recorder.checkGrace(System.currentTimeMillis()) }
                    if (!seen) waitPoke(CLASSIC_PARKED_RETRY_MS)
                    else {
                        DebugLog.add("Adapter awake (advertising) — checking engine")
                        // The adapter wakes when the engine starts: get the GPS searching now. Without a SIM the
                        // phone needs 30–60 s for a first fix, so every second counts.
                        startLocation()
                    }
                } else {
                    // Classic Bluetooth can't be watched passively: try rarely.
                    waitPoke(CLASSIC_PARKED_RETRY_MS)
                }
            } else {
                status(ConnStatus.SEARCHING, "Looking for ${Prefs.deviceName ?: addr}")
            }
            // Just saw it wake (or the user pressed Retry): the adapter is definitely there, so a failed
            // first attempt (common BLE "status 133" hiccup) deserves quick retries, not a long sleep.
            val eager = parked || forceNow
            forceNow = false
            var result = SessionEnd.FAILED
            for (attempt in 1..(if (eager) 4 else 1)) {
                if (attempt > 1) { status(ConnStatus.SEARCHING, "Adapter awake — connecting (try $attempt)"); delay(2500) }
                result = connectAndRun(addr!!, logFailure = eager)
                if (result != SessionEnd.FAILED) break
            }
            stopLocation()
            recorder.checkGrace(System.currentTimeMillis())
            when (result) {
                SessionEnd.ENGINE_OFF -> park("engine off")
                // A software error mid-drive: reconnect straight away, never park because of it.
                SessionEnd.CRASHED -> waitPoke(1_000)
                SessionEnd.FAILED -> {
                    // Couldn't connect. If we've failed for a while the adapter is asleep: park.
                    failures++
                    // It was awake moments ago: listen again soon rather than backing off for minutes.
                    if (parked) {
                        wakeFails++
                        parkedAt = System.currentTimeMillis() - parkQuietMs() + (if (wakeFails <= 4) 3_000 else 60_000)
                        continue
                    }
                    else if (failures >= 3) park("adapter not answering")
                    else waitPoke(if (Db.openTrip() != null) 4_000 else 8_000)
                }
            }
        }
    }

    private enum class SessionEnd { ENGINE_OFF, FAILED, CRASHED }
    @Volatile private var forceNow = false
    private fun parkQuietMs() = (PARK_QUIET_MS shl (parkCount - 1).coerceIn(0, 3)).coerceAtMost(5 * 60_000L)

    private suspend fun connectAndRun(addr: String, logFailure: Boolean): SessionEnd {
        val tr = if (Prefs.deviceIsBle) BleTransport(this, addr) else ClassicTransport(this, addr)
        var linked = false
        try {
            tr.connect()
            linked = true
            return session(Elm327(tr))
        } catch (e: Exception) {
            // Failing to connect is normal while the car is off. Anything after connecting is worth logging.
            if (linked) DebugLog.add("Session ended by error: ${e.javaClass.simpleName}: ${e.message} @ ${e.stackTrace.firstOrNull()}")
            else if (logFailure) DebugLog.add("Connect failed: ${e.message}")
            return if (linked && e !is java.io.IOException) SessionEnd.CRASHED else SessionEnd.FAILED
        } finally {
            tr.close()
            recorder.pause()
            releaseWake()
            LiveBus.update { it.copy(rpm = 0.0, speedKmh = 0.0, instMpg = 0.0, coasting = false) }
        }
    }
    @Volatile private var parked = false
    private var parkedAt = 0L
    private var failures = 0
    /** Times in a row the adapter was heard but not reached. */
    private var wakeFails = 0
    @Volatile private var lastDriveMs = 0L
    private fun charging() = getSystemService(android.os.BatteryManager::class.java)?.isCharging == true

    private var parkCount = 0
    private fun pct(v: Double) = String.format(java.util.Locale.UK, "%.0f", v) + "%"
    private var lastBatteryWarn = 0L

    private fun park(why: String) {
        if (!parked) DebugLog.add("Parked ($why): letting the adapter sleep")
        parked = true; parkedAt = System.currentTimeMillis(); failures = 0; parkCount++
    }

    /**
     * Stays connected with the engine off and watches the battery voltage, which jumps when the engine starts.
     * Only asks the car itself once that happens, so its electronics can go to sleep meanwhile.
     */
    private suspend fun waitForEngine(elm: Elm327, ms: Long, restV: Double?): Boolean {
        val until = SystemClock.elapsedRealtime() + ms
        if (!charging()) stopLocation()
        status(ConnStatus.ADAPTER_ONLY, "Engine off, waiting a few minutes for a restart")
        while (SystemClock.elapsedRealtime() < until) {
            drainDiag(elm)
            delay(3000)
            val v = elm.voltage()
            if ((v == null || v >= ENGINE_RUNNING_V || (restV != null && v >= restV + 0.6)) && elm.ecuAwake()) return true
        }
        return false
    }

    private suspend fun waitPoke(ms: Long) { withTimeoutOrNull(ms) { poke.receive() } }

    /** Sends the adapter to low-power sleep. Harmless if the firmware doesn't support it. */
    private fun sleepAdapter(elm: Elm327) {
        try { elm.raw("ATLP", 1500) } catch (_: Exception) {}
    }

    private suspend fun session(elm: Elm327): SessionEnd {
        elm.init()
        DebugLog.add("Adapter connected (${if (Prefs.deviceIsBle) "BLE" else "Classic"})")
        status(ConnStatus.ADAPTER_ONLY, "Adapter connected — checking engine")
        // Adapter awake but is the car on? Give the ECU ~20 s, then look at battery voltage:
        // ~12.6 V = engine off (adapter woke from a door/voltage blip), 13.5+ V = engine running.
        var tries = 0
        while (!elm.ecuAwake()) {
            drainDiag(null)
            tries++
            if (tries >= 3) {
                val v = elm.voltage()
                if (v != null && v < LOW_BATTERY_V && System.currentTimeMillis() - lastBatteryWarn > 12 * 3600_000L) {
                    lastBatteryWarn = System.currentTimeMillis()
                    alert(4, "Car battery looks low", "The adapter reads %.1f V with the engine off. A healthy battery rests around 12.4–12.7 V. If the car is slow to start, get the battery tested.".format(v))
                    DebugLog.add("Low car battery warning: %.1f V".format(v))
                }
                if (v == null || v < ENGINE_RUNNING_V || tries >= 8) {
                    // Reconnected in the middle of a short stop: keep the link until the trip would end anyway.
                    val left = Db.openTrip()?.let { Prefs.graceMinutes * 60_000L - (System.currentTimeMillis() - it.lastActiveMs) } ?: 0L
                    if (left > 0 && waitForEngine(elm, left, v)) break
                    DebugLog.add("No engine (battery ${v ?: "?"} V): sending adapter to sleep")
                    sleepAdapter(elm)
                    return SessionEnd.ENGINE_OFF
                }
            }
            delay(3000)
        }
        parked = false; failures = 0; parkCount = 0; wakeFails = 0
        elm.readSupported()
        Prefs.supportedPids = elm.supported.sorted().joinToString(",") { "%02X".format(it) }
        Prefs.protocol = elm.protocolName()
        val volts = elm.voltage()
        if (volts != null) Prefs.lastVoltage = volts.toFloat()
        val fuelSupported = elm.supported.contains(Pid.FUEL_LEVEL)
        DebugLog.add("ECU awake. Protocol ${Prefs.protocol}. Fuel level PID 2F: ${if (fuelSupported) "SUPPORTED" else "NOT supported"}. MAF: ${elm.supported.contains(Pid.MAF)}. Battery ${volts ?: "?"} V")

        acquireWake(); startLocation()
        status(ConnStatus.LIVE, "Connected")
        LiveBus.update { it.copy(voltage = volts, fuelLevelSupported = fuelSupported) }

        val has = { p: Int -> elm.supported.contains(p) }
        var method = FuelModel.pickMethod(elm.supported)
        fun useMethod(m: FuelMethod) { method = m; Prefs.fuelMethod = m.name; DebugLog.add("Fuel use from: ${m.label}") }
        useMethod(method)
        val fuel = Car.fuel
        val engineL = Prefs.engineLitres.toDouble()
        var zeroRates = 0
        var cycle = 0
        var noRpm = 0
        var last = SystemClock.elapsedRealtime()
        var iat = 25.0
        var coolant: Double? = null
        var fuelStatus: Int? = null
        var fuelPct: Double? = null
        var fuelRaw: Double? = null
        var lambda: Double? = null
        var trimPct = 0.0
        var lastTripId: Long? = null
        val doors = DoorMonitor(this)
        var doorChiming = false
        var lastDoorChime = 0L
        var alternate = false
        var load: Double? = null
        var coldHardSince = 0L
        var lastChime = 0L
        val fuelReadings = ArrayList<Double>()
        // Set again after every stop, so a fill-up is noticed whether or not the adapter stayed connected.
        var watch: FuelWatch? = FuelWatch(Prefs.lastFuelPct.toDouble(), System.currentTimeMillis())
        var engineOffSince = 0L
        var lastNotif = 0L
        // Rolling 3-second window for the instant mpg reading: (elapsed ms, km, raw litres)
        val window = ArrayDeque<Triple<Long, Double, Double>>()
        var sessKm = 0.0
        var sessRaw = 0.0

        while (scope.isActive) {
            drainDiag(elm)
            val rpm = elm.query(Pid.RPM)?.let { Pid.decode(Pid.RPM, it) }
            if (rpm == null) {
                if (++noRpm >= 5) {
                    DebugLog.add("ECU stopped answering (ignition off)")
                    val home = recorder.engineOff(lat, lon)
                    lastDriveMs = System.currentTimeMillis()
                    status(ConnStatus.ADAPTER_ONLY, "Engine off")
                    LiveBus.update { it.copy(rpm = 0.0, speedKmh = 0.0, instMpg = 0.0, coasting = false) }
                    // Stay in case of a quick restart (stall, petrol station), then let it sleep.
                    val offAt = SystemClock.elapsedRealtime()
                    val until = offAt + LINGER_MS
                    var back = false
                    var restRead = false
                    var restV: Double? = null
                    while (SystemClock.elapsedRealtime() < until) {
                        drainDiag(elm)
                        delay(5000)
                        if (elm.ecuAwake()) { back = true; break }
                        // Resting battery voltage ~1 min after switch-off (surface charge mostly gone).
                        if (!restRead && SystemClock.elapsedRealtime() - offAt >= 60_000) {
                            restRead = true
                            val v = elm.voltage()
                            restV = v
                            val id = lastTripId
                            if (v != null && id != null) { Db.setRestVolts(id, v); DebugLog.add("Battery after switch-off: $v V") }
                        }
                    }
                    // Asleep, the adapter can take minutes to notice the engine again and the start of the next leg is lost.
                    // So stay connected until the trip would end anyway, unless it already has.
                    if (!back && !home) back = waitForEngine(elm, (Prefs.graceMinutes * 60_000L).coerceAtMost(MAX_WAIT_MS) - LINGER_MS, restV)
                    if (!back) { sleepAdapter(elm); return SessionEnd.ENGINE_OFF }
                    DebugLog.add("Engine back on after ${(SystemClock.elapsedRealtime() - offAt) / 1000} s")
                    startLocation()
                    fuelReadings.clear(); fuelPct = null; window.clear()
                    watch = FuelWatch(Prefs.lastFuelPct.toDouble(), System.currentTimeMillis())
                    status(ConnStatus.LIVE, "Connected")
                    noRpm = 0; last = SystemClock.elapsedRealtime()
                    continue
                }
                delay(300); continue
            }
            noRpm = 0
            val speed = elm.query(Pid.SPEED)?.let { Pid.decode(Pid.SPEED, it) } ?: 0.0
            var rate = if (method == FuelMethod.FUEL_RATE) elm.query(Pid.FUEL_RATE)?.let { Pid.decode(Pid.FUEL_RATE, it) } else null
            // Some cars list fuel rate as supported but never fill it in. A running engine at a standstill always burns
            // something, so a run of zeros there means it can't be trusted: use the next best method.
            if (method == FuelMethod.FUEL_RATE && speed < 2 && rpm > 500) {
                if ((rate ?: 0.0) < 0.05) zeroRates++ else zeroRates = 0
                if (zeroRates >= 8) { useMethod(FuelModel.pickMethod(elm.supported - Pid.FUEL_RATE)); rate = null }
            }
            val maf = if (method == FuelMethod.MAF) elm.query(Pid.MAF)?.let { Pid.decode(Pid.MAF, it) } else null
            // With a MAF, pressure is only needed to spot the fuel cut on cars that don't report lambda.
            val map = if (has(Pid.MAP) && (method == FuelMethod.SPEED_DENSITY || (method == FuelMethod.MAF && !has(Pid.LAMBDA))))
                elm.query(Pid.MAP)?.let { Pid.decode(Pid.MAP, it) } else null
            if (has(Pid.FUEL_STATUS) && cycle % 2 == 0)
                fuelStatus = elm.query(Pid.FUEL_STATUS)?.let { Pid.decode(Pid.FUEL_STATUS, it)?.toInt() }
            if (has(Pid.LAMBDA)) lambda = elm.query(Pid.LAMBDA)?.let { Pid.decode(Pid.LAMBDA, it) }
            if (cycle % 5 == 2 && (has(Pid.STFT) || has(Pid.LTFT))) {
                val st = if (has(Pid.STFT)) elm.query(Pid.STFT)?.let { Pid.decode(Pid.STFT, it) } ?: 0.0 else 0.0
                val lt = if (has(Pid.LTFT)) elm.query(Pid.LTFT)?.let { Pid.decode(Pid.LTFT, it) } ?: 0.0 else 0.0
                trimPct = st + lt
            }
            if (has(Pid.LOAD) && (fuel.isDiesel || method == FuelMethod.LOAD || cycle % 3 == 1 || (coolant ?: 0.0) < WARM_C))
                load = elm.query(Pid.LOAD)?.let { Pid.decode(Pid.LOAD, it) }
            if (cycle % 5 == 0) {
                elm.query(Pid.IAT)?.let { Pid.decode(Pid.IAT, it) }?.let { iat = it }
                elm.query(Pid.COOLANT)?.let { Pid.decode(Pid.COOLANT, it) }?.let { coolant = it }
            }
            // Battery: charging voltage while running, every ~20 polls (one ATRV is cheap).
            var voltsNow = 0.0
            if (cycle % 20 == 10) elm.voltage()?.let { voltsNow = it }
            if (fuelSupported && (cycle % (if (watch != null) 4 else 15) == 0 || fuelReadings.size < 3)) {
                elm.query(Pid.FUEL_LEVEL)?.let { Pid.decode(Pid.FUEL_LEVEL, it) }?.let { v ->
                    fuelRaw = v
                    fuelReadings += v
                    if (fuelReadings.size > 5) fuelReadings.removeAt(0)
                    fuelPct = fuelReadings.sorted()[fuelReadings.size / 2]
                }
            }

            val nowEl = SystemClock.elapsedRealtime()
            val dt = ((nowEl - last) / 1000.0).coerceIn(0.0, 5.0)
            last = nowEl
            val now = System.currentTimeMillis()

            // Trims only apply in closed loop (status 2); in open loop lambda covers enrichment.
            val reading = Reading(rpm, speed, iat, map, maf, rate, load, lambda, fuelStatus, if (fuelStatus == 2) trimPct else 0.0)
            val rawLps = FuelModel.fuelLps(reading, engineL, fuel)
            val coasting = FuelModel.isFuelCut(reading, fuel)
            sessKm += speed * dt / 3600.0
            sessRaw += rawLps * dt
            window.addLast(Triple(nowEl, sessKm, sessRaw))
            while (window.size > 1 && nowEl - window.first().first > 3000) window.removeFirst()
            val w0 = window.first()
            val inst = FuelModel.instantMpg(sessKm - w0.second, (sessRaw - w0.third) * Prefs.fuelFactor, speed)

            // --- Trip handling ---
            if (rpm > 300) {
                engineOffSince = 0
                if (recorder.trip == null) recorder.ensureTrip(now, volts, fuelPct)
            } else {
                if (engineOffSince == 0L) engineOffSince = now
                // Ignition on but engine off for a while: stop the clock, the grace period starts.
                if (now - engineOffSince > 30_000 && recorder.trip != null) recorder.engineOff(lat, lon)
                recorder.checkGrace(now)
            }
            recorder.add(now, dt, speed, rpm, coolant, rawLps, inst, lat, lon, fuelPct, map ?: 0.0, fuelStatus, lambda, load, coasting,
                iat, maf, if (fuelStatus == 2) trimPct else 0.0, voltsNow)
            recorder.trip?.let { lastTripId = it.id }
            // --- Refuel detection: fuel level jumped while the engine was off. After the trip handling, so there is a trip to split. ---
            watch?.let { w ->
                val r = w.check(now, fuelReadings)
                if (r == FuelWatch.Result.WAIT) return@let
                watch = null
                val filled = r == FuelWatch.Result.FILLED
                DebugLog.add("Fuel level: ${if (w.before >= 0) pct(w.before) else "unknown"} before the stop, now ${pct(fuelPct ?: 0.0)}" + if (filled) ". Filled up" else "")
                if (filled) onRefuelDetected(w.startMs)
            }
            if (watch == null && fuelPct != null) {
                Prefs.lastFuelPct = fuelPct!!.toFloat(); Prefs.lastFuelPctTime = now
            }
            DebugRecorder.log("CYCLE", "rpm=$rpm speed=$speed map=$map maf=$maf rate=$rate iat=$iat coolant=$coolant fuelStatus=$fuelStatus " +
                "lambda=$lambda trim=$trimPct load=$load fuelRaw=$fuelRaw fuelPct=$fuelPct rawLps=$rawLps inst=$inst coasting=$coasting " +
                "dt=$dt lat=$lat lon=$lon gpsAcc=$gpsAcc trip=${recorder.trip?.id} tripKm=${recorder.trip?.distKm} tripRaw=${recorder.trip?.rawFuelL}")

            // --- Door / boot open while moving: soft repeating chime (different keys) until shut ---
            if (doors.configured) {
                val mph = speed * 0.621371
                if (speed > 3 && cycle % 4 == 3) doors.poll(elm)
                val open = speed > 3 && (doors.doorOpen || doors.bootOpen)
                // Starts above 8 mph, keeps going until shut or below 5 mph.
                doorChiming = open && (mph >= 8 || (doorChiming && mph >= 5))
                if (doorChiming && now - lastDoorChime >= 2500) {
                    lastDoorChime = now
                    alternate = !alternate
                    val s = when {
                        doors.doorOpen && doors.bootOpen -> if (alternate) Chime.Sound.DOOR else Chime.Sound.BOOT
                        doors.doorOpen -> Chime.Sound.DOOR
                        else -> Chime.Sound.BOOT
                    }
                    Chime.play(this, s)
                    DebugLog.add("${if (s == Chime.Sound.DOOR) "Door" else "Boot"} open at %.0f mph".format(mph))
                }
            }

            // --- Cold engine: one loud chime if revving hard before it's warm ---
            val cc = coolant
            val pushing = cc != null && cc < WARM_C && (rpm > TripStats.COLD_RPM || ((load ?: 0.0) > 85 && speed > 5))
            if (pushing) {
                if (coldHardSince == 0L) coldHardSince = now
                if (now - coldHardSince >= 1500 && now - lastChime > CHIME_COOLDOWN_MS) {
                    lastChime = now
                    Chime.play(this)
                    DebugLog.add("Cold-engine chime: %.0f rpm at %.0f°C".format(rpm, cc))
                }
            } else coldHardSince = 0L

            // --- Warnings ---
            val c = coolant
            if (c != null) {
                if (c >= HOT_C && !overheatWarned) {
                    overheatWarned = true
                    alert(2, "Engine running hot", "Coolant at ${c.toInt()}°C. Pull over when safe and let it cool. Don't open the coolant cap while hot.")
                    DebugLog.add("Overheat warning at ${c.toInt()}°C")
                } else if (c < HOT_C - 10) overheatWarned = false
            }
            fuelPct?.let { p ->
                if (p <= 12 && !lowFuelWarned) {
                    lowFuelWarned = true
                    alert(3, "Fuel low", "About %.0f%% left. Time to fill up.".format(p))
                } else if (p > 20) lowFuelWarned = false
            }

            val t = recorder.trip
            LiveBus.update {
                it.copy(
                    status = ConnStatus.LIVE, message = "Connected",
                    rpm = rpm, speedKmh = speed, coolant = coolant, instMpg = inst, coasting = coasting && speed >= 10,
                    tripAvgMpg = recorder.avgMpg(), tripMiles = t?.miles ?: 0.0,
                    tripStartMs = t?.startMs ?: 0L, fuelPct = fuelPct, fuelPctRaw = fuelRaw, tripId = t?.id,
                    fuelLevelSupported = fuelSupported,
                )
            }
            if (now - lastNotif > 5000) {
                lastNotif = now
                val cold = c != null && c < WARM_C
                notifyStatus(when {
                    t != null -> "Recording — %.1f mi, %.1f mpg%s".format(t.miles, recorder.avgMpg(), if (cold) " · engine cold" else "")
                    else -> "Connected — engine off"
                })
            }
            cycle++
        }
        return SessionEnd.FAILED
    }

    private fun onRefuelDetected(restartMs: Long) {
        val (raw, km) = recorder.splitAtFillUp(restartMs)
        val last = Db.lastRefuel()
        if (last != null && System.currentTimeMillis() - last.t < TripRecorder.SAME_FILL_MS) {
            DebugLog.add("Fill-up already logged, not adding another")
            return
        }
        Db.addRefuel(pending = true, t = restartMs - 1000, rawAfter = raw, kmAfter = km)
        alert(1, "Filled up?", "Tap to save the receipt: litres, cost and miles. It makes mpg and trip costs accurate.", openRefuel = true)
    }

    private suspend fun drainDiag(elm: Elm327?) {
        while (true) {
            val r = diag.tryReceive().getOrNull() ?: return
            if (elm == null) { r.result.complete(Result.failure(Exception("Car not connected — start the engine first."))); continue }
            r.result.complete(runCatching {
                when (r) {
                    is DiagRequest.ReadCodes -> elm.readDtcs()
                    is DiagRequest.ClearCodes -> if (elm.clearDtcs()) emptyList() else throw Exception("Car refused to clear codes")
                    is DiagRequest.DoorStep -> {
                        if (!elm.ecuAwake()) throw Exception("Turn the ignition on (the engine can stay off) and try again.")
                        DoorFinder.runStep(this, elm); emptyList()
                    }
                }
            })
        }
    }

    // ------------------------------------------------------------------ helpers

    private fun status(s: ConnStatus, msg: String) {
        DebugRecorder.log("STATUS", "$s $msg")
        LiveBus.update { it.copy(status = s, message = msg) }
        notifyStatus(msg)
    }

    private fun buildNotif(text: String): Notification {
        val pi = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return NotificationCompat.Builder(this, App.CH_SERVICE)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle("Afterdrive")
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(pi)
            .build()
    }

    @SuppressLint("MissingPermission")
    private fun notifyStatus(text: String) {
        if (text == lastNotifText) return
        lastNotifText = text
        try { NotificationManagerCompat.from(this).notify(NOTIF_ID, buildNotif(text)) } catch (_: Exception) {}
    }

    @SuppressLint("MissingPermission")
    private fun alert(id: Int, title: String, text: String, openRefuel: Boolean = false) {
        val i = Intent(this, MainActivity::class.java).apply { if (openRefuel) putExtra(MainActivity.EXTRA_REFUEL, true) }
        val pi = PendingIntent.getActivity(this, id, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = NotificationCompat.Builder(this, App.CH_ALERTS)
            .setSmallIcon(R.drawable.ic_stat).setContentTitle(title).setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setAutoCancel(true).setContentIntent(pi).build()
        try { NotificationManagerCompat.from(this).notify(100 + id, n) } catch (_: Exception) {}
    }

    /**
     * Android 14+ refuses the location type when the service starts in the background (after a restart) without
     * "Allow all the time". Falls back to logging without GPS rather than not logging at all.
     */
    private fun startInForeground(): Boolean {
        val notif = buildNotif(lastNotifText.ifEmpty { "Starting…" })
        val types = if (Build.VERSION.SDK_INT < 29) listOf(0) else {
            val base = ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
            if (granted(Manifest.permission.ACCESS_FINE_LOCATION)) listOf(base or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION, base) else listOf(base)
        }
        for (t in types) try { ServiceCompat.startForeground(this, NOTIF_ID, notif, t); return true } catch (_: Exception) {}
        stopSelf()
        return false
    }

    private fun granted(p: String) = ContextCompat.checkSelfPermission(this, p) == PackageManager.PERMISSION_GRANTED

    @SuppressLint("MissingPermission")
    private fun startLocation() {
        if (!granted(Manifest.permission.ACCESS_FINE_LOCATION)) return
        val lm = getSystemService(LocationManager::class.java) ?: return
        if (locOn) return
        try {
            lat = 0.0; lon = 0.0; lastFixMs = 0L  // wait for a fresh, accurate fix
            locOn = true
            lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 0f, locListener, Looper.getMainLooper())
        } catch (_: Exception) {}
    }

    @Volatile private var locOn = false
    private fun stopLocation() {
        locOn = false
        try { getSystemService(LocationManager::class.java)?.removeUpdates(locListener) } catch (_: Exception) {}
    }

    private fun acquireWake() {
        if (wakeLock?.isHeld == true) return
        wakeLock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Afterdrive:drive").apply { acquire(4 * 60 * 60_000L) }
    }

    private fun releaseWake() {
        try { if (wakeLock?.isHeld == true) wakeLock?.release() } catch (_: Exception) {}
        wakeLock = null
    }

    private var overheatWarned = false
    private var lowFuelWarned = false

    companion object {
        const val NOTIF_ID = 1
        /** Shared with the screens, so a trip can be saved or a fill-up logged at any time. */
        val recorder = TripRecorder()
        const val HOT_C = 110.0
        const val WARM_C = 75.0
        const val CHIME_COOLDOWN_MS = 3 * 60_000L
        /** Some adapters read up to a volt low, so this is well under a normal 14 V charge. */
        const val ENGINE_RUNNING_V = 12.9
        const val LOW_BATTERY_V = 12.0
        const val LINGER_MS = 2 * 60_000L
        const val MAX_WAIT_MS = 15 * 60_000L
        const val PARK_QUIET_MS = 90_000L
        const val CLASSIC_PARKED_RETRY_MS = 60_000L
        @Volatile var running = false
        val diag = Channel<DiagRequest>(Channel.UNLIMITED)

        const val EXTRA_FORCE = "force"
        /** Does nothing until the first-run setup is finished: no Bluetooth or location before that. */
        fun start(ctx: Context, force: Boolean = false) {
            if (!Prefs.setupDone) return
            // Android 12+: the service may not run until "nearby devices" is allowed.
            if (Build.VERSION.SDK_INT >= 31 &&
                ContextCompat.checkSelfPermission(ctx, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) return
            ContextCompat.startForegroundService(ctx, Intent(ctx, ObdService::class.java).putExtra(EXTRA_FORCE, force))
        }
    }
}
