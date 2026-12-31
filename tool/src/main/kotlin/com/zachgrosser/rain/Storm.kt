package com.zachgrosser.rain

import kotlin.math.roundToInt
import kotlinx.serialization.Serializable

private const val HOUR_MS = 60 * 60_000L
private const val KM_PER_MILE = 1.609344

// A storm moves on in about this time.
private const val RECENT_MS = 30 * 60_000L

// The satellite can be a few kilometers off, so nothing closer than this gets a number.
private const val NEARBY_KM = 10

private val THUNDERY = Regex("thunder|lightning|tornado", RegexOption.IGNORE_CASE)

// The nearest lightning a satellite saw.
@Serializable
data class Lightning(val km: Int, val atMs: Long)

// Where DWD's most detailed model reaches.
fun mayHaveThunder(latitude: Double, longitude: Double): Boolean =
    latitude in 44.0..57.5 && longitude in -3.0..19.5

// What's happening now comes before what might happen later.
fun stormLine(forecast: Forecast, nowMs: Long, imperial: Boolean): String? {
    val lightning = forecast.lightning?.takeIf { nowMs - it.atMs <= RECENT_MS }
    val hail = forecast.hailMs != null && nowMs - forecast.hailMs <= RECENT_MS
    return when {
        lightning != null -> {
            val time = formatTime(lightning.atMs, forecast.utcOffsetSeconds)
            val near = lightning.km < NEARBY_KM
            val where = if (near) "nearby" else "about ${distance(lightning.km, imperial)} away"
            "Lightning $where at $time${if (hail) ", maybe hail too" else ""}.${if (near) " Better stay inside." else ""}"
        }
        hail -> "Maybe hail nearby."
        else -> maybeThunder(forecast, nowMs)
    }
}

private fun distance(km: Int, imperial: Boolean): String =
    if (imperial) "${(km / KM_PER_MILE).roundToInt()} miles" else "${(km / 5.0).roundToInt() * 5} km"

private fun maybeThunder(forecast: Forecast, nowMs: Long): String? {
    val horizon = forecast.horizon(nowMs)
    if (forecast.warningsAt(nowMs).any { it.startMs < horizon && THUNDERY.containsMatchIn(it.title) }) return null
    if (forecast.timeline(nowMs, horizon).any { it.counts && it.kind == Kind.Thunder }) return null
    val ends = forecast.maybeThunder.filter { it > nowMs && it - HOUR_MS < horizon }.sorted()
    val first = ends.firstOrNull() ?: return null
    var last = first
    // one hour without it doesn't end a storm
    for (end in ends) if (end - last <= 2 * HOUR_MS) last = end
    fun time(ms: Long) = formatTime(ms, forecast.utcOffsetSeconds)
    return if (first - HOUR_MS <= nowMs) "Maybe thunder until ${time(last)}." else "Maybe thunder between ${time(first - HOUR_MS)} and ${time(last)}."
}
