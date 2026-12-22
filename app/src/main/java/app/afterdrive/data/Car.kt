package app.afterdrive.data

import app.afterdrive.obd.Fuel

/** A starting point for the car form. Figures vary by trim and year, so the form asks people to check them. */
data class CarPreset(
    val name: String, val engineL: Double, val fuel: Fuel, val tankL: Double, val gears: Int, val goodMpg: Int,
    /** Driven with this app. Everything else is brochure figures only. */
    val tested: Boolean = false,
)

val CAR_PRESETS = listOf(
    CarPreset("SEAT Mii / VW up! / Škoda Citigo 1.0 MPI", 0.999, Fuel.E10, 35.0, 5, 55, tested = true),
    CarPreset("Audi A3 (8V) 1.4 TFSI", 1.395, Fuel.E10, 50.0, 6, 47),
    CarPreset("Fiat 500 1.2", 1.242, Fuel.E10, 35.0, 5, 50),
    CarPreset("Ford Fiesta Mk7 1.0 EcoBoost", 0.998, Fuel.E10, 42.0, 5, 50),
    CarPreset("Ford Fiesta Mk7 1.25", 1.242, Fuel.E10, 42.0, 5, 45),
    CarPreset("SEAT Leon Mk3 1.4 TSI", 1.395, Fuel.E10, 50.0, 6, 47),
    CarPreset("Škoda Fabia Mk3 1.0 MPI", 0.999, Fuel.E10, 45.0, 5, 50),
    CarPreset("Škoda Octavia Mk3 1.6 TDI", 1.598, Fuel.DIESEL, 50.0, 5, 60),
    CarPreset("Toyota Yaris Mk3 1.33", 1.329, Fuel.E10, 42.0, 6, 48),
    CarPreset("Vauxhall Corsa D 1.2", 1.229, Fuel.E10, 45.0, 5, 45),
    CarPreset("VW Golf Mk7 1.4 TSI", 1.395, Fuel.E10, 50.0, 6, 47),
    CarPreset("VW Golf Mk7 1.6 TDI", 1.598, Fuel.DIESEL, 50.0, 5, 60),
    CarPreset("VW Golf Mk7 2.0 TDI", 1.968, Fuel.DIESEL, 50.0, 6, 55),
    CarPreset("VW Polo Mk6 1.0 TSI", 0.999, Fuel.E10, 40.0, 5, 52),
)

/** Everything that depends on which car this is. Reads Prefs live, so edits apply immediately. */
object Car {
    val fuel: Fuel get() = Fuel.entries.firstOrNull { it.name == Prefs.fuelType } ?: Fuel.E10
    val manual get() = Prefs.gears > 0

    /** km/h per 1000 rpm, first to top. Empty until enough driving has been recorded, or for an automatic. */
    val gearRatios: DoubleArray
        get() {
            val s = Prefs.gearRatios
            val c = cache.takeIf { it.first == s }
                ?: (s to s.split(",").mapNotNull { it.toDoubleOrNull() }.toDoubleArray()).also { cache = it }
            return if (manual && c.second.size == Prefs.gears) c.second else DoubleArray(0)
        }
    @Volatile private var cache: Pair<String, DoubleArray> = "" to DoubleArray(0) // asked for once per sample

    /** Below this many rpm per km/h the engine can't be driving the wheels, even in top gear. 0 = not known yet. */
    val minRpmPerKmh: Double get() = gearRatios.lastOrNull()?.let { 1000.0 / it * 0.94 } ?: 0.0

    // Diesels make their power lower down, so "revving hard" starts sooner.
    val coldRpm: Double get() = if (fuel.isDiesel) 2500.0 else 3000.0
    val highRpm: Double get() = if (fuel.isDiesel) 3000.0 else 3500.0

    /** Mpg that earns full marks and shows green; the red and amber limits scale from it. */
    val goodMpg: Double get() = Prefs.goodMpg.toDouble()
    fun mpgAt(share: Double) = goodMpg * share

    /** Relearns the gear ratios from recent trips. Blocking. */
    fun learnGears() {
        if (!manual) return
        val r = GearLearner.learn(Db.gearRows(), Prefs.gears) ?: return
        Prefs.gearRatios = r.joinToString(",") { "%.2f".format(java.util.Locale.ROOT, it) }
    }
}
