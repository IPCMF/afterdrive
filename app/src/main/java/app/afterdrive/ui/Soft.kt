package app.afterdrive.ui

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

/*
 * The app's controls. Light comes from the top left: raised things catch it on their upper edge and cast a
 * shadow below; grooves are the reverse. Button, OutlinedButton, IconButton, Slider, Switch and
 * OutlinedTextField here replace the Material ones of the same name throughout this package.
 */

private val HI = Color(0xFF232326)
private val LO = Color(0xFF18181A)
val GREEN_FILL = listOf(Color(0xFF37A373), C.green, Color(0xFF6FD9A6))
private val KNOB = listOf(Color(0xFFFFFFFF), Color(0xFFC4C4C9))

/** A surface that stands proud of the background. Clips its content. */
fun Modifier.raised(shape: Shape, elevation: Dp = 6.dp, top: Color = HI, bottom: Color = LO): Modifier = this
    .shadow(elevation, shape, clip = false, ambientColor = Color.Black, spotColor = Color.Black)
    .background(Brush.linearGradient(listOf(top, bottom)), shape)
    .border(1.dp, Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.10f), Color.White.copy(alpha = 0.02f))), shape)
    .clip(shape)

fun Modifier.raised(radius: Dp = 16.dp, elevation: Dp = 6.dp) = raised(RoundedCornerShape(radius), elevation)

/** A groove or well pressed into the surface. Clips its content. */
fun Modifier.inset(shape: Shape): Modifier = this
    .background(Brush.verticalGradient(listOf(Color(0xFF0D0D0E), Color(0xFF161618))), shape)
    .border(1.dp, Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.6f), Color.White.copy(alpha = 0.07f))), shape)
    .clip(shape)

fun Modifier.inset(radius: Dp = 12.dp) = inset(RoundedCornerShape(radius))

private val PILL = RoundedCornerShape(50)

