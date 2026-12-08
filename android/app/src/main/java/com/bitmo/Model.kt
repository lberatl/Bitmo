package com.bitmo

import org.json.JSONArray
import org.json.JSONObject

/** Button bits. Must match BUTTONS order in companion-rs/src/protocol.rs. */
object B {
    const val UP = 1; const val DOWN = 2; const val DRS = 4; const val ERS = 8; const val PIT = 16
    const val RADIO = 32; const val LOOK_L = 64; const val LOOK_R = 128; const val PAUSE = 256
    const val ROTL_CCW = 512; const val ROTL_CW = 1024; const val ROTR_CCW = 2048; const val ROTR_CW = 4096
    const val MULTI = 8192
}

/** Gamepad screen layouts. `prefix` keeps each layout's dragged positions separate. */
enum class PadLayout(val prefix: String, val title: String) {
    CLASSIC("pad.", "Game controller"), RACING("padR.", "Racing"), RACING_ALT("padA.", "Racing alternative"), TILT("padT.", "Tilt"), TOUCH_LOOK("padC.", "Touch camera")
}

/** Which HID button numbers the Bluetooth gamepad uses. ANDROID = Xbox One S / Linux order (what Android games expect). SEQUENTIAL = A,B,X,Y,LB,RB,L3,R3,Start,Back,Guide in a row (older layout). */
enum class HidMap { ANDROID, SEQUENTIAL }

enum class PadSkin { XBOX, PLAYSTATION }   // cosmetic only: the PC always sees an Xbox pad

/** User layout override for one control: centre as screen fractions plus a size multiplier. */
data class ItemPos(val fx: Float, val fy: Float, val s: Float = 1f)

/** NETWORK = Wi-Fi or USB tethering (needs the PC program). BLUETOOTH = serial link to the PC program. BT_HID = phone IS a Bluetooth gamepad, nothing on the PC. */
enum class Transport { NETWORK, BLUETOOTH, BT_HID }

enum class AppMode { HOME, WHEEL_TELEMETRY, WHEEL_PLAIN, GAMEPAD, SIM }

/** Gamepad button bits. Must match GAMEPAD_BUTTONS order in companion-rs/src/protocol.rs. */
object G {
    const val A = 1; const val B = 2; const val X = 4; const val Y = 8; const val LB = 16; const val RB = 32
    const val L3 = 64; const val R3 = 128; const val START = 256; const val BACK = 512; const val GUIDE = 1024
    const val DU = 2048; const val DD = 4096; const val DL = 8192; const val DR = 16384
}

/** Sticks: -1..1 with right/up positive. Triggers 0..1. */
data class PadFrame(val lx: Float = 0f, val ly: Float = 0f, val rx: Float = 0f, val ry: Float = 0f,
                    val lt: Float = 0f, val rt: Float = 0f, val buttons: Int = 0)

data class InputFrame(val steer: Float = 0f, val throttle: Float = 0f, val brake: Float = 0f, val buttons: Int = 0)

