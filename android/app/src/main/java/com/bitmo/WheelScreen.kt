package com.bitmo

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.IntSize
import java.util.Locale
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

object C {
    val bg1 = Color(0xFF0A0A0C); val bg2 = Color(0xFF18181C); val panel = Color(0xFF050506)
    val line = Color(0xFF2B2B31); val white = Color(0xFFF2F2F2); val dim = Color(0xFF8A8A92)
    val red = Color(0xFFE10600); val green = Color(0xFF19D35B); val blue = Color(0xFF2D7CFF); val yellow = Color(0xFFFFD21A)
}

class Key(val id: String, val bit: Int, val label: String, val padXbox: String, val padPs: String, val color: Color, val cx: Float, val cy: Float, val r: Float)

/** All wheel layout in one place (defaults tuned for ~6" phones, overridable by the user), shared by drawing and hit-testing. */
class Geo(val w: Float, val h: Float, private val L: UiLayout) {
    private fun key(bit: Int, name: String, label: String, xb: String, ps: String, dfx: Float, dfy: Float, color: Color): Key {
        val id = "w.$name"
        return Key(id, bit, label, xb, ps, color, L.fx(id, dfx) * w, L.fy(id, dfy) * h, h * 0.058f * L.s(id))
    }
    private fun rect(id: String, dfx: Float, dfy: Float, dw: Float, dh: Float): Rect {
        val s = L.s(id); val cx = L.fx(id, dfx) * w; val cy = L.fy(id, dfy) * h
        return Rect(cx - dw * w * s / 2, cy - dh * h * s / 2, cx + dw * w * s / 2, cy + dh * h * s / 2)
    }
    val keys = listOf(
        key(B.RADIO, "RADIO", "RADIO", "B", "○", 0.125f, 0.155f, C.blue),
        key(B.PIT, "PIT", "PIT", "Y", "△", 0.228f, 0.155f, C.yellow),
        key(B.MULTI, "MFD", "MFD", "BACK", "CR", 0.125f, 0.305f, C.white),
        key(B.PAUSE, "PAUSE", "PAUSE", "START", "OPT", 0.228f, 0.305f, C.dim),
        key(B.DRS, "DRS", "DRS", "A", "✕", 0.772f, 0.155f, C.green),
        key(B.ERS, "OVT", "OVT", "X", "□", 0.875f, 0.155f, C.red),
        key(B.LOOK_L, "LOOKL", "◄LOOK", "RS◄", "RS◄", 0.772f, 0.305f, C.white),
        key(B.LOOK_R, "LOOKR", "LOOK►", "RS►", "RS►", 0.875f, 0.305f, C.white),
    )
    /** Dedicated left-thumb A / ✕ (clutch & menu confirm) button so you can hold clutch + slide throttle together at race start. */
    val clutch = rect("w.CLUTCH", 0.125f, 0.465f, 0.105f, 0.135f)
    val rrL = h * 0.058f * L.s("w.ROTL"); val rrR = h * 0.062f * L.s("w.ROTR")
    val rotLC = Offset(L.fx("w.ROTL", 0.236f) * w, L.fy("w.ROTL", 0.460f) * h)
    val rotRC = Offset(L.fx("w.ROTR", 0.822f) * w, L.fy("w.ROTR", 0.460f) * h)
    // Tall wide pedals (+55% height vs 0.4) for smooth 0-100% modulation on a 6-inch screen
    val brake = rect("w.BRAKE", 0.118f, 0.775f, 0.215f, 0.42f)
    val throttle = rect("w.THR", 0.882f, 0.775f, 0.215f, 0.42f)
    // Wider shift paddles clear of top-left menu and edge back-swipe
    val paddleDown = rect("w.PDN", 0.033f, 0.34f, 0.066f, 0.41f)
    val paddleUp = rect("w.PUP", 0.967f, 0.34f, 0.066f, 0.41f)
    val display = rect("w.DISP", 0.5f, 0.455f, 0.415f, 0.67f)
    private val steerBar = rect("w.STEER", 0.5f, 0.895f, 0.455f, 0.16f)
    val steerL = Rect(steerBar.left, steerBar.top, steerBar.center.x - 0.008f * w, steerBar.bottom)
    val steerR = Rect(steerBar.center.x + 0.008f * w, steerBar.top, steerBar.right, steerBar.bottom)
    val tiltGauge = Rect(steerBar.left, steerBar.top, steerBar.right - 0.088f * w, steerBar.bottom)
    val calBtn = Rect(steerBar.right - 0.080f * w, steerBar.top, steerBar.right, steerBar.bottom)
    val menu = Rect(0f, 0f, 0.08f * w, 0.12f * h)

