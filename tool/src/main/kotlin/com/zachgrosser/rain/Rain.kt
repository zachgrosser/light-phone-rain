package com.zachgrosser.rain

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import kotlinx.serialization.Serializable

private const val MINUTE_MS = 60_000L
const val NOWCAST_WINDOW_MS = 120 * MINUTE_MS

// Less than this is a few drops, not rain.
private const val WET_MM_PER_HOUR = 0.4

// About a millimeter of snow an hour.
private const val SNOW_MM_PER_HOUR = 0.1

// A break shorter than this doesn't count as the end of the rain.
private const val SHORT_BREAK_MS = 15 * MINUTE_MS

// Forecasts shift a little between checks. Rain this close to the last alert's is the same rain.
private const val SAME_SPELL_MS = 15 * MINUTE_MS

// A rain alert goes out when rain is this close.
const val ALERT_LEAD_MS = 60 * MINUTE_MS

// On a day with showers, one alert is enough for this long.
const val QUIET_MS = 4 * 60 * MINUTE_MS

// A notification nobody opened goes away after this long.
const val OLD_NEWS_MS = 12 * 60 * MINUTE_MS

// How long after the chosen time the morning forecast can still go out, in case the phone was off.
private const val MORNING_GRACE_MINUTES = 180L

enum class Intensity { Light, Moderate, Heavy }

// Usual cut-offs in mm per hour. Snow is measured as the water it melts into, so it takes less.
internal const val RAIN_MEDIUM = 2.5
internal const val RAIN_HEAVY = 7.6
internal const val SNOW_MEDIUM = 1.0
internal const val SNOW_HEAVY = 2.5

fun intensityOf(mmPerHour: Double, kind: Kind = Kind.Rain): Intensity {
    val snow = kind == Kind.Snow
    return when {
        mmPerHour < (if (snow) SNOW_MEDIUM else RAIN_MEDIUM) -> Intensity.Light
        mmPerHour < (if (snow) SNOW_HEAVY else RAIN_HEAVY) -> Intensity.Moderate
        else -> Intensity.Heavy
    }
}

data class Weather(val kind: Kind, val intensity: Intensity) {
    val label: String get() = when (kind) {
        Kind.Thunder -> "Thunderstorm"
        Kind.FreezingRain -> "Freezing rain"
        Kind.Rain -> sized("rain")
        Kind.Snow -> sized("snow")
    }

    private fun sized(name: String) = when (intensity) {
        Intensity.Light -> "Light $name"
        Intensity.Moderate -> name.replaceFirstChar(Char::uppercase)
        Intensity.Heavy -> "Heavy $name"
    }
}

// Thunder or ice at any point is what people need to know about. Otherwise it's whatever falls most of the time.
fun List<Period>.weather(): Weather {
    val wet = filter { it.isWet }
    val kind = when {
        wet.any { it.kind == Kind.Thunder } -> Kind.Thunder
        wet.any { it.kind == Kind.FreezingRain } -> Kind.FreezingRain
        wet.count { it.kind == Kind.Snow } * 2 > wet.size -> Kind.Snow
        else -> Kind.Rain
    }
    return Weather(kind, intensityOf(wet.maxOfOrNull { it.mmPerHour } ?: 0.0, kind))
}

val Period.mmPerHour: Double get() = mm * 60 * MINUTE_MS / (endMs - startMs)

val Period.isWet: Boolean get() = mmPerHour >= if (kind == Kind.Snow) SNOW_MM_PER_HOUR else WET_MM_PER_HOUR

sealed interface Nowcast {
    data object Dry : Nowcast

    // endMs is null when the rain lasts past the end of the forecast window.
    data class Rain(
        val startMs: Long,
        val endMs: Long?,
        val weather: Weather,
        val raining: Boolean,
    ) : Nowcast
}

