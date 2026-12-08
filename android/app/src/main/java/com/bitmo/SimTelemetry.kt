package com.bitmo

import kotlin.math.max
import kotlin.math.min
import kotlin.random.Random

/** Simple car model driven by your own throttle/brake so the dashboard can be tested without a game. Always tagged source="sim". */
class SimTelemetry {
    private var v = 0f; private var dist = 0f; private var cur = 0f
    private var lap = 1; private var best: Int? = null; private var last: Int? = null
    private var fuel = 100f; private var ers = 80f; private var pit = false; private var prevBtn = 0
    private var s1: Int? = null; private var s2: Int? = null
    private val caps = floatArrayOf(0f, 80f, 125f, 165f, 205f, 245f, 285f, 320f, 350f)
    private val lapLen = 3500f
    private var temp = 85f

    fun step(dt: Float, thr: Float, brk: Float, btn: Int): Telemetry {
        val edge = btn and prevBtn.inv(); prevBtn = btn
        if (edge and B.PIT != 0) pit = !pit
        val drs = (btn and B.DRS != 0) && v > 150f
        val ersOn = (btn and B.ERS != 0) && ers > 0f
        val limit = if (pit) 80f else 350f
        val accel = thr * (if (ersOn) 85f else 65f) * (1f - v / 380f)
        v = (v + (accel - brk * 140f - 0.0006f * v * v) * dt).coerceIn(0f, limit)
        if (v > limit) v = limit
        ers = (if (ersOn) ers - 8f * dt else ers + brk * 4f * dt).coerceIn(0f, 100f)
        cur += dt; dist += v / 3.6f * dt; fuel = max(0f, fuel - v * 0.00002f * dt)
        temp += ((80f + v * 0.08f) - temp) * dt * 0.2f
        if (dist >= lapLen) {
            dist -= lapLen; last = (cur * 1000).toInt(); if (best == null || last!! < best!!) best = last
            cur = 0f; lap++; s1 = null; s2 = null
        }
        val sec = (dist / lapLen * 3).toInt().coerceIn(0, 2)
        if (sec >= 1 && s1 == null) s1 = (cur * 1000).toInt()
        if (sec >= 2 && s2 == null) s2 = (cur * 1000).toInt()
        var g = 1; while (g < 8 && v > caps[g]) g++
        if (v < 3f) g = 0
        val lo = caps[max(g - 1, 0)]; val frac = ((v - lo) / (caps[min(g, 8)] - lo + 1f)).coerceIn(0f, 1f)
        val rpm = (if (g == 0) 4000f + thr * 8000f else 6500f + frac * 6000f).toInt()
        val rev = ((rpm - 4000f) / 9000f * 100f).coerceIn(0f, 100f)
        return Telemetry(
            source = "sim", speed = v.toInt(), gear = g, rpm = rpm, maxRpm = 13000, revPct = rev,
            throttle = thr, brake = brk, drs = drs, drsAllowed = true, lap = lap, totalLaps = 5,
            curLapMs = (cur * 1000).toInt(), lastLapMs = last, bestLapMs = best,
            deltaMs = null, position = 1, sector = sec + 1, s1Ms = s1, s2Ms = s2, sessionType = "SIM",
            pitLimiter = pit, fuel = fuel, fuelLaps = fuel / 1.8f, ersPct = ers, compound = "MEDIUM",
            tyreWear = listOf(8f, 8f, 6f, 6f), tyreTemp = List(4) { (temp + Random.nextInt(-1, 2)).toInt() },
            brakeTemp = List(4) { (300 + v * 1.5f * brk).toInt() },
        )
    }
}
