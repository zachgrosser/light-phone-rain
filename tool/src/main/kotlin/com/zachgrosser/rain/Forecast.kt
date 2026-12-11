package com.zachgrosser.rain

import java.time.LocalDateTime
import java.time.ZoneOffset
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

// Rain expected between startMs and endMs. chance is null when the source gives no probability.
@Serializable
data class Period(val startMs: Long, val endMs: Long, val mm: Double, val chance: Int? = null)

@Serializable
data class Forecast(
    val fetchedAtMs: Long,
    val latitude: Double,
    val longitude: Double,
    // the forecast location's offset from UTC, for showing times
    val utcOffsetSeconds: Int,
    val quarterHours: List<Period>,
    val hours: List<Period>,
)

@Serializable
internal data class OpenMeteoResponse(
    @SerialName("utc_offset_seconds") val utcOffsetSeconds: Int = 0,
    @SerialName("minutely_15") val minutely15: OpenMeteoSeries? = null,
    val hourly: OpenMeteoSeries? = null,
)

@Serializable
internal data class OpenMeteoSeries(
    val time: List<String> = emptyList(),
    val precipitation: List<Double?> = emptyList(),
    @SerialName("precipitation_probability") val precipitationProbability: List<Int?> = emptyList(),
)

// Open-Meteo stamps each value with the end of the period it covers.
internal fun OpenMeteoResponse.toForecast(latitude: Double, longitude: Double, fetchedAtMs: Long): Forecast {
    val offset = ZoneOffset.ofTotalSeconds(utcOffsetSeconds)
    fun OpenMeteoSeries?.periods(minutes: Long): List<Period> {
        val series = this ?: return emptyList()
        return series.time.mapIndexedNotNull { i, time ->
            val mm = series.precipitation.getOrNull(i) ?: return@mapIndexedNotNull null
            val end = LocalDateTime.parse(time).toInstant(offset).toEpochMilli()
            Period(end - minutes * 60_000, end, mm, series.precipitationProbability.getOrNull(i))
        }
    }
    return Forecast(
        fetchedAtMs = fetchedAtMs,
        latitude = latitude,
        longitude = longitude,
        utcOffsetSeconds = utcOffsetSeconds,
        quarterHours = minutely15.periods(15),
        hours = hourly.periods(60),
    )
}
