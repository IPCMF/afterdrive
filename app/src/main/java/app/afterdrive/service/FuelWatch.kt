package app.afterdrive.service

/**
 * Decides whether the tank was filled while the engine was off. Some gauges take a while to catch up after a
 * restart, so it keeps comparing with the level from before the stop for the first two minutes.
 */
class FuelWatch(val before: Double, val startMs: Long) {
    enum class Result { WAIT, FILLED, NO_CHANGE }

    fun check(now: Long, readings: List<Double>): Result {
        if (readings.size < 3) return Result.WAIT
        if (before < 0) return Result.NO_CHANGE
        val level = readings.sorted()[readings.size / 2]
        return when {
            level - before >= JUMP_PCT -> Result.FILLED
            now - startMs >= WINDOW_MS -> Result.NO_CHANGE
            else -> Result.WAIT
        }
    }

    companion object {
        const val JUMP_PCT = 15.0
        const val WINDOW_MS = 120_000L
    }
}
