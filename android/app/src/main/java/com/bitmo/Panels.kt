package com.bitmo

import android.bluetooth.BluetoothAdapter
import android.content.Intent
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.border
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale

private val NAMES = listOf("UP" to B.UP, "DOWN" to B.DOWN, "DRS" to B.DRS, "OVT" to B.ERS, "PIT" to B.PIT, "RADIO" to B.RADIO,
    "LOOK L" to B.LOOK_L, "LOOK R" to B.LOOK_R, "PAUSE" to B.PAUSE, "MFD" to B.MULTI,
    "ROT-L ◄" to B.ROTL_CCW, "ROT-L ►" to B.ROTL_CW, "ROT-R ◄" to B.ROTR_CCW, "ROT-R ►" to B.ROTR_CW)

private val PAD_NAMES = listOf("A" to G.A, "B" to G.B, "X" to G.X, "Y" to G.Y, "LB" to G.LB, "RB" to G.RB, "L3" to G.L3, "R3" to G.R3,
    "START" to G.START, "BACK" to G.BACK, "GUIDE" to G.GUIDE, "D▲" to G.DU, "D▼" to G.DD, "D◄" to G.DL, "D►" to G.DR)

@Composable
private fun Chips(items: List<Pair<String, Int>>, mask: Int) {
    items.chunked(5).forEach { row ->
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            row.forEach { (n, bit) ->
                val on = mask and bit != 0
                Text(n, fontSize = 11.sp, color = if (on) Color.Black else Color.White,
                    modifier = Modifier.background(if (on) C.green else Color(0xFF26262B), RoundedCornerShape(6.dp)).padding(horizontal = 6.dp, vertical = 3.dp))
            }
        }
        Spacer(Modifier.height(3.dp))
    }
}

/** Controller test: sits over the controls but does not consume touches, so you can press things and watch the outgoing values. */
@Composable
fun TestPanel(vm: WheelViewModel, onClose: () -> Unit) {
    val mode = vm.mode.collectAsState().value
    val o = vm.output.collectAsState().value; val p = vm.padOut.collectAsState().value
    val l = vm.link.status.collectAsState().value; val tilt = vm.tiltDeg.collectAsState().value
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(Modifier.fillMaxWidth(0.30f).background(Color(0xE6000000), RoundedCornerShape(16.dp)).padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("CONTROLLER TEST  (values being sent)", color = C.yellow, fontSize = 12.sp, modifier = Modifier.weight(1f))
                Text("✕", color = Color.White, fontSize = 20.sp, modifier = Modifier.clickable { onClose() }.background(Color(0xFF3A3A42), RoundedCornerShape(8.dp)).padding(horizontal = 12.dp, vertical = 4.dp))
            }
            if (mode == AppMode.GAMEPAD) {
                Text(String.format(Locale.US, "LS %+.2f %+.2f  RS %+.2f %+.2f", p.lx, p.ly, p.rx, p.ry), color = Color.White, fontSize = 12.sp)
                Text(String.format(Locale.US, "LT %.2f  RT %.2f", p.lt, p.rt), color = Color.White, fontSize = 12.sp)
                if (vm.isPadTiltActive(vm.settings.collectAsState().value)) Text("TILT → LS X  ${tilt?.let { String.format(Locale.US, "%+.1f°", it) } ?: "n/a"}  CAL ${vm.calibrated.collectAsState().value}", color = C.dim, fontSize = 11.sp)
                Spacer(Modifier.height(6.dp)); Chips(PAD_NAMES, p.buttons)
            } else {
                Canvas(Modifier.fillMaxWidth().height(20.dp).padding(vertical = 4.dp)) {
                    drawRect(Color(0xFF1B1B20)); drawLine(C.dim, Offset(size.width / 2, 0f), Offset(size.width / 2, size.height), 2f)
                    val ex = size.width / 2 * (1 + o.steer)
                    drawRect(C.yellow, Offset(minOf(size.width / 2, ex), 0f), androidx.compose.ui.geometry.Size(kotlin.math.abs(ex - size.width / 2), size.height))
                }
                Text(String.format(Locale.US, "STEER %+.3f  THR %.2f  BRK %.2f", o.steer, o.throttle, o.brake), color = Color.White, fontSize = 12.sp)
                Text("TILT ${tilt?.let { String.format(Locale.US, "%+.1f°", it) } ?: "n/a"}  CAL ${vm.calibrated.collectAsState().value}", color = C.dim, fontSize = 11.sp)
                Spacer(Modifier.height(6.dp)); Chips(NAMES, o.buttons)
            }
            Text(if (vm.needLink(mode)) "LINK ${if (l.connected) "UP" else "DOWN"}  RTT ${l.rttMs ?: "--"} ms  LOSS ${l.lossPct ?: "--"}%" else "LINK: not used in this mode", color = C.dim, fontSize = 11.sp)
        }
    }
}

