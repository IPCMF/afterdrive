package app.afterdrive.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.afterdrive.data.Insights
import app.afterdrive.data.Insights.Level
import app.afterdrive.data.Sample
import app.afterdrive.data.Trip
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private data class Extras(
    val health: Insights.Health,
    val typicalWarm: Double?,
    val gears: Insights.Gears,
    val route: List<Trip>,
)

/** Car health, gears and same-route comparison, shown under a trip's stats. */
@Composable
fun TripExtras(t: Trip, samples: List<Sample>) {
    var x by remember(t.id, samples) { mutableStateOf<Extras?>(null) }
    LaunchedEffect(t.id, samples) {
        x = withContext(Dispatchers.IO) {
            val h = Insights.health(t, samples, app.afterdrive.data.Db.restVolts(t.id))
            Extras(h, h.startCoolant?.let { Insights.typicalWarmUp(it, t.id) }, Insights.gears(samples),
                if (t.open) emptyList() else Insights.sameRoute(t))
        }
    }
    val e = x ?: return
    Spacer(Modifier.height(10.dp))
    HealthCard(e.health, e.typicalWarm)
    Spacer(Modifier.height(10.dp))
    GearCard(e.gears)
    if (e.route.isNotEmpty()) {
        Spacer(Modifier.height(10.dp))
        RouteCard(t, e.route)
    }
}

@Composable
fun InfoCard(title: String, trailing: String? = null, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(C.surface).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, color = C.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            if (trailing != null) Text(trailing, color = C.dim, fontSize = 13.sp)
        }
        content()
    }
}

fun levelColor(l: Level): Color = when (l) {
    Level.GOOD -> C.green; Level.WATCH -> C.amber; Level.CHECK -> C.red; Level.UNKNOWN -> C.off
}

@Composable
fun HealthRow(name: String, value: String, note: String?, level: Level) {
    Row(verticalAlignment = Alignment.Top) {
        Box(Modifier.padding(top = 6.dp)) { Dot(levelColor(level)) }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Row {
                Text(name, color = C.dim, fontSize = 13.sp, modifier = Modifier.weight(1f))
                Text(value, color = C.text, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            }
            if (note != null) Text(note, color = C.dim, fontSize = 12.sp)
        }
    }
}

private fun v(x: Double?) = x?.let { "%.1f V".format(it) }

@Composable
private fun HealthCard(h: Insights.Health, typicalWarm: Double?) {
    val bat = Insights.batteryLevel(h)
    val warm = Insights.warmLevel(h, typicalWarm)
    val trim = Insights.trimLevel(h)
    val worst = listOf(bat, warm, trim).maxByOrNull { it.ordinal.let { o -> if (it == Level.UNKNOWN) -1 else o } } ?: Level.UNKNOWN
    InfoCard("Car health", when (worst) { Level.GOOD -> "All normal"; Level.WATCH -> "Keep an eye"; Level.CHECK -> "Worth checking"; else -> null }) {
        // Battery
        val parts = listOfNotNull(v(h.startV)?.let { "start $it" }, v(h.chargeAvgV)?.let { "driving $it" }, v(h.restV)?.let { "parked $it" })
        HealthRow("Battery", parts.firstOrNull { it.startsWith("parked") }?.removePrefix("parked ") ?: v(h.chargeAvgV) ?: v(h.startV) ?: "--",
            when {
                parts.isEmpty() -> "Recorded from the next drive on."
                bat == Level.CHECK && h.restV != null && h.restV < 12.0 -> parts.joinToString(" · ") + ". Low after parking: the battery may be failing."
                bat == Level.CHECK -> parts.joinToString(" · ") + ". Charging voltage out of range: the alternator should be checked."
                bat == Level.WATCH -> parts.joinToString(" · ") + ". A bit low. Short trips in winter drain it; watch the trend."
                h.restV == null -> parts.joinToString(" · ") + ". Parked voltage is read a minute after switch-off."
                else -> parts.joinToString(" · ")
            }, bat)
        // Warm-up
        HealthRow("Warm-up", when {
            h.startedWarm -> "Started warm"
            h.warmUpMin != null -> "%.1f min".format(h.warmUpMin)
            h.neverWarmed -> "Never warm"
            else -> "--"
        }, when {
            h.startedWarm -> "Engine was already at %.0f°C.".format(h.startCoolant)
            h.neverWarmed -> "Stayed below 80°C (max %.0f°C). If this keeps happening the thermostat may be stuck open, which costs mpg.".format(h.maxCoolant)
            h.warmUpMin != null -> "To 80°C from %.0f°C".format(h.startCoolant) + (typicalWarm?.let { " · usually %.1f min from a similar start".format(it) } ?: "") +
                if (warm == Level.WATCH) ". Slower than usual: worth watching." else ""
            else -> "Trip too short to reach 80°C."
        }, warm)
        // Fuel trim
        HealthRow("Fuel trim", h.trimAvg?.let { "%+.1f%%".format(it) } ?: "--", when (trim) {
            Level.GOOD -> "How much the engine corrects its fuelling. Normal is within ±8%."
            Level.WATCH -> "Higher than ideal. If it stays there, an air leak or sensor fault is possible."
            Level.CHECK -> if ((h.trimAvg ?: 0.0) > 0) "Running lean: commonly an air leak or a weak fuel pump. Worth a garage check."
                else "Running rich: commonly a sensor or injector issue. Worth a garage check."
            else -> "Needs a few minutes with the engine warm."
        }, trim)
        HealthRow("Hottest coolant", h.maxCoolant?.let { "%.0f°C".format(it) } ?: "--", null,
            when { h.maxCoolant == null -> Level.UNKNOWN; h.maxCoolant >= 110 -> Level.CHECK; h.maxCoolant >= 104 -> Level.WATCH; else -> Level.GOOD })
        h.outsideC?.let { HealthRow("Outside (approx.)", "%.0f°C".format(it), null, Level.UNKNOWN) }
    }
}

