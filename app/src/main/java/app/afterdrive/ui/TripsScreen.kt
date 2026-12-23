package app.afterdrive.ui

import android.content.res.Configuration
import android.graphics.drawable.GradientDrawable
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import app.afterdrive.data.Car
import app.afterdrive.data.Db
import app.afterdrive.data.Prefs
import app.afterdrive.data.Sample
import app.afterdrive.data.Trip
import app.afterdrive.data.TripStats
import app.afterdrive.data.Units
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.osmdroid.util.BoundingBox
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Overlay
import kotlin.math.cos
import kotlin.math.max

// ============================================================ list

@Composable
fun TripsScreen(onOpen: (Long) -> Unit, onOpenDay: (Long) -> Unit) {
    val ver by Db.version.collectAsState()
    var trips by remember { mutableStateOf<List<Trip>?>(null) }
    var lastFillT by remember { mutableStateOf(0L) }
    LaunchedEffect(ver) {
        withContext(Dispatchers.IO) { trips = Db.trips(); lastFillT = Db.lastRefuel()?.t ?: 0L }
    }
    val list = trips
    var selecting by remember { mutableStateOf(false) }
    val chosen = remember { mutableStateListOf<Long>() }
    val ctx = LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val save: () -> Unit = {
        scope.launch(Dispatchers.Main) {
            val kept = withContext(Dispatchers.IO) { app.afterdrive.service.ObdService.recorder.saveNow() }
            android.widget.Toast.makeText(ctx, if (kept) "Trip saved" else "Too short to save", android.widget.Toast.LENGTH_SHORT).show()
        }
    }
    BackHandlerCompat(selecting) { selecting = false; chosen.clear() }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(if (selecting) "${chosen.size} selected" else "Trips", color = C.text, fontSize = 22.sp,
                fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            if (selecting) {
                TextButton(onClick = { if (list != null) { if (chosen.size == list.size) chosen.clear() else { chosen.clear(); chosen.addAll(list.map { it.id }) } } }) {
                    Text(if (list != null && chosen.size == list.size) "None" else "All")
                }
                TextButton(onClick = { selecting = false; chosen.clear() }) { Text("Cancel") }
            } else if (!list.isNullOrEmpty()) {
                TextButton(onClick = { selecting = true }) { Text("Select") }
            }
        }
        when {
            list == null -> {}
            list.isEmpty() -> Text(
                "No trips yet.\n\nPick your adapter in Settings, then just drive. Trips are logged automatically.",
                color = C.dim, modifier = Modifier.padding(24.dp)
            )
            else -> LazyColumn(
                Modifier.weight(1f).fillMaxWidth(), contentPadding = androidx.compose.foundation.layout.PaddingValues(12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (!selecting) item(key = "days") { DayStrip(list, onOpenDay) }
                items(list, key = { it.id }) { t ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (selecting) Checkbox(t.id in chosen, { c -> if (c) chosen.add(t.id) else chosen.remove(t.id) },
                            colors = CheckboxDefaults.colors(checkedColor = C.red))
                        Box(Modifier.weight(1f)) {
                            TripCard(t, estimate = !selecting && t.startMs >= lastFillT, onSave = if (selecting) null else save) {
                                if (selecting) { if (t.id in chosen) chosen.remove(t.id) else chosen.add(t.id) } else onOpen(t.id)
                            }
                        }
                    }
                }
            }
        }
        if (selecting) Column(Modifier.fillMaxWidth().padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            HoldButton(if (chosen.isEmpty()) "Choose trips to delete" else "Hold to delete ${chosen.size} trip${if (chosen.size == 1) "" else "s"}",
                Modifier.fillMaxWidth(), enabled = chosen.isNotEmpty()) {
                val ids = chosen.toList()
                selecting = false; chosen.clear()
                Db.deleteTrips(ids)
            }
            Text("Routes and recorded data are removed for good.", color = C.dim, fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp))
        }
    }
}

@Composable
private fun BackHandlerCompat(enabled: Boolean, onBack: () -> Unit) =
    androidx.activity.compose.BackHandler(enabled, onBack)

@Composable
private fun TripCard(t: Trip, estimate: Boolean, onSave: (() -> Unit)?, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().raised().clickable(onClick = onClick).padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RouteThumb(TripStats.parsePreview(t.preview), Modifier.size(84.dp))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(Fmt.date(t.startMs), color = C.text, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                    Text("${Fmt.dur(t.durationMs)} · ${Fmt.miles(t.miles)} mi", color = C.dim, fontSize = 13.sp)
                }
                if (t.open && onSave != null) SaveTripButton(onConfirm = onSave)
            }
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.Bottom) {
                val mpg = t.avgMpg()
                Text("${Fmt.mpg(mpg)} mpg", color = C.mpg(mpg), fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
                Text(Fmt.money(t.costPounds()) + if (estimate) " est." else "", color = C.text, fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
            }
        }
    }
}

