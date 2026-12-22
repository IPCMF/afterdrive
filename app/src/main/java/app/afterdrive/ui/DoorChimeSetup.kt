package app.afterdrive.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.afterdrive.service.DiagRequest
import app.afterdrive.service.DoorConfig
import app.afterdrive.service.DoorFinder
import app.afterdrive.service.ObdService
import kotlinx.coroutines.launch

/** Door & boot chime status, plus the guided three-step search that sets it up. */
@Composable
fun DoorChimeSetup() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val st by DoorFinder.state.collectAsState()
    var err by remember { mutableStateOf<String?>(null) }
    var tick by remember { mutableStateOf(0) }
    val door = remember(tick, st.result) { DoorConfig.load(ctx, "door") }
    val boot = remember(tick, st.result) { DoorConfig.load(ctx, "boot") }

    InfoCard("Door & boot chimes", if (door != null || boot != null) "On" else "Not set up") {
        Text("A soft chime repeats while a door (two rising notes) or the boot (three falling notes) is open above 8 mph, " +
            "until it's shut or you slow below 5 mph.", color = C.dim, fontSize = 12.sp)
        Text("Door: " + (if (door != null) "found ✓" else "not found yet") + "   ·   Boot: " + (if (boot != null) "found ✓" else "not found yet"),
            color = C.text, fontSize = 13.sp)

        Text("Find the sensors", color = C.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 6.dp))
        Text("Experimental, VW Group cars only (VW, Audi, SEAT, Škoda). Doors aren't part of standard OBD, so this searches the car's other modules for them. " +
            "Park, switch the ignition on (engine off is fine), and keep the app open. Step 1 takes about 10 minutes; " +
            "steps 2 and 3 under a minute.", color = C.dim, fontSize = 12.sp)
        val steps = listOf(
            "Shut all doors and the boot",
            "Open the driver's door (leave everything else shut)",
            "Shut the driver's door, then open the boot",
        )
        steps.forEachIndexed { i, s ->
            val done = st.step > i
            val current = st.step == i && st.result == null
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(if (current) C.chip else C.surface)
                .padding(8.dp)) {
                Text(if (done) "✓" else "${i + 1}", color = if (done) C.green else C.chipText, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(end = 10.dp))
                Text(s, color = if (current) C.text else C.dim, fontSize = 13.sp)
            }
        }
        if (st.busy) Text(st.progress, color = C.amber, fontSize = 12.sp)
        st.result?.let { Text(it, color = C.text, fontSize = 13.sp) }
        err?.let { Text(it, color = C.red, fontSize = 12.sp) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (st.result == null && st.step < 3) Button(enabled = !st.busy, onClick = {
                err = null
                scope.launch {
                    if (!ObdService.running) { err = "Afterdrive isn't connected to the car."; return@launch }
                    val r = DiagRequest.DoorStep(); ObdService.diag.send(r)
                    r.result.await().onFailure { err = it.message }
                    tick++
                }
            }) { Text(if (st.busy) "Working…" else "Run step ${st.step + 1}") }
            OutlinedButton(enabled = !st.busy, onClick = { DoorFinder.reset(); err = null; tick++ }) { Text("Start over") }
            if (door != null || boot != null) OutlinedButton(onClick = {
                DoorConfig.save(ctx, "door", null); DoorConfig.save(ctx, "boot", null); tick++
            }) { Text("Turn off") }
        }
        Text("Only reads from the car, never changes anything. The raw findings are saved to the debug folder.",
            color = C.dim, fontSize = 11.sp)
    }
}
