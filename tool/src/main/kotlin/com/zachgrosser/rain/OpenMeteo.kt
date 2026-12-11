package com.zachgrosser.rain

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.defaultRequest
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.isSuccess
import io.ktor.serialization.kotlinx.json.json
import java.util.Locale
import kotlinx.serialization.json.Json

const val DRIZZLE_VERSION = "0.1.0"
private const val USER_AGENT = "Drizzle/$DRIZZLE_VERSION (https://github.com/zachgrosser/light-phone-rain)"

class RateLimitedException : Exception("Open-Meteo asked us to slow down")

object OpenMeteo {
    private val client by lazy {
        HttpClient(OkHttp) {
            install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) }
            defaultRequest { header(HttpHeaders.UserAgent, USER_AGENT) }
        }
    }

    // Two decimals is about a kilometre: plenty for rain, and less exact about where the user is.
    fun round(degrees: Double): Double = Math.round(degrees * 100) / 100.0

    suspend fun fetch(latitude: Double, longitude: Double, nowMs: Long = System.currentTimeMillis()): Result<Forecast> =
        runCatching {
            val lat = round(latitude)
            val lon = round(longitude)
            val url = String.format(
                Locale.ROOT,
                "https://api.open-meteo.com/v1/forecast?latitude=%.2f&longitude=%.2f" +
                    "&minutely_15=precipitation&forecast_minutely_15=10" +
                    "&hourly=precipitation,precipitation_probability&forecast_days=2&timezone=auto",
                lat,
                lon,
            )
            val response = client.get(url)
            if (response.status == HttpStatusCode.TooManyRequests) throw RateLimitedException()
            check(response.status.isSuccess()) { "Open-Meteo HTTP ${response.status.value}" }
            response.body<OpenMeteoResponse>().toForecast(lat, lon, nowMs)
        }
}