@Composable
private fun RouteThumb(pts: List<Pair<Double, Double>>, modifier: Modifier) {
    Canvas(modifier.inset()) {
        if (pts.size < 2) return@Canvas
        val minLat = pts.minOf { it.first }; val maxLat = pts.maxOf { it.first }
        val minLon = pts.minOf { it.second }; val maxLon = pts.maxOf { it.second }
        val k = cos(Math.toRadians((minLat + maxLat) / 2))
        val w = max((maxLon - minLon) * k, 1e-6); val h = max(maxLat - minLat, 1e-6)
        val pad = size.width * 0.12f
        val scale = minOf((size.width - pad * 2) / w, (size.height - pad * 2) / h).toFloat()
        val ox = (size.width - (w * scale).toFloat()) / 2; val oy = (size.height - (h * scale).toFloat()) / 2
        fun p(lat: Double, lon: Double) = Offset(ox + ((lon - minLon) * k * scale).toFloat(), oy + ((maxLat - lat) * scale).toFloat())
        val path = Path()
        pts.forEachIndexed { i, (la, lo) -> val o = p(la, lo); if (i == 0) path.moveTo(o.x, o.y) else path.lineTo(o.x, o.y) }
        drawPath(path, C.green, style = Stroke(size.width * 0.035f, cap = StrokeCap.Round))
        drawCircle(C.text, size.width * 0.04f, p(pts.last().first, pts.last().second))
    }
}

// ============================================================ days

fun dayStart(ms: Long): Long = java.util.Calendar.getInstance().apply {
    timeInMillis = ms; set(java.util.Calendar.HOUR_OF_DAY, 0); set(java.util.Calendar.MINUTE, 0)
    set(java.util.Calendar.SECOND, 0); set(java.util.Calendar.MILLISECOND, 0)
}.timeInMillis

private fun dayEnd(start: Long): Long = java.util.Calendar.getInstance().apply {
    timeInMillis = start; add(java.util.Calendar.DAY_OF_MONTH, 1)
}.timeInMillis

fun dayLabel(start: Long): String {
    val today = dayStart(System.currentTimeMillis())
    return when (start) {
        today -> "Today"
        dayStart(today - 3_600_000L) -> "Yesterday"
        else -> java.text.SimpleDateFormat("EEE d MMM", java.util.Locale.UK).format(java.util.Date(start))
    }
}

@Composable
private fun DayStrip(trips: List<Trip>, onOpenDay: (Long) -> Unit) {
    val days = remember(trips) { trips.groupBy { dayStart(it.startMs) }.toList().sortedByDescending { it.first } }
    Column {
        Text("By day", color = C.dim, fontSize = 13.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(start = 4.dp, bottom = 6.dp))
        LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp), contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 2.dp, vertical = 6.dp)) {
            items(days, key = { it.first }) { (day, ts) ->
                val km = ts.sumOf { it.distKm }; val l = ts.sumOf { it.litres() }
                val mpg = Units.mpg(km, l)
                Column(Modifier.raised().clickable { onOpenDay(day) }
                    .padding(horizontal = 14.dp, vertical = 10.dp)) {
                    Text(dayLabel(day), color = C.text, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                    Text("${ts.size} trip${if (ts.size == 1) "" else "s"} · ${Fmt.miles(km * Units.MI_PER_KM)} mi", color = C.dim, fontSize = 12.sp)
                    Text("${Fmt.mpg(mpg)} mpg", color = C.mpg(mpg), fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                }
            }
        }
    }
}

private class DayData(val trips: List<Trip>, val samples: List<Sample>, val breaks: Set<Int>)

/** All of a day's trips joined end to end: distance and fuel keep counting up across trips. */
private fun loadDay(start: Long): DayData {
    val end = dayEnd(start)
    val trips = Db.trips().filter { it.startMs in start until end }.sortedBy { it.startMs }
    val out = ArrayList<Sample>(); val breaks = HashSet<Int>()
    var km = 0.0; var raw = 0.0
    for (t in trips) {
        val s = Db.samples(t.id)
        if (s.isEmpty()) continue
        if (out.isNotEmpty()) breaks.add(out.size)
        s.forEach { out.add(it.copy(distKm = it.distKm + km, rawFuelL = it.rawFuelL + raw)) }
        km += s.last().distKm; raw += s.last().rawFuelL
    }
    return DayData(trips, out, breaks)
}

