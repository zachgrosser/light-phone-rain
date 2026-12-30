package com.zachgrosser.rain

import android.util.Log
import io.ktor.client.call.body
import io.ktor.client.request.get
import io.ktor.client.request.parameter
import io.ktor.client.statement.HttpResponse
import io.ktor.http.isSuccess
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull

private const val RADAR_URL = "https://rain.zachtstudios.nl/v1/nowcast"
private const val WARNINGS_URL = "https://rain.zachtstudios.nl/v1/warnings"
private const val RADAR_TIMEOUT_MS = 6_000L

// Open-Meteo everywhere, with radar for the next two hours and official warnings where there are any.
suspend fun fetchForecast(
    latitude: Double,
    longitude: Double,
    nowMs: Long = System.currentTimeMillis(),
): Result<Forecast> = coroutineScope {
    val lat = OpenMeteo.round(latitude)
    val lon = OpenMeteo.round(longitude)
    val radar = async { ask(RADAR_URL, lat, lon) { body<RadarResponse>().toPeriods(nowMs) } }
    val warnings = async { ask(WARNINGS_URL, lat, lon) { body<WarningsResponse>().toWarnings() } }
    val forecast = OpenMeteo.fetch(latitude, longitude, nowMs)
    if (forecast.isFailure) {
        radar.cancel()
        warnings.cancel()
        return@coroutineScope forecast
    }
    val periods = radar.await()
    forecast.map { (if (periods == null) it else it.withRadar(periods)).copy(warnings = warnings.await()) }
}

private suspend fun <T> ask(url: String, latitude: Double, longitude: Double, read: suspend HttpResponse.() -> T?): T? {
    if (!mayHaveRadar(latitude, longitude)) return null
    return withTimeoutOrNull(RADAR_TIMEOUT_MS) {
        runCatching {
            val response = http.get(url) {
                parameter("lat", latitude)
                parameter("lon", longitude)
            }
            if (response.status.isSuccess()) response.read() else null
        }.onFailure { Log.w("Rainmate", "The radar server can't be reached") }.getOrNull()
    }
}
