package com.zachgrosser.rain

import java.time.LocalDateTime
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.serialization.json.Json

private const val HOUR = 3_600_000L

// 2026-12-11 14:00 in Amsterdam
private val NOW = LocalDateTime.of(2026, 12, 11, 14, 0).toInstant(ZoneOffset.ofHours(1)).toEpochMilli()

private fun warning(title: String, level: Int = 1, from: Long = -1, until: Long? = 5) =
    Warning("KNMI", level, title, "Stay inside.", NOW, NOW + from * HOUR, until?.let { NOW + it * HOUR })

private fun forecast(warnings: List<Warning>? = null, gusts: List<Pair<Int, Double>> = emptyList()) =
    Forecast(NOW, 52.37, 4.9, 3600, emptyList(), emptyList(), gusts = gusts.map { (h, kmh) -> Gust(NOW + h * HOUR, kmh) }, warnings = warnings)

class WarningsTest {
    @Test
    fun readsWhatTheServerSends() {
        val body = """{"warnings":[{"by":"KNMI","level":1,"title":"code yellow for wind","text":"Gusts.","issued":10,"start":20,"end":null,"new":1}]}"""
        val read = Json { ignoreUnknownKeys = true }.decodeFromString<WarningsResponse>(body).toWarnings()
        assertEquals(listOf(Warning("KNMI", 1, "code yellow for wind", "Gusts.", 10_000, 20_000, null)), read)
    }

    @Test
    fun aWarningSaysWhoFromAndWhen() {
        assertEquals("KNMI: code yellow for wind until 19:00", warningLine(forecast(listOf(warning("code yellow for wind"))), NOW))
        assertEquals("KNMI: code yellow for fog from tomorrow 02:00", warningLine(forecast(listOf(warning("code yellow for fog", from = 12, until = 20))), NOW))
        assertEquals("KNMI: code yellow for rain", warningLine(forecast(listOf(warning("code yellow for rain", until = null))), NOW))
    }

    @Test
    fun theWorstComesFirst() {
        val both = listOf(warning("code yellow for fog"), warning("code red for wind", level = 3, from = 2))
        assertEquals("KNMI: code red for wind from 16:00, and 1 more", warningLine(forecast(both), NOW))
    }

    @Test
    fun whatIsOverOrFarAwayIsNotMentioned() {
        assertNull(warningLine(forecast(null), NOW))
        assertNull(warningLine(forecast(listOf(warning("code yellow for wind", from = -5, until = -1))), NOW))
        assertNull(warningLine(forecast(listOf(warning("code yellow for wind", from = 30, until = 40))), NOW))
    }

    @Test
    fun onlyExtremeWindIsMentioned() {
        assertNull(windLine(forecast(gusts = listOf(3 to 70.0)), NOW, false))
        val storm = forecast(gusts = listOf(1 to 60.0, 3 to 83.0, 30 to 130.0))
        assertEquals("Gusts up to 85 km/h around 17:00. Too windy for an umbrella.", windLine(storm, NOW, false))
        assertEquals("Gusts up to 50 mph around 17:00. Too windy for an umbrella.", windLine(storm, NOW, true))
        assertEquals("Gusts up to 110 km/h around 16:00. Better stay inside.", windLine(forecast(gusts = listOf(2 to 111.0)), NOW, false))
    }

    @Test
    fun windIsNotSaidTwice() {
        val gusts = listOf(3 to 83.0)
        assertNull(windLine(forecast(listOf(warning("High Wind Warning")), gusts), NOW, false))
        assertNull(windLine(forecast(listOf(warning("winter storm warning")), gusts), NOW, false))
        assertEquals(true, windLine(forecast(listOf(warning("code yellow for fog")), gusts), NOW, false) != null)
        assertEquals(true, windLine(forecast(listOf(warning("code yellow for thunderstorms")), gusts), NOW, false) != null)
    }
}
