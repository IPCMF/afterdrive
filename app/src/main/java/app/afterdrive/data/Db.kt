package app.afterdrive.data

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import kotlinx.coroutines.flow.MutableStateFlow

data class Trip(
    val id: Long = 0,
    val startMs: Long,
    var endMs: Long,
    var lastActiveMs: Long,
    var distKm: Double = 0.0,
    var rawFuelL: Double = 0.0,
    var maxCoolant: Double = -100.0,
    var maxRpm: Double = 0.0,
    var idleSec: Double = 0.0,
    var driveSec: Double = 0.0,
    val pricePpl: Double,
    var voltage: Double = 0.0,
    var bestMpg: Double = 0.0,
    var worstMpg: Double = 0.0,
    var harshAccel: Int = 0,
    var harshBrake: Int = 0,
    var fuelPctStart: Double = -1.0,
    var fuelPctEnd: Double = -1.0,
    var open: Boolean = true,
    var preview: String? = null,
    var score: Double = -1.0,
    var coastShare: Double = 0.0,
    var highRpmShare: Double = 0.0,
    var coldHardSec: Double = 0.0,
) {
    val miles get() = distKm * Units.MI_PER_KM
    fun litres(factor: Float = Prefs.fuelFactor) = rawFuelL * factor
    fun avgMpg(factor: Float = Prefs.fuelFactor) = Units.mpg(distKm, litres(factor))
    fun costPounds(factor: Float = Prefs.fuelFactor) = litres(factor) * pricePpl / 100.0
    val durationMs get() = (endMs - startMs).coerceAtLeast(0)
}

data class Sample(
    val t: Long,
    val lat: Double,
    val lon: Double,
    val speedKmh: Double,
    val rpm: Double,
    val coolant: Double,
    val rawFuelL: Double,
    val distKm: Double,
    val instMpg: Double,
    val mapKpa: Double = 0.0,
    val fuelStatus: Int = -1,
    val lambda: Double = 0.0,
    val load: Double = 0.0,
    val coasting: Boolean = false,
    val iatC: Double = 0.0,
    val mafGs: Double = -1.0,
    val trimPct: Double = 0.0,
    val rawLps: Double = -1.0,
    /** Battery voltage at the adapter, 0 when not read for this sample. */
    val volts: Double = 0.0,
)

data class Refuel(
    val id: Long,
    val t: Long,
    val litres: Double?,
    val pricePpl: Double?,
    val full: Boolean,
    val totalRawAt: Double,
    val totalKmAt: Double,
    val rawSince: Double?,
    val pending: Boolean,
    val baseline: Boolean,
    /** Miles on the car's own trip computer for this tank, if entered. */
    val dashMiles: Double? = null,
)

object Units {
    const val MI_PER_KM = 0.621371
    const val L_PER_UK_GAL = 4.54609
    fun mpg(km: Double, litres: Double): Double =
        if (litres <= 0.0001) 0.0 else (km * MI_PER_KM) / (litres / L_PER_UK_GAL)
}

object Db {
    private lateinit var helper: Helper
    private val db get() = helper.writableDatabase

    /** Bumped whenever stored data changes so the UI can reload. */
    val version = MutableStateFlow(0L)
    fun changed() { version.value = version.value + 1 }

    lateinit var appCtx: Context
        private set
    fun init(ctx: Context) { appCtx = ctx.applicationContext; helper = Helper(appCtx) }

    /**
     * Replaces every trip, sample and fill-up with the contents of a Afterdrive backup file.
     * The current data is saved next to it first (afterdrive-before-restore-*.db), so this can be undone.
     */
    @Synchronized
    fun restoreFrom(src: java.io.File, safetyCopy: java.io.File) {
        // Check it really is an Afterdrive database before touching anything.
        SQLiteDatabase.openDatabase(src.path, null, SQLiteDatabase.OPEN_READONLY).use { d ->
            d.rawQuery("SELECT COUNT(*) FROM trips", null).use { it.moveToFirst() }
        }
        backupTo(safetyCopy)
        val path = java.io.File(db.path)
        helper.close()
        src.copyTo(path, overwrite = true)
        java.io.File(path.path + "-wal").delete(); java.io.File(path.path + "-shm").delete()
        java.io.File(path.path + "-journal").delete()
        helper = Helper(appCtx)
        // Running totals live outside the database: rebuild them from the restored trips.
        val all = totalsSince(0)
        Prefs.totalKm = all.km; Prefs.totalRawFuelL = all.rawFuel
        recomputeFactor()
        changed()
    }