// The first spell of rain in the next two hours.
fun nowcast(forecast: Forecast, nowMs: Long): Nowcast {
    val windowEnd = nowMs + NOWCAST_WINDOW_MS
    val slots = forecast.soon
        .filter { it.endMs > nowMs && it.startMs < windowEnd }
        .sortedBy { it.startMs }
    val first = slots.indexOfFirst { it.isWet }
    if (first < 0) return Nowcast.Dry
    var last = first
    for (i in first + 1..slots.lastIndex) {
        if (slots[i].startMs - slots[last].endMs >= SHORT_BREAK_MS) break
        if (slots[i].isWet) last = i
    }
    val spell = slots.subList(first, last + 1)
    val reachesWindowEnd = last == slots.lastIndex && slots[last].endMs >= windowEnd
    return Nowcast.Rain(
        startMs = maxOf(spell.first().startMs, nowMs),
        endMs = if (reachesWindowEnd) null else spell.last().endMs,
        weather = spell.weather(),
        raining = spell.first().startMs <= nowMs,
    )
}

private val clock = DateTimeFormatter.ofPattern("HH:mm")

fun howFar(ms: Long): String {
    val minutes = ms / 60_000
    val hours = minutes / 60
    return listOfNotNull("$hours h".takeIf { hours > 0 }, "${minutes % 60} min".takeIf { minutes % 60 > 0 }).joinToString(" ")
}

fun formatTime(ms: Long, utcOffsetSeconds: Int): String =
    Instant.ofEpochMilli(ms).atOffset(ZoneOffset.ofTotalSeconds(utcOffsetSeconds)).format(clock)

data class Summary(val headline: String, val detail: String?)

data class Notice(val title: String, val text: String)

// LightOS only shows an asterisk, so the app says what it was for.
enum class Told(val label: String) { Morning("Morning forecast"), Rain("A little heads-up") }

// The spell of rain that's coming or falling, and when the last notification went out.
@Serializable
data class AlertState(val startMs: Long? = null, val endMs: Long? = null, val toldMs: Long? = null) {
    fun toldWithin(ms: Long, nowMs: Long) = toldMs != null && nowMs - toldMs < ms
}

sealed interface AlertAction {
    data object None : AlertAction
    data class Post(val notice: Notice, val state: AlertState) : AlertAction
    data class Save(val state: AlertState) : AlertAction
    data class Clear(val state: AlertState) : AlertAction
}

fun decideRainAlert(nowcast: Nowcast, nowMs: Long, state: AlertState, notice: Notice): AlertAction {
    val known = state.startMs != null
    if (nowcast is Nowcast.Rain && nowcast.startMs - nowMs <= ALERT_LEAD_MS) {
        val sameSpell = known && (state.endMs == null || nowcast.startMs <= state.endMs + SAME_SPELL_MS)
        if (sameSpell) {
            return if (nowcast.endMs != state.endMs) AlertAction.Save(state.copy(endMs = nowcast.endMs)) else AlertAction.None
        }
        // remembered in the quiet hours too, so nothing buzzes halfway through a shower when they're over
        val spell = AlertState(nowcast.startMs, nowcast.endMs, state.toldMs)
        return if (state.toldWithin(QUIET_MS, nowMs)) AlertAction.Save(spell) else AlertAction.Post(notice, spell.copy(toldMs = nowMs))
    }
    if (!known) return AlertAction.None
    val over = nowcast is Nowcast.Dry || (state.endMs != null && state.endMs <= nowMs)
    return if (over) AlertAction.Clear(AlertState(toldMs = state.toldMs)) else AlertAction.None
}

// morningTime null means the morning forecast is off.
fun morningDue(now: LocalDateTime, morningTime: LocalTime?, lastSent: LocalDate?): Boolean {
    if (morningTime == null || lastSent == now.toLocalDate()) return false
    val at = now.toLocalDate().atTime(morningTime)
    return !now.isBefore(at) && now.isBefore(at.plusMinutes(MORNING_GRACE_MINUTES))
}