    private fun item(id: String, label: String, r: Rect) = EditItem(id, label, r.center, r.width / 2, r.height / 2)
    val items: List<EditItem> = keys.map { EditItem(it.id, it.label, Offset(it.cx, it.cy), it.r, it.r) } + listOf(
        item("w.CLUTCH", "A / Clutch", clutch),
        EditItem("w.ROTL", "BIAS knob", rotLC, rrL * 1.3f, rrL * 1.3f), EditItem("w.ROTR", "MODE knob", rotRC, rrR * 1.3f, rrR * 1.3f),
        item("w.BRAKE", "Brake", brake), item("w.THR", "Throttle", throttle), item("w.PDN", "Downshift", paddleDown),
        item("w.PUP", "Upshift", paddleUp), item("w.DISP", "Display", display), item("w.STEER", "Steering bar", steerBar),
    )

    fun pedal(z: Rect, p: Offset) = ((z.bottom - p.y) / z.height).coerceIn(0f, 1f)
    fun rotBit(p: Offset): Int {
        if ((p - rotLC).getDistance() < rrL * 1.4f) return if (p.x < rotLC.x) B.ROTL_CCW else B.ROTL_CW
        if ((p - rotRC).getDistance() < rrR * 1.4f) return if (p.x < rotRC.x) B.ROTR_CCW else B.ROTR_CW
        return 0
    }
}

fun fmtLap(ms: Int?): String = if (ms == null) "--:--.---" else String.format(Locale.US, "%d:%02d.%03d", ms / 60000, ms / 1000 % 60, ms % 1000)
fun fmtSec(ms: Int?): String = if (ms == null) "--.---" else String.format(Locale.US, "%.3f", ms / 1000f)
fun fmtDelta(ms: Int?): String = if (ms == null) "--.---" else String.format(Locale.US, "%+.3f", ms / 1000f)
fun gearLabel(g: Int?): String = when (g) { null -> "-"; 0 -> "N"; -1 -> "R"; else -> g.toString() }

internal fun DrawScope.txt(m: TextMeasurer, s: String, x: Float, y: Float, px: Float, c: Color, al: Int = 0, w: FontWeight = FontWeight.Bold) {
    val r = m.measure(s, TextStyle(color = c, fontSize = px.toSp(), fontWeight = w, fontFamily = AppFont, fontFeatureSettings = "tnum"))
    val tx = when (al) { 1 -> x - r.size.width / 2f; 2 -> x - r.size.width; else -> x }
    drawText(r, topLeft = Offset(tx, y - r.size.height / 2f))
}

internal fun DrawScope.box(r: Rect, c: Color, rad: Float) = drawRoundRect(c, r.topLeft, r.size, CornerRadius(rad))
internal fun DrawScope.boxLine(r: Rect, c: Color, rad: Float, w: Float = 2f) = drawRoundRect(c, r.topLeft, r.size, CornerRadius(rad), style = Stroke(w))
internal fun DrawScope.bar(r: Rect, frac: Float, c: Color) { box(r, Color(0xFF1B1B20), r.height / 2); if (frac > 0f) box(Rect(r.left, r.top, r.left + r.width * frac.coerceIn(0f, 1f), r.bottom), c, r.height / 2) }

private fun carbonPath(w: Float, h: Float): Path {
    val p = Path(); var x = -h
    while (x < w) { p.moveTo(x, h); p.lineTo(x + h, 0f); x += 7f }
    x = 0f
    while (x < w + h) { p.moveTo(x, 0f); p.lineTo(x - h, h); x += 7f }
    return p
}

