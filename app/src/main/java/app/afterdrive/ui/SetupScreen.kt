package app.afterdrive.ui

import android.app.ActivityManager
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.afterdrive.data.CAR_PRESETS
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.draw.scale
import androidx.compose.ui.res.painterResource
import app.afterdrive.R
import app.afterdrive.data.Car
import app.afterdrive.data.Prefs
import app.afterdrive.obd.Fuel
import app.afterdrive.obd.FuelMethod

/** First run: what is stored and what goes online, then the car. Nothing records until this is finished. */
@Composable
fun SetupScreen(onDone: () -> Unit) {
    var step by rememberSaveable { mutableIntStateOf(0) }
    val scroll = rememberScrollState()
    LaunchedEffect(step) { scroll.scrollTo(0) }
    Column(
        Modifier.fillMaxSize().background(C.bg).systemBarsPadding().verticalScroll(scroll).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (step == 0) {
            Box(Modifier.padding(top = 24.dp).size(72.dp).raised(18.dp)) {
                Image(painterResource(R.drawable.ic_fg), null, Modifier.fillMaxSize().scale(1.4f))
            }
            Text("Afterdrive", color = C.text, fontSize = 26.sp, fontWeight = FontWeight.SemiBold)
            Text("Leave a phone in the car. It records every drive through an OBD adapter, and you look at the results when you're home.",
                color = C.dim, fontSize = 15.sp)
            PrivacyFacts()
            InfoCard("Optional online features") {
                Text("Both are off unless you turn them on. You can change them later in Settings, Privacy.", color = C.dim, fontSize = 13.sp)
                OnlineSwitches()
            }
            InfoCard("Before you start") {
                Text("Next, Android will ask for location (to draw your routes, including with the screen off), Bluetooth (for the adapter) " +
                    "and notifications (for warnings).", color = C.dim, fontSize = 13.sp)
                Text("Don't use the app while driving. Its readings are estimates and don't replace your dashboard, a mechanic or an MOT.",
                    color = C.dim, fontSize = 13.sp)
            }
            Button(onClick = { step = 1 }, modifier = Modifier.fillMaxWidth().height(48.dp)) { Text("Next: your car") }
        } else {
            Text("Your car", color = C.text, fontSize = 26.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 24.dp))
            InfoCard("Car details") { CarForm() }
            Text("The app checks which sensors the car has when it first connects, and picks the most accurate way to measure fuel.",
                color = C.dim, fontSize = 13.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { step = 0 }, modifier = Modifier.height(48.dp)) { Text("Back") }
                Button(onClick = { Prefs.setupDone = true; onDone() }, modifier = Modifier.weight(1f).height(48.dp)) { Text("Finish") }
            }
        }
    }
}

@Composable
private fun PrivacyFacts() = InfoCard("Your data stays on this phone") {
    listOf(
        "Trips, routes and engine readings are saved only on this phone.",
        "No account, adverts, analytics or crash reporting. The developers receive nothing.",
        "The app never reads your VIN or number plate.",
        "Android's cloud backup is switched off for this app, so trips don't get copied to a Google account.",
    ).forEach { Text(it, color = C.dim, fontSize = 13.sp) }
}

@Composable
private fun OnlineSwitches() {
    var maps by remember { mutableStateOf(Prefs.onlineMaps) }
    var price by remember { mutableStateOf(Prefs.webPriceEnabled) }
    SwitchRow("Street map behind routes", "Downloads map images from OpenStreetMap, which sees your IP address and the area you're viewing. " +
        "Without it, routes are drawn on a plain background.", maps) { maps = it; Prefs.onlineMaps = it }
    SwitchRow("UK average fuel price", "Fetches public price lists from fuel retailers' websites twice a day. They see your IP address, nothing about your trips.",
        price) { price = it; Prefs.webPriceEnabled = it }
}

@Composable
private fun SwitchRow(title: String, sub: String, on: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clickable { onChange(!on) }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, color = C.text, fontSize = 14.sp)
            Text(sub, color = C.dim, fontSize = 12.sp)
        }
        Spacer(Modifier.width(12.dp))
        Switch(on, onChange)
    }
}

