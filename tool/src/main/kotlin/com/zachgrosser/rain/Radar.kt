package com.zachgrosser.rain

import kotlinx.serialization.Serializable

private const val MINUTE_MS = 60_000L
private const val TOO_OLD_MS = 30 * MINUTE_MS

private class Box(val latitudes: ClosedRange<Double>, val longitudes: ClosedRange<Double>)

private val radarBoxes = listOf(
    // the Netherlands and Belgium
    Box(49.4..53.8, 2.4..7.4),
    // Germany
    Box(47.2..55.1, 5.8..15.1),
    // the United States and the south of Canada, then Alaska and Hawaii
    Box(24.4..60.0, -141.0..-52.0),
    Box(54.0..71.5, -170.0..-129.0),
    Box(18.8..22.4, -160.4..-154.7),
)

// Nobody else's location is sent to the radar server.
fun mayHaveRadar(latitude: Double, longitude: Double): Boolean =
    radarBoxes.any { latitude in it.latitudes && longitude in it.longitudes }

// The satellite sees lightning in all of Europe.
fun mayHaveWarnings(latitude: Double, longitude: Double): Boolean =
    mayHaveRadar(latitude, longitude) || (latitude in 34.0..72.0 && longitude in -25.0..45.0)

@Serializable
internal data class RadarResponse(
    val issued: Long,
    val start: Long,
    val stepSeconds: Long,
    val mm: List<Double>,
)

internal fun RadarResponse.toPeriods(nowMs: Long): List<Period>? {
    if (stepSeconds <= 0 || mm.isEmpty() || nowMs - issued * 1000 > TOO_OLD_MS) return null
    return mm.mapIndexed { i, rain ->
        val from = (start + i * stepSeconds) * 1000
        Period(from, from + stepSeconds * 1000, rain)
    }
}

// The radar stops one to two hours from now, so Open-Meteo fills in the end.
fun Forecast.withRadar(radar: List<Period>): Forecast {
    val radarEnd = radar.last().endMs
    val rest = soon.filter { it.endMs > radarEnd }.map {
        if (it.startMs >= radarEnd) {
            it
        } else {
            val share = (it.endMs - radarEnd).toDouble() / (it.endMs - it.startMs)
            it.copy(startMs = radarEnd, mm = it.mm * share)
        }
    }
    // the radar sees how much falls, not what
    val typed = radar.map { step ->
        val same = soon.firstOrNull { step.startMs in it.startMs until it.endMs }
            ?: hours.firstOrNull { step.startMs in it.startMs until it.endMs }
            ?: soon.firstOrNull()
        step.copy(kind = same?.kind ?: Kind.Rain)
    }
    return copy(soon = typed + rest, fromRadar = true)
}
