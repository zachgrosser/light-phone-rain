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

// A break shorter than this doesn't count as the end of the rain.
private const val SHORT_BREAK_MS = 15 * MINUTE_MS

// Forecasts shift a little between checks. Rain this close to the last alert's is the same rain.
private const val SAME_SPELL_MS = 15 * MINUTE_MS

// The rest of the day counts as rainy from this chance on, and as "likely" from LIKELY_CHANCE.
private const val POSSIBLE_CHANCE = 30
private const val LIKELY_CHANCE = 50

// A rain alert goes out when rain is this close.
const val ALERT_LEAD_MS = 60 * MINUTE_MS

// How long after the chosen time the morning forecast can still go out, in case the phone was off.
private const val MORNING_GRACE_MINUTES = 180L

enum class Intensity(val label: String) {
    Light("Light rain"),
    Moderate("Rain"),
    Heavy("Heavy rain"),
}

// Usual cut-offs in mm per hour.
fun intensityOf(mmPerHour: Double): Intensity = when {
    mmPerHour < 2.5 -> Intensity.Light
    mmPerHour < 7.6 -> Intensity.Moderate
    else -> Intensity.Heavy
}

val Period.mmPerHour: Double get() = mm * 60 * MINUTE_MS / (endMs - startMs)

private val Period.isWet: Boolean get() = mmPerHour >= WET_MM_PER_HOUR

data class Bar(val mmPerHour: Double, val lengthMs: Long)

// The next two hours, with the first and last steps cut off where the window starts and ends.
fun Forecast.barsFrom(nowMs: Long): List<Bar> = soon.sortedBy { it.startMs }.mapNotNull {
    val length = minOf(it.endMs, nowMs + NOWCAST_WINDOW_MS) - maxOf(it.startMs, nowMs)
    if (length > 0) Bar(it.mmPerHour, length) else null
}

sealed interface Nowcast {
    data object Dry : Nowcast

    // endMs is null when the rain lasts past the end of the forecast window.
    data class Rain(
        val startMs: Long,
        val endMs: Long?,
        val intensity: Intensity,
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
        intensity = intensityOf(spell.maxOf { it.mmPerHour }),
        raining = spell.first().startMs <= nowMs,
    )
}

sealed interface DayOutlook {
    data object Dry : DayOutlook

    data class Rain(val startMs: Long, val endMs: Long, val chance: Int, val likely: Boolean) : DayOutlook
}

// Rain for the rest of the forecast location's day, by the hour.
fun dayOutlook(forecast: Forecast, nowMs: Long): DayOutlook {
    val offset = ZoneOffset.ofTotalSeconds(forecast.utcOffsetSeconds)
    val today = Instant.ofEpochMilli(nowMs).atOffset(offset).toLocalDate()
    val endOfDay = today.plusDays(1).atStartOfDay().toInstant(offset).toEpochMilli()
    val hours = forecast.hours.filter { it.endMs > nowMs && it.startMs < endOfDay }
    fun chance(p: Period) = p.chance ?: if (p.isWet) 100 else 0
    val maxChance = hours.maxOfOrNull(::chance) ?: return DayOutlook.Dry
    if (maxChance < POSSIBLE_CHANCE) return DayOutlook.Dry
    val threshold = if (maxChance >= LIKELY_CHANCE) LIKELY_CHANCE else POSSIBLE_CHANCE
    val wet = hours.filter { chance(it) >= threshold }
    return DayOutlook.Rain(
        startMs = maxOf(wet.first().startMs, nowMs),
        endMs = wet.last().endMs,
        chance = maxChance,
        likely = maxChance >= LIKELY_CHANCE,
    )
}

private val clock = DateTimeFormatter.ofPattern("HH:mm")

fun formatTime(ms: Long, utcOffsetSeconds: Int): String =
    Instant.ofEpochMilli(ms).atOffset(ZoneOffset.ofTotalSeconds(utcOffsetSeconds)).format(clock)

