package app.afterdrive.data

import kotlin.math.max
import kotlin.math.min

/**
 * Analysis of a trip's recorded samples.
 *
 * Fairness rules (matching how factory trip computers work):
 *  - Every average is total distance ÷ total fuel. Idling counts (it burns fuel), coasting counts
 *    as the real distance it covers — it is never averaged in as a huge "instant" number.
 *  - Graph/map values are over a rolling window and capped at 99.9; coasting is marked separately.
 *  - Best/worst use whole 0.5-mile chunks, so a few seconds downhill can't claim "best".
 */
object TripStats {
    const val SEGMENT_MILES = 0.5
    const val CAP = 99.9

    /** [stopped] also covers creeping below 10 km/h, where mpg means nothing (factory trip computers blank it too). */
    data class Point(val mpg: Double, val coasting: Boolean, val stopped: Boolean, val clutch: Boolean = false)

    /** Sample index ranges of the best and worst half-mile segments (same segments as [bestWorstMpg]). */
    fun bestWorstSegments(s: List<Sample>, factor: Float): Pair<IntRange?, IntRange?> {
        var best: IntRange? = null; var worst: IntRange? = null
        var bestV = -1.0; var worstV = Double.MAX_VALUE
        var a = 0
        for (i in s.indices) {
            val km = s[i].distKm - s[a].distKm
            if (km * Units.MI_PER_KM >= SEGMENT_MILES) {
                val l = (s[i].rawFuelL - s[a].rawFuelL) * factor
                val mpg = if (l <= 1e-6) CAP else Units.mpg(km, l).coerceAtMost(CAP)
                if (mpg > bestV) { bestV = mpg; best = a..i }
                if (mpg < worstV) { worstV = mpg; worst = a..i }
                a = i
            }
        }
        return best to worst
    }

    fun bestWorstMpg(s: List<Sample>, factor: Float): Pair<Double, Double> {
        if (s.size < 2) return 0.0 to 0.0
        var best = 0.0; var worst = Double.MAX_VALUE
        var segStart = s.first()
        for (x in s) {
            val km = x.distKm - segStart.distKm
            if (km * Units.MI_PER_KM >= SEGMENT_MILES) {
                val l = (x.rawFuelL - segStart.rawFuelL) * factor
                val mpg = if (l <= 1e-6) CAP else Units.mpg(km, l).coerceAtMost(CAP)
                best = max(best, mpg); worst = min(worst, mpg)
                segStart = x
            }
        }
        if (worst == Double.MAX_VALUE) worst = 0.0
        return best to worst
    }

    /** Smoothed mpg at each sample over a rolling window (default 10 s). */
    fun rolling(s: List<Sample>, factor: Float, windowMs: Long = 10_000): List<Point> {
        val out = ArrayList<Point>(s.size)
        var j = 0
        val idleRef = idleReference(s)
        for (i in s.indices) {
            while (j < i && s[i].t - s[j].t > windowMs) j++
            val km = s[i].distKm - s[j].distKm
            val l = (s[i].rawFuelL - s[j].rawFuelL) * factor
            val stepFuel = if (i > 0) s[i].rawFuelL - s[i - 1].rawFuelL else 1.0
            val rollingInGearNoFuel = i > 0 && stepFuel <= 1e-9 && s[i].speedKmh >= 8 && s[i].rpm >= 1000
            out += when {
                // Pulling away / rolling to a stop below 10 km/h: blank, not a plunge to 0 mpg.
                s[i].speedKmh < 10 -> Point(0.0, false, true)
                s[i].coasting || rollingInGearNoFuel || (l <= 1e-6 && km > 0.0) -> Point(CAP, true, false)
                // Clutch in / neutral: only idle fuel, so judge it on that instant, not a window that
                // still holds the last bit of driving.
                isClutchCoast(s[i], idleRef[i]) -> {
                    val lps = s[i].rawLps.takeIf { it >= 0 } ?: 0.0004
                    Point(Units.mpg(s[i].speedKmh / 3600.0, lps * factor).coerceAtMost(CAP), false, false, clutch = true)
                }
                else -> Point(Units.mpg(km, l).coerceAtMost(CAP), false, false)
            }
        }
        return out
    }

    /** Share of moving time spent coasting with the fuel cut off. */
    fun coastingShare(points: List<Point>): Double {
        val moving = points.count { !it.stopped }
        return if (moving == 0) 0.0 else points.count { it.coasting }.toDouble() / moving
    }

    /**
     * Economy score 0–100 for a trip. What it rewards (points):
     *  - Fuel economy (55): 45% of the car's "good mpg" or less = 0, all of it = full marks.
     *  - Idling (5): idle fuel already lowers the mpg, so this is a small nudge only.
     *  - Rev discipline (10): share of moving time above [HIGH_RPM]; 0 at 10%+.
     *  - Anticipation (15): share of moving time coasting in gear with the fuel cut; full at 15%+.
     *  - Cold engine care (15): seconds above [COLD_RPM] before 70°C coolant; 0 at 30 s+.
     */
    data class Score(
        val total: Double, val mpgPts: Double, val idlePts: Double, val rpmPts: Double,
        val coastPts: Double, val coldPts: Double,
        val idleShare: Double, val highRpmShare: Double, val coastShare: Double, val coldHardSec: Double,
        /** Share of moving time rolling with the clutch in / in neutral (engine at idle, still burning fuel). */
        val clutchShare: Double = 0.0,
    )

