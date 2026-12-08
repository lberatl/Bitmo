package com.bitmo

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.animation.core.animate
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.positionChange
import kotlinx.coroutines.Job
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.Canvas
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/** Home categories, in Cross Media Bar order (left to right). vm.homeCategory holds one of these. */
object Cat { const val USERS = 0; const val SETTINGS = 1; const val GAME = 2; const val WHEEL = 3; const val NETWORK = 4 }

private class Category(val title: String, val icon: XIcon)
private val CATS = listOf(
    Category("Users", XIcon.USERS), Category("Settings", XIcon.SETTINGS), Category("Game", XIcon.GAME),
    Category("Wheel", XIcon.WHEEL), Category("Network", XIcon.NETWORK),
)

/**
 * One entry of a category's vertical list. Tapping it focuses it; tapping the focused entry runs [activate].
 * The focused entry's [panel] (options) or [showcase] (what it starts) is shown on the right.
 */
private class XItem(
    val key: String, val title: String, val sub: String, val icon: XIcon? = null, val thumb: PadLayout? = null,
    val badge: String? = null, val activate: (() -> Unit)? = null,
    val panel: (@Composable () -> Unit)? = null, val showcase: (@Composable () -> Unit)? = null,
)

private fun lerp(a: Float, b: Float, t: Float) = a + (b - a) * t
private fun lerp(a: Dp, b: Dp, t: Float) = a + (b - a) * t

/**
 * Cross Media Bar home: categories in a horizontal row (swipe left/right or tap), the selected category's items in a
 * vertical column through it (swipe up/down or tap), the focused item's options in a translucent panel on the right.
 */