/** Preset picker plus every figure the maths uses. Saves as you type. */
@Composable
fun CarForm() {
    var picking by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf(Prefs.carName) }
    var engine by remember { mutableStateOf("%.3f".format(java.util.Locale.ROOT, Prefs.engineLitres).trimEnd('0').trimEnd('.')) }
    var tank by remember { mutableStateOf("%.0f".format(Prefs.tankLitres)) }
    var mpg by remember { mutableStateOf(Prefs.goodMpg.toString()) }
    var fuel by remember { mutableStateOf(Car.fuel) }
    var gears by remember { mutableIntStateOf(Prefs.gears) }
    val decimal = KeyboardOptions(keyboardType = KeyboardType.Decimal)

    OutlinedButton(onClick = { picking = true }) { Text("Start from a popular car") }
    OutlinedTextField(name, { name = it; Prefs.carName = it.trim() }, label = { Text("Name (optional)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
    val e = engine.replace(",", ".").toFloatOrNull()
    OutlinedTextField(engine, { engine = it; it.replace(",", ".").toFloatOrNull()?.let { v -> if (v in 0.5f..8f) Prefs.engineLitres = v } },
        label = { Text("Engine size (litres)") }, isError = e == null || e !in 0.5f..8f, singleLine = true, keyboardOptions = decimal, modifier = Modifier.fillMaxWidth())
    Text("Fuel", color = C.dim, fontSize = 12.sp)
    Choices(Fuel.entries.map { it to it.label }, fuel) { fuel = it; Prefs.fuelType = it.name }
    val t = tank.replace(",", ".").toFloatOrNull()
    OutlinedTextField(tank, { tank = it; it.replace(",", ".").toFloatOrNull()?.let { v -> if (v in 10f..150f) Prefs.tankLitres = v } },
        label = { Text("Tank size (litres)") }, isError = t == null || t !in 10f..150f, singleLine = true, keyboardOptions = decimal, modifier = Modifier.fillMaxWidth())
    Text("Gearbox", color = C.dim, fontSize = 12.sp)
    Choices(listOf(0 to "Auto", 4 to "4", 5 to "5", 6 to "6", 7 to "7"), gears) { gears = it; Prefs.gears = it }
    val m = mpg.toIntOrNull()
    OutlinedTextField(mpg, { mpg = it; it.toIntOrNull()?.let { v -> if (v in 15..120) Prefs.goodMpg = v } },
        label = { Text("Good mpg for this car") }, isError = m == null || m !in 15..120, singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth())
    Text("The driving score and the green, amber and red colours are set against this. UK gallons.", color = C.dim, fontSize = 12.sp)

    if (picking) AlertDialog(
        onDismissRequest = { picking = false },
        title = { Text("Popular cars") },
        text = {
            Column {
                Text("Starting figures only. Check them against your handbook. Cars marked tested have been driven with this app.",
                    color = C.dim, fontSize = 12.sp)
                LazyColumn(Modifier.heightIn(max = 380.dp)) {
                    items(CAR_PRESETS, key = { it.name }) { p ->
                        Column(Modifier.fillMaxWidth().clickable {
                            Prefs.carName = p.name; Prefs.engineLitres = p.engineL.toFloat(); Prefs.fuelType = p.fuel.name
                            Prefs.tankLitres = p.tankL.toFloat(); Prefs.gears = p.gears; Prefs.goodMpg = p.goodMpg
                            name = p.name; engine = p.engineL.toString(); fuel = p.fuel; tank = "%.0f".format(p.tankL)
                            gears = p.gears; mpg = p.goodMpg.toString(); picking = false
                        }.padding(vertical = 10.dp)) {
                            Text(p.name, color = C.text, fontSize = 14.sp)
                            Text("${p.fuel.label} · ${p.gears}-speed manual" + if (p.tested) " · tested" else "", color = C.dim, fontSize = 12.sp)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { picking = false }) { Text("Cancel") } },
    )
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun <T> Choices(options: List<Pair<T, String>>, selected: T, onPick: (T) -> Unit) {
    androidx.compose.foundation.layout.FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { (v, label) ->
            Text(label, color = if (v == selected) C.bg else C.text, fontSize = 13.sp,
                modifier = (if (v == selected) Modifier.raised(RoundedCornerShape(12.dp), 3.dp, androidx.compose.ui.graphics.Color(0xFFF7F7F8), androidx.compose.ui.graphics.Color(0xFFCDCDD2)) else Modifier.raised(12.dp, 3.dp))
                    .selectable(v == selected, role = androidx.compose.ui.semantics.Role.RadioButton) { onPick(v) }.padding(horizontal = 12.dp, vertical = 14.dp))
        }
    }
}

/** Settings page: the same car form, plus what the app has worked out for itself. */
@Composable
fun CarSettings() {
    InfoCard("Car details") { CarForm() }
    InfoCard("Found automatically") {
        val m = FuelMethod.entries.firstOrNull { it.name == Prefs.fuelMethod }
        Text("Fuel measured by: " + (m?.label ?: "connect to the car first"), color = C.text, fontSize = 13.sp)
        m?.let { Text(it.note, color = C.dim, fontSize = 12.sp) }
        val r = Car.gearRatios
        Text(when {
            !Car.manual -> "Gears: not tracked for automatics"
            r.isEmpty() -> "Gears: still learning. It needs about three drives."
            else -> "Gears (mph per 1,000 rpm): " + r.joinToString(" · ") { "%.1f".format(it * 0.621371) }
        }, color = C.text, fontSize = 13.sp)
    }
}

@Composable
fun PrivacySettings() {
    val ctx = LocalContext.current
    PrivacyFacts()
    InfoCard("Optional online features") {
        OnlineSwitches()
        Text("The web app is the third online feature. It uploads encrypted trips to a GitHub repository you own, only after you set it up.",
            color = C.dim, fontSize = 12.sp)
    }
    InfoCard("Files you share") {
        Text("Backups, CSV exports and debug recordings contain your routes, which can show where you live. Check who you're sending them to.",
            color = C.dim, fontSize = 13.sp)
    }
    InfoCard("Delete everything") {
        Text("Erases every trip, fill-up, setting and file this app has stored on the phone. If you set up the web app, delete its GitHub repository separately.",
            color = C.dim, fontSize = 13.sp)
        Text("This can't be undone. The app will close.", color = C.dim, fontSize = 13.sp)
        HoldButton("Hold to delete all data", ms = 2500) { ctx.getSystemService(ActivityManager::class.java).clearApplicationUserData() }
    }
}
