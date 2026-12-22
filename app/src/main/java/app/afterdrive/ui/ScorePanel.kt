package app.afterdrive.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.afterdrive.data.Db
import app.afterdrive.data.Prefs
import app.afterdrive.data.TripStats
import app.afterdrive.service.TripRecorder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Distance-weighted economy score for a period, with per-category scores and one tip. */
data class ScoreSummary(val overall: TripStats.Score?, val trips: Int, val miles: Double, val mpg: Double? = null)

fun loadScoreSummary(period: Period): ScoreSummary {
    val since = period.sinceMs()
    val trips = Db.closedTripsSince(since).filter { it.miles >= 0.2 }
        .let { if (period == Period.LAST_DRIVE) it.take(1) else it }
    if (trips.isEmpty()) return ScoreSummary(null, 0, 0.0)
    val f = Prefs.fuelFactor
    val scored = trips.map { t ->
        val s = Db.samples(t.id)
        val sc = TripStats.score(t, s, f)
        if (t.score < 0) { TripRecorder.applyScore(t, s); Db.updateTrip(t.id, t, notify = false) }
        t to sc
    }
    val miles = scored.sumOf { it.first.miles }
    val w = miles.coerceAtLeast(0.01)
    fun avg(sel: (TripStats.Score) -> Double) = scored.sumOf { sel(it.second) * it.first.miles } / w
    val overall = TripStats.Score(
        avg { it.total }, avg { it.mpgPts }, avg { it.idlePts }, avg { it.rpmPts }, avg { it.coastPts }, avg { it.coldPts },
        avg { it.idleShare }, avg { it.highRpmShare }, avg { it.coastShare }, avg { it.coldHardSec },
        avg { it.clutchShare },
    )
    val km = trips.sumOf { it.distKm }
    val mpg = if (km > 0.3) app.afterdrive.data.Units.mpg(km, trips.sumOf { it.rawFuelL } * f) else null
    return ScoreSummary(overall, trips.size, miles, mpg)
}

private fun scoreColor(v: Double): Color = when {
    v >= 80 -> C.green
    v >= 60 -> C.amber
    else -> C.red
}

private fun grade(v: Double) = when {
    v >= 90 -> "Excellent"
    v >= 80 -> "Great"
    v >= 70 -> "Good"
    v >= 60 -> "Fair"
    else -> "Needs work"
}

private data class Category(val name: String, val score: Double, val detail: String, val tip: String)

private fun categories(o: TripStats.Score) = listOf(
    Category("MPG", o.mpgPts / 55 * 100, "average mpg vs a %.0f mpg target".format(app.afterdrive.data.Car.goodMpg),
        "Short cold trips hurt MPG most. Combine errands where you can."),
    Category("Idling", o.idlePts / 5 * 100, "%.0f%% of time stopped".format(o.idleShare * 100),
        "Switch off if you'll be stopped for more than a minute."),
    Category("Warm-up", o.coldPts / 15 * 100, "%.0f s hard revving cold".format(o.coldHardSec),
        "Keep it under %,.0f rpm until the COLD badge goes.".format(TripStats.COLD_RPM)),
    Category("Revs", o.rpmPts / 10 * 100, "%.0f%% above %,.0f rpm".format(o.highRpmShare * 100, TripStats.HIGH_RPM),
        "Change up earlier. Most small engines are happiest under 2,500 rpm."),
    Category("Coasting", o.coastPts / 15 * 100,
        "%.0f%% in gear (free) · %.0f%% clutch in (burns idle fuel)".format(o.coastShare * 100, o.clutchShare * 100),
        if (o.clutchShare > o.coastShare) "Coast in gear, not with the clutch in: in gear the engine uses zero fuel."
        else "Lift off early in gear for junctions: the engine uses no fuel then."),
)

@Composable
fun ScorePanel(modifier: Modifier, horizontal: Boolean, period: Period, label: String, onClick: () -> Unit) {
    val ver by Db.version.collectAsState()
    var sum by remember { mutableStateOf<ScoreSummary?>(null) }
    LaunchedEffect(ver, period) { sum = withContext(Dispatchers.IO) { loadScoreSummary(period) } }
    val s = sum
    Column(
        modifier.raised().clickable(onClick = onClick).padding(14.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Driving score", color = C.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            Text(label, color = C.chipText, fontSize = 12.sp,
                modifier = Modifier.raised(20.dp, 3.dp).padding(horizontal = 12.dp, vertical = 5.dp))
        }
        val o = s?.overall
        if (o == null) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(if (s == null) "" else "No drives in this period yet.", color = C.dim)
            }
            return@Column
        }
        val cats = categories(o)
        val main: @Composable (Modifier) -> Unit = { m -> BigScore(o.total, s.trips, s.miles, s.mpg, m) }
        val side: @Composable (Modifier) -> Unit = { m ->
            Column(m, verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterVertically)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    cats.forEach { CategoryDial(it, Modifier.weight(1f)) }
                }
            }
        }
        if (horizontal) Row(Modifier.fillMaxSize()) {
            main(Modifier.weight(1f).fillMaxHeight()); Spacer(Modifier.width(12.dp)); side(Modifier.weight(1.4f).fillMaxHeight())
        } else Column(Modifier.fillMaxSize()) {
            main(Modifier.weight(1f).fillMaxWidth()); Spacer(Modifier.height(8.dp)); side(Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun BigScore(score: Double, trips: Int, miles: Double, mpg: Double?, modifier: Modifier) {
    val color = scoreColor(score)
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.fillMaxHeight().aspectRatio(1f, matchHeightConstraintsFirst = true), contentAlignment = Alignment.Center) {
            Canvas(Modifier.fillMaxSize().padding(2.dp)) { instrumentDial(score, color, big = true) }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Spacer(Modifier.height(6.dp))
                Text("%.0f".format(score), color = C.text, fontSize = 44.sp, fontWeight = FontWeight.SemiBold)
                Text(grade(score), color = color, fontSize = 13.sp, fontWeight = FontWeight.Medium)
            }
        }
        Spacer(Modifier.width(18.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            ScoreFact("$trips", if (trips == 1) "drive" else "drives", C.text)
            ScoreFact(Fmt.miles(miles), "miles", C.text)
            ScoreFact(mpg?.let { "%.1f".format(it) } ?: "--", "mpg", mpg?.let { C.mpg(it) } ?: C.text)
        }
    }
}