/** Every field is nullable: null means "the game did not provide it" and is drawn as "--". */
data class Telemetry(
    val source: String = "none",            // "game" | "replay" | "sim" | "none"
    val speed: Int? = null, val gear: Int? = null, val rpm: Int? = null, val maxRpm: Int? = null,
    val revPct: Float? = null, val throttle: Float? = null, val brake: Float? = null, val steer: Float? = null,
    val drs: Boolean? = null, val drsAllowed: Boolean? = null,
    val lap: Int? = null, val totalLaps: Int? = null, val curLapMs: Int? = null, val lastLapMs: Int? = null,
    val bestLapMs: Int? = null, val deltaMs: Int? = null, val position: Int? = null, val sector: Int? = null,
    val s1Ms: Int? = null, val s2Ms: Int? = null, val sessionType: String? = null,
    val pit: Int? = null, val pitLimiter: Boolean? = null,
    val fuel: Float? = null, val fuelLaps: Float? = null, val ersPct: Float? = null, val ersMode: Int? = null,
    val compound: String? = null, val tyreAge: Int? = null, val tyreWear: List<Float>? = null,
    val tyreTemp: List<Int>? = null, val brakeTemp: List<Int>? = null, val engineTemp: Int? = null,
    val gapAheadMs: Int? = null, val gapBehindMs: Int? = null, val flag: String? = null, val safetyCar: String? = null,
    val lapInvalid: Boolean? = null,
) {
    companion object {
        private fun JSONObject.i(k: String) = if (has(k) && !isNull(k)) getInt(k) else null
        private fun JSONObject.f(k: String) = if (has(k) && !isNull(k)) getDouble(k).toFloat() else null
        private fun JSONObject.b(k: String) = if (has(k) && !isNull(k)) getBoolean(k) else null
        private fun JSONObject.s(k: String) = if (has(k) && !isNull(k)) getString(k) else null
        private fun JSONArray?.ints() = this?.let { a -> List(a.length()) { a.getInt(it) } }
        private fun JSONArray?.floats() = this?.let { a -> List(a.length()) { a.getDouble(it).toFloat() } }

        fun fromJson(j: JSONObject) = Telemetry(
            source = j.s("source") ?: "none",
            speed = j.i("speed"), gear = j.i("gear"), rpm = j.i("rpm"), maxRpm = j.i("maxRpm"),
            revPct = j.f("revPct"), throttle = j.f("throttle"), brake = j.f("brake"), steer = j.f("steer"),
            drs = j.b("drs"), drsAllowed = j.b("drsAllowed"), lap = j.i("lap"), totalLaps = j.i("totalLaps"),
            curLapMs = j.i("curLapMs"), lastLapMs = j.i("lastLapMs"), bestLapMs = j.i("bestLapMs"),
            deltaMs = j.i("deltaMs"), position = j.i("position"), sector = j.i("sector"),
            s1Ms = j.i("s1Ms"), s2Ms = j.i("s2Ms"), sessionType = j.s("sessionType"),
            pit = j.i("pit"), pitLimiter = j.b("pitLimiter"), fuel = j.f("fuel"), fuelLaps = j.f("fuelLaps"),
            ersPct = j.f("ersPct"), ersMode = j.i("ersMode"), compound = j.s("compound"), tyreAge = j.i("tyreAge"),
            tyreWear = j.optJSONArray("tyreWear").floats(), tyreTemp = j.optJSONArray("tyreTemp").ints(),
            brakeTemp = j.optJSONArray("brakeTemp").ints(), engineTemp = j.i("engineTemp"),
            gapAheadMs = j.i("gapAheadMs"), gapBehindMs = j.i("gapBehindMs"), flag = j.s("flag"),
            safetyCar = j.s("safetyCar"), lapInvalid = j.b("lapInvalid"),
        )
    }
}

data class LinkStatus(
    val connected: Boolean = false, val rttMs: Int? = null, val lossPct: Float? = null,
    val gameLive: Boolean = false, val rxPerSec: Int = 0, val error: String? = null, val hid: Boolean = false,
    val hidAddress: String? = null,         // Bluetooth address of the confirmed connected device
    val hidName: String? = null,            // Bluetooth gamepad: name of the connected device
    val hidInfo: String? = null,            // Bluetooth gamepad: live "N reports/s" so you can see that presses are really being sent
)

/** Wheel frame -> gamepad frame, for the direct Bluetooth gamepad (same mapping as the PC program's defaults). */
fun wheelToPad(f: InputFrame): PadFrame {
    fun on(b: Int) = f.buttons and b != 0
    var m = 0
    if (on(B.UP)) m = m or G.RB
    if (on(B.DOWN)) m = m or G.LB
    if (on(B.DRS)) m = m or G.A
    if (on(B.ERS)) m = m or G.X
    if (on(B.PIT)) m = m or G.Y
    if (on(B.RADIO)) m = m or G.B
    if (on(B.PAUSE)) m = m or G.START
    if (on(B.MULTI)) m = m or G.BACK
    if (on(B.ROTL_CCW)) m = m or G.DL
    if (on(B.ROTL_CW)) m = m or G.DR
    if (on(B.ROTR_CCW)) m = m or G.DD
    if (on(B.ROTR_CW)) m = m or G.DU
    val look = (if (on(B.LOOK_R)) 1f else 0f) - (if (on(B.LOOK_L)) 1f else 0f)
    return PadFrame(lx = f.steer, rx = look, lt = f.brake, rt = f.throttle, buttons = m)
}

/**
 * Standard HID gamepad matching Linux/evdev & Xbox axis conventions:
 * button 1 A, 2 B, 3 (unused), 4 X, 5 Y, 6 (unused), 7 LB, 8 RB, 9 LT, 10 RT, 11 Back, 12 Start, 13 Guide, 14 L3, 15 R3.
 * Hat, X/Y left stick + Rx/Ry right stick (int8), Z (LT) and Rz (RT) triggers (uint8). Report id 1, 9 data bytes.
 */