@Composable
fun DayDetailScreen(day: Long, onBack: () -> Unit, onOpenTrip: (Long) -> Unit) {
    val ver by Db.version.collectAsState()
    var data by remember { mutableStateOf<DayData?>(null) }
    LaunchedEffect(day, ver) { data = withContext(Dispatchers.IO) { loadDay(day) } }
    Column(Modifier.fillMaxSize()) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(4.dp)) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = C.text) }
            Text(dayLabel(day) + if (dayLabel(day).length < 10) " · " + Fmt.dateShort(day) else "", color = C.text,
                fontSize = 18.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
        }
        val d = data ?: return@Column
        if (d.trips.isEmpty()) { Text("No trips on this day.", color = C.dim, modifier = Modifier.padding(24.dp)); return@Column }
        RouteView(d.samples, d.breaks, null) {
            DayStats(d.trips)
            Spacer(Modifier.height(12.dp))
            Text("Trips", color = C.dim, fontSize = 13.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(6.dp))
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                d.trips.forEach { t -> TripCard(t, estimate = false, onSave = null) { onOpenTrip(t.id) } }
            }
        }
    }
}

@Composable
private fun DayStats(trips: List<Trip>) {
    val km = trips.sumOf { it.distKm }; val l = trips.sumOf { it.litres() }
    val scored = trips.filter { it.score >= 0 && it.distKm > 0 }
    val score = if (scored.isEmpty()) -1.0 else scored.sumOf { it.score * it.distKm } / scored.sumOf { it.distKm }
    StatTiles(listOf(
        "Trips" to "${trips.size}",
        "Distance" to "${Fmt.miles(km * Units.MI_PER_KM)} mi",
        "Driving time" to Fmt.dur(trips.sumOf { it.durationMs }),
        "Average" to "${Fmt.mpg(Units.mpg(km, l))} mpg",
        "Cost" to Fmt.money(trips.sumOf { it.costPounds() }),
        "Fuel used" to "%.2f L".format(l),
        "Idling" to Fmt.dur((trips.sumOf { it.idleSec } * 1000).toLong()),
        "Economy score" to if (score >= 0) "%.0f / 100".format(score) else "--",
    ))
}

// ============================================================ detail

@Composable
fun TripDetailScreen(id: Long, onBack: () -> Unit) {
    val ver by Db.version.collectAsState()
    var trip by remember { mutableStateOf<Trip?>(null) }
    var samples by remember { mutableStateOf<List<Sample>>(emptyList()) }
    LaunchedEffect(id, ver) {
        withContext(Dispatchers.IO) { trip = Db.trip(id); samples = Db.samples(id) }
    }
    val t = trip
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()

    Column(Modifier.fillMaxSize()) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(4.dp)) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = C.text) }
            Text(t?.let { Fmt.date(it.startMs) } ?: "", color = C.text, fontSize = 18.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f))
            IconButton(onClick = {
                val tr = trip ?: return@IconButton
                scope.launch {
                    val f = withContext(Dispatchers.IO) { writeTripCsv(ctx, tr, samples) }
                    shareFile(ctx, f)
                }
            }) { Icon(Icons.Filled.Share, "Share raw trip data", tint = C.dim) }
            IconButton(onClick = {
                scope.launch {
                    val ok = withContext(Dispatchers.IO) { app.afterdrive.service.TripRecorder.recalculate(id) }
                    android.widget.Toast.makeText(ctx, if (ok) "Trip recalculated" else "Can't recalculate a trip that's still recording",
                        android.widget.Toast.LENGTH_SHORT).show()
                }
            }) { Icon(Icons.Filled.Refresh, "Recalculate trip", tint = C.dim) }
            HoldIconButton(Icons.Filled.Delete, "Hold to delete trip") { Db.deleteTrip(id); onBack() }
        }
        if (t == null) return@Column
        val points = remember(samples) { TripStats.rolling(samples, Prefs.fuelFactor) }
        val segs = remember(samples) { TripStats.bestWorstSegments(samples, Prefs.fuelFactor) }
        var highlight by remember(samples) { mutableStateOf<IntRange?>(null) }
        RouteView(samples, emptySet(), highlight) {
            StatsGrid(t, points, samples, highlight, onBest = { highlight = if (highlight == segs.first) null else segs.first },
                onWorst = { highlight = if (highlight == segs.second) null else segs.second }, segs = segs)
            TripExtras(t, samples)
        }
    }
}

