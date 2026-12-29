package com.zachgrosser.rain

import android.view.KeyEvent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.unit.dp
import com.thelightphone.sdk.SealedLightActivity
import com.thelightphone.sdk.SimpleLightScreen
import com.thelightphone.sdk.ui.LightText
import com.thelightphone.sdk.ui.LightTextVariant
import com.thelightphone.sdk.ui.LightThemeTokens
import com.thelightphone.sdk.ui.LightTopBar
import com.thelightphone.sdk.ui.LightTopBarCenter
import com.thelightphone.sdk.ui.gridUnitsAsDp
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.abs
import kotlin.math.sqrt
import kotlinx.coroutines.channels.Channel

private const val HOUR_MS = 3_600_000L
private const val HOURS_SHOWN = 6
private const val HOURS_AHEAD = 24
private const val RAIN_SECONDS = 9f

// what the Light Phone III sends when the wheel turns
private const val WHEEL_UP = 317
private const val WHEEL_DOWN = 318

class ChartScreen(
    sealedActivity: SealedLightActivity,
    private val forecast: Forecast,
    private val nowMs: Long,
    private val imperial: Boolean,
) : SimpleLightScreen<Unit>(sealedActivity) {
    // half hours to move, later is positive
    private val turns = Channel<Int>(Channel.UNLIMITED)

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        when (keyCode) {
            WHEEL_UP -> turns.trySend(-1)
            WHEEL_DOWN -> turns.trySend(1)
            else -> return false
        }
        return true
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent) = keyCode == WHEEL_UP || keyCode == WHEEL_DOWN

    @Composable
    override fun Content() {
        val scroll = remember { ScrollState(0) }
        LaunchedEffect(Unit) {
            for (turn in turns) {
                var steps = turn
                while (true) steps += turns.tryReceive().getOrNull() ?: break
                scroll.animateScrollBy(steps * scroll.viewportSize / (HOURS_SHOWN * 2f))
            }
        }
        DrizzleTheme { ChartContent(forecast, nowMs, imperial, scroll, onBack = { goBack() }) }
    }
}

@Composable
fun ChartContent(forecast: Forecast, nowMs: Long, imperial: Boolean, scroll: ScrollState, onBack: () -> Unit) {
    val unit = 1f.gridUnitsAsDp()
    val lastMs = forecast.hours.maxOfOrNull { it.endMs } ?: nowMs
    val endMs = minOf(nowMs + HOURS_AHEAD * HOUR_MS, lastMs).coerceAtLeast(nowMs + HOURS_SHOWN * HOUR_MS)
    val timeline = remember(forecast, nowMs) { forecast.timeline(nowMs, endMs) }
    // to the nearest five minutes, so the words don't change with every pixel
    val fromMs by remember(nowMs) {
        derivedStateOf {
            val hours = if (scroll.viewportSize == 0) 0f else scroll.value * HOURS_SHOWN / scroll.viewportSize.toFloat()
            if (hours == 0f) nowMs else (nowMs + (hours * HOUR_MS).toLong()) / 300_000 * 300_000
        }
    }
    val toMs = minOf(fromMs + HOURS_SHOWN * HOUR_MS, endMs)
    val offset = forecast.utcOffsetSeconds

    Column(modifier = Modifier.fillMaxSize()) {
        LightTopBar(leftButton = backButton(onBack), center = LightTopBarCenter.Text("Next hours"))
        Column(modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = unit)) {
            val summary = chartSummary(forecast, timeline, fromMs, toMs, imperial)
            LightText(
                text = "${dayName(fromMs, nowMs, offset)}${formatTime(fromMs, offset)} to ${formatTime(toMs, offset)}",
                variant = LightTextVariant.Detail,
                lighten = true,
                modifier = Modifier.padding(top = unit),
            )
            LightText(text = summary.headline, variant = LightTextVariant.Heading, maxLines = 2)
            LightText(text = summary.detail.orEmpty(), variant = LightTextVariant.Detail)
            BoxWithConstraints(modifier = Modifier.weight(1f).fillMaxWidth().padding(vertical = unit)) {
                val hour = maxWidth / HOURS_SHOWN
                Box(modifier = Modifier.fillMaxSize().horizontalScroll(scroll)) {
                    Chart(
                        timeline = timeline,
                        forecast = forecast,
                        fromMs = nowMs,
                        toMs = endMs,
                        imperial = imperial,
                        modifier = Modifier.width(hour * ((endMs - nowMs) / HOUR_MS.toFloat())).fillMaxHeight(),
                    )
                }
            }
            LightText(
                text = if (scroll.value == 0 && scroll.maxValue > 0) {
                    "Turn the wheel or drag to look further ahead"
                } else {
                    "Updated ${formatTime(forecast.fetchedAtMs, offset)}" + if (forecast.fromRadar) ", KNMI radar" else ""
                },
                variant = LightTextVariant.Detail,
                lighten = true,
                modifier = Modifier.padding(bottom = unit),
            )
        }
    }
}

