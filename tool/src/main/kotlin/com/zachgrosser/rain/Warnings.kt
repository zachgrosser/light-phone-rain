package com.zachgrosser.rain

import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.serialization.Serializable

// KNMI warns from about here on, and gusts like this break branches.
private const val EXTREME_KMH = 75
private const val DANGEROUS_KMH = 100
private const val KM_PER_MILE = 1.609344

private const val DAY_MS = 24 * 60 * 60_000L

private val WINDY = Regex("wind|gust|gale|(?<!thunder)storm|hurricane|tornado", RegexOption.IGNORE_CASE)
private val WEEKDAY = DateTimeFormatter.ofPattern("EEEE", Locale.ENGLISH)

// An official warning. title and text are the weather service's own words.
@Serializable
data class Warning(
    val by: String,
    // 1 to 3, the worst is 3
    val level: Int,
    val title: String,
    val text: String,
    val issuedMs: Long,
    val startMs: Long,
    val endMs: Long? = null,
)

@Serializable
internal data class WarningsResponse(
    val warnings: List<Item>? = null,
    val lightning: Flash? = null,
    val hail: Hail? = null,
) {
    // times are in seconds
    @Serializable
    data class Item(
        val by: String,
        val level: Int,
        val title: String,
        val text: String,
        val issued: Long,
        val start: Long,
        val end: Long? = null,
    )

    @Serializable
    data class Flash(val km: Int, val at: Long)

    @Serializable
    data class Hail(val at: Long)

    fun toWarnings() = warnings?.map {
        Warning(it.by, it.level, it.title, it.text, it.issued * 1000, it.start * 1000, it.end?.let { end -> end * 1000 })
    }
}

// The worst first, then the soonest.
fun Forecast.warningsAt(nowMs: Long): List<Warning> = warnings.orEmpty()
    .filter { it.endMs == null || it.endMs > nowMs }
    .sortedWith(compareBy({ -it.level }, { it.startMs }))

// "from 14:00", or "until tomorrow 06:00" when it has started.
fun Warning.timing(nowMs: Long, utcOffsetSeconds: Int): String? = when {
    startMs > nowMs -> "from ${dayAndTime(startMs, nowMs, utcOffsetSeconds)}"
    endMs != null -> "until ${dayAndTime(endMs, nowMs, utcOffsetSeconds)}"
    else -> null
}

fun dayAndTime(ms: Long, nowMs: Long, utcOffsetSeconds: Int): String {
    val offset = ZoneOffset.ofTotalSeconds(utcOffsetSeconds)
    fun day(at: Long) = Instant.ofEpochMilli(at).atOffset(offset).toLocalDate()
    val time = formatTime(ms, utcOffsetSeconds)
    return when (day(ms).toEpochDay() - day(nowMs).toEpochDay()) {
        0L -> time
        1L -> "tomorrow $time"
        -1L -> "yesterday $time"
        else -> "${day(ms).format(WEEKDAY)} $time"
    }
}

fun warningLine(forecast: Forecast, nowMs: Long): String? {
    val soon = forecast.warningsAt(nowMs).filter { it.startMs < nowMs + DAY_MS }
    val first = soon.firstOrNull() ?: return null
    val timing = first.timing(nowMs, forecast.utcOffsetSeconds)
    val more = if (soon.size > 1) ", and ${soon.size - 1} more" else ""
    return "${first.by}: ${listOfNotNull(first.title, timing).joinToString(" ")}$more"
}

// Only when it's extreme, and no official warning says so already.
fun windLine(forecast: Forecast, nowMs: Long, imperial: Boolean): String? {
    if (forecast.warningsAt(nowMs).any { it.startMs < nowMs + DAY_MS && WINDY.containsMatchIn(it.title) }) return null
    val worst = forecast.worstGust(nowMs) ?: return null
    if (worst.kmh < EXTREME_KMH) return null
    val speed = if (imperial) "${rounded(worst.kmh / KM_PER_MILE)} mph" else "${rounded(worst.kmh)} km/h"
    val advice = if (worst.kmh >= DANGEROUS_KMH) "Better stay inside." else "Too windy for an umbrella."
    return "Gusts up to $speed around ${formatTime(worst.atMs, forecast.utcOffsetSeconds)}. $advice"
}

private fun Forecast.worstGust(nowMs: Long): Gust? {
    val horizon = horizon(nowMs)
    return gusts.filter { it.atMs > nowMs && it.atMs <= horizon }.maxByOrNull { it.kmh }
}

internal fun Forecast.tooWindy(nowMs: Long): Boolean = (worstGust(nowMs)?.kmh ?: 0.0) >= EXTREME_KMH

private fun rounded(speed: Double) = (speed / 5).roundToInt() * 5