/**
 * Map + scrub graph + scrolling stats. Scrolling the stats first shrinks the map until the graph sits
 * about a quarter of the way down the screen; the graph then stays put while the stats scroll under it.
 * [breaks] = sample indices where a new trip starts (day view): lines aren't joined across them.
 */
@Composable
private fun RouteView(samples: List<Sample>, breaks: Set<Int>, highlight: IntRange?, stats: @Composable () -> Unit) {
    val factor = Prefs.fuelFactor
    val points = remember(samples, factor) { TripStats.rolling(samples, factor) }
    val idleRef = remember(samples) { TripStats.idleReference(samples) }
    var selected by remember(samples) { mutableStateOf<Int?>(null) }
    val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE

    val map: @Composable (Modifier) -> Unit = { m ->
        if (samples.any { it.lat != 0.0 }) TripMap(samples, points, breaks, selected, highlight, m)
        else Box(m.background(C.surface2), contentAlignment = Alignment.Center) { Text("No GPS for this trip", color = C.dim) }
    }
    val graph: @Composable () -> Unit = {
        Column(Modifier.padding(start = 12.dp, end = 12.dp, top = 8.dp)) {
            Legend()
            Spacer(Modifier.height(6.dp))
            Box(Modifier.fillMaxWidth().height(170.dp)) {
                MpgGraph(samples, points, breaks, selected, highlight, { selected = it }, Modifier.fillMaxSize())
                val sel = selected
                val onRight = sel == null || sel < samples.size * 0.62
                ScrubBox(samples, points, idleRef, sel,
                    Modifier.align(if (onRight) Alignment.BottomEnd else Alignment.BottomStart).padding(horizontal = 36.dp, vertical = 24.dp))
            }
            Text("Line: mpg · Shaded: speed · C = clutch-in coasting · CFC = coasting, fuel cut",
                color = C.dim, fontSize = 10.sp, modifier = Modifier.padding(top = 2.dp))
        }
    }
    val statsCol: @Composable (Modifier) -> Unit = { m ->
        Column(m.verticalScroll(rememberScrollState()).padding(12.dp)) { stats() }
    }

    if (landscape) {
        Row(Modifier.fillMaxSize()) {
            map(Modifier.weight(1f).fillMaxHeight())
            Column(Modifier.weight(1f).fillMaxHeight()) { graph(); statsCol(Modifier.weight(1f).fillMaxWidth()) }
        }
        return
    }
    val density = LocalDensity.current
    val screenH = LocalConfiguration.current.screenHeightDp
    val maxPx = with(density) { 280.dp.toPx() }
    // Header row is ~56dp: stop shrinking when the graph's top is at ~25% of the screen.
    val minPx = with(density) { (screenH * 0.25f - 56f).coerceAtLeast(90f).dp.toPx() }.coerceAtMost(maxPx)
    var mapPx by remember { mutableFloatStateOf(maxPx) }
    val conn = remember(minPx, maxPx) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                val dy = available.y
                if (dy < 0 && mapPx > minPx) {
                    val n = (mapPx + dy).coerceAtLeast(minPx); val used = n - mapPx; mapPx = n
                    return Offset(0f, used)
                }
                return Offset.Zero
            }
            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                val dy = available.y
                if (dy > 0 && mapPx < maxPx) {
                    val n = (mapPx + dy).coerceAtMost(maxPx); val used = n - mapPx; mapPx = n
                    return Offset(0f, used)
                }
                return Offset.Zero
            }
        }
    }
    Column(Modifier.fillMaxSize().nestedScroll(conn)) {
        map(Modifier.fillMaxWidth().height(with(density) { mapPx.toDp() }))
        graph()
        statsCol(Modifier.weight(1f).fillMaxWidth())
    }
}

private fun clockTime(ms: Long) = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.UK).format(java.util.Date(ms))

