package com.zachgrosser.rain

import android.graphics.Canvas
import android.graphics.Paint
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import java.util.TreeMap
import kotlin.math.roundToInt

private const val ALPHAS = 16
private const val WIDTHS = 4

// Hundreds of drops drawn one by one are too slow, so lines that look the same are drawn in one go.
class Pens {
    private class Pen(val wide: Float, val color: Int) {
        var points = FloatArray(256)
        var used = 0
    }

    private val pens = TreeMap<Long, Pen>()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }

    fun add(x1: Float, y1: Float, x2: Float, y2: Float, wide: Float, alpha: Float, color: Color) {
        val part = (alpha * ALPHAS).roundToInt().coerceAtMost(ALPHAS)
        val quarter = (wide * WIDTHS).roundToInt().coerceAtLeast(1)
        if (part <= 0) return
        val argb = color.copy(alpha = part / ALPHAS.toFloat()).toArgb()
        val pen = pens.getOrPut((argb.toLong() and 0xffffffffL) * 4096 + quarter) { Pen(quarter / WIDTHS.toFloat(), argb) }
        if (pen.used + 4 > pen.points.size) pen.points = pen.points.copyOf(pen.points.size * 2)
        pen.points[pen.used++] = x1
        pen.points[pen.used++] = y1
        pen.points[pen.used++] = x2
        pen.points[pen.used++] = y2
    }

    fun drawOn(canvas: Canvas) = pens.values.forEach { pen ->
        if (pen.used == 0) return@forEach
        paint.strokeWidth = pen.wide
        paint.color = pen.color
        canvas.drawLines(pen.points, 0, pen.used, paint)
        pen.used = 0
    }
}