/** In-game menu (≡): the translucent in-game overlay of the system menu, over the running controls. */
@Composable
fun MenuOverlay(vm: WheelViewModel, test: Boolean, onTest: () -> Unit, onSettings: () -> Unit, onEdit: () -> Unit) {
    val mode = vm.mode.collectAsState().value; val s = vm.settings.collectAsState().value
    val gp = mode == AppMode.GAMEPAD
    Box(Modifier.fillMaxSize().background(Color(0xC0000814)).clickable(remember { MutableInteractionSource() }, null) { vm.menuOpen.value = false }, contentAlignment = Alignment.Center) {
        Column(
            Modifier.fillMaxWidth()
                .background(Brush.verticalGradient(listOf(Color(0x00122C66), Color(0xE0102A60), Color(0xE00A1D47), Color(0x000A1D47))))
                .clickable(enabled = false) {}.padding(horizontal = 40.dp, vertical = 22.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp), horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            XText(when (mode) { AppMode.WHEEL_TELEMETRY -> "WHEEL + TELEMETRY"; AppMode.WHEEL_PLAIN -> "WHEEL ONLY"; AppMode.GAMEPAD -> "GAMEPAD"; else -> "SIMULATOR" },
                14.sp, glow = true, spacing = 2.sp)
            if (vm.isWheel(mode)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    XmbButton("Calibrate tilt (hold level now)", enabled = s.tilt) { vm.calibrate(); vm.menuOpen.value = false }
                    XmbButton(if (s.tilt) "Steering: TILT" else "Steering: BUTTONS") { vm.setTilt(!s.tilt) }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    XText("Driving feel:", 12.sp, color = X.dim)
                    DrivePreset.values().forEach { p ->
                        XmbButton(p.label) { vm.applyPreset(p) }
                    }
                }
            }
            if (gp) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (s.padLayout == PadLayout.TILT) {
                    XmbButton("Calibrate tilt (hold level now)") { vm.calibrate(); vm.menuOpen.value = false }
                } else {
                    XmbButton(if (s.padTilt) "Tilt steering: ON  (left stick X)" else "Tilt steering: OFF") { vm.setPadTilt(!s.padTilt) }
                    if (s.padTilt) XmbButton("Calibrate tilt (hold level now)") { vm.calibrate(); vm.menuOpen.value = false }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                XmbButton("Edit layout", onClick = onEdit)
                XmbButton(if (test) "Hide test panel" else "Show test panel", onClick = onTest)
                XmbButton("Settings", onClick = onSettings)
            }
            if (gp) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                XmbButton("Layout: ${s.padLayout.title}  (tap to change)") { vm.update { it.copy(padLayout = PadLayout.values()[(it.padLayout.ordinal + 1) % PadLayout.values().size]) } }
                XmbButton(if (s.skin == PadSkin.XBOX) "Skin: Xbox  (tap for DualSense)" else "Skin: DualSense  (tap for Xbox)") {
                    vm.update { it.copy(skin = if (it.skin == PadSkin.XBOX) PadSkin.PLAYSTATION else PadSkin.XBOX) }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                XmbButton("Home / switch mode") { vm.setMode(AppMode.HOME) }
                XmbButton("Close") { vm.menuOpen.value = false }
            }
            if ((vm.isWheel(mode) || (gp && vm.isPadTiltActive(s))) && !vm.tilt.available) XText("No gravity/accelerometer sensor found: use button steering.", 12.sp, color = C.red)
        }
    }
}