/** The scrubbed point: time, miles, speed and mpg stacked top to bottom. */
@Composable
private fun ScrubBox(s: List<Sample>, p: List<TripStats.Point>, idleRef: DoubleArray, sel: Int?, modifier: Modifier) {
    val box = modifier.clip(RoundedCornerShape(10.dp)).background(C.bg.copy(alpha = 0.72f)).padding(horizontal = 8.dp, vertical = 5.dp)
    val i = sel?.coerceIn(0, s.lastIndex)
    if (i == null || s.isEmpty()) {
        Text("Drag the graph", color = C.dim, fontSize = 11.sp, modifier = box)
        return
    }
    val x = s[i]; val pt = p[i]
    val (mpgText, mpgColor) = when {
        pt.stopped -> (when { x.speedKmh >= 2 -> "slow"; x.rpm > 300 -> "idle"; else -> "off" }) to C.dim
        pt.coasting -> "CFC" to C.blue
        pt.clutch || TripStats.isClutchCoast(x, idleRef[i]) -> "C" to CLUTCH
        else -> "%.1f mpg".format(pt.mpg) to C.mpg(pt.mpg)
    }
    Column(box, horizontalAlignment = Alignment.End) {
        val st = { c: androidx.compose.ui.graphics.Color -> androidx.compose.ui.text.TextStyle(color = c, fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold, fontFamily = FontFamily.Monospace, textAlign = TextAlign.End) }
        Text(clockTime(x.t), style = st(C.text))
        Text("%.2f mi".format(x.distKm * Units.MI_PER_KM), style = st(C.text))
        Text("%.0f mph".format(x.speedKmh * Units.MI_PER_KM), style = st(C.text))
        Text(mpgText, style = st(mpgColor))
    }
}

private val CLUTCH = androidx.compose.ui.graphics.Color(0xFF9FD4FF)

private fun pointColor(p: TripStats.Point) = when {
    p.stopped -> C.dim
    p.coasting -> C.blue
    p.clutch -> CLUTCH
    else -> C.mpg(p.mpg)
}

/** Continuous red → amber → green blend for mpg (scaled to the car's good mpg), so the route reads as a gradient. */
private fun smoothColor(p: TripStats.Point): Int {
    if (p.stopped) return C.dim.toArgb()
    if (p.coasting) return C.blue.toArgb()
    if (p.clutch) return CLUTCH.toArgb()
    fun lerp(a: androidx.compose.ui.graphics.Color, b: androidx.compose.ui.graphics.Color, f: Double) =
        androidx.compose.ui.graphics.lerp(a, b, f.toFloat().coerceIn(0f, 1f)).toArgb()
    val lo = Car.mpgAt(0.455); val mid = Car.mpgAt(0.636); val hi = Car.mpgAt(0.82)
    return if (p.mpg < mid) lerp(C.red, C.amber, (p.mpg - lo) / (mid - lo)) else lerp(C.amber, C.green, (p.mpg - mid) / (hi - mid))
}

@Composable
private fun Legend() {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        listOf(C.green to "%.0f+".format(Car.mpgAt(0.82)), C.amber to "%.0f".format(Car.mpgAt(0.636)), C.red to "%.0f-".format(Car.mpgAt(0.455)), C.blue to "CFC", CLUTCH to "C", C.dim to "slow").forEach { (c, l) ->
            Row(verticalAlignment = Alignment.CenterVertically) { Dot(c); Text(" $l", color = C.dim, fontSize = 11.sp) }
        }
    }
}