object Hid {
    val DESCRIPTOR: ByteArray = intArrayOf(
        0x05, 0x01, 0x09, 0x05, 0xA1, 0x01, 0x85, 0x01,
        0x05, 0x09, 0x19, 0x01, 0x29, 0x0F, 0x15, 0x00, 0x25, 0x01, 0x75, 0x01, 0x95, 0x0F, 0x81, 0x02,
        0x75, 0x01, 0x95, 0x01, 0x81, 0x03,
        0x05, 0x01, 0x09, 0x39, 0x15, 0x01, 0x25, 0x08, 0x35, 0x00, 0x46, 0x3B, 0x01, 0x65, 0x14, 0x75, 0x04, 0x95, 0x01, 0x81, 0x42,
        0x75, 0x04, 0x95, 0x01, 0x81, 0x03, 0x65, 0x00, 0x35, 0x00, 0x45, 0x00,
        0x05, 0x01, 0x09, 0x30, 0x09, 0x31, 0x09, 0x33, 0x09, 0x34, 0x15, 0x81, 0x25, 0x7F, 0x75, 0x08, 0x95, 0x04, 0x81, 0x02,
        0x05, 0x01, 0x09, 0x32, 0x09, 0x35, 0x15, 0x00, 0x26, 0xFF, 0x00, 0x75, 0x08, 0x95, 0x02, 0x81, 0x02,
        0xC0,
    ).map { it.toByte() }.toByteArray()

    private fun axis(v: Float) = Math.round(v.coerceIn(-1f, 1f) * 127f).toByte()
    private fun trig(v: Float) = Math.round(v.coerceIn(0f, 1f) * 255f).toByte()

    /** Bump when the button/axis descriptor changes: hosts cache the descriptor at pairing time and must pair again. */
    const val VERSION = 3

    private fun swap(buttons: Int, a: Int, b: Int): Int {
        val ha = buttons and a != 0; val hb = buttons and b != 0
        var r = buttons and (a or b).inv()
        if (ha) r = r or b
        if (hb) r = r or a
        return r
    }

    // HID button index (0-based) for: A, B, X, Y, LB, RB, Back, Start, Guide, L3, R3, LT, RT
    private val ANDROID_POS = intArrayOf(0, 1, 3, 4, 6, 7, 10, 11, 12, 13, 14, 8, 9)
    private val SEQUENTIAL_POS = intArrayOf(0, 1, 2, 3, 4, 5, 9, 8, 10, 6, 7, 11, 12)

    private fun buttons(p: PadFrame, map: HidMap, swapXY: Boolean, swapAB: Boolean): Int {
        var src = p.buttons
        if (swapXY) src = swap(src, G.X, G.Y)
        if (swapAB) src = swap(src, G.A, G.B)
        val on = booleanArrayOf(
            src and G.A != 0, src and G.B != 0, src and G.X != 0, src and G.Y != 0, src and G.LB != 0, src and G.RB != 0,
            src and G.BACK != 0, src and G.START != 0, src and G.GUIDE != 0, src and G.L3 != 0, src and G.R3 != 0, p.lt > 0.5f, p.rt > 0.5f,
        )
        val pos = if (map == HidMap.ANDROID) ANDROID_POS else SEQUENTIAL_POS
        var b = 0
        for (i in on.indices) if (on[i]) b = b or (1 shl pos[i])
        return b
    }

    fun report(p: PadFrame, map: HidMap = HidMap.ANDROID, swapXY: Boolean = false, swapAB: Boolean = false): ByteArray {
        val b = buttons(p, map, swapXY, swapAB)
        val u = p.buttons and G.DU != 0; val d = p.buttons and G.DD != 0; val l = p.buttons and G.DL != 0; val r = p.buttons and G.DR != 0
        val hat = when {
            u && r -> 2; r && d -> 4; d && l -> 6; l && u -> 8
            u -> 1; r -> 3; d -> 5; l -> 7
            else -> 0                                   // outside 1..8 = released (null state)
        }
        return byteArrayOf((b and 0xFF).toByte(), ((b shr 8) and 0x7F).toByte(), hat.toByte(),
            axis(p.lx), axis(-p.ly), axis(p.rx), axis(-p.ry), trig(p.lt), trig(p.rt))   // HID Y is down-positive
    }
}
