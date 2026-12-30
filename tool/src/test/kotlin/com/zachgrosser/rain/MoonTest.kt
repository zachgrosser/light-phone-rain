package com.zachgrosser.rain

import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Test

class MoonTest {
    private fun phase(time: String) = moonPhase(Instant.parse(time).toEpochMilli())

    @Test
    fun matchesEclipses() {
        // an eclipse of the moon is at full moon, one of the sun at new moon
        assertEquals(0.5f, phase("2025-09-07T18:09:00Z"), 0.005f)
        assertEquals(0.5f, phase("2026-03-03T11:38:00Z"), 0.005f)
        listOf("1999-08-11T11:08:00Z", "2024-04-08T18:21:00Z", "2026-08-12T17:37:00Z").forEach {
            assertEquals(it, 0f, (phase(it) + 0.5f) % 1 - 0.5f, 0.005f)
        }
    }

    @Test
    fun growsAfterNewMoon() {
        assertEquals(0.25f, phase("2026-08-20T02:46:00Z"), 0.01f)
    }
}
