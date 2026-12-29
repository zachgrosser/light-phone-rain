package com.zachgrosser.rain

import kotlinx.serialization.Serializable

private const val MINUTE_MS = 60_000L
private const val TOO_OLD_MS = 30 * MINUTE_MS

// Roughly the Netherlands and Belgium. Nobody else's location is sent to the radar server.
fun mayHaveRadar(latitude: Double, longitude: Double): Boolean =
    latitude in 49.4..53.8 && longitude in 2.4..7.4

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

// The radar stops a little short of two hours from now, so Open-Meteo fills in the end.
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
