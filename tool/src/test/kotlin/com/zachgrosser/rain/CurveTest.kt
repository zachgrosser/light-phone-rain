package com.zachgrosser.rain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CurveTest {
    @Test
    fun theCurveStaysBetweenItsPoints() {
        val x = listOf(0f, 1f, 1.2f, 3f, 4f, 5f, 9f)
        val y = listOf(0f, 0f, 5f, 0.2f, 0f, 4f, 4f)
        val slope = smoothSlopes(x, y)
        for (i in 0 until x.lastIndex) {
            val wide = x[i + 1] - x[i]
            for (step in 0..20) {
                val t = step / 20f
                val at = (1 + 2 * t) * (1 - t) * (1 - t) * y[i] + t * (1 - t) * (1 - t) * wide * slope[i] +
                    t * t * (3 - 2 * t) * y[i + 1] + t * t * (t - 1) * wide * slope[i + 1]
                assertTrue(at in minOf(y[i], y[i + 1]) - 1e-3f..maxOf(y[i], y[i + 1]) + 1e-3f, "$at between point $i and ${i + 1}")
            }
        }
    }

    @Test
    fun shortCurves() {
        assertEquals(emptyList(), smoothSlopes(emptyList(), emptyList()))
        assertEquals(listOf(0f), smoothSlopes(listOf(1f), listOf(2f)))
    }
}
