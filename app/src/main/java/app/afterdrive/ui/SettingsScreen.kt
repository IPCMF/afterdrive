package app.afterdrive.ui

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import app.afterdrive.data.Db
import app.afterdrive.data.DebugLog
import app.afterdrive.data.DebugRecorder
import app.afterdrive.data.FuelPrice
import app.afterdrive.data.Prefs
import app.afterdrive.data.Refuel
import app.afterdrive.data.Units
import app.afterdrive.obd.bluetoothAdapter
import app.afterdrive.service.DiagRequest
import app.afterdrive.service.LiveBus
import app.afterdrive.service.ObdService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun SettingsScreen(onRefuelAdded: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val ver by Db.version.collectAsState()
    val live by LiveBus.state.collectAsState()
    val log by DebugLog.lines.collectAsState()
    var tick by remember { mutableStateOf(0) } // forces re-read of Prefs after edits
    var refuels by remember { mutableStateOf<List<Refuel>>(emptyList()) }
    var picker by remember { mutableStateOf(false) }
    var codes by remember { mutableStateOf<String?>(null) }
    var confirmClear by remember { mutableStateOf(false) }
    var confirmReset by remember { mutableStateOf(false) }
    LaunchedEffect(ver, tick) { withContext(Dispatchers.IO) { refuels = Db.refuels(); DebugLog.load() } }
    // Contents page: null = the list; otherwise the key of the open page.
    var page by rememberSaveable { mutableStateOf<String?>(null) }
    var arranging by remember { mutableStateOf(false) }
    val order = remember { mutableStateListOf<String>().apply { addAll(SettingsOrder.load(ctx)) } }
    BackHandler(enabled = page != null || arranging) { if (page != null) page = null else arranging = false }

    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if (uri != null) scope.launch(Dispatchers.IO) {
            val f = Prefs.fuelFactor
            ctx.contentResolver.openOutputStream(uri)?.bufferedWriter()?.use { w ->
                w.write("start,end,miles,litres,avg_mpg,best_mpg,worst_mpg,cost_gbp,price_ppl,max_coolant_c,max_rpm,idle_min\n")
                Db.trips().filter { !it.open }.forEach { t ->
                    w.write("%s,%s,%.2f,%.3f,%.1f,%.1f,%.1f,%.2f,%.1f,%.0f,%.0f,%.1f\n".format(
                        Fmt.dateShort(t.startMs) + " " + java.text.SimpleDateFormat("HH:mm", java.util.Locale.UK).format(t.startMs),
                        java.text.SimpleDateFormat("HH:mm", java.util.Locale.UK).format(t.endMs),
                        t.miles, t.litres(f), t.avgMpg(f), t.bestMpg, t.worstMpg, t.costPounds(f), t.pricePpl,
                        t.maxCoolant, t.maxRpm, t.idleSec / 60))
                }
            }
            withContext(Dispatchers.Main) { Toast.makeText(ctx, "Exported", Toast.LENGTH_SHORT).show() }
        }
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(remember(page) { androidx.compose.foundation.ScrollState(0) }).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        val recordingNow by DebugRecorder.active.collectAsState()
        if (page == null) {
            Row(Modifier.fillMaxWidth().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Settings", color = C.text, fontSize = 22.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                Text("Version " + (runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull() ?: "?"),
                    color = C.muted, fontSize = 12.sp)
            }
            val ignoring = ctx.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(ctx.packageName)
            val usableFills = refuels.count { it.rawSince != null }
            SettingsIndex(
                order = order,
                subtitles = mapOf(
                    "connection" to ((Prefs.deviceName ?: "No adapter chosen") + " · " + live.message.ifBlank { live.status.name }),
                    "car" to Prefs.carName.ifBlank { "Engine, fuel, tank and gearbox" },
                    "privacy" to "What's stored, what goes online, delete all",
                    "background" to if (ignoring) "Battery optimisation off ✓" else "● Battery optimisation is on",
                    "trips" to "Same trip if restarted within ${Prefs.graceMinutes} min",
                    "fuel" to "×%.3f · %d fill-up%s used".format(Prefs.fuelFactor, usableFills, if (usableFills == 1) "" else "s"),
                    "warnings" to "Cold engine, overheating, low fuel, doors",
                    "codes" to "Read or clear engine codes",
                    "data" to "Export, back up, restore",
                    "web" to "Encrypted sync to your web page",
                    "dev" to if (recordingNow) "● Debug recording is on" else "Debug info and recording",
                ),
                arranging = arranging,
                onOpen = { page = it },
                onArrangingChange = { arranging = it },
                onOrderChanged = { SettingsOrder.save(ctx, order.toList()) },
                onReset = { SettingsOrder.reset(ctx); order.clear(); order.addAll(SettingsOrder.load(ctx)) },
            )
        } else {
            SettingsPageHeader(SETTINGS_ENTRIES.firstOrNull { it.key == page }?.title ?: "Settings") { page = null }
        }
      CompositionLocalProvider(LocalPageTitle provides (SETTINGS_ENTRIES.firstOrNull { it.key == page }?.title ?: "")) {

        // ---------------- Connection
        if (page == "connection") Section("Connection") {
            val name = Prefs.deviceName
            Text(if (name != null) "Locked to: $name" else "No adapter chosen", color = C.text, fontWeight = FontWeight.SemiBold)
            Prefs.deviceAddress?.let { Text("$it · ${if (Prefs.deviceIsBle) "Bluetooth LE" else "Bluetooth Classic"}", color = C.dim, fontSize = 12.sp) }
            Text("Status: ${live.message.ifBlank { live.status.name }}", color = C.dim, fontSize = 12.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { picker = true }) { Text(if (name == null) "Choose adapter" else "Change") }
                OutlinedButton(onClick = { ObdService.start(ctx, force = true) }) { Text("Retry now") }
            }
        }

        if (page == "car") CarSettings()
        if (page == "privacy") PrivacySettings()

        // ---------------- Background
        if (page == "background") Section("Background running") {
            val pm = ctx.getSystemService(PowerManager::class.java)
            val ignoring = pm.isIgnoringBatteryOptimizations(ctx.packageName)
            Text(if (ignoring) "✓ Battery optimisation is off for Afterdrive" else "Battery optimisation is on, so Android may stop logging",
                color = if (ignoring) C.green else C.red, fontSize = 13.sp)
            if (!ignoring) Button(onClick = {
                @SuppressLint("BatteryLife")
                val i = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${ctx.packageName}"))
                ctx.startActivity(i)
            }) { Text("Allow background running") }
            Text("Some phones have a second setting. On Samsung: Settings → Device care → Battery → App power management, and keep Afterdrive out of \"Sleeping apps\".",
                color = C.dim, fontSize = 12.sp)
        }

        // ---------------- Trips
        if (page == "trips") Section("Trips") {
            var grace by remember { mutableStateOf(Prefs.graceMinutes.toFloat()) }
            Text("Continue the same trip if the car restarts within ${grace.toInt()} min", color = C.text, fontSize = 13.sp)
            Slider(grace, { grace = it }, valueRange = 1f..30f, steps = 28, onValueChangeFinished = { Prefs.graceMinutes = grace.toInt() })
            var minMi by remember { mutableStateOf(Prefs.minTripMiles) }
            Text("Discard trips shorter than %.1f mi".format(minMi), color = C.text, fontSize = 13.sp)
            Slider(minMi, { minMi = it }, valueRange = 0f..2f, steps = 19, onValueChangeFinished = { Prefs.minTripMiles = minMi })
        }

        // ---------------- Fuel & calibration
        if (page == "fuel") Section("Fuel price & calibration") {
            var own by remember { mutableStateOf(Prefs.manualPricePpl.takeIf { it > 0 }?.let { "%.1f".format(it) } ?: "") }
            OutlinedTextField(own, {
                own = it
                val v = it.replace(",", ".").toFloatOrNull()
                Prefs.manualPricePpl = when { v == null -> 0f; v < 10f -> v * 100; else -> v }
            }, label = { Text("Price per litre (pence)") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
            Text("Used for new trips until you log a fill-up; then they're re-priced with what you actually paid.", color = C.dim, fontSize = 12.sp)
            if (Prefs.webPriceEnabled) {
                Text(
                    if (Prefs.webPricePpl > 0) "UK average ${app.afterdrive.data.Car.fuel.label}: %.1fp/L (%d stations, %s)".format(Prefs.webPricePpl, Prefs.webPriceStations, Fmt.date(Prefs.webPriceUpdated))
                    else "UK average: not fetched yet", color = C.text, fontSize = 13.sp,
                )
                OutlinedButton(onClick = {
                    scope.launch {
                        val v = withContext(Dispatchers.IO) { FuelPrice.fetchAverage() }
                        Toast.makeText(ctx, v?.let { "Updated: %.1fp/L".format(it) } ?: "Couldn't reach price feeds", Toast.LENGTH_SHORT).show()
                        tick++
                    }
                }) { Text("Refresh price") }
            } else Text("Leave blank for 150p, or turn on the UK average in Settings, Privacy.", color = C.dim, fontSize = 12.sp)

            Spacer(Modifier.height(4.dp))
            val usable = refuels.count { it.rawSince != null }
            Text("Calibration factor ×%.3f (from %d fill-up%s)".format(Prefs.fuelFactor, usable, if (usable == 1) "" else "s"),
                color = C.text, fontWeight = FontWeight.SemiBold)
            Text(if (usable == 0) "Uncalibrated: MPG may be 10–15% out until your second fill-up." else "Each fill-up makes this more accurate.",
                color = C.dim, fontSize = 12.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = {
                    scope.launch {
                        withContext(Dispatchers.IO) { Db.addRefuel(pending = true) }
                        onRefuelAdded()
                    }
                }) { Text("I just filled up") }
                OutlinedButton(onClick = { confirmReset = true }) { Text("Reset") }
            }
            refuels.take(8).forEach { r ->
                Text(
                    buildString {
                        append(Fmt.dateShort(r.t)).append(": ")
                        when {
                            r.baseline -> append("baseline (first fill-up)")
                            r.pending -> append("waiting for litres")
                            r.litres == null -> append("skipped")
                            else -> {
                                append("%.2f L".format(r.litres))
                                r.pricePpl?.let { append(" @ %.1fp = %s".format(it, Fmt.money(r.litres * it / 100))) }
                                r.rawSince?.let { append(" · est. was %.2f L".format(it * Prefs.fuelFactor)) }
                            }
                        }
                    },
                    color = C.dim, fontSize = 12.sp,
                    modifier = Modifier.clickable { if (r.pending) onRefuelAdded() },
                )
            }
        }

        // ---------------- Warnings
        if (page == "warnings") Section("Warnings & chimes") {
            Text("• Cold engine badge on the dashboard until coolant reaches ${ObdService.WARM_C.toInt()}°C\n" +
                "• One loud chime if you rev over ${"%,.0f".format(app.afterdrive.data.TripStats.COLD_RPM)} rpm (or floor it) while cold — at most every 3 min\n" +
                "• Notification if coolant hits ${ObdService.HOT_C.toInt()}°C\n" +
                "• Notification when fuel drops to ~12% (if the car reports fuel level)\n" +
                "• Refuel detected → asks for litres & price", color = C.dim, fontSize = 13.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { app.afterdrive.service.Chime.play(ctx) }) { Text("Cold") }
                OutlinedButton(onClick = { app.afterdrive.service.Chime.play(ctx, app.afterdrive.service.Chime.Sound.DOOR) }) { Text("Door") }
                OutlinedButton(onClick = { app.afterdrive.service.Chime.play(ctx, app.afterdrive.service.Chime.Sound.BOOT) }) { Text("Boot") }
            }
            Text("Tap to hear each chime.", color = C.dim, fontSize = 12.sp)
        }
        if (page == "warnings") DoorChimeSetup()

        // ---------------- Fault codes
        if (page == "codes") Section("Engine fault codes") {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = {
                    scope.launch {
                        val r = DiagRequest.ReadCodes(); ObdService.diag.send(r)
                        val res = r.result.await()
                        codes = res.fold({ if (it.isEmpty()) "No fault codes stored ✓" else it.joinToString("\n") }, { it.message })
                    }
                }) { Text("Read codes") }
                OutlinedButton(onClick = { confirmClear = true }) { Text("Clear codes") }
            }
            codes?.let { Text(it, color = C.text, fontFamily = FontFamily.Monospace) }
            Text("Works while the car is connected. Look codes up before clearing: clearing also turns off the engine light.",
                color = C.dim, fontSize = 12.sp)
        }

        if (page == "data") Section("Data & backups") {
            OutlinedButton(onClick = { exportLauncher.launch("afterdrive-trips.csv") }) { Text("Export trips (CSV)") }
            val backupLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
                if (uri != null) scope.launch {
                    val ok = withContext(Dispatchers.IO) {
                        val tmp = java.io.File(ctx.cacheDir, "backup.db")
                        try {
                            Db.backupTo(tmp)
                            ctx.contentResolver.openOutputStream(uri)!!.use { o -> tmp.inputStream().use { it.copyTo(o) } }
                            true
                        } catch (_: Exception) { false } finally { tmp.delete() }
                    }
                    Toast.makeText(ctx, if (ok) "Backup saved" else "Couldn't save the backup", Toast.LENGTH_LONG).show()
                }
            }
            Button(onClick = {
                backupLauncher.launch("afterdrive-backup-" + java.text.SimpleDateFormat("yyyyMMdd-HHmm", java.util.Locale.UK).format(java.util.Date()) + ".db")
            }) { Text("Back up all data") }
            var restorePick by remember { mutableStateOf<java.io.File?>(null) }
            val restoreLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
                if (uri != null) scope.launch {
                    val f = withContext(Dispatchers.IO) {
                        runCatching {
                            val tmp = java.io.File(ctx.cacheDir, "restore.db")
                            ctx.contentResolver.openInputStream(uri)!!.use { i -> tmp.outputStream().use { i.copyTo(it) } }
                            tmp
                        }.getOrNull()
                    }
                    if (f != null) restorePick = f else Toast.makeText(ctx, "Couldn't read that file", Toast.LENGTH_LONG).show()
                }
            }
            OutlinedButton(onClick = { restoreLauncher.launch(arrayOf("*/*")) }) { Text("Restore from a backup file") }
            restorePick?.let { f ->
                AlertDialog(
                    onDismissRequest = { restorePick = null },
                    title = { Text("Replace all trips?") },
                    text = { Text("Every trip and fill-up will be replaced with the contents of the backup. A copy of your current data is kept in the app's debug folder first.") },
                    confirmButton = {
                        TextButton(onClick = {
                            restorePick = null
                            scope.launch {
                                val msg = withContext(Dispatchers.IO) {
                                    try {
                                        val dir = java.io.File(ctx.getExternalFilesDir(null) ?: ctx.filesDir, "debug").apply { mkdirs() }
                                        val safety = java.io.File(dir, "afterdrive-before-restore-" +
                                            java.text.SimpleDateFormat("yyyyMMdd-HHmmss", java.util.Locale.UK).format(java.util.Date()) + ".db")
                                        Db.restoreFrom(f, safety); DebugRecorder.makeVisible(ctx, safety); f.delete()
                                        app.afterdrive.data.Car.learnGears()
                                        val n = Db.trips().filter { !it.open }.count { app.afterdrive.service.TripRecorder.recalculate(it.id) }
                                        "Restored $n trips"
                                    } catch (e: Exception) { "Restore failed: ${e.message}" }
                                }
                                Toast.makeText(ctx, msg, Toast.LENGTH_LONG).show()
                            }
                        }) { Text("Restore") }
                    },
                    dismissButton = { TextButton(onClick = { restorePick = null }) { Text("Cancel") } },
                )
            }
            Text("The backup holds every trip and raw reading, including your routes. Keep it somewhere private.",
                color = C.dim, fontSize = 12.sp)
            OutlinedButton(onClick = {
                scope.launch {
                    val n = withContext(Dispatchers.IO) {
                        Db.trips().filter { !it.open }.count { app.afterdrive.service.TripRecorder.recalculate(it.id) }
                    }
                    Toast.makeText(ctx, "Recalculated $n trips", Toast.LENGTH_SHORT).show()
                }
            }) { Text("Recalculate all trips") }
        }
        if (page == "web") WebSyncCard()
        // ---------------- Developer tools (hidden unless opened, or while a recording runs)
        val devTools = page == "dev"
        if (devTools) Section("Debug: refuel detection") {
            val pids = Prefs.supportedPids
            val fuelSup = when {
                live.fuelLevelSupported != null -> live.fuelLevelSupported
                pids.isNotBlank() -> pids.split(",").contains("2F")
                else -> null
            }
            DebugRow("Fuel level (PID 2F)", when (fuelSup) { true -> "SUPPORTED ✓"; false -> "NOT supported"; null -> "unknown: connect to car" })
            DebugRow("Live fuel reading", live.fuelPctRaw?.let { "%.1f%%".format(it) } ?: "--")
            DebugRow("Smoothed fuel level", live.fuelPct?.let { "%.1f%%".format(it) } ?: "--")
            DebugRow("Last stored level", if (Prefs.lastFuelPct >= 0) "%.1f%% (%s)".format(Prefs.lastFuelPct, Fmt.date(Prefs.lastFuelPctTime)) else "none yet")
            DebugRow("Refuel rule", "level up ≥15% since car was last on")
            DebugRow("Protocol", Prefs.protocol.ifBlank { "--" })
            DebugRow("Battery (at start)", if (Prefs.lastVoltage > 0) "%.1f V".format(Prefs.lastVoltage) else "--")
            DebugRow("Totals", "%.1f mi · %.2f L raw".format(Prefs.totalKm * Units.MI_PER_KM, Prefs.totalRawFuelL))
            DebugRow("Supported PIDs", pids.ifBlank { "--" })
            Spacer(Modifier.height(6.dp))
            Text("Log", color = C.text, fontWeight = FontWeight.SemiBold)
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(C.bg).padding(8.dp)) {
                if (log.isEmpty()) Text("Nothing yet", color = C.dim, fontSize = 11.sp)
                log.take(20).forEach { Text(it, color = C.dim, fontSize = 11.sp, fontFamily = FontFamily.Monospace) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = {
                    val report = buildString {
                        appendLine("Afterdrive debug report")
                        appendLine("Fuel level PID 2F: ${fuelSup ?: "unknown"}")
                        appendLine("Live raw: ${live.fuelPctRaw}  smoothed: ${live.fuelPct}  stored: ${Prefs.lastFuelPct}")
                        appendLine("Protocol: ${Prefs.protocol}  PIDs: $pids")
                        appendLine("Factor: ${Prefs.fuelFactor}  refuels: ${refuels.size}")
                        appendLine("--- log ---"); log.forEach { appendLine(it) }
                    }
                    ctx.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Afterdrive debug", report))
                    Toast.makeText(ctx, "Report copied", Toast.LENGTH_SHORT).show()
                }) { Text("Copy report") }
                OutlinedButton(onClick = { DebugLog.clear() }) { Text("Clear log") }
            }
        }

        // ---------------- Data
        // ---------------- Debug recording (raw everything)
        val recording by DebugRecorder.active.collectAsState()
        if (devTools) Section("Debug recording") {
            Text("Records everything raw: every adapter command and reply, every reading each cycle, GPS fixes and events. " +
                "Press Start, drive, then press Stop. The file includes your route, so only share it with someone you trust.",
                color = C.dim, fontSize = 12.sp)
            Button(
                onClick = {
                    if (!recording) {
                        scope.launch(Dispatchers.IO) { DebugRecorder.start(ctx.applicationContext) }
                        Toast.makeText(ctx, "Debug recording started", Toast.LENGTH_SHORT).show()
                    } else scope.launch {
                        val f = withContext(Dispatchers.IO) { DebugRecorder.stop() }
                        if (f != null) shareFile(ctx, f)
                    }
                },
                colors = ButtonDefaults.buttonColors(containerColor = if (recording) C.red else C.text),
                modifier = Modifier.fillMaxWidth().height(56.dp),
            ) { Text(if (recording) "■  Stop and share" else "●  Start debug recording", fontWeight = FontWeight.SemiBold) }
            if (recording) Text("Recording… keep the app installed and drive as normal. The screen can be off.", color = C.red, fontSize = 12.sp)
            Text("Files are also saved on the phone. Plug it into a computer with USB, choose " +
                "\"File transfer\", then open: Phone › Android › data › app.afterdrive › files › debug",
                color = C.dim, fontSize = 12.sp)
        }

      }
        if (page == null) Text("Afterdrive " + (runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull() ?: ""), color = C.dim, fontSize = 11.sp, modifier = Modifier.padding(4.dp))
    }

    if (picker) DevicePicker(onDismiss = { picker = false }) { addr, name, ble ->
        Prefs.deviceAddress = addr; Prefs.deviceName = name; Prefs.deviceIsBle = ble
        picker = false; tick++
        DebugLog.add("Adapter locked: $name ($addr, ${if (ble) "BLE" else "Classic"})")
        ObdService.start(ctx)
    }
    if (confirmClear) AlertDialog(
        onDismissRequest = { confirmClear = false },
        title = { Text("Clear fault codes?") },
        text = { Text("This erases stored codes and turns off the engine warning light. If the fault is real, it will come back.") },
        confirmButton = {
            TextButton(onClick = {
                confirmClear = false
                scope.launch {
                    val r = DiagRequest.ClearCodes(); ObdService.diag.send(r)
                    codes = r.result.await().fold({ "Codes cleared" }, { it.message })
                }
            }) { Text("Clear", color = C.red) }
        },
        dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Cancel") } },
    )
    if (confirmReset) AlertDialog(
        onDismissRequest = { confirmReset = false },
        title = { Text("Reset calibration?") },
        text = { Text("The factor goes back to ×1.000 and past fill-ups stop counting toward it. Your trips and fill-up history stay.") },
        confirmButton = { TextButton(onClick = { confirmReset = false; Db.resetCalibration(); tick++ }) { Text("Reset", color = C.red) } },
        dismissButton = { TextButton(onClick = { confirmReset = false }) { Text("Cancel") } },
    )
}

