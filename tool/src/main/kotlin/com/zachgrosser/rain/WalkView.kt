package com.zachgrosser.rain

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.sin

private const val HOUR_WIDE = 68f
private const val WALKER_X = 115f
private const val CLOUD_TOP = 24f
private const val CLOUD_DROP = 74f
private const val PEOPLE = 1.1f

// How they stand. open and flipped go from 0 to 1.
class Pose(val open: Float, val flipped: Float, val stride: Float, val wag: Float)

// A walk through the next hours, down a street that suits the place.
fun Sketch.walk(mate: Mate, street: Street, track: Track, from: Float, moved: Float, pose: Pose) {
    val ground = pageHeight - 84
    fun x(hours: Float) = WALKER_X + (hours - from) * HOUR_WIDE
    fun hours(x: Float) = from + (x - WALKER_X) / HOUR_WIDE
    val scrolled = from * HOUR_WIDE - WALKER_X
    val night = !track.isDay(from)
    val snowHere = if (track.kind(from) == Kind.Snow) track.level(from) * 13 else 0f

    page {
        above(ground + 2) {
            if (night) {
                for (i in 0 until 46) dotLater(dice(i, 1) * PAGE_WIDTH, 6 + dice(i, 2) * 150, 0.6f + dice(i, 3), 0.25f + 0.4f * abs(sin(moved + i)))
                drawLater()
                moon(452f, 56f, 19f, track.moonAt(from), track.southern)
            } else {
                sun(452f, 56f, 15f)
            }
            backdrop(street, from * HOUR_WIDE * 0.35f, ground, night)
            weather(mate, track, scrolled, moved, ground, pose.open, ::x)
            clouds(track, scrolled, ::x)
            track.strikes.forEach { strike ->
                val left = x(strike) + 40
                val top = CLOUD_TOP + track.level(strike) * CLOUD_DROP + 12
                fill {
                    through(floatArrayOf(10f, -8f, -13f, 62f, 1f, 58f, -12f, 118f, 21f, 42f, 7f, 46f, 25f, -8f).let { bolt ->
                        FloatArray(bolt.size) { if (it % 2 == 0) left + bolt[it] else top + bolt[it] }
                    })
                    close()
                }
            }
        }
        line(0f, ground, PAGE_WIDTH, ground, 2.4f)
        street(track, ground, ::x, ::hours)
        val wind = if (track.counts(from)) 0.4f + track.level(from) * 1.4f else 0.2f
        placed(WALKER_X, ground - 1 - snowHere, 0f, PEOPLE) {
            mates(mate, from * HOUR_WIDE / 42 / PEOPLE, pose, wind, track.kind(from) == Kind.Snow)
        }
    }
    for (hour in ceil(hours(0f)).toInt()..hours(PAGE_WIDTH).toInt()) {
        if (hour < 0) continue
        val at = x(hour.toFloat())
        val alpha = edgeFade(at) * if (hour < track.now) 0.45f else 1f
        label(track.time(hour), at, ground + 28, 18f, 0.7f * alpha)
        label(track.temperature(hour), at, ground + 60, 27f, alpha)
    }
}

// Rain and snow, but not under the umbrella or the wing.
private fun Sketch.weather(
    mate: Mate,
    track: Track,
    scrolled: Float,
    moved: Float,
    ground: Float,
    open: Float,
    toX: (Float) -> Float,
) {
    val apart = 3.4f
    val umbrellaX = WALKER_X + mate.shelterX
    val umbrellaWide = mate.shelterWide * open
    for (i in (scrolled / apart).toInt() - 2..((scrolled + PAGE_WIDTH) / apart).toInt() + 8) {
        val hours = (i + dice(i)) * apart / HOUR_WIDE
        val level = track.level(hours)
        if (level <= 0f || dice(i, 1) > 0.14f + level * 0.95f) continue
        val x = toX(hours)
        val fromMiddle = (x - umbrellaX) / umbrellaWide.coerceAtLeast(1f)
        val bottom = if (abs(fromMiddle) < 1) ground - mate.shelterHigh + fromMiddle * fromMiddle * 22 else ground
        val top = CLOUD_TOP + level * CLOUD_DROP
        val strength = if (track.counts(hours)) 1f else 0.45f
        val start = dice(i, 2)
        if (track.kind(hours) == Kind.Snow) {
            if (i % 2 != 0) continue
            val part = (start + moved * 0.13f) % 1
            dotLater(x + sin(part * 9 + start * 7) * 6, mix(top, bottom, part), 1.3f + start * 1.6f, strength)
            continue
        }
        val long = 9 + level * 24
        val part = (start + moved * (0.4f + dice(i, 3) * 0.2f)) % 1
        val y = mix(top - long, bottom, part)
        val end = minOf(y + long, bottom)
        later(x + (bottom - y) * 0.1f, y, x + (bottom - end) * 0.1f, end, 1 + level * 0.7f, 0.8f * strength)
        if (part > 0.88f) {
            val out = (part - 0.88f) * 34
            later(x - out - 1, bottom - 3 - out / 2, x - out - 3, bottom - 5 - out / 2, 1.3f, strength)
            later(x + out + 1, bottom - 3 - out / 2, x + out + 3, bottom - 5 - out / 2, 1.3f, strength)
        }
    }
    drawLater()
}