@Composable
fun HomeScreen(vm: WheelViewModel) {
    val st = vm.link.status.collectAsState().value
    val s = vm.settings.collectAsState().value
    val scope = rememberCoroutineScope()
    // Positions are plain floats (category index, focused item index per category); fractions while moving. Only one
    // animation per axis runs at a time and a new drag or tap cancels it, so nothing can pull the bar back afterwards.
    // vm.homeCategory is read once here (the in-game menu sets it before returning home) and written back on change.
    var catF by remember { mutableFloatStateOf(vm.homeCategory.value.coerceIn(0, CATS.lastIndex).toFloat()) }
    val focusF = remember { mutableStateListOf(*Array(CATS.size) { i -> if (i == Cat.GAME) vm.settings.value.padLayout.ordinal.toFloat() else 0f }) }
    var catJob by remember { mutableStateOf<Job?>(null) }; var focusJob by remember { mutableStateOf<Job?>(null) }
    fun goCat(to: Int) { catJob?.cancel(); catJob = scope.launch { animate(catF, to.toFloat(), animationSpec = spring(0.85f, 300f)) { v, _ -> catF = v } } }
    fun goFocus(c: Int, to: Int) { focusJob?.cancel(); focusJob = scope.launch { animate(focusF[c], to.toFloat(), animationSpec = spring(0.85f, 300f)) { v, _ -> focusF[c] = v } } }
    val cat = catF.roundToInt().coerceIn(0, CATS.lastIndex)
    LaunchedEffect(cat) { vm.homeCategory.value = cat }
    if (cat == Cat.NETWORK) NetworkEffects(vm)

    val clock by produceState("") { while (true) { value = SimpleDateFormat("d/M  HH:mm", Locale.getDefault()).format(Date()); delay(20_000) } }
    val link = when (s.transport) {
        Transport.BT_HID -> if (st.connected) "Connected" + (st.hidName?.let { " · $it" } ?: "") else "Not connected"
        Transport.NETWORK -> if (st.connected) "PC program · connected" else "PC program · ${s.host}"
        Transport.BLUETOOTH -> if (st.connected) "PC program · connected" else "PC program · Bluetooth"
    }
    val catSub = listOf(
        "Backup, tips and about",
        "Steering, pedals, look and dashboard",
        "Last used: ${s.padLayout.title}",
        "Tilt or button steering, pedals and paddles",
        if (st.connected) "Connected" + (st.hidName?.let { " to $it" } ?: "") else "Not connected",
    )
    val items = categoryItems(vm, s)
    LaunchedEffect(cat, items[cat].size) {
        val maxIdx = (items[cat].size - 1).coerceAtLeast(0).toFloat()
        if (focusF[cat] > maxIdx) focusF[cat] = maxIdx
    }

    BoxWithConstraints(Modifier.fillMaxSize().clipToBounds()) {
        val W = maxWidth; val H = maxHeight
        val colX = maxOf(W * 0.12f, 72.dp)          // the vertical item column runs through here
        val catY = H * 0.29f                         // centre line of the category row
        val catGap = 104.dp; val rowH = 50.dp; val gapAfter = 20.dp
        val anchorY = catY + 76.dp                   // centre of the focused item
        val panelX = W * 0.47f
        val textX = colX + 58.dp
        val d = LocalDensity.current
        val catGapPx = with(d) { catGap.toPx() }; val rowPx = with(d) { rowH.toPx() }
        val curCat by rememberUpdatedState(cat); val curCount by rememberUpdatedState(items[cat].size)
        val goCatU by rememberUpdatedState(::goCat); val goFocusU by rememberUpdatedState(::goFocus)

        XmbBackground()
        Box(Modifier.fillMaxSize().pointerInput(Unit) {
            // Swipe: decide the axis after the touch slop, then move the bar (left/right) or the column (up/down).
            // Before the slop we look after the children (sliders, scrolling panels win); once locked we consume in the
            // Initial pass so the item under the finger does not also see a tap.
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                var axis = 0; var total = Offset.Zero; val c0 = curCat
                while (true) {
                    val ev = awaitPointerEvent(if (axis == 0) PointerEventPass.Main else PointerEventPass.Initial)
                    val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                    if (!ch.pressed) break
                    if (axis == 0) {
                        if (ch.isConsumed) return@awaitEachGesture
                        total += ch.positionChange()
                        if (total.getDistance() < viewConfiguration.touchSlop) continue
                        axis = if (abs(total.x) > abs(total.y)) 1 else 2
                        catJob?.cancel(); focusJob?.cancel()
                    }
                    val dl = ch.positionChange(); ch.consume()
                    if (axis == 1) catF = (catF - dl.x / catGapPx).coerceIn(-0.3f, CATS.lastIndex + 0.3f)
                    else focusF[c0] = (focusF[c0] - dl.y / rowPx).coerceIn(-0.3f, curCount - 0.7f)
                }
                if (axis == 1) goCatU(catF.roundToInt().coerceIn(0, CATS.lastIndex))
                if (axis == 2) goFocusU(c0, focusF[c0].roundToInt().coerceIn(0, curCount - 1))
            }
        }) {
            // ---- status line (top right), like the system clock area
            Row(Modifier.align(Alignment.TopEnd).padding(top = 14.dp, end = 28.dp), verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.clickable(remember { MutableInteractionSource() }, null) { goCat(Cat.NETWORK) },
                    verticalAlignment = Alignment.CenterVertically) {
                    Canvas(Modifier.size(8.dp)) {
                        val col = if (st.connected) X.ok else Color(0x66FFFFFF)
                        drawCircle(Brush.radialGradient(listOf(col.copy(alpha = 0.6f), Color.Transparent)), size.minDimension); drawCircle(col, size.minDimension / 2)
                    }
                    XText(link, 12.sp, Modifier.padding(start = 8.dp), color = X.dim, maxLines = 1)
                }
                XText(clock, 14.sp, Modifier.padding(start = 18.dp), glow = true, maxLines = 1)
            }
            XText("Bitmo", 13.sp, Modifier.padding(start = 28.dp, top = 14.dp), color = X.dim, spacing = 1.5.sp)

            // ---- right side: options panel or showcase of the focused item
            val focusIdx = focusF[cat].roundToInt().coerceIn(0, items[cat].lastIndex)
            Crossfade(cat to items[cat][focusIdx].key, Modifier.offset(x = panelX).width(W - panelX).fillMaxHeight(), tween(220), label = "panel") { (c, k) ->
                val item = items[c].firstOrNull { x -> x.key == k } ?: return@Crossfade
                SidePanel(catSub[c], item, dark = item.panel != null, connected = c == Cat.NETWORK && st.connected)
            }

            // ---- the vertical item column of the selected category
            val colA = remember(cat) { Animatable(0f) }
            LaunchedEffect(cat) { colA.animateTo(1f, tween(280)) }
            val fp = focusF[cat]
            Box(Modifier.fillMaxSize().graphicsLayer { alpha = colA.value; translationY = (1f - colA.value) * 14.dp.toPx() }) {
                items[cat].forEachIndexed { i, item -> key(item.key) {
                    val dd = i - fp
                    val y = when {
                        dd >= 0f -> anchorY + rowH * dd + gapAfter * minOf(dd, 1f)
                        dd <= -1f -> catY - 62.dp + rowH * (dd + 1f)
                        else -> lerp(catY - 62.dp, anchorY, dd + 1f)
                    }
                    if (y > (-40).dp && y < H + 40.dp) {
                        val f = (1f - abs(dd)).coerceIn(0f, 1f)
                        val a = if (dd < -0.5f) 0.45f else lerp(0.8f, 1f, f)
                        ItemRow(item, f, a, Modifier.offset(x = colX - 48.dp, y = y - 32.dp).width(panelX - colX + 20.dp).height(64.dp)) {
                            if (focusIdx == i && abs(dd) < 0.3f) item.activate?.invoke()
                            else goFocus(cat, i)
                        }
                    }
                } }
            }

            // ---- the horizontal category row (drawn last so it sits above the items that scrolled up). It ends before the
            // right-hand panel: icons fade out as they approach it instead of being drawn on top of the options.
            val cp = catF
            val fadeEnd = panelX - 20.dp
            CATS.forEachIndexed { i, c -> key(i) {
                val dist = abs(i - cp); val f = (1f - dist).coerceIn(0f, 1f)
                val x = colX + catGap * (i - cp)
                val sz = lerp(40.dp, 58.dp, f)
                val edge = ((fadeEnd - (x + sz / 2)) / 56.dp).coerceIn(0f, 1f)          // 1 = clear of the panel, 0 = touching it
                if (x + sz / 2 > (-10).dp && edge > 0f) {
                    Box(Modifier.offset(x = x - sz / 2, y = catY - sz / 2).size(sz)
                        .clickable(remember { MutableInteractionSource() }, null, enabled = edge > 0.5f) { goCat(i) }) {
                        XmbGlyph(c.icon, Modifier.fillMaxSize(), alpha = lerp(0.55f, 1f, f) * edge, glow = f > 0.5f)
                    }
                    if (f > 0.05f) XText(c.title, 13.sp, Modifier.offset(x = x - 60.dp, y = catY + 32.dp).width(120.dp).graphicsLayer { alpha = ((f - 0.5f) * 2f).coerceIn(0f, 1f) * edge },
                        glow = true, maxLines = 1, spacing = 0.4.sp, align = TextAlign.Center)
                }
            } }
        }
    }
}

