package com.zachgrosser.rain

import kotlin.math.sqrt

// How much of the chart's height light, medium and heavy each get. Light gets most, as it's the most common.
val LEVELS = listOf(0.45f, 0.3f, 0.25f)

// The square root keeps the lightest rain visible.
fun levelOf(period: Period): Float {
    val snow = period.kind == Kind.Snow
    val medium = if (snow) SNOW_MEDIUM else RAIN_MEDIUM
    val heavy = if (snow) SNOW_HEAVY else RAIN_HEAVY
    val mm = period.mmPerHour
    val level = when {
        mm < medium -> LEVELS[0] * sqrt(mm / medium)
        mm < heavy -> LEVELS[0] + LEVELS[1] * (mm - medium) / (heavy - medium)
        else -> LEVELS[0] + LEVELS[1] + LEVELS[2] * (mm - heavy) / (heavy * 2)
    }
    return level.coerceIn(0.0, 1.0).toFloat()
}

data class CurvePoint(val x: Float, val level: Float)

// One point in the middle of each period, and one where dry turns to wet or back. Without that second one
// the line would slope up from the middle of the dry hour, and rain would seem to start early.
fun curvePoints(edges: List<Float>, levels: List<Float>, wetness: List<Int>): List<CurvePoint> = buildList {
    if (levels.isEmpty()) return@buildList
    add(CurvePoint(edges.first(), levels.first()))
    for (i in levels.indices) {
        if (i > 0 && wetness[i] != wetness[i - 1]) {
            add(CurvePoint(edges[i], if (wetness[i] > wetness[i - 1]) levels[i - 1] else levels[i]))
        }
        add(CurvePoint((edges[i] + edges[i + 1]) / 2, levels[i]))
    }
    add(CurvePoint(edges.last(), levels.last()))
}

// Slopes for a smooth line through the points that never goes above or below its neighbours,
// so the curve can't show rain that isn't in the forecast (Fritsch and Carlson, 1980).
fun smoothSlopes(x: List<Float>, y: List<Float>): List<Float> {
    if (x.size < 2) return List(x.size) { 0f }
    val steps = x.indices.drop(1).map { (y[it] - y[it - 1]) / (x[it] - x[it - 1]) }
    val slopes = FloatArray(x.size)
    slopes[0] = steps.first()
    slopes[x.lastIndex] = steps.last()
    for (i in 1 until x.lastIndex) {
        slopes[i] = if (steps[i - 1] * steps[i] <= 0) 0f else (steps[i - 1] + steps[i]) / 2
    }
    for (i in steps.indices) {
        if (steps[i] == 0f) {
            slopes[i] = 0f
            slopes[i + 1] = 0f
            continue
        }
        val a = slopes[i] / steps[i]
        val b = slopes[i + 1] / steps[i]
        val size = a * a + b * b
        if (size > 9) {
            val scale = 3 / sqrt(size)
            slopes[i] = scale * a * steps[i]
            slopes[i + 1] = scale * b * steps[i]
        }
    }
    return slopes.toList()
}

class SmoothLine(points: List<CurvePoint>) {
    private val xs = FloatArray(points.size) { points[it].x }
    private val levels = FloatArray(points.size) { points[it].level }
    private val slopes = smoothSlopes(xs.asList(), levels.asList())

    fun at(x: Float): Float {
        if (xs.isEmpty()) return 0f
        if (x <= xs.first()) return levels.first()
        if (x >= xs.last()) return levels.last()
        var low = 0
        var high = xs.lastIndex
        while (high - low > 1) {
            val middle = (low + high) / 2
            if (xs[middle] <= x) low = middle else high = middle
        }
        val wide = xs[high] - xs[low]
        val t = (x - xs[low]) / wide
        val t2 = t * t
        val t3 = t2 * t
        return (2 * t3 - 3 * t2 + 1) * levels[low] + (t3 - 2 * t2 + t) * wide * slopes[low] +
            (3 * t2 - 2 * t3) * levels[high] + (t3 - t2) * wide * slopes[high]
    }
}
