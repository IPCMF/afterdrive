package app.afterdrive.sync

import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.util.Base64
import app.afterdrive.data.Insights
import app.afterdrive.data.Trip
import app.afterdrive.data.Db
import app.afterdrive.data.Prefs
import app.afterdrive.data.TripStats
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.zip.GZIPOutputStream
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Copies every closed trip, its samples, the fill-ups and the settings the dashboard needs to a
 * GitHub repo for the Afterdrive web page. Everything is gzipped then encrypted (AES-256-GCM) on the phone
 * with a random key. The key leaves the phone inside the setup QR code, and locked with the setup code (see [SetupCode]).
 *
 * Repo layout:  data/index.bin  (trip list, fill-ups, prefs, per-trip scores)
 *               data/unlock.bin (the key, locked with the setup code)
 *               data/t/<name>.bin  (one trip's samples; name = HMAC of trip id + content, so it says nothing)
 * File format:  "MLE1" + 12-byte IV + AES-GCM(gzip(JSON)), with the file's path as associated data.
 */
object WebSync {
    const val INDEX_PATH = "data/index.bin"
    private const val TRIP_DIR = "data/t/"
    private val MAGIC = "MLE1".toByteArray()

    data class Status(val running: Boolean = false, val lastOkMs: Long = 0, val message: String = "")
    val status = MutableStateFlow(Status())

    // ---------------- Settings (kept out of the backed-up prefs: noBackupFilesDir) ----------------

    private lateinit var cfgFile: File
    private var cfg = JSONObject()

    @Synchronized
    fun init(ctx: Context) {
        if (::cfgFile.isInitialized) return
        cfgFile = File(ctx.noBackupFilesDir, "websync.json")
        cfg = runCatching { JSONObject(cfgFile.readText()) }.getOrDefault(JSONObject())
        if (!cfg.has("key")) {
            val k = ByteArray(32).also { SecureRandom().nextBytes(it) }
            cfg.put("key", b64(k)); save()
        }
        status.value = Status(false, cfg.optLong("last_ok", 0), cfg.optString("last_msg", ""))
    }

    @Synchronized private fun save() { cfgFile.writeText(cfg.toString()) }

    var repo: String
        get() = cfg.optString("repo", "")
        set(v) { cfg.put("repo", cleanRepo(v)); cfg.remove("finger"); save() }

    /** Accepts owner/name, the repo's address or the web page's address. */
    fun cleanRepo(v: String): String {
        val s = v.trim().removePrefix("https://").removePrefix("http://").removePrefix("www.").removePrefix("github.com/")
            .substringBefore('#').substringBefore('?').trim('/').removeSuffix(".git")
        val page = Regex("^([^./]+)\\.github\\.io(?:/([^/]+))?$", RegexOption.IGNORE_CASE).find(s) ?: return s
        val owner = page.groupValues[1]
        return owner + "/" + page.groupValues[2].ifEmpty { "$owner.github.io" }
    }

    var token: String
        get() = cfg.optString("token", "")
        set(v) { cfg.put("token", v.trim()); save() }
    /** Minutes between automatic syncs on Wi-Fi; 0 = only when "Sync now" is tapped; [OVERNIGHT] = about 3 AM while charging. */
    var intervalMin: Int
        get() = cfg.optInt("interval_min", OVERNIGHT)
        set(v) { cfg.put("interval_min", v); save() }
    const val OVERNIGHT = -1
    val INTERVALS = listOf(OVERNIGHT to "Overnight, about 3 AM", 15 to "Every 15 min", 30 to "Every 30 min", 60 to "Every hour",
        180 to "Every 3 hours", 720 to "Twice a day", 1440 to "Once a day", 0 to "Only when I tap Sync now")
    val configured get() = isLocalTest || (repo.contains('/') && token.isNotBlank())
    /** Repo "local/test": write the encrypted files to Android/data/app.afterdrive/files/webtest instead (for testing). */
    val isLocalTest get() = repo == "local/test"

    private val key: ByteArray get() = Base64.decode(cfg.getString("key"), Base64.NO_WRAP)

    /** https://owner.github.io/repo/ (or the root for an owner.github.io repo). */
    fun pagesUrl(): String {
        val (owner, name) = repo.split('/', limit = 2).let { it[0] to it.getOrElse(1) { "" } }
        val host = owner.lowercase() + ".github.io"
        return if (name.equals(host, true)) "https://$host/" else "https://$host/$name/"
    }

    /** The page address with the key after '#'. Browsers never send the part after '#' to a server. */
    fun setupLink(): String = pagesUrl() + "#k=" + b64url(key)

    /** The code to type on a device without a camera. Always the same for this phone's key. */
    val setupCode: String
        @Synchronized get() {
            if (cfg.optString("code").isBlank()) { cfg.put("code", SetupCode.create()); cfg.remove("locked"); save() }
            return cfg.getString("code")
        }

    /** Made once and kept: stretching the code takes the phone a few seconds. */
    private fun lockedKey(): ByteArray {
        val code = setupCode
        if (!cfg.has("locked")) { cfg.put("locked", b64(SetupCode.lock(key, code))); save() }
        return Base64.decode(cfg.getString("locked"), Base64.NO_WRAP)
    }

    /** GitHub's token form, filled in as far as its address allows. */
    fun tokenUrl(repoText: String): String {
        val owner = cleanRepo(repoText).substringBefore('/', "")
        return "https://github.com/settings/personal-access-tokens/new?name=Afterdrive&description=Uploads+encrypted+trips" +
            "&expires_in=366&contents=write" + (if (owner.isBlank()) "" else "&target_name=" + java.net.URLEncoder.encode(owner, "UTF-8"))
    }

    // ---------------- Crypto ----------------

    private fun b64(b: ByteArray) = Base64.encodeToString(b, Base64.NO_WRAP)
    private fun b64url(b: ByteArray) = Base64.encodeToString(b, Base64.NO_WRAP or Base64.URL_SAFE or Base64.NO_PADDING)
    private fun sha256(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b)
    private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }

    private fun hmacHex(s: String): String {
        val m = Mac.getInstance("HmacSHA256"); m.init(SecretKeySpec(key, "HmacSHA256"))
        return hex(m.doFinal(s.toByteArray())).take(32)
    }

    fun encrypt(plain: ByteArray, path: String): ByteArray {
        val gz = ByteArrayOutputStream().also { o -> GZIPOutputStream(o).use { it.write(plain) } }.toByteArray()
        val iv = ByteArray(12).also { SecureRandom().nextBytes(it) }
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
        c.updateAAD(path.toByteArray())
        return MAGIC + iv + c.doFinal(gz)
    }

    // ---------------- Building the files ----------------

    private fun Cursor.toJson(): JSONObject = JSONObject().also { o ->
        for (i in 0 until columnCount) when (getType(i)) {
            Cursor.FIELD_TYPE_NULL -> o.put(getColumnName(i), JSONObject.NULL)
            Cursor.FIELD_TYPE_INTEGER -> o.put(getColumnName(i), getLong(i))
            Cursor.FIELD_TYPE_FLOAT -> o.put(getColumnName(i), getDouble(i).finite())
            Cursor.FIELD_TYPE_STRING -> o.put(getColumnName(i), getString(i))
            else -> {}
        }
    }

    private fun Double.finite(): Any = if (isNaN() || isInfinite()) JSONObject.NULL else this

    /** Every column of a trip's samples, column by column (smaller once gzipped). */
    private fun samplesJson(d: SQLiteDatabase, tripId: Long): ByteArray {
        d.rawQuery("SELECT * FROM samples WHERE trip_id=? ORDER BY t", arrayOf(tripId.toString())).use { c ->
            val cols = (0 until c.columnCount).map { c.getColumnName(it) }.filter { it != "trip_id" }
            val arrs = cols.associateWith { JSONArray() }
            while (c.moveToNext()) for (name in cols) {
                val i = c.getColumnIndex(name)
                val a = arrs.getValue(name)
                when (c.getType(i)) {
                    Cursor.FIELD_TYPE_INTEGER -> a.put(c.getLong(i))
                    Cursor.FIELD_TYPE_FLOAT -> {
                        val v = c.getDouble(i)
                        // Trim noise digits: 7 decimals keeps GPS to ~1 cm, fuel to 0.1 µL.
                        a.put(if (v.isNaN() || v.isInfinite()) JSONObject.NULL else Math.round(v * 1e7) / 1e7)
                    }
                    Cursor.FIELD_TYPE_STRING -> a.put(c.getString(i))
                    else -> a.put(JSONObject.NULL)
                }
            }
            return JSONObject().apply { put("v", 1); arrs.forEach { (k, v) -> put(k, v) } }.toString().toByteArray()
        }
    }

    private class Built(val indexPlain: ByteArray, val trips: Map<String, Pair<Long, ByteArray>>)

    private fun build(ctx: Context): Built {
        val dbFile = ctx.getDatabasePath("afterdrive.db")
        val d = SQLiteDatabase.openDatabase(dbFile.path, null, SQLiteDatabase.OPEN_READONLY)
        try {
            val f = Prefs.fuelFactor
            val tripObjs = Db.trips().filter { !it.open }.associateBy { it.id }
            val trips = JSONArray()
            val files = HashMap<String, Pair<Long, ByteArray>>()
            d.rawQuery("SELECT * FROM trips WHERE open=0 ORDER BY start_ms DESC", null).use { c ->
                while (c.moveToNext()) {
                    val row = c.toJson()
                    val id = row.getLong("id")
                    val samples = samplesJson(d, id)
                    val name = TRIP_DIR + hmacHex("trip:$id:" + hex(sha256(samples))) + ".bin"
                    files[name] = id to samples
                    row.put("file", name)
                    // The app's own score breakdown, so the web dashboard matches without re-deriving it.
                    tripObjs[id]?.let { t ->
                        val s = TripStats.score(t, Db.samples(id), f)
                        row.put("sc", JSONObject().apply {
                            put("total", s.total.finite()); put("mpgPts", s.mpgPts.finite()); put("idlePts", s.idlePts.finite())
                            put("rpmPts", s.rpmPts.finite()); put("coastPts", s.coastPts.finite()); put("coldPts", s.coldPts.finite())
                            put("idleShare", s.idleShare.finite()); put("highRpmShare", s.highRpmShare.finite())
                            put("coastShare", s.coastShare.finite()); put("coldHardSec", s.coldHardSec.finite())
                            put("clutchShare", s.clutchShare.finite())
                        })
                    }
                    tripObjs[id]?.let { t -> runCatching { row.put("ins", tripInsights(t)) } }
                    trips.put(row)
                }
            }
            val refuels = JSONArray()
            d.rawQuery("SELECT * FROM refuels ORDER BY t DESC", null).use { c -> while (c.moveToNext()) refuels.put(c.toJson()) }
            val prefs = JSONObject().apply {
                put("fuelFactor", Prefs.fuelFactor.toDouble()); put("tankLitres", Prefs.tankLitres.toDouble())
                put("totalRawFuelL", Prefs.totalRawFuelL); put("totalKm", Prefs.totalKm)
                put("lastFuelPct", Prefs.lastFuelPct.toDouble()); put("lastFuelPctTime", Prefs.lastFuelPctTime)
                put("effectivePricePpl", Prefs.effectivePricePpl.toDouble())
                put("manualPricePpl", Prefs.manualPricePpl.toDouble()); put("webPricePpl", Prefs.webPricePpl.toDouble())
                put("graceMinutes", Prefs.graceMinutes); put("minTripMiles", Prefs.minTripMiles.toDouble())
                put("goodMpg", Prefs.goodMpg); put("minRpmPerKmh", app.afterdrive.data.Car.minRpmPerKmh); put("manual", app.afterdrive.data.Car.manual)
                put("coldRpm", TripStats.COLD_RPM); put("highRpm", TripStats.HIGH_RPM)
                put("lastVoltage", Prefs.lastVoltage.toDouble())
            }
            val index = JSONObject().apply {
                put("v", 1); put("trips", trips); put("refuels", refuels); put("prefs", prefs)
                runCatching { put("ins", globalInsights()) }
                put("app", runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull() ?: "")
            }
            return Built(index.toString().toByteArray(), files)
        } finally { d.close() }
    }

    // ---------------- Insights (same numbers as the app's Insights tab and trip extras) ----------------

    private fun Double?.j(): Any = this?.finite() ?: JSONObject.NULL

    private fun healthJson(h: Insights.Health) = JSONObject().apply {
        put("startCoolant", h.startCoolant.j()); put("outsideC", h.outsideC.j()); put("warmUpMin", h.warmUpMin.j())
        put("startedWarm", h.startedWarm); put("neverWarmed", h.neverWarmed); put("maxCoolant", h.maxCoolant.j())
        put("trimAvg", h.trimAvg.j()); put("chargeAvgV", h.chargeAvgV.j()); put("chargeMinV", h.chargeMinV.j())
        put("startV", h.startV.j()); put("restV", h.restV.j())
    }

    private fun tripInsights(t: Trip): JSONObject {
        val smp = Db.samples(t.id)
        val h = Insights.health(t, smp, Db.restVolts(t.id))
        val typical = h.startCoolant?.let { Insights.typicalWarmUp(it, t.id) }
        val g = Insights.gears(smp)
        return JSONObject().apply {
            put("health", healthJson(h)); put("typicalWarm", typical.j())
            put("levels", JSONObject().put("battery", Insights.batteryLevel(h).name)
                .put("warm", Insights.warmLevel(h, typical).name).put("trim", Insights.trimLevel(h).name))
            put("gears", JSONObject().put("secs", JSONArray(g.secs.map { Math.round(it * 10) / 10.0 }))
                .put("avgUpshiftRpm", g.avgUpshiftRpm.j()).put("upshifts", g.upshifts))
            put("sameRoute", JSONArray(Insights.sameRoute(t).map { it.id }))
        }
    }

    private fun globalInsights() = JSONObject().apply {
        put("hotspots", JSONArray(Insights.idleHotspots().take(40).map {
            JSONObject().put("lat", it.lat).put("lon", it.lon).put("minutes", it.minutes.finite()).put("visits", it.visits)
        }))
        put("temps", JSONArray(Insights.tempPoints().map {
            JSONObject().put("outsideC", it.outsideC).put("mpg", it.mpg.finite()).put("miles", it.miles).put("t", it.startMs)
        }))
    }

    // ---------------- GitHub (Git Data API: one commit per sync) ----------------

    private class Gh(val repo: String, val token: String) {
        fun call(method: String, path: String, body: JSONObject? = null): JSONObject {
            val c = URL("https://api.github.com/repos/$repo" + (if (path.isEmpty()) "" else "/$path")).openConnection() as HttpURLConnection
            c.requestMethod = method // Android's HttpURLConnection (OkHttp) accepts PATCH
            c.connectTimeout = 15_000; c.readTimeout = 60_000
            c.setRequestProperty("Authorization", "Bearer $token")
            c.setRequestProperty("Accept", "application/vnd.github+json")
            c.setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
            c.setRequestProperty("User-Agent", "Afterdrive")
            if (body != null) {
                c.doOutput = true; c.setRequestProperty("Content-Type", "application/json")
                c.outputStream.use { it.write(body.toString().toByteArray()) }
            }
            val code = c.responseCode
            val text = (if (code in 200..299) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() } ?: ""
            if (code !in 200..299) throw GhError(code, "GitHub $code on $path: " + text.take(200))
            return if (text.isBlank()) JSONObject() else JSONObject(text)
        }
    }
    class GhError(val code: Int, msg: String) : Exception(msg)

    /**
     * Blocking. Uploads whatever changed since the remote copy. [force] skips the "nothing changed
     * since last time" shortcut (useful if the repo was emptied).
     */
    @Synchronized
    fun run(ctx: Context, force: Boolean = false): Boolean {
        init(ctx)
        if (!configured) { setStatus(false, "Not set up yet"); return false }
        status.value = status.value.copy(running = true, message = "Syncing…")
        return try {
            val b = build(ctx)
            val locked = lockedKey()
            // Fingerprint of everything that would be uploaded: if unchanged, nothing to do.
            val finger = hex(sha256(b.indexPlain + b.trips.keys.sorted().joinToString(",").toByteArray() + locked))
            if (!force && finger == cfg.optString("finger")) {
                setStatus(true, "Up to date · ${b.trips.size} trips"); return true
            }
            if (isLocalTest) {
                val dir = File(ctx.getExternalFilesDir(null), "webtest").apply { deleteRecursively(); mkdirs() }
                b.trips.forEach { (path, v) -> File(dir, path).apply { parentFile?.mkdirs() }.writeBytes(encrypt(v.second, path)) }
                File(dir, INDEX_PATH).apply { parentFile?.mkdirs() }.writeBytes(encrypt(b.indexPlain, INDEX_PATH))
                File(dir, SetupCode.PATH).writeBytes(locked)
                cfg.put("finger", finger); save()
                setStatus(true, "Wrote ${b.trips.size} trips to webtest"); return true
            }
            val gh = Gh(repo, token)
            val branch = gh.call("GET", "").optString("default_branch", "main")
            val head = gh.call("GET", "git/ref/heads/$branch").getJSONObject("object").getString("sha")
            val baseTree = gh.call("GET", "git/commits/$head").getJSONObject("tree").getString("sha")
            val remote = HashSet<String>()
            val tree = gh.call("GET", "git/trees/$baseTree?recursive=1")
            tree.getJSONArray("tree").let { a -> for (i in 0 until a.length()) remote += a.getJSONObject(i).getString("path") }
            if (tree.optBoolean("truncated")) throw Exception("Repo listing too long")

            val entries = JSONArray()
            fun put(path: String, bytes: ByteArray) {
                val sha = gh.call("POST", "git/blobs", JSONObject().put("encoding", "base64").put("content", b64(bytes))).getString("sha")
                entries.put(JSONObject().put("path", path).put("mode", "100644").put("type", "blob").put("sha", sha))
            }
            fun blob(path: String, plain: ByteArray) = put(path, encrypt(plain, path))
            var added = 0; var removed = 0
            b.trips.forEach { (path, v) -> if (path !in remote) { blob(path, v.second); added++ } }
            remote.filter { it.startsWith(TRIP_DIR) && it !in b.trips }.forEach { path ->
                entries.put(JSONObject().put("path", path).put("mode", "100644").put("type", "blob").put("sha", JSONObject.NULL)); removed++
            }
            blob(INDEX_PATH, b.indexPlain)
            put(SetupCode.PATH, locked)
            val newTree = gh.call("POST", "git/trees", JSONObject().put("base_tree", baseTree).put("tree", entries)).getString("sha")
            val commit = gh.call("POST", "git/commits", JSONObject().put("message", "Data sync")
                .put("tree", newTree).put("parents", JSONArray().put(head))).getString("sha")
            gh.call("PATCH", "git/refs/heads/$branch", JSONObject().put("sha", commit))
            cfg.put("finger", finger); save()
            setStatus(true, "Synced ${b.trips.size} trips" + (if (added + removed > 0) " (+$added, −$removed)" else ""))
            true
        } catch (e: GhError) {
            setStatus(false, when (e.code) {
                401 -> "GitHub refused the token (expired or mistyped?)"
                403, 404 -> "Token can't write to $repo (check repo name and Contents: read and write)"
                else -> e.message ?: "GitHub error"
            }); false
        } catch (e: Exception) {
            setStatus(false, "Sync failed: " + (e.message ?: e.javaClass.simpleName)); false
        }
    }

    private fun setStatus(ok: Boolean, msg: String) {
        val now = System.currentTimeMillis()
        if (ok) cfg.put("last_ok", now)
        cfg.put("last_msg", msg); cfg.put("last_try", now); save()
        status.value = Status(false, cfg.optLong("last_ok", 0), msg)
    }
}
