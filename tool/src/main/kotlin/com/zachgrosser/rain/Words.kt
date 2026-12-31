package com.zachgrosser.rain

import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset
import kotlin.math.abs
import kotlin.math.roundToInt

private const val MINUTE_MS = 60_000L
private const val HOUR_MS = 60 * MINUTE_MS

// Rain with a smaller chance than this isn't mentioned.
private const val POSSIBLE_CHANCE = 30

private const val NOON = 12
private const val EVENING = 18
private const val NIGHT_ENDS = 6

data class Outlook(val headline: String, val detail: String, val rainPossible: Boolean)

private data class WetSpell(val startMs: Long, val endMs: Long, val weather: Weather)

private fun Forecast.localTime(ms: Long): OffsetDateTime =
    Instant.ofEpochMilli(ms).atOffset(ZoneOffset.ofTotalSeconds(utcOffsetSeconds))

private fun OffsetDateTime.toMs() = toInstant().toEpochMilli()

private fun OffsetDateTime.startOfDay() = toLocalDate().atStartOfDay().atOffset(offset)

private fun Forecast.hour(ms: Long): String =
    formatTime(ms, utcOffsetSeconds).let { if (it == "00:00") "midnight" else it }

private val Period.possible: Boolean get() = (chance ?: 100) >= POSSIBLE_CHANCE

// Enough rain, and likely enough, to mention.
internal val Period.counts: Boolean get() = isWet && possible

// One dry hour in between doesn't split a spell.
private fun List<Period>.wetSpells(): List<WetSpell> {
    val spells = mutableListOf<MutableList<Period>>()
    for (hour in filter { it.counts }) {
        val current = spells.lastOrNull()
        if (current != null && hour.startMs - current.last().endMs <= HOUR_MS) current += hour else spells += mutableListOf(hour)
    }
    return spells.map { spell -> WetSpell(spell.first().startMs, spell.last().endMs, spell.weather()) }
}

// Until midnight, or until the morning if it's already evening.
internal fun Forecast.horizon(nowMs: Long): Long {
    val now = localTime(nowMs)
    val tomorrow = now.startOfDay().plusDays(1)
    return (if (now.hour >= EVENING) tomorrow.plusHours(NIGHT_ENDS.toLong()) else tomorrow).toMs()
}

fun outlook(forecast: Forecast, nowMs: Long, imperial: Boolean): Outlook {
    val now = forecast.localTime(nowMs)
    val evening = now.hour >= EVENING
    val horizon = forecast.horizon(nowMs)
    val windowEnd = nowMs + NOWCAST_WINDOW_MS
    val later = forecast.hours.filter { it.endMs > nowMs && it.startMs < horizon }.sortedBy { it.startMs }
    val rest = when {
        evening -> "all night"
        now.hour >= NOON -> "for the rest of the day"
        else -> "all day"
    }
    val high = forecast.temperatures.filter { it.atMs in nowMs until horizon }.maxOfOrNull { it.celsius }
    val upTo = if (evening || high == null) null else "up to ${degrees(high, imperial)}°"
    fun withHigh(text: String) = listOfNotNull(text, upTo).joinToString(", ")
    fun time(ms: Long) = formatTime(ms, forecast.utcOffsetSeconds)

    fun afterwards(endMs: Long): String {
        val hours = later.filter { it.startMs >= endMs }
        val next = hours.wetSpells().firstOrNull()
        return when {
            next == null && hours.any { it.isWet } -> withHigh("Then maybe a little more")
            next == null -> withHigh(if (hours.any { it.possible }) "Then mostly dry" else "Then dry")
            next.startMs - endMs < HOUR_MS ->
                if (next.endMs >= horizon) "Then on and off" else "Then on and off until ${forecast.hour(next.endMs)}"
            else -> "Then dry until ${forecast.hour(next.startMs)}"
        }
    }

    return when (val rain = nowcast(forecast, nowMs)) {
        is Nowcast.Rain -> {
            val label = rain.weather.label
            val endMs = rain.endMs
                ?: later.wetSpells().firstOrNull { windowEnd in it.startMs until it.endMs }?.endMs
                ?: forecast.nextHour(windowEnd)
            val until = if (rain.endMs != null) time(endMs) else forecast.hour(endMs)
            when {
                rain.raining && endMs >= horizon ->
                    Outlook("$label $rest", upTo?.replaceFirstChar(Char::uppercase) ?: "Take an umbrella", true)
                rain.raining -> Outlook("$label until $until", afterwards(endMs), true)
                endMs >= horizon -> Outlook("$label at ${time(rain.startMs)}", "Dry until then, wet for a long while after", true)
                rain.endMs == null -> Outlook("$label at ${time(rain.startMs)}", "Dry first, then wet until about $until", true)
                else -> Outlook("$label at ${time(rain.startMs)}", "For ${duration(endMs - rain.startMs)}. Dry until then.", true)
            }
        }
        Nowcast.Dry -> {
            val next = later.filter { it.endMs > windowEnd }.wetSpells().firstOrNull()
            val today = if (evening) "tonight" else "today"
            when {
                next != null -> {
                    val label = if (next.weather.kind == Kind.Thunder) "a thunderstorm" else next.weather.label.lowercase()
                    val start = if (next.startMs >= windowEnd) forecast.hour(next.startMs) else time(windowEnd)
                    val end = if (next.endMs >= horizon) "" else " until ${forecast.hour(next.endMs)}"
                    Outlook("Dry until $start", withHigh("Then $label$end"), true)
                }
                later.any { it.possible } -> Outlook("Mostly dry $today", withHigh(if (later.none { it.possible && it.kind != Kind.Snow }) "Maybe a few flakes" else "Maybe a few drops"), true)
                else -> Outlook(if (evening) "Dry tonight" else "Dry $rest", withHigh("No umbrella needed"), false)
            }
        }
    }
}

