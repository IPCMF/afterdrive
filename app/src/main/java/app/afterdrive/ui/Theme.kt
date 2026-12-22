package app.afterdrive.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

object C {
    // "Instrument panel at night": neutral graphite, off-white for selection, colour only where it means
    // something (mpg, warnings, the route).
    val bg = Color(0xFF141415)
    val surface = Color(0xFF19191B)
    val surface2 = Color(0xFF232325)
    val chip = Color(0xFF232325)
    val chipText = Color(0xFFEDEDED)
    val text = Color(0xFFEDEDED)
    val dim = Color(0xFFA1A1A6)
    val muted = Color(0xFF85858B)
    val off = Color(0xFF34343A)
    val green = Color(0xFF4CC38A)
    val amber = Color(0xFFF0A43A)
    val red = Color(0xFFE5484D)
    /** Fuel-cut coasting on the route and graph: a series colour, not chrome. */
    val blue = Color(0xFF5B9BE6)

    /** Map tiles as a neutral dark map: greyscale, inverted and dimmed (no purple cast). */
    val darkMapFilter = android.graphics.ColorMatrixColorFilter(floatArrayOf(
        -0.224f, -0.440f, -0.086f, 0f, 205f,
        -0.224f, -0.440f, -0.086f, 0f, 205f,
        -0.224f, -0.440f, -0.086f, 0f, 205f,
        0f, 0f, 0f, 1f, 0f,
    ))

    fun mpg(v: Double): Color = when {
        v <= 0.0 -> dim
        v < app.afterdrive.data.Car.mpgAt(0.55) -> red
        v < app.afterdrive.data.Car.mpgAt(0.82) -> amber
        else -> green
    }
}

@Composable
fun AfterdriveTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = C.text, onPrimary = C.bg,
            secondary = C.amber, secondaryContainer = C.off, onSecondaryContainer = C.text, primaryContainer = C.surface2, onPrimaryContainer = C.text, tertiary = C.green, background = C.bg, surface = C.surface,
            surfaceVariant = C.surface2, onSurface = C.text, onBackground = C.text,
            onSurfaceVariant = C.dim, surfaceContainer = C.surface,
            surfaceContainerHigh = C.surface2, surfaceContainerHighest = C.surface2, outline = C.off,
        ),
        content = content,
    )
}