/** Icon (or wide game thumbnail) + title; the focused one is larger, glows and shows its description. */
@Composable
private fun ItemRow(item: XItem, f: Float, alpha: Float, modifier: Modifier, onClick: () -> Unit) {
    Row(modifier.graphicsLayer { this.alpha = alpha }.clickable(remember { MutableInteractionSource() }, null) { onClick() }, verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width(96.dp).fillMaxHeight(), contentAlignment = Alignment.Center) {
            if (item.thumb != null) {
                val tw = lerp(58.dp, 92.dp, f)
                PadThumb(item.thumb, Modifier.size(tw, tw / 1.8f), f > 0.5f)
            } else if (item.icon != null) {
                XmbGlyph(item.icon, Modifier.size(lerp(30.dp, 44.dp, f)), alpha = lerp(0.8f, 1f, f), glow = f > 0.5f)
            }
        }
        Column(Modifier.padding(start = 10.dp).weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                XText(item.title, lerp(15f, 18f, f).sp, Modifier.weight(1f, fill = false), color = if (f > 0.5f) X.text else X.soft, glow = f > 0.5f, maxLines = 1)
                if (item.badge != null) XText(item.badge, 10.5.sp, Modifier.padding(start = 8.dp), color = Color(0xFF9CC8FF), maxLines = 1, spacing = 0.6.sp)
            }
            if (f > 0.02f) XText(item.sub, 11.5.sp, Modifier.graphicsLayer { this.alpha = f }, color = X.dim, maxLines = 2, lineHeight = 15.sp)
        }
    }
}

