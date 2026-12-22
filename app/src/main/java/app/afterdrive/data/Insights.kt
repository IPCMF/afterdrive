package app.afterdrive.data

import kotlin.math.abs
import kotlin.math.cos

/**
 * Per-trip car health, gear use, repeat routes, idling hotspots and the temperature effect, all worked
 * out from the samples already recorded. Nothing here talks to the car.
 */
object Insights {

    // ---------------------------------------------------------------- gears
    /** 1 to top gear, or 0 when stopped, clutch in, between gears or the ratios aren't known yet. */
    fun gearOf(speedKmh: Double, rpm: Double, ratios: DoubleArray = Car.gearRatios): Int {
        if (speedKmh < 5 || rpm < 700) return 0
        val k = speedKmh / (rpm / 1000.0)
        var best = 0; var err = 1.0
        for (i in ratios.indices) {
            val e = abs(k / ratios[i] - 1)
            if (e < err) { err = e; best = i + 1 }
        }
        return if (err <= 0.08) best else 0
    }

    data class Gears(
        /** Seconds driven in each gear (index 0 = 1st). */
        val secs: DoubleArray,
        /** Average rpm at which you changed up. */
        val avgUpshiftRpm: Double?,
        val upshifts: Int,
    ) {
        val total get() = secs.sum()
        fun share(g: Int) = if (total > 0) secs[g - 1] / total else 0.0
    }

    fun gears(s: List<Sample>): Gears {
        val ratios = Car.gearRatios
        val secs = DoubleArray(ratios.size)
        var lastGear = 0; var lastRpm = 0.0
        val upRpms = ArrayList<Double>()
        for (i in s.indices) {
            val x = s[i]
            val g = gearOf(x.speedKmh, x.rpm, ratios)
            val dt = if (i + 1 < s.size) ((s[i + 1].t - x.t) / 1000.0).coerceIn(0.0, 5.0) else 1.0
            if (g > 0) {
                secs[g - 1] += dt
                // An upshift: the next classified sample is exactly one gear higher.
                if (lastGear in 1 until secs.size && g == lastGear + 1 && lastRpm > 1200) upRpms += lastRpm
                lastGear = g; lastRpm = x.rpm
            } else if (x.speedKmh < 3) lastGear = 0
        }
        return Gears(secs, upRpms.takeIf { it.isNotEmpty() }?.average(), upRpms.size)
    }

    // ---------------------------------------------------------------- health
    data class Health(
        val startCoolant: Double?,
        /** Rough outside temperature: lowest intake air reading in the first few minutes. */
        val outsideC: Double?,
        /** Minutes until coolant reached 80°C; null if it never did or the engine started warm. */
        val warmUpMin: Double?,
        val startedWarm: Boolean,
        val neverWarmed: Boolean,
        val maxCoolant: Double?,
        /** Average fuel trim (short + long term, %) once warm in closed loop; null if not read. */
        val trimAvg: Double?,
        val chargeAvgV: Double?,
        val chargeMinV: Double?,
        val startV: Double?,
        val restV: Double?,
    )

    const val WARM_C = 80.0

    fun health(t: Trip, s: List<Sample>, restV: Double): Health {
        val cool = s.filter { it.coolant > -50 }
        val start = cool.firstOrNull()?.coolant
        val t0 = s.firstOrNull()?.t ?: t.startMs
        val iats = s.filter { it.t - t0 < 4 * 60_000 && it.iatC > -40 && it.iatC != 0.0 }.map { it.iatC }
        // Intake air is close to outside air only when the car has sat long enough to cool down;
        // after a warm restart it reads under-bonnet heat (30°C+), so only trust it when the coolant starts near outside temperature.
        val outside = if (start != null && start < 25) iats.minOrNull() else null
        val startedWarm = start != null && start >= 70
        val reached = cool.firstOrNull { it.coolant >= WARM_C }
        val warm = if (!startedWarm && start != null && reached != null) (reached.t - t0) / 60_000.0 else null
        val durMin = ((s.lastOrNull()?.t ?: t0) - t0) / 60_000.0
        val maxC = cool.maxOfOrNull { it.coolant }
        val neverWarmed = !startedWarm && maxC != null && maxC < WARM_C - 5 && durMin >= 15
        val trims = s.filter { it.trimPct != 0.0 && it.coolant >= WARM_C && it.fuelStatus == 2 }.map { it.trimPct }
        val volts = s.filter { it.volts > 8 && it.rpm > 600 }.map { it.volts }
        return Health(
            start, outside, warm, startedWarm, neverWarmed, maxC,
            trims.takeIf { it.size >= 10 }?.average(),
            volts.takeIf { it.isNotEmpty() }?.average(), volts.minOrNull(),
            t.voltage.takeIf { it > 8 }, restV.takeIf { it > 8 },
        )
    }

    enum class Level { GOOD, WATCH, CHECK, UNKNOWN }

    fun batteryLevel(h: Health): Level = when {
        h.restV == null && h.chargeAvgV == null -> Level.UNKNOWN
        (h.restV != null && h.restV < 12.0) || (h.chargeAvgV != null && (h.chargeAvgV < 13.0 || h.chargeAvgV > 15.0)) -> Level.CHECK
        (h.restV != null && h.restV < 12.35) || (h.chargeAvgV != null && h.chargeAvgV < 13.4) -> Level.WATCH
        else -> Level.GOOD
    }

