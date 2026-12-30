package com.zachgrosser.rain

import org.junit.Assert.assertEquals
import org.junit.Test

class StreetTest {
    @Test
    fun oldDutchCitiesHaveCanalHouses() {
        assertEquals(Street.Canal, Street.at(52.37, 4.9))
        assertEquals(Street.Canal, Street.at(52.16, 4.49))
    }

    @Test
    fun bigCitiesHaveTowers() {
        listOf(51.92 to 4.48, 40.71 to -74.01, 35.68 to 139.69, -33.87 to 151.21, 53.48 to -2.24)
            .forEach { (lat, lon) -> assertEquals("$lat $lon", Street.City, Street.at(lat, lon)) }
    }

    @Test
    fun anywhereElseIsATown() {
        listOf(52.74 to 6.08, 47.56 to 13.65, 50.21 to -5.48, 64.15 to -21.94, 0.0 to 180.0)
            .forEach { (lat, lon) -> assertEquals("$lat $lon", Street.Town, Street.at(lat, lon)) }
    }

    @Test
    fun aFingerTurnsTheClock() {
        // from the 12 to the 3, and back
        assertEquals(3f, turnedHours(100f, 0f, 0f, -100f, 100f), 0.001f)
        assertEquals(-3f, turnedHours(0f, -100f, 100f, 0f, 100f), 0.001f)
        assertEquals(0f, turnedHours(0f, 0f, 5f, 0f, 100f), 0.001f)
    }

    @Test
    fun saysHowFarAhead() {
        assertEquals("5 min", howFar(5 * 60_000L))
        assertEquals("2 h", howFar(120 * 60_000L))
        assertEquals("3 h 20 min", howFar(200 * 60_000L))
    }
}
