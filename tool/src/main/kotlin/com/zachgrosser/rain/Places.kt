package com.zachgrosser.rain

import kotlinx.serialization.Serializable

@Serializable
data class Place(val name: String, val region: String, val latitude: Double, val longitude: Double) {
    val fullName: String get() = if (region.isEmpty()) name else "$name, $region"

    fun isSameSpotAs(other: Place): Boolean = latitude == other.latitude && longitude == other.longitude
}

fun List<Place>.plusPlace(place: Place): List<Place> = if (any { it.isSameSpotAs(place) }) this else this + place

fun List<Place>.minusPlace(place: Place): List<Place> = filterNot { it.isSameSpotAs(place) }

@Serializable
internal data class GeocodingResponse(val results: List<GeocodingResult> = emptyList())

@Serializable
internal data class GeocodingResult(
    val name: String,
    val latitude: Double,
    val longitude: Double,
    val admin1: String? = null,
    val country: String? = null,
)

internal fun GeocodingResponse.toPlaces(): List<Place> = results.map {
    Place(
        name = it.name,
        region = listOfNotNull(it.admin1.takeIf { part -> part != it.name }, it.country).joinToString(", "),
        latitude = OpenMeteo.round(it.latitude),
        longitude = OpenMeteo.round(it.longitude),
    )
}.distinctBy { it.latitude to it.longitude }