/** Right-hand side: translucent option panel (dark = true) or a plain showcase over the waves. */
@Composable
private fun SidePanel(catSub: String, item: XItem, dark: Boolean, connected: Boolean) {
    Box(Modifier.fillMaxSize().then(if (dark) Modifier.drawBehind {
        drawRect(Brush.horizontalGradient(0f to Color.Transparent, 0.06f to Color(0x8C000510), 1f to Color(0xA6000510)))
        drawLine(Color(0x26FFFFFF), Offset(size.width * 0.04f, 0f), Offset(size.width * 0.04f, size.height), 1f)
    } else Modifier)) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(start = 30.dp, end = 30.dp, top = 44.dp, bottom = 28.dp)) {
            XText(catSub.uppercase(), 10.5.sp, color = if (connected) X.ok else X.dim, spacing = 1.4.sp, maxLines = 1)
            if (dark) {
                XText(item.title, 20.sp, Modifier.padding(top = 4.dp, bottom = 6.dp), glow = true)
                Box(Modifier.fillMaxWidth().height(1.dp).background(Brush.horizontalGradient(listOf(Color(0x66FFFFFF), Color.Transparent))))
                Spacer(Modifier.height(4.dp))
                item.panel?.invoke()
            } else {
                Spacer(Modifier.height(10.dp))
                item.showcase?.invoke()
            }
        }
    }
}

/** What a Game or Wheel entry starts: big artwork with a floor reflection, its description and how to start it. */
@Composable
private fun Showcase(title: String, desc: String, badge: String?, hint: String, art: @Composable (Modifier) -> Unit, tip: String? = null) {
    Box(Modifier.widthIn(max = 300.dp).fillMaxWidth().aspectRatio(2.2f)) { art(Modifier.fillMaxSize()) }
    Canvas(Modifier.widthIn(max = 300.dp).fillMaxWidth().height(16.dp)) { reflection(Rect(Offset.Zero, size)) }
    XText(title, 20.sp, glow = true)
    XText(desc, 13.sp, color = X.dim, lineHeight = 18.sp)
    if (badge != null) XText(badge, 12.sp, Modifier.padding(top = 2.dp), color = Color(0xFF9CC8FF))
    XText(hint, 12.sp, Modifier.padding(top = 10.dp), color = X.soft, spacing = 0.6.sp)
    if (tip != null) XText(tip, 12.sp, Modifier.padding(top = 8.dp), color = X.dim, lineHeight = 16.sp)
}

