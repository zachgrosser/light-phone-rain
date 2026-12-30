package com.zachgrosser.rain

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json

private const val MIN = 60_000L
private const val CET = 3600
private val NOTICE = Notice("Light rain at 14:30", "For half an hour. Dry until then.")

// 2026-12-11 14:00 in Amsterdam
private val NOW = LocalDateTime.of(2026, 12, 11, 14, 0).toInstant(ZoneOffset.ofHours(1)).toEpochMilli()

private fun quarters(vararg mm: Double) = mm.mapIndexed { i, v ->
    Period(NOW + i * 15 * MIN, NOW + (i + 1) * 15 * MIN, v)
}

private fun forecast(quarters: List<Period> = emptyList(), hours: List<Period> = emptyList()) =
    Forecast(NOW, 52.37, 4.9, CET, quarters, hours)

class RainTest {
    @Test
    fun daylightIsForTheStartOfTheHour() {
        val hourly = OpenMeteoSeries(
            time = listOf("2026-12-11T08:00", "2026-12-11T09:00", "2026-12-11T10:00"),
            precipitation = listOf(0.0, 0.0, 0.0),
            isDay = listOf(0, 0, 1),
        )
        val response = OpenMeteoResponse(hourly = hourly)
        assertEquals(listOf(false, false), response.toForecast(52.37, 4.9, 0).hours.drop(1).map { it.daylight })
        val later = response.copy(hourly = hourly.copy(isDay = listOf(0, 1, 1)))
        assertEquals(listOf(false, true), later.toForecast(52.37, 4.9, 0).hours.drop(1).map { it.daylight })
    }

    @Test
    fun parsesOpenMeteoPeriodsEndingAtTheirTimestamp() {
        val body = """
            {"utc_offset_seconds":3600,
             "minutely_15":{"time":["2026-12-11T14:15"],"precipitation":[0.3]},
             "hourly":{"time":["2026-12-11T15:00"],"precipitation":[1.0],"precipitation_probability":[70]}}
        """
        val parsed = Json { ignoreUnknownKeys = true }.decodeFromString<OpenMeteoResponse>(body)
            .toForecast(52.37, 4.9, NOW)
        assertEquals(Period(NOW, NOW + 15 * MIN, 0.3, null), parsed.soon.single())
        assertEquals(Period(NOW, NOW + 60 * MIN, 1.0, 70), parsed.hours.single())
    }

    @Test
    fun dryWhenEverySlotIsBelowTheThreshold() {
        assertEquals(Nowcast.Dry, nowcast(forecast(quarters(0.0, 0.05, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0)), NOW))
    }

    @Test
    fun rainLaterHasStartAndEnd() {
        val rain = nowcast(forecast(quarters(0.0, 0.2, 0.3, 0.0, 0.0, 0.0, 0.0, 0.0)), NOW)
        assertIs<Nowcast.Rain>(rain)
        assertEquals(NOW + 15 * MIN, rain.startMs)
        assertEquals(NOW + 45 * MIN, rain.endMs)
        assertFalse(rain.raining)
        assertEquals(Intensity.Light, rain.weather.intensity)
    }

    @Test
    fun rainNowThatOutlastsTheWindowHasNoEnd() {
        val rain = nowcast(forecast(quarters(1.0, 1.0, 1.0, 1.0, 1.0, 1.0, 1.0, 1.0, 1.0)), NOW + 5 * MIN)
        assertIs<Nowcast.Rain>(rain)
        assertTrue(rain.raining)
        assertNull(rain.endMs)
        assertEquals(Intensity.Moderate, rain.weather.intensity)
    }

    @Test
    fun rainThatRunsToTheLastSlotStillEndsIfTheForecastStopsEarly() {
        val rain = nowcast(forecast(quarters(0.0, 0.0, 0.5)), NOW)
        assertIs<Nowcast.Rain>(rain)
        assertEquals(NOW + 45 * MIN, rain.endMs)
    }

    @Test
    fun alertGoesOutOncePerSpell() {
        val rain = Nowcast.Rain(NOW + 30 * MIN, NOW + 60 * MIN, Weather(Kind.Rain, Intensity.Light), raining = false)
        val first = decideRainAlert(rain, NOW, AlertState(), NOTICE)
        assertIs<AlertAction.Post>(first)
        assertEquals(NOTICE, first.notice)

        val later = rain.copy(startMs = NOW + 15 * MIN, endMs = NOW + 75 * MIN, raining = true)
        assertEquals(
            AlertAction.Save(AlertState(NOW + 30 * MIN, NOW + 75 * MIN)),
            decideRainAlert(later, NOW + 15 * MIN, first.state, NOTICE),
        )
    }

    @Test
    fun noAlertWhenRainIsMoreThanAnHourAway() {
        val far = Nowcast.Rain(NOW + 90 * MIN, null, Weather(Kind.Rain, Intensity.Heavy), raining = false)
        assertEquals(AlertAction.None, decideRainAlert(far, NOW, AlertState(), NOTICE))
    }

    @Test
    fun alertClearsWhenTheRainIsOver() {
        val told = AlertState(NOW - 60 * MIN, NOW - 15 * MIN)
        assertEquals(AlertAction.Clear, decideRainAlert(Nowcast.Dry, NOW, told, NOTICE))
        assertEquals(AlertAction.None, decideRainAlert(Nowcast.Dry, NOW, AlertState(), NOTICE))
    }

    @Test
    fun aNewSpellAfterTheLastOneEndedIsAlertedAgain() {
        val told = AlertState(NOW - 60 * MIN, NOW - 15 * MIN)
        val again = Nowcast.Rain(NOW + 20 * MIN, NOW + 40 * MIN, Weather(Kind.Rain, Intensity.Light), raining = false)
        assertIs<AlertAction.Post>(decideRainAlert(again, NOW, told, NOTICE))
    }

    @Test
    fun morningForecastOncePerDayWithinThreeHours() {
        val day = LocalDate.of(2026, 12, 11)
        val at = LocalTime.of(7, 30)
        assertFalse(morningDue(day.atTime(7, 29), at, null))
        assertTrue(morningDue(day.atTime(7, 45), at, null))
        assertFalse(morningDue(day.atTime(7, 45), at, day))
        assertTrue(morningDue(day.atTime(10, 29), at, day.minusDays(1)))
        assertFalse(morningDue(day.atTime(10, 30), at, null))
        assertFalse(morningDue(day.atTime(8, 0), null, null))
    }

    @Test
    fun coordinatesAreRoundedToAboutAKilometre() {
        assertEquals(52.37, OpenMeteo.round(52.3676))
        assertEquals(4.9, OpenMeteo.round(4.9041))
    }
}
