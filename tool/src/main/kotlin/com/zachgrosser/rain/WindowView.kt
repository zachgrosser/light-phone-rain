package com.zachgrosser.rain

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

private const val HOUR_WIDE = PAGE_WIDTH / 6
private const val WATER_LINES = 13
private const val STEP = 3f

// Rain falling past a window into water. The higher the water, the heavier the rain. Snow piles up instead.
fun Sketch.window(track: Track, from: Float, moved: Float) {
    val ground = pageHeight - 78
    fun x(hours: Float) = (hours - from) * HOUR_WIDE
    fun surface(x: Float): Float {
        val hours = from + x / HOUR_WIDE
        val level = track.level(hours)
        val along = hours * HOUR_WIDE
        val ripple = if (track.kind(hours) == Kind.Snow) 0f
        else (sin(along / 17 + moved * 2) + sin(along / 7.3f - moved * 3) / 2) * (level * 5).coerceAtMost(1f) * 2.2f
        return ground - level * (ground - 26) - 3 + ripple
    }
    val hours = ceil(from).toInt()..(from + 6).toInt()

    page {
        above(ground) {
            hours.forEach { line(x(it.toFloat()), 0f, x(it.toFloat()), ground, 1f, 0.38f) }
            clearSky(track, from, moved, ::x)
            for (depth in 0..2) falling(track, from, moved, depth, ::x, ::surface)
            drawLater()
            track.stretches.forEach { stretch ->
                val left = x(stretch.from).coerceAtLeast(0f)
                val right = x(stretch.to).coerceAtMost(PAGE_WIDTH)
                if (right <= left) return@forEach
                val across = FloatArray(((right - left) / STEP).toInt() + 2) { (left + it * STEP).coerceAtMost(right) }
                if (across.all { track.level(from + it / HOUR_WIDE) < 0.002f }) return@forEach
                val top = FloatArray(across.size) { surface(across[it]) }
                val snow = stretch.kind == Kind.Snow
                fill(if (snow) (if (stretch.counts) 0.92f else 0.3f) else 1f, if (snow) ink else paper) {
                    moveTo(left, ground)
                    across.indices.forEach { lineTo(across[it], top[it]) }
                    lineTo(right, ground)
                    close()
                }
                hours.map { x(it.toFloat()) }.filter { it >= left && it < right }.forEach {
                    line(it, surface(it), it, ground, 1f, if (snow) 0.7f else 0.38f, if (snow) paper else ink)
                }
                if (!snow) {
                    water(across, top, ground, from * HOUR_WIDE, moved, if (stretch.counts) 1f else 0.45f)
                }
            }
            track.strikes.forEach { strike ->
                val at = x(strike)
                val tall = surface(at)
                val bolt = floatArrayOf(34f, 0f, 12f, 0.3f, 26f, 0.36f, 4f, 0.7f, 16f, 0.74f, 0f, 1f).placed(at, tall)
                stroke(11f, color = paper) { through(bolt) }
                stroke(4f) { through(bolt) }
                stroke(1.8f) { through(floatArrayOf(26f, 0.36f, 44f, 0.52f, 38f, 0.56f, 54f, 0.74f).placed(at, tall)) }
            }
        }
        line(0f, ground, PAGE_WIDTH, ground, 2.4f)
    }
    hours.forEach {
        val at = x(it.toFloat())
        val alpha = edgeFade(at)
        label(track.time(it), at, ground + 24, 18f, 0.68f * alpha)
        label(track.temperature(it), at, ground + 56, 28f, alpha)
    }
}

// Labels fade out instead of being cut off at the edge of the screen.
fun edgeFade(x: Float) = ((minOf(x, PAGE_WIDTH - x) - 20) / 12).coerceIn(0f, 1f)

private fun FloatArray.placed(x: Float, tall: Float) = FloatArray(size) { if (it % 2 == 0) x + this[it] else tall * this[it] }

