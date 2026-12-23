package app.afterdrive.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.afterdrive.data.Place
import app.afterdrive.data.Places
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Settings card: places such as home where switching the engine off always ends the trip. */
@Composable
fun EndPlacesCard() {
    var places by remember { mutableStateOf(Places.all) }
    var adding by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().raised().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("End trips at these places", color = C.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        Text("When the engine goes off within ${Places.RADIUS_M.toInt()} m, the trip ends straight away. Setting off again starts a new one.",
            color = C.dim, fontSize = 12.sp)
        places.forEach { p ->
            Row(Modifier.fillMaxWidth().inset().padding(start = 14.dp, top = 6.dp, bottom = 6.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(p.name, color = C.text, fontSize = 14.sp, modifier = Modifier.weight(1f))
                TextButton(onClick = { places = places - p; Places.all = places }) { Text("Remove", color = C.dim) }
            }
        }
        OutlinedButton(onClick = { adding = true }) { Text("Add a place") }
        Text("Places stay on this phone. They aren't sent to the web app.", color = C.dim, fontSize = 12.sp)
    }
    if (adding) AddPlace(places, onClose = { adding = false }) { places = places + it; Places.all = places; adding = false }
}

/** Picks from where the car has actually been parked, so there's no map or address to type. */
@Composable
private fun AddPlace(have: List<Place>, onClose: () -> Unit, onAdd: (Place) -> Unit) {
    var spots by remember { mutableStateOf<List<Places.Spot>?>(null) }
    var chosen by remember { mutableStateOf<Places.Spot?>(null) }
    var name by remember { mutableStateOf(if (have.isEmpty()) "Home" else "") }
    LaunchedEffect(Unit) {
        spots = withContext(Dispatchers.IO) { Places.usualSpots().filter { Places.at(it.lat, it.lon, have) == null } }
        chosen = spots?.firstOrNull()
    }
    AlertDialog(
        onDismissRequest = onClose, containerColor = C.surface,
        title = { Text("Add a place", color = C.text, fontSize = 18.sp) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it.take(24) }, label = { Text("Name") }, singleLine = true)
                val list = spots
                if (list != null && list.isEmpty()) Text("No parked positions yet. Drive there once, then add it here.", color = C.dim, fontSize = 13.sp)
                else Text("Where did you park?", color = C.dim, fontSize = 13.sp)
                Column(Modifier.heightIn(max = 260.dp).verticalScroll(rememberScrollState())) {
                    list?.take(12)?.forEach { s ->
                        Row(Modifier.fillMaxWidth().clickable { chosen = s }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(s === chosen, null)
                            Column(Modifier.padding(start = 10.dp)) {
                                Text("${s.trips} trip${if (s.trips == 1) "" else "s"} ended here", color = C.text, fontSize = 14.sp)
                                Text("Last: ${Fmt.date(s.lastMs)}", color = C.dim, fontSize = 12.sp)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            val s = chosen
            TextButton(enabled = s != null && name.isNotBlank(), onClick = { onAdd(Place(name.trim(), s!!.lat, s.lon)) }) { Text("Add") }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("Cancel", color = C.dim) } },
    )
}
