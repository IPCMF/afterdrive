package app.afterdrive.ui

import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

data class Needle(val value: Double, val color: Color, val thick: Boolean = true)

/**
 * Round 270° dial. When [enabled] is false it greys out and hides the needles (car not connected).
 */
@Composable
fun Gauge(
    modifier: Modifier,
    min: Double,
    max: Double,
    major: Double,
    minorPerMajor: Int,
    needles: List<Needle>,
    value: String,
    unit: String,
    enabled: Boolean,
    redFrom: Double? = null,
    scaleLabel: (Double) -> String = { it.toInt().toString() },
    footer: @Composable () -> Unit = {},
) {
    val anim = needles.mapIndexed { i, n ->
        val target = ((n.value.coerceIn(min, max) - min) / (max - min)).toFloat()
        animateFloatAsState(if (enabled) target else 0f, tween(350), label = "needle$i").value
    }
    val tickColor = if (enabled) C.text else C.off
    val labelColor = if (enabled) C.dim else C.off

    Box(modifier, contentAlignment = Alignment.Center) {
        Box(Modifier.aspectRatio(1f).fillMaxSize(), contentAlignment = Alignment.Center) {
            Canvas(Modifier.fillMaxSize()) {
                val d = min(size.width, size.height)
                val r = d / 2f * 0.92f
                val c = Offset(size.width / 2, size.height / 2)
                val start = 135f
                val sweep = 270f
                val arcStroke = d * 0.022f
                val tl = Offset(c.x - r, c.y - r)
                drawCircle(androidx.compose.ui.graphics.Brush.linearGradient(listOf(Color(0xFF232326), Color(0xFF161618)), tl, tl + Offset(r * 2, r * 2)), r * 0.99f, c)
                drawArc(Color(0xFF2A2A2E), start, sweep, false, tl, Size(r * 2, r * 2), style = Stroke(arcStroke * 1.3f, cap = StrokeCap.Round))
                drawArc(Color(0xFF0E0E0F), start, sweep, false, tl, Size(r * 2, r * 2), style = Stroke(arcStroke, cap = StrokeCap.Round))
                if (redFrom != null) {
                    val f = ((redFrom - min) / (max - min)).toFloat()
                    drawArc(if (enabled) C.red else C.off, start + sweep * f, sweep * (1 - f), false, tl, Size(r * 2, r * 2),
                        style = Stroke(arcStroke, cap = StrokeCap.Butt))
                }
                // ticks + labels
                val majors = ((max - min) / major).toInt()
                val paint = Paint().apply {
                    isAntiAlias = true; textAlign = Paint.Align.CENTER
                    textSize = d * 0.055f; color = labelColor.toArgb(); typeface = Typeface.DEFAULT_BOLD
                }
                for (i in 0..majors * minorPerMajor) {
                    val frac = i.toFloat() / (majors * minorPerMajor)
                    val ang = Math.toRadians((start + sweep * frac).toDouble())
                    val isMajor = i % minorPerMajor == 0
                    val inner = r - (if (isMajor) d * 0.07f else d * 0.035f)
                    val p1 = Offset(c.x + (r - arcStroke) * cos(ang).toFloat(), c.y + (r - arcStroke) * sin(ang).toFloat())
                    val p2 = Offset(c.x + inner * cos(ang).toFloat(), c.y + inner * sin(ang).toFloat())
                    drawLine(tickColor.copy(alpha = if (isMajor) 0.9f else 0.4f), p1, p2, if (isMajor) d * 0.008f else d * 0.004f)
                    if (isMajor) {
                        val lr = r - d * 0.13f
                        val lx = c.x + lr * cos(ang).toFloat()
                        val ly = c.y + lr * sin(ang).toFloat() + paint.textSize / 3
                        drawContext.canvas.nativeCanvas.drawText(scaleLabel(min + major * (i / minorPerMajor)), lx, ly, paint)
                    }
                }
                // needles
                if (enabled) {
                    needles.forEachIndexed { i, n ->
                        val a = start + sweep * anim[i]
                        rotate(a, c) {
                            drawLine(n.color, c, Offset(c.x + r * (if (n.thick) 0.82f else 0.72f), c.y),
                                if (n.thick) d * 0.018f else d * 0.012f, cap = StrokeCap.Round)
                        }
                    }
                }
                drawCircle(if (enabled) C.text else C.off, d * 0.03f, c)
            }
            Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.weight(0.62f))
                Text(if (enabled) value else "--", color = if (enabled) C.text else C.off,
                    fontSize = 34.sp, fontWeight = FontWeight.SemiBold)
                Text(unit, color = labelColor, fontSize = 12.sp)
                Box(Modifier.weight(0.1f))
                footer()
                Box(Modifier.weight(0.05f))
            }
        }
    }
}