// Lines that get thinner and further apart with depth, like an engraving.
private fun Sketch.water(across: FloatArray, top: FloatArray, ground: Float, scrolled: Float, moved: Float, strength: Float) {
    for (i in WATER_LINES - 1 downTo 0) {
        val depth = i / WATER_LINES.toFloat()
        val share = depth.pow(1.15f)
        stroke(mix(3.2f, 0.8f, sqrt(depth)), mix(1f, 0.5f, depth) * strength) {
            var drawing = false
            across.indices.forEach { at ->
                val deep = ground - top[at]
                val gap = deep / WATER_LINES
                // where the water is shallow there's no room for every line
                val fits = i == 0 || gap > 2.6f || (i % 2 == 0 && gap > 1.3f) || i % 4 == 0
                if (fits) {
                    val wave = if (i == 0) 0f
                    else sin((scrolled + across[at]) / (13 + i) + i * 1.9f + moved * (1.6f - depth)) * minOf(3.2f, gap / 3)
                    val y = top[at] + deep * share + wave
                    if (drawing) lineTo(across[at], y) else moveTo(across[at], y)
                }
                drawing = fits
            }
        }
    }
}

private fun Sketch.clearSky(track: Track, from: Float, moved: Float, x: (Float) -> Float) = track.clear.forEach { sky ->
    val left = maxOf(sky.from.toFloat(), from)
    val right = minOf(sky.to.toFloat(), from + 6)
    if (right <= left) return@forEach
    if (!sky.daylight) {
        for (i in sky.from * 5 until sky.to * 5) {
            dotLater(x((i + dice(i, 7)) / 5), 12 + dice(i, 8) * 180, 0.7f + dice(i, 9) * 0.9f, 0.35f + 0.5f * abs(sin(moved * 1.4f + i)))
        }
    }
    val alpha = (right - left - 1).coerceIn(0f, 1f)
    if (alpha == 0f) return@forEach
    val middle = x((left + right) / 2)
    if (sky.daylight) {
        sun(middle, 62f, 16f, alpha)
    } else {
        // the stars first, so none of them are in front of it
        drawLater()
        moon(middle, 62f, 21f, track.moonAt((sky.from + sky.to) / 2f), track.southern, alpha)
    }
}

// Far, middle and near, leaning with the wind.
private fun Sketch.falling(
    track: Track,
    from: Float,
    moved: Float,
    depth: Int,
    toX: (Float) -> Float,
    surface: (Float) -> Float,
) {
    val apart = floatArrayOf(3.2f, 4.4f, 8f)[depth]
    val lean = 0.2f
    for (i in (from * HOUR_WIDE / apart).toInt() - 2..((from + 6) * HOUR_WIDE / apart).toInt() + 14) {
        val hours = (i + dice(i, depth)) * apart / HOUR_WIDE
        val level = track.level(hours)
        if (level <= 0f || dice(i, 10 + depth) > 0.1f + level * 0.95f) continue
        val x = toX(hours)
        val ground = surface(x)
        val strength = if (track.counts(hours)) 1f else 0.4f
        val start = dice(i, 20 + depth)
        val speed = floatArrayOf(0.75f, 1f, 1.35f)[depth]
        if (track.kind(hours) == Kind.Snow) {
            if (depth == 2) continue
            val part = (start + moved * 0.11f * speed) % 1
            dotLater(x + sin(part * 8 + start * 9) * 8, mix(-8f, ground, part), 1.2f + depth * 0.9f, (0.5f + depth * 0.35f) * strength)
            continue
        }
        val long = floatArrayOf(16f, 30f, 52f)[depth] * (0.6f + level * 0.7f)
        val part = (start + moved * 0.42f * speed) % 1
        val y = mix(-long, ground, part)
        val end = minOf(y + long, ground)
        later(x + (ground - y) * lean, y, x + (ground - end) * lean, end, floatArrayOf(0.7f, 1f, 1.7f)[depth], floatArrayOf(0.35f, 0.6f, 0.95f)[depth] * strength)
        if (depth > 0 && part > 0.9f) {
            val out = 2 + (part - 0.9f) * 45 * (depth + 1)
            stroke(1.2f, (1 - part) * 10 * strength) {
                moveTo(x - out, ground)
                quadraticTo(x, ground - out * 0.7f, x + out, ground)
            }
        }
    }
}