// What the notification was for, and what to do about it. Without rain ahead there's nothing to do.
fun toldLine(told: Told, forecast: Forecast, nowMs: Long): String {
    val horizon = forecast.horizon(nowMs)
    if (!outlook(forecast, nowMs, imperial = false).rainPossible) return told.label
    val ahead = forecast.timeline(nowMs, horizon).filter { it.counts }
    val weather = ahead.ifEmpty { null }?.weather()
    val advice = when {
        weather?.kind == Kind.Thunder -> "there may be thunder"
        weather?.kind == Kind.FreezingRain -> "careful, it may be icy"
        weather?.kind == Kind.Snow -> "wrap up warm"
        forecast.tooWindy(nowMs) -> "you might want a raincoat"
        weather == null || weather.intensity == Intensity.Light -> "might need an umbrella"
        else -> "take an umbrella"
    }
    val today = if (told == Told.Morning && forecast.localTime(nowMs).hour < EVENING) " today" else ""
    return "${told.label}: $advice$today"
}

private fun Forecast.nextHour(ms: Long): Long {
    val hour = localTime(ms).withMinute(0).withSecond(0).withNano(0)
    return if (hour.toMs() == ms) ms else hour.plusHours(1).toMs()
}

private fun duration(ms: Long): String {
    val minutes = (ms / MINUTE_MS.toDouble() / 5).roundToInt() * 5
    return when {
        minutes < 5 -> "a few minutes"
        minutes in 25..35 -> "half an hour"
        minutes < 55 -> "$minutes minutes"
        minutes <= 70 -> "an hour"
        minutes <= 100 -> "an hour and a half"
        else -> "two hours"
    }
}

private enum class Wetness { Drier, Same, Rainier }

private fun wetness(beforeMm: Double, afterMm: Double): Wetness = when {
    beforeMm - afterMm >= NOTICEABLE_MM && beforeMm >= afterMm * NOTICEABLE_RATIO -> Wetness.Rainier
    afterMm - beforeMm >= NOTICEABLE_MM && afterMm >= beforeMm * NOTICEABLE_RATIO -> Wetness.Drier
    else -> Wetness.Same
}