    private class Helper(ctx: Context) : SQLiteOpenHelper(ctx, "afterdrive.db", null, 5) {
        override fun onCreate(db: SQLiteDatabase) {
            db.execSQL(
                """CREATE TABLE trips(id INTEGER PRIMARY KEY AUTOINCREMENT, start_ms INTEGER, end_ms INTEGER,
                last_active_ms INTEGER, dist_km REAL, raw_fuel_l REAL, max_coolant REAL, max_rpm REAL,
                idle_s REAL, drive_s REAL, price_ppl REAL, voltage REAL, best_mpg REAL, worst_mpg REAL,
                harsh_accel INTEGER, harsh_brake INTEGER, fuel_pct_start REAL, fuel_pct_end REAL,
                open INTEGER, preview TEXT, score REAL DEFAULT -1, coast_share REAL DEFAULT 0,
                high_rpm_share REAL DEFAULT 0, cold_hard_s REAL DEFAULT 0, rest_volts REAL DEFAULT 0)"""
            )
            db.execSQL(
                """CREATE TABLE samples(trip_id INTEGER, t INTEGER, lat REAL, lon REAL, speed REAL, rpm REAL,
                coolant REAL, raw_fuel REAL, dist_km REAL, inst_mpg REAL, map REAL DEFAULT 0,
                fuel_status INTEGER DEFAULT -1, lambda REAL DEFAULT 0, load REAL DEFAULT 0, coasting INTEGER DEFAULT 0,
                iat REAL DEFAULT 0, maf REAL DEFAULT -1, trim REAL DEFAULT 0, raw_lps REAL DEFAULT -1, volts REAL DEFAULT 0)"""
            )
            db.execSQL("CREATE INDEX samples_trip ON samples(trip_id, t)")
            db.execSQL(
                """CREATE TABLE refuels(id INTEGER PRIMARY KEY AUTOINCREMENT, t INTEGER, litres REAL,
                price_ppl REAL, full INTEGER, total_raw_at REAL, total_km_at REAL, raw_since REAL,
                pending INTEGER, baseline INTEGER, dash_miles REAL)"""
            )
        }

