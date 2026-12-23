package app.afterdrive.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.afterdrive.data.Db
import app.afterdrive.data.Refuel

private fun num(s: String) = s.trim().removePrefix("£").replace(",", ".").toDoubleOrNull()?.takeIf { it > 0 }

/**
 * The receipt for a fill-up: litres, what it cost and, optionally, the miles on the car's trip computer. Litres
 * calibrate mpg, the cost re-prices the trips on that tank, and the miles make up for any driving the app missed.
 */
@Composable
fun RefuelDialog(r: Refuel, onDone: () -> Unit) {
    var litres by remember { mutableStateOf(r.litres?.let { "%.2f".format(it) } ?: "") }
    var total by remember { mutableStateOf(if (r.litres != null && r.pricePpl != null) "%.2f".format(r.litres * r.pricePpl / 100) else "") }
    var miles by remember { mutableStateOf(r.dashMiles?.let { "%.1f".format(it).removeSuffix(".0") } ?: "") }
    var full by remember { mutableStateOf(r.full) }
    val l = num(litres); val paid = num(total); val mi = num(miles)
    val ppl = if (l != null && paid != null) paid / l * 100 else null
    val appMiles = remember(r.id) { Db.tankMiles(r) }
    val odd = ppl != null && ppl !in 80.0..300.0
    val farOut = mi != null && appMiles != null && appMiles > 0 && mi / appMiles > 1.5
    val decimal = KeyboardOptions(keyboardType = KeyboardType.Decimal)

    AlertDialog(
        onDismissRequest = {}, containerColor = C.surface,
        title = { Text("Receipt, ${Fmt.date(r.t)}", color = C.text, fontSize = 18.sp) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(litres, { litres = it }, Modifier.fillMaxWidth(), label = { Text("Litres") }, singleLine = true, keyboardOptions = decimal)
                OutlinedTextField(total, { total = it }, Modifier.fillMaxWidth(), label = { Text("Total paid (£)") }, singleLine = true, keyboardOptions = decimal)
                if (ppl != null) Text(if (odd) "That's %.1fp a litre. Check both numbers.".format(ppl) else "%.1fp a litre".format(ppl),
                    color = if (odd) C.amber else C.dim, fontSize = 13.sp)
                OutlinedTextField(miles, { miles = it }, Modifier.fillMaxWidth(), label = { Text("Trip computer miles (optional)") }, singleLine = true, keyboardOptions = decimal)
                Text(
                    when {
                        appMiles == null -> "This is your first fill-up, so mpg is measured from here to the next one."
                        farOut -> "The app only recorded %.0f mi on this tank. That's too far apart, so this tank won't change your mpg calibration.".format(appMiles)
                        else -> "The app recorded %.0f mi on this tank. If the car shows more, the missing miles are allowed for.".format(appMiles)
                    }, color = if (farOut) C.amber else C.dim, fontSize = 12.sp)
                Row(Modifier.fillMaxWidth().clickable { full = !full }, verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(full, { full = it }); Text("Filled to the top (needed for mpg)", color = C.text, fontSize = 13.sp)
                }
                if (!r.pending) HoldButton("Hold to delete receipt", Modifier.fillMaxWidth()) { Db.deleteRefuel(r.id); onDone() }
            }
        },
        confirmButton = {
            TextButton(enabled = l != null && (total.isBlank() || paid != null) && (miles.isBlank() || mi != null), onClick = {
                Db.completeRefuel(r.id, l, ppl, full, mi); onDone()
            }) { Text("Save") }
        },
        dismissButton = {
            TextButton(onClick = { if (r.pending) Db.completeRefuel(r.id, r.litres, r.pricePpl, r.full, r.dashMiles); onDone() }) {
                Text(if (r.pending) "Skip" else "Cancel", color = C.dim)
            }
        },
    )
}

/** Every fill-up, newest first. Tap one to add or correct its details. */
@Composable
fun Receipts(refuels: List<Refuel>) {
    var edit by remember { mutableStateOf<Refuel?>(null) }
    var all by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().raised().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Receipts", color = C.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        if (refuels.isEmpty()) Text("Each fill-up you log is kept here.", color = C.dim, fontSize = 13.sp)
        (if (all) refuels else refuels.take(6)).forEach { r ->
            val mpg = remember(refuels, r) { Db.tankMpg(r, refuels) }
            Row(Modifier.fillMaxWidth().inset().clickable { edit = r }.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(Fmt.dateShort(r.t), color = C.text, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    Text(if (r.litres == null) "Tap to add litres and cost" else listOfNotNull("%.2f L".format(r.litres), r.pricePpl?.let { "%.1fp/L".format(it) },
                        (r.dashMiles ?: Db.tankMiles(r, refuels))?.let { "%.0f mi".format(it) }).joinToString(" · "), color = C.dim, fontSize = 12.sp)
                }
                Column(horizontalAlignment = Alignment.End) {
                    if (r.litres != null && r.pricePpl != null) Text(Fmt.money(r.litres * r.pricePpl / 100), color = C.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    if (mpg != null) Text("%.1f mpg".format(mpg), color = C.mpg(mpg), fontSize = 13.sp)
                }
            }
        }
        if (refuels.size > 6 && !all) TextButton(onClick = { all = true }) { Text("Show all ${refuels.size}", color = C.dim) }
    }
    edit?.let { r -> RefuelDialog(r) { edit = null } }
}
