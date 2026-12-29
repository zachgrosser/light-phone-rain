package com.zachgrosser.rain

import java.time.LocalDateTime
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlinx.serialization.json.Json

private const val HOUR = 3_600_000L
private const val CET = 3600

// 2026-12-28 00:00 in Amsterdam
private val START = LocalDateTime.of(2026, 12, 28, 0, 0).toInstant(ZoneOffset.ofHours(1)).toEpochMilli()
private val NOW = START + 34 * HOUR

private fun hoursOf(count: Int, wet: Map<Int, Double>) =
    List(count) { Period(START + it * HOUR, START + (it + 1) * HOUR, wet[it] ?: 0.0) }

private fun forecast(wet: Map<Int, Double>, count: Int = 48, celsius: (Int) -> Double = { 10.0 }) = Forecast(
    NOW, 52.37, 4.9, CET, emptyList(), hoursOf(count, wet), List(count) { Reading(START + it * HOUR, celsius(it)) },
)

class YesterdayTest {
    private fun day(wet: Map<Int, Double>) = assertNotNull(yesterday(forecast(wet), NOW)).day

    @Test
    fun oneSpellShowsWhenItRained() {
        val day = day(mapOf(1 to 0.4, 2 to 0.8, 3 to 0.2))
        assertEquals(Summary("Rain 01:00–04:00", "1.4 mm over 3 hours"), day.rainSummary(CET, imperial = false))
        assertEquals(Summary("Rain 01:00–04:00", "0.06 in over 3 hours"), day.rainSummary(CET, imperial = true))
    }

    @Test
    fun severalSpellsAreOnAndOff() {
        val day = day(mapOf(2 to 1.0, 9 to 1.0, 23 to 1.0))
        assertEquals(3, day.spells.size)
        assertEquals("On and off 02:00–00:00", day.rainSummary(CET, imperial = false).headline)
    }

    @Test
    fun dryAndNearlyDryDays() {
        assertEquals(Summary("Dry", null), day(emptyMap()).rainSummary(CET, imperial = false))
        assertEquals("Barely any rain", day((0..5).associateWith { 0.1 }).rainSummary(CET, imperial = false).headline)
        assertEquals("Rain all day", day((0..23).associateWith { 1.0 }).rainSummary(CET, imperial = false).headline)
    }

    @Test
    fun todaysRainIsNotCountedAsYesterdays() {
        assertEquals("Dry", day(mapOf(24 to 5.0)).rainSummary(CET, imperial = false).headline)
    }

    @Test
    fun missingHoursMeanNoSummary() {
        assertNull(yesterday(forecast(emptyMap(), count = 20), NOW))
        val withoutToday = assertNotNull(yesterday(forecast(emptyMap(), count = 24), NOW))
        assertNull(withoutToday.comparison(imperial = false))
    }

    @Test
    fun comparesTodayWithYesterday() {
        fun compare(wet: Map<Int, Double>, todayC: Double, imperial: Boolean = false) =
            yesterday(forecast(wet) { if (it < 24) 10.0 else todayC }, NOW)?.comparison(imperial)
        assertEquals("About the same temperature", compare(emptyMap(), 11.0))
        assertEquals("3° warmer, with less rain", compare(mapOf(2 to 4.0), 13.0))
        assertEquals("5° colder, with more rain", compare(mapOf(30 to 4.0), 5.0))
        assertEquals("9° colder, with about as much rain", compare(mapOf(2 to 4.0, 30 to 4.2), 5.0, imperial = true))
    }

    @Test
    fun temperatureRangeInBothUnits() {
        val day = Day(emptyList(), -0.4, 10.9)
        assertEquals("0° to 11°", day.temperatureRange(imperial = false))
        assertEquals("31° to 52°", day.temperatureRange(imperial = true))
    }

    @Test
    fun temperaturesAreReadAtTheirTimestamp() {
        val body = """
            {"utc_offset_seconds":3600,
             "hourly":{"time":["2026-12-28T00:00","2026-12-28T01:00"],"precipitation":[0.0,0.0],
             "temperature_2m":[null,9.5]}}
        """
        val parsed = Json { ignoreUnknownKeys = true }.decodeFromString<OpenMeteoResponse>(body).toForecast(52.37, 4.9, NOW)
        assertEquals(listOf(Reading(START + HOUR, 9.5)), parsed.temperatures)
    }

    @Test
    fun aForecastSavedByAnOlderVersionStillOpens() {
        val old = """{"fetchedAtMs":1,"latitude":52.37,"longitude":4.9,"utcOffsetSeconds":3600,"quarterHours":[],"hours":[]}"""
        assertNull(yesterday(Json.decodeFromString<Forecast>(old), NOW))
    }
}
