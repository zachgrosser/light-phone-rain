package com.zachgrosser.rain

import android.util.Log
import io.ktor.client.call.body
import io.ktor.client.request.get
import io.ktor.client.request.parameter
import io.ktor.http.isSuccess
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull

private const val RADAR_URL = "https://rain.zachtstudios.nl/v1/nowcast"
private const val RADAR_TIMEOUT_MS = 6_000L

// Open-Meteo everywhere, with radar for the next two hours where there is any.
suspend fun fetchForecast(
    latitude: Double,
    longitude: Double,
    nowMs: Long = System.currentTimeMillis(),
): Result<Forecast> = coroutineScope {
    val radar = async { fetchRadar(OpenMeteo.round(latitude), OpenMeteo.round(longitude), nowMs) }
    val forecast = OpenMeteo.fetch(latitude, longitude, nowMs)
    if (forecast.isFailure) {
        radar.cancel()
        return@coroutineScope forecast
    }
    val periods = radar.await()
    forecast.map { if (periods == null) it else it.withRadar(periods) }
}

private suspend fun fetchRadar(latitude: Double, longitude: Double, nowMs: Long): List<Period>? {
    if (!mayHaveRadar(latitude, longitude)) return null
    return withTimeoutOrNull(RADAR_TIMEOUT_MS) {
        runCatching {
            val response = http.get(RADAR_URL) {
                parameter("lat", latitude)
                parameter("lon", longitude)
            }
            if (response.status.isSuccess()) response.body<RadarResponse>().toPeriods(nowMs) else null
        }.onFailure { Log.w("Rainmate", "The radar server can't be reached") }.getOrNull()
    }
}
