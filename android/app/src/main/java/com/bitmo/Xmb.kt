package com.bitmo

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.inset
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

/**
 * Cross Media Bar look: navy/black glossy backdrop with a slow luminous wave, thin white line icons, white text that
 * glows when focused, translucent option panels and flat, understated controls (no cards, no Material styling).
 */
object X {
    val text = Color(0xFFFFFFFF)
    val soft = Color(0xD9FFFFFF)           // unfocused item titles
    val dim = Color(0x99FFFFFF)            // descriptions
    val faint = Color(0x40FFFFFF)          // hairlines, inactive tracks
    val hair = Color(0x1FFFFFFF)
    val ok = Color(0xFF7FE3A8)             // "connected" (soft, desaturated)
    val warn = Color(0xFFFFC46B)
    val glow = Shadow(Color(0xCCFFFFFF), Offset.Zero, 18f)
    val softGlow = Shadow(Color(0x66FFFFFF), Offset.Zero, 10f)
}

/** Thin system text; `glow` adds the soft white halo used on the focused category and item. */
@Composable
fun XText(text: String, size: TextUnit, modifier: Modifier = Modifier, color: Color = X.text, glow: Boolean = false,
          weight: FontWeight = FontWeight.Normal, spacing: TextUnit = 0.1.sp, maxLines: Int = Int.MAX_VALUE, lineHeight: TextUnit = TextUnit.Unspecified,
          align: TextAlign? = null) {
    Text(text, modifier, color = color, fontSize = size, fontWeight = weight, letterSpacing = spacing, maxLines = maxLines,
        lineHeight = lineHeight, textAlign = align, softWrap = maxLines != 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
        style = TextStyle(fontFamily = AppFont, shadow = if (glow) X.glow else null))
}

// ------------------------------------------------------------------ background ------------------------------------------------------------------

@Composable
fun XmbBackground(modifier: Modifier = Modifier) {
    val t = rememberInfiniteTransition(label = "xmb")
    val ph by t.animateFloat(0f, (2 * PI).toFloat(), infiniteRepeatable(tween(30_000, easing = LinearEasing)), label = "phase")
    Canvas(modifier.fillMaxSize()) {
        val w = size.width; val h = size.height
        drawRect(Brush.verticalGradient(0f to Color(0xFF030919), 0.36f to Color(0xFF0A2257), 0.60f to Color(0xFF0D2C6B), 0.82f to Color(0xFF061637), 1f to Color(0xFF01040C)))
        drawRect(Brush.radialGradient(listOf(Color(0x2690B8FF), Color.Transparent), Offset(w * 0.2f, -h * 0.2f), w * 0.8f))   // glossy top light
        drawRect(Brush.linearGradient(listOf(Color(0x12FFFFFF), Color.Transparent), Offset.Zero, Offset(w * 0.3f, h * 0.6f)))
        waveBundle(ph, base = 0.63f, amp = 0.075f, strands = 11, alpha = 0.26f, k = 1.0f, dir = 1)
        waveBundle(ph, base = 0.69f, amp = 0.05f, strands = 7, alpha = 0.13f, k = 1.4f, dir = -1)
        drawRect(Brush.radialGradient(listOf(Color.Transparent, Color(0xA0000000)), Offset(w * 0.5f, h * 0.42f), w * 0.78f))      // vignette
    }
}

/** A ribbon of thin translucent strands drifting slowly; every phase multiplier is a whole number so the loop is seamless. */
private fun DrawScope.waveBundle(ph: Float, base: Float, amp: Float, strands: Int, alpha: Float, k: Float, dir: Int) {
    val w = size.width; val h = size.height; val step = 6.dp.toPx(); val tau = (2 * PI).toFloat()
    fun y(x: Float, off: Float): Float {
        val u = x / w
        return h * base + h * amp * sin(u * k * tau + dir * ph + off * 1.1f) +
            h * amp * 0.45f * sin(u * k * 1.7f * tau - 2 * dir * ph + off * 2.4f) + off * h * 0.06f * sin(u * PI.toFloat() + ph)
    }
    fun strand(off: Float) = Path().also { p -> var x = -step; p.moveTo(x, y(x, off)); while (x < w + step) { x += step; p.lineTo(x, y(x, off)) } }
    val core = strand(0f)
    drawPath(core, Color.White.copy(alpha = alpha * 0.10f), style = Stroke(70.dp.toPx(), cap = StrokeCap.Round))
    drawPath(core, Color.White.copy(alpha = alpha * 0.16f), style = Stroke(22.dp.toPx(), cap = StrokeCap.Round))
    for (s in 0 until strands) {
        val off = s.toFloat() / (strands - 1) - 0.5f
        val a = alpha * (1f - abs(off) * 1.5f).coerceAtLeast(0.18f)
        drawPath(strand(off), Color.White.copy(alpha = a), style = Stroke(0.9.dp.toPx()))
    }
}