private val GEAR_STEPS = listOf(Color(0xFF3A3A3F), Color(0xFF4A4A50), Color(0xFF5D5D64), Color(0xFF74747B), Color(0xFF8E8E95), Color(0xFFA3A3AA), Color(0xFFB8B8BE))
private fun ordinal(g: Int) = when (g) { 1 -> "1st"; 2 -> "2nd"; 3 -> "3rd"; else -> "${g}th" }

@Composable
private fun GearCard(g: Insights.Gears) {
    if (g.total < 30) return
    val top = (1..g.secs.size).maxByOrNull { g.share(it) } ?: 1
    InfoCard("Gears", "Mostly ${ordinal(top)}") {
        Row(Modifier.fillMaxWidth().height(12.dp).clip(RoundedCornerShape(6.dp))) {
            for (i in 1..g.secs.size) {
                val w = g.share(i).toFloat()
                if (w > 0.005f) Box(Modifier.weight(w).fillMaxHeight().background(if (i == top) C.green else GEAR_STEPS[i - 1]))
            }
        }
        Row(Modifier.fillMaxWidth()) {
            for (i in 1..g.secs.size) Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(ordinal(i), color = if (i == top) C.green else C.dim, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                Text("%.0f%%".format(g.share(i) * 100), color = C.text, fontSize = 14.sp)
            }
        }
        g.avgUpshiftRpm?.let { r ->
            Text("Changed up at about %,.0f rpm on average (%d changes).".format(r, g.upshifts) +
                when { r > 3000 -> " Changing up earlier, around 2,000–2,500, saves fuel."; r < 1800 -> " Nice and early."; else -> "" },
                color = C.dim, fontSize = 12.sp)
        }
    }
}

@Composable
private fun RouteCard(t: Trip, others: List<Trip>) {
    val all = (others + t).sortedByDescending { it.avgMpg() }
    val rank = all.indexOfFirst { it.id == t.id } + 1
    val avg = all.map { it.avgMpg() }.average()
    InfoCard("Same route", "${ordinal(rank)} of ${all.size}") {
        Text("You've driven this route ${all.size} times. Average %.1f mpg; this run %s.".format(avg,
            if (t.avgMpg() >= avg) "beat it by %.1f".format(t.avgMpg() - avg) else "was %.1f below".format(avg - t.avgMpg())),
            color = C.dim, fontSize = 12.sp)
        all.take(6).forEach { o ->
            val me = o.id == t.id
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(if (me) C.chip else Color.Transparent)
                .padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(Fmt.date(o.startMs) + if (me) "  (this)" else "", color = if (me) C.chipText else C.text, fontSize = 13.sp, modifier = Modifier.weight(1f))
                Text(Fmt.dur(o.durationMs), color = C.dim, fontSize = 12.sp)
                Spacer(Modifier.width(12.dp))
                Text("%.1f mpg".format(o.avgMpg()), color = C.mpg(o.avgMpg()), fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            }
        }
        if (all.size > 6 && rank > 6) Text("This run: ${ordinal(rank)}, %.1f mpg".format(t.avgMpg()), color = C.dim, fontSize = 12.sp)
    }
}