    fun trimLevel(h: Health): Level = when (val v = h.trimAvg) {
        null -> Level.UNKNOWN
        else -> when { abs(v) < 8 -> Level.GOOD; abs(v) < 15 -> Level.WATCH; else -> Level.CHECK }
    }

    /**
     * Warm-up: compared with what this car usually does from a similar starting temperature.
     * [typical] is the median of other trips that started within 5°C.
     */
    fun warmLevel(h: Health, typical: Double?): Level = when {
        h.neverWarmed -> Level.CHECK
        h.warmUpMin == null -> Level.UNKNOWN
        typical != null && h.warmUpMin > typical * 1.6 && h.warmUpMin - typical > 3 -> Level.WATCH
        h.warmUpMin > 20 -> Level.WATCH
        else -> Level.GOOD
    }

    // Cached per closed trip: health needs every sample, and a trip doesn't change once closed.
    private val healthCache = java.util.concurrent.ConcurrentHashMap<Long, Pair<Long, Health>>()

    fun healthCached(t: Trip): Health {
        healthCache[t.id]?.let { (end, h) -> if (end == t.endMs) return h }
        val h = health(t, Db.samples(t.id), Db.restVolts(t.id))
        healthCache[t.id] = t.endMs to h
        return h
    }

    /** Typical warm-up minutes for trips that started within 5°C of [startCoolant], excluding [exceptId]. */
    fun typicalWarmUp(startCoolant: Double, exceptId: Long): Double? {
        val v = Db.trips().filter { it.id != exceptId && !it.open }.mapNotNull { tr ->
            val h = healthCached(tr)
            if (h.warmUpMin != null && h.startCoolant != null && abs(h.startCoolant - startCoolant) <= 5) h.warmUpMin else null
        }.sorted()
        return if (v.size >= 2) v[v.size / 2] else null
    }

    // ---------------------------------------------------------------- repeat routes
    fun metres(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val dy = (lat2 - lat1) * 111_320.0
        val dx = (lon2 - lon1) * 111_320.0 * cos(Math.toRadians((lat1 + lat2) / 2))
        return kotlin.math.sqrt(dx * dx + dy * dy)
    }

    /** Other trips that start and end near this one (within 400 m) and are a similar length (±20%), newest first. */
    fun sameRoute(t: Trip): List<Trip> {
        val ends = Db.tripEndpoints()
        val me = ends[t.id] ?: return emptyList()
        return Db.trips().filter { o ->
            if (o.id == t.id || o.open) return@filter false
            val e = ends[o.id] ?: return@filter false
            metres(me[0], me[1], e[0], e[1]) < 400 && metres(me[2], me[3], e[2], e[3]) < 400 &&
                abs(o.distKm / t.distKm.coerceAtLeast(0.1) - 1) <= 0.2
        }
    }

    // ---------------------------------------------------------------- idling hotspots
    data class Hotspot(val lat: Double, val lon: Double, val minutes: Double, val visits: Int)

    /** Places where the engine idled while stopped, grouped into ~70 m cells, biggest first. */
    fun idleHotspots(): List<Hotspot> {
        val rows = Db.idleScanRows()
        class Cell { var sec = 0.0; var lat = 0.0; var lon = 0.0; var n = 0; val trips = HashSet<Long>() }
        val cells = HashMap<Long, Cell>()
        for (i in rows.indices) {
            val r = rows[i]
            if (r[4] >= 2 || r[5] < 300 || r[2] == 0.0) continue
            val next = rows.getOrNull(i + 1)
            val dt = if (next != null && next[0] == r[0]) ((next[1] - r[1]) / 1000.0).coerceIn(0.0, 5.0) else 1.0
            val key = Math.round(r[2] / 0.00065) * 1_000_000L + Math.round(r[3] / 0.001)
            val c = cells.getOrPut(key) { Cell() }
            c.sec += dt; c.lat += r[2]; c.lon += r[3]; c.n++; c.trips += r[0].toLong()
        }
        return cells.values.filter { it.sec >= 30 }
            .map { Hotspot(it.lat / it.n, it.lon / it.n, it.sec / 60.0, it.trips.size) }
            .sortedByDescending { it.minutes }
    }

    // ---------------------------------------------------------------- temperature effect
    data class TempPoint(val outsideC: Double, val mpg: Double, val miles: Double, val startMs: Long)

    fun tempPoints(): List<TempPoint> =
        Db.trips().filter { !it.open && it.miles >= 1.0 }.mapNotNull { t ->
            val h = healthCached(t)
            val o = h.outsideC ?: return@mapNotNull null
            TempPoint(o, t.avgMpg(), t.miles, t.startMs)
        }

    // ---------------------------------------------------------------- monthly summary
    data class Month(val miles: Double, val mpg: Double, val cost: Double, val trips: Int)

    fun month(from: Long, to: Long): Month? {
        val ts = Db.trips().filter { it.startMs in from until to && !it.open }
        if (ts.isEmpty()) return null
        val km = ts.sumOf { it.distKm }; val raw = ts.sumOf { it.rawFuelL }
        return Month(km * Units.MI_PER_KM, Units.mpg(km, raw * Prefs.fuelFactor), ts.sumOf { it.costPounds() }, ts.size)
    }
}
