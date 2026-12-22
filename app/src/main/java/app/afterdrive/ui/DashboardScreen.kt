package app.afterdrive.ui

import android.content.res.Configuration
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import android.widget.Toast
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.afterdrive.data.Db
import app.afterdrive.service.ConnStatus
import app.afterdrive.service.LiveBus
import app.afterdrive.service.ObdService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch

@Composable
fun DashboardScreen() {
    val live by LiveBus.state.collectAsState()
    val ver by Db.version.collectAsState()
    // One period shared by fuel cost, miles driven and the economy score: tapping any cycles all three.
    var period by rememberSaveable { mutableStateOf(Period.SINCE_FILL) }
    var fuel by remember { mutableStateOf<FuelSummary?>(null) }
    var costTotals by remember { mutableStateOf<Db.Totals?>(null) }
    var mileTotals by remember { mutableStateOf<Db.Totals?>(null) }
    var periodLabel by remember { mutableStateOf(period.label) }

    LaunchedEffect(ver, period, live.status) {
        withContext(Dispatchers.IO) {
            fuel = loadFuelSummary(period)
            periodLabel = period.displayLabel()
            val t = Db.totalsSince(period.sinceMs())
            costTotals = t; mileTotals = t
        }
    }

    val connected = live.status == ConnStatus.LIVE
    val ctx = LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val cycle: () -> Unit = {
        period = period.next()
        val p = period
        scope.launch { toast(ctx, "Showing: " + withContext(Dispatchers.IO) { p.displayLabel() }) }
    }
    val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE

    val tiles: @Composable (Modifier) -> Unit = { m ->
        Column(m, verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                val f = fuel
                Tile(
                    "Miles to empty",
                    f?.rangeMiles?.let { Fmt.miles(it) } ?: "--",
                    "mi",
                    if (f != null && f.rangeMiles == null) "Fill up once to start" else "",
                    // Green = based on mpg since a logged fill-up, the figure to trust.
                    accent = when {
                        (f?.rangeMiles ?: 999.0) < 40 -> C.red
                        f?.trusted == true -> C.green
                        else -> C.text
                    },
                    onClick = cycle,
                    meter = f?.fuelLeftL?.let { (it / app.afterdrive.data.Prefs.tankLitres).toFloat().coerceIn(0f, 1f) },
                )
                Tile("Fuel cost", costTotals?.let { Fmt.money(it.costPounds()) } ?: "--", "",
                    "", onClick = cycle)
            }
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Tile("Miles driven", mileTotals?.let { Fmt.miles(it.miles) } ?: "--", "mi", "", onClick = cycle)
                val f = fuel
                Tile(
                    "Since fill-up",
                    f?.daysSinceFill?.let { if (it == 1) "1" else "$it" } ?: "--",
                    if (f?.daysSinceFill == 1) "day" else "days",
                    f?.costPerMilePence?.let { "%.1fp per mile".format(it) } ?: "No fill-up logged yet",
                )
            }
        }
    }

    val gauges: @Composable (Modifier, Boolean) -> Unit = { m, sideBySide ->
      if (!connected) ScorePanel(m, horizontal = sideBySide, period = period, label = periodLabel, onClick = cycle) else {
        val mpgGauge: @Composable (Modifier) -> Unit = { gm ->
            Gauge(
                gm, 0.0, 100.0, 10.0, 2,
                listOf(Needle(live.tripAvgMpg, C.green, thick = false), Needle(live.instMpg, C.amber)),
                value = when {
                    live.coasting -> "COAST"
                    live.speedKmh < 10 -> "IDLE"
                    else -> Fmt.mpg(live.instMpg)
                },
                unit = "mpg now", enabled = connected,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Dot(C.amber); Text(" now  ", color = C.dim, fontSize = 12.sp)
                    Dot(C.green); Text(" trip avg ${Fmt.mpg(live.tripAvgMpg)}", color = C.dim, fontSize = 12.sp)
                }
            }
        }
        val rpmGauge: @Composable (Modifier) -> Unit = { gm ->
            Gauge(
                gm, 0.0, 7000.0, 1000.0, 4, listOf(Needle(live.rpm, C.amber)),
                value = "%.0f".format(live.rpm), unit = "rpm", enabled = connected, redFrom = 6000.0,
                scaleLabel = { (it / 1000).toInt().toString() },
            ) {
                Text("${Fmt.miles(live.tripMiles)} mi this trip", color = C.dim, fontSize = 12.sp)
            }
        }
        if (sideBySide) Row(m) { mpgGauge(Modifier.weight(1f).fillMaxHeight()); rpmGauge(Modifier.weight(1f).fillMaxHeight()) }
        else Column(m) { mpgGauge(Modifier.weight(1f).fillMaxWidth()); rpmGauge(Modifier.weight(1f).fillMaxWidth()) }
      }
    }

    Column(Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 8.dp)) {
        StatusRow(live.status, live.message, live.coolant)
        Spacer(Modifier.height(8.dp))
      // Fills the screen, but scrolls instead of squashing when the screen is small or the text is large.
      androidx.compose.foundation.layout.BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
       val need = (if (landscape) 230.dp else 470.dp) * androidx.compose.ui.platform.LocalDensity.current.fontScale.coerceAtLeast(1f)
       val scroll = androidx.compose.foundation.rememberScrollState()
       Column(if (maxHeight < need) Modifier.verticalScroll(scroll).height(need) else Modifier.fillMaxSize()) {
        if (landscape) {
            Row(Modifier.weight(1f)) {
                tiles(Modifier.weight(1f).fillMaxHeight())
                Spacer(Modifier.width(10.dp))
                gauges(Modifier.weight(1.4f).fillMaxHeight(), true)
            }
        } else if (!connected) {
            gauges(Modifier.weight(1.35f).fillMaxWidth(), false)
            Spacer(Modifier.height(10.dp))
            tiles(Modifier.weight(1f).fillMaxWidth())
        } else {
            tiles(Modifier.weight(1f).fillMaxWidth())
            Spacer(Modifier.height(10.dp))
            gauges(Modifier.weight(2f).fillMaxWidth(), false)
        }
       }
      }
    }
}

