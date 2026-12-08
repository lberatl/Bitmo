package com.bitmo

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.math.pow

class WheelViewModel(app: Application) : AndroidViewModel(app) {
    private val prefs = Prefs(app)
    val settings = MutableStateFlow(prefs.load())
    val mode = MutableStateFlow(AppMode.HOME)
    val telemetry = MutableStateFlow(Telemetry())
    val output = MutableStateFlow(InputFrame())          // wheel values actually sent (test panel)
    val padOut = MutableStateFlow(PadFrame())            // gamepad values actually sent
    val menuOpen = MutableStateFlow(false)
    val rotL = MutableStateFlow(0); val rotR = MutableStateFlow(0)
    val tiltDeg = MutableStateFlow<Float?>(null)
    val calibrated = MutableStateFlow(false)
    val discovery = MutableStateFlow("")
    val hidDevices = MutableStateFlow<List<Pair<String, String>>>(emptyList())
    val editing = MutableStateFlow(false)                // layout editor open: controls can be dragged, no game input
    val selected = MutableStateFlow<String?>(null)

    val homeCategory = MutableStateFlow(Cat.GAME)         // which Cross Media Bar category of the home screen is selected (see Cat)
    val btName = MutableStateFlow("")
    val btPermissionOk = MutableStateFlow(true)
    var requestPermissions: (() -> Unit)? = null           // set by the activity

    val link = WheelLink(viewModelScope, app, onHidHost = { addr -> if (settings.value.lastHost != addr) update { it.copy(lastHost = addr) } }) {
        if (mode.value == AppMode.WHEEL_TELEMETRY) telemetry.value = it
    }
    val tilt = TiltSensor(app)
    val pcShare = PcShare(app)                           // serves the PC program to a computer while switched on
    private val sim = SimTelemetry()
    private val proc = SteeringProcessor()

    // touch state, written from the UI thread
    @Volatile private var tMask = 0; @Volatile private var tThr = 0f; @Volatile private var tBrk = 0f; @Volatile private var tDir = 0
    @Volatile private var padTouch = PadFrame()
    private var prevMask = 0; private var btnPos = 0f; private var neutral = 0f
    private var gain = 0f; private var running = false

    init { applyHidOptions(); viewModelScope.launch { loop() } }

    /** Modes that talk to the PC companion. SIM and HOME never open a socket. */
    fun needLink(m: AppMode = mode.value) =
        if (settings.value.transport == Transport.BT_HID) m != AppMode.SIM       // Bluetooth gamepad stays registered everywhere so the PC can connect any time
        else m == AppMode.WHEEL_TELEMETRY || m == AppMode.WHEEL_PLAIN || m == AppMode.GAMEPAD
    fun isWheel(m: AppMode = mode.value) = m == AppMode.WHEEL_TELEMETRY || m == AppMode.WHEEL_PLAIN || m == AppMode.SIM
    fun isPadTiltActive(s: Settings = settings.value) = s.padLayout == PadLayout.TILT || s.padTilt

    fun onTouch(mask: Int, thr: Float, brk: Float, dir: Int) { tMask = mask; tThr = thr; tBrk = brk; tDir = dir }
    fun onPadTouch(p: PadFrame) { padTouch = p }

    fun calibrate() { if (tilt.valid) { neutral = tilt.angleDeg; calibrated.value = true; gain = 0f; proc.reset() } }

    fun setMode(m: AppMode) {
        mode.value = m; menuOpen.value = false; editing.value = false; selected.value = null
        telemetry.value = Telemetry(); proc.reset(); btnPos = 0f; gain = 0f
        onTouch(0, 0f, 0f, 0); onPadTouch(PadFrame())
        output.value = InputFrame(); padOut.value = PadFrame()
        refreshLink()
    }