@Composable
fun EditBar(vm: WheelViewModel) {
    val sel = vm.selected.collectAsState().value
    val mode = vm.mode.collectAsState().value
    val padPre = vm.settings.collectAsState().value.padLayout.prefix
    Box(Modifier.fillMaxSize().padding(top = 8.dp), contentAlignment = Alignment.TopCenter) {
        Row(Modifier.background(Brush.verticalGradient(listOf(Color(0xE0122C66), Color(0xE00A1D47))), RoundedCornerShape(4.dp)).padding(8.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            XText(sel?.substringAfter('.') ?: "Drag any control. Tap one to resize it", 12.sp, Modifier.padding(horizontal = 6.dp), glow = sel != null, maxLines = 1)
            XmbButton("−", enabled = sel != null) { vm.scaleSelected(0.9f) }
            XmbButton("+", enabled = sel != null) { vm.scaleSelected(1.1f) }
            XmbButton("Reset item", enabled = sel != null) { vm.resetSelected() }
            XmbButton("Reset all") { vm.resetLayout(if (mode == AppMode.GAMEPAD) padPre else "w.") }
            XmbButton("Done") { vm.setEditing(false) }
        }
    }
}

// ---------------------------------------------------------------- XMB option rows and the per-item option panels ----------------------------------------------------------------

@Composable
internal fun PsRow(content: @Composable RowScope.() -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 42.dp).drawBehind { drawLine(X.hair, Offset(0f, size.height), Offset(size.width, size.height), 1f) }
        .padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically, content = content)
}

@Composable
internal fun SectionTitle(text: String) {
    XText(text.uppercase(), 10.5.sp, Modifier.padding(top = 14.dp, bottom = 2.dp, start = 8.dp), color = X.dim, spacing = 1.6.sp)
}

@Composable
internal fun InfoText(text: String) { XText(text, 12.5.sp, Modifier.padding(horizontal = 8.dp, vertical = 3.dp), color = X.dim, lineHeight = 17.sp) }

@Composable
internal fun SliderRow(label: String, v: Float, range: ClosedFloatingPointRange<Float>, fmt: String = "%.2f", scale: Float = 1f, onChange: (Float) -> Unit) {
    PsRow {
        XText(label, 14.sp, Modifier.width(150.dp), color = X.soft, maxLines = 2)
        XmbSlider(v.coerceIn(range.start, range.endInclusive), onChange, range, Modifier.weight(1f))
        XText(String.format(Locale.US, fmt, v * scale), 13.sp, Modifier.width(58.dp).padding(start = 6.dp), color = X.dim, maxLines = 1)
    }
}

@Composable
internal fun SwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    PsRow { XText(label, 14.sp, Modifier.weight(1f), color = X.soft); XmbToggle(checked, onChange) }
}

/** Radio option, with the soft light-bar highlight of the system option lists. */
@Composable
internal fun ChoiceRow(title: String, sub: String?, selected: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().xmbHighlight(selected).clickable(remember { MutableInteractionSource() }, null) { onClick() }.padding(horizontal = 8.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Canvas(Modifier.size(14.dp)) {
            drawCircle(Color.White.copy(alpha = if (selected) 0.9f else 0.45f), size.minDimension / 2 - 1f, style = androidx.compose.ui.graphics.drawscope.Stroke(1.2.dp.toPx()))
            if (selected) { drawCircle(Brush.radialGradient(listOf(Color(0x99FFFFFF), Color.Transparent)), size.minDimension); drawCircle(Color.White, size.minDimension * 0.22f) }
        }
        Column(Modifier.weight(1f).padding(start = 12.dp)) {
            XText(title, 15.sp, color = if (selected) X.text else X.soft, glow = selected)
            if (sub != null) XText(sub, 11.5.sp, color = X.dim)
        }
    }
}

@Composable
private fun CfgEditor(title: String?, c: SteerConfig, tilt: Boolean, onChange: (SteerConfig) -> Unit) {
    if (title != null) SectionTitle(title)
    SliderRow("Sensitivity", c.sensitivity, 0.3f..3f) { onChange(c.copy(sensitivity = it)) }
    SliderRow("Dead zone", c.deadZone, 0f..0.3f) { onChange(c.copy(deadZone = it)) }
    SliderRow("Expo", c.expo, 0f..1f) { onChange(c.copy(expo = it)) }
    SliderRow("Smoothing", c.smoothing, 0f..1f) { onChange(c.copy(smoothing = it)) }
    if (tilt) SliderRow("Full lock angle", c.maxAngleDeg, 15f..120f, "%.0f°") { onChange(c.copy(maxAngleDeg = it)) }
    else { SliderRow("Press speed", c.buttonRate, 1f..10f, "%.1f") { onChange(c.copy(buttonRate = it)) }; SliderRow("Return speed", c.buttonReturn, 1f..12f, "%.1f") { onChange(c.copy(buttonReturn = it)) } }
    SwitchRow("Invert direction", c.invert) { onChange(c.copy(invert = it)) }
}