// ------------------------------------------------------------------ icons ------------------------------------------------------------------

enum class XIcon { USERS, SETTINGS, GAME, WHEEL, NETWORK, TELEMETRY, PLAY, TILT, BLUETOOTH, DEVICES, PLUG, SLIDERS, BUTTONS, PEDALS, LOOK, GAUGE, BACKUP, TIPS, INFO, PAD_CLASSIC, PAD_RACING, PAD_RACING_ALT, PAD_TOUCH_LOOK }

/** White line icon with an optional soft halo (the focused category/item). */
@Composable
fun XmbGlyph(icon: XIcon, modifier: Modifier, alpha: Float = 1f, glow: Boolean = false) {
    Canvas(modifier) {
        if (glow) drawCircle(Brush.radialGradient(listOf(Color(0x40FFFFFF), Color.Transparent), center, size.minDimension * 0.85f), size.minDimension * 0.85f, center)
        if (glow) drawXIcon(icon, Color.White.copy(alpha = 0.25f * alpha), 2.6f)      // halo stroke
        drawXIcon(icon, Color.White.copy(alpha = alpha), 1f)
    }
}

/** Parsed once: the icon set lives in XmbIconData.kt (generated from android/icons/xmb-icons.json). */
private val ICON_PATHS: Map<XIcon, Pair<List<Path>, List<Path>>> by lazy {
    ICON_DATA.mapValues { (_, v) -> v.first.map { PathParser().parsePathString(it).toPath() } to v.second.map { PathParser().parsePathString(it).toPath() } }
}

/** Draws the icon centred in the current size; `widthMul` thickens the stroke (used for the soft halo). */
fun DrawScope.drawXIcon(i: XIcon, color: Color, widthMul: Float = 1f) {
    val (strokes, fills) = ICON_PATHS[i] ?: return
    val k = size.minDimension / ICON_GRID
    withTransform({ translate((size.width - ICON_GRID * k) / 2, (size.height - ICON_GRID * k) / 2); scale(k, k, Offset.Zero) }) {
        val st = Stroke(ICON_STROKE * widthMul, cap = StrokeCap.Round, join = StrokeJoin.Round)
        strokes.forEach { drawPath(it, color, style = st) }
        fills.forEach { drawPath(it, color) }
    }
}

/** A wide glossy game thumbnail (the XMB game icon shape) with a layout schematic in it. */
@Composable
fun PadThumb(l: PadLayout, modifier: Modifier, focused: Boolean) {
    Canvas(modifier) {
        val r = CornerRadius(size.height * 0.06f)
        drawRoundRect(Brush.verticalGradient(listOf(Color(0xFF2B4D8C), Color(0xFF0B1A3C))), cornerRadius = r)
        drawRoundRect(Brush.verticalGradient(0f to Color(0x40FFFFFF), 0.48f to Color(0x14FFFFFF), 0.5f to Color.Transparent), size = Size(size.width, size.height * 0.5f), cornerRadius = r)   // gloss
        drawRoundRect(Color.White.copy(alpha = if (focused) 0.85f else 0.3f), cornerRadius = r, style = Stroke(if (focused) 1.5.dp.toPx() else 1.dp.toPx()))
        val pad = size.height * 0.1f
        inset(pad) { drawPadPreview(l, Color.White.copy(alpha = if (focused) 0.95f else 0.7f)) }
    }
}

/** Soft reflection of a thumbnail under it (PS3-era gloss floor). */
fun DrawScope.reflection(rect: Rect) {
    drawRect(Brush.verticalGradient(listOf(Color(0x22FFFFFF), Color.Transparent), rect.top, rect.bottom), rect.topLeft, rect.size)
}

// ------------------------------------------------------------------ controls ------------------------------------------------------------------

