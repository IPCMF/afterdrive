package app.afterdrive.data

import android.content.Context
import android.content.SharedPreferences

/** Small key/value settings. All values are read live so changes apply immediately. */
object Prefs {
    private lateinit var sp: SharedPreferences
    fun init(ctx: Context) {
        sp = ctx.getSharedPreferences("afterdrive", Context.MODE_PRIVATE)
    }

    // --- Connection lock ---
    var deviceAddress: String?
        get() = sp.getString("dev_addr", null)
        set(v) = sp.edit().putString("dev_addr", v).apply()
    var deviceName: String?
        get() = sp.getString("dev_name", null)
        set(v) = sp.edit().putString("dev_name", v).apply()
    var deviceIsBle: Boolean
        get() = sp.getBoolean("dev_ble", false)
        set(v) = sp.edit().putBoolean("dev_ble", v).apply()

    // --- Trip rules ---
    /** Minutes the car can be off and still continue the same trip. */
    var graceMinutes: Int
        get() = sp.getInt("grace_min", 10)
        set(v) = sp.edit().putInt("grace_min", v).apply()
    /** Trips shorter than this (miles) are thrown away. */
    var minTripMiles: Float
        get() = sp.getFloat("min_trip_mi", 0.2f)
        set(v) = sp.edit().putFloat("min_trip_mi", v).apply()

    /** Places where the engine going off always ends the trip (see Places). */
    var endPlaces: String
        get() = sp.getString("end_places", "[]") ?: "[]"
        set(v) = sp.edit().putString("end_places", v).apply()

    // --- Fuel / calibration ---
    var tankLitres: Float
        get() = sp.getFloat("tank_l", 35f)
        set(v) = sp.edit().putFloat("tank_l", v).apply()
    /** Multiplier applied to the raw (sensor-estimated) fuel use. Learned from fill-ups. */
    var fuelFactor: Float
        get() = sp.getFloat("fuel_factor", 1f)
        set(v) = sp.edit().putFloat("fuel_factor", v).apply()
    /** 0 = use the web average. */
    var manualPricePpl: Float
        get() = sp.getFloat("manual_ppl", 0f)
        set(v) = sp.edit().putFloat("manual_ppl", v).apply()
    var webPricePpl: Float
        get() = sp.getFloat("web_ppl", 0f)
        set(v) = sp.edit().putFloat("web_ppl", v).apply()
    var webPriceUpdated: Long
        get() = sp.getLong("web_ppl_t", 0L)
        set(v) = sp.edit().putLong("web_ppl_t", v).apply()
    var webPriceStations: Int
        get() = sp.getInt("web_ppl_n", 0)
        set(v) = sp.edit().putInt("web_ppl_n", v).apply()

    /** Price used for new trips, pence per litre. */
    val effectivePricePpl: Float
        get() = when {
            manualPricePpl > 0f -> manualPricePpl
            webPriceEnabled && webPricePpl > 0f -> webPricePpl
            else -> 150f
        }

    /** Off by default: fetching prices contacts the retailers' websites. */
    var webPriceEnabled: Boolean
        get() = sp.getBoolean("web_ppl_on", false)
        set(v) = sp.edit().putBoolean("web_ppl_on", v).apply()

    // --- The car (see Car.kt) ---
    var setupDone: Boolean
        get() = sp.getBoolean("setup_done", false)
        set(v) = sp.edit().putBoolean("setup_done", v).apply()
    var carName: String
        get() = sp.getString("car_name", "") ?: ""
        set(v) = sp.edit().putString("car_name", v).apply()
    var engineLitres: Float
        get() = sp.getFloat("engine_l", 1.4f)
        set(v) = sp.edit().putFloat("engine_l", v).apply()
    var fuelType: String
        get() = sp.getString("fuel_type", "E10") ?: "E10"
        set(v) {
            // The fetched average was for the old fuel.
            if (v != fuelType) { webPricePpl = 0f; webPriceUpdated = 0L }
            sp.edit().putString("fuel_type", v).apply()
        }
    /** Forward gears of a manual, 0 for an automatic. Changing it forgets the learned ratios. */
    var gears: Int
        get() = sp.getInt("gears", 5)
        set(v) { if (v != gears) gearRatios = ""; sp.edit().putInt("gears", v).apply() }
    var gearRatios: String
        get() = sp.getString("gear_ratios", "") ?: ""
        set(v) = sp.edit().putString("gear_ratios", v).apply()
    var goodMpg: Int
        get() = sp.getInt("good_mpg", 50)
        set(v) = sp.edit().putInt("good_mpg", v).apply()
    /** FuelMethod name chosen at the last connection, blank before the first. */
    var fuelMethod: String
        get() = sp.getString("fuel_method", "") ?: ""
        set(v) = sp.edit().putString("fuel_method", v).apply()

    // --- Privacy ---
    /** Off by default: map tiles come from OpenStreetMap, which then sees which area is being viewed. */
    var onlineMaps: Boolean
        get() = sp.getBoolean("online_maps", false)
        set(v) = sp.edit().putBoolean("online_maps", v).apply()

    // --- Running totals (never reset), used to work out "since last fill-up" ---
    var totalRawFuelL: Double
        get() = java.lang.Double.longBitsToDouble(sp.getLong("tot_raw", 0L))
        set(v) = sp.edit().putLong("tot_raw", java.lang.Double.doubleToRawLongBits(v)).apply()
    var totalKm: Double
        get() = java.lang.Double.longBitsToDouble(sp.getLong("tot_km", 0L))
        set(v) = sp.edit().putLong("tot_km", java.lang.Double.doubleToRawLongBits(v)).apply()

    /** Last known fuel level %, -1 if the car never reported one. */
    var lastFuelPct: Float
        get() = sp.getFloat("fuel_pct", -1f)
        set(v) = sp.edit().putFloat("fuel_pct", v).apply()
    var lastFuelPctTime: Long
        get() = sp.getLong("fuel_pct_t", 0L)
        set(v) = sp.edit().putLong("fuel_pct_t", v).apply()

    // --- What the car supports (filled on first connection) ---
    var supportedPids: String
        get() = sp.getString("pids", "") ?: ""
        set(v) = sp.edit().putString("pids", v).apply()
    var protocol: String
        get() = sp.getString("proto", "") ?: ""
        set(v) = sp.edit().putString("proto", v).apply()
    var recalcVersion: Int
        get() = sp.getInt("recalc_ver", 0)
        set(v) = sp.edit().putInt("recalc_ver", v).apply()
    /** Path of the debug recording in progress, so it carries on after the app is killed and restarted. */
    var debugFile: String?
        get() = sp.getString("dbg_file", null)
        set(v) = sp.edit().putString("dbg_file", v).apply()
    var debugLog: String
        get() = sp.getString("dbg", "") ?: ""
        set(v) = sp.edit().putString("dbg", v).apply()
    var lastVoltage: Float
        get() = sp.getFloat("volt", 0f)
        set(v) = sp.edit().putFloat("volt", v).apply()
}