private fun dayName(ms: Long, nowMs: Long, utcOffsetSeconds: Int): String {
    fun date(at: Long) = Instant.ofEpochMilli(at).atOffset(ZoneOffset.ofTotalSeconds(utcOffsetSeconds)).toLocalDate()
    return if (date(ms) == date(nowMs)) "" else "Tomorrow, "
}

// Higher is heavier. The square root keeps light rain visible next to a downpour.
private fun height(period: Period): Float = sqrt(period.mmPerHour / if (period.kind == Kind.Snow) 3 else 8).coerceIn(0.0, 1.0).toFloat()

@Composable
private fun Chart(
    timeline: List<Period>,
    forecast: Forecast,
    fromMs: Long,
    toMs: Long,
    imperial: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = LightThemeTokens.colors
    val zone = ZoneOffset.ofTotalSeconds(forecast.utcOffsetSeconds)
    val firstHour = Instant.ofEpochMilli(fromMs).atOffset(zone).withMinute(0).withSecond(0).withNano(0).plusHours(1)
    val hours = generateSequence(firstHour) { it.plusHours(1) }
        .takeWhile { it.toInstant().toEpochMilli() < toMs }.toList()
    // stretches of the same kind of weather
    val kinds = remember(timeline) {
        timeline.fold(emptyList<Triple<Kind, Long, Long>>()) { runs, step ->
            val last = runs.lastOrNull()
            if (last?.first == step.kind) runs.dropLast(1) + last.copy(third = step.endMs)
            else runs + Triple(step.kind, step.startMs, step.endMs)
        }
    }
    var fallen by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(Unit) {
        val start = withFrameNanos { it }
        while (fallen < RAIN_SECONDS) withFrameNanos { fallen = (it - start) / 1e9f }
    }
    val degrees = forecast.temperatures.associate { it.atMs to degrees(it.celsius, imperial) }

    Column(modifier = modifier) {
        Canvas(modifier = Modifier.weight(1f).fillMaxWidth()) {
            fun x(ms: Long) = (ms - fromMs).toFloat() / (toMs - fromMs) * size.width
            val line = 1.dp.toPx()
            hours.forEach {
                val at = x(it.toInstant().toEpochMilli())
                drawLine(colors.contentSecondary.copy(alpha = 0.3f), Offset(at, 0f), Offset(at, size.height), line)
            }
            val points = timeline.map { x((it.startMs + it.endMs) / 2) to height(it) }
            val ends = listOfNotNull(points.firstOrNull()?.copy(first = 0f)) + points +
                listOfNotNull(points.lastOrNull()?.copy(first = size.width))
            val across = ends.map { it.first }
            val top = 2.dp.toPx()
            val down = ends.map { size.height - it.second * (size.height - top) }
            val slopes = smoothSlopes(across, down)
            val curve = Path()
            across.indices.forEach { i ->
                if (i == 0) {
                    curve.moveTo(across[0], down[0])
                } else {
                    val third = (across[i] - across[i - 1]) / 3
                    curve.cubicTo(
                        across[i - 1] + third, down[i - 1] + third * slopes[i - 1],
                        across[i] - third, down[i] - third * slopes[i],
                        across[i], down[i],
                    )
                }
            }
            val area = Path().apply {
                addPath(curve)
                lineTo(size.width, size.height)
                lineTo(0f, size.height)
                close()
            }
            clipPath(area) {
                kinds.forEach { (kind, from, to) ->
                    clipRect(left = x(from), right = x(to)) {
                        if (kind == Kind.Snow) flakes(colors.content, fallen) else streaks(colors.content, fallen)
                    }
                }
            }
            kinds.filter { it.first == Kind.Thunder }.forEach { (_, from, to) ->
                val middle = x((from + to) / 2)
                val nearest = across.indices.minBy { abs(across[it] - middle) }
                bolt(colors.content, Offset(middle, down[nearest] - 8.dp.toPx()))
            }
            drawPath(curve, colors.content, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
            drawLine(colors.content, Offset(0f, size.height), Offset(size.width, size.height), line)
        }
        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            val wide = maxWidth
            hours.forEach {
                val ms = it.toInstant().toEpochMilli()
                val share = (ms - fromMs).toFloat() / (toMs - fromMs)
                // too close to the edge to fit
                if (toMs - ms < HOUR_MS / 2) return@forEach
                Column(modifier = Modifier.offset(x = wide * share)) {
                    Spacer(modifier = Modifier.height(2.dp))
                    LightText(
                        text = if (it.hour == 0) it.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.ENGLISH) else formatTime(ms, forecast.utcOffsetSeconds),
                        variant = LightTextVariant.Detail,
                    )
                    LightText(
                        text = degrees[ms]?.let { value -> "$value°" }.orEmpty(),
                        variant = LightTextVariant.Detail,
                        lighten = true,
                    )
                }
            }
        }
    }
}

