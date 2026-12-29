package com.zachgrosser.rain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.serialization.json.Json

class PlacesTest {
    private val utrecht = Place("Utrecht", "The Netherlands", 52.09, 5.12)

    @Test
    fun readsSearchResults() {
        val body = """{"results":[
            {"name":"Utrecht","latitude":52.09083,"longitude":5.12222,"admin1":"Utrecht","country":"The Netherlands"},
            {"name":"Utrecht","latitude":-27.65862,"longitude":30.32166,"admin1":"KwaZulu-Natal","country":"South Africa"}]}"""
        val places = Json { ignoreUnknownKeys = true }.decodeFromString<GeocodingResponse>(body).toPlaces()
        assertEquals(utrecht, places[0])
        assertEquals("Utrecht, KwaZulu-Natal, South Africa", places[1].fullName)
    }

    @Test
    fun noResultsFieldMeansNothingFound() {
        assertEquals(emptyList(), Json { ignoreUnknownKeys = true }.decodeFromString<GeocodingResponse>("""{"x":1}""").toPlaces())
    }

    @Test
    fun aPlaceIsOnlySavedOnce() {
        val saved = emptyList<Place>().plusPlace(utrecht).plusPlace(utrecht.copy(name = "Utrecht again"))
        assertEquals(listOf(utrecht), saved)
        assertEquals(emptyList(), saved.minusPlace(utrecht))
    }
}