// How an earlier time compares with a later one, like "2° colder and drier than today".
private fun compare(
    beforeC: Double,
    afterC: Double,
    beforeMm: Double,
    afterMm: Double,
    beforeKind: Kind,
    after: String?,
    imperial: Boolean,
): String {
    val colder = ((afterC - beforeC) * if (imperial) 1.8 else 1.0).roundToInt()
    val temperature = when {
        colder > 0 -> "$colder° colder"
        colder < 0 -> "${-colder}° warmer"
        else -> null
    }
    val than = after?.let { " than $it" }.orEmpty()
    val asIt = after?.let { " as $it" }.orEmpty()
    val rain = when (wetness(beforeMm, afterMm)) {
        Wetness.Drier -> "drier"
        Wetness.Rainier -> if (beforeKind == Kind.Snow) "snowier" else "rainier"
        Wetness.Same -> null
    }
    return when {
        temperature != null && rain != null -> "$temperature and $rain$than"
        temperature != null -> "$temperature$than, and just as ${if (afterMm < NOTICEABLE_MM) "dry" else "wet"}"
        rain != null -> "about as ${if (afterC < 5) "cold" else "warm"}$asIt, but $rain"
        else -> "much the same$asIt"
    }
}

// The weather six hours ago and yesterday, next to now and today.
fun lookBack(forecast: Forecast, nowMs: Long, imperial: Boolean): String? =
    listOfNotNull(sixHoursAgo(forecast, nowMs, imperial), yesterdayCompared(forecast, nowMs, imperial))
        .joinToString(" ").ifEmpty { null }

private fun sixHoursAgo(forecast: Forecast, nowMs: Long, imperial: Boolean): String? {
    val thenMs = nowMs - 6 * HOUR_MS
    // most people were asleep
    if (forecast.localTime(thenMs).hour < NIGHT_ENDS) return null
    fun celsius(ms: Long) = forecast.temperatures.minByOrNull { abs(it.atMs - ms) }
        ?.takeIf { abs(it.atMs - ms) <= HOUR_MS }?.celsius
    fun List<Period>.at(ms: Long) = firstOrNull { ms in it.startMs until it.endMs }
    val before = forecast.hours.at(thenMs) ?: return null
    val now = forecast.soon.at(nowMs) ?: forecast.hours.at(nowMs) ?: return null
    val comparison = compare(
        celsius(thenMs) ?: return null,
        celsius(nowMs) ?: return null,
        before.mmPerHour,
        now.mmPerHour,
        before.kind,
        null,
        imperial,
    )
    return "6 hours ago it was $comparison."
}

// In the afternoon only the hours still to come are compared, with the same hours yesterday.
private fun yesterdayCompared(forecast: Forecast, nowMs: Long, imperial: Boolean): String? {
    val now = forecast.localTime(nowMs)
    val afternoon = now.hour in NOON until EVENING
    val from = if (afternoon) now.withMinute(0).withSecond(0).withNano(0) else now.startOfDay()
    val to = now.startOfDay().plusDays(1)
    val hoursNeeded = (to.toMs() - from.toMs()) / HOUR_MS
    fun part(daysAgo: Long): Pair<Double, List<Period>>? {
        val start = from.minusDays(daysAgo).toMs()
        val end = to.minusDays(daysAgo).toMs()
        val rain = forecast.hours.filter { it.startMs >= start && it.endMs <= end }
        val high = forecast.temperatures.filter { it.atMs in start until end }.maxOfOrNull { it.celsius }
        return if (rain.size < hoursNeeded || high == null) null else high to rain
    }
    val (beforeC, before) = part(1) ?: return null
    val (todayC, today) = part(0) ?: return null
    val comparison = compare(
        beforeC,
        todayC,
        before.sumOf { it.mm },
        today.sumOf { it.mm },
        before.weather().kind,
        if (afternoon) "later today" else "today",
        imperial,
    )
    return "Yesterday was $comparison."
}

// Rain from now on for the chart: the next two hours in small steps, then by the hour.
fun Forecast.timeline(nowMs: Long, untilMs: Long): List<Period> {
    val near = soon.filter { it.endMs > nowMs && it.startMs < nowMs + NOWCAST_WINDOW_MS }.sortedBy { it.startMs }
    val nearEnd = near.lastOrNull()?.endMs ?: nowMs
    return near.mapNotNull { it.between(nowMs, untilMs) } +
        hours.sortedBy { it.startMs }.mapNotNull { it.between(nearEnd, untilMs) }
}