/** Title of the open settings page, so a card with the same title doesn't repeat it. */
private val LocalPageTitle = compositionLocalOf { "" }

@Composable
private fun Section(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(C.surface).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (title != LocalPageTitle.current) Text(title, color = C.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        content()
    }
}

@Composable
private fun DebugRow(k: String, v: String) {
    Row(Modifier.fillMaxWidth()) {
        Text(k, color = C.dim, fontSize = 12.sp, modifier = Modifier.widthIn(min = 140.dp))
        Text(v, color = C.text, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
    }
}

/** Lists nearby BLE adapters (scan) plus already-paired Bluetooth devices. */
@SuppressLint("MissingPermission")
@Composable
private fun DevicePicker(onDismiss: () -> Unit, onPick: (String, String, Boolean) -> Unit) {
    val ctx = LocalContext.current
    val found = remember { mutableStateMapOf<String, Pair<String, Boolean>>() }
    var scanning by remember { mutableStateOf(true) }
    val adapter = remember { bluetoothAdapter(ctx) }

    DisposableEffect(Unit) {
        val cb = object : ScanCallback() {
            override fun onScanResult(type: Int, r: ScanResult) {
                val name = r.device.name ?: r.scanRecord?.deviceName ?: return
                found[r.device.address] = name to true
            }
        }
        val scanner = try { adapter?.bluetoothLeScanner } catch (_: SecurityException) { null }
        try {
            adapter?.bondedDevices?.forEach { d ->
                val ble = d.type == android.bluetooth.BluetoothDevice.DEVICE_TYPE_LE
                found.putIfAbsent(d.address, (d.name ?: d.address) to ble)
            }
            scanner?.startScan(cb)
        } catch (_: SecurityException) { scanning = false }
        val h = android.os.Handler(android.os.Looper.getMainLooper())
        h.postDelayed({ try { scanner?.stopScan(cb) } catch (_: Exception) {}; scanning = false }, 12_000)
        onDispose { h.removeCallbacksAndMessages(null); try { scanner?.stopScan(cb) } catch (_: Exception) {} }
    }

    val locOk = ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION) == android.content.pm.PackageManager.PERMISSION_GRANTED
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Choose your OBD adapter") },
        text = {
            Column {
                Text(
                    when {
                        adapter?.isEnabled != true -> "Turn Bluetooth on first."
                        !locOk && Build.VERSION.SDK_INT < 31 -> "Location permission is needed to scan for BLE devices."
                        scanning -> "Scanning… turn the car's ignition on so the adapter is awake."
                        else -> "Scan finished."
                    }, color = C.dim, fontSize = 12.sp,
                )
                Spacer(Modifier.height(8.dp))
                val list = found.entries.sortedByDescending { e -> e.value.first.contains("icar", true) || e.value.first.contains("obd", true) || e.value.first.contains("vlink", true) || e.value.first.contains("vgate", true) }
                LazyColumn(Modifier.heightIn(max = 320.dp)) {
                    items(list, key = { it.key }) { e ->
                        val (name, ble) = e.value
                        Column(Modifier.fillMaxWidth().clickable { onPick(e.key, name, ble) }.padding(vertical = 10.dp)) {
                            Text(name, color = C.text, fontWeight = FontWeight.SemiBold)
                            Text("${e.key} · ${if (ble) "BLE" else "Classic / paired"}", color = C.dim, fontSize = 11.sp)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}
