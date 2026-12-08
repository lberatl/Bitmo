package com.bitmo

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sign

data class SteerConfig(
    val sensitivity: Float = 1f,      // multiplies the normalised input
    val deadZone: Float = 0.06f,      // 0..0.4 (ignores small hand tremor on straights)
    val maxAngleDeg: Float = 48f,     // tilt: comfortable wrist angle for ~6" phones
    val expo: Float = 0.50f,          // 0 linear .. 1 very soft around centre
    val smoothing: Float = 0.42f,     // 0 none .. 1 heavy
    val invert: Boolean = false,
    val buttonRate: Float = 2.6f,     // button mode: lock per second while held
    val buttonReturn: Float = 5.5f,   // button mode: lock per second when released
)

/** One-tap driving feel presets tuned for hand-held phones. */
enum class DrivePreset(
    val label: String,
    val maxAngle: Float, val deadZone: Float, val expo: Float, val smoothing: Float,
    val btnRate: Float, val btnReturn: Float, val btnExpo: Float, val btnSmooth: Float,
    val throttleGamma: Float, val brakeGamma: Float,
) {
    EASY("Easy (6\")", 46f, 0.07f, 0.58f, 0.48f, 2.2f, 5.5f, 0.45f, 0.25f, 1.55f, 1.35f),
    BALANCED("Balanced", 55f, 0.04f, 0.38f, 0.32f, 3.2f, 6.0f, 0.25f, 0.15f, 1.25f, 1.15f),
    SHARP("Sharp", 65f, 0.02f, 0.15f, 0.12f, 4.5f, 8.0f, 0.10f, 0.05f, 1.0f, 1.0f),
}

object SteerMath {
    fun deadZone(x: Float, dz: Float): Float =
        if (abs(x) <= dz) 0f else sign(x) * (abs(x) - dz) / (1f - dz)

    /** Blend of linear and cubic: y = (1-e)x + e x^3. */
    fun expo(x: Float, e: Float): Float = (1f - e) * x + e * x * x * x

    fun wrapDeg(a: Float): Float { var v = a; while (v > 180f) v -= 360f; while (v < -180f) v += 360f; return v }
}

class SteeringProcessor {
    private var y = 0f
    fun reset(v: Float = 0f) { y = v }

    fun process(raw: Float, c: SteerConfig, dt: Float): Float {
        var v = (raw * c.sensitivity).coerceIn(-1f, 1f)
        v = SteerMath.deadZone(v, c.deadZone.coerceIn(0f, 0.4f))
        v = SteerMath.expo(v, c.expo.coerceIn(0f, 1f))
        val tau = c.smoothing.coerceIn(0f, 1f) * 0.15f           // up to 150 ms time constant
        val a = if (tau <= 0.0001f) 1f else 1f - exp(-dt / tau)
        y += (v - y) * a
        return (if (c.invert) -y else y).coerceIn(-1f, 1f)
    }
}