@Composable
private fun Pill(onClick: () -> Unit, modifier: Modifier, enabled: Boolean, top: Color, bottom: Color, ink: Color, content: @Composable RowScope.() -> Unit) {
    val src = remember { MutableInteractionSource() }
    val down by src.collectIsPressedAsState()
    val s by animateFloatAsState(if (down) 0.97f else 1f, label = "press")
    Row(
        modifier.scale(s)
            .raised(PILL, if (down) 1.dp else 5.dp, if (down) bottom else top, if (down) top else bottom)
            .clickable(src, androidx.compose.material3.ripple(), enabled, role = Role.Button, onClick = onClick)
            .defaultMinSize(minWidth = 64.dp, minHeight = 48.dp).padding(horizontal = 20.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
    ) {
        CompositionLocalProvider(LocalContentColor provides if (enabled) ink else C.muted,
            LocalTextStyle provides LocalTextStyle.current.copy(fontSize = 14.sp, fontWeight = FontWeight.Medium)) { content() }
    }
}

/** The main action on a page. */
@Composable
fun Button(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, content: @Composable RowScope.() -> Unit) =
    Pill(onClick, modifier, enabled, if (enabled) Color(0xFFF7F7F8) else C.off, if (enabled) Color(0xFFCDCDD2) else C.surface2, C.bg, content)

/** Every other action. */
@Composable
fun OutlinedButton(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, content: @Composable RowScope.() -> Unit) =
    Pill(onClick, modifier, enabled, Color(0xFF2E2E32), Color(0xFF1E1E21), C.text, content)

/** Round raised icon button with a full 48 dp touch area. */
@Composable
fun IconButton(onClick: () -> Unit, enabled: Boolean = true, content: @Composable () -> Unit) {
    val src = remember { MutableInteractionSource() }
    val down by src.collectIsPressedAsState()
    Box(Modifier.size(48.dp).clickable(src, null, enabled, role = Role.Button, onClick = onClick), contentAlignment = Alignment.Center) {
        Box(Modifier.size(38.dp).raised(CircleShape, if (down) 1.dp else 4.dp, if (down) LO else Color(0xFF2B2B2F), if (down) HI else LO),
            contentAlignment = Alignment.Center) { content() }
    }
}

/** An icon sitting on a small raised disc, for lists. */
@Composable
fun IconDisc(icon: ImageVector) = Box(Modifier.size(38.dp).raised(CircleShape, 4.dp, Color(0xFF2B2B2F), LO), contentAlignment = Alignment.Center) {
    Icon(icon, null, tint = C.dim, modifier = Modifier.size(18.dp))
}

@Composable
fun Switch(on: Boolean, onChange: (Boolean) -> Unit) {
    val x by animateDpAsState(if (on) 24.dp else 0.dp, label = "knob")
    val fill by animateFloatAsState(if (on) 1f else 0f, label = "fill")
    Box(Modifier.size(56.dp, 48.dp).toggleable(on, role = Role.Switch, onValueChange = onChange), contentAlignment = Alignment.Center) {
        Box(Modifier.size(56.dp, 32.dp).inset(PILL).drawBehind { drawRect(Brush.horizontalGradient(GREEN_FILL), alpha = fill) }.padding(4.dp)) {
            Knob(Modifier.offset(x = x), dimmed = !on)
        }
    }
}

@Composable
private fun Knob(modifier: Modifier = Modifier, dimmed: Boolean = false) =
    Box(modifier.size(24.dp).shadow(4.dp, CircleShape).background(
        Brush.linearGradient(if (dimmed) listOf(Color(0xFFB4B4BA), Color(0xFF77777E)) else KNOB), CircleShape))

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Slider(value: Float, onValueChange: (Float) -> Unit, valueRange: ClosedFloatingPointRange<Float>, steps: Int, onValueChangeFinished: () -> Unit) =
    androidx.compose.material3.Slider(value, onValueChange, valueRange = valueRange, steps = steps, onValueChangeFinished = onValueChangeFinished,
        thumb = { Knob() },
        track = { st ->
            val f = ((st.value - valueRange.start) / (valueRange.endInclusive - valueRange.start)).coerceIn(0f, 1f)
            Box(Modifier.fillMaxWidth().height(14.dp).inset(PILL)) {
                Box(Modifier.fillMaxWidth(f).fillMaxHeight().padding(2.dp).background(Brush.horizontalGradient(GREEN_FILL), PILL))
            }
        })

@Composable
fun OutlinedTextField(
    value: String, onValueChange: (String) -> Unit, modifier: Modifier = Modifier, label: @Composable (() -> Unit)? = null,
    placeholder: @Composable (() -> Unit)? = null, singleLine: Boolean = false, isError: Boolean = false,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default, visualTransformation: VisualTransformation = VisualTransformation.None,
) = androidx.compose.material3.OutlinedTextField(value, onValueChange, modifier, label = label, placeholder = placeholder, singleLine = singleLine,
    isError = isError, keyboardOptions = keyboardOptions, visualTransformation = visualTransformation, shape = RoundedCornerShape(14.dp),
    colors = OutlinedTextFieldDefaults.colors(
        focusedContainerColor = Color(0xFF101011), unfocusedContainerColor = Color(0xFF101011), errorContainerColor = Color(0xFF101011),
        focusedBorderColor = C.green, focusedLabelColor = C.text, cursorColor = C.green, unfocusedBorderColor = Color(0xFF2A2A2E)))

// ------------------------------------------------------------------ hold to confirm

private const val HOLD_MS = 1100L

/**
 * Press and hold for about a second; letting go early cancels. Timed from the frame clock, so it still takes
 * the full time on phones with system animations turned off. TalkBack: double-tap and hold.
 */
@Composable
private fun Modifier.holdToConfirm(label: String, enabled: Boolean, ms: Long, onEarlyRelease: () -> Unit, onProgress: (Float) -> Unit, onConfirm: () -> Unit): Modifier {
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val confirm by rememberUpdatedState(onConfirm)
    val early by rememberUpdatedState(onEarlyRelease)
    if (!enabled) return this
    return semantics(mergeDescendants = true) { role = Role.Button; contentDescription = label; onLongClick(label) { confirm(); true } }
        .pointerInput(label, ms) {
            detectTapGestures(onPress = {
                var done = false
                val job = scope.launch {
                    val t0 = withFrameNanos { it }
                    var p = 0f
                    while (p < 1f) { p = (withFrameNanos { it } - t0) / 1e6f / ms; onProgress(p.coerceIn(0f, 1f)) }
                    done = true
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    onProgress(0f)
                    confirm()
                }
                val released = tryAwaitRelease()
                if (!done) { job.cancel(); onProgress(0f); if (released) early() }
            })
        }
}

/** Red action that fills up while held. [label] should say so: "Hold to delete". */
@Composable
fun HoldButton(label: String, modifier: Modifier = Modifier, enabled: Boolean = true, ms: Long = HOLD_MS, onConfirm: () -> Unit) {
    var p by remember { mutableFloatStateOf(0f) }
    Box(
        modifier.raised(PILL, if (p > 0f) 1.dp else 5.dp, Color(0xFF2E2E32), Color(0xFF1E1E21))
            .drawBehind { drawRect(Brush.horizontalGradient(listOf(Color(0xFFA93338), C.red)), size = Size(size.width * p, size.height)) }
            .holdToConfirm(label, enabled, ms, {}, { p = it }, onConfirm)
            .defaultMinSize(minHeight = 48.dp).padding(horizontal = 20.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = when { !enabled -> C.muted; p > 0f -> C.text; else -> Color(0xFFF0787C) }, fontSize = 14.sp, fontWeight = FontWeight.Medium)
    }
}

/** Finishes the trip being recorded: a blinking red dot on a dark button that fills green while held. */
@Composable
fun SaveTripButton(modifier: Modifier = Modifier, onConfirm: () -> Unit) {
    val ctx = LocalContext.current
    var p by remember { mutableFloatStateOf(0f) }
    val blink by androidx.compose.animation.core.rememberInfiniteTransition(label = "rec").animateFloat(1f, 0.15f,
        androidx.compose.animation.core.infiniteRepeatable(androidx.compose.animation.core.tween(700), androidx.compose.animation.core.RepeatMode.Reverse), label = "dot")
    // 48 dp to touch, slimmer to look at.
    Box(modifier.holdToConfirm("Hold to save trip", true, HOLD_MS, { android.widget.Toast.makeText(ctx, "Hold to save the trip", android.widget.Toast.LENGTH_SHORT).show() }, { p = it }, onConfirm)
        .defaultMinSize(minHeight = 48.dp), contentAlignment = Alignment.Center) {
        Row(Modifier.raised(PILL, if (p > 0f) 1.dp else 4.dp, Color(0xFF111112), Color(0xFF0A0A0B))
            .drawBehind { drawRect(Brush.horizontalGradient(GREEN_FILL), size = Size(size.width * p, size.height)) }
            .padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(9.dp).drawBehind { drawCircle(C.red, alpha = blink) })
            Text("SAVE", color = C.text, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 8.dp))
        }
    }
}

