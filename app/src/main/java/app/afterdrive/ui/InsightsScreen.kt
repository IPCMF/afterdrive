package app.afterdrive.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import app.afterdrive.data.Db
import app.afterdrive.data.Insights
import app.afterdrive.data.Prefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.osmdroid.util.BoundingBox
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Overlay

private data class InsightData(
    val hotspots: List<Insights.Hotspot>,
    val temps: List<Insights.TempPoint>,
    /** Per trip, oldest first: (startMs, parked volts or null, fuel trim or null, warm-up min or null). */
    val trend: List<TrendRow>,
)

private data class TrendRow(val t: Long, val restV: Double?, val trim: Double?, val warm: Double?)

@Composable
fun InsightsScreen() {
    val ver by Db.version.collectAsState()
    var d by remember { mutableStateOf<InsightData?>(null) }
    LaunchedEffect(ver) {
        d = withContext(Dispatchers.IO) {
            val trips = Db.trips().filter { !it.open }.sortedBy { it.startMs }
            InsightData(Insights.idleHotspots(), Insights.tempPoints(), trips.map { t ->
                val h = Insights.healthCached(t)
                TrendRow(t.startMs, h.restV, h.trimAvg, h.warmUpMin)
            })
        }
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Insights", color = C.text, fontSize = 22.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(4.dp))
        val x = d
        if (x == null) { Text("Working it out…", color = C.dim, modifier = Modifier.padding(4.dp)); return@Column }
        IdlingCard(x.hotspots)
        TempCard(x.temps)
        TrendCard(x.trend)
    }
}

// ------------------------------------------------------------------ idling
@Composable
private fun IdlingCard(spots: List<Insights.Hotspot>) {
    val total = spots.sumOf { it.minutes }
    var focus by remember { mutableStateOf<Insights.Hotspot?>(null) }
    InfoCard("Where you idle most", if (spots.isEmpty()) null else "%.0f min in total".format(total)) {
        if (spots.isEmpty()) { Text("No idling spots yet.", color = C.dim, fontSize = 13.sp); return@InfoCard }
        HotspotMap(spots, focus, Modifier.fillMaxWidth().height(240.dp).clip(RoundedCornerShape(10.dp)))
        Text("Engine running while stopped, grouped by place. Bigger circles mean more minutes.", color = C.dim, fontSize = 12.sp)
        spots.take(5).forEachIndexed { i, s ->
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
                .background(if (focus == s) C.chip else Color.Transparent)
                .clickable { focus = if (focus == s) null else s }
                .padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("${i + 1}", color = C.amber, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(end = 10.dp))
                Text("%.1f min idling".format(s.minutes), color = C.text, fontSize = 14.sp, modifier = Modifier.weight(1f))
                Text("on ${s.visits} trip${if (s.visits == 1) "" else "s"}  ›", color = C.dim, fontSize = 12.sp)
            }
        }
    }
}

private class HotspotOverlay(private val density: Float) : Overlay() {
    var spots: List<Insights.Hotspot> = emptyList()
    var focus: Insights.Hotspot? = null
    private val fill = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
    private val ring = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        style = android.graphics.Paint.Style.STROKE; strokeWidth = 1.5f * density
    }
    override fun draw(c: android.graphics.Canvas, mapView: MapView, shadow: Boolean) {
        if (shadow || spots.isEmpty()) return
        val max = spots.maxOf { it.minutes }
        val p = android.graphics.Point()
        for (s in spots.asReversed()) {
            mapView.projection.toPixels(GeoPoint(s.lat, s.lon), p)
            val r = (6 + 18 * kotlin.math.sqrt(s.minutes / max)).toFloat() * density
            val hi = focus == s
            fill.color = (if (hi) C.text else C.amber).toArgb(); fill.alpha = if (hi) 200 else 110
            ring.color = (if (hi) C.text else C.amber).toArgb()
            c.drawCircle(p.x.toFloat(), p.y.toFloat(), r, fill)
            c.drawCircle(p.x.toFloat(), p.y.toFloat(), r, ring)
        }
    }
}