@Composable
private fun MpgGraph(s: List<Sample>, p: List<TripStats.Point>, breaks: Set<Int>, sel: Int?, highlight: IntRange?, onSel: (Int) -> Unit, modifier: Modifier) {
    if (s.size < 2) { Box(modifier); return }
    val maxSpeed = max(s.maxOf { it.speedKmh }, 30.0)
    val gutter = with(androidx.compose.ui.platform.LocalDensity.current) { 30.dp.toPx() }
    val measurer = androidx.compose.ui.text.rememberTextMeasurer()
    fun idx(x: Float, w: Float) = (((x - gutter) / (w - 2 * gutter)) * (s.size - 1)).toInt().coerceIn(0, s.lastIndex)
    Canvas(
        modifier.inset()
            .pointerInput(s) {
                detectTapGestures { onSel(idx(it.x, size.width.toFloat())) }
            }
            .pointerInput(s) {
                detectHorizontalDragGestures { change, _ -> onSel(idx(change.position.x, size.width.toFloat())) }
            }
    ) {
        // Room for the numbers: mpg on the left, speed on the right, clock times below.
        val l = gutter; val w = size.width - gutter; val h = size.height - 18.dp.toPx()
        val n = s.size
        fun x(i: Int) = l + i.toFloat() / (n - 1) * (w - l)
        fun label(t: String, x: Float, y: Float, end: Boolean = false, mid: Boolean = false) {
            val m = measurer.measure(t, androidx.compose.ui.text.TextStyle(color = C.dim, fontSize = 10.sp), maxLines = 1)
            drawText(m, topLeft = Offset(x - (if (end) m.size.width.toFloat() else if (mid) m.size.width / 2f else 0f), y - m.size.height / 2f))
        }
        val area = Path().apply {
            moveTo(l, h)
            for (i in 0 until n) lineTo(x(i), h - (s[i].speedKmh / maxSpeed * h * 0.9).toFloat())
            lineTo(w, h); close()
        }
        drawPath(area, C.text.copy(alpha = 0.06f))
        for (g in listOf(25.0, 50.0, 75.0)) {
            val y = h - (g / 100.0 * h).toFloat()
            drawLine(C.off, Offset(l, y), Offset(w, y), 1f)
            label("%.0f".format(g), l - 5.dp.toPx(), y, end = true)
        }
        label("mpg", l - 5.dp.toPx(), 9.dp.toPx(), end = true)
        label("mph", w + 5.dp.toPx(), 9.dp.toPx())
        val maxMph = maxSpeed * 0.621371; val mphStep = if (maxMph > 45) 20 else 10
        for (v in mphStep..maxMph.toInt() step mphStep) {
            val y = h - (v / maxMph * h * 0.9).toFloat()
            if (y > 20.dp.toPx()) label("$v", w + 5.dp.toPx(), y)
        }
        drawLine(C.off, Offset(l, h), Offset(w, h), 1f)
        val clock = java.text.SimpleDateFormat("HH:mm", java.util.Locale.UK); val ty = h + 9.dp.toPx()
        label(clock.format(java.util.Date(s.first().t)), l, ty)
        label(clock.format(java.util.Date(s[n / 2].t)), x(n / 2), ty, mid = true)
        label(clock.format(java.util.Date(s.last().t)), w, ty, end = true)
        for (b in breaks) drawLine(C.dim.copy(alpha = 0.5f), Offset(x(b), 0f), Offset(x(b), h), 2f)
        highlight?.let { r -> drawRect(C.text.copy(alpha = 0.07f), Offset(x(r.first), 0f), androidx.compose.ui.geometry.Size(x(r.last) - x(r.first), h)) }
        for (i in 1 until n) {
            if (i in breaks) continue
            val a = p[i - 1]; val b = p[i]
            if (a.stopped || b.stopped) continue      // below 10 km/h: no mpg line, just the speed shading
            val faded = highlight != null && i !in highlight
            drawLine(pointColor(b).copy(alpha = if (faded) 0.2f else 1f), Offset(x(i - 1), h - (a.mpg / 100.0 * h).toFloat()),
                Offset(x(i), h - (b.mpg / 100.0 * h).toFloat()), 4f, cap = StrokeCap.Round)
        }
        sel?.let { i -> drawLine(C.text, Offset(x(i), 0f), Offset(x(i), h), 2f) }
    }
}

