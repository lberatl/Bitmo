package com.bitmo

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import kotlin.math.atan2
import kotlin.math.hypot

enum class TiltAxis { WHEEL, FLAT }   // WHEEL: screen faces you, rotate like a wheel. FLAT: held like a gamepad, tilt sideways.

/** Gravity-direction based steering angle. Reports valid=false when the phone is too flat for the chosen axis. */
class TiltSensor(ctx: Context) : SensorEventListener {
    private val sm = ctx.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val fused = sm.getDefaultSensor(Sensor.TYPE_GRAVITY)
    private val sensor = fused ?: sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
    val available get() = sensor != null

    @Volatile var axis = TiltAxis.WHEEL
    @Volatile var angleDeg = 0f; private set
    @Volatile var valid = false; private set
    private var lp: FloatArray? = null

    fun start() { sensor?.let { sm.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME) } }
    fun stop() { sm.unregisterListener(this); valid = false; lp = null }

    override fun onSensorChanged(e: SensorEvent) {
        var v = e.values.copyOf(3)
        if (fused == null) {                                    // raw accelerometer needs a low-pass
            val p = lp ?: v.also { lp = it }
            for (i in 0..2) p[i] += 0.15f * (v[i] - p[i]); v = p
        }
        val (a, b) = if (axis == TiltAxis.WHEEL) v[1] to v[0] else v[1] to v[2]   // device axes: x short, y long, z out of screen
        if (hypot(a, b) < 2.5f) { valid = false; return }       // gravity (about 9.8) mostly along the unused axis
        angleDeg = Math.toDegrees(atan2(a, b).toDouble()).toFloat()
        valid = true
    }
    override fun onAccuracyChanged(s: Sensor?, accuracy: Int) {}
}
