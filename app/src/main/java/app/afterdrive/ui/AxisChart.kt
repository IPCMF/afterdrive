package app.afterdrive.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow

class ChartDot(val x: Double, val y: Double, val color: Color, val radius: Float = 4f, val weight: Double = 1.0)

/** Straight line y = a + b * x. */
class Trend(val a: Double, val b: Double) { fun at(x: Double) = a + b * x }

/** Weighted least squares; null when the points don't spread along x. */
fun trendOf(p: List<ChartDot>): Trend? {
    val sw = p.sumOf { it.weight }
    if (p.size < 2 || sw <= 0) return null
    val mx = p.sumOf { it.weight * it.x } / sw; val my = p.sumOf { it.weight * it.y } / sw
    val sxx = p.sumOf { it.weight * (it.x - mx) * (it.x - mx) }
    if (sxx < 1e-9) return null
    val b = p.sumOf { it.weight * (it.x - mx) * (it.y - my) } / sxx
    return Trend(my - b * mx, b)
}

/** Round axis marks (steps of 1, 2 or 5) that cover lo..hi. */
fun axisTicks(lo: Double, hi: Double, target: Int = 4): List<Double> {
    val raw = (hi - lo).coerceAtLeast(1e-6) / target
    val mag = 10.0.pow(floor(log10(raw)))
    val step = mag * when { raw / mag <= 1.0 -> 1.0; raw / mag <= 2.0 -> 2.0; raw / mag <= 5.0 -> 5.0; else -> 10.0 }
    val first = floor(lo / step + 1e-6).toLong(); val last = ceil(hi / step - 1e-6).toLong()
    return (first..maxOf(last, first + 1)).map { it * step }
}

/**
 * The one chart used on Insights: numbered axes, an optional green normal band, a dashed ideal line and a trend line.
 * [xLabels] are (x, text); the first and last are kept inside the plot.
 */
@Composable
fun AxisChart(
    dots: List<ChartDot>, yTicks: List<Double>, yLabel: (Double) -> String, xRange: ClosedFloatingPointRange<Double>,
    xLabels: List<Pair<Double, String>>, description: String, height: Dp = 150.dp,
    band: ClosedFloatingPointRange<Double>? = null, ideal: Double? = null, trend: Trend? = null, trendIsRough: Boolean = false,
) {
    val measurer = rememberTextMeasurer()
    val style = TextStyle(color = C.dim, fontSize = 11.sp)
    Canvas(Modifier.fillMaxWidth().height(height).semantics { contentDescription = description }) {
        val yText = yTicks.map { measurer.measure(yLabel(it), style, maxLines = 1) }
        val left = yText.maxOf { it.size.width } + 8.dp.toPx()
        val lineH = yText.maxOf { it.size.height }.toFloat()
        val top = lineH / 2; val bottom = size.height - lineH - 6.dp.toPx(); val right = size.width - 6.dp.toPx()
        val y0 = yTicks.first(); val y1 = yTicks.last()
        val span = (xRange.endInclusive - xRange.start).takeIf { it > 0 } ?: 1.0
        fun px(x: Double) = (left + (x - xRange.start) / span * (right - left)).toFloat()
        fun py(y: Double) = (bottom - (y - y0) / (y1 - y0) * (bottom - top)).toFloat()

        band?.let {
            val t = py(it.endInclusive.coerceIn(y0, y1)); val b = py(it.start.coerceIn(y0, y1))
            drawRect(C.green.copy(alpha = 0.13f), Offset(left, t), Size(right - left, b - t))
        }
        yTicks.forEachIndexed { i, v ->
            drawLine(Color.White.copy(alpha = if (i == 0) 0.25f else 0.08f), Offset(left, py(v)), Offset(right, py(v)), 1.dp.toPx())
            drawText(yText[i], topLeft = Offset(left - 8.dp.toPx() - yText[i].size.width, py(v) - yText[i].size.height / 2f))
        }
        drawLine(Color.White.copy(alpha = 0.25f), Offset(left, top), Offset(left, bottom), 1.dp.toPx())
        xLabels.forEach { (x, s) ->
            val m = measurer.measure(s, style, maxLines = 1)
            drawLine(Color.White.copy(alpha = 0.25f), Offset(px(x), bottom), Offset(px(x), bottom + 3.dp.toPx()), 1.dp.toPx())
            drawText(m, topLeft = Offset((px(x) - m.size.width / 2f).coerceIn(left, maxOf(left, size.width - m.size.width)), bottom + 5.dp.toPx()))
        }
        clipRect(left, top - 6.dp.toPx(), size.width, bottom + 6.dp.toPx()) {
            ideal?.let {
                drawLine(C.green, Offset(left, py(it)), Offset(right, py(it)), 1.5.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 5.dp.toPx())))
            }
            dots.forEach { drawCircle(it.color.copy(alpha = 0.9f), it.radius.dp.toPx(), Offset(px(it.x), py(it.y))) }
            trend?.let {
                drawLine(C.text.copy(alpha = if (trendIsRough) 0.55f else 0.9f), Offset(left, py(it.at(xRange.start))), Offset(right, py(it.at(xRange.endInclusive))), 2.dp.toPx())
            }
        }
    }
}

/** What each mark on the chart is. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ChartKey(dot: String?, band: String? = null, ideal: String? = null, trend: String? = null) {
    @Composable fun item(text: String, mark: androidx.compose.ui.graphics.drawscope.DrawScope.() -> Unit) =
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Canvas(Modifier.size(18.dp, 10.dp)) { mark() }
            Text(text, color = C.dim, fontSize = 12.sp)
        }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        dot?.let { item(it) { drawCircle(C.text, 3.5.dp.toPx()) } }
        band?.let { item(it) { drawRect(C.green.copy(alpha = 0.3f)) } }
        ideal?.let { item(it) { drawLine(C.green, Offset(0f, center.y), Offset(size.width, center.y), 1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 3.dp.toPx()))) } }
        trend?.let { item(it) { drawLine(C.text, Offset(0f, size.height), Offset(size.width, 0f), 2.dp.toPx()) } }
    }
}
