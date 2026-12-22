package app.afterdrive.data

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * UK average price for the car's fuel, from the open price feeds retailers publish under the CMA fuel price scheme.
 * Averages every station across the feeds that respond. Only runs when the user turns it on. No personal data is sent.
 */
object FuelPrice {
    private val FEEDS = listOf(
        "https://storelocator.asda.com/fuel_prices_data.json",
        "https://fuelprices.esso.co.uk/latestdata.json",
        "https://www.rontec-servicestations.co.uk/fuel-prices/data/fuel_prices_data.json",
        "https://www.morrisons.com/fuel-prices/fuel.json",
        "https://moto-way.com/fuel-price/fuel_prices.json",
        "https://applegreenstores.com/fuel-prices/data.json",
    )

    /** Blocking. Returns pence per litre, or null if nothing could be fetched. */
    fun fetchAverage(): Double? {
        val key = Car.fuel.feedKey
        val prices = mutableListOf<Double>()
        for (u in FEEDS) {
            try {
                val c = URL(u).openConnection() as HttpURLConnection
                c.connectTimeout = 10_000; c.readTimeout = 20_000
                c.setRequestProperty("User-Agent", "Afterdrive")
                if (c.responseCode != 200) continue
                val json = JSONObject(c.inputStream.bufferedReader().use { it.readText() })
                if (isStale(json.optString("last_updated"))) continue
                val st = json.optJSONArray("stations") ?: continue
                for (i in 0 until st.length()) {
                    val p = st.optJSONObject(i)?.optJSONObject("prices") ?: continue
                    var v = p.optDouble(key, Double.NaN)
                    if (v.isNaN()) continue
                    if (v < 10) v *= 100 // some feeds give pounds
                    if (v in 90.0..250.0) prices += v
                }
            } catch (_: Exception) { }
        }
        if (prices.size < 20) return null
        val avg = prices.average()
        Prefs.webPricePpl = avg.toFloat()
        Prefs.webPriceUpdated = System.currentTimeMillis()
        Prefs.webPriceStations = prices.size
        return avg
    }

    /** Skips feeds that haven't updated in 3 weeks (some retailers stopped publishing). */
    private fun isStale(s: String): Boolean {
        if (s.isBlank()) return false
        return try {
            val f = java.text.SimpleDateFormat("dd/MM/yyyy HH:mm:ss", java.util.Locale.UK)
            val t = f.parse(s)?.time ?: return false
            System.currentTimeMillis() - t > 21L * 24 * 3600 * 1000
        } catch (_: Exception) { false }
    }

    fun needsRefresh() = Prefs.webPriceEnabled && System.currentTimeMillis() - Prefs.webPriceUpdated > 12L * 3600 * 1000
}
