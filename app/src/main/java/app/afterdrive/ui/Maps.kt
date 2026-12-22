package app.afterdrive.ui

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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

/** OpenStreetMap's licence requires this credit wherever its map is shown. */
@Composable
fun BoxScope.MapCredit() {
    if (Prefs.onlineMaps) Text("© OpenStreetMap contributors", color = C.dim, fontSize = 9.sp,
        modifier = Modifier.align(Alignment.TopStart).background(C.bg.copy(alpha = 0.6f)).padding(horizontal = 4.dp, vertical = 1.dp))
}
