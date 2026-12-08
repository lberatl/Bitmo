package com.bitmo

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke

/** Default centre (screen fractions), size multiplier, and for rectangles the size in units of SCREEN HEIGHT. */
class PadDef(val fx: Float, val fy: Float, val s: Float = 1f, val w: Float = 0f, val h: Float = 0f)

/** The five gamepad layouts. Tilt removes the left stick; Touch camera uses the empty background as a floating right stick. */
object PadDefs {
    private fun box(fx: Float, fy: Float, w: Float, h: Float) = PadDef(fx, fy, 1f, w, h)

    private val classic = mapOf(
        "LS" to PadDef(.14f, .44f), "RS" to PadDef(.68f, .76f), "DPAD" to PadDef(.28f, .76f), "FACE" to PadDef(.86f, .50f),
        "LT" to box(.085f, .105f, .282f, .15f), "LB" to box(.225f, .105f, .282f, .15f), "RB" to box(.775f, .105f, .282f, .15f), "RT" to box(.915f, .105f, .282f, .15f),
        "BACK" to PadDef(.43f, .40f), "START" to PadDef(.57f, .40f), "GUIDE" to PadDef(.50f, .27f), "L3" to PadDef(.42f, .62f), "R3" to PadDef(.58f, .62f),
    )
    /** One big stick for steering, tall analog pedals (LT = brake, RT = throttle) on the right. */
    private val racing = mapOf(
        "LS" to PadDef(.63f, .55f, 1.3f), "DPAD" to PadDef(.40f, .55f, .95f), "FACE" to PadDef(.15f, .55f, .95f),
        "LT" to box(.81f, .52f, .22f, .86f), "RT" to box(.935f, .52f, .22f, .86f),
        "LB" to box(.058f, .117f, .2f, .2f), "RB" to box(.168f, .117f, .2f, .2f),
        "BACK" to PadDef(.40f, .245f), "GUIDE" to PadDef(.50f, .245f), "START" to PadDef(.60f, .245f), "L3" to PadDef(.25f, .88f), "R3" to PadDef(.36f, .88f),
    )
    /** Shoulder buttons as big round buttons on both sides, d-pad left, stick and face buttons right. */
    private val racingAlt = mapOf(
        "LS" to PadDef(.67f, .73f, 1.25f), "DPAD" to PadDef(.12f, .61f, .95f), "FACE" to PadDef(.88f, .61f, .95f),
        "LT" to box(.07f, .13f, .23f, .23f), "LB" to box(.168f, .28f, .17f, .17f), "RT" to box(.93f, .13f, .23f, .23f), "RB" to box(.83f, .28f, .17f, .17f),
        "BACK" to PadDef(.40f, .245f), "GUIDE" to PadDef(.50f, .245f), "START" to PadDef(.60f, .245f), "L3" to PadDef(.45f, .545f), "R3" to PadDef(.55f, .545f),
    )

    /** Tilt steering: no left stick (phone tilt drives left stick X), tall analog brake left & throttle right. */
    private val tilt = mapOf(
        "DPAD" to PadDef(.26f, .60f, .90f), "FACE" to PadDef(.74f, .60f, .90f),
        "LT" to box(.07f, .54f, .21f, .82f), "RT" to box(.93f, .54f, .21f, .82f),
        "LB" to box(.24f, .16f, .22f, .14f), "RB" to box(.76f, .16f, .22f, .14f),
        "BACK" to PadDef(.41f, .30f), "GUIDE" to PadDef(.50f, .28f), "START" to PadDef(.59f, .30f),
        "L3" to PadDef(.43f, .80f), "R3" to PadDef(.57f, .80f),
    )

    /** Touch camera: mobile-game style — dragging anywhere on the empty background steers the right stick. */
    private val touchLook = mapOf(
        "LS" to PadDef(.13f, .52f, .95f), "DPAD" to PadDef(.27f, .79f, .78f), "FACE" to PadDef(.87f, .66f, .90f),
        "LT" to box(.08f, .10f, .25f, .14f), "LB" to box(.22f, .10f, .25f, .14f),
        "RB" to box(.78f, .10f, .25f, .14f), "RT" to box(.92f, .10f, .25f, .14f),
        "BACK" to PadDef(.42f, .24f, .78f), "GUIDE" to PadDef(.50f, .24f, .78f), "START" to PadDef(.58f, .24f, .78f),
        "L3" to PadDef(.38f, .88f, .80f), "R3" to PadDef(.62f, .88f, .80f),
    )