@Composable
fun WheelScreen(vm: WheelViewModel, plain: Boolean, onMenu: () -> Unit) {
    val tel = vm.telemetry.collectAsState(); val out = vm.output.collectAsState()
    val set = vm.settings.collectAsState(); val link = vm.link.status.collectAsState()
    val mode = vm.mode.collectAsState(); val rotL = vm.rotL.collectAsState(); val rotR = vm.rotR.collectAsState()
    val tiltDeg = vm.tiltDeg.collectAsState()
    val editing = vm.editing.collectAsState(); val selId = vm.selected.collectAsState()
    val m = rememberTextMeasurer()
    var sz by remember { mutableStateOf(IntSize.Zero) }
    val carbon = remember(sz) { carbonPath(sz.width.toFloat(), sz.height.toFloat()) }

    Box(Modifier.fillMaxSize()) {
    Canvas(Modifier.fillMaxSize()) {          // static layer: reads no state, so it is drawn once and replayed
        drawRect(Brush.verticalGradient(listOf(C.bg1, C.bg2)))
        drawPath(carbon, Color(0x12FFFFFF), style = Stroke(1.2f))
        val gw = size.width; val gh = size.height
        box(Rect(-gw * 0.03f, 0f, gw * 0.285f, gh), Color(0xFF0E0E10), gh * 0.08f); boxLine(Rect(-gw * 0.03f, 0f, gw * 0.285f, gh), C.line, gh * 0.08f)
        box(Rect(gw * 0.715f, 0f, gw * 1.03f, gh), Color(0xFF0E0E10), gh * 0.08f); boxLine(Rect(gw * 0.715f, 0f, gw * 1.03f, gh), C.line, gh * 0.08f)
    }
    Canvas(
        Modifier.fillMaxSize().onSizeChanged { sz = it }.pointerInput(sz) {
            if (sz == IntSize.Zero) return@pointerInput
            val w = sz.width.toFloat(); val h = sz.height.toFloat()
            var menuHeld = false; var calHeld = false
            var dragId: String? = null; var wasDown = false; var dfx = 0f; var dfy = 0f
            val owner = HashMap<PointerId, Int>()      // a finger that starts on a pedal keeps it until lifted, wherever it slides
            awaitPointerEventScope {
                while (true) {
                    val ev = awaitPointerEvent()
                    val st = vm.settings.value
                    val g = Geo(w, h, UiLayout(w, h, st.layout, st.uiScale))
                    if (vm.editing.value) {                                  // layout editor: drag controls, no game input
                        owner.clear()
                        val c = ev.changes.firstOrNull()
                        if (c != null) {
                            if (c.pressed) {
                                if (!wasDown) {
                                    val hit = pickItem(g.items, c.position); dragId = hit?.id
                                    if (hit != null) { dfx = hit.center.x / w; dfy = hit.center.y / h; vm.ensureItem(hit.id, dfx, dfy) }
                                    vm.select(dragId)
                                } else {
                                    val d = c.positionChange(); dfx += d.x / w; dfy += d.y / h
                                    dragId?.let { vm.moveItem(it, dfx, dfy) }
                                }
                                c.consume()
                            } else if (wasDown) { vm.saveSettings(); dragId = null }
                            wasDown = c.pressed
                        }
                        continue
                    }
                    var mask = 0; var thr = 0f; var brk = 0f; var dir = 0; var menu = false; var cal = false
                    val tilt = st.tilt
                    for (c in ev.changes) {
                        if (!c.pressed) { owner.remove(c.id); continue }
                        val p = c.position
                        var own = owner[c.id] ?: 0
                        if (own == 0) { own = if (g.throttle.contains(p)) 1 else if (g.brake.contains(p)) 2 else 0; if (own != 0) owner[c.id] = own }
                        when {
                            own == 1 -> thr = max(thr, max(0.02f, g.pedal(g.throttle, p)))   // above the top edge = 100 %
                            own == 2 -> brk = max(brk, max(0.02f, g.pedal(g.brake, p)))
                            g.menu.contains(p) -> menu = true
                            tilt && g.calBtn.contains(p) -> cal = true
                            g.clutch.inflate(8f).contains(p) -> mask = mask or B.DRS         // Xbox A / PS ✕ (clutch launch & confirm)
                            g.paddleUp.inflate(8f).contains(p) -> mask = mask or B.UP
                            g.paddleDown.inflate(8f).contains(p) -> mask = mask or B.DOWN
                            !tilt && g.steerL.contains(p) -> dir -= 1
                            !tilt && g.steerR.contains(p) -> dir += 1
                            else -> {
                                g.keys.firstOrNull { (p - Offset(it.cx, it.cy)).getDistance() < it.r * 1.35f }?.let { mask = mask or it.bit }
                                    ?: run { mask = mask or g.rotBit(p) }
                            }
                        }
                        c.consume()
                    }
                    vm.onTouch(mask, thr, brk, dir.coerceIn(-1, 1))
                    if (cal && !calHeld) vm.calibrate()
                    calHeld = cal
                    if (menu && !menuHeld) onMenu()
                    menuHeld = menu
                }
            }
        }
    ) {
        val t = tel.value; val s = set.value; val o = out.value
        val g = Geo(size.width, size.height, UiLayout(size.width, size.height, s.layout, s.uiScale))
        // --- shift lights ---
        val rev = t.revPct ?: (if (t.rpm != null && t.maxRpm != null && t.maxRpm > 0) t.rpm * 100f / t.maxRpm else null)
        val ledSpan = (s.ledEnd - s.ledStart).coerceAtLeast(0.01f)
        val lit = if (rev == null) 0 else (((rev / 100f - s.ledStart) / ledSpan) * 15f).toInt().coerceIn(0, 15)
        val flash = rev != null && rev / 100f >= s.ledEnd && (System.currentTimeMillis() / 90 % 2 == 0L)
        for (i in 0 until 15) {
            val c = when { i < 5 -> C.green; i < 10 -> C.red; else -> C.blue }
            val on = if (plain) steerLed(i, o.steer) else if (lit >= 15) flash else i < lit
            val cx = g.w * (0.335f + 0.33f * i / 14f); val cy = g.h * 0.062f; val rad = g.h * 0.024f
            drawCircle(Color(0xFF16161A), rad * 1.25f, Offset(cx, cy))
            drawCircle(if (on) c else c.copy(alpha = 0.12f), rad, Offset(cx, cy))
            if (on) drawCircle(c.copy(alpha = 0.25f), rad * 1.9f, Offset(cx, cy))
        }
        if (plain) drawPlainDisplay(m, g.display, o, tiltDeg.value, link.value)
        else drawDisplay(m, g.display, t, s, link.value, mode.value == AppMode.WHEEL_TELEMETRY, o.buttons)
        // --- keys (with Xbox/DualSense badge sub-labels) ---
        val ps = s.skin == PadSkin.PLAYSTATION
        for (k in g.keys) {
            val down = o.buttons and k.bit != 0
            val on = down || (k.bit == B.PIT && t.pitLimiter == true) || (k.bit == B.DRS && t.drs == true)
            drawCircle(Color(0xFF050506), k.r * 1.12f, Offset(k.cx, k.cy))
            drawCircle(if (on) k.color else k.color.copy(alpha = 0.30f), k.r, Offset(k.cx, k.cy))
            drawCircle(Color(0x33FFFFFF), k.r, Offset(k.cx, k.cy), style = Stroke(2f))
            val fg = if (on) Color.Black else C.white
            val sub = if (ps) k.padPs else k.padXbox
            txt(m, k.label, k.cx, k.cy - k.r * 0.22f, k.r * 0.36f, fg, 1)
            txt(m, sub, k.cx, k.cy + k.r * 0.30f, k.r * 0.30f, if (on) Color.Black.copy(alpha = 0.78f) else Color.White.copy(alpha = 0.72f), 1, FontWeight.SemiBold)
        }
        // --- dedicated left-thumb A / ✕ clutch & race-start launch button ---
        run {
            val cz = g.clutch
            val down = o.buttons and B.DRS != 0
            val col = if (ps) Color(0xFF6FA8FF) else C.green
            box(cz, if (down) col else col.copy(alpha = 0.28f), 18f)
            boxLine(cz, if (down) col else col.copy(alpha = 0.75f), 18f, 2.5f)
            val fg = if (down) Color.Black else C.white
            txt(m, if (ps) "✕" else "A", cz.center.x, cz.center.y - cz.height * 0.16f, cz.height * 0.42f, fg, 1)
            txt(m, "CLUTCH", cz.center.x, cz.center.y + cz.height * 0.24f, cz.height * 0.22f, if (down) Color.Black.copy(alpha = 0.8f) else C.white.copy(alpha = 0.85f), 1, FontWeight.SemiBold)
        }
        // --- rotaries (also serve as D-pad for F1 menus & MFD) ---
        for ((c, pos, n) in listOf(Triple(g.rotLC, rotL.value, "BIAS"), Triple(g.rotRC, rotR.value, "MODE"))) {
            val rr = if (n == "BIAS") g.rrL else g.rrR
            drawCircle(Color(0xFF050506), rr * 1.2f, c)
            for (i in 0 until 12) { val a = Math.toRadians(-120.0 + i * 21.8); drawCircle(if (i == pos) C.yellow else C.dim, 3f, Offset(c.x + (rr * 1.1f * cos(a - Math.PI / 2)).toFloat(), c.y + (rr * 1.1f * sin(a - Math.PI / 2)).toFloat())) }
            drawCircle(Color(0xFF26262B), rr * 0.85f, c)
            rotate(-120f + pos * 21.8f, c) { drawLine(C.white, Offset(c.x, c.y - rr * 0.2f), Offset(c.x, c.y - rr * 0.8f), 4.5f) }
            val hint = if (n == "BIAS") "◄ $n ►" else "▼ $n ▲"
            txt(m, hint, c.x, c.y + rr * 1.48f, rr * 0.34f, C.dim, 1)
        }
        // --- tall pedals with 25/50/75% launch & modulation guide ticks ---
        for ((z, v, col, n) in listOf(Quad(g.brake, o.brake, C.red, "BRAKE"), Quad(g.throttle, o.throttle, C.green, "THROTTLE"))) {
            box(z, C.panel, 28f); boxLine(z, C.line, 28f)
            if (v > 0f) box(Rect(z.left + 6, z.bottom - 6 - (z.height - 12) * v, z.right - 6, z.bottom - 6), col.copy(alpha = 0.85f), 22f)
            for (q in 1..3) {
                val ty = z.bottom - 6 - (z.height - 12) * (q * 0.25f)
                val alpha = if (q == 2) 0.34f else 0.16f
                drawLine(Color.White.copy(alpha = alpha), Offset(z.left + 12, ty), Offset(z.right - 12, ty), if (q == 2) 2f else 1.2f)
            }
            txt(m, n, z.center.x, z.top + z.height * 0.10f, z.height * 0.085f, C.white, 1)
            txt(m, "${(v * 100).toInt()}%", z.center.x, z.top + z.height * 0.22f, z.height * 0.08f, C.white, 1)
        }
        for ((z, bit, n) in listOf(Triple(g.paddleDown, B.DOWN, "−"), Triple(g.paddleUp, B.UP, "+"))) {
            val on = o.buttons and bit != 0
            val sub = if (bit == B.DOWN) (if (ps) "L1" else "LB") else (if (ps) "R1" else "RB")
            box(z, if (on) C.blue else Color(0xFF1C1C21), 22f); boxLine(z, C.line, 22f)
            txt(m, n, z.center.x, z.center.y - z.height * 0.07f, z.width * 0.62f, if (on) Color.Black else C.white, 1)
            txt(m, sub, z.center.x, z.center.y + z.height * 0.16f, z.width * 0.28f, if (on) Color.Black.copy(alpha = 0.8f) else C.dim, 1, FontWeight.SemiBold)
        }
        // --- steering row (with one-tap inline CAL button in tilt mode) ---
        if (s.tilt) {
            val z = g.tiltGauge
            box(z, C.panel, 18f); boxLine(z, C.line, 18f)
            val cx = z.center.x; val half = z.width / 2 - 12
            drawLine(C.dim, Offset(cx, z.top + 8), Offset(cx, z.bottom - 8), 3f)
            val ex = cx + o.steer * half
            box(Rect(minOf(cx, ex), z.top + z.height * 0.28f, maxOf(cx, ex) + 2f, z.bottom - z.height * 0.28f), C.yellow, 8f)
            val label = if (tiltDeg.value == null) "TILT: HOLD PHONE UPRIGHT" else String.format(Locale.US, "%+.0f°", tiltDeg.value)
            txt(m, label, cx, z.top + z.height * 0.5f, z.height * 0.30f, C.white, 1)
            val cb = g.calBtn
            box(cb, Color(0xFF1C2434), 18f); boxLine(cb, Color(0x66FFFFFF), 18f, 2f)
            txt(m, "CAL", cb.center.x, cb.center.y - cb.height * 0.11f, cb.height * 0.26f, C.white, 1)
            txt(m, "ZERO", cb.center.x, cb.center.y + cb.height * 0.18f, cb.height * 0.17f, C.dim, 1, FontWeight.SemiBold)
        } else {
            for ((z, d) in listOf(g.steerL to -1, g.steerR to 1)) {
                val on = o.steer * d > 0.05f
                box(z, if (on) C.yellow.copy(alpha = 0.85f) else C.panel, 18f); boxLine(z, C.line, 18f)
                txt(m, if (d < 0) "◄  STEER" else "STEER  ►", z.center.x, z.center.y, z.height * 0.36f, if (on) Color.Black else C.white, 1)
            }
        }
        // --- menu icon ---
        for (i in 0..2) drawLine(C.dim, Offset(g.menu.width * 0.3f, g.menu.height * (0.3f + 0.2f * i)), Offset(g.menu.width * 0.7f, g.menu.height * (0.3f + 0.2f * i)), 4f)
        if (editing.value) drawEditOverlay(m, g.items, selId.value)
    }
    }
}

