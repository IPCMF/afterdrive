package app.afterdrive.ui

import androidx.compose.foundation.Canvas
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import app.afterdrive.data.Db
import app.afterdrive.data.Insights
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
    androidx.compose.foundation.layout.Box(modifier) { AndroidView({ map }, Modifier.fillMaxSize()); MapCredit() }
}

// ------------------------------------------------------------------ temperature
@Composable
private fun TempCard(pts: List<Insights.TempPoint>) {
    InfoCard("MPG and outside temperature") {
        if (pts.size < 3) { Text("Needs a few more drives (1 mile or longer).", color = C.dim, fontSize = 13.sp); return@InfoCard }
        // Mileage-weighted least squares: mpg = a + b * temp
        val w = pts.map { it.miles }
        val sw = w.sum()
        val mx = pts.indices.sumOf { w[it] * pts[it].outsideC } / sw
        val my = pts.indices.sumOf { w[it] * pts[it].mpg } / sw
        val sxx = pts.indices.sumOf { w[it] * (pts[it].outsideC - mx) * (pts[it].outsideC - mx) }
        val sxy = pts.indices.sumOf { w[it] * (pts[it].outsideC - mx) * (pts[it].mpg - my) }
        val spread = pts.maxOf { it.outsideC } - pts.minOf { it.outsideC }
        val b = if (sxx > 0) sxy / sxx else 0.0
        val enough = pts.size >= 8 && spread >= 4
        val minT = pts.minOf { it.outsideC } - 1; val maxT = pts.maxOf { it.outsideC } + 1
        val minM = (pts.minOf { it.mpg } - 3).coerceAtLeast(0.0); val maxM = pts.maxOf { it.mpg } + 3
        Canvas(Modifier.fillMaxWidth().height(170.dp)) {
            fun px(t: Double) = ((t - minT) / (maxT - minT) * size.width).toFloat()
            fun py(m: Double) = (size.height - (m - minM) / (maxM - minM) * size.height).toFloat()
            for (k in 0..3) {
                val y = size.height * k / 3f
                drawLine(C.surface2, Offset(0f, y), Offset(size.width, y), 1f)
            }
            pts.forEach { p ->
                drawCircle(C.mpg(p.mpg), (3.5f + kotlin.math.sqrt(p.miles).toFloat()).coerceAtMost(9f) * density, Offset(px(p.outsideC), py(p.mpg)))
            }
            if (enough) drawLine(C.dim, Offset(px(minT), py(my + b * (minT - mx))), Offset(px(maxT), py(my + b * (maxT - mx))),
                2f * density, pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f)))
        }
        Row(Modifier.fillMaxWidth()) {
            Text("%.0f–%.0f mpg".format(minM, maxM), color = C.dim, fontSize = 11.sp)
        }
        Row(Modifier.fillMaxWidth()) {
            Text("%.0f°C".format(minT + 1), color = C.dim, fontSize = 11.sp, modifier = Modifier.weight(1f))
            Text("outside temperature (approx.)", color = C.dim, fontSize = 11.sp)
            Text("%.0f°C".format(maxT - 1), color = C.dim, fontSize = 11.sp, modifier = Modifier.weight(1f), textAlign = androidx.compose.ui.text.style.TextAlign.End)
        }
        Text(when {
            !enough -> "Each dot is a drive, sized by distance. Once there are drives across a wider range of temperatures, this shows how much the cold costs you."
            b > 0.05 -> "Every 5°C colder costs you about %.1f mpg. Cold engines and thicker oil take more fuel; it isn't your driving.".format(b * 5)
            else -> "Temperature isn't making much difference to your mpg so far."
        }, color = C.dim, fontSize = 12.sp)
    }
}

// ------------------------------------------------------------------ health trends
@Composable
private fun TrendCard(rows: List<TrendRow>) {
    InfoCard("Car health over time") {
        TrendChart("Battery after parking", rows.map { it.t to it.restV }, "%.2f V", good = 12.35..13.2, C.dim)
        TrendChart("Fuel trim", rows.map { it.t to it.trim }, "%+.1f%%", good = -8.0..8.0, C.dim)
        TrendChart("Warm-up to 80°C", rows.map { it.t to it.warm }, "%.1f min", good = 0.0..15.0, C.dim)
    }
}

@Composable
private fun TrendChart(name: String, data: List<Pair<Long, Double?>>, fmt: String, good: ClosedFloatingPointRange<Double>, color: Color) {
    val pts = data.mapNotNull { (t, v) -> v?.let { t to it } }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(name, color = C.dim, fontSize = 13.sp, modifier = Modifier.weight(1f))
        Text(pts.lastOrNull()?.let { fmt.format(it.second) } ?: "--", color = C.text, fontSize = 14.sp, fontWeight = FontWeight.Medium)
    }
    if (pts.size < 2) {
        Text(if (pts.isEmpty()) "Recorded from your next drives." else "One reading so far.", color = C.dim, fontSize = 12.sp)
        return
    }
    val lo = minOf(pts.minOf { it.second }, good.start); val hi = maxOf(pts.maxOf { it.second }, good.endInclusive)
    val pad = (hi - lo) * 0.1
    val density = LocalDensity.current.density
    Canvas(Modifier.fillMaxWidth().height(56.dp)) {
        fun py(v: Double) = (size.height - (v - lo + pad) / (hi - lo + 2 * pad) * size.height).toFloat()
        // shaded "normal" band
        drawRect(C.green.copy(alpha = 0.08f), Offset(0f, py(good.endInclusive)),
            androidx.compose.ui.geometry.Size(size.width, py(good.start) - py(good.endInclusive)))
        val step = size.width / (pts.size - 1).coerceAtLeast(1)
        for (i in 1 until pts.size)
            drawLine(color, Offset(step * (i - 1), py(pts[i - 1].second)), Offset(step * i, py(pts[i].second)), 2f * density)
        pts.forEachIndexed { i, p -> drawCircle(if (p.second in good) color else C.amber, 2.5f * density, Offset(step * i, py(p.second))) }
    }
}