// The heavier the rain, the lower and darker the cloud.
private fun Sketch.clouds(track: Track, scrolled: Float, toX: (Float) -> Float) {
    fun puffs(extra: Float, shadeOf: (Float) -> Float) {
        for (i in (scrolled / 13).toInt() - 3..((scrolled + PAGE_WIDTH) / 13).toInt() + 3) {
            val hours = i * 13 / HOUR_WIDE
            val level = track.level(hours)
            if (level < 0.03f) continue
            val rows = (level * CLOUD_DROP / 13).toInt()
            val x = toX(hours) + (dice(i, rows) - 0.5f) * 7
            val radius = 9 + dice(i, rows + 5) * 5 + level * 6 + extra
            later(x, CLOUD_TOP, x, CLOUD_TOP + rows * 13, radius * 2, color = shade(shadeOf(level)))
        }
        drawLater()
    }
    puffs(1.8f) { 1f }
    val (light, heavy) = if (paper.luminance() < 0.5f) 0.29f to 0.07f else 0.08f to 0.5f
    // in steps, because every shade is drawn separately
    puffs(0f) { level -> mix(light, heavy, (level * 16).toInt() / 16f) }
}

// Puddles or snow, and one of Amsterdam's little posts on every hour.
private fun Sketch.street(track: Track, ground: Float, toX: (Float) -> Float, toHours: (Float) -> Float) {
    val first = toHours(-60f).toInt().coerceAtLeast(0)
    val last = toHours(PAGE_WIDTH + 60).toInt()
    for (hour in first..last) {
        val at = hour + 0.5f
        if (!track.counts(at) || track.kind(at) == Kind.Snow) continue
        val level = track.level(at)
        val wide = 10 + level * 24
        val tall = 3 + level * 3
        val x = toX(at)
        drawRect(paper, Offset(x - wide, ground - 2), Size(wide * 2, 5f))
        val puddle = Offset(x - wide, ground + 1 - tall)
        drawOval(paper, puddle, Size(wide * 2, tall * 2))
        drawOval(ink, puddle, Size(wide * 2, tall * 2), style = Stroke(1.6f))
        line(x - wide * 0.45f, ground + 1, x + wide * 0.2f, ground + 1, 1.2f, 0.7f)
    }
    val snow = FloatArray((PAGE_WIDTH / 3).toInt() + 2) { i ->
        val hours = toHours(i * 3f)
        if (track.kind(hours) == Kind.Snow) track.level(hours) * 24 else 0f
    }
    if (snow.any { it > 0 }) {
        fill {
            moveTo(0f, ground + 1)
            snow.forEachIndexed { i, deep -> lineTo((i * 3f).coerceAtMost(PAGE_WIDTH), ground - deep) }
            lineTo(PAGE_WIDTH, ground + 1)
            close()
        }
    }
    for (hour in first..last) {
        val x = toX(hour.toFloat())
        fill {
            moveTo(x - 4.5f, ground)
            lineTo(x - 3.5f, ground - 21)
            quadraticTo(x, ground - 28, x + 3.5f, ground - 21)
            lineTo(x + 4.5f, ground)
            close()
        }
        line(x - 4, ground - 17, x + 4, ground - 17, 1.6f, color = paper)
    }
}
