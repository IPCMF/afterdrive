package app.afterdrive.service

import app.afterdrive.data.Db
import app.afterdrive.data.DebugLog
import app.afterdrive.data.Places
import app.afterdrive.data.Prefs
import app.afterdrive.data.Sample
import app.afterdrive.data.Trip
import app.afterdrive.data.TripStats
import app.afterdrive.data.Units

/**
 * Owns the current trip. A trip continues across short stops (engine off, adapter asleep)
 * as long as the car comes back within the grace period.
 */
class TripRecorder {
    var trip: Trip? = null
        private set
    private var tripId: Long = 0
    private var lastSampleWrite = 0L
    private var lastTripWrite = 0L

    private val graceMs get() = Prefs.graceMinutes * 60_000L

    /** Engine is running: resume the open trip if it's recent, otherwise start a new one. */
    @Synchronized
    fun ensureTrip(now: Long, voltage: Double?, fuelPct: Double?): Trip {
        trip?.let { return it }
        val open = Db.openTrip()
        if (open != null && now - open.lastActiveMs <= graceMs) {
            trip = open; tripId = open.id
            return open
        }
        if (open != null) finalize(open)
        val t = Trip(
            startMs = now, endMs = now, lastActiveMs = now,
            pricePpl = Prefs.effectivePricePpl.toDouble(),
            voltage = voltage ?: 0.0, fuelPctStart = fuelPct ?: -1.0,
        )
        tripId = Db.insertTrip(t)
        trip = t.copy(id = tripId)
        return trip!!
    }

    /** Adds one polling step's worth of driving. */
    @Synchronized
    fun add(now: Long, dtSec: Double, speedKmh: Double, rpm: Double, coolant: Double?,
            rawLps: Double, instMpg: Double, lat: Double, lon: Double, fuelPct: Double?,
            mapKpa: Double = 0.0, fuelStatus: Int? = null, lambda: Double? = null, load: Double? = null, coasting: Boolean = false,
            iatC: Double = 0.0, mafGs: Double? = null, trimPct: Double = 0.0, volts: Double = 0.0) {
        val t = trip ?: return
        val dKm = speedKmh * dtSec / 3600.0
        val dFuel = rawLps * dtSec
        t.distKm += dKm
        t.rawFuelL += dFuel
        Prefs.totalKm = Prefs.totalKm + dKm
        Prefs.totalRawFuelL = Prefs.totalRawFuelL + dFuel
        if (speedKmh < 2 && rpm > 300) t.idleSec += dtSec else if (rpm > 300) t.driveSec += dtSec
        if (coolant != null) t.maxCoolant = maxOf(t.maxCoolant, coolant)
        t.maxRpm = maxOf(t.maxRpm, rpm)
        if (fuelPct != null) t.fuelPctEnd = fuelPct
        if (rpm > 300) t.lastActiveMs = now
        t.endMs = now

        if (now - lastSampleWrite >= 1000) {
            lastSampleWrite = now
            Db.insertSample(tripId, Sample(now, lat, lon, speedKmh, rpm, coolant ?: -100.0, t.rawFuelL, t.distKm, instMpg,
                mapKpa, fuelStatus ?: -1, lambda ?: 0.0, load ?: 0.0, coasting, iatC, mafGs ?: -1.0, trimPct, rawLps, volts))
        }
        if (now - lastTripWrite >= 10_000) {
            lastTripWrite = now
            Db.updateTrip(tripId, t)
        }
    }

    fun avgMpg(): Double = trip?.let { Units.mpg(it.distKm, it.rawFuelL * Prefs.fuelFactor) } ?: 0.0

    /** Connection to the car lost — keep the trip open, just save it. */
    @Synchronized
    fun pause() {
        trip?.let { Db.updateTrip(tripId, it) }
        trip = null
    }

    /** Called periodically while disconnected: closes the open trip once the grace period passes. */
    @Synchronized
    fun checkGrace(now: Long) {
        if (trip != null) return
        val open = Db.openTrip() ?: return
        if (now - open.lastActiveMs > graceMs) finalize(open)
    }

