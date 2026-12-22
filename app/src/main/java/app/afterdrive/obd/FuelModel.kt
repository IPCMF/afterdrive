package app.afterdrive.obd

import app.afterdrive.data.Units

/** What the fuel maths needs to know about a fuel. */
enum class Fuel(val label: String, val afr: Double, val gramsPerLitre: Double, val feedKey: String) {
    E10("Petrol E10", 14.1, 745.0, "E10"),
    E5("Petrol E5", 14.3, 745.0, "E5"),
    DIESEL("Diesel", 14.5, 832.0, "B7");

    val isDiesel get() = this == DIESEL
}

/** Where the fuel figure comes from, best first. Picked from what the car says it supports. */
enum class FuelMethod(val label: String, val note: String) {
    FUEL_RATE("Fuel rate", "The car reports its own fuel use"),
    MAF("Air flow sensor (MAF)", "Worked out from measured air flow"),
    SPEED_DENSITY("Manifold pressure (MAP)", "Worked out from pressure, temperature, revs and engine size"),
    LOAD("Engine load", "Rough estimate. Log two full fill-ups to calibrate it"),
}

/** One polling cycle's readings. Null means the car didn't report it. */
data class Reading(
    val rpm: Double,
    val speedKmh: Double,
    val iatC: Double = 25.0,
    val mapKpa: Double? = null,
    val mafGs: Double? = null,
    val fuelRateLph: Double? = null,
    val load: Double? = null,
    val lambda: Double? = null,
    val fuelStatus: Int? = null,
    val trimPct: Double = 0.0,
)

/**
 * Estimates fuel flow from standard OBD readings. The result is "raw" fuel: the refuel calibration
 * factor (Prefs.fuelFactor) corrects it to what the pump actually says.
 */
object FuelModel {
    private const val VOL_EFF = 0.85          // starting guess; calibration absorbs the error
    private const val R_AIR = 287.05          // J/(kg·K)
    private const val DIESEL_FULL_LOAD_LAMBDA = 1.3

    fun pickMethod(supported: Set<Int>): FuelMethod = when {
        Pid.FUEL_RATE in supported -> FuelMethod.FUEL_RATE
        Pid.MAF in supported -> FuelMethod.MAF
        Pid.MAP in supported -> FuelMethod.SPEED_DENSITY
        else -> FuelMethod.LOAD
    }

    /** Air mass flow in g/s: measured by the MAF, else the "speed-density" method. */
    fun airFlowGs(r: Reading, displacementL: Double): Double {
        r.mafGs?.let { return it }
        // Without a pressure reading, calculated load stands in for it (load is roughly air flow vs. maximum).
        val kpa = r.mapKpa ?: r.load?.coerceAtLeast(15.0) ?: 100.0
        val volPerSec = displacementL / 1000.0 * r.rpm / 120.0 * VOL_EFF   // m³/s (4-stroke: 1 intake per 2 revs)
        return kpa * 1000.0 * volPerSec / (R_AIR * (r.iatC + 273.15)) * 1000.0
    }

    /**
     * Detects deceleration fuel cut-off: foot off the throttle while rolling in gear, the ECU injects
     * no fuel at all. Counting it as 0 is what makes coasting fair rather than a phantom fuel burn.
     */
    fun isFuelCut(r: Reading, fuel: Fuel): Boolean {
        if (r.speedKmh < 8 || r.rpm < 1000) return false
        if (r.fuelRateLph != null) return r.fuelRateLph < 0.1
        if (fuel.isDiesel) return r.load != null && r.load < 1.0
        // Best petrol signal: commanded lambda, which reads its maximum (2.0) while injection is cut and ~1.0
        // otherwise. Low manifold pressure alone is NOT enough: easing off at motorway speed gives ~21 kPa
        // while the engine is still fuelling at lambda 1.0.
        if (r.lambda != null && r.lambda > 0.5) return r.lambda >= 1.8
        // Fuel status 4 = open loop from high load OR from the cut, so it needs a low-load sign as well.
        if (r.fuelStatus == 4 && (r.mapKpa?.let { it < 50 } ?: r.load?.let { it < 20 } ?: false)) return true
        return r.mapKpa != null && r.mapKpa < 22
    }

    /** Raw fuel flow in litres per second. */
    fun fuelLps(r: Reading, displacementL: Double, fuel: Fuel): Double {
        if (r.rpm < 300 || isFuelCut(r, fuel)) return 0.0
        if (r.fuelRateLph != null) return r.fuelRateLph / 3600.0
        val air = airFlowGs(r, displacementL)
        if (fuel.isDiesel) {
            // Diesels run lean and change it constantly, so air alone says little. Use lambda when the car
            // gives it, else assume fuelling follows engine load.
            val lam = r.lambda?.takeIf { it in 1.05..12.0 }
                ?: (DIESEL_FULL_LOAD_LAMBDA / ((r.load ?: 40.0) / 100.0).coerceIn(0.05, 1.0))
            return air / (fuel.afr * lam) / fuel.gramsPerLitre
        }
        val lam = r.lambda?.takeIf { it in 0.6..1.5 } ?: 1.0
        val trim = 1.0 + r.trimPct.coerceIn(-25.0, 25.0) / 100.0
        return air / (fuel.afr * lam) * trim / fuel.gramsPerLitre
    }

    /**
     * Instantaneous mpg (UK) over a short window, the way factory trip computers do it:
     * only above ~10 km/h, capped at 99.9. Averages never use this — they are always
     * total distance ÷ total fuel, so coasting can't inflate them.
     */
    fun instantMpg(km: Double, calibratedL: Double, speedKmh: Double): Double {
        if (speedKmh < MIN_INSTANT_KMH) return 0.0
        if (calibratedL <= 1e-7) return MPG_CAP
        return Units.mpg(km, calibratedL).coerceAtMost(MPG_CAP)
    }

    const val MIN_INSTANT_KMH = 10.0
    const val MPG_CAP = 99.9
}
