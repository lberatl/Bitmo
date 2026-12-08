package com.bitmo

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.IntSize
import java.util.Locale

private class Round(val bit: Int, val label: String, val c: Offset, val r: Float, val color: Color)
private data class Sp(val id: String, val bit: Int, val label: String, val color: Color)
private data class Trio(val z: Rect, val n: String, val on: Boolean)
private data class Trio2(val c: Offset, val r: Float, val x: Float, val y: Float)

/**
 * Layouts: Game controller, Racing, Racing alternative (see PadDefs). Every control is movable and scalable; sizes are
 * fractions of the screen HEIGHT so circles stay circles on any aspect ratio, and each layout keeps its own dragged positions.
 */
private class PGeo(val w: Float, val h: Float, private val L: UiLayout, val pl: PadLayout) {
    private val pre = pl.prefix
    private val D = PadDefs.of(pl)
    val hasLs = PadDefs.hasLeftStick(pl)
    val hasRs = PadDefs.hasRightStick(pl)
    val bgRs = PadDefs.bgRightStick(pl)
    val analog = PadDefs.analogPedals(pl)
    val bgRsR = h * 0.20f
    private fun id(k: String) = pre + k
    private fun cxy(k: String): Offset { val d = D.getValue(k); return Offset(L.fx(id(k), d.fx) * w, L.fy(id(k), d.fy) * h) }
    private fun sc(k: String) = L.s(id(k)) * D.getValue(k).s
    private fun rect(k: String): Rect {
        val d = D.getValue(k); val c = cxy(k); val s = L.s(id(k)); val hw = d.w * h * s / 2; val hh = d.h * h * s / 2
        return Rect(c.x - hw, c.y - hh, c.x + hw, c.y + hh)
    }
    val lsR = if (hasLs) h * 0.15f * sc("LS") else 0f; val lsC = if (hasLs) cxy("LS") else Offset(-1e6f, -1e6f)
    val rsR = if (hasRs) h * 0.15f * sc("RS") else 0f; val rsC = if (hasRs) cxy("RS") else Offset(-1e6f, -1e6f)
    val lt = rect("LT"); val lb = rect("LB"); val rb = rect("RB"); val rt = rect("RT")
    val menu = Rect(0.45f * w, 0f, 0.55f * w, 0.10f * h)
    val rounds = ArrayList<Round>(); val items = ArrayList<EditItem>()
    var dpC = Offset.Zero; var dpOff = 0f; var dpR = 0f
    var faceC = Offset.Zero

    init {
        if (hasLs) items += EditItem(id("LS"), "Left stick", lsC, lsR * 1.1f, lsR * 1.1f)
        if (hasRs) items += EditItem(id("RS"), "Right stick", rsC, rsR * 1.1f, rsR * 1.1f)
        for ((k, n, z) in listOf(Trio3("LT", "LT", lt), Trio3("LB", "LB", lb), Trio3("RB", "RB", rb), Trio3("RT", "RT", rt)))
            items += EditItem(id(k), n, z.center, z.width / 2, z.height / 2)
        // d-pad: arms never overlap (spacing = 2.18 x radius)
        val ds = sc("DPAD"); val dp = cxy("DPAD")
        val dr = h * 0.062f * ds; val dof = h * 0.135f * ds
        rounds += Round(G.DU, "▲", Offset(dp.x, dp.y - dof), dr, C.white); rounds += Round(G.DD, "▼", Offset(dp.x, dp.y + dof), dr, C.white)
        rounds += Round(G.DL, "◄", Offset(dp.x - dof, dp.y), dr, C.white); rounds += Round(G.DR, "►", Offset(dp.x + dof, dp.y), dr, C.white)
        dpC = dp; dpOff = dof; dpR = dr
        items += EditItem(id("DPAD"), "D-pad", dp, dof + dr, dof + dr)
        val fs = sc("FACE"); val ab = cxy("FACE"); faceC = ab
        val br = h * 0.07f * fs; val bo = h * 0.125f * fs
        rounds += Round(G.Y, "Y", Offset(ab.x, ab.y - bo), br, C.yellow); rounds += Round(G.A, "A", Offset(ab.x, ab.y + bo), br, C.green)
        rounds += Round(G.X, "X", Offset(ab.x - bo, ab.y), br, C.blue); rounds += Round(G.B, "B", Offset(ab.x + bo, ab.y), br, C.red)
        items += EditItem(id("FACE"), "ABXY", ab, bo + br, bo + br)
        for ((k, bit, label, col) in listOf(
            Sp("BACK", G.BACK, "BACK", C.dim), Sp("START", G.START, "START", C.dim), Sp("GUIDE", G.GUIDE, "●", C.green),
            Sp("L3", G.L3, "L3", C.dim), Sp("R3", G.R3, "R3", C.dim),
        )) {
            val r = h * 0.058f * sc(k); val c = cxy(k)
            rounds += Round(bit, label, c, r, col); items += EditItem(id(k), label, c, r, r)
        }
    }

