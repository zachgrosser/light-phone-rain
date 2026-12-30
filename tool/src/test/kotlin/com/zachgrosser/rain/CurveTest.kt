package com.zachgrosser.rain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CurveTest {
    private fun hour(mm: Double, kind: Kind = Kind.Rain) = Period(0, 3_600_000, mm, kind = kind)

    @Test
    fun heightMatchesTheWords() {
        for (kind in listOf(Kind.Rain, Kind.Snow)) {
            for (mm in listOf(0.1, 0.9, 1.0, 2.4, 2.5, 7.5, 7.6, 30.0)) {
                val level = levelOf(hour(mm, kind))
                val band = listOf(LEVELS[0], LEVELS[0] + LEVELS[1]).count { level >= it - 0.0001f }
                assertEquals(intensityOf(mm, kind).ordinal, band, "$mm $kind")
            }
        }
        assertEquals(0f, levelOf(hour(0.0)))
        assertEquals(1f, levelOf(hour(100.0)))
    }

    @Test
    fun dryStaysDry() {
        val points = curvePoints(listOf(0f, 60f, 120f, 180f), listOf(0f, 0.5f, 0f), listOf(0, 2, 0))
        assertEquals(listOf(0f, 30f, 60f, 90f, 120f, 150f, 180f), points.map { it.x })
        assertEquals(listOf(0f, 0f, 0f, 0.5f, 0f, 0f, 0f), points.map { it.level })
    }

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

    @Test
    fun theLineGoesThroughItsPointsAndNotBeyond() {
        val points = curvePoints(listOf(0f, 60f, 120f, 180f), listOf(0f, 0.5f, 0.2f), listOf(0, 2, 2))
        val line = SmoothLine(points)
        points.forEach { assertEquals(it.level, line.at(it.x), 0.0001f) }
        for (x in 0..60) assertEquals(0f, line.at(x.toFloat()), 0.0001f)
        for (x in 0..180) assertTrue(line.at(x.toFloat()) in -0.0001f..0.5001f)
    }
}
