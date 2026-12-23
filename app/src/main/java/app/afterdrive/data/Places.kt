package app.afterdrive.data

import org.json.JSONArray
import org.json.JSONObject

/** Somewhere a trip always ends, such as home. Kept on the phone only; never synced. */
data class Place(val name: String, val lat: Double, val lon: Double)

object Places {
    const val RADIUS_M = 150.0

    var all: List<Place>
        get() = runCatching {
            val a = JSONArray(Prefs.endPlaces)
            List(a.length()) { a.getJSONObject(it).run { Place(getString("name"), getDouble("lat"), getDouble("lon")) } }
        }.getOrDefault(emptyList())
        set(v) {
            Prefs.endPlaces = JSONArray(v.map { JSONObject().put("name", it.name).put("lat", it.lat).put("lon", it.lon) }).toString()
        }

    fun at(lat: Double, lon: Double, places: List<Place> = all): Place? =
        if (lat == 0.0 && lon == 0.0) null else places.firstOrNull { metres(it.lat, it.lon, lat, lon) <= RADIUS_M }

    /** Where trips have ended, most used first: (lat, lon, number of trips, when the last one ended). */
    class Spot(val lat: Double, val lon: Double, var trips: Int, val lastMs: Long)
    fun usualSpots(): List<Spot> {
        val ends = Db.tripEndpoints()
        val out = ArrayList<Spot>()
        for (t in Db.trips()) {
            if (t.open) continue
            val e = ends[t.id] ?: continue
            val near = out.firstOrNull { metres(it.lat, it.lon, e[2], e[3]) <= RADIUS_M }
            if (near != null) near.trips++ else out += Spot(e[2], e[3], 1, t.endMs)
        }
        return out.sortedByDescending { it.trips }
    }

    fun metres(la1: Double, lo1: Double, la2: Double, lo2: Double): Double {
        val dy = (la1 - la2) * 111_320.0; val dx = (lo1 - lo2) * 111_320.0 * Math.cos(Math.toRadians(la1))
        return Math.sqrt(dx * dx + dy * dy)
    }
}