@Composable
private fun HotspotMap(spots: List<Insights.Hotspot>, focus: Insights.Hotspot?, modifier: Modifier) {
    val ctx = LocalContext.current
    val density = LocalDensity.current.density
    val map = remember {
        newMap(ctx)
    }
    val overlay = remember { HotspotOverlay(density) }
    DisposableEffect(Unit) { map.onResume(); onDispose { map.onPause(); map.onDetach() } }
    LaunchedEffect(spots) {
        overlay.spots = spots
        map.overlays.clear(); map.overlays.add(overlay)
        val pts = spots.take(12).map { GeoPoint(it.lat, it.lon) }
        if (pts.size == 1) { map.controller.setZoom(15.0); map.controller.setCenter(pts[0]) }
        else if (pts.size > 1) {
            val box = BoundingBox.fromGeoPointsSafe(pts)
            if (map.width > 0) map.zoomToBoundingBox(box, false, 60)
            else map.addOnFirstLayoutListener { _, _, _, _, _ -> map.zoomToBoundingBox(box, false, 60) }
        }
        map.invalidate()
    }
    LaunchedEffect(focus) {
        overlay.focus = focus
        focus?.let { map.controller.animateTo(GeoPoint(it.lat, it.lon), 16.0, 600L) }
        map.invalidate()
    }
    androidx.compose.foundation.layout.Box(modifier.clipToBounds()) { AndroidView({ map }, Modifier.fillMaxSize()); MapCredit(map) }
}

// ------------------------------------------------------------------ temperature
@Composable
private fun TempCard(pts: List<Insights.TempPoint>) {
    InfoCard("MPG and outside temperature") {
        if (pts.size < 3) { Text("Needs a few more drives (1 mile or longer).", color = C.dim, fontSize = 13.sp); return@InfoCard }
        val good = Prefs.goodMpg.toDouble()
        val dots = pts.map { ChartDot(it.outsideC, it.mpg, C.mpg(it.mpg), (2.5f + kotlin.math.sqrt(it.miles).toFloat()).coerceAtMost(7f), it.miles) }
        val spread = pts.maxOf { it.outsideC } - pts.minOf { it.outsideC }
        val enough = pts.size >= 8 && spread >= 4
        val trend = if (pts.size >= 5 && spread >= 3) trendOf(dots) else null
        val xt = axisTicks(pts.minOf { it.outsideC }, pts.maxOf { it.outsideC }, 5)
        val yt = axisTicks((minOf(pts.minOf { it.mpg }, good) - 2).coerceAtLeast(0.0), maxOf(pts.maxOf { it.mpg }, good) + 2)
        val meaning = when {
            trend == null -> "There aren't enough drives at different temperatures for a trend yet."
            trend.b > 0.05 -> (if (enough) "" else "Early estimate from ${pts.size} drives: ") + "every 5°C colder costs you about %.1f mpg.".format(trend.b * 5)
            enough -> "Temperature isn't making much difference to your mpg."
            else -> "No sign yet that cold weather costs you mpg. With only ${pts.size} drives, that can still change."
        }
        Text(meaning.replaceFirstChar { it.uppercase() }, color = C.text, fontSize = 13.sp)
        Text("Average mpg of each drive", color = C.dim, fontSize = 12.sp)
        AxisChart(dots, yt, { "%.0f".format(it) }, xt.first()..xt.last(), xt.map { it to "%.0f°C".format(it) }, meaning,
            height = 190.dp, ideal = good, trend = trend, trendIsRough = !enough)
        ChartKey("One drive (bigger = longer)", ideal = "Good for your car, %.0f mpg".format(good), trend = if (trend == null) null else if (enough) "Trend" else "Rough trend")
    }
}