@Composable
private fun ScoreFact(value: String, unit: String, color: Color) {
    Row(verticalAlignment = Alignment.Bottom) {
        Text(value, color = color, fontSize = 24.sp, fontWeight = FontWeight.SemiBold)
        Text("  $unit", color = C.dim, fontSize = 14.sp, modifier = Modifier.padding(bottom = 4.dp))
    }
}

@Composable
private fun CategoryDial(c: Category, modifier: Modifier) {
    val color = scoreColor(c.score)
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(50.dp), contentAlignment = Alignment.Center) {
            Canvas(Modifier.fillMaxSize()) { instrumentDial(c.score, color, big = false) }
            Text("%.0f".format(c.score), color = C.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        }
        Spacer(Modifier.height(4.dp))
        Text(c.name, color = C.dim, fontSize = 11.sp, textAlign = TextAlign.Center, maxLines = 1)
    }
}

/**
 * Instrument-cluster style 0–100 dial: a 270° sweep open at the bottom, tick marks every 5 (longer every
 * 10), the value lit in colour along the track, and a bright pointer at the value.
 */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.instrumentDial(value: Double, color: Color, big: Boolean) {
    val d = minOf(size.width, size.height)
    val c = Offset(size.width / 2, size.height / 2)
    val st = d * (if (big) 0.045f else 0.075f)
    val r = d / 2 - st / 2
    val start = 135f; val sweep = 270f
    val frac = (value / 100.0).toFloat().coerceIn(0f, 1f)
    val tl = Offset(c.x - r, c.y - r); val sz = Size(r * 2, r * 2)
    // The face: a raised disc with a soft shadow around it.
    val face = r - st * (if (big) 3.4f else 1.9f)
    if (big) {
        drawCircle(Brush.radialGradient(0.78f to Color.Black.copy(alpha = 0.55f), 1f to Color.Transparent,
            center = c + Offset(0f, face * 0.07f), radius = face * 1.24f), face * 1.24f, c + Offset(0f, face * 0.07f))
        drawCircle(Brush.linearGradient(listOf(Color(0xFF29292D), Color(0xFF17171A)), c - Offset(face, face), c + Offset(face, face)), face, c)
        drawCircle(Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.12f), Color.Transparent), c.y - face, c.y + face * 0.4f), face, c, style = Stroke(d * 0.005f))
    }
    // The track: a groove, with the value laid into it.
    drawArc(Color(0xFF2A2A2E), start, sweep, false, tl, sz, style = Stroke(st * 1.25f, cap = StrokeCap.Round))
    drawArc(Color(0xFF0E0E0F), start, sweep, false, tl, sz, style = Stroke(st * 1.05f, cap = StrokeCap.Round))
    val lift = androidx.compose.ui.graphics.lerp(color, Color.White, 0.22f); val deep = androidx.compose.ui.graphics.lerp(color, Color.Black, 0.22f)
    drawArc(Brush.linearGradient(listOf(deep, color, lift), Offset(c.x - r, c.y + r), Offset(c.x + r, c.y - r)),
        start, (sweep * frac).coerceAtLeast(0.5f), false, tl, sz, style = Stroke(st * 0.85f, cap = StrokeCap.Round))
    val steps = if (big) 20 else 10
    for (i in 0..steps) {
        val f = i.toFloat() / steps
        val major = if (big) i % 2 == 0 else i % 5 == 0
        val ang = Math.toRadians((start + sweep * f).toDouble())
        val r1 = r - st * 1.4f
        val r2 = r1 - d * (if (major) (if (big) 0.06f else 0.09f) else (if (big) 0.03f else 0.05f))
        val lit = f <= frac + 0.001f
        val col = if (lit) color.copy(alpha = if (major) 0.95f else 0.6f) else C.dim.copy(alpha = if (major) 0.55f else 0.25f)
        drawLine(col, Offset(c.x + r1 * kotlin.math.cos(ang).toFloat(), c.y + r1 * kotlin.math.sin(ang).toFloat()),
            Offset(c.x + r2 * kotlin.math.cos(ang).toFloat(), c.y + r2 * kotlin.math.sin(ang).toFloat()),
            d * (if (major) 0.012f else 0.007f), cap = StrokeCap.Round)
    }
    // pointer: a white dot riding the track at the value
    val pa = Math.toRadians((start + sweep * frac).toDouble())
    val pp = Offset(c.x + r * kotlin.math.cos(pa).toFloat(), c.y + r * kotlin.math.sin(pa).toFloat())
    drawCircle(Color.Black.copy(alpha = 0.45f), st * 0.98f, pp + Offset(0f, st * 0.12f))
    drawCircle(Brush.linearGradient(listOf(Color.White, Color(0xFFC4C4C9)), pp - Offset(st, st), pp + Offset(st, st)), st * 0.78f, pp)
}