    /** The user tapped Save: finish the trip now, even a short one. False if there was nothing worth keeping. */
    @Synchronized
    fun saveNow(): Boolean = end(minMiles = 0.05f)

    private fun end(minMiles: Float = Prefs.minTripMiles): Boolean {
        val t = trip ?: Db.openTrip() ?: return false
        trip = null
        return finalize(t, minMiles)
    }

    /** Engine switched off. At one of the user's places the trip ends here; anywhere else the grace period starts. */
    @Synchronized
    fun engineOff(lat: Double, lon: Double): Boolean {
        pause()
        val place = Places.at(lat, lon) ?: return false
        if (Db.openTrip() == null) return true
        end()
        DebugLog.add("Trip ended: engine off at ${place.name}")
        return true
    }

    /**
     * The tank was filled just before the engine restarted at [restartMs]: the trip ends at the pump and the driving
     * since is a new one. Returns the fuel and distance recorded since the restart.
     */
    @Synchronized
    fun splitAtFillUp(restartMs: Long): Pair<Double, Double> {
        val live = trip
        val t = live ?: Db.openTrip() ?: return 0.0 to 0.0
        if (t.startMs >= restartMs) return t.rawFuelL to t.distKm
        Db.updateTrip(t.id, t)
        val newId = Db.splitTrip(t.id, restartMs)
        if (newId == null) { end(); return 0.0 to 0.0 }
        Db.trip(t.id)?.let { finalize(it) }
        val tail = Db.trip(newId)!!
        if (live != null) { trip = tail; tripId = newId }
        DebugLog.add("Fill-up: trip ended at the pump, new one started")
        return tail.rawFuelL to tail.distKm
    }

    /**
     * "I just filled up" was tapped. With the engine off this is the pump. With it running, the fill-up was at the
     * last stop of a minute and a half or more, if there was one in the past 45 minutes.
     */
    @Synchronized
    fun logFillUp(now: Long): Long {
        val recent = Db.lastRefuel()?.takeIf { now - it.t < SAME_FILL_MS }
        if (recent != null) { Db.reopenRefuel(recent.id); return recent.id }
        val t = trip ?: run { end(); return Db.addRefuel(pending = true, t = now) }
        Db.updateTrip(t.id, t)
        val s = Db.samples(t.id)
        val i = (s.size - 1 downTo 1).firstOrNull { s[it].t - s[it - 1].t >= 90_000 }?.takeIf { now - s[it].t < SAME_FILL_MS }
        if (i == null) { end(); return Db.addRefuel(pending = true, t = now) }
        val (raw, km) = splitAtFillUp(s[i].t)
        return Db.addRefuel(pending = true, t = s[i].t - 1000, rawAfter = raw, kmAfter = km)
    }

    private fun finalize(t: Trip, minMiles: Float = Prefs.minTripMiles): Boolean {
        if (t.miles < minMiles) { Db.deleteTrip(t.id); return false }
        bridgeFromPrevious(t, addMissing = true)
        val s = Db.samples(t.id)
        val (best, worst) = TripStats.bestWorstMpg(s, Prefs.fuelFactor)
        t.bestMpg = best; t.worstMpg = worst
        applyScore(t, s)
        t.preview = TripStats.preview(s)
        t.endMs = t.lastActiveMs
        t.open = false
        Db.updateTrip(t.id, t)
        Thread { runCatching { app.afterdrive.data.Car.learnGears() } }.start()
        app.afterdrive.widget.FuelWidget.update(Db.appCtx)
        app.afterdrive.widget.MonthlySummary.check(Db.appCtx)
        return true
    }