// ------------------------------------------------------------------ health trends
@Composable
private fun TrendCard(rows: List<TrendRow>) {
    InfoCard("Car health over time") {
        TrendChart("Battery after parking", rows.map { it.t to it.restV }, "%.2f V", "%.1f V", 12.35..13.2, ideal = 12.7, "Normal, 12.35 to 13.2 V",
            { if (it < 12.0) C.red else if (it < 12.35) C.amber else C.green },
            { v -> if (v < 12.0) "Low. A healthy battery rests at about 12.7 V." else if (v < 12.35) "A little low. A healthy battery rests at about 12.7 V." else "Normal. A healthy battery rests at about 12.7 V." })
        Divider()
        TrendChart("Fuel trim", rows.map { it.t to it.trim }, "%+.1f%%", "%+.0f%%", -8.0..8.0, ideal = 0.0, "Normal, within 8%",
            { val a = kotlin.math.abs(it); if (a >= 15) C.red else if (a >= 8) C.amber else C.green },
            { v -> (if (kotlin.math.abs(v) < 8) "Normal. " else "Outside normal. ") + "The engine is ${if (v < 0) "taking away" else "adding"} %.0f%% fuel to keep the mix right. 0%% is ideal.".format(kotlin.math.abs(v)) })
        Divider()
        TrendChart("Warm-up to 80°C", rows.map { it.t to it.warm }, "%.1f min", "%.0f min", 0.0..15.0, ideal = null, "Normal, under 15 min",
            { if (it > 20) C.red else if (it > 15) C.amber else C.green },
            { v -> if (v <= 15) "Normal. Cold weather and gentle driving make it longer." else "Slower than usual. If it stays this way in mild weather, the thermostat may be stuck open." })
    }
}

@Composable
private fun Divider() = androidx.compose.foundation.layout.Box(Modifier.padding(vertical = 6.dp).fillMaxWidth().height(1.dp).background(Color.White.copy(alpha = 0.06f)))

@Composable
private fun TrendChart(
    name: String, data: List<Pair<Long, Double?>>, fmt: String, axisFmt: String, good: ClosedFloatingPointRange<Double>, ideal: Double?,
    bandName: String, colorOf: (Double) -> Color, meaning: (Double) -> String,
) {
    val pts = data.mapNotNull { (t, v) -> v?.let { t to it } }.takeLast(40)
    val last = pts.lastOrNull()?.second
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(name, color = C.text, fontSize = 14.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
        Text(last?.let { fmt.format(it) } ?: "--", color = last?.let(colorOf) ?: C.dim, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
    }
    if (last == null) { Text("Recorded from your next drives.", color = C.dim, fontSize = 12.sp); return }
    val note = meaning(last) + if (pts.size == 1) " This is the only reading so far." else ""
    Text(note, color = C.dim, fontSize = 12.sp)
    val dots = pts.mapIndexed { i, p -> ChartDot(i.toDouble(), p.second, colorOf(p.second)) }
    val trend = if (pts.size >= 5) trendOf(dots) else null
    val ticks = axisTicks(minOf(pts.minOf { it.second }, good.start), maxOf(pts.maxOf { it.second }, good.endInclusive), 3)
    val day = java.text.SimpleDateFormat("d MMM", java.util.Locale.UK)
    val n = pts.lastIndex
    val range = if (n == 0) -1.0..1.0 else -0.3..(n + 0.3)
    // One date per day the marks fall on, thinned so they don't touch.
    val days = pts.indices.groupBy { day.format(java.util.Date(pts[it].first)) }.map { (d, i) -> i.first().toDouble() to d }
    val every = (days.size + 3) / 4
    AxisChart(dots, ticks, { (if (it == 0.0) axisFmt.replace("+", "") else axisFmt).format(it) }, range, days.filterIndexed { i, _ -> i % every == 0 }, "$name. $note",
        height = 130.dp, band = good, ideal = ideal, trend = trend, trendIsRough = pts.size < 8)
    ChartKey("One drive", band = bandName, ideal = if (ideal != null) "Ideal" else null, trend = if (trend != null) "Trend" else null)
}
