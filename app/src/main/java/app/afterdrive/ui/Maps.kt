package app.afterdrive.ui

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.afterdrive.data.Prefs
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.views.CustomZoomButtonsController
import org.osmdroid.views.MapView

/** The one place maps are created, so the "street map" switch covers all of them. */
fun newMap(ctx: Context) = MapView(ctx).apply {
    setTileSource(TileSourceFactory.MAPNIK)
    // Off: no tile requests, cached tiles aren't drawn either; routes sit on a plain background.
    setUseDataConnection(Prefs.onlineMaps)
    overlayManager.tilesOverlay.isEnabled = Prefs.onlineMaps
    setBackgroundColor(android.graphics.Color.rgb(0x19, 0x19, 0x1B))
    overlayManager.tilesOverlay.setColorFilter(C.darkMapFilter)
    overlayManager.tilesOverlay.loadingBackgroundColor = android.graphics.Color.rgb(0x19, 0x19, 0x1B)
    setMultiTouchControls(true)
    zoomController.setVisibility(CustomZoomButtonsController.Visibility.NEVER)
    minZoomLevel = 4.0
}

/** Credit when streets are on (OpenStreetMap's licence requires it); when they're off, says so and offers them. */
@Composable
fun BoxScope.MapCredit(map: MapView) {
    var on by remember { mutableStateOf(Prefs.onlineMaps) }
    var ask by remember { mutableStateOf(false) }
    if (on) Text("© OpenStreetMap contributors", color = C.dim, fontSize = 9.sp,
        modifier = Modifier.align(Alignment.TopStart).background(C.bg.copy(alpha = 0.6f)).padding(horizontal = 4.dp, vertical = 1.dp))
    else Text("Show streets", color = C.text, fontSize = 12.sp,
        modifier = Modifier.align(Alignment.TopEnd).padding(8.dp).raised(20.dp, 3.dp).clickable { ask = true }.padding(horizontal = 14.dp, vertical = 8.dp))
    if (ask) AlertDialog(
        onDismissRequest = { ask = false }, containerColor = C.surface,
        title = { Text("Show streets on maps?", color = C.text, fontSize = 18.sp) },
        text = { Text("The app downloads map pictures from OpenStreetMap, so their server sees your IP address and which area you look at. You can turn this off in Settings, Privacy.", color = C.dim, fontSize = 14.sp) },
        dismissButton = { OutlinedButton(onClick = { ask = false }) { Text("Not now") } },
        confirmButton = {
            Button(onClick = {
                Prefs.onlineMaps = true; on = true; ask = false
                map.setUseDataConnection(true); map.overlayManager.tilesOverlay.isEnabled = true; map.invalidate()
            }) { Text("Show streets") }
        },
    )
}
