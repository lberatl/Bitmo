package com.bitmo

import android.content.Context
import org.json.JSONObject

data class Settings(
    val host: String = "192.168.1.100", val port: Int = 20778, val sendHz: Int = 60,
    val tilt: Boolean = true, val axis: TiltAxis = TiltAxis.WHEEL,
    val tiltCfg: SteerConfig = SteerConfig(), val btnCfg: SteerConfig = SteerConfig(sensitivity = 1f, deadZone = 0.02f, expo = 0.35f, smoothing = 0.20f),
    val throttleGamma: Float = 1.4f, val brakeGamma: Float = 1.25f,
    val ledStart: Float = 0.75f, val ledEnd: Float = 0.97f, val mph: Boolean = false,
    val transport: Transport = Transport.BT_HID,
    val layout: Map<String, ItemPos> = emptyMap(),   // user-moved/resized controls, keyed "pad.*" / "w.*"
    val uiScale: Float = 1f,                          // size of all on-screen controls
    val digitalPedals: Boolean = false,               // wheel pedals: touch = 100 %, release = 0
    val skin: PadSkin = PadSkin.XBOX,                 // gamepad look only
    val padLayout: PadLayout = PadLayout.CLASSIC,     // Game controller / Racing / Racing alternative
    val hidMap: HidMap = HidMap.ANDROID, val swapXY: Boolean = false, val swapAB: Boolean = false,
    val pairedVersion: Int = 0,                       // HID layout version the other device was last paired with
    val lastHost: String = "",                        // Bluetooth address of the last device the gamepad connected to (auto-reconnect)
    val padTilt: Boolean = false,                     // gamepad: tilting the phone steers the left stick X (uses the tilt axis + tilt profile)
    val rumble: Float = 0.8f,                         // game vibration strength through the PC program (0 = off)
) {
    private fun SteerConfig.toJson() = JSONObject().put("s", sensitivity.toDouble()).put("dz", deadZone.toDouble())
        .put("max", maxAngleDeg.toDouble()).put("expo", expo.toDouble()).put("sm", smoothing.toDouble())
        .put("inv", invert).put("br", buttonRate.toDouble()).put("brt", buttonReturn.toDouble())

    fun toJson(): String = JSONObject().put("v", 1).put("host", host).put("port", port).put("hz", sendHz)
        .put("tilt", tilt).put("axis", axis.name).put("tiltCfg", tiltCfg.toJson()).put("btnCfg", btnCfg.toJson())
        .put("tg", throttleGamma.toDouble()).put("bg", brakeGamma.toDouble())
        .put("ls", ledStart.toDouble()).put("le", ledEnd.toDouble()).put("mph", mph).put("tr", transport.name)
        .put("layout", JSONObject().also { o -> layout.forEach { (k, v) -> o.put(k, org.json.JSONArray().put(v.fx.toDouble()).put(v.fy.toDouble()).put(v.s.toDouble())) } })
        .put("ui", uiScale.toDouble()).put("dp", digitalPedals).put("skin", skin.name).put("pl", padLayout.name).put("lh", lastHost).put("hm", hidMap.name).put("sxy", swapXY).put("sab", swapAB).put("pv", pairedVersion).put("pt", padTilt).put("rb", rumble.toDouble()).toString()

    companion object {
        private fun cfg(j: JSONObject?, d: SteerConfig) = if (j == null) d else SteerConfig(
            j.optDouble("s", d.sensitivity.toDouble()).toFloat(), j.optDouble("dz", d.deadZone.toDouble()).toFloat(),
            j.optDouble("max", d.maxAngleDeg.toDouble()).toFloat(), j.optDouble("expo", d.expo.toDouble()).toFloat(),
            j.optDouble("sm", d.smoothing.toDouble()).toFloat(), j.optBoolean("inv", d.invert),
            j.optDouble("br", d.buttonRate.toDouble()).toFloat(), j.optDouble("brt", d.buttonReturn.toDouble()).toFloat())

        /** Tolerant: missing or bad fields fall back to defaults. Returns null when it is not JSON at all. */
        fun fromJson(s: String): Settings? = try {
            val j = JSONObject(s); val d = Settings()
            val lay = mutableMapOf<String, ItemPos>()
            j.optJSONObject("layout")?.let { o -> o.keys().forEach { k -> o.optJSONArray(k)?.let { a ->
                if (a.length() >= 2) lay[k] = ItemPos(a.optDouble(0).toFloat().coerceIn(0f, 1f), a.optDouble(1).toFloat().coerceIn(0f, 1f), a.optDouble(2, 1.0).toFloat().coerceIn(0.5f, 2.5f))
            } } }
            Settings(j.optString("host", d.host), j.optInt("port", d.port).coerceIn(1024, 65535),
                j.optInt("hz", d.sendHz).coerceIn(20, 120), j.optBoolean("tilt", d.tilt),
                runCatching { TiltAxis.valueOf(j.optString("axis")) }.getOrDefault(d.axis),
                cfg(j.optJSONObject("tiltCfg"), d.tiltCfg), cfg(j.optJSONObject("btnCfg"), d.btnCfg),
                j.optDouble("tg", d.throttleGamma.toDouble()).toFloat(), j.optDouble("bg", d.brakeGamma.toDouble()).toFloat(),
                j.optDouble("ls", d.ledStart.toDouble()).toFloat(), j.optDouble("le", d.ledEnd.toDouble()).toFloat(),
                j.optBoolean("mph", d.mph),
                runCatching { Transport.valueOf(j.optString("tr")) }.getOrDefault(d.transport),
                lay, j.optDouble("ui", 1.0).toFloat().coerceIn(0.6f, 1.6f), j.optBoolean("dp", false),
                runCatching { PadSkin.valueOf(j.optString("skin")) }.getOrDefault(d.skin),
                runCatching { PadLayout.valueOf(j.optString("pl")) }.getOrDefault(d.padLayout),
                runCatching { HidMap.valueOf(j.optString("hm")) }.getOrDefault(d.hidMap), j.optBoolean("sxy", false), j.optBoolean("sab", false), j.optInt("pv", 0),
                j.optString("lh", ""), padTilt = j.optBoolean("pt", false), rumble = j.optDouble("rb", 0.8).toFloat().coerceIn(0f, 1f))
        } catch (e: Exception) { null }
    }
}

class Prefs(ctx: Context) {
    private val p = ctx.getSharedPreferences("bitmo", Context.MODE_PRIVATE)
    fun load(): Settings = p.getString("settings", null)?.let { Settings.fromJson(it) } ?: Settings()
    fun save(s: Settings) { p.edit().putString("settings", s.toJson()).apply() }
}