        override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
            if (oldVersion < 2) {
                for (c in listOf("score REAL DEFAULT -1", "coast_share REAL DEFAULT 0", "high_rpm_share REAL DEFAULT 0", "cold_hard_s REAL DEFAULT 0"))
                    db.execSQL("ALTER TABLE trips ADD COLUMN $c")
                for (c in listOf("map REAL DEFAULT 0", "fuel_status INTEGER DEFAULT -1", "lambda REAL DEFAULT 0", "load REAL DEFAULT 0", "coasting INTEGER DEFAULT 0"))
                    db.execSQL("ALTER TABLE samples ADD COLUMN $c")
            }
            if (oldVersion < 3) {
                for (c in listOf("iat REAL DEFAULT 0", "maf REAL DEFAULT -1", "trim REAL DEFAULT 0", "raw_lps REAL DEFAULT -1"))
                    db.execSQL("ALTER TABLE samples ADD COLUMN $c")
            }
            if (oldVersion < 4) {
                db.execSQL("ALTER TABLE samples ADD COLUMN volts REAL DEFAULT 0")
                db.execSQL("ALTER TABLE trips ADD COLUMN rest_volts REAL DEFAULT 0")
            }
            if (oldVersion < 5) db.execSQL("ALTER TABLE refuels ADD COLUMN dash_miles REAL")
        }
    }

    // ---------------- Trips ----------------

    private fun Trip.values() = ContentValues().apply {
        put("start_ms", startMs); put("end_ms", endMs); put("last_active_ms", lastActiveMs)
        put("dist_km", distKm); put("raw_fuel_l", rawFuelL); put("max_coolant", maxCoolant)
        put("max_rpm", maxRpm); put("idle_s", idleSec); put("drive_s", driveSec)
        put("price_ppl", pricePpl); put("voltage", voltage); put("best_mpg", bestMpg)
        put("worst_mpg", worstMpg); put("harsh_accel", harshAccel); put("harsh_brake", harshBrake)
        put("fuel_pct_start", fuelPctStart); put("fuel_pct_end", fuelPctEnd)
        put("open", if (open) 1 else 0); put("preview", preview)
        put("score", score); put("coast_share", coastShare); put("high_rpm_share", highRpmShare); put("cold_hard_s", coldHardSec)
    }

    private fun Cursor.trip() = Trip(
        id = getLong(0), startMs = getLong(1), endMs = getLong(2), lastActiveMs = getLong(3),
        distKm = getDouble(4), rawFuelL = getDouble(5), maxCoolant = getDouble(6), maxRpm = getDouble(7),
        idleSec = getDouble(8), driveSec = getDouble(9), pricePpl = getDouble(10), voltage = getDouble(11),
        bestMpg = getDouble(12), worstMpg = getDouble(13), harshAccel = getInt(14), harshBrake = getInt(15),
        fuelPctStart = getDouble(16), fuelPctEnd = getDouble(17), open = getInt(18) == 1,
        preview = if (isNull(19)) null else getString(19),
        score = getDouble(20), coastShare = getDouble(21), highRpmShare = getDouble(22), coldHardSec = getDouble(23),
    )

    private const val TRIP_COLS = """id, start_ms, end_ms, last_active_ms, dist_km, raw_fuel_l, max_coolant,
        max_rpm, idle_s, drive_s, price_ppl, voltage, best_mpg, worst_mpg, harsh_accel, harsh_brake,
        fuel_pct_start, fuel_pct_end, open, preview, score, coast_share, high_rpm_share, cold_hard_s"""

    fun insertTrip(t: Trip): Long = db.insert("trips", null, t.values()).also { changed() }

    fun updateTrip(id: Long, t: Trip, notify: Boolean = true) {
        db.update("trips", t.values(), "id=?", arrayOf(id.toString()))
        if (notify) changed()
    }

    fun trip(id: Long): Trip? =
        db.rawQuery("SELECT $TRIP_COLS FROM trips WHERE id=?", arrayOf(id.toString())).use {
            if (it.moveToFirst()) it.trip() else null
        }

    fun openTrip(): Trip? =
        db.rawQuery("SELECT $TRIP_COLS FROM trips WHERE open=1 ORDER BY id DESC LIMIT 1", null).use {
            if (it.moveToFirst()) it.trip() else null
        }

    /** Battery voltage read about a minute after the engine was switched off at the end of [tripId]. */
    fun setRestVolts(tripId: Long, v: Double) {
        db.update("trips", ContentValues().apply { put("rest_volts", v) }, "id=?", arrayOf(tripId.toString()))
    }
    fun restVolts(tripId: Long): Double =
        db.rawQuery("SELECT rest_volts FROM trips WHERE id=?", arrayOf(tripId.toString())).use { if (it.moveToFirst()) it.getDouble(0) else 0.0 }

    /** First and last GPS position of every trip: id -> (startLat, startLon, endLat, endLon). */
    fun tripEndpoints(): Map<Long, DoubleArray> {
        val out = HashMap<Long, DoubleArray>()
        db.rawQuery("SELECT trip_id, MIN(t), MAX(t) FROM samples WHERE lat!=0 GROUP BY trip_id", null).use { c ->
            val q = ArrayList<Triple<Long, Long, Long>>()
            while (c.moveToNext()) q += Triple(c.getLong(0), c.getLong(1), c.getLong(2))
            for ((id, a, b) in q) {
                fun pos(t: Long) = db.rawQuery("SELECT lat, lon FROM samples WHERE trip_id=? AND t=? AND lat!=0 LIMIT 1",
                    arrayOf(id.toString(), t.toString())).use { if (it.moveToFirst()) it.getDouble(0) to it.getDouble(1) else null }
                val s = pos(a) ?: continue; val e = pos(b) ?: continue
                out[id] = doubleArrayOf(s.first, s.second, e.first, e.second)
            }
        }
        return out
    }

    /** Lightweight rows for map-wide summaries: (tripId, t, lat, lon, speed, rpm). */
    fun idleScanRows(): List<DoubleArray> =
        db.rawQuery("SELECT trip_id, t, lat, lon, speed, rpm FROM samples ORDER BY trip_id, t", null).use {
            buildList { while (it.moveToNext()) add(doubleArrayOf(it.getLong(0).toDouble(), it.getLong(1).toDouble(),
                it.getDouble(2), it.getDouble(3), it.getDouble(4), it.getDouble(5))) }
        }

    fun trips(): List<Trip> =
        db.rawQuery("SELECT $TRIP_COLS FROM trips ORDER BY start_ms DESC", null).use {
            buildList { while (it.moveToNext()) add(it.trip()) }
        }

    fun closedTripsSince(sinceMs: Long): List<Trip> =
        db.rawQuery("SELECT $TRIP_COLS FROM trips WHERE open=0 AND start_ms>=? ORDER BY start_ms DESC", arrayOf(sinceMs.toString())).use {
            buildList { while (it.moveToNext()) add(it.trip()) }
        }

    fun deleteTrips(ids: Collection<Long>) {
        val w = db
        w.beginTransaction()
        try {
            ids.forEach { id ->
                w.delete("samples", "trip_id=?", arrayOf(id.toString()))
                w.delete("trips", "id=?", arrayOf(id.toString()))
            }
            w.setTransactionSuccessful()
        } finally { w.endTransaction() }
        changed()
    }

    /** Copies the whole database (every trip, every sample, fill-ups) to [dest]. */
    fun backupTo(dest: java.io.File) {
        val w = db
        try { w.rawQuery("PRAGMA wal_checkpoint(FULL)", null).use { it.moveToFirst() } } catch (_: Exception) {}
        java.io.File(w.path).copyTo(dest, overwrite = true)
    }

    /** The trip that ended most recently before [beforeMs]. */
    fun tripBefore(beforeMs: Long): Trip? =
        db.rawQuery("SELECT $TRIP_COLS FROM trips WHERE end_ms<? ORDER BY end_ms DESC LIMIT 1", arrayOf(beforeMs.toString())).use {
            if (it.moveToFirst()) it.trip() else null
        }

    /** Moves samples to new map positions: (sample time, lat, lon). */
    fun setSamplePositions(tripId: Long, pos: List<Triple<Long, Double, Double>>) {
        val w = db
        w.beginTransaction()
        try {
            pos.forEach { (t, la, lo) ->
                w.update("samples", ContentValues().apply { put("lat", la); put("lon", lo) },
                    "trip_id=? AND t=?", arrayOf(tripId.toString(), t.toString()))
            }
            w.setTransactionSuccessful()
        } finally { w.endTransaction() }
    }

    fun lastClosedTrip(): Trip? =
        db.rawQuery("SELECT $TRIP_COLS FROM trips WHERE open=0 ORDER BY end_ms DESC LIMIT 1", null).use {
            if (it.moveToFirst()) it.trip() else null
        }

    fun deleteTrip(id: Long) {
        db.delete("samples", "trip_id=?", arrayOf(id.toString()))
        db.delete("trips", "id=?", arrayOf(id.toString()))
        changed()
    }

    data class Totals(val km: Double, val rawFuel: Double, val rawFuelTimesPrice: Double, val count: Int) {
        val miles get() = km * Units.MI_PER_KM
        fun costPounds(f: Float = Prefs.fuelFactor) = rawFuelTimesPrice * f / 100.0
        fun mpg(f: Float = Prefs.fuelFactor) = Units.mpg(km, rawFuel * f)
    }

    fun totalsSince(sinceMs: Long): Totals =
        db.rawQuery(
            "SELECT COALESCE(SUM(dist_km),0), COALESCE(SUM(raw_fuel_l),0), COALESCE(SUM(raw_fuel_l*price_ppl),0), COUNT(*) FROM trips WHERE start_ms>=?",
            arrayOf(sinceMs.toString())
        ).use { it.moveToFirst(); Totals(it.getDouble(0), it.getDouble(1), it.getDouble(2), it.getInt(3)) }

    // ---------------- Samples ----------------

    fun insertSample(tripId: Long, s: Sample) {
        db.insert("samples", null, ContentValues().apply {
            put("trip_id", tripId); put("t", s.t); put("lat", s.lat); put("lon", s.lon)
            put("speed", s.speedKmh); put("rpm", s.rpm); put("coolant", s.coolant)
            put("raw_fuel", s.rawFuelL); put("dist_km", s.distKm); put("inst_mpg", s.instMpg)
            put("map", s.mapKpa); put("fuel_status", s.fuelStatus); put("lambda", s.lambda); put("load", s.load)
            put("coasting", if (s.coasting) 1 else 0)
            put("iat", s.iatC); put("maf", s.mafGs); put("trim", s.trimPct); put("raw_lps", s.rawLps); put("volts", s.volts)
        })
    }

    /** Speed and revs from the last 30 trips, for learning gear ratios. */
    fun gearRows(): List<GearLearner.Row> =
        db.rawQuery("""SELECT trip_id, t, speed, rpm FROM samples WHERE trip_id IN
            (SELECT id FROM trips WHERE open=0 ORDER BY start_ms DESC LIMIT 30) ORDER BY trip_id, t""", null).use {
            buildList { while (it.moveToNext()) add(GearLearner.Row(it.getLong(0), it.getLong(1), it.getDouble(2), it.getDouble(3))) }
        }

    fun samples(tripId: Long): List<Sample> =
        db.rawQuery(
            "SELECT t, lat, lon, speed, rpm, coolant, raw_fuel, dist_km, inst_mpg, map, fuel_status, lambda, load, coasting, iat, maf, trim, raw_lps, volts FROM samples WHERE trip_id=? ORDER BY t",
            arrayOf(tripId.toString())
        ).use {
            buildList {
                while (it.moveToNext()) add(
                    Sample(it.getLong(0), it.getDouble(1), it.getDouble(2), it.getDouble(3), it.getDouble(4),
                        it.getDouble(5), it.getDouble(6), it.getDouble(7), it.getDouble(8),
                        it.getDouble(9), it.getInt(10), it.getDouble(11), it.getDouble(12), it.getInt(13) == 1,
                        it.getDouble(14), it.getDouble(15), it.getDouble(16), it.getDouble(17), it.getDouble(18))
                )
            }
        }

    // ---------------- Splitting ----------------

    /**
     * Cuts a trip in two at [atMs]: this trip keeps everything before, a new one gets the rest. Distance and fuel are
     * shared out, never lost. Returns the new trip's id, or null if there is nothing on one side of the cut.
     */
    fun splitTrip(id: Long, atMs: Long): Long? {
        val t = trip(id) ?: return null
        val s = samples(id)
        val k = s.indexOfFirst { it.t >= atMs }
        if (k <= 0) return null
        val cut = s[k - 1]; val last = s.last()
        // A finished trip can hold distance added for a late start, which isn't in its samples: that belongs to the first part.
        val addKm = if (t.open) 0.0 else (t.distKm - last.distKm).coerceAtLeast(0.0)
        val addRaw = if (t.open) 0.0 else (t.rawFuelL - last.rawFuelL).coerceAtLeast(0.0)
        var idle = 0.0; var drive = 0.0
        for (i in 1 until k) {
            val dt = ((s[i].t - s[i - 1].t) / 1000.0).coerceIn(0.0, 5.0)
            if (s[i].rpm > 300) { if (s[i].speedKmh < 2) idle += dt else drive += dt }
        }
        val a = s.subList(0, k); val b = s.subList(k, s.size)
        val head = t.copy(endMs = cut.t, lastActiveMs = cut.t, distKm = cut.distKm + addKm, rawFuelL = cut.rawFuelL + addRaw,
            maxCoolant = a.maxOf { it.coolant }, maxRpm = a.maxOf { it.rpm }, idleSec = idle, driveSec = drive, fuelPctEnd = -1.0, preview = null)
        val tail = t.copy(startMs = b.first().t, distKm = t.distKm - head.distKm, rawFuelL = t.rawFuelL - head.rawFuelL,
            maxCoolant = b.maxOf { it.coolant }, maxRpm = b.maxOf { it.rpm }, idleSec = (t.idleSec - idle).coerceAtLeast(0.0),
            driveSec = (t.driveSec - drive).coerceAtLeast(0.0), fuelPctStart = t.fuelPctEnd, preview = null)
        val w = db
        w.beginTransaction()
        try {
            val newId = w.insertOrThrow("trips", null, tail.values())
            w.update("trips", head.values(), "id=?", arrayOf(id.toString()))
            w.execSQL("UPDATE samples SET trip_id=?, dist_km=dist_km-?, raw_fuel=raw_fuel-? WHERE trip_id=? AND t>=?",
                arrayOf<Any>(newId, cut.distKm, cut.rawFuelL, id, b.first().t))
            // The battery reading after a finished trip was taken at its very end.
            if (!t.open) { setRestVolts(newId, restVolts(id)); setRestVolts(id, 0.0) }
            w.setTransactionSuccessful()
            return newId
        } finally { w.endTransaction(); changed() }
    }

    /** Finished trips that carried on through a logged fill-up, as earlier versions recorded them: (trip, restart time). */
    fun tripsAcrossFillUps(): List<Pair<Long, Long>> = refuels().mapNotNull { r ->
        val t = trips().firstOrNull { !it.open && it.startMs < r.t && it.endMs > r.t } ?: return@mapNotNull null
        val s = samples(t.id)
        val i = (1 until s.size).firstOrNull { s[it].t - s[it - 1].t >= 90_000 && r.t in (s[it - 1].t - 5_000)..(s[it].t + 60_000) }
        i?.let { t.id to s[it].t }
    }

    // ---------------- Refuels & calibration ----------------

    private fun Cursor.refuel() = Refuel(
        id = getLong(0), t = getLong(1),
        litres = if (isNull(2)) null else getDouble(2),
        pricePpl = if (isNull(3)) null else getDouble(3),
        full = getInt(4) == 1, totalRawAt = getDouble(5), totalKmAt = getDouble(6),
        rawSince = if (isNull(7)) null else getDouble(7),
        pending = getInt(8) == 1, baseline = getInt(9) == 1,
        dashMiles = if (isNull(10)) null else getDouble(10),
    )

    private const val REFUEL_COLS = "id, t, litres, price_ppl, full, total_raw_at, total_km_at, raw_since, pending, baseline, dash_miles"

    fun refuels(): List<Refuel> =
        db.rawQuery("SELECT $REFUEL_COLS FROM refuels ORDER BY t DESC", null).use {
            buildList { while (it.moveToNext()) add(it.refuel()) }
        }

    fun lastRefuel(): Refuel? = refuels().firstOrNull()
    fun pendingRefuel(): Refuel? = refuels().firstOrNull { it.pending }

    /**
     * Record that the tank was filled. The very first fill-up can't calibrate anything (we don't know how full the
     * tank was before the app existed), but it is where the first measured tank starts.
     * [rawAfter] and [kmAfter]: fuel and distance already recorded since the fill-up, when it is noticed late.
     */
    fun addRefuel(pending: Boolean, t: Long = System.currentTimeMillis(), rawAfter: Double = 0.0, kmAfter: Double = 0.0): Long {
        val baseline = refuels().isEmpty()
        val id = db.insert("refuels", null, ContentValues().apply {
            put("t", t)
            put("full", 1)
            put("total_raw_at", Prefs.totalRawFuelL - rawAfter)
            put("total_km_at", Prefs.totalKm - kmAfter)
            put("pending", if (pending) 1 else 0)
            put("baseline", if (baseline) 1 else 0)
        })
        changed()
        return id
    }

    /** Ask about this fill-up again. */
    fun reopenRefuel(id: Long) {
        db.update("refuels", ContentValues().apply { put("pending", 1) }, "id=?", arrayOf(id.toString())); changed()
    }

    /** Miles the app recorded on the tank that ended with [r], or null for the first fill-up. */
    fun tankMiles(r: Refuel, all: List<Refuel> = refuels()): Double? {
        val prev = all.filter { it.t < r.t }.maxByOrNull { it.t } ?: return null
        return (r.totalKmAt - prev.totalKmAt) * Units.MI_PER_KM
    }

    /** True mpg of the tank that ended with [r], from the pump. Needs a full tank at both ends. */
    fun tankMpg(r: Refuel, all: List<Refuel> = refuels()): Double? {
        val prev = all.filter { it.t < r.t }.maxByOrNull { it.t } ?: return null
        val l = r.litres ?: return null
        val mi = r.dashMiles ?: tankMiles(r, all) ?: return null
        return if (prev.full && r.full && l > 1 && mi >= 20) mi / (l / Units.L_PER_UK_GAL) else null
    }

    /**
     * Estimated fuel for a tank, allowing for driving the app missed: if the trip computer shows noticeably more
     * miles than were recorded, the missing ones are assumed to have used fuel at the same rate.
     * Null when they are too far apart to trust.
     */
    fun rawForTank(raw: Double, appMiles: Double, dashMiles: Double?): Double? {
        if (dashMiles == null || appMiles <= 0) return raw
        val ratio = dashMiles / appMiles
        return when { ratio > 1.5 -> null; ratio > 1.03 -> raw * ratio; else -> raw }
    }

    /** User filled in (or edited) a receipt. Re-learns the calibration factor. */
    fun completeRefuel(id: Long, litres: Double?, pricePpl: Double?, full: Boolean, dashMiles: Double? = null) {
        val all = refuels().sortedBy { it.t }
        val idx = all.indexOfFirst { it.id == id }
        if (idx < 0) return
        val me = all[idx]
        val prev = all.getOrNull(idx - 1)
        // Only a full -> full interval tells us exactly how much fuel was burned.
        val rawSince = if (prev != null && prev.full && full && litres != null && litres > 0)
            rawForTank(me.totalRawAt - prev.totalRawAt, (me.totalKmAt - prev.totalKmAt) * Units.MI_PER_KM, dashMiles) else null
        db.update("refuels", ContentValues().apply {
            if (litres != null) put("litres", litres) else putNull("litres")
            if (pricePpl != null) put("price_ppl", pricePpl) else putNull("price_ppl")
            if (dashMiles != null) put("dash_miles", dashMiles) else putNull("dash_miles")
            put("full", if (full) 1 else 0)
            if (rawSince != null && rawSince > 0.5) put("raw_since", rawSince) else putNull("raw_since")
            put("pending", 0)
        }, "id=?", arrayOf(id.toString()))
        // Trips since the previous fill-up were costed with the web average; now that we know
        // what this tank actually cost per litre, re-price them with it.
        if (pricePpl != null && pricePpl > 0 && prev != null) {
            db.execSQL(
                "UPDATE trips SET price_ppl=? WHERE start_ms>=? AND start_ms<?",
                arrayOf<Any>(pricePpl, prev.t, me.t)
            )
        }
        recomputeFactor()
        changed()
    }

    fun deleteRefuel(id: Long) {
        db.delete("refuels", "id=?", arrayOf(id.toString()))
        recomputeFactor(); changed()
    }

    /** Factor = total litres actually put in / total litres the sensors estimated, over every usable fill-up. */
    fun recomputeFactor() {
        val usable = refuels().filter { it.litres != null && it.rawSince != null && it.rawSince > 0.5 }
        if (usable.isEmpty()) { Prefs.fuelFactor = 1f; return }
        val f = usable.sumOf { it.litres!! } / usable.sumOf { it.rawSince!! }
        Prefs.fuelFactor = f.coerceIn(0.4, 2.5).toFloat()
    }

    fun resetCalibration() {
        db.execSQL("UPDATE refuels SET raw_since=NULL")
        Prefs.fuelFactor = 1f
        changed()
    }
}
