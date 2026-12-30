package com.zachgrosser.rain

import java.time.LocalDateTime
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json

private const val MIN = 60_000L
private const val CET = 3600

// 2026-12-29 14:00 in Amsterdam
private val ISSUED = LocalDateTime.of(2026, 12, 29, 14, 0).toInstant(ZoneOffset.ofHours(1)).toEpochMilli()
private val NOW = ISSUED + 4 * MIN

class RadarTest {
    private fun radar(vararg wet: Pair<Int, Double>): List<Period> {
        val rain = wet.toMap()
        return assertNotNull(
            RadarResponse(ISSUED / 1000, ISSUED / 1000 - 300, 300, List(25) { rain[it] ?: 0.0 }).toPeriods(NOW),
        )
    }

    private fun forecast(quarterMm: Double = 0.0) = Forecast(
        NOW, 52.37, 4.9, CET, List(10) { Period(ISSUED + it * 15 * MIN, ISSUED + (it + 1) * 15 * MIN, quarterMm) }, emptyList(),
    )

    @Test
    fun readsTheServersAnswer() {
        val body = """{"source":"KNMI","issued":1798583700,"start":1798583400,"stepSeconds":300,"mm":[0.0,0.181]}"""
        val periods = Json { ignoreUnknownKeys = true }.decodeFromString<RadarResponse>(body).toPeriods(1798583800_000)
        assertEquals(Period(1798583700_000, 1798584000_000, 0.181), assertNotNull(periods)[1])
    }

    @Test
    fun onlyPlacesThatMayHaveRadarAreSentToTheServer() {
        listOf(52.37 to 4.9, 52.52 to 13.4, 40.71 to -74.01, 47.61 to -122.33, 61.22 to -149.9, 21.31 to -157.86)
            .forEach { (lat, lon) -> assertTrue(mayHaveRadar(lat, lon), "$lat $lon") }
        listOf(51.51 to -0.13, 48.86 to 2.35, 35.68 to 139.69, -33.87 to 151.21, 19.43 to -99.13)
            .forEach { (lat, lon) -> assertFalse(mayHaveRadar(lat, lon), "$lat $lon") }
    }

    @Test
    fun longerStepsWorkToo() {
        val steps = assertNotNull(RadarResponse(ISSUED / 1000, ISSUED / 1000, 720, List(6) { 0.2 }).toPeriods(NOW))
        val merged = forecast(quarterMm = 0.9).withRadar(steps)
        assertEquals(ISSUED + 72 * MIN, steps.last().endMs)
        merged.soon.zipWithNext { a, b -> assertEquals(a.endMs, b.startMs) }
    }

    @Test
    fun oldOrEmptyRadarIsIgnored() {
        assertNull(RadarResponse(ISSUED / 1000, 0, 300, listOf(1.0)).toPeriods(ISSUED + 31 * MIN))
        assertNull(RadarResponse(ISSUED / 1000, 0, 300, emptyList()).toPeriods(ISSUED))
    }

    @Test
    fun radarReplacesTheForecastAndOpenMeteoFillsTheEnd() {
        val merged = forecast(quarterMm = 0.9).withRadar(radar())
        assertTrue(merged.fromRadar)
        val end = ISSUED + 120 * MIN
        assertEquals(0.0, merged.soon.filter { it.endMs <= end }.sumOf { it.mm })
        assertEquals(end, merged.soon.first { it.mm > 0 }.startMs)
        merged.soon.zipWithNext { a, b -> assertEquals(a.endMs, b.startMs) }
    }

    @Test
    fun aQuarterHourThatOverlapsTheRadarIsShared() {
        val shifted = Forecast(NOW, 52.37, 4.9, CET, listOf(Period(ISSUED + 110 * MIN, ISSUED + 125 * MIN, 0.9)), emptyList())
        val last = shifted.withRadar(radar()).soon.last()
        assertEquals(ISSUED + 120 * MIN, last.startMs)
        assertEquals(0.3, last.mm, 1e-9)
    }

    @Test
    fun timesAreToTheFiveMinutes() {
        // step 5 is 14:20 to 14:25
        val words = outlook(forecast().withRadar(radar(5 to 0.1, 6 to 0.3, 7 to 0.1)), NOW, imperial = false)
        assertEquals("Rain at 14:20", words.headline)
        assertEquals("For 15 minutes. Dry until then.", words.detail)
    }

    @Test
    fun aShortBreakDoesNotEndTheRain() {
        val rain = nowcast(forecast().withRadar(radar(5 to 0.1, 6 to 0.0, 7 to 0.0, 8 to 0.1, 14 to 0.1)), NOW)
        assertIs<Nowcast.Rain>(rain)
        assertEquals("14:20", formatTime(rain.startMs, CET))
        assertEquals("14:40", formatTime(assertNotNull(rain.endMs), CET))
    }

    @Test
    fun rainAtTheEndOfTheRadarIsNotReportedAsOver() {
        val wet = (20..24).map { it to 0.2 }.toTypedArray()
        assertNull(assertIs<Nowcast.Rain>(nowcast(forecast(quarterMm = 0.6).withRadar(radar(*wet)), NOW)).endMs)
    }

    @Test
    fun aSpellThatShiftsALittleIsNotAlertedTwice() {
        val told = AlertState(NOW + 20 * MIN, NOW + 30 * MIN)
        val shifted = Nowcast.Rain(NOW + 40 * MIN, NOW + 50 * MIN, Weather(Kind.Rain, Intensity.Light), raining = false)
        assertIs<AlertAction.Save>(decideRainAlert(shifted, NOW, told, Notice("", "")))
    }

    @Test
    fun onlyPlacesNearTheNetherlandsAskForRadar() {
        assertTrue(mayHaveRadar(52.37, 4.9))
        assertTrue(mayHaveRadar(50.85, 4.35))
        assertFalse(mayHaveRadar(51.51, -0.13))
        assertFalse(mayHaveRadar(1.29, 103.85))
    }

    @Test
    fun theKindOfWeatherComesFromOpenMeteo() {
        val snow = forecast(quarterMm = 0.3).let { f -> f.copy(soon = f.soon.map { it.copy(kind = Kind.Snow) }) }
        assertEquals(setOf(Kind.Snow), snow.withRadar(radar(5 to 0.1)).soon.map { it.kind }.toSet())
    }
}