internal fun Period.between(fromMs: Long, toMs: Long): Period? {
    val start = maxOf(startMs, fromMs)
    val end = minOf(endMs, toMs)
    return if (end <= start) null else copy(startMs = start, endMs = end, mm = mm * (end - start) / (endMs - startMs))
}

// Only a break of less than 15 minutes is ignored here.
private fun List<Period>.shortSpells(): List<WetSpell> {
    val spells = mutableListOf<MutableList<Period>>()
    for (step in filter { it.counts }) {
        val current = spells.lastOrNull()
        if (current != null && step.startMs - current.last().endMs < 15 * MINUTE_MS) current += step else spells += mutableListOf(step)
    }
    return spells.map { spell -> WetSpell(spell.first().startMs, spell.last().endMs, spell.weather()) }
}

// What to do at one moment, and what comes after it.
fun walkWords(forecast: Forecast, steps: List<Period>, atMs: Long): Summary {
    val step = steps.firstOrNull { atMs in it.startMs until it.endMs }
    val spells = steps.shortSpells()
    val current = spells.firstOrNull { atMs in it.startMs until it.endMs }
    val next = spells.firstOrNull { it.startMs > atMs }
    val headline = when {
        current == null -> if (step != null && step.mm > 0) "Just a few drops" else "No umbrella needed"
        step?.kind == Kind.Thunder -> "Hold on to your umbrella"
        step?.kind == Kind.Snow -> "Wrap up warm"
        step?.kind == Kind.FreezingRain -> "Careful, it's icy"
        step != null && intensityOf(step.mmPerHour) == Intensity.Heavy -> "Umbrella up, big puddles"
        else -> "Umbrella up"
    }
    val lastMs = steps.lastOrNull()?.endMs ?: atMs
    val detail = when {
        current != null && current.endMs >= lastMs -> "${current.weather.label} for hours"
        current != null -> "${current.weather.label} until ${forecast.hour(current.endMs)}"
        next != null -> "${next.weather.label} ${if (next.startMs - atMs > 12 * HOUR_MS) "much later" else "at ${forecast.hour(next.startMs)}"}"
        else -> "It stays dry"
    }
    return Summary(headline, detail)
}

// The part of the chart that's on screen, in words.
fun chartSummary(forecast: Forecast, timeline: List<Period>, fromMs: Long, toMs: Long, imperial: Boolean): Summary {
    val steps = timeline.mapNotNull { it.between(fromMs, toMs) }
    val wet = steps.filter { it.counts }
    val spells = steps.shortSpells()
    val headline = if (spells.isEmpty()) {
        "Dry"
    } else {
        val start = spells.first().startMs
        val end = spells.last().endMs
        val label = if (spells.size > 1) "On and off" else wet.weather().label
        val fromStart = start <= fromMs
        val toEnd = end >= toMs
        when {
            fromStart && toEnd -> if (spells.size > 1) label else "$label the whole time"
            fromStart -> "$label until ${forecast.hour(end)}"
            toEnd -> "$label from ${forecast.hour(start)}"
            else -> "$label ${forecast.hour(start)} to ${forecast.hour(end)}"
        }
    }
    val warmth = forecast.temperatures.filter { it.atMs in fromMs - HOUR_MS / 2..toMs }.map { degrees(it.celsius, imperial) }
    val temperature = when {
        warmth.isEmpty() -> null
        warmth.min() == warmth.max() -> "${warmth.max()}°"
        else -> "${warmth.min()}° to ${warmth.max()}°"
    }
    val snow = wet.isNotEmpty() && wet.weather().kind == Kind.Snow
    val chance = steps.mapNotNull { it.chance }.maxOrNull()?.let {
        val what = if (spells.size > 1) wet.weather().label.lowercase() else if (snow) "snow" else "rain"
        "$it% chance of $what"
    }
    return Summary(headline, listOfNotNull(temperature, chance).joinToString(", ").ifEmpty { null })
}