    // ---- layout editor ----
    fun setEditing(on: Boolean) {
        editing.value = on; selected.value = null; menuOpen.value = false
        onTouch(0, 0f, 0f, 0); onPadTouch(PadFrame())
    }
    fun select(id: String?) { selected.value = id }
    /** Makes sure the control has an override entry (at its current position) so it can be scaled before it is moved. */
    fun ensureItem(id: String, fx: Float, fy: Float) { settings.update { s -> if (s.layout.containsKey(id)) s else s.copy(layout = s.layout + (id to ItemPos(fx, fy, 1f))) } }
    fun moveItem(id: String, fx: Float, fy: Float) {
        settings.update { s -> val old = s.layout[id]
            s.copy(layout = s.layout + (id to ItemPos(fx.coerceIn(0.02f, 0.98f), fy.coerceIn(0.03f, 0.97f), old?.s ?: 1f))) }
    }
    fun scaleSelected(factor: Float) {
        val id = selected.value ?: return
        settings.update { s -> val p = s.layout[id] ?: return@update s
            s.copy(layout = s.layout + (id to p.copy(s = (p.s * factor).coerceIn(0.5f, 2.5f)))) }
        saveSettings()
    }
    fun resetSelected() { val id = selected.value ?: return; settings.update { s -> s.copy(layout = s.layout - id) }; saveSettings() }
    fun resetLayout(prefix: String) { settings.update { s -> s.copy(layout = s.layout.filterKeys { !it.startsWith(prefix) }) }; saveSettings() }
    fun saveSettings() { prefs.save(settings.value) }

    private fun applyHidOptions() { val s = settings.value; link.hidMap = s.hidMap; link.swapXY = s.swapXY; link.swapAB = s.swapAB; link.rumble.strength = s.rumble; if (s.rumble <= 0f) link.rumble.stop() }

    fun update(f: (Settings) -> Settings) {
        val old = settings.value
        settings.update(f)
        val n = settings.value
        prefs.save(n); tilt.axis = n.axis; applyHidOptions()
        if (isPadTiltActive(old) != isPadTiltActive(n)) { proc.reset(); gain = 0f }
        if (old.host != n.host || old.port != n.port || old.sendHz != n.sendHz || old.transport != n.transport) refreshLink()
    }

    fun setTilt(on: Boolean) { update { it.copy(tilt = on) }; proc.reset(); btnPos = 0f; gain = 0f }

    fun applyPreset(p: DrivePreset) {
        update { s ->
            s.copy(
                tiltCfg = s.tiltCfg.copy(sensitivity = 1f, maxAngleDeg = p.maxAngle, deadZone = p.deadZone, expo = p.expo, smoothing = p.smoothing),
                btnCfg = s.btnCfg.copy(sensitivity = 1f, buttonRate = p.btnRate, buttonReturn = p.btnReturn, expo = p.btnExpo, smoothing = p.btnSmooth),
                throttleGamma = p.throttleGamma,
                brakeGamma = p.brakeGamma,
            )
        }
        proc.reset()
    }

    fun refreshHidDevices() { hidDevices.value = link.pairedDevices() }
    /** Works from Settings too: starts the Bluetooth gamepad first if no mode has started it yet. */
    fun hidConnect(address: String) {
        link.hidConnect(address)
        val s = settings.value
        link.start(s.host, s.port, s.sendHz, Transport.BT_HID)     // no-op when it is already running
        link.hidEnsure()
    }
    fun startHid() { val s = settings.value; link.autoHost = s.lastHost; link.start(s.host, s.port, s.sendHz, Transport.BT_HID); link.hidEnsure() }
    fun hidDisconnect() = link.hidDisconnect()
    fun refreshBtName() { btName.value = HidGamepad.adapterName(getApplication()) }
    fun hidReregister() = startHid()
    fun retryLink() = refreshLink()      // e.g. after the Bluetooth permission was granted

    private fun refreshLink() {
        if (running && needLink()) { val s = settings.value; link.autoHost = s.lastHost; link.start(s.host, s.port, s.sendHz, s.transport) } else link.stop()
    }

    /** Broadcasts a hello on every network (Wi-Fi, USB tethering) and takes the IP of whoever answers. */
    fun discover() {
        discovery.value = "Searching…"
        viewModelScope.launch {
            val ip = link.discover(settings.value.port)
            if (ip != null) { update { it.copy(host = ip) }; discovery.value = "Found PC: $ip" }
            else discovery.value = "No PC answered. Is the companion running, and UDP ${settings.value.port} allowed in the firewall?"
        }
    }

    /** Activity.onResume/onPause: sensors only while visible, link neutralised in the background, steering ramps back in. */
    fun onResume() {
        tilt.axis = settings.value.axis; tilt.start(); running = true; gain = 0f; proc.reset(); refreshLink()
        link.hidForeground(true); link.hidEnsure()          // Android may have dropped the Bluetooth gamepad while we were in the background
    }
    fun onPause() {
        link.hidForeground(false)
        running = false; tilt.stop(); onTouch(0, 0f, 0f, 0); onPadTouch(PadFrame())
        output.value = InputFrame(); padOut.value = PadFrame()
        if (settings.value.transport != Transport.BT_HID) link.stop()    // the Bluetooth gamepad must stay registered while you pair in system settings
    }