    fun roundAt(p: Offset): Int = rounds.firstOrNull { (p - it.c).getDistance() < it.r * 1.15f }?.bit ?: 0
    fun pedal(z: Rect, p: Offset) = ((z.bottom - p.y) / z.height).coerceIn(0f, 1f)

    /** Stick value from a touch: clamped to the ring, radial dead zone, right/up positive. */
    fun stick(p: Offset, c: Offset, R: Float, dz: Float = 0.08f): Offset {
        var d = p - c; val len = d.getDistance()
        if (len > R) d = d * (R / len)
        val v = d / R; val m = v.getDistance()
        if (m < dz) return Offset.Zero
        return v * (((m - dz) / (1f - dz)) / m)
    }
}

private data class Trio3(val id: String, val n: String, val z: Rect)

/** Solid triangle arrow (vector, so it stays crisp). dir: 0 up, 1 down, 2 left, 3 right. */
private fun DrawScope.arrow(c: Offset, dir: Int, r: Float, color: Color, fill: Boolean) {
    val a = r * 0.5f; val t = a * 0.7f
    val p = Path()
    when (dir) {
        0 -> { p.moveTo(c.x, c.y - a); p.lineTo(c.x + a, c.y + t); p.lineTo(c.x - a, c.y + t) }
        1 -> { p.moveTo(c.x, c.y + a); p.lineTo(c.x + a, c.y - t); p.lineTo(c.x - a, c.y - t) }
        2 -> { p.moveTo(c.x - a, c.y); p.lineTo(c.x + t, c.y - a); p.lineTo(c.x + t, c.y + a) }
        else -> { p.moveTo(c.x + a, c.y); p.lineTo(c.x - t, c.y - a); p.lineTo(c.x - t, c.y + a) }
    }
    p.close()
    if (fill) drawPath(p, color) else drawPath(p, color, style = Stroke(r * 0.12f))
}

private fun dpadDir(bit: Int) = when (bit) { G.DU -> 0; G.DD -> 1; G.DL -> 2; G.DR -> 3; else -> -1 }

internal fun psColor(bit: Int) = when (bit) { G.A -> Color(0xFF6FA8FF); G.B -> Color(0xFFFF5A5F); G.X -> Color(0xFFE98BD0); else -> Color(0xFF55D6A5) }

/** Cross, circle, square, triangle drawn as vectors (no image assets needed). */
internal fun DrawScope.psSymbol(bit: Int, c: Offset, r: Float, color: Color) {
    val sw = r * 0.16f
    when (bit) {
        G.A -> { val k = r * 0.42f; drawLine(color, Offset(c.x - k, c.y - k), Offset(c.x + k, c.y + k), sw); drawLine(color, Offset(c.x - k, c.y + k), Offset(c.x + k, c.y - k), sw) }
        G.B -> drawCircle(color, r * 0.46f, c, style = Stroke(sw))
        G.X -> { val k = r * 0.4f; drawRect(color, Offset(c.x - k, c.y - k), Size(2 * k, 2 * k), style = Stroke(sw)) }
        else -> {
            val p = Path().apply { moveTo(c.x, c.y - r * 0.5f); lineTo(c.x + r * 0.48f, c.y + r * 0.36f); lineTo(c.x - r * 0.48f, c.y + r * 0.36f); close() }
            drawPath(p, color, style = Stroke(sw))
        }
    }
}