data class Summary(val headline: String, val detail: String?)

fun Nowcast.summary(nowMs: Long, utcOffsetSeconds: Int): Summary {
    fun time(ms: Long) = formatTime(ms, utcOffsetSeconds)
    return when (this) {
        Nowcast.Dry -> Summary("No rain", null)
        is Nowcast.Rain -> when {
            raining && endMs == null -> Summary(intensity.label, "The whole time")
            raining -> Summary("${intensity.label} until ${time(endMs!!)}", "Then dry for a while")
            endMs == null -> Summary("Dry until ${time(startMs)}", "Then ${intensity.label.lowercase()}")
            else -> Summary(
                "Dry until ${time(startMs)}",
                "Then ${intensity.label.lowercase()} until ${time(endMs)}",
            )
        }
    }
}

fun DayOutlook.summary(utcOffsetSeconds: Int): Summary = when (this) {
    DayOutlook.Dry -> Summary("No rain expected", null)
    is DayOutlook.Rain -> Summary(
        "${if (likely) "Rain likely" else "Chance of rain"} ${hourRange(this, utcOffsetSeconds)}",
        "Up to $chance%",
    )
}

private fun hourRange(rain: DayOutlook.Rain, utcOffsetSeconds: Int): String =
    "${formatTime(rain.startMs, utcOffsetSeconds)}–${formatTime(rain.endMs, utcOffsetSeconds)}"

data class Notice(val title: String, val text: String)

fun Nowcast.Rain.notice(nowMs: Long, utcOffsetSeconds: Int): Notice {
    fun time(ms: Long) = formatTime(ms, utcOffsetSeconds)
    val title = if (raining) "Rain now" else "Rain from ${time(startMs)}"
    val text = if (endMs == null) {
        "${intensity.label}, still going at ${time(nowMs + NOWCAST_WINDOW_MS)}"
    } else {
        "${intensity.label} until ${time(endMs)}"
    }
    return Notice(title, text)
}

fun DayOutlook.Rain.notice(utcOffsetSeconds: Int): Notice = Notice(
    title = if (likely) "Rain likely today" else "Chance of rain today",
    text = "${hourRange(this, utcOffsetSeconds)}, up to $chance%",
)

// The rain spell the user was last told about, so the next check doesn't repeat it.
@Serializable
data class AlertState(val startMs: Long? = null, val endMs: Long? = null)

sealed interface AlertAction {
    data object None : AlertAction
    data class Post(val notice: Notice, val state: AlertState) : AlertAction
    data class Save(val state: AlertState) : AlertAction
    data object Clear : AlertAction
}

fun decideRainAlert(nowcast: Nowcast, nowMs: Long, state: AlertState, utcOffsetSeconds: Int): AlertAction {
    val told = state.startMs != null
    if (nowcast is Nowcast.Rain && nowcast.startMs - nowMs <= ALERT_LEAD_MS) {
        val sameSpell = told && (state.endMs == null || nowcast.startMs <= state.endMs + SAME_SPELL_MS)
        val newState = AlertState(nowcast.startMs, nowcast.endMs)
        return if (sameSpell) {
            if (newState.endMs != state.endMs) AlertAction.Save(state.copy(endMs = newState.endMs)) else AlertAction.None
        } else {
            AlertAction.Post(nowcast.notice(nowMs, utcOffsetSeconds), newState)
        }
    }
    if (!told) return AlertAction.None
    val over = nowcast is Nowcast.Dry || (state.endMs != null && state.endMs <= nowMs)
    return if (over) AlertAction.Clear else AlertAction.None
}

// morningTime null means the morning forecast is off.
fun morningDue(now: LocalDateTime, morningTime: LocalTime?, lastSent: LocalDate?): Boolean {
    if (morningTime == null || lastSent == now.toLocalDate()) return false
    val at = now.toLocalDate().atTime(morningTime)
    return !now.isBefore(at) && now.isBefore(at.plusMinutes(MORNING_GRACE_MINUTES))
}
