package app.afterdrive.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.afterdrive.data.Db
import app.afterdrive.data.Prefs
import app.afterdrive.data.Refuel
import app.afterdrive.data.Units

/**
 * Asks for litres and price per litre after a fill-up. Litres calibrate the MPG maths; the price
 * replaces the web-average estimate on every trip since the previous fill-up.
 */
@Composable
fun RefuelDialog(r: Refuel, onDone: () -> Unit) {
    var litres by remember { mutableStateOf("") }
    var ppl by remember { mutableStateOf("") }
    var full by remember { mutableStateOf(true) }
    val l = litres.replace(",", ".").toDoubleOrNull()
    val p = ppl.replace(",", ".").toDoubleOrNull()?.let { if (it < 10) it * 100 else it } // accept £1.399 or 139.9
    val prev = remember(r.id) { Db.refuels().sortedBy { it.t }.let { all -> all.getOrNull(all.indexOfFirst { it.id == r.id } - 1) } }
    val estUsed = prev?.let { (r.totalRawAt - it.totalRawAt) * Prefs.fuelFactor }

    AlertDialog(
        onDismissRequest = {},
        title = { Text("Fill-up — ${Fmt.date(r.t)}") },
        text = {
            Column {
                Text("Enter what the pump and receipt say.", color = C.dim, fontSize = 13.sp)
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(litres, { litres = it }, label = { Text("Litres") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(ppl, { ppl = it }, label = { Text("Price per litre (pence)") }, singleLine = true,
                    placeholder = { Text("e.g. %.1f".format(Prefs.effectivePricePpl)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                if (l != null && p != null) Text("Total ${Fmt.money(l * p / 100)}", color = C.text, modifier = Modifier.height(24.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(full, { full = it }); Text("Filled to full (needed for calibration)", fontSize = 13.sp)
                }
                if (estUsed != null && estUsed > 0.5) {
                    val km = prev.let { r.totalKmAt - it.totalKmAt }
                    Text(
                        "App estimate since last fill-up: %.1f L over %.0f mi (%.1f mpg). Your litres correct this."
                            .format(estUsed, km * Units.MI_PER_KM, Units.mpg(km, estUsed)),
                        color = C.dim, fontSize = 12.sp,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(enabled = l != null && l > 0, onClick = {
                Db.completeRefuel(r.id, l, p, full); onDone()
            }) { Text("Save") }
        },
        dismissButton = {
            TextButton(onClick = { Db.completeRefuel(r.id, null, null, full); onDone() }) { Text("Skip") }
        },
    )
}