    fun of(l: PadLayout): Map<String, PadDef> = when (l) {
        PadLayout.CLASSIC -> classic; PadLayout.RACING -> racing; PadLayout.RACING_ALT -> racingAlt
        PadLayout.TILT -> tilt; PadLayout.TOUCH_LOOK -> touchLook
    }
    fun hasLeftStick(l: PadLayout) = l != PadLayout.TILT
    fun hasRightStick(l: PadLayout) = l == PadLayout.CLASSIC
    fun bgRightStick(l: PadLayout) = l == PadLayout.TOUCH_LOOK
    fun analogPedals(l: PadLayout) = l == PadLayout.RACING || l == PadLayout.TILT
}

/** Tiny schematic of a layout for the home-screen tile. Draw it into a canvas of about 2.2 : 1. */
fun DrawScope.drawPadPreview(l: PadLayout, color: Color) {
    val W = size.width; val H = size.height; val d = PadDefs.of(l)
    fun at(k: String) = Offset(d.getValue(k).fx * W, d.getValue(k).fy * H)
    val sw = H * 0.03f
    for (k in listOf("LS", "RS")) {
        if (k == "LS" && !PadDefs.hasLeftStick(l)) continue
        if (k == "RS" && !PadDefs.hasRightStick(l)) continue
        val r = H * 0.15f * d.getValue(k).s
        drawCircle(color, r, at(k), style = Stroke(sw)); drawCircle(color.copy(alpha = 0.5f), r * 0.45f, at(k))
    }
    if (l == PadLayout.TILT) {
        val bw = W * 0.22f; val bh = H * 0.10f; val cx = W * 0.50f; val cy = H * 0.54f
        drawRoundRect(color.copy(alpha = 0.45f), Offset(cx - bw / 2, cy - bh / 2), Size(bw, bh), CornerRadius(bh / 2), style = Stroke(sw))
        drawCircle(color.copy(alpha = 0.85f), bh * 0.36f, Offset(cx, cy))
    } else if (l == PadLayout.TOUCH_LOOK) {
        val cx = W * 0.57f; val cy = H * 0.54f; val r = H * 0.16f
        drawCircle(color.copy(alpha = 0.28f), r, Offset(cx, cy), style = Stroke(sw))
        drawCircle(color.copy(alpha = 0.65f), r * 0.24f, Offset(cx, cy))
        for ((dx, dy) in listOf(-1f to 0f, 1f to 0f, 0f to -1f, 0f to 1f)) {
            drawLine(color.copy(alpha = 0.45f), Offset(cx + dx * r * 0.55f, cy + dy * r * 0.55f), Offset(cx + dx * r * 1.25f, cy + dy * r * 1.25f), sw)
        }
    }
    for (k in listOf("LT", "LB", "RB", "RT")) {
        val e = d.getValue(k); val c = at(k); val rw = e.w * H; val rh = e.h * H
        val round = if (kotlin.math.abs(rw - rh) < rh * 0.1f) rw / 2f else H * 0.04f
        drawRoundRect(color.copy(alpha = 0.55f), Offset(c.x - rw / 2, c.y - rh / 2), Size(rw, rh), CornerRadius(round))
    }
    val dp = at("DPAD"); val ds = d.getValue("DPAD").s; val dof = H * 0.135f * ds
    for ((dx, dy) in listOf(0f to -1f, 0f to 1f, -1f to 0f, 1f to 0f)) drawCircle(color.copy(alpha = 0.75f), H * 0.05f * ds, Offset(dp.x + dx * dof, dp.y + dy * dof))
    val fc = at("FACE"); val fs = d.getValue("FACE").s; val bo = H * 0.125f * fs
    for ((dx, dy) in listOf(0f to -1f, 0f to 1f, -1f to 0f, 1f to 0f)) drawCircle(color.copy(alpha = 0.75f), H * 0.055f * fs, Offset(fc.x + dx * bo, fc.y + dy * bo))
    for (k in listOf("BACK", "START", "GUIDE", "L3", "R3")) drawCircle(color.copy(alpha = 0.45f), H * 0.045f, at(k))
}