private fun Color.mulAlpha(a: Float): Color = if (a >= 0.999f) this else copy(alpha = alpha * a)
private fun easeOutCubic(t: Float): Float { val u = 1f - t.coerceIn(0f, 1f); return 1f - u * u * u }
private fun easeOutBack(t: Float): Float { val u = t.coerceIn(0f, 1f) - 1f; val c = 1.15f; return 1f + (c + 1f) * u * u * u + c * u * u }

private inline fun DrawScope.animControl(
    p: Float, delay: Float, dur: Float, pivot: Offset,
    dx: Float = 0f, dy: Float = 0f, minScale: Float = 0.62f, overshoot: Boolean = true,
    block: (alpha: Float) -> Unit,
) {
    if (p >= 0.999f) { block(1f); return }
    val raw = ((p - delay) / dur).coerceIn(0f, 1f)
    if (raw <= 0.001f) return
    val a = easeOutCubic(raw)
    val k = if (overshoot) easeOutBack(raw) else a
    val sc = minScale + (1f - minScale) * k
    withTransform({ translate(dx * (1f - a), dy * (1f - a)); scale(sc, sc, pivot) }) { block(a) }
}

@Composable
fun GamepadScreen(vm: WheelViewModel, onMenu: () -> Unit) {
    val out = vm.padOut.collectAsState(); val link = vm.link.status.collectAsState(); val set = vm.settings.collectAsState()
    val tiltDeg = vm.tiltDeg.collectAsState()
    val editing = vm.editing.collectAsState(); val selId = vm.selected.collectAsState()
    val m = rememberTextMeasurer()
    var sz by remember { mutableStateOf(IntSize.Zero) }
    var bgRsAnchor by remember { mutableStateOf<Offset?>(null) }
    var bgRsKnob by remember { mutableStateOf<Offset?>(null) }
    val enter = remember { Animatable(0f) }
    LaunchedEffect(set.value.padLayout) {
        bgRsAnchor = null; bgRsKnob = null
        enter.snapTo(0f)
        enter.animateTo(1f, tween(durationMillis = 520, easing = LinearEasing))
    }
    Box(Modifier.fillMaxSize()) {
        Canvas(
            Modifier.fillMaxSize().onSizeChanged { sz = it }.pointerInput(sz) {
                if (sz == IntSize.Zero) return@pointerInput
                val w = sz.width.toFloat(); val h = sz.height.toFloat()
                var menuHeld = false
                var dragId: String? = null; var wasDown = false; var dfx = 0f; var dfy = 0f
                val owner = HashMap<PointerId, Int>()   // sticks and triggers stay held while the finger slides anywhere
                awaitPointerEventScope {
                    while (true) {
                        val ev = awaitPointerEvent()
                        val st = vm.settings.value
                        val g = PGeo(w, h, UiLayout(w, h, st.layout, st.uiScale), st.padLayout)
                        if (vm.editing.value) {                              // layout editor: drag controls, no game input
                            owner.clear(); bgRsAnchor = null; bgRsKnob = null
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
                        var mask = 0; var lx = 0f; var ly = 0f; var rx = 0f; var ry = 0f; var lt = 0f; var rt = 0f; var menu = false
                        var bgActive = false
                        for (c in ev.changes) {
                            if (!c.pressed) {
                                if (owner.remove(c.id) == 5) { bgRsAnchor = null; bgRsKnob = null }
                                continue
                            }
                            val p = c.position
                            var own = owner[c.id] ?: 0
                            if (own == 5 && !g.bgRs) { owner.remove(c.id); bgRsAnchor = null; bgRsKnob = null; own = 0 }
                            if (own == 0) {
                                val lsHit = if (g.bgRs) g.lsR * 1.3f else g.lsR * 1.5f
                                own = when {
                                    g.menu.contains(p) -> 0
                                    g.hasLs && (p - g.lsC).getDistance() < lsHit -> 1
                                    g.hasRs && (p - g.rsC).getDistance() < g.rsR * 1.5f -> 2
                                    g.lt.contains(p) -> 3
                                    g.rt.contains(p) -> 4
                                    g.lb.contains(p) || g.rb.contains(p) || g.roundAt(p) != 0 -> 0
                                    g.bgRs && !owner.containsValue(5) -> { bgRsAnchor = p; bgRsKnob = p; 5 }
                                    else -> 0
                                }
                                if (own != 0) owner[c.id] = own
                            }
                            when (own) {
                                1 -> { val v = g.stick(p, g.lsC, g.lsR); lx = v.x; ly = -v.y }     // clamped to the ring, never snaps back
                                2 -> { val v = g.stick(p, g.rsC, g.rsR); rx = v.x; ry = -v.y }
                                3 -> lt = maxOf(lt, if (g.analog && !st.digitalPedals) maxOf(0.02f, g.pedal(g.lt, p)) else 1f)     // tall racing pedals are analog; above the top = 100 %
                                4 -> rt = maxOf(rt, if (g.analog && !st.digitalPedals) maxOf(0.02f, g.pedal(g.rt, p)) else 1f)
                                5 -> {
                                    // Tethered floating right stick: follows the thumb past dragR so reversing direction is instant.
                                    var anc = bgRsAnchor ?: p
                                    val d = p - anc; val len = d.getDistance()
                                    if (len > g.bgRsR) anc = p - d * (g.bgRsR / len)
                                    bgRsAnchor = anc; bgRsKnob = p; bgActive = true
                                    val v = g.stick(p, anc, g.bgRsR, dz = 0.05f); rx = v.x; ry = -v.y
                                }
                                else -> when {
                                    g.menu.contains(p) -> menu = true
                                    g.lb.contains(p) -> mask = mask or G.LB
                                    g.rb.contains(p) -> mask = mask or G.RB
                                    else -> mask = mask or g.roundAt(p)
                                }
                            }
                            c.consume()
                        }
                        if (!bgActive && !owner.containsValue(5)) { bgRsAnchor = null; bgRsKnob = null }
                        vm.onPadTouch(PadFrame(lx, ly, rx, ry, lt, rt, mask))
                        if (menu && !menuHeld) { owner.clear(); bgRsAnchor = null; bgRsKnob = null; onMenu() }
                        menuHeld = menu
                    }
                }
            }
        ) {
            val s = set.value; val ps = s.skin == PadSkin.PLAYSTATION
            val ap = enter.value
            val g = PGeo(size.width, size.height, UiLayout(size.width, size.height, s.layout, s.uiScale), s.padLayout); val o = out.value; val l = link.value
            drawRect(Brush.verticalGradient(listOf(C.bg1, C.bg2)))
            // background touch-camera surface indicator (subtle when idle, floating ring while dragging)
            if (g.bgRs) {
                val anc = bgRsAnchor; val knb = bgRsKnob
                if (anc != null && knb != null) {
                    val r = g.bgRsR * 0.58f
                    drawCircle(Color.White.copy(alpha = 0.05f), r, anc)
                    drawCircle(Color.White.copy(alpha = 0.28f), r, anc, style = Stroke(2.5f))
                    val k = Offset(anc.x + o.rx * r, anc.y - o.ry * r)
                    drawLine(Color.White.copy(alpha = 0.20f), anc, k, 2f)
                    drawCircle(Color.White.copy(alpha = 0.42f), r * 0.30f, k)
                } else {
                    val hc = Offset(g.w * 0.56f, g.h * 0.54f); val hr = g.h * 0.09f
                    animControl(ap, 0.22f, 0.50f, hc, minScale = 0.85f, overshoot = false) { a ->
                        val col = Color.White.copy(alpha = 0.14f * a)
                        drawCircle(col, hr, hc, style = Stroke(2f))
                        drawCircle(col, hr * 0.18f, hc)
                        for ((dx, dy) in listOf(-1f to 0f, 1f to 0f, 0f to -1f, 0f to 1f)) {
                            drawLine(col, Offset(hc.x + dx * hr * 0.6f, hc.y + dy * hr * 0.6f), Offset(hc.x + dx * hr * 1.25f, hc.y + dy * hr * 1.25f), 2f)
                        }
                        txt(m, "DRAG TO LOOK (RS)", hc.x, hc.y + hr * 1.75f, g.h * 0.032f, Color.White.copy(alpha = 0.18f * a), 1)
                    }
                }
            }
            animControl(ap, 0f, 0.42f, g.menu.center, dy = -g.h * 0.045f, minScale = 0.85f, overshoot = false) { a ->
                for (i in 0..2) drawLine(C.dim.mulAlpha(a), Offset(g.menu.center.x - g.w * 0.015f, g.h * (0.03f + 0.02f * i)), Offset(g.menu.center.x + g.w * 0.015f, g.h * (0.03f + 0.02f * i)), 4f)
            }
            // shoulders / triggers
            val shoulders = listOf(Trio(g.lt, if (ps) "L2" else "LT", o.lt > 0.5f), Trio(g.lb, if (ps) "L1" else "LB", o.buttons and G.LB != 0),
                Trio(g.rb, if (ps) "R1" else "RB", o.buttons and G.RB != 0), Trio(g.rt, if (ps) "R2" else "RT", o.rt > 0.5f))
            shoulders.forEachIndexed { idx, (z, n, on0) ->
                val v = when (n) { "LT", "L2" -> o.lt; "RT", "R2" -> o.rt; else -> 0f }
                val pedal = g.analog && (n == "LT" || n == "L2" || n == "RT" || n == "R2")
                val on = if (pedal) v > 0.02f else on0
                val rad = if (kotlin.math.abs(z.width - z.height) < z.height * 0.1f) minOf(z.width, z.height) / 2f else minOf(26f, z.width / 3f)
                val isLeft = idx < 2
                val dly = if (idx == 0 || idx == 3) 0.04f else 0.11f
                val sdx = if (isLeft) -g.w * 0.055f else g.w * 0.055f
                val sdy = if (pedal) g.h * 0.045f else -g.h * 0.05f
                animControl(ap, dly, 0.52f, z.center, dx = sdx, dy = sdy, minScale = 0.78f, overshoot = false) { a ->
                    box(z, (if (on && !pedal) C.blue else Color(0xFF1C1C21)).mulAlpha(a), rad); boxLine(z, C.line.mulAlpha(a), rad)
                    if (pedal) {
                        val col = if (n == "LT" || n == "L2") C.red else C.green
                        if (v > 0f) box(Rect(z.left + 6, z.bottom - 6 - (z.height - 12) * v, z.right - 6, z.bottom - 6), col.copy(alpha = 0.85f * a), rad * 0.8f)
                        txt(m, "${(v * 100).toInt()}%", z.center.x, z.top + z.height * 0.08f, z.width * 0.28f, C.white.mulAlpha(a), 1)
                    }
                    txt(m, n, z.center.x, if (pedal) z.top + z.height * 0.2f else z.center.y, if (pedal) z.width * 0.3f else z.height * 0.42f, (if (on && !pedal) Color.Black else C.white).mulAlpha(a), 1)
                }
            }
            // sticks (left stick is omitted in PadLayout.TILT)
            val sticks = buildList {
                if (g.hasLs) add(Trio2(g.lsC, g.lsR, o.lx, o.ly))
                if (g.hasRs) add(Trio2(g.rsC, g.rsR, o.rx, o.ry))
            }
            sticks.forEachIndexed { idx, (c, rad, vx, vy) ->
                val sdx = if (c.x < g.w * 0.5f) -g.w * 0.03f else g.w * 0.03f
                animControl(ap, 0.12f + idx * 0.06f, 0.56f, c, dx = sdx, dy = g.h * 0.035f, minScale = 0.55f, overshoot = true) { a ->
                    drawCircle(Color(0xFF050506).mulAlpha(a), rad * 1.1f, c); drawCircle(C.line.mulAlpha(a), rad * 1.1f, c, style = Stroke(3f))
                    val k = Offset(c.x + vx * rad, c.y - vy * rad)
                    drawCircle(Color(0xFF34343B).mulAlpha(a), rad * 0.5f, k); drawCircle(C.dim.mulAlpha(a), rad * 0.5f, k, style = Stroke(3f))
                }
            }
            // compact centre tilt indicator when using the stick-free Tilt layout
            if (s.padLayout == PadLayout.TILT) {
                val z = Rect(g.w * 0.38f, g.h * 0.485f, g.w * 0.62f, g.h * 0.595f)
                animControl(ap, 0.14f, 0.52f, z.center, minScale = 0.72f, overshoot = true) { a ->
                    box(z, C.panel.mulAlpha(a), z.height / 2f); boxLine(z, C.line.mulAlpha(a), z.height / 2f)
                    val cx = z.center.x; val half = z.width / 2f - 14f
                    drawLine(C.dim.mulAlpha(a), Offset(cx, z.top + 8f), Offset(cx, z.bottom - 8f), 2.5f)
                    val ex = cx + o.lx * half
                    box(Rect(minOf(cx, ex), z.top + z.height * 0.28f, maxOf(cx, ex) + 2f, z.bottom - z.height * 0.28f), C.yellow.mulAlpha(a), z.height * 0.22f)
                    val deg = tiltDeg.value
                    val label = if (deg == null) "HOLD PHONE UPRIGHT" else String.format(Locale.US, "TILT %+.0f°", deg)
                    txt(m, label, cx, z.center.y, z.height * 0.34f, C.white.mulAlpha(a), 1)
                }
            }
            // face / d-pad / centre buttons
            var dpIdx = 0; var fcIdx = 0; var spIdx = 0
            for (b in g.rounds) {
                val on = o.buttons and b.bit != 0
                val dir = dpadDir(b.bit)
                val face = b.bit == G.A || b.bit == G.B || b.bit == G.X || b.bit == G.Y
                val dly: Float; val dur: Float; val bdx: Float; val bdy: Float; val minS: Float
                when {
                    dir >= 0 -> { val i = dpIdx++; val v = g.dpC - b.c; dly = 0.18f + i * 0.04f; dur = 0.54f; bdx = v.x * 0.35f; bdy = v.y * 0.35f; minS = 0.48f }
                    face -> { val i = fcIdx++; val v = g.faceC - b.c; dly = 0.18f + i * 0.04f; dur = 0.54f; bdx = v.x * 0.35f; bdy = v.y * 0.35f; minS = 0.48f }
                    else -> { val i = spIdx++; dly = 0.30f + i * 0.045f; dur = 0.50f; bdx = 0f; bdy = g.h * 0.03f; minS = 0.58f }
                }
                animControl(ap, dly, dur, b.c, dx = bdx, dy = bdy, minScale = minS, overshoot = true) { a ->
                    if (dir >= 0) {                                 // basic round d-pad buttons
                        drawCircle((if (on) C.white else C.white.copy(alpha = 0.22f)).mulAlpha(a), b.r, b.c)
                        drawCircle(Color(0x33FFFFFF).mulAlpha(a), b.r, b.c, style = Stroke(2f))
                        arrow(b.c, dir, b.r, (if (on) Color.Black else C.white).mulAlpha(a), true)
                    } else if (ps && face) {
                        val col = psColor(b.bit)
                        drawCircle((if (on) col else Color(0xFF1C1C21)).mulAlpha(a), b.r, b.c)
                        drawCircle(Color(0x33FFFFFF).mulAlpha(a), b.r, b.c, style = Stroke(2f))
                        psSymbol(b.bit, b.c, b.r, (if (on) Color.Black else col).mulAlpha(a))
                    } else {
                        drawCircle((if (on) b.color else b.color.copy(alpha = 0.28f)).mulAlpha(a), b.r, b.c)
                        drawCircle(Color(0x33FFFFFF).mulAlpha(a), b.r, b.c, style = Stroke(2f))
                        val label = if (ps) when (b.bit) { G.BACK -> "CREATE"; G.START -> "OPTIONS"; G.GUIDE -> "PS"; else -> b.label } else b.label
                        txt(m, label, b.c.x, b.c.y, b.r * (if (label.length > 2) 0.42f else 0.9f), (if (on) Color.Black else C.white).mulAlpha(a), 1)
                    }
                }
            }
            val tiltActive = vm.isPadTiltActive(s)
            val name = (if (ps) "DUALSENSE" else "GAMEPAD") + if (tiltActive) " · TILT" else ""
            val tag = if (l.connected) (if (l.hid) "$name · ${l.hidInfo ?: "BLUETOOTH CONNECTED"}" else "$name · PC LINK ${l.rttMs ?: "--"} ms") else (l.error ?: "$name · CONNECTING…")
            animControl(ap, 0.04f, 0.42f, Offset(g.w * 0.5f, g.h * 0.15f), dy = -g.h * 0.03f, minScale = 0.9f, overshoot = false) { a ->
                txt(m, tag, g.w * 0.5f, g.h * 0.15f, g.h * 0.045f, (if (l.connected) C.green else C.yellow).mulAlpha(a), 1)
            }
            if (editing.value) drawEditOverlay(m, g.items, selId.value)
        }
    }
}
