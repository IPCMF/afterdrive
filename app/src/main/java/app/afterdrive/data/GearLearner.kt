package app.afterdrive.data

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln

/**
 * Works out a manual gearbox's ratios from recorded driving, so nobody has to look them up.
 *
 * In gear, speed ÷ revs is fixed, so each gear shows up as a peak in a histogram of that ratio. Clutch
 * slip and gear changes add false peaks. Those are rejected because real gearboxes have steps that get
 * smaller as you go up, and a minimum spread between first and top.
 */
object GearLearner {
    class Row(val trip: Long, val t: Long, val speedKmh: Double, val rpm: Double)

    private const val BIN = 0.02            // log-ratio bin width, ~2%
    private const val MIN_ROWS = 1500       // about three drives

    /** km/h per 1000 rpm for each gear, first to top; null when there isn't enough clear data yet. */
    fun learn(rows: List<Row>, gears: Int): DoubleArray? {
        val spread = when (gears) { 4 -> 3.0; 5 -> 3.6; 6 -> 4.2; 7 -> 4.8; else -> return null }
        val h = HashMap<Int, Int>(); var n = 0
        var last: Row? = null; var lastK = 0.0
        for (r in rows) {
            if (r.speedKmh < 8 || r.rpm < 1100) { last = null; continue }
            val k = ln(r.speedKmh / (r.rpm / 1000.0))
            val p = last
            // Only count a ratio that held steady since the previous reading: clutch up, in gear.
            if (p != null && p.trip == r.trip && r.t - p.t <= 5000 && abs(k - lastK) < 0.03) {
                h[bin(k)] = (h[bin(k)] ?: 0) + 1; n++
            }
            last = r; lastK = k
        }
        if (n < MIN_ROWS) return null
        fun near(b: Int) = (b - 1..b + 1).sumOf { h[it] ?: 0 }
        val peaks = ArrayList<Int>()
        for (b in (h.keys.min() - 1..h.keys.max() + 1).sortedByDescending { near(it) }) {
            if (near(b) < maxOf(12.0, n * 0.004) || peaks.size >= 12) break
            if (peaks.all { abs(it - b) * BIN > 0.12 }) peaks += b
        }
        peaks.sort()
        var best: List<Int>? = null; var bestScore = Double.NEGATIVE_INFINITY
        fun pick(from: Int, chosen: List<Int>) {
            if (chosen.size == gears) {
                if ((chosen.last() - chosen.first()) * BIN < ln(spread)) return
                val s = chosen.sumOf { ln(near(it).toDouble()) }
                if (s > bestScore) { bestScore = s; best = chosen }
                return
            }
            for (i in from until peaks.size) {
                if (chosen.isNotEmpty()) {
                    val step = (peaks[i] - chosen.last()) * BIN
                    if (step < 0.12 || step > 0.85) continue
                    if (chosen.size > 1 && step > (chosen.last() - chosen[chosen.size - 2]) * BIN + 0.05 + 1e-9) continue
                }
                pick(i + 1, chosen + peaks[i])
            }
        }
        pick(0, emptyList())
        return best?.map { b ->
            exp((b - 1..b + 1).sumOf { it * BIN * (h[it] ?: 0) } / near(b))
        }?.toDoubleArray()
    }

    private fun bin(k: Double) = Math.round(k / BIN).toInt()
}