    private suspend fun loop() {
        var last = System.nanoTime()
        while (true) {
            delay(if (running) 12 else 100)
            val now = System.nanoTime(); val dt = ((now - last) / 1e9f).coerceIn(0.001f, 0.1f); last = now
            val m = mode.value
            val enabled = running && !menuOpen.value && !editing.value && m != AppMode.HOME
            when (m) {
                AppMode.GAMEPAD -> {
                    var p = if (enabled) padTouch else PadFrame()
                    if (isPadTiltActive()) p = padTiltStep(p, enabled, dt) else tiltDeg.value = null
                    padOut.value = p; link.setPad(p)
                }
                AppMode.HOME -> {
                    tiltDeg.value = if (running && tilt.valid) SteerMath.wrapDeg(tilt.angleDeg - neutral) else null
                    if (needLink(m)) link.setPad(PadFrame())      // keep sending neutral so the PC sees an idle pad
                }
                else -> wheelStep(m, enabled, dt)
            }
        }
    }

    /**
     * Gamepad tilt: the phone angle drives the left stick X through the same tilt profile as the wheel (dead zone, expo,
     * smoothing, full-lock angle, invert). A finger on the left stick overrides tilt, so the stick still works for menus.
     */
    private fun padTiltStep(p: PadFrame, enabled: Boolean, dt: Float): PadFrame {
        val cfg = settings.value.tiltCfg
        val ok = tilt.valid
        val deg = if (ok) SteerMath.wrapDeg(tilt.angleDeg - neutral) else null
        tiltDeg.value = deg
        gain = if (ok && enabled) (gain + dt / 0.4f).coerceAtMost(1f) else 0f   // same soft ramp-in as the wheel
        val steer = proc.process(if (deg != null) deg / cfg.maxAngleDeg else 0f, cfg, dt) * gain
        return if (p.lx != 0f || p.ly != 0f) p else p.copy(lx = steer)
    }

    fun setPadTilt(on: Boolean) { update { it.copy(padTilt = on) }; proc.reset(); gain = 0f }

    private fun wheelStep(m: AppMode, enabled: Boolean, dt: Float) {
        val s = settings.value
        val mask = if (enabled) tMask else 0
        // Pedals: analog slide by default; optional on/off mode sends exactly 0 or 1 (100% gas / 100% brake) on touch.
        val thr = if (!enabled) 0f else if (s.digitalPedals) (if (tThr > 0f) 1f else 0f) else tThr.pow(s.throttleGamma)
        val brk = if (!enabled) 0f else if (s.digitalPedals) (if (tBrk > 0f) 1f else 0f) else tBrk.pow(s.brakeGamma)
        val cfg = if (s.tilt) s.tiltCfg else s.btnCfg
        val raw: Float
        if (s.tilt) {
            val ok = tilt.valid
            raw = if (ok) SteerMath.wrapDeg(tilt.angleDeg - neutral) / cfg.maxAngleDeg else 0f
            tiltDeg.value = if (ok) SteerMath.wrapDeg(tilt.angleDeg - neutral) else null
            gain = if (ok && enabled) (gain + dt / 0.4f).coerceAtMost(1f) else 0f   // no jump after calibrate / resume / reconnect
        } else {
            val d = if (enabled) tDir else 0
            val rate = if (d == 0) cfg.buttonReturn else cfg.buttonRate
            btnPos += (d.toFloat() - btnPos).coerceIn(-rate * dt, rate * dt)
            raw = btnPos; tiltDeg.value = null; gain = 1f
        }
        val steer = proc.process(raw, cfg, dt) * gain

        val edge = mask and prevMask.inv(); prevMask = mask       // rotary encoders: one detent per press
        if (edge and B.ROTL_CW != 0) rotL.update { (it + 1).coerceAtMost(11) }
        if (edge and B.ROTL_CCW != 0) rotL.update { (it - 1).coerceAtLeast(0) }
        if (edge and B.ROTR_CW != 0) rotR.update { (it + 1).coerceAtMost(11) }
        if (edge and B.ROTR_CCW != 0) rotR.update { (it - 1).coerceAtLeast(0) }

        val frame = InputFrame(steer, thr, brk, mask)
        output.value = frame
        if (needLink(m)) link.setWheel(frame)
        if (m == AppMode.SIM && running) telemetry.value = sim.step(dt, thr, brk, mask)
    }

    override fun onCleared() { tilt.stop(); link.stop(); pcShare.stop(); super.onCleared() }
}
