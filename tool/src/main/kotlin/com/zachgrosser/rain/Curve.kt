package com.zachgrosser.rain

import kotlin.math.sqrt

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
