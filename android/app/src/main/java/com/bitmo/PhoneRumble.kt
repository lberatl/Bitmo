package com.bitmo

import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Turns the game's rumble (two Xbox motors, 0-255 each, sent by the PC program) into phone vibrator commands.
 * The phone has one motor, so the strong (large) motor counts fully and the weak (small) one at two thirds.
 * Vibration is issued as short pulses that are renewed while the game keeps asking, so it dies out by itself
 * within [PULSE_MS] if the link drops. Pure logic, unit-tested; [PhoneRumble] does the Android calls.
 */
class RumblePlanner {
    private var amp = 0; private var since = 0L

    /** Returns null = leave the vibrator as it is, 0 = stop it, 1..255 = (re)start a pulse at that amplitude. */
    fun step(large: Int, small: Int, strength: Float, now: Long): Int? {
        val raw = max(large.coerceIn(0, 255), small.coerceIn(0, 255) * 2 / 3)
        val a = (raw * strength.coerceIn(0f, 1f)).roundToInt().coerceIn(0, 255)
        if (a < MIN_AMP) return stop()
        if (amp != 0 && abs(a - amp) < AMP_STEP && now - since < REFRESH_MS) return null   // same feel, pulse still running
        amp = a; since = now
        return a
    }

    /** The link went quiet or vibration was switched off. */
    fun stop(): Int? = if (amp != 0) { amp = 0; 0 } else null

    companion object {
        const val PULSE_MS = 160L
        const val REFRESH_MS = 100L       // renew well before the pulse ends; replies arrive about every 33 ms
        const val AMP_STEP = 16           // smaller changes are not felt; skipping them avoids restarting the motor
        const val MIN_AMP = 8
    }
}

class PhoneRumble(ctx: Context) {
    private val vibrator: Vibrator? = runCatching {
        if (Build.VERSION.SDK_INT >= 31) (ctx.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager).defaultVibrator
        else @Suppress("DEPRECATION") (ctx.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator)
    }.getOrNull()?.takeIf { it.hasVibrator() }
    private val amplitudeControl = vibrator?.hasAmplitudeControl() == true
    private val planner = RumblePlanner()
    @Volatile var strength = 0.8f

    val available get() = vibrator != null

    @Synchronized fun onGame(large: Int, small: Int, now: Long) = apply(planner.step(large, small, strength, now))
    @Synchronized fun stop() = apply(planner.stop())

    private fun apply(cmd: Int?) {
        val v = vibrator ?: return
        when {
            cmd == null -> {}
            cmd == 0 -> v.cancel()
            amplitudeControl -> v.vibrate(VibrationEffect.createOneShot(RumblePlanner.PULSE_MS, cmd))
            cmd >= 60 -> v.vibrate(VibrationEffect.createOneShot(RumblePlanner.PULSE_MS, VibrationEffect.DEFAULT_AMPLITUDE))   // on/off motors
            else -> v.cancel()
        }
    }
}
