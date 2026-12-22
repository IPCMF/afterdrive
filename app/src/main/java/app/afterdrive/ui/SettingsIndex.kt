package app.afterdrive.ui

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Phone
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.ShoppingCart
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** One row of the Settings contents page. */
data class SettingsEntry(val key: String, val title: String, val icon: ImageVector)

val SETTINGS_ENTRIES = listOf(
    SettingsEntry("connection", "Connection", Icons.Filled.Phone),
    SettingsEntry("car", "Your car", Icons.Filled.Settings),
    SettingsEntry("warnings", "Warnings & chimes", Icons.Filled.Notifications),
    SettingsEntry("fuel", "Fuel price & calibration", Icons.Filled.ShoppingCart),
    SettingsEntry("trips", "Trips", Icons.AutoMirrored.Filled.List),
    SettingsEntry("codes", "Engine fault codes", Icons.Filled.Warning),
    SettingsEntry("data", "Data & backups", Icons.Filled.Refresh),
    SettingsEntry("privacy", "Privacy", Icons.Filled.Lock),
    SettingsEntry("web", "Web app (optional)", Icons.Filled.Share),
    SettingsEntry("background", "Background running", Icons.Filled.PlayArrow),
    SettingsEntry("dev", "Developer tools", Icons.Filled.Build),
)

/** The user's chosen order of the contents page, kept across restarts. Unknown or new keys fall in at the end. */
object SettingsOrder {
    private fun sp(ctx: Context) = ctx.getSharedPreferences("afterdrive_ui", Context.MODE_PRIVATE)
    fun load(ctx: Context): List<String> {
        val saved = sp(ctx).getString("settings_order", null)?.split(",")?.filter { k -> SETTINGS_ENTRIES.any { it.key == k } } ?: emptyList()
        return saved + SETTINGS_ENTRIES.map { it.key }.filter { it !in saved }
    }
    fun save(ctx: Context, keys: List<String>) = sp(ctx).edit().putString("settings_order", keys.joinToString(",")).apply()
    fun reset(ctx: Context) = sp(ctx).edit().remove("settings_order").apply()
}

@Composable
fun SettingsIndex(
    order: SnapshotStateList<String>,
    subtitles: Map<String, String>,
    arranging: Boolean,
    onOpen: (String) -> Unit,
    onArrangingChange: (Boolean) -> Unit,
    onOrderChanged: () -> Unit,
    onReset: () -> Unit,
) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(C.surface)) {
        order.forEachIndexed { i, key ->
            val e = SETTINGS_ENTRIES.first { it.key == key }
            Row(
                Modifier.fillMaxWidth()
                    .then(if (!arranging) Modifier.clickable { onOpen(key) } else Modifier)
                    .padding(start = 14.dp, end = 6.dp, top = 12.dp, bottom = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(36.dp).clip(RoundedCornerShape(10.dp)).background(C.surface2),
                    contentAlignment = Alignment.Center) {
                    Icon(e.icon, null, tint = C.dim, modifier = Modifier.size(18.dp))
                }
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(e.title, color = C.text, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                    subtitles[key]?.takeIf { it.isNotBlank() }?.let {
                        Text(it, color = if (it.startsWith("●")) C.red else C.dim, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                if (arranging) {
                    IconButton(enabled = i > 0, onClick = { order.add(i - 1, order.removeAt(i)); onOrderChanged() }) {
                        Icon(Icons.Filled.KeyboardArrowUp, "Move up", tint = if (i > 0) C.chipText else C.off)
                    }
                    IconButton(enabled = i < order.lastIndex, onClick = { order.add(i + 1, order.removeAt(i)); onOrderChanged() }) {
                        Icon(Icons.Filled.KeyboardArrowDown, "Move down", tint = if (i < order.lastIndex) C.chipText else C.off)
                    }
                } else Icon(Icons.Filled.KeyboardArrowRight, null, tint = C.muted, modifier = Modifier.padding(end = 6.dp))
            }
            if (i < order.lastIndex) Box(Modifier.fillMaxWidth().padding(start = 64.dp).height(1.dp).background(C.surface2))
        }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
        if (arranging) TextButton(onClick = onReset) { Text("Reset order", color = C.dim) }
        TextButton(onClick = { onArrangingChange(!arranging) }) {
            Text(if (arranging) "Done" else "Rearrange", color = C.text)
        }
    }
}

@Composable
fun SettingsPageHeader(title: String, onBack: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = C.text) }
        Text(title, color = C.text, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
    }
}
