package com.zachgrosser.rain

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

const val CLOCK_HOURS = 12
private const val RIM = 222f
private const val INNER = 112f
private const val STROKES_PER_HOUR = 22

// How much of what's behind the hand stays, and how dark it gets.
private const val HOURS_BEHIND = 6f
private const val BEHIND = 0.3f

// How many hours a finger turns the clock by. x and y are from the middle, and radius is half the clock.
fun turnedHours(x: Float, y: Float, beforeX: Float, beforeY: Float, radius: Float): Float {
    val turn = atan2(beforeX * y - beforeY * x, beforeX * x + beforeY * y)
    // near the middle a small movement would be a big turn
    val hold = (hypot(x, y) / (radius * 0.45f)).coerceAtMost(1f)
    return turn / TURN * CLOCK_HOURS * hold
}

// Twelve hours where they are on a clock: rain at four is at the 4. Longer strokes are heavier rain. Behind the
// hand is what it passed, in gray.
fun Sketch.clock(track: Track, from: Float, moved: Float, time: String, weather: String, later: String) {
    val middleX = PAGE_WIDTH / 2
    val middleY = pageHeight / 2
    // on a wider, shorter screen the whole clock gets smaller
    val fit = (middleY / 256).coerceAtMost(1f)
    val start = maxOf(track.now, from - HOURS_BEHIND)
    val to = minOf(start + CLOCK_HOURS, track.end)
    val firstHour = track.hourOfDay(0)
    fun angle(hours: Float) = (hours + firstHour) / CLOCK_HOURS * TURN - TURN / 4
    fun x(hours: Float, radius: Float) = middleX + cos(angle(hours)) * radius * fit
    fun y(hours: Float, radius: Float) = middleY + sin(angle(hours)) * radius * fit
    // faint next to the hand, and where the twelve hours start again
    fun near(hours: Float): Float {
        val seam = ((start + CLOCK_HOURS - hours) / 0.7f).coerceIn(0f, 1f) * ((hours - start) / 0.12f).coerceIn(0f, 1f)
        return seam * (abs(hours - from) / 0.12f).coerceAtMost(1f) * if (hours < from) BEHIND else 1f
    }
    val hours = ceil(start).toInt() until ceil(start).toInt() + CLOCK_HOURS

    page {
        for (i in ceil(start * 12).toInt() until (to * 12).toInt()) {
            val at = i / 12f
            if (track.level(at) > 0.01f) continue
            val whole = i % 12 == 0
            val radius = if (whole) 2.2f else 1f
            dotLater(x(at, RIM - radius), y(at, RIM - radius), radius, (if (whole) 1f else 0.5f) * near(at))
        }
        for (i in ceil(start * STROKES_PER_HOUR).toInt() until (to * STROKES_PER_HOUR).toInt()) {
            val at = i / STROKES_PER_HOUR.toFloat()
            val level = track.level(at)
            if (level <= 0.01f) continue
            val strength = (if (track.counts(at)) 1f else 0.42f) * near(at)
            val uneven = dice(i, 3)
            val long = level * (RIM - INNER - 8) * (0.8f + uneven * 0.2f)
            val odd = i % 2 != 0
            val snow = track.kind(at) == Kind.Snow
            if (snow) {
                var down = if (odd) 3.5f else 0f
                while (down < long) {
                    dotLater(x(at, RIM - 2.3f - down), y(at, RIM - 2.3f - down), 2.3f - down / long * 1.1f, strength * 0.95f)
                    down += 7
                }
            } else {
                // the round end sticks out by half the width
                val wide = if (odd) 1.3f else 2.5f
                later(x(at, RIM - wide / 2), y(at, RIM - wide / 2), x(at, RIM - long), y(at, RIM - long), wide, if (odd) strength * 0.75f else strength)
            }
            if (i % 3 == 0 && at > from) {
                val part = (uneven + moved * 0.3f) % 1
                val radius = RIM - long - part * (RIM - INNER - long)
                dotLater(x(at, radius), y(at, radius), 1.6f, strength * (1 - part) * 0.9f)
            }
        }
        drawLater()
        track.strikes.filter { it > start && it < to }.forEach { at ->
            val bolt = floatArrayOf(
                x(at, RIM + 1), y(at, RIM + 1), x(at + 0.12f, 178f), y(at + 0.12f, 178f),
                x(at - 0.12f, 172f), y(at - 0.12f, 172f), x(at + 0.06f, INNER + 4), y(at + 0.06f, INNER + 4),
            )
            stroke(15f, near(at), paper) { through(bolt) }
            stroke(5f, near(at)) { through(bolt) }
        }
        if (from - track.now > 0.04f) nowMark(track.now, from, ::x, ::y)
        line(x(from, INNER + 4), y(from, INNER + 4), x(from, RIM + 4), y(from, RIM + 4), 16f, color = paper)
        line(x(from, INNER + 4), y(from, INNER + 4), x(from, RIM + 2), y(from, RIM + 2), 5f)
        dot(x(from, INNER + 4), y(from, INNER + 4), 7f)
    }
    hours.forEach {
        val at = it.toFloat()
        val alpha = 0.25f + 0.75f * near(at)
        label(track.hourOfDay(it).toString().padStart(2, '0'), x(at, RIM + 23), y(at, RIM + 23) + 7, 21f * fit, alpha)
        label(track.temperature(it), x(at, INNER - 14), y(at, INNER - 14) + 6, 17f * fit, 0.75f * alpha)
    }
    label(time, middleX, middleY + 4, 42f * fit)
    label(weather, middleX, middleY + 31 * fit, 19f * fit, 0.8f)
    label(later, middleX, middleY - 40 * fit, 16f * fit, 0.7f)
}

// A dotted line where now is, and a trail of dots from there to the hand.
private fun Sketch.nowMark(now: Float, from: Float, x: (Float, Float) -> Float, y: (Float, Float) -> Float) {
    line(x(now, INNER + 4), y(now, INNER + 4), x(now, RIM + 4), y(now, RIM + 4), 17f, color = paper)
    for (i in 0..10) {
        val radius = mix(INNER + 4, RIM, i / 10f)
        dotLater(x(now, radius), y(now, radius), 1.9f, 0.9f)
    }
    for (i in 1 until ((from - now) * 8).toInt().coerceAtMost(CLOCK_HOURS * 8)) {
        dotLater(x(now + i / 8f, INNER + 4), y(now + i / 8f, INNER + 4), 1.2f, 0.6f)
    }
    drawLater()
    dot(x(now, INNER + 4), y(now, INNER + 4), 6.5f)
    dot(x(now, INNER + 4), y(now, INNER + 4), 4.3f, color = paper)
}
