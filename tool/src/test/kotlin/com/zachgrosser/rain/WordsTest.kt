package com.zachgrosser.rain

import java.time.LocalDateTime
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private const val MIN = 60_000L
private const val HOUR = 60 * MIN
private const val CET = 3600

// 2026-12-29 00:00 in Amsterdam, a Tuesday. Hour 24 is the start of "today".
private val START = LocalDateTime.of(2026, 12, 29, 0, 0).toInstant(ZoneOffset.ofHours(1)).toEpochMilli()

// What Open-Meteo said for Amsterdam on 2026-12-30, from 00:00.
private val WET_MORNING = listOf(0.2, 0.1, 0.0, 0.2, 1.1, 2.4, 0.5, 3.9, 4.3, 0.6, 0.0, 0.1, 0.1, 0.0, 0.0, 0.0, 0.0, 0.1, 0.1, 0.1, 0.0, 0.0, 0.0, 0.0)

private fun at(hour: Int, minute: Int = 0) = START + (24 + hour) * HOUR + minute * MIN

class WordsTest {
    private fun forecast(
        nowMs: Long,
        yesterday: Map<Int, Double> = emptyMap(),
        today: Map<Int, Double> = emptyMap(),
        chance: Int = 90,
        celsius: (Int) -> Double = { 10.0 },
    ): Forecast {
        val mm = yesterday + today.mapKeys { it.key + 24 }
        val hours = List(72) { Period(START + it * HOUR, START + (it + 1) * HOUR, mm[it] ?: 0.0, if (it < 24) 0 else chance) }
        val first = nowMs / (15 * MIN) * (15 * MIN)
        val soon = List(10) { i ->
            val start = first + i * 15 * MIN
            Period(start, start + 15 * MIN, hours.first { start < it.endMs }.mm / 4)
        }
        return Forecast(nowMs, 52.37, 4.9, CET, soon, hours, List(72) { Reading(START + it * HOUR, celsius(it)) })
    }

    private fun words(now: Long, today: Map<Int, Double> = emptyMap(), chance: Int = 90) =
        outlook(forecast(now, today = today, chance = chance), now, imperial = false).let { it.headline to it.detail }

    @Test
    fun aWetMorningSaysWhenItEnds() {
        val rain = WET_MORNING.withIndex().associate { it.index to it.value }
        assertEquals("Rain until 10:00" to "Then mostly dry, up to 10°", words(at(7), rain))
        assertEquals("Dry until 04:00" to "Then rain until 10:00, up to 10°", words(at(0, 12), rain))
    }

    @Test
    fun rainSoonComesFirst() {
        assertEquals("Light rain at 15:00" to "For an hour. Dry until then.", words(at(14, 20), mapOf(15 to 1.0)))
        assertEquals(
            "Light rain at 15:00" to "Dry first, then wet until about 19:00",
            words(at(14, 20), (15..18).associateWith { 1.0 }),
        )
    }

    @Test
    fun rainNowThatStopsSoon() {
        assertEquals("Heavy rain until 15:00" to "Then dry until 18:00", words(at(14, 20), mapOf(14 to 9.0, 18 to 1.0)))
        assertEquals("Light rain until 15:00" to "Then dry, up to 10°", words(at(14, 20), mapOf(14 to 1.0), chance = 0))
        assertEquals("Rain all day", words(at(8), (0..23).associateWith { 3.0 }).first)
    }

    @Test
    fun dryDays() {
        assertEquals("Dry all day" to "No umbrella needed, up to 10°", words(at(8), chance = 10))
        assertEquals("Dry for the rest of the day", words(at(13), chance = 10).first)
        assertEquals("Dry tonight" to "No umbrella needed", words(at(20), chance = 10))
        assertEquals("Mostly dry today" to "Maybe a few drops, up to 10°", words(at(8), chance = 60))
        assertFalse(outlook(forecast(at(8), chance = 10), at(8), false).rainPossible)
        assertTrue(outlook(forecast(at(8), chance = 60), at(8), false).rainPossible)
    }