/** Flat glossy button: hairline border, faint top-lit gradient. */
@Composable
fun XmbButton(text: String, enabled: Boolean = true, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val src = remember { MutableInteractionSource() }
    val pressed by src.collectIsPressedAsState()
    val shape = RoundedCornerShape(3.dp)
    Box(
        modifier.border(1.dp, Color.White.copy(alpha = if (enabled) 0.45f else 0.15f), shape)
            .background(Brush.verticalGradient(listOf(Color.White.copy(alpha = if (pressed) 0.28f else 0.14f), Color.White.copy(alpha = if (pressed) 0.12f else 0.03f))), shape)
            .clickable(src, null, enabled) { onClick() }.padding(horizontal = 16.dp, vertical = 7.dp),
        contentAlignment = Alignment.Center,
    ) { XText(text, 13.sp, color = if (enabled) X.text else X.faint, glow = pressed, maxLines = 1) }
}

/** Thin track, small glowing knob. Touch anywhere on it and slide. */
@Composable
fun XmbSlider(value: Float, onChange: (Float) -> Unit, range: ClosedFloatingPointRange<Float>, modifier: Modifier = Modifier) {
    val cb by rememberUpdatedState(onChange)
    val span = (range.endInclusive - range.start).takeIf { it > 0f } ?: 1f
    val frac = ((value - range.start) / span).coerceIn(0f, 1f)
    Canvas(
        modifier.height(30.dp).pointerInput(range) {
            fun set(x: Float) { val pad = 8.dp.toPx(); cb(range.start + ((x - pad) / (size.width - 2 * pad)).coerceIn(0f, 1f) * span) }
            awaitEachGesture {
                val d = awaitFirstDown(); set(d.position.x); d.consume()
                while (true) {
                    val e = awaitPointerEvent(); val c = e.changes.firstOrNull { it.id == d.id } ?: break
                    if (!c.pressed) break
                    set(c.position.x); c.consume()
                }
            }
        },
    ) {
        val pad = 8.dp.toPx(); val y = size.height / 2; val x = pad + (size.width - 2 * pad) * frac
        drawLine(X.faint, Offset(pad, y), Offset(size.width - pad, y), 2.dp.toPx(), StrokeCap.Round)
        drawLine(Color.White.copy(alpha = 0.85f), Offset(pad, y), Offset(x, y), 2.dp.toPx(), StrokeCap.Round)
        drawCircle(Brush.radialGradient(listOf(Color(0x66FFFFFF), Color.Transparent), Offset(x, y), 14.dp.toPx()), 14.dp.toPx(), Offset(x, y))
        drawCircle(Color.White, 5.5.dp.toPx(), Offset(x, y))
    }
}

/** "Off · On" value pair, the way the system settings show a two-state option. */
@Composable
fun XmbToggle(checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.clickable(remember { MutableInteractionSource() }, null) { onChange(!checked) }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        XText("Off", 13.sp, color = if (!checked) X.text else X.faint, glow = !checked)
        XText("  ·  ", 13.sp, color = X.faint)
        XText("On", 13.sp, color = if (checked) X.text else X.faint, glow = checked)
    }
}

/** Underlined text entry with a small caption, no outlined Material box. */
@Composable
fun XmbField(value: String, onChange: (String) -> Unit, label: String, modifier: Modifier = Modifier, singleLine: Boolean = true, maxLines: Int = 1) {
    Column(modifier) {
        XText(label, 10.5.sp, color = X.dim, spacing = 0.8.sp)
        BasicTextField(value, onChange, Modifier.fillMaxWidth().padding(vertical = 4.dp)
            .drawBehind { drawLine(Color.White.copy(alpha = 0.4f), Offset(0f, size.height + 2.dp.toPx()), Offset(size.width, size.height + 2.dp.toPx()), 1.dp.toPx()) },
            textStyle = TextStyle(color = X.text, fontSize = 14.sp, fontFamily = AppFont), cursorBrush = SolidColor(Color.White),
            singleLine = singleLine, maxLines = if (singleLine) 1 else maxLines)
    }
}

/** The focus highlight of option lists: a soft horizontal light bar with hairlines above and below. */
fun Modifier.xmbHighlight(on: Boolean): Modifier = if (!on) this else drawBehind {
    drawRect(Brush.horizontalGradient(listOf(Color(0x33FFFFFF), Color(0x14FFFFFF), Color(0x05FFFFFF))))
    drawLine(Color(0x55FFFFFF), Offset.Zero, Offset(size.width * 0.8f, 0f), 1f)
    drawLine(Color(0x55FFFFFF), Offset(0f, size.height), Offset(size.width * 0.8f, size.height), 1f)
}
