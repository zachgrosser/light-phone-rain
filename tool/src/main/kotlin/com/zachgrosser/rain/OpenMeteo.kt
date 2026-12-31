package com.zachgrosser.rain

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.defaultRequest
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.statement.HttpResponse
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.isSuccess
import io.ktor.serialization.kotlinx.json.json
import java.util.Locale
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json

const val APP_VERSION = "0.10.0"
private const val FORECAST_TIMEOUT_MS = 15_000L
private const val THUNDER_TIMEOUT_MS = 6_000L
private const val USER_AGENT = "Rainmate/$APP_VERSION (https://github.com/zachgrosser/light-phone-rain)"

class RateLimitedException : Exception("Open-Meteo asked us to slow down")

fun problemText(error: Throwable): String = if (error is RateLimitedException) {
    "Open-Meteo is busy. Try again later."
} else {
    "No connection. Connect to Wi-Fi or mobile data and try again."
}

internal val http by lazy {
    HttpClient(OkHttp) {
        install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) }
        defaultRequest { header(HttpHeaders.UserAgent, USER_AGENT) }
    }
}

object OpenMeteo {
    // Two decimals is about a kilometer: plenty for rain, and less exact about where the user is.
    fun round(degrees: Double): Double = Math.round(degrees * 100) / 100.0

    suspend fun fetch(latitude: Double, longitude: Double, nowMs: Long = System.currentTimeMillis()): Result<Forecast> =
        runCatching {
            val lat = round(latitude)
            val lon = round(longitude)
            val url = String.format(
                Locale.ROOT,
                "https://api.open-meteo.com/v1/forecast?latitude=%.2f&longitude=%.2f" +
                    "&minutely_15=precipitation,weather_code&forecast_minutely_15=10" +
                    "&hourly=precipitation,precipitation_probability,weather_code,temperature_2m,is_day,wind_gusts_10m" +
                    "&past_days=1&forecast_days=3&timezone=auto",
                lat,
                lon,
            )
            withTimeout(FORECAST_TIMEOUT_MS) { http.get(url).orThrow().body<OpenMeteoResponse>() }.toForecast(lat, lon, nowMs)
        }

    // Most national models, like KNMI's, never say anything about thunder. DWD's does.
    suspend fun fetchThunder(latitude: Double, longitude: Double): List<Long> = runCatching {
        val url = String.format(
            Locale.ROOT,
            "https://api.open-meteo.com/v1/forecast?latitude=%.2f&longitude=%.2f" +
                "&hourly=weather_code&models=icon_d2&forecast_days=2&timezone=auto",
            latitude,
            longitude,
        )
        withTimeout(THUNDER_TIMEOUT_MS) { http.get(url).orThrow().body<OpenMeteoResponse>() }.thunderHours()
    }.getOrDefault(emptyList())

    suspend fun searchPlaces(query: String): Result<List<Place>> = runCatching {
        http.get("https://geocoding-api.open-meteo.com/v1/search") {
            parameter("name", query)
            parameter("count", 10)
            parameter("language", "en")
        }.orThrow().body<GeocodingResponse>().toPlaces()
    }

    private fun HttpResponse.orThrow(): HttpResponse {
        if (status == HttpStatusCode.TooManyRequests) throw RateLimitedException()
        check(status.isSuccess()) { "Open-Meteo HTTP ${status.value}" }
        return this
    }
}