private data class Quad(val z: Rect, val v: Float, val c: Color, val n: String)

private fun DrawScope.drawDisplay(m: TextMeasurer, D: Rect, t: Telemetry, s: Settings, l: LinkStatus, live: Boolean, btn: Int) {
    fun x(f: Float) = D.left + f * D.width
    fun y(f: Float) = D.top + f * D.height
    val H = D.height
    box(D, Color.Black, 26f); boxLine(D, Color(0xFF3A3A42), 26f, 3f)
    // top row
    txt(m, t.position?.let { "P$it" } ?: "P--", x(0.04f), y(0.07f), H * 0.075f, C.white)
    txt(m, "LAP ${t.lap ?: "--"}/${t.totalLaps ?: "--"}", x(0.5f), y(0.07f), H * 0.07f, C.white, 1)
    val (tag, tagC) = when {
        t.source == "sim" -> "SIMULATED" to C.yellow
        t.source == "replay" -> "REPLAY" to C.blue
        live && l.hid -> (if (l.connected) "BT GAMEPAD · NO TELEMETRY" else (l.error ?: "BT GAMEPAD")) to C.yellow
        live && l.connected && l.gameLive -> "LIVE" to C.green
        live && l.connected -> "PC OK · NO GAME DATA" to C.yellow
        live -> (l.error ?: "CONNECTING…") to C.red
        else -> "--" to C.dim
    }
    txt(m, tag, x(0.96f), y(0.07f), H * 0.05f, tagC, 2)
    // speed / gear / rpm
    val spd = t.speed?.let { if (s.mph) (it * 0.621371f).toInt() else it }
    txt(m, spd?.toString() ?: "--", x(0.20f), y(0.30f), H * 0.19f, C.white, 1)
    txt(m, if (s.mph) "MPH" else "KM/H", x(0.20f), y(0.45f), H * 0.05f, C.dim, 1)
    val gc = if (t.gear == null) C.dim else if (t.gear == 0) C.green else C.white
    txt(m, gearLabel(t.gear), x(0.5f), y(0.30f), H * 0.40f, gc, 1)
    txt(m, t.rpm?.toString() ?: "--", x(0.80f), y(0.30f), H * 0.12f, C.white, 1)
    txt(m, "RPM", x(0.80f), y(0.42f), H * 0.05f, C.dim, 1)
    val rf = if (t.rpm != null && t.maxRpm != null && t.maxRpm > 0) t.rpm.toFloat() / t.maxRpm else 0f
    bar(Rect(x(0.64f), y(0.47f), x(0.96f), y(0.50f)), rf, if (rf > 0.95f) C.blue else C.red)
    // pedals
    bar(Rect(x(0.04f), y(0.545f), x(0.47f), y(0.585f)), t.throttle ?: 0f, C.green)
    bar(Rect(x(0.53f), y(0.545f), x(0.96f), y(0.585f)), t.brake ?: 0f, C.red)
    // lap times
    txt(m, fmtLap(t.curLapMs), x(0.5f), y(0.68f), H * 0.105f, if (t.lapInvalid == true) C.red else C.white, 1)
    txt(m, "S${t.sector ?: "-"}", x(0.04f), y(0.64f), H * 0.055f, C.yellow)
    txt(m, "S1 ${fmtSec(t.s1Ms)}", x(0.04f), y(0.715f), H * 0.042f, C.dim)
    txt(m, "S2 ${fmtSec(t.s2Ms)}", x(0.04f), y(0.77f), H * 0.042f, C.dim)
    txt(m, "▲ ${fmtSec(t.gapAheadMs)}", x(0.96f), y(0.64f), H * 0.05f, C.white, 2)
    txt(m, "▼ ${fmtSec(t.gapBehindMs)}", x(0.96f), y(0.715f), H * 0.05f, C.white, 2)
    txt(m, "LAST ${fmtLap(t.lastLapMs)}", x(0.5f), y(0.78f), H * 0.05f, C.white, 1, FontWeight.Normal)
    txt(m, "BEST ${fmtLap(t.bestLapMs)}", x(0.5f), y(0.84f), H * 0.05f, Color(0xFFB36BFF), 1, FontWeight.Normal)
    val d = t.deltaMs
    txt(m, if (d == null) "Δ --.---" else "Δ ${fmtDelta(d)}", x(0.96f), y(0.80f), H * 0.065f, if (d == null) C.dim else if (d <= 0) C.green else C.red, 2)
    // bottom strip
    val cc = when (t.compound) { "SOFT" -> C.red; "MEDIUM" -> C.yellow; "HARD" -> C.white; "INTER" -> C.green; "WET" -> C.blue; else -> C.dim }
    drawCircle(cc, H * 0.04f, Offset(x(0.06f), y(0.93f)), style = Stroke(5f))
    txt(m, t.compound?.take(1) ?: "-", x(0.06f), y(0.93f), H * 0.045f, cc, 1)
    val wear = t.tyreWear?.maxOrNull()
    txt(m, "W ${wear?.let { "${it.toInt()}%" } ?: "--"}  T ${t.tyreTemp?.joinToString("/") ?: "--"}", x(0.11f), y(0.93f), H * 0.042f, C.white, 0, FontWeight.Normal)
    txt(m, "FUEL ${t.fuelLaps?.let { String.format(Locale.US, "%+.1f", it) } ?: "--"}", x(0.60f), y(0.93f), H * 0.042f, C.white, 0, FontWeight.Normal)
    txt(m, "ERS", x(0.76f), y(0.93f), H * 0.042f, C.dim, 0)
    bar(Rect(x(0.82f), y(0.915f), x(0.92f), y(0.945f)), (t.ersPct ?: 0f) / 100f, C.yellow)
    val drsOn = t.drs == true
    box(Rect(x(0.935f), y(0.90f), x(0.99f), y(0.96f)), if (drsOn) C.green else Color(0xFF1B1B20), 8f)
    txt(m, "D", x(0.9625f), y(0.93f), H * 0.045f, if (drsOn) Color.Black else C.dim, 1)
    // alerts
    val alert = t.safetyCar ?: t.flag?.takeIf { it != "GREEN" }
    if (alert != null) {
        val ac = when (alert) { "RED" -> C.red; "YELLOW", "SC", "VSC" -> C.yellow; "BLUE" -> C.blue; else -> C.white }
        box(Rect(D.left + 6, D.top + 6, D.right - 6, y(0.13f)), ac, 18f)
        txt(m, "$alert", D.center.x, y(0.07f), H * 0.075f, Color.Black, 1)
    }
    if (t.source == "none") txt(m, "NO TELEMETRY", D.center.x, y(0.52f), H * 0.05f, C.dim, 1)
}

