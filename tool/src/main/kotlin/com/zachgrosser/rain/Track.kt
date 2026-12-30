package com.zachgrosser.rain

import java.time.Instant
import java.time.ZoneOffset

private const val HOUR_MS = 3_600_000L
private const val HOURS_BEFORE = 3
private const val HOURS_AFTER = 34
private const val MOST_AHEAD = 18f

// The forecast as the charts use it. Time is in hours, counted from a whole hour a little before now.
class Track(private val forecast: Forecast, val nowMs: Long, imperial: Boolean) {
    class Stretch(val kind: Kind, val counts: Boolean, val from: Float, val to: Float)
    class Sky(val from: Int, val to: Int, val daylight: Boolean)

    private val zone = ZoneOffset.ofTotalSeconds(forecast.utcOffsetSeconds)
    private val startMs = Instant.ofEpochMilli(nowMs).atOffset(zone)
        .withMinute(0).withSecond(0).withNano(0).minusHours(HOURS_BEFORE.toLong()).toInstant().toEpochMilli()

    val steps: List<Period> = run {
        val untilMs = startMs + HOURS_AFTER * HOUR_MS
        val before = forecast.hours.sortedBy { it.startMs }.mapNotNull { it.between(startMs, nowMs) }
        before + forecast.timeline(nowMs, untilMs)
    }
    val now = hoursAt(nowMs)
    val southern = forecast.latitude < 0
    val end = steps.lastOrNull()?.let { hoursAt(it.endMs) } ?: now
    val furthest = (end - now - 6).coerceIn(0f, MOST_AHEAD)

    private val edges = FloatArray(steps.size + 1) { if (it < steps.size) hoursAt(steps[it].startMs) else end }
    private val line = SmoothLine(
        curvePoints(edges.asList(), steps.map(::levelOf), steps.map { if (it.counts) 2 else if (it.mm > 0) 1 else 0 }),
    )
    private val temperatures = forecast.temperatures.associate { it.atMs to "${degrees(it.celsius, imperial)}°" }
    private val daylight = forecast.hours.associate { it.startMs to it.daylight }

    val stretches: List<Stretch> = steps.fold(emptyList()) { all, step ->
        val last = all.lastOrNull()
        val to = hoursAt(step.endMs)
        if (last?.kind == step.kind && last.counts == step.counts) all.dropLast(1) + Stretch(last.kind, last.counts, last.from, to)
        else all + Stretch(step.kind, step.counts, hoursAt(step.startMs), to)
    }

    // the worst moment of every thunderstorm
    val strikes: List<Float> = stretches.filter { it.kind == Kind.Thunder && it.counts }.map { storm ->
        generateSequence(storm.from) { it + 0.1f }.takeWhile { it < storm.to }.maxBy(::level)
    }

    // where it stays dry, split where day turns to night
    val clear: List<Sky> = (0 until end.toInt())
        .filter { hour -> steps.none { it.mm > 0 && hoursAt(it.startMs) < hour + 1 && hoursAt(it.endMs) > hour } }
        .fold(emptyList()) { all, hour ->
            val last = all.lastOrNull()
            val day = isDay(hour.toFloat())
            if (last != null && last.to == hour && last.daylight == day) all.dropLast(1) + Sky(last.from, hour + 1, day)
            else all + Sky(hour, hour + 1, day)
        }

    private fun hoursAt(ms: Long) = (ms - startMs) / HOUR_MS.toFloat()

    // to the nearest five minutes, so the words don't change with every frame
    fun msAt(hours: Float): Long = if (hours <= now) nowMs else (startMs + (hours * HOUR_MS).toLong() + 150_000) / 300_000 * 300_000

    fun level(hours: Float): Float = if (hours < 0 || hours >= end) 0f else line.at(hours).coerceAtLeast(0f)

    fun step(hours: Float): Period? {
        if (steps.isEmpty() || hours < edges.first() || hours >= end) return null
        val found = edges.binarySearch(hours)
        return steps.getOrNull(if (found >= 0) found else -found - 2)
    }

    fun counts(hours: Float) = step(hours)?.counts == true

    fun kind(hours: Float) = step(hours)?.kind ?: Kind.Rain

    fun time(hour: Int): String = formatTime(startMs + hour * HOUR_MS, forecast.utcOffsetSeconds)

    // 0 to 23, for the place's own clock
    fun hourOfDay(hour: Int): Int = Instant.ofEpochMilli(startMs + hour * HOUR_MS).atOffset(zone).hour

    fun temperature(hour: Int): String = temperatures[startMs + hour * HOUR_MS].orEmpty()

    fun moonAt(hours: Float): Float = moonPhase(startMs + (hours * HOUR_MS).toLong())

    fun isDay(hours: Float): Boolean = daylight[startMs + hours.toInt() * HOUR_MS] ?: true
}
