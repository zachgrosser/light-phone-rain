package com.zachgrosser.rain

import java.time.LocalDateTime
import java.time.ZoneOffset
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

// Rain expected between startMs and endMs. chance is null when the source gives no probability.
@Serializable
data class Period(
    val startMs: Long,
    val endMs: Long,
    val mm: Double,
    val chance: Int? = null,
    val kind: Kind = Kind.Rain,
    val daylight: Boolean = true,
)

enum class Kind { Rain, Snow, FreezingRain, Thunder }

// WMO weather codes, as Open-Meteo uses them
internal fun kindOf(weatherCode: Int?): Kind = when (weatherCode) {
    56, 57, 66, 67 -> Kind.FreezingRain
    71, 73, 75, 77, 85, 86 -> Kind.Snow
    95, 96, 99 -> Kind.Thunder
    else -> Kind.Rain
}

@Serializable
data class Reading(val atMs: Long, val celsius: Double)

// The strongest gust in the hour before atMs.
@Serializable
data class Gust(val atMs: Long, val kmh: Double)

@Serializable
data class Forecast(
    val fetchedAtMs: Long,
    val latitude: Double,
    val longitude: Double,
    // the forecast location's offset from UTC, for showing times
    val utcOffsetSeconds: Int,
    // the next couple of hours, in steps of 5 minutes (radar) or 15
    val soon: List<Period>,
    // from the start of yesterday to the end of the day after tomorrow
    val hours: List<Period>,
    val temperatures: List<Reading> = emptyList(),
    val fromRadar: Boolean = false,
    val gusts: List<Gust> = emptyList(),
    // null when they couldn't be looked up
    val warnings: List<Warning>? = null,
    // hours when DWD's model has thunder; the end of each one
    val maybeThunder: List<Long> = emptyList(),
    val lightning: Lightning? = null,
    // when the radar saw hail nearby
    val hailMs: Long? = null,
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
    @SerialName("weather_code") val weatherCode: List<Int?> = emptyList(),
    @SerialName("is_day") val isDay: List<Int?> = emptyList(),
    @SerialName("temperature_2m") val temperature: List<Double?> = emptyList(),
    @SerialName("wind_gusts_10m") val gusts: List<Double?> = emptyList(),
)

// Open-Meteo stamps rain with the end of the period it covers. Temperatures and daylight are for the exact time.
internal fun OpenMeteoResponse.thunderHours(): List<Long> = hourly?.let { series ->
    series.time.zip(series.weatherCode)
        .filter { (_, code) -> kindOf(code) == Kind.Thunder }
        .map { (time, _) -> LocalDateTime.parse(time).toInstant(ZoneOffset.ofTotalSeconds(utcOffsetSeconds)).toEpochMilli() }
}.orEmpty()

internal fun OpenMeteoResponse.toForecast(latitude: Double, longitude: Double, fetchedAtMs: Long): Forecast {
    val offset = ZoneOffset.ofTotalSeconds(utcOffsetSeconds)
    fun toMs(time: String) = LocalDateTime.parse(time).toInstant(offset).toEpochMilli()
    fun OpenMeteoSeries?.periods(minutes: Long): List<Period> {
        val series = this ?: return emptyList()
        return series.time.mapIndexedNotNull { i, time ->
            val mm = series.precipitation.getOrNull(i) ?: return@mapIndexedNotNull null
            val end = toMs(time)
            Period(
                startMs = end - minutes * 60_000,
                endMs = end,
                mm = mm,
                chance = series.precipitationProbability.getOrNull(i),
                kind = kindOf(series.weatherCode.getOrNull(i)),
                daylight = series.isDay.getOrNull(i - 1) != 0,
            )
        }
    }
    return Forecast(
        fetchedAtMs = fetchedAtMs,
        latitude = latitude,
        longitude = longitude,
        utcOffsetSeconds = utcOffsetSeconds,
        soon = minutely15.periods(15),
        hours = hourly.periods(60),
        temperatures = hourly?.let { series ->
            series.time.zip(series.temperature) { time, celsius -> celsius?.let { Reading(toMs(time), it) } }
        }.orEmpty().filterNotNull(),
        gusts = hourly?.let { series ->
            series.time.zip(series.gusts) { time, kmh -> kmh?.let { Gust(toMs(time), it) } }
        }.orEmpty().filterNotNull(),
    )
}
