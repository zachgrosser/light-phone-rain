package com.zachgrosser.rain

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

// Less than this in an hour is a few drops, not rain.
private const val WET_MM_IN_HOUR = 0.2

// Smaller differences than these aren't worth mentioning.
private const val NOTICEABLE_DEGREES_C = 1.5
internal const val NOTICEABLE_MM = 0.5
internal const val NOTICEABLE_RATIO = 1.5

data class Spell(val startMs: Long, val endMs: Long)

data class Day(val hours: List<Period>, val lowC: Double, val highC: Double) {
    val mm: Double get() = hours.sumOf { it.mm }
    val spells: List<Spell> get() = hours.filter { it.mm >= WET_MM_IN_HOUR }.fold(emptyList()) { spells, hour ->
        val last = spells.lastOrNull()
        if (last?.endMs == hour.startMs) spells.dropLast(1) + last.copy(endMs = hour.endMs)
        else spells + Spell(hour.startMs, hour.endMs)
    }
}

// today is null if the forecast doesn't cover all of it.
data class Yesterday(val day: Day, val today: Day?)

fun yesterday(forecast: Forecast, nowMs: Long): Yesterday? {
    val today = Instant.ofEpochMilli(nowMs).atOffset(ZoneOffset.ofTotalSeconds(forecast.utcOffsetSeconds)).toLocalDate()
    return forecast.day(today.minusDays(1))?.let { Yesterday(it, forecast.day(today)) }
}

private fun Forecast.day(date: LocalDate): Day? {
    val offset = ZoneOffset.ofTotalSeconds(utcOffsetSeconds)
    val start = date.atStartOfDay().toInstant(offset).toEpochMilli()
    val end = date.plusDays(1).atStartOfDay().toInstant(offset).toEpochMilli()
    val rain = hours.filter { it.startMs >= start && it.endMs <= end }.sortedBy { it.startMs }
    val degrees = temperatures.filter { it.atMs in start until end }.map { it.celsius }
    if (rain.size < 24 || degrees.size < 24) return null
    return Day(rain, degrees.min(), degrees.max())
}

fun Day.rainSummary(utcOffsetSeconds: Int, imperial: Boolean): Summary {
    val spells = spells
    val wetHours = hours.count { it.mm >= WET_MM_IN_HOUR }
    if (wetHours == 0) return Summary(if (mm < WET_MM_IN_HOUR) "Dry" else "Barely any rain", null)
    val range = "${formatTime(spells.first().startMs, utcOffsetSeconds)}–${formatTime(spells.last().endMs, utcOffsetSeconds)}"
    val headline = when {
        wetHours == hours.size -> "Rain all day"
        spells.size == 1 -> "Rain $range"
        else -> "On and off $range"
    }
    return Summary(headline, "${formatRain(mm, imperial)} over $wetHours ${if (wetHours == 1) "hour" else "hours"}")
}

fun Day.temperatureRange(imperial: Boolean): String {
    val low = degrees(lowC, imperial)
    val high = degrees(highC, imperial)
    return if (low == high) "$high°" else "$low° to $high°"
}

// How today compares, like "3° colder, with less rain".
fun Yesterday.comparison(imperial: Boolean): String? {
    val today = today ?: return null
    val warmer = today.highC - day.highC
    val size = (abs(warmer) * if (imperial) 1.8 else 1.0).roundToInt()
    val temperature = when {
        abs(warmer) < NOTICEABLE_DEGREES_C -> "About the same temperature"
        warmer > 0 -> "$size° warmer"
        else -> "$size° colder"
    }
    val before = day.mm
    val now = today.mm
    val falling = if ((day.hours + today.hours).weather().kind == Kind.Snow) "snow" else "rain"
    val rain = when {
        before < NOTICEABLE_MM && now < NOTICEABLE_MM -> null
        now - before >= NOTICEABLE_MM && now >= before * NOTICEABLE_RATIO -> "more $falling"
        before - now >= NOTICEABLE_MM && before >= now * NOTICEABLE_RATIO -> "less $falling"
        else -> "about as much $falling"
    }
    return if (rain == null) temperature else "$temperature, with $rain"
}

internal fun degrees(celsius: Double, imperial: Boolean): Int =
    (if (imperial) celsius * 1.8 + 32 else celsius).roundToInt()

private fun formatRain(mm: Double, imperial: Boolean): String =
    if (imperial) String.format(Locale.ROOT, "%.2f in", mm / 25.4) else String.format(Locale.ROOT, "%.1f mm", mm)