/** Icon version: a red ring closes around the button while it's held. A quick tap explains what to do. */
@Composable
fun HoldIconButton(icon: ImageVector, label: String, onConfirm: () -> Unit) {
    val ctx = LocalContext.current
    var p by remember { mutableFloatStateOf(0f) }
    Box(Modifier.size(48.dp).holdToConfirm(label, true, HOLD_MS, { android.widget.Toast.makeText(ctx, label, android.widget.Toast.LENGTH_SHORT).show() }, { p = it }, onConfirm)
        .drawBehind {
            val w = 3.dp.toPx(); val d = 44.dp.toPx(); val o = (size.width - d) / 2
            if (p > 0f) drawArc(C.red, -90f, 360f * p, false, Offset(o, o), Size(d, d), style = Stroke(w, cap = StrokeCap.Round))
        }, contentAlignment = Alignment.Center) {
        Box(Modifier.size(38.dp).raised(CircleShape, 4.dp, Color(0xFF2B2B2F), LO), contentAlignment = Alignment.Center) {
            Icon(icon, null, tint = if (p > 0f) C.red else C.dim, modifier = Modifier.size(20.dp))
        }
    }
}

// ------------------------------------------------------------------ navigation

class NavItem(val tab: Int, val icon: ImageVector, val label: String)

@Composable
fun NavTray(items: List<NavItem>, selected: Int, onSelect: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth().background(Brush.verticalGradient(listOf(HI, LO)))
        .drawBehind { drawLine(Color.White.copy(alpha = 0.08f), Offset.Zero, Offset(size.width, 0f), 1.dp.toPx()) }
        .navigationBarsPadding().padding(vertical = 6.dp)) {
        items.forEach { it ->
            val on = it.tab == selected
            Column(Modifier.weight(1f).selectable(on, role = Role.Tab) { onSelect(it.tab) }.padding(vertical = 2.dp),
                horizontalAlignment = Alignment.CenterHorizontally) {
                val disc = Modifier.size(56.dp, 34.dp)
                Box(if (on) disc.inset(PILL) else disc, contentAlignment = Alignment.Center) {
                    Icon(it.icon, null, tint = if (on) C.green else C.muted, modifier = Modifier.size(22.dp))
                }
                Text(it.label, color = if (on) C.text else C.muted, fontSize = 12.sp / LocalDensity.current.fontScale.coerceAtLeast(1f), maxLines = 1, modifier = Modifier.padding(top = 2.dp))
            }
        }
    }
}
