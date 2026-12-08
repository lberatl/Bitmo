package com.bitmo

import androidx.compose.ui.geometry.Offset
import kotlin.math.abs

/** A draggable control, as seen by the layout editor (current centre in pixels and half size). */
class EditItem(val id: String, val label: String, val center: Offset, val halfW: Float, val halfH: Float)

/** Resolves a control's position/size from the user's overrides, falling back to the built-in default. */
class UiLayout(val w: Float, val h: Float, private val o: Map<String, ItemPos>, ui: Float) {
    private val ui = ui.coerceIn(0.6f, 1.6f)
    fun fx(id: String, d: Float) = o[id]?.fx ?: d
    fun fy(id: String, d: Float) = o[id]?.fy ?: d
    fun s(id: String) = (o[id]?.s ?: 1f) * ui
}

/** The smallest control under the finger wins, so small buttons can be grabbed on top of big panels. */
fun pickItem(items: List<EditItem>, p: Offset): EditItem? =
    items.filter { abs(p.x - it.center.x) <= it.halfW && abs(p.y - it.center.y) <= it.halfH }.minByOrNull { it.halfW * it.halfH }