@Composable
private fun TiltAxisChoices(vm: WheelViewModel) {
    val s = vm.settings.collectAsState().value
    ChoiceRow("Wheel", "Screen faces you, rotate like a wheel", s.axis == TiltAxis.WHEEL) { vm.update { it.copy(axis = TiltAxis.WHEEL) } }
    ChoiceRow("Flat", "Held like a gamepad, tilt sideways", s.axis == TiltAxis.FLAT) { vm.update { it.copy(axis = TiltAxis.FLAT) } }
}

/** Settings › Tilt Steering: saved tilt option for other gamepad layouts, hold axis, live angle and calibration. */
@Composable
internal fun GamepadTiltPanel(vm: WheelViewModel) {
    val s = vm.settings.collectAsState().value
    val deg = vm.tiltDeg.collectAsState().value
    SwitchRow("Tilt on other gamepad layouts", s.padTilt) { vm.setPadTilt(it) }
    InfoText("The Tilt layout in Game always steers the left stick by tilting (with the left stick hidden). Switch this on to also keep tilt steering active on the other layouts — saved in your settings.")
    if (!vm.tilt.available) XText("No gravity/accelerometer sensor found: use the stick.", 12.sp, Modifier.padding(horizontal = 8.dp), color = C.red)
    else Row(Modifier.padding(horizontal = 8.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        XmbButton("Calibrate centre") { vm.calibrate() }
        if (deg != null) XText(String.format(Locale.US, "Current angle %+.1f°", deg), 12.5.sp, color = X.dim)
    }
    SectionTitle("Tilt axis")
    TiltAxisChoices(vm)
    InfoText("Sensitivity, dead zone, expo, smoothing and full lock angle are under Settings › Tilt Profile.")
}

/** Settings category: one XMB item per former section; the options open in the panel on the right. */
internal enum class SettingsPart(val title: String, val sub: String, val icon: XIcon) {
    AXIS("Tilt Steering", "How you hold the phone, live angle and saved gamepad tilt", XIcon.TILT),
    TILT("Tilt Profile", "Sensitivity, dead zone, expo, smoothing, full lock", XIcon.SLIDERS),
    BUTTON("Button Profile", "Steering with on-screen buttons", XIcon.SLIDERS),
    HID("Gamepad Buttons", "Bluetooth gamepad: button order and swaps", XIcon.BUTTONS),
    PEDALS("Pedals", "Throttle and brake curves", XIcon.PEDALS),
    LOOK("Look", "Control size, Xbox or DualSense layout", XIcon.LOOK),
    DASH("Dashboard", "Shift LEDs and speed units", XIcon.GAUGE),
}

@Composable
internal fun SettingsPanel(vm: WheelViewModel, part: SettingsPart) {
    val s = vm.settings.collectAsState().value
    when (part) {
        SettingsPart.AXIS -> GamepadTiltPanel(vm)
        SettingsPart.TILT -> {
            SectionTitle("Quick driving preset (steering + pedal curves)")
            Row(Modifier.padding(horizontal = 8.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DrivePreset.values().forEach { p -> XmbButton(p.label) { vm.applyPreset(p) } }
            }
            InfoText("Easy (6\") softens centre steering & initial throttle so a 6-inch phone feels steady on straights and exits.")
            CfgEditor(null, s.tiltCfg, true) { c -> vm.update { it.copy(tiltCfg = c) } }
        }
        SettingsPart.BUTTON -> CfgEditor(null, s.btnCfg, false) { c -> vm.update { it.copy(btnCfg = c) } }
        SettingsPart.HID -> {
            ChoiceRow("Android / Xbox order", "Use this for Android games, TVs and tablets", s.hidMap == HidMap.ANDROID) { vm.update { it.copy(hidMap = HidMap.ANDROID) } }
            ChoiceRow("Sequential order", "A, B, X, Y, LB, RB in a row (older layout)", s.hidMap == HidMap.SEQUENTIAL) { vm.update { it.copy(hidMap = HidMap.SEQUENTIAL) } }
            SwitchRow("Swap X and Y", s.swapXY) { v -> vm.update { it.copy(swapXY = v) } }
            SwitchRow("Swap A and B", s.swapAB) { v -> vm.update { it.copy(swapAB = v) } }
            InfoText("These take effect immediately and need no new pairing. If the other device still shows the old layout, forget this phone there and pair again.")
        }
        SettingsPart.PEDALS -> {
            SliderRow("Throttle curve", s.throttleGamma, 0.5f..2f) { vm.update { s2 -> s2.copy(throttleGamma = it) } }
            SliderRow("Brake curve", s.brakeGamma, 0.5f..2f) { vm.update { s2 -> s2.copy(brakeGamma = it) } }
            SwitchRow("Pedals as buttons (touch = 100 %, release = 0)", s.digitalPedals) { v -> vm.update { it.copy(digitalPedals = v) } }
        }
        SettingsPart.LOOK -> {
            SliderRow("Control size", s.uiScale, 0.6f..1.6f) { vm.update { s2 -> s2.copy(uiScale = it) } }
            ChoiceRow("Xbox layout", null, s.skin == PadSkin.XBOX) { vm.update { it.copy(skin = PadSkin.XBOX) } }
            ChoiceRow("DualSense layout", null, s.skin == PadSkin.PLAYSTATION) { vm.update { it.copy(skin = PadSkin.PLAYSTATION) } }
        }
        SettingsPart.DASH -> {
            SliderRow("Shift LEDs start", s.ledStart, 0.4f..0.95f) { vm.update { s2 -> s2.copy(ledStart = minOf(it, s2.ledEnd - 0.03f)) } }
            SliderRow("Shift LEDs all-on", s.ledEnd, 0.5f..1f) { vm.update { s2 -> s2.copy(ledEnd = maxOf(it, s2.ledStart + 0.03f)) } }
            SwitchRow("Show mph", s.mph) { v -> vm.update { it.copy(mph = v) } }
        }
    }
}

// ---- Network ----

/** Starts the Bluetooth gamepad and refreshes names while the Network category is on screen. */
@Composable
internal fun NetworkEffects(vm: WheelViewModel) {
    LaunchedEffect(Unit) { vm.refreshBtName(); vm.refreshHidDevices(); if (vm.settings.value.transport == Transport.BT_HID) vm.startHid() }
}

/** Title and one line for the Bluetooth gamepad status item. */
@Composable
internal fun hidStatus(vm: WheelViewModel): Triple<String, String, Boolean> {
    val st = vm.link.status.collectAsState().value
    val name = vm.btName.collectAsState().value
    val ready = st.error?.startsWith("REGISTERED") == true
    val title = when { st.connected -> "Connected" + (st.hidName?.let { " to $it" } ?: ""); ready -> "Ready to pair"; else -> "Getting ready…" }
    val sub = when {
        st.connected -> st.hidInfo ?: "Your controls are being sent"
        ready -> "On the other device (PC, tablet or phone) open Bluetooth and pick “${name.ifEmpty { "this phone" }}”."
        else -> st.error ?: "Starting Bluetooth…"
    }
    return Triple(title, sub, ready)
}

@Composable
internal fun ConnectStatusPanel(vm: WheelViewModel) {
    val s = vm.settings.collectAsState().value
    val st = vm.link.status.collectAsState().value
    val permOk = vm.btPermissionOk.collectAsState().value
    val ctx = LocalContext.current
    val (title, sub, ready) = hidStatus(vm)
    if (!permOk) PsRow {
        XText("Bluetooth access is needed to pair", 14.sp, Modifier.weight(1f), color = X.warn)
        XmbButton("Allow") { vm.requestPermissions?.invoke() }
    }
    if (s.lastHost.isNotEmpty() && s.pairedVersion < Hid.VERSION) Column(Modifier.fillMaxWidth().xmbHighlight(true).padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        XText("Buttons wrong on the other device?", 15.sp, color = X.warn)
        XText("This update changed the button layout, and the other device remembers the layout from when it first paired. On that device, forget this phone in Bluetooth settings, then tap Pair a new device here.", 12.5.sp, color = X.dim, lineHeight = 17.sp)
        XmbButton("I paired again") { vm.update { it.copy(pairedVersion = Hid.VERSION) } }
    }
    Row(Modifier.padding(start = 8.dp, top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Canvas(Modifier.size(10.dp)) {
            val col = if (st.connected) X.ok else if (ready) Color(0xFF8FC3FF) else X.dim
            drawCircle(Brush.radialGradient(listOf(col.copy(alpha = 0.6f), Color.Transparent)), size.minDimension); drawCircle(col, size.minDimension / 2)
        }
        XText(title, 19.sp, Modifier.padding(start = 10.dp), glow = true)
    }
    InfoText(sub)
    Row(Modifier.padding(start = 8.dp, top = 6.dp, bottom = 4.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        if (st.connected) XmbButton("Disconnect") { vm.hidDisconnect() }
        else {
            XmbButton("Pair a new device") {
                vm.update { it.copy(pairedVersion = Hid.VERSION) }
                vm.hidReregister()
                runCatching { ctx.startActivity(Intent(BluetoothAdapter.ACTION_REQUEST_DISCOVERABLE).putExtra(BluetoothAdapter.EXTRA_DISCOVERABLE_DURATION, 300)) }
            }
            XmbButton("Retry") { vm.hidReregister(); vm.refreshHidDevices() }
        }
    }
    InfoText("Keep this app open while pairing. The next time, it reconnects to the last device by itself.")
}

@Composable
internal fun PairedDevicesPanel(vm: WheelViewModel) {
    val st = vm.link.status.collectAsState().value
    val devices = vm.hidDevices.collectAsState().value
    if (devices.isEmpty()) InfoText("No paired devices yet.")
    devices.forEach { (n, a) ->
        val on = st.connected && a == st.hidAddress           // only the device Android confirms as connected
        ChoiceRow(n, if (on) "Connected · tap to disconnect" else "Not connected · tap to connect", on) { if (on) vm.hidDisconnect() else vm.hidConnect(a) }
    }
}

@Composable
internal fun ConnectMethodPanel(vm: WheelViewModel) {
    val s = vm.settings.collectAsState().value
    val discovery = vm.discovery.collectAsState().value
    var host by remember { mutableStateOf(s.host) }; var port by remember { mutableStateOf(s.port.toString()) }
    LaunchedEffect(s.host, s.port) { host = s.host; port = s.port.toString() }
    ChoiceRow("Bluetooth gamepad", "Nothing to install · PC, Linux, Android tablet/TV or another phone", s.transport == Transport.BT_HID) { vm.update { it.copy(transport = Transport.BT_HID) } }
    ChoiceRow("Wi-Fi or USB cable", "Needs the PC program · the cable works as a network (USB tethering), not as a USB gamepad", s.transport == Transport.NETWORK) { vm.update { it.copy(transport = Transport.NETWORK) } }
    ChoiceRow("Bluetooth serial", "Needs the PC program", s.transport == Transport.BLUETOOTH) { vm.update { it.copy(transport = Transport.BLUETOOTH) } }
    if (s.transport == Transport.NETWORK) {
        PsRow {
            XmbField(host, { host = it }, "PC IP ADDRESS", Modifier.weight(1f))
            Spacer(Modifier.width(14.dp))
            XmbField(port, { port = it.filter(Char::isDigit).take(5) }, "PORT", Modifier.width(90.dp))
        }
        Row(Modifier.padding(start = 8.dp, top = 6.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            XmbButton("Apply") { vm.update { it.copy(host = host.trim(), port = (port.toIntOrNull() ?: 20778).coerceIn(1024, 65535)) } }
            XmbButton("Find PC") { vm.discover() }
        }
        if (discovery.isNotEmpty()) InfoText(discovery)
        RumbleSetting(vm)
        InfoText("Needs BitmoCompanion.exe on the PC (Network › Get the PC Program). USB cable: turn on USB tethering, run open-firewall.bat once as administrator (Windows treats the tethering network as Public and blocks it otherwise), then tap Find PC.")
    } else if (s.transport == Transport.BLUETOOTH) {
        InfoText("1) Pair phone and PC in the system Bluetooth settings. 2) On the PC find this phone's OUTGOING COM port (Bluetooth settings > More Bluetooth options > COM Ports). 3) Run: BitmoCompanion.exe --serial COMx. 4) Pick a mode first, then start the companion.")
        RumbleSetting(vm)
    }
    SliderRow("Input send rate", s.sendHz.toFloat(), 20f..120f, "%.0f Hz") { vm.update { s2 -> s2.copy(sendHz = it.toInt()) } }
}

/** Game vibration: the PC program forwards what the game sends to the virtual Xbox pad's motors. */
@Composable
internal fun RumbleSetting(vm: WheelViewModel) {
    val s = vm.settings.collectAsState().value
    if (!vm.link.rumble.available) { InfoText("This phone has no vibration motor."); return }
    SwitchRow("Vibration from the game", s.rumble > 0f) { on -> vm.update { it.copy(rumble = if (on) 0.8f else 0f) } }
    if (s.rumble > 0f) SliderRow("Vibration strength", s.rumble, 0.1f..1f, "%.0f%%", scale = 100f) { v -> vm.update { it.copy(rumble = v) } }
}

/** Network › Get the PC Program: the phone serves the bundled program to the PC over Wi-Fi or a USB cable. */
@Composable
internal fun PcProgramPanel(vm: WheelViewModel) {
    val on = vm.pcShare.running.collectAsState().value
    val ctx = LocalContext.current
    var failed by remember { mutableStateOf(false) }
    var urls by remember { mutableStateOf(vm.pcShare.urls()) }
    LaunchedEffect(on) { while (on) { urls = vm.pcShare.urls(); kotlinx.coroutines.delay(2000) } }     // tethering may come up later
    InfoText("Windows never installs anything from a connected phone by itself, so this takes one download and a double-click. The phone hands over the program; nothing is uploaded anywhere.")
    SectionTitle("1 · Connect phone and PC")
    InfoText("Same Wi-Fi, or a USB cable with USB tethering switched on (the cable then works as a network).")
    Row(Modifier.padding(start = 8.dp, top = 2.dp, bottom = 4.dp)) {
        XmbButton("Open USB tethering settings") {
            runCatching { ctx.startActivity(Intent("android.settings.TETHER_SETTINGS")) }
                .onFailure { runCatching { ctx.startActivity(Intent(android.provider.Settings.ACTION_WIRELESS_SETTINGS)) } }
        }
    }
    SectionTitle("2 · Share the program")
    SwitchRow("Share the PC program from this phone", on) { want -> if (want) failed = !vm.pcShare.start() else vm.pcShare.stop() }
    if (failed) XText("Could not open port ${PcShare.PORT}. Close other apps that use it and try again.", 12.5.sp, Modifier.padding(horizontal = 8.dp), color = C.red)
    if (vm.pcShare.files.isEmpty()) InfoText("This build of the app has no PC program bundled. Get BitmoCompanion.exe from the project's releases instead.")
    if (on) {
        SectionTitle("3 · On the PC, open in a browser")
        if (urls.isEmpty()) InfoText("No network yet. Join the same Wi-Fi or switch on USB tethering.")
        urls.forEach { XText(it, 17.sp, Modifier.padding(horizontal = 8.dp, vertical = 2.dp), glow = true) }
        InfoText("Download BitmoCompanion.exe and run it. Windows may warn about an unknown publisher: More info › Run anyway. The first start asks for the ViGEmBus driver once. Then pick Wi-Fi or USB cable under Other Ways to Connect and tap Find PC.")
    }
}

// ---- Users (former "More") ----

@Composable
internal fun BackupPanel(vm: WheelViewModel) {
    val s = vm.settings.collectAsState().value
    var json by remember { mutableStateOf("") }; var note by remember { mutableStateOf("") }
    val clip = LocalClipboardManager.current
    SectionTitle("Backup (JSON via clipboard)")
    Row(Modifier.padding(start = 8.dp, top = 4.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        XmbButton("Export") { clip.setText(AnnotatedString(s.toJson())); note = "Copied to clipboard" }
        XmbButton("Import pasted JSON") { val p = Settings.fromJson(json); if (p == null) note = "Not valid JSON" else { vm.update { p }; note = "Imported" } }
        XText(note, 13.sp, color = X.dim)
    }
    XmbField(json, { json = it }, "PASTE PROFILE JSON HERE", Modifier.fillMaxWidth().padding(8.dp), singleLine = false, maxLines = 3)
}

@Composable
internal fun TipsPanel() {
    InfoText("Inside any gamepad or wheel screen, tap the ≡ at the top for Edit layout (drag and resize every control), the test panel and quick switches.")
    InfoText("Games that only read XInput will not see the Bluetooth gamepad. For those, use the PC program: it creates a real virtual Xbox 360 pad.")
    InfoText("Steam on Windows asks for a one-time “Begin setup” for the Bluetooth gamepad: it only recognises controllers by their vendor ID, and Android does not let apps change the phone's. Map the buttons once and Steam remembers them. On Linux it works without setup. For no setup at all on Windows, use the PC program (virtual Xbox 360 pad).")
}

@Composable
internal fun AboutPanel() { InfoText("Bitmo · phone gamepad, racing wheel and telemetry dashboard") }