@Composable
private fun StatTiles(items: List<Pair<String, String>>, clicks: Map<String, () -> Unit> = emptyMap(), active: String? = null) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items.chunked(2).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { (k, v) ->
                    val click = clicks[k]
                    Column(Modifier.weight(1f)
                        .let { if (k == active) it.inset(12.dp) else it.raised(12.dp, 3.dp) }
                        .let { if (click != null) it.clickable(onClick = click) else it }.padding(10.dp)) {
                        Text(k + if (click != null) (if (k == active) "  ●" else "  ›") else "",
                            color = if (k == active) C.chipText else C.dim, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                        Text(v, color = C.text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
                if (row.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun StatsGrid(t: Trip, points: List<TripStats.Point>, samples: List<Sample>, highlight: IntRange? = null,
                      onBest: () -> Unit = {}, onWorst: () -> Unit = {}, segs: Pair<IntRange?, IntRange?> = null to null) {
    val coast = TripStats.coastingShare(points)
    StatTiles(listOf(
        "Distance" to "${Fmt.miles(t.miles)} mi",
        "Time" to Fmt.dur(t.durationMs),
        "Average" to "${Fmt.mpg(t.avgMpg())} mpg",
        "Cost" to Fmt.money(t.costPounds()),
        "Best ½ mile" to "${Fmt.mpg(t.bestMpg)} mpg",
        "Worst ½ mile" to "${Fmt.mpg(t.worstMpg)} mpg",
        "Fuel used" to "%.2f L".format(t.litres()),
        "Price used" to "%.1fp/L".format(t.pricePpl),
        "Max coolant" to if (t.maxCoolant > -50) "%.0f°C".format(t.maxCoolant) else "--",
        "Max RPM" to "%.0f".format(t.maxRpm),
        "Idling" to Fmt.dur((t.idleSec * 1000).toLong()),
        "Coasting in gear" to "%.0f%% (zero fuel)".format(coast * 100),
        "Clutch-in coasting" to "%.0f%% (idle fuel)".format(clutchShare(samples) * 100),
        "Economy score" to if (t.score >= 0) "%.0f / 100".format(t.score) else "--",
        "Cold revving" to "%.0f s".format(t.coldHardSec),
    ), clicks = buildMap {
        if (segs.first != null) put("Best ½ mile", onBest)
        if (segs.second != null) put("Worst ½ mile", onWorst)
    }, active = when (highlight) { null -> null; segs.first -> "Best ½ mile"; segs.second -> "Worst ½ mile"; else -> null })
}

/**
 * Draws the route as one thin line whose colour blends smoothly from point to point.
 * While scrubbing a stretch the route covers twice (there and back), everything except a short
 * window around the cursor fades out so it's clear which pass you're on.
 */
private class RouteOverlay(private val density: Float) : Overlay() {
    var pts: Array<GeoPoint?> = emptyArray()
    var colors = IntArray(0)
    var joined = BooleanArray(0)      // joined[i]: draw a segment from i-1 to i
    var focus: IntRange? = null
    private val line = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        style = android.graphics.Paint.Style.STROKE; strokeCap = android.graphics.Paint.Cap.ROUND
        strokeJoin = android.graphics.Paint.Join.ROUND; strokeWidth = 3.2f * density
    }
    private val casing = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        style = android.graphics.Paint.Style.STROKE; strokeCap = android.graphics.Paint.Cap.ROUND
        strokeJoin = android.graphics.Paint.Join.ROUND; strokeWidth = 5.6f * density; color = 0xCC000000.toInt()
    }

    override fun draw(c: android.graphics.Canvas, mapView: MapView, shadow: Boolean) {
        if (shadow || pts.size < 2) return
        val proj = mapView.projection
        val xy = FloatArray(pts.size * 2); val tmp = android.graphics.Point()
        for (i in pts.indices) { val g = pts[i] ?: continue; proj.toPixels(g, tmp); xy[2 * i] = tmp.x.toFloat(); xy[2 * i + 1] = tmp.y.toFloat() }
        val f = focus
        for (pass in 0..1) for (i in 1 until pts.size) {
            if (!joined[i]) continue
            val dim = f != null && i !in f
            if (pass == 0) { if (dim) continue; c.drawLine(xy[2 * i - 2], xy[2 * i - 1], xy[2 * i], xy[2 * i + 1], casing) }
            else {
                line.color = colors[i]; line.alpha = if (dim) 60 else 255
                c.drawLine(xy[2 * i - 2], xy[2 * i - 1], xy[2 * i], xy[2 * i + 1], line)
            }
        }
    }
}

/** Metres between two samples (flat-earth approximation, fine at these distances). */
private fun metres(a: Sample, b: Sample): Double {
    val k = cos(Math.toRadians(a.lat))
    val dy = (a.lat - b.lat) * 111_320.0; val dx = (a.lon - b.lon) * 111_320.0 * k
    return kotlin.math.sqrt(dx * dx + dy * dy)
}

/** If the route passes the cursor's spot more than once, the indices ~300 m either side of the cursor. */
private fun overlapFocus(s: List<Sample>, i: Int): IntRange? {
    val here = s[i]
    if (here.lat == 0.0) return null
    val overlapped = s.indices.any { j -> kotlin.math.abs(s[j].distKm - here.distKm) > 0.5 && s[j].lat != 0.0 && metres(s[j], here) < 35 }
    if (!overlapped) return null
    var a = i; while (a > 0 && here.distKm - s[a - 1].distKm <= 0.3) a--
    var b = i; while (b < s.lastIndex && s[b + 1].distKm - here.distKm <= 0.3) b++
    return a..b
}

@Composable
private fun TripMap(s: List<Sample>, p: List<TripStats.Point>, breaks: Set<Int>, sel: Int?, highlight: IntRange?, modifier: Modifier) {
    val ctx = LocalContext.current
    val density = LocalDensity.current.density
    val map = remember {
        newMap(ctx)
    }
    val route = remember { RouteOverlay(density) }
    val marker = remember {
        Marker(map).apply {
            icon = GradientDrawable().apply {
                shape = GradientDrawable.OVAL; setColor(C.text.toArgb()); setStroke(6, C.bg.toArgb()); setSize(36, 36)
            }
            setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
            setInfoWindow(null)
        }
    }
    DisposableEffect(Unit) {
        map.onResume()
        onDispose { map.onPause(); map.onDetach() }
    }
    LaunchedEffect(s, p) {
        map.overlays.clear()
        val valid = BooleanArray(s.size) { s[it].lat != 0.0 || s[it].lon != 0.0 }
        if (valid.count { it } < 2) return@LaunchedEffect
        route.pts = Array(s.size) { if (valid[it]) GeoPoint(s[it].lat, s[it].lon) else null }
        // Blend each point's colour with its neighbours (±4 s) for a smooth gradient.
        val raw = IntArray(s.size) { smoothColor(p[it]) }
        route.colors = IntArray(s.size) { i ->
            var r = 0; var g = 0; var b = 0; var n = 0
            for (j in (i - 4).coerceAtLeast(0)..(i + 4).coerceAtMost(s.lastIndex)) {
                if (j in breaks && j > i) break
                val c = raw[j]; r += (c shr 16) and 0xFF; g += (c shr 8) and 0xFF; b += c and 0xFF; n++
            }
            android.graphics.Color.rgb(r / n, g / n, b / n)
        }
        route.joined = BooleanArray(s.size) { i ->
            i > 0 && valid[i] && valid[i - 1] && i !in breaks && s[i].t - s[i - 1].t < 60_000
        }
        route.focus = null
        map.overlays.add(route)
        map.overlays.add(marker)
        val box = BoundingBox.fromGeoPointsSafe(route.pts.filterNotNull())
        if (map.width > 0) map.zoomToBoundingBox(box, false, 60)
        else map.addOnFirstLayoutListener { _, _, _, _, _ -> map.zoomToBoundingBox(box, false, 60) }
        map.invalidate()
    }
    // Best / worst half mile: fade the rest of the route and zoom to that stretch.
    LaunchedEffect(highlight, s) {
        route.focus = highlight
        val r = highlight
        if (r != null) {
            val pts = r.mapNotNull { i -> s.getOrNull(i)?.takeIf { it.lat != 0.0 }?.let { GeoPoint(it.lat, it.lon) } }
            if (pts.size >= 2 && map.width > 0) map.zoomToBoundingBox(BoundingBox.fromGeoPointsSafe(pts), true, 80)
        }
        map.invalidate()
    }
    LaunchedEffect(sel) {
        val i = sel ?: return@LaunchedEffect
        if (i in s.indices && (s[i].lat != 0.0 || s[i].lon != 0.0)) {
            marker.position = GeoPoint(s[i].lat, s[i].lon)
            route.focus = withContext(Dispatchers.Default) { overlapFocus(s, i) } ?: highlight
            map.invalidate()
        }
    }
    androidx.compose.foundation.layout.Box(modifier.clipToBounds()) { AndroidView({ map }, Modifier.fillMaxSize()); MapCredit(map) }
}

/** Every recorded sample of a trip as CSV, for analysis. */
private fun writeTripCsv(ctx: android.content.Context, t: Trip, s: List<Sample>): java.io.File {
    val dir = java.io.File(ctx.getExternalFilesDir(null) ?: ctx.filesDir, "debug").apply { mkdirs() }
    val f = java.io.File(dir, "afterdrive-trip-${t.id}-" +
        java.text.SimpleDateFormat("yyyyMMdd-HHmm", java.util.Locale.UK).format(t.startMs) + ".csv")
    f.bufferedWriter().use { w ->
        w.write("# trip ${t.copy(preview = null)}\n# factor=${Prefs.fuelFactor}\n")
        w.write("t_ms,lat,lon,speed_kmh,rpm,coolant_c,raw_fuel_l,dist_km,inst_mpg,map_kpa,fuel_status,lambda,load_pct,coasting,iat_c,maf_gs,trim_pct,raw_lps\n")
        s.forEach { x ->
            w.write("${x.t},${x.lat},${x.lon},${x.speedKmh},${x.rpm},${x.coolant},${x.rawFuelL},${x.distKm},${x.instMpg}," +
                "${x.mapKpa},${x.fuelStatus},${x.lambda},${x.load},${if (x.coasting) 1 else 0},${x.iatC},${x.mafGs},${x.trimPct},${x.rawLps}\n")
        }
    }
    app.afterdrive.data.DebugRecorder.makeVisible(ctx, f)
    return f
}

private fun clutchShare(s: List<Sample>): Double {
    var moving = 0.0; var clutch = 0.0
    val idleRef = TripStats.idleReference(s)
    for (i in 1 until s.size) {
        val dt = ((s[i].t - s[i - 1].t) / 1000.0).coerceIn(0.0, 5.0)
        if (s[i].speedKmh >= 3) moving += dt
        if (TripStats.isClutchCoast(s[i], idleRef[i])) clutch += dt
    }
    return if (moving > 0) clutch / moving else 0.0
}