private fun steerLed(i: Int, steer: Float): Boolean {
    val d = i - 7
    return when { d == 0 -> true; d > 0 -> steer > 0f && d / 7f <= steer; else -> steer < 0f && -d / 7f <= -steer }
}

/** "Wheel only": no game telemetry is needed or shown. Only real values from this phone and the link. */
private fun DrawScope.drawPlainDisplay(m: TextMeasurer, D: Rect, o: InputFrame, tilt: Float?, l: LinkStatus) {
    fun x(f: Float) = D.left + f * D.width
    fun y(f: Float) = D.top + f * D.height
    val H = D.height
    box(D, Color.Black, 26f); boxLine(D, Color(0xFF3A3A42), 26f, 3f)
    txt(m, "WHEEL ONLY", x(0.04f), y(0.07f), H * 0.06f, C.white)
    val (tag, tc) = when {
        l.hid && l.connected -> "BT GAMEPAD CONNECTED" to C.green
        l.hid -> (l.error ?: "BT GAMEPAD") to C.yellow
        l.connected -> "PC LINK  ${l.rttMs ?: "--"} ms  LOSS ${l.lossPct?.let { String.format(Locale.US, "%.1f", it) } ?: "--"}%" to C.green
        l.error != null -> l.error to C.red
        else -> "CONNECTING…" to C.yellow
    }
    txt(m, tag, x(0.96f), y(0.07f), H * 0.045f, tc, 2)
    val c = Offset(D.center.x, y(0.40f)); val r = H * 0.23f
    rotate(o.steer * 90f, c) {
        drawCircle(Color(0xFF2A2A30), r, c, style = Stroke(H * 0.045f))
        drawLine(Color(0xFF2A2A30), Offset(c.x - r, c.y), Offset(c.x + r, c.y), H * 0.035f)
        drawLine(Color(0xFF2A2A30), c, Offset(c.x, c.y + r), H * 0.035f)
        drawLine(C.red, Offset(c.x, c.y - r - H * 0.02f), Offset(c.x, c.y - r + H * 0.02f), H * 0.03f)
    }
    txt(m, String.format(Locale.US, "%+.0f%%", o.steer * 100f), c.x, c.y, H * 0.085f, C.white, 1)
    txt(m, if (tilt != null) String.format(Locale.US, "TILT %+.0f°", tilt) else "BUTTON / NO TILT", c.x, y(0.71f), H * 0.05f, C.dim, 1)
    txt(m, "THR", x(0.04f), y(0.82f), H * 0.045f, C.dim); bar(Rect(x(0.16f), y(0.80f), x(0.96f), y(0.84f)), o.throttle, C.green)
    txt(m, "BRK", x(0.04f), y(0.92f), H * 0.045f, C.dim); bar(Rect(x(0.16f), y(0.90f), x(0.96f), y(0.94f)), o.brake, C.red)
}

/** Frames around every movable control while the layout editor is open. */
internal fun DrawScope.drawEditOverlay(m: TextMeasurer, items: List<EditItem>, sel: String?) {
    for (it in items) {
        val on = it.id == sel
        val r = Rect(it.center.x - it.halfW, it.center.y - it.halfH, it.center.x + it.halfW, it.center.y + it.halfH)
        boxLine(r, if (on) C.yellow else Color(0xAA19D35B), 12f, if (on) 5f else 2f)
        if (on) txt(m, it.label, r.center.x, r.top - 14f, 22f, C.yellow, 1)
    }
}