    companion object {
        /** A fill-up noticed within this long of a logged one is the same fill-up. */
        const val SAME_FILL_MS = 45 * 60_000L

        /** Splits finished trips that ran on through a fill-up, so older ones match how it works now. */
        fun splitOldFillUps(): Int = Db.tripsAcrossFillUps().count { (id, at) ->
            val newId = Db.splitTrip(id, at) ?: return@count false
            recalculate(id); recalculate(newId); true
        }

        /** Re-runs every per-trip statistic from the stored samples with the current rules and calibration. */
        fun recalculate(id: Long): Boolean {
            val t = Db.trip(id) ?: return false
            if (t.open) return false
            bridgeFromPrevious(t, addMissing = false)
            val s = Db.samples(id)
            val (best, worst) = TripStats.bestWorstMpg(s, Prefs.fuelFactor)
            t.bestMpg = best; t.worstMpg = worst
            applyScore(t, s)
            if (s.isNotEmpty()) t.preview = TripStats.preview(s)
            Db.updateTrip(id, t)
            return true
        }

        /**
         * Closes the gap on the map between where the car was parked and where this trip's GPS first
         * locked on. The car can't move while parked, so the trip really started at the previous trip's
         * last position. Samples recorded before the first fix are placed along the straight line from
         * there to the first fix, in proportion to the distance the car reported.
         * With [addMissing], distance driven before the adapter connected (car already moving) is
         * estimated from that gap and added at the trip's own fuel rate.
         */
        fun bridgeFromPrevious(t: Trip, addMissing: Boolean) {
            val prev = Db.tripBefore(t.startMs) ?: return
            if (t.startMs - prev.endMs > 24 * 3600_000L) return
            val parked = Db.samples(prev.id).lastOrNull { it.lat != 0.0 } ?: return
            val s = Db.samples(t.id)
            val k = s.indexOfFirst { it.lat != 0.0 }
            if (k < 0) return
            val fix = s[k]
            val gapM = metres(parked.lat, parked.lon, fix.lat, fix.lon)
            if (gapM < 40 || gapM > 3000) return          // already joined up, or the car was moved / bad fix
            val first = s.first()
            if (k > 0) {
                val span = fix.distKm.takeIf { it > 0.005 }
                Db.setSamplePositions(t.id, (0 until k).map { i ->
                    val f = span?.let { (s[i].distKm / it).coerceIn(0.0, 1.0) } ?: (i.toDouble() / k)
                    Triple(s[i].t, parked.lat + (fix.lat - parked.lat) * f, parked.lon + (fix.lon - parked.lon) * f)
                })
            }
            // A sample at the parked spot so the line starts where the car was.
            // (When the first sample was itself placed at the parked spot above, it already starts there.)
            if (k == 0 || first.speedKmh > 5 || first.distKm > 0.03) {
                Db.insertSample(t.id, first.copy(t = first.t - 1000, lat = parked.lat, lon = parked.lon, distKm = 0.0, rawFuelL = 0.0, speedKmh = 0.0, instMpg = 0.0))
            }
            if (addMissing && first.speedKmh > 5) {
                // Already rolling when the adapter connected: the road distance to the first fix is roughly
                // 1.25× the straight line; whatever the car didn't report is the missing start.
                val missingKm = (gapM * 1.25 / 1000.0 - fix.distKm).coerceIn(0.0, 2.0)
                if (missingKm > 0.05 && t.distKm > 0.1) {
                    val l = t.rawFuelL / t.distKm * missingKm
                    t.distKm += missingKm; t.rawFuelL += l
                    Prefs.totalKm = Prefs.totalKm + missingKm; Prefs.totalRawFuelL = Prefs.totalRawFuelL + l
                    DebugLog.add("Trip start bridged: added %.2f mi driven before the adapter connected".format(missingKm * Units.MI_PER_KM))
                }
            }
        }

        private fun metres(la1: Double, lo1: Double, la2: Double, lo2: Double): Double {
            val k = Math.cos(Math.toRadians(la1))
            val dy = (la1 - la2) * 111_320.0; val dx = (lo1 - lo2) * 111_320.0 * k
            return Math.sqrt(dx * dx + dy * dy)
        }

        fun applyScore(t: Trip, s: List<Sample>) {
            val sc = TripStats.score(t, s, Prefs.fuelFactor)
            t.score = sc.total; t.coastShare = sc.coastShare; t.highRpmShare = sc.highRpmShare; t.coldHardSec = sc.coldHardSec
        }
    }
}
