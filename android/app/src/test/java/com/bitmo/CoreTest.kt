package com.bitmo

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class CoreTest {
    @Test fun deadZoneRemovesNoiseAndKeepsFullLock() {
        assertEquals(0f, SteerMath.deadZone(0.02f, 0.05f), 0f)
        assertEquals(1f, SteerMath.deadZone(1f, 0.05f), 1e-6f)
    }
    @Test fun expoKeepsEndpoints() {
        assertEquals(1f, SteerMath.expo(1f, 0.6f), 1e-6f); assertEquals(-1f, SteerMath.expo(-1f, 0.6f), 1e-6f)
        assertTrue(SteerMath.expo(0.5f, 0.6f) < 0.5f)
    }
    @Test fun wrapHandlesPiBoundary() { assertEquals(-170f, SteerMath.wrapDeg(190f), 1e-4f) }
    @Test fun processorClampsAndInverts() {
        val p = SteeringProcessor(); val c = SteerConfig(smoothing = 0f, deadZone = 0f, expo = 0f, invert = true)
        assertEquals(-1f, p.process(5f, c, 0.01f), 1e-6f)
    }
    @Test fun telemetryMissingFieldsStayNull() {
        val t = Telemetry.fromJson(JSONObject("""{"source":"game","speed":300,"gear":7}"""))
        assertEquals(300, t.speed); assertNull(t.rpm); assertNull(t.fuel); assertNull(t.tyreTemp)
    }
    @Test fun layoutSkinAndPedalOptionRoundTrip() {
        val s = Settings(layout = mapOf("pad.A" to ItemPos(0.5f, 0.25f, 1.2f)), uiScale = 1.3f, digitalPedals = true, skin = PadSkin.PLAYSTATION)
        assertEquals(s, Settings.fromJson(s.toJson()))
    }
    @Test fun padLayoutRoundTripAndKeepsLayoutsApart() {
        for (l in PadLayout.values()) assertEquals(l, Settings.fromJson(Settings(padLayout = l).toJson())!!.padLayout)
        assertEquals(PadLayout.CLASSIC, Settings.fromJson("{}")!!.padLayout)
        assertEquals(PadLayout.values().size, PadLayout.values().map { it.prefix }.toSet().size)
        assertFalse(PadDefs.hasLeftStick(PadLayout.TILT))
        assertTrue(PadDefs.hasLeftStick(PadLayout.CLASSIC))
        assertTrue(PadDefs.hasLeftStick(PadLayout.RACING))
        assertTrue(PadDefs.hasLeftStick(PadLayout.RACING_ALT))
        assertTrue(PadDefs.hasLeftStick(PadLayout.TOUCH_LOOK))
        assertTrue(PadDefs.hasRightStick(PadLayout.CLASSIC))
        assertFalse(PadDefs.hasRightStick(PadLayout.TOUCH_LOOK))
        assertTrue(PadDefs.bgRightStick(PadLayout.TOUCH_LOOK))
        assertFalse(PadDefs.bgRightStick(PadLayout.CLASSIC))
    }
    @Test fun hidDescriptorMapsRightStickToRxRyAndTriggersToZRz() {
        val hex = Hid.DESCRIPTOR.map { it.toInt() and 0xFF }
        // Sticks group: Usage Page 0x01, X(0x30), Y(0x31), Rx(0x33), Ry(0x34)
        val stickSeq = listOf(0x05, 0x01, 0x09, 0x30, 0x09, 0x31, 0x09, 0x33, 0x09, 0x34)
        // Triggers group: Usage Page 0x01, Z(0x32), Rz(0x35)
        val trigSeq = listOf(0x05, 0x01, 0x09, 0x32, 0x09, 0x35)
        assertTrue("sticks Rx/Ry", hex.windowed(stickSeq.size).any { it == stickSeq })
        assertTrue("triggers Z/Rz", hex.windowed(trigSeq.size).any { it == trigSeq })
        val r = Hid.report(PadFrame(lx = 0.5f, ly = -1f, rx = 1f, ry = 0.5f, lt = 0.25f, rt = 1f))
        assertEquals(9, r.size)
        assertEquals(64, r[3].toInt())    // X = +0.5 * 127
        assertEquals(127, r[4].toInt())   // Y = -(-1) * 127 (HID down-positive)
        assertEquals(127, r[5].toInt())   // Rx = +1 * 127
        assertEquals(-63, r[6].toInt())   // Ry = Math.round(-0.5 * 127) = Math.round(-63.5) = -63
        assertEquals(64, r[7].toInt() and 0xFF)   // Z (LT) = 0.25 * 255
        assertEquals(255, r[8].toInt() and 0xFF)  // Rz (RT) = 1.0 * 255
    }
    @Test fun rumblePlannerPulsesRenewsAndStops() {
        val p = RumblePlanner()
        assertEquals(null, p.step(0, 0, 0.8f, 0))                 // nothing asked, nothing running
        assertEquals(160, p.step(200, 0, 0.8f, 0))                // strong motor, scaled by strength
        assertEquals(null, p.step(205, 0, 0.8f, 33))              // same feel, pulse still running: no restart
        assertEquals(164, p.step(205, 0, 0.8f, 110))              // renewed before the 160 ms pulse ends
        assertEquals(204, p.step(255, 0, 0.8f, 140))              // clearly stronger: at once
        assertEquals(0, p.step(0, 0, 0.8f, 170))                  // game stops: vibrator stops
        assertEquals(null, p.step(0, 0, 0.8f, 200))
        assertEquals(100, p.step(0, 150, 1f, 300))                // weak motor counts at two thirds
        assertEquals(0, p.stop()); assertEquals(null, p.stop())   // link lost
        assertEquals(null, p.step(255, 255, 0f, 400))             // switched off
        val s = Settings(rumble = 0.35f)
        assertEquals(0.35f, Settings.fromJson(s.toJson())!!.rumble, 1e-6f)
        assertEquals(0.8f, Settings.fromJson("{}")!!.rumble, 1e-6f)
    }

    @Test fun pcShareServesOnlyBundledFiles() {
        val exe = ByteArray(5000) { (it % 251).toByte() }
        val share = PcShare({ listOf("BitmoCompanion.exe") }, { require(it == "BitmoCompanion.exe"); exe.inputStream() }, port = 28080)
        assert(share.start())
        try {
            fun get(path: String): Pair<Int, ByteArray> {
                val c = java.net.URL("http://127.0.0.1:28080$path").openConnection() as java.net.HttpURLConnection
                val code = c.responseCode
                val body = (if (code == 200) c.inputStream else c.errorStream).use { it.readBytes() }
                return code to body
            }
            val (home, page) = get("/")
            assertEquals(200, home); assert(String(page).contains("href=\"/BitmoCompanion.exe\""))
            val (code, body) = get("/BitmoCompanion.exe")
            assertEquals(200, code); assert(body.contentEquals(exe))
            assertEquals(404, get("/../secret.txt").first)          // nothing outside the bundled list
            assertEquals(404, get("/open-firewall.bat").first)      // not in this share's list
        } finally { share.stop() }
        assertEquals(false, share.running.value)
    }
    @Test fun everyXmbIconHasValidPathData() {
        assertEquals(XIcon.values().toSet(), ICON_DATA.keys)
        for ((icon, paths) in ICON_DATA) for (d in paths.first + paths.second) {
            val nodes = androidx.compose.ui.graphics.vector.PathParser().parsePathString(d).toNodes()
            assert(nodes.isNotEmpty()) { "$icon: empty path" }
        }
    }
    @Test fun padTiltRoundTripAndDefaultsOff() {
        val s = Settings(padTilt = true)
        assertEquals(s, Settings.fromJson(s.toJson()))
        assertEquals(false, Settings.fromJson("{}")!!.padTilt)                 // older backups have no "pt"
    }
    @Test fun settingsRoundTripAndTolerateGarbage() {
        val s = Settings(host = "10.0.0.5", tilt = false, ledStart = 0.6f)
        assertEquals(s.copy(), Settings.fromJson(s.toJson()))
        assertNull(Settings.fromJson("not json")); assertEquals(20778, Settings.fromJson("{}")!!.port)
    }
}