@Composable
private fun StatusRow(status: ConnStatus, msg: String, coolant: Double?) {
    val (color, label) = when (status) {
        ConnStatus.LIVE -> C.green to "Live"
        ConnStatus.ADAPTER_ONLY -> C.amber to "Adapter"
        ConnStatus.SEARCHING -> C.dim to "Waiting for car"
        ConnStatus.BT_OFF -> C.red to "Bluetooth off"
        ConnStatus.NO_DEVICE -> C.red to "No adapter"
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Dot(color)
        Text("  $label", color = C.text, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
        if (!ObdService.running) Text("  · service stopped", color = C.red, fontSize = 12.sp)
        Spacer(Modifier.weight(1f))
        if (status == ConnStatus.LIVE && coolant != null) {
            val (bg, text) = when {
                coolant >= ObdService.HOT_C -> C.red to "Hot %.0f°C".format(coolant)
                coolant < ObdService.WARM_C -> C.amber to "Cold %.0f°C · go easy".format(coolant)
                else -> C.surface2 to "Coolant %.0f°C".format(coolant)
            }
            Text(text, color = if (bg == C.surface2) C.dim else C.bg, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.clip(RoundedCornerShape(20.dp)).background(bg).padding(horizontal = 10.dp, vertical = 4.dp))
        } else if (status != ConnStatus.LIVE) {
            Text(msg, color = C.dim, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = 8.dp))
        }
    }
}

@Composable
fun Dot(c: Color, size: Int = 8) {
    Box(Modifier.size(size.dp).clip(CircleShape).background(c))
}

@Composable
fun RowScope.Tile(title: String, value: String, unit: String, sub: String, accent: Color = C.text,
                  badge: String? = null, onClick: (() -> Unit)? = null, meter: Float? = null) {
  Box(Modifier.weight(1f).fillMaxHeight()) {
    Column(
        Modifier.fillMaxSize()
            .raised()
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 14.dp, vertical = 12.dp),
    ) {
        Text(title, color = C.dim, fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 1)
        Spacer(Modifier.height(4.dp))
        Row(verticalAlignment = Alignment.Bottom) {
            Text(value, color = accent, fontSize = 28.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
            if (unit.isNotEmpty()) Text(" $unit", color = C.dim, fontSize = 14.sp, modifier = Modifier.padding(bottom = 5.dp))
        }
        Spacer(Modifier.weight(1f))
        if (meter != null) FuelMeter(meter, accent)
        if (sub.isNotEmpty()) Text(sub, color = C.dim, fontSize = 11.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
    if (badge != null) Text(badge, color = Color.Black, fontSize = 11.sp, fontWeight = FontWeight.SemiBold,
        modifier = Modifier.align(Alignment.TopEnd).padding(8.dp).clip(RoundedCornerShape(6.dp)).background(C.text)
            .padding(horizontal = 6.dp, vertical = 2.dp))
  }
}

/** Fuel-gauge style bar: E, ten segments lit up to the level, F. */
@Composable
private fun FuelMeter(level: Float, accent: Color) {
    val lit = if (accent == C.text) C.green else accent
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("E", color = C.dim, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
        Row(Modifier.weight(1f).padding(horizontal = 6.dp).height(12.dp).inset(6.dp).padding(3.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            for (i in 0 until 10) {
                val on = level * 10f > i + 0.25f
                Box(Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(2.dp))
                    .background(if (on) lit else androidx.compose.ui.graphics.Color(0xFF1C1C1E)))
            }
        }
        Text("F", color = C.dim, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
    }
}

private var lastToast: Toast? = null
private fun toast(ctx: android.content.Context, msg: String) {
    lastToast?.cancel()
    lastToast = Toast.makeText(ctx, msg, Toast.LENGTH_SHORT).also { it.show() }
}
