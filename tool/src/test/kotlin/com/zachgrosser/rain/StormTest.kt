package com.zachgrosser.rain

import java.time.LocalDateTime
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.serialization.json.Json

private const val MIN = 60_000L
private const val HOUR = 60 * MIN

// 2026-12-31 12:30 in Amsterdam
private val NOW = LocalDateTime.of(2026, 12, 31, 12, 30).toInstant(ZoneOffset.ofHours(1)).toEpochMilli()

private fun hour(h: Int) = NOW - 30 * MIN + (h - 12) * HOUR

class StormTest {
    private val json = Json { ignoreUnknownKeys = true }

    private fun line(
        lightning: Lightning? = null,
        hailMs: Long? = null,
        thunder: List<Int> = emptyList(),
        kind: Kind = Kind.Rain,
        warning: String? = null,
        imperial: Boolean = false,
    ) = stormLine(
        Forecast(
            NOW, 52.37, 4.9, 3600, emptyList(), listOf(Period(hour(15), hour(16), 2.0, 90, kind)),
            warnings = warning?.let { listOf(Warning("KNMI", 1, it, "", NOW, NOW, NOW + 5 * HOUR)) },
            maybeThunder = thunder.map(::hour), lightning = lightning, hailMs = hailMs,
        ),
        NOW,
        imperial,
    )

    @Test
    fun lightningSaysHowFarAndWhen() {
        assertEquals("Lightning nearby at 12:20. Better stay inside.", line(Lightning(4, NOW - 10 * MIN)))
        assertEquals("Lightning about 25 km away at 12:20.", line(Lightning(24, NOW - 10 * MIN)))
        assertEquals("Lightning about 15 miles away at 12:20.", line(Lightning(24, NOW - 10 * MIN), imperial = true))
        assertEquals("Lightning nearby at 12:20, maybe hail too. Better stay inside.", line(Lightning(4, NOW - 10 * MIN), NOW - 5 * MIN))
    }

    @Test
    fun aStormThatMovedOnIsNotMentioned() {
        assertNull(line(Lightning(4, NOW - 31 * MIN), NOW - 31 * MIN))
        assertEquals("Maybe hail nearby.", line(Lightning(4, NOW - 31 * MIN), NOW - 5 * MIN))
    }

    @Test
    fun thunderIsOnlyAMaybe() {
        assertEquals("Maybe thunder between 14:00 and 15:00.", line(thunder = listOf(15)))
        assertEquals("Maybe thunder between 14:00 and 17:00.", line(thunder = listOf(15, 17, 21)))
        assertEquals("Maybe thunder until 13:00.", line(thunder = listOf(13)))
        assertNull(line(thunder = listOf(12, 30)))
    }

    @Test
    fun thunderIsNotSaidTwice() {
        assertNull(line(thunder = listOf(15), kind = Kind.Thunder))
        assertNull(line(thunder = listOf(15), warning = "code yellow for thunderstorms"))
        assertEquals("Maybe thunder between 14:00 and 15:00.", line(thunder = listOf(15), warning = "code yellow for fog"))
    }

    @Test
    fun readsWhatTheServerSends() {
        val all = json.decodeFromString<WarningsResponse>("""{"lightning":{"km":4,"at":10},"hail":{"percent":26,"at":20},"warnings":[]}""")
        assertEquals(4 to 20L, all.lightning?.km to all.hail?.at)
        assertEquals(emptyList(), all.toWarnings())
        assertNull(json.decodeFromString<WarningsResponse>("""{"lightning":{"km":4,"at":10}}""").toWarnings())
    }

    @Test
    fun findsTheHoursWithThunder() {
        val body = """{"utc_offset_seconds":3600,"hourly":{"time":["2026-12-31T14:00","2026-12-31T15:00","2026-12-31T16:00"],"weather_code":[3,95,null]}}"""
        assertEquals(listOf(hour(15)), json.decodeFromString<OpenMeteoResponse>(body).thunderHours())
    }

    @Test
    fun onlyPlacesThatCanHaveItAreAsked() {
        assertEquals(listOf(true, true, true, false), listOf(52.37 to 4.9, 41.9 to 12.5, 40.7 to -74.0, -33.9 to 151.2).map { (a, o) -> mayHaveWarnings(a, o) })
        assertEquals(listOf(true, false, false), listOf(52.37 to 4.9, 41.9 to 12.5, 40.7 to -74.0).map { (a, o) -> mayHaveThunder(a, o) })
    }
}
