package com.zachgrosser.rain

import androidx.compose.ui.geometry.Rect
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

private const val DAY_MS = 86_400_000.0
private const val YEAR_2000_MS = 946_728_000_000.0

// 0 is a new moon, 0.25 the first quarter, 0.5 full and 0.75 the last quarter. Right to within an hour or two,
// with the largest terms from Jean Meeus's Astronomical Algorithms.
fun moonPhase(ms: Long): Float {
    val centuries = (ms - YEAR_2000_MS) / DAY_MS / 36525
    fun wave(degrees: Double) = sin(Math.toRadians(degrees))
    val fromSun = 297.8502 + 445267.1114 * centuries
    val sun = 357.5291 + 35999.0503 * centuries
    val moon = 134.9634 + 477198.8675 * centuries
    val degrees = fromSun + 6.289 * wave(moon) - 2.1 * wave(sun) + 1.274 * wave(2 * fromSun - moon) +
        0.658 * wave(2 * fromSun) + 0.214 * wave(2 * moon) + 0.11 * wave(fromSun)
    return (((degrees % 360 + 360) % 360) / 360).toFloat()
}

// Below the equator it's the other side that's lit.
fun Sketch.moon(x: Float, y: Float, radius: Float, phase: Float, southern: Boolean, alpha: Float = 1f) {
    val growing = phase < 0.5f
    val side = if (growing != southern) 1f else -1f
    // from 1 at new moon to -1 when it's full
    val edge = cos(phase * TURN)
    dot(x, y, radius, alpha, paper)
    dot(x, y, radius, 0.16f * alpha)
    placed(x, y, 0.35f * side) {
        fill(alpha) {
            arcTo(Rect(-radius, -radius, radius, radius), -90f, 180f * side, true)
            val wide = radius * abs(edge).coerceAtLeast(0.01f)
            arcTo(Rect(-wide, -radius, wide, radius), 90f, if (edge > 0) -180f * side else 180f * side, false)
            close()
        }
        if (edge < -0.2f) {
            val crater = shade(0.8f)
            dot(radius * 0.3f * side, -radius * 0.35f, radius * 0.2f, alpha, crater)
            dot(radius * 0.05f * side, radius * 0.3f, radius * 0.14f, alpha, crater)
            dot(radius * 0.5f * side, radius * 0.25f, radius * 0.1f, alpha, crater)
        }
    }
}