    @Test
    fun anUnlikelyShowerIsNotAnnounced() {
        assertEquals("Dry all day", words(at(8), mapOf(16 to 0.6), chance = 20).first)
    }

    @Test
    fun eveningsLookAtTheNight() {
        assertEquals("Dry until 02:00" to "Then light rain until 04:00", words(at(21), mapOf(26 to 1.0, 27 to 1.0)))
        assertEquals("Dry until midnight", words(at(21), mapOf(24 to 1.0)).first)
    }

    @Test
    fun looksBackSixHoursAndToYesterday() {
        val now = at(14)
        val forecast = forecast(now, mapOf(15 to 0.0), mapOf(8 to 3.0, 20 to 4.0)) { if (it < 24) 13.0 else if (it < 36) 9.0 else 10.0 }
        assertEquals(
            "6 hours ago it was 1° colder and rainier. Yesterday was 3° warmer and drier than later today.",
            lookBack(forecast, now, imperial = false),
        )
    }

    @Test
    fun theMorningOnlyComparesWithYesterday() {
        val now = at(8)
        val colder = forecast(now, today = mapOf(12 to 5.0)) { if (it < 24) 8.0 else 10.0 }
        assertEquals("Yesterday was 2° colder and drier than today.", lookBack(colder, now, imperial = false))
        assertEquals("Yesterday was 4° colder and drier than today.", lookBack(colder, now, imperial = true))
        assertEquals("Yesterday was much the same as today.", lookBack(forecast(now), now, imperial = false))
        val wet = forecast(now, mapOf(3 to 5.0))
        assertEquals("Yesterday was about as warm as today, but rainier.", lookBack(wet, now, imperial = false))
        val asDry = forecast(now) { if (it < 24) 8.0 else 10.0 }
        assertEquals("Yesterday was 2° colder than today, and just as dry.", lookBack(asDry, now, imperial = false))
    }

    @Test
    fun theChartHasNoGapsOrOverlaps() {
        val now = at(14, 20)
        val timeline = forecast(now, today = mapOf(17 to 2.0)).timeline(now, now + 24 * HOUR)
        assertEquals(now, timeline.first().startMs)
        assertEquals(now + 24 * HOUR, timeline.last().endMs)
        timeline.zipWithNext { a, b -> assertEquals(a.endMs, b.startMs) }
        assertEquals(2.0, timeline.sumOf { it.mm }, 1e-9)
    }

    @Test
    fun theChartSaysWhatIsOnScreen() {
        val now = at(14)
        val forecast = forecast(now, today = mapOf(17 to 2.0, 22 to 1.0))
        val timeline = forecast.timeline(now, now + 24 * HOUR)
        fun headline(from: Int, to: Int) = chartSummary(forecast, timeline, at(from), at(to), false).headline
        assertEquals("Light rain 17:00 to 18:00", headline(14, 20))
        assertEquals("Dry", headline(18, 22))
        assertEquals("On and off 17:00 to 23:00", headline(16, 24))
        assertEquals("Light rain until 23:00", headline(22, 28))
        assertEquals("Light rain from 17:00", headline(12, 18))
        assertEquals("10°, 90% chance of rain", chartSummary(forecast, timeline, at(14), at(20), false).detail)
    }

    private fun Forecast.with(kind: Kind) =
        copy(soon = soon.map { it.copy(kind = kind) }, hours = hours.map { it.copy(kind = kind) })

    @Test
    fun theNotificationSaysWhatToDo() {
        val now = at(9)
        fun line(told: Told, mm: Double, kind: Kind = Kind.Rain, gust: Double = 20.0, nowMs: Long = now) =
            toldLine(told, forecast(nowMs, today = mapOf(15 to mm, 21 to mm)).with(kind).copy(gusts = listOf(Gust(at(15), gust))), nowMs)
        assertEquals("Morning forecast: might need an umbrella today", line(Told.Morning, 1.0))
        assertEquals("Morning forecast: take an umbrella today", line(Told.Morning, 4.0))
        assertEquals("Morning forecast: wrap up warm today", line(Told.Morning, 1.0, Kind.Snow))
        assertEquals("Morning forecast: careful, it may be icy today", line(Told.Morning, 1.0, Kind.FreezingRain))
        assertEquals("Morning forecast: there may be thunder today", line(Told.Morning, 1.0, Kind.Thunder))
        assertEquals("Morning forecast: you might want a raincoat today", line(Told.Morning, 4.0, gust = 80.0))
        assertEquals("Morning forecast: might need an umbrella", line(Told.Morning, 1.0, nowMs = at(19)))
        assertEquals("A little heads-up: might need an umbrella", line(Told.Rain, 1.0))
        assertEquals("Morning forecast", toldLine(Told.Morning, forecast(at(9), chance = 0), at(9)))
    }

