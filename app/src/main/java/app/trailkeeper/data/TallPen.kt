package app.trailkeeper.data

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import app.trailkeeper.core.Format
import app.trailkeeper.core.MapSymbol
import app.trailkeeper.core.Tall
import app.trailkeeper.core.TallKind
import kotlin.math.roundToInt

/** Draws masts and towers with their height, in the symbols of the map itself. The same on the screen, on paper and for a Garmin. [unit] is one point in pixels. */
class TallPen(private val unit: Float, private val style: MapStyle) {
    private val symbols: Map<TallKind, MapSymbol?> by lazy { val all = WhatIs.symbols.all.associateBy { it.id }; TallKind.entries.associateWith { all[it.symbol] } }
    private val picture = Paint(Paint.FILTER_BITMAP_FLAG)
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF161616.toInt(); textSize = 9.5f * unit; isFakeBoldText = true; textAlign = Paint.Align.CENTER }
    private val halo = Paint(text).apply { color = 0xE6FFFFFF.toInt(); style = Paint.Style.STROKE; strokeWidth = 2.5f * unit; strokeJoin = Paint.Join.ROUND }
    fun draw(c: Canvas, marks: List<Tall.Mark>, dx: Float = 0f, dy: Float = 0f) {
        for (m in marks) {
            val x = m.x - dx; val y = m.y - dy; val h = m.it.kind.size * unit; if (x < -40 * unit || y < -40 * unit || x > c.width + 40 * unit || y > c.height + 40 * unit) continue
            symbols[m.it.kind]?.let { WhatIs.picture(it, h.roundToInt().coerceAtLeast(6), style) }?.let { p -> val w = h * p.width / p.height; c.drawBitmap(p, null, RectF(x - w / 2, y - h / 2, x + w / 2, y + h / 2), picture) }
            if (m.label) { val t = Format.height(m.it.height.toDouble()); val at = y + h / 2 + 8 * unit; c.drawText(t, x, at, halo); c.drawText(t, x, at, text) }
        }
    }
}