    const val COLD_C = 70.0
    val COLD_RPM get() = Car.coldRpm
    val HIGH_RPM get() = Car.highRpm

    fun score(t: Trip, s: List<Sample>, factor: Float): Score {
        val pts = rolling(s, factor)
        var moving = 0.0; var high = 0.0; var coldHard = 0.0; var clutch = 0.0
        val idleRef = idleReference(s)
        for (i in 1 until s.size) {
            val dt = ((s[i].t - s[i - 1].t) / 1000.0).coerceIn(0.0, 5.0)
            val x = s[i]
            if (x.speedKmh >= 3) { moving += dt; if (x.rpm > HIGH_RPM) high += dt }
            if (isClutchCoast(x, idleRef[i])) clutch += dt
            if (x.coolant > -50 && x.coolant < COLD_C && x.rpm > COLD_RPM) coldHard += dt
        }
        val total = (t.idleSec + t.driveSec).coerceAtLeast(1.0)
        val idleShare = t.idleSec / total
        val highShare = if (moving > 0) high / moving else 0.0
        val coast = coastingShare(pts)
        fun lin(v: Double, zeroAt: Double, fullAt: Double) = ((v - zeroAt) / (fullAt - zeroAt)).coerceIn(0.0, 1.0)
        val mpgPts = 55 * lin(t.avgMpg(factor), Car.mpgAt(0.455), Car.goodMpg)
        val idlePts = 5 * lin(idleShare, 0.25, 0.03)
        val rpmPts = 10 * lin(highShare, 0.10, 0.0)
        val coastPts = 15 * lin(coast, 0.0, 0.15)
        val coldPts = 15 * lin(coldHard, 30.0, 0.0)
        return Score(mpgPts + idlePts + rpmPts + coastPts + coldPts, mpgPts, idlePts, rpmPts, coastPts, coldPts,
            idleShare, highShare, coast, coldHard, if (moving > 0) clutch / moving else 0.0)
    }

    /**
     * Rolling along with the clutch down or in neutral. Even in top gear
     * the engine can't turn slower than the gearing allows. Well below that, near idle, means it
     * isn't driving the wheels. Needs the learned gear ratios; 0 until then.
     */
    val MIN_RPM_PER_KMH_IN_GEAR get() = Car.minRpmPerKmh

    /**
     * Clutch in / neutral while rolling: the engine sits at its idle speed even though the car is
     * moving. Either it's below what top gear allows, or (at 25+ km/h) it's within ~120 rpm of the
     * idle speed the engine had when last stopped — in 3rd or higher it would be well above that.
     */
    fun isClutchCoast(x: Sample, idleRpm: Double): Boolean {
        if (!Car.manual || x.coasting || x.speedKmh < 20 || x.rpm < 450) return false
        if (x.rpm < x.speedKmh * MIN_RPM_PER_KMH_IN_GEAR && x.rpm < 1300) return true
        return x.speedKmh >= 25 && x.rpm <= idleRpm + 120
    }

    /** Idle rpm at each sample: median rpm while last stationary (cold idle is higher than warm). */
    fun idleReference(s: List<Sample>): DoubleArray {
        val out = DoubleArray(s.size)
        val recent = ArrayDeque<Double>()
        var ref = 850.0
        for (i in s.indices) {
            val x = s[i]
            if (x.speedKmh < 1 && x.rpm > 450) {
                recent.addLast(x.rpm); if (recent.size > 30) recent.removeFirst()
                ref = recent.sorted()[recent.size / 2]
            }
            out[i] = ref
        }
        return out
    }

    /** Down-sampled route, "lat,lon;lat,lon", for the list thumbnails. */
    fun preview(s: List<Sample>): String? {
        val pts = s.filter { it.lat != 0.0 || it.lon != 0.0 }
        if (pts.size < 2) return null
        val step = max(1, pts.size / 80)
        return pts.filterIndexed { i, _ -> i % step == 0 || i == pts.lastIndex }
            .joinToString(";") { "%.5f,%.5f".format(java.util.Locale.US, it.lat, it.lon) }
    }

    fun parsePreview(p: String?): List<Pair<Double, Double>> =
        p?.split(";")?.mapNotNull {
            val parts = it.split(",")
            if (parts.size != 2) return@mapNotNull null
            val a = parts[0].toDoubleOrNull() ?: return@mapNotNull null
            val b = parts[1].toDoubleOrNull() ?: return@mapNotNull null
            a to b
        } ?: emptyList()
}