    @Test
    fun namesWhatFalls() {
        val now = at(14, 20)
        fun headline(kind: Kind, mm: Double) =
            outlook(forecast(now, today = mapOf(15 to mm)).with(kind), now, imperial = false).headline
        assertEquals("Light snow at 15:00", headline(Kind.Snow, 0.3))
        assertEquals("Heavy snow at 15:00", headline(Kind.Snow, 4.0))
        assertEquals("Freezing rain at 15:00", headline(Kind.FreezingRain, 0.5))
        assertEquals("Thunderstorm at 15:00", headline(Kind.Thunder, 0.5))
        assertEquals("Mostly dry today", headline(Kind.Rain, 0.3))
        val later = forecast(now, today = mapOf(18 to 5.0)).with(Kind.Thunder)
        assertEquals("Then a thunderstorm until 19:00, up to 10°", outlook(later, now, imperial = false).detail)
    }

    @Test
    fun snowierAndFlakes() {
        val now = at(8)
        val snowy = forecast(now, mapOf(3 to 5.0)).with(Kind.Snow)
        assertEquals("Yesterday was about as warm as today, but snowier.", lookBack(snowy, now, imperial = false))
        assertEquals("Maybe a few flakes, up to 10°", outlook(forecast(now).with(Kind.Snow), now, false).detail)
    }

    @Test
    fun weatherCodes() {
        assertEquals(listOf(Kind.Rain, Kind.Rain, Kind.FreezingRain, Kind.Snow, Kind.Thunder), listOf(null, 61, 66, 85, 95).map(::kindOf))
    }

    @Test
    fun unlikelyRainAfterwardsIsMentioned() {
        val now = at(8)
        val base = forecast(now, today = mapOf(8 to 1.0, 14 to 1.0))
        val forecast = base.copy(hours = base.hours.map { if (it.startMs > now) it.copy(chance = 20) else it })
        assertEquals("Then maybe a little more, up to 10°", outlook(forecast, now, imperial = false).detail)
        assertEquals("Dry", chartSummary(forecast, forecast.timeline(now, at(24)), at(12), at(18), false).headline)
    }

    @Test
    fun whatToDoOnTheWalk() {
        val now = at(8)
        val forecast = forecast(now, today = mapOf(10 to 1.0, 11 to 9.0, 15 to 0.2))
        val steps = Track(forecast, now, imperial = false).steps
        fun words(hour: Int) = walkWords(forecast, steps, at(hour)).let { it.headline to it.detail }
        assertEquals("No umbrella needed" to "Heavy rain at 10:00", words(8))
        assertEquals("Umbrella up" to "Heavy rain until 12:00", words(10))
        assertEquals("Umbrella up, big puddles" to "Heavy rain until 12:00", words(11))
        assertEquals("Just a few drops" to "It stays dry", words(15))
        val storm = forecast.with(Kind.Thunder)
        assertEquals("Hold on to your umbrella", walkWords(storm, Track(storm, now, false).steps, at(11)).headline)
    }

    @Test
    fun onAndOffSaysHowMuch() {
        val now = at(8)
        val forecast = forecast(now, today = mapOf(9 to 1.0, 12 to 1.0))
        val summary = chartSummary(forecast, Track(forecast, now, false).steps, now, at(14), imperial = false)
        assertEquals("On and off 09:00 to 13:00", summary.headline)
        assertTrue(summary.detail.orEmpty().endsWith("chance of light rain"), summary.detail)
    }
}