@Composable
private fun categoryItems(vm: WheelViewModel, s: Settings): List<List<XItem>> {
    val st = vm.link.status.collectAsState().value
    val devices = vm.hidDevices.collectAsState().value
    val pcOn = vm.pcShare.running.collectAsState().value

    val users = listOf(
        XItem("backup", "Backup", "Export or import every setting as JSON", XIcon.BACKUP, panel = { BackupPanel(vm) }),
        XItem("tips", "Tips", "Edit layout, test panel, XInput games", XIcon.TIPS, panel = { TipsPanel() }),
        XItem("about", "About Bitmo", "Phone gamepad, racing wheel and telemetry dashboard", XIcon.INFO, panel = { AboutPanel() }),
    )
    val settings = SettingsPart.values().map { p -> XItem("set.${p.name}", p.title, p.sub, p.icon, panel = { SettingsPanel(vm, p) }) }

    val padInfo = mapOf(
        PadLayout.CLASSIC to "Two sticks, shoulders, d-pad and ABXY",
        PadLayout.RACING to "One big stick, tall analog pedals",
        PadLayout.RACING_ALT to "Round shoulder buttons both sides",
        PadLayout.TILT to "Steer by tilting the phone · no left stick, tall pedals",
        PadLayout.TOUCH_LOOK to "Drag anywhere on empty background to move right stick",
    )
    val padIcon = mapOf(
        PadLayout.CLASSIC to XIcon.PAD_CLASSIC,
        PadLayout.RACING to XIcon.PAD_RACING,
        PadLayout.RACING_ALT to XIcon.PAD_RACING_ALT,
        PadLayout.TILT to XIcon.TILT,
        PadLayout.TOUCH_LOOK to XIcon.PAD_TOUCH_LOOK,
    )
    val tip = "Tip: inside a gamepad, tap ≡ at the top for Edit layout. Every control can be dragged and resized."
    val game = PadLayout.values().map { l ->
        val cur = s.padLayout == l
        val tiltNote = if (l != PadLayout.TILT && s.padTilt) " · tilt steering on" else ""
        XItem("pad.${l.name}", l.title, padInfo.getValue(l), icon = padIcon.getValue(l), badge = if (cur) "LAST USED" else null,
            activate = { vm.update { it.copy(padLayout = l) }; vm.setMode(AppMode.GAMEPAD) },
            showcase = { Showcase(l.title, padInfo.getValue(l) + tiltNote, if (cur) "Last used" else null, "Tap again to play",
                { m -> PadThumb(l, m, true) }, tip) })
    }

    fun wheelItem(key: String, title: String, desc: String, icon: XIcon, mode: AppMode) = XItem(key, title, desc, icon, activate = { vm.setMode(mode) },
        showcase = { Showcase(title, desc, null, "Tap again to start", { m -> Box(m, contentAlignment = Alignment.Center) { XmbGlyph(icon, Modifier.size(96.dp), glow = true) } }) })
    val wheel = listOf(
        wheelItem("w.plain", "Wheel", "Steering, pedals, paddles", XIcon.WHEEL, AppMode.WHEEL_PLAIN),
        wheelItem("w.tele", "Wheel + Telemetry", "Live dashboard · needs PC program", XIcon.TELEMETRY, AppMode.WHEEL_TELEMETRY),
        wheelItem("w.sim", "Simulator", "Try it without a PC", XIcon.PLAY, AppMode.SIM),
    )

    val network = buildList {
        if (s.transport == Transport.BT_HID) {
            val (title, sub, _) = hidStatus(vm)
            add(XItem("net.status", title, sub, XIcon.BLUETOOTH, badge = if (st.connected) "CONNECTED" else null, panel = { ConnectStatusPanel(vm) }))
            if (devices.isNotEmpty()) add(XItem("net.devices", "Paired Devices", "${devices.size} paired · tap one to connect", XIcon.DEVICES, panel = { PairedDevicesPanel(vm) }))
        }
        add(XItem("net.pc", "Get the PC Program", "Send it to your computer from this phone · Wi-Fi or USB cable", XIcon.DEVICES,
            badge = if (pcOn) "SHARING" else null, panel = { PcProgramPanel(vm) }))
        add(XItem("net.other", "Other Ways to Connect", "PC program over Wi-Fi, USB cable or Bluetooth serial", XIcon.PLUG, panel = { ConnectMethodPanel(vm) }))
    }
    return listOf(users, settings, game, wheel, network)
}
