package com.zachgrosser.rain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private const val HOUR = 3_600_000L

// midnight UTC
private const val MIDNIGHT = 1_798_502_400_000L

class TrackTest {
    private val now = MIDNIGHT + 10 * HOUR + HOUR / 2

    private fun forecast(count: Int = 72, mm: Map<Int, Double> = emptyMap(), kind: Kind = Kind.Rain) = Forecast(
        fetchedAtMs = now,
        latitude = 52.37,
        longitude = 4.9,
        utcOffsetSeconds = 0,
        soon = emptyList(),
        hours = List(count) {
            Period(MIDNIGHT + it * HOUR, MIDNIGHT + (it + 1) * HOUR, mm[it] ?: 0.0, 90, kind, daylight = it % 24 in 8..16)
        },
        temperatures = List(count) { Reading(MIDNIGHT + it * HOUR, it.toDouble()) },
    )

    @Test
    fun startsALittleBeforeNow() {
        val track = Track(forecast(), now, imperial = false)
        assertEquals(3.5f, track.now)
        assertEquals("07:00", track.time(0))
        assertEquals(10, track.hourOfDay(3))
        assertEquals("10°", track.temperature(3))
        assertEquals(18f, track.furthest)
    }

    @Test
    fun knowsWhatFallsWhen() {
        val track = Track(forecast(mm = mapOf(12 to 9.0, 13 to 0.1), kind = Kind.Thunder), now, imperial = false)
        assertFalse(track.counts(4.9f))
        assertTrue(track.counts(5f))
        assertFalse(track.counts(6.5f))
        assertEquals(0f, track.level(4.9f))
        assertTrue(track.level(5.5f) > 0.7f)
        assertEquals(5.5f, track.strikes.single(), 0.11f)
    }

    @Test
    fun clearSkySplitsAtNightfall() {
        val track = Track(forecast(mm = mapOf(12 to 1.0)), now, imperial = false)
        assertEquals(listOf(0 to 1, 1 to 5, 6 to 10, 10 to 25), track.clear.take(4).map { it.from to it.to })
        assertEquals(listOf(false, true, true, false), track.clear.take(4).map { it.daylight })
    }

    @Test
    fun aShortForecastStopsEarly() {
        val track = Track(forecast(count = 20), now, imperial = false)
        assertEquals(3.5f, track.furthest)
        assertEquals(null, track.step(track.end))
        assertEquals("", track.temperature(20))
        assertEquals(0f, Track(forecast(count = 0), now, false).furthest)
    }

    @Test
    fun theViewsTakeTurns() {
        assertEquals(ChartView.Walk, ChartView.Walk.next.next.next)
        assertEquals(ChartView.Walk, ChartView.Window.nextInRound(ChartView.Window))
        assertEquals(null, ChartView.Clock.nextInRound(ChartView.Window))
        assertEquals(ChartView.Window, ChartView.Clock.nextInRound(ChartView.Walk))
    }
}