// Rows of short lines that fall together, slowing to a stop.
private fun DrawScope.streaks(color: Color, seconds: Float) {
    val apart = 6.dp.toPx()
    val long = 7.dp.toPx()
    val row = 14.dp.toPx()
    val left = (RAIN_SECONDS - seconds).coerceAtLeast(0f) / RAIN_SECONDS
    val fallen = 260.dp.toPx() * (1 - left * left)
    for (column in 0..(size.width / apart).toInt()) {
        val x = (column + 0.5f) * apart
        // neighbours start at different heights, or it looks like a grid
        var y = (fallen + (column * 7 % 13) / 13f * row) % row - row
        while (y < size.height) {
            drawLine(color.copy(alpha = 0.55f), Offset(x, y), Offset(x, y + long), 1.dp.toPx(), StrokeCap.Round)
            y += row
        }
    }
}

private fun DrawScope.flakes(color: Color, seconds: Float) {
    val apart = 9.dp.toPx()
    val left = (RAIN_SECONDS - seconds).coerceAtLeast(0f) / RAIN_SECONDS
    val fallen = 60.dp.toPx() * (1 - left * left)
    for (column in 0..(size.width / apart).toInt()) {
        var y = (fallen + (column * 7 % 13) / 13f * apart) % apart - apart
        while (y < size.height) {
            drawCircle(color.copy(alpha = 0.7f), 1.2.dp.toPx(), Offset((column + 0.5f) * apart, y))
            y += apart
        }
    }
}

// A small lightning bolt whose tip is at the given point.
private fun DrawScope.bolt(color: Color, tip: Offset) {
    val unit = 4.dp.toPx()
    val points = listOf(Offset(1f, -5f), Offset(-1f, -2.3f), Offset(1f, -2.3f), Offset.Zero)
    points.zipWithNext { a, b -> drawLine(color, tip + a * unit, tip + b * unit, 2.dp.toPx(), StrokeCap.Round) }
}
