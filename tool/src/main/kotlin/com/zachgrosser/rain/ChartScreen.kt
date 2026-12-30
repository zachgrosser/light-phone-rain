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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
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
import kotlin.math.sin
import kotlin.random.Random
import kotlinx.coroutines.channels.Channel

private const val HOUR_MS = 3_600_000L
private const val HOURS_SHOWN = 6
private const val HOURS_AHEAD = 24
private const val RAIN_SECONDS = 9f

// in grid units
private const val SCALE_WIDTH = 4f
private const val HOURS_HEIGHT = 3.2f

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
            Box(modifier = Modifier.weight(1f).fillMaxWidth().padding(vertical = unit)) {
                Scale(modifier = Modifier.fillMaxSize().padding(bottom = HOURS_HEIGHT.gridUnitsAsDp()))
                BoxWithConstraints(modifier = Modifier.fillMaxSize().padding(start = SCALE_WIDTH.gridUnitsAsDp())) {
                    val hour = maxWidth / HOURS_SHOWN
                    Box(modifier = Modifier.fillMaxSize().horizontalScroll(scroll)) {
                        Chart(
                            timeline = timeline,
                            forecast = forecast,
                            fromMs = nowMs,
                            toMs = endMs,
                            imperial = imperial,
                            scroll = scroll,
                            modifier = Modifier.width(hour * ((endMs - nowMs) / HOUR_MS.toFloat())).fillMaxHeight(),
                        )
                    }
                }
            }
            LightText(
                text = if (fromMs == nowMs && endMs > toMs) {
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

// Stays put while the hours scroll.
@Composable
private fun Scale(modifier: Modifier = Modifier) {
    val color = LightThemeTokens.colors.contentSecondary
    Box(modifier = modifier) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            var y = size.height
            for (level in LEVELS) {
                y -= size.height * level
                if (y > 1) drawLine(color.copy(alpha = 0.5f), Offset(0f, y), Offset(10.dp.toPx(), y), 1.dp.toPx())
            }
        }
        Column(modifier = Modifier.fillMaxHeight()) {
            for ((name, level) in listOf("Light", "Medium", "Heavy").zip(LEVELS).reversed()) {
                Box(modifier = Modifier.weight(level), contentAlignment = Alignment.CenterStart) {
                    LightText(text = name, variant = LightTextVariant.Detail, lighten = true)
                }
            }
        }
    }
}

// The same kind of weather, and either all worth mentioning or not.
private data class Stretch(val kind: Kind, val counts: Boolean, val fromMs: Long, val toMs: Long)

@Composable
private fun Chart(
    timeline: List<Period>,
    forecast: Forecast,
    fromMs: Long,
    toMs: Long,
    imperial: Boolean,
    scroll: ScrollState,
    modifier: Modifier = Modifier,
) {
    val colors = LightThemeTokens.colors
    val zone = ZoneOffset.ofTotalSeconds(forecast.utcOffsetSeconds)
    val firstHour = Instant.ofEpochMilli(fromMs).atOffset(zone).withMinute(0).withSecond(0).withNano(0).plusHours(1)
    val hours = generateSequence(firstHour) { it.plusHours(1) }
        .takeWhile { it.toInstant().toEpochMilli() < toMs }.toList()
    val stretches = remember(timeline) {
        timeline.fold(emptyList<Stretch>()) { all, step ->
            val last = all.lastOrNull()
            if (last?.kind == step.kind && last.counts == step.counts) all.dropLast(1) + last.copy(toMs = step.endMs)
            else all + Stretch(step.kind, step.counts, step.startMs, step.endMs)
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
                drawLine(colors.contentSecondary.copy(alpha = 0.35f), Offset(at, 0f), Offset(at, size.height), line)
            }
            if (timeline.isEmpty()) return@Canvas
            val edges = listOf(0f) + timeline.map { x(it.endMs) }
            val wetness = timeline.map { if (it.counts) 2 else if (it.mm > 0) 1 else 0 }
            val points = curvePoints(edges, timeline.map { levelOf(it) }, wetness)
            val smooth = SmoothLine(points)
            val still = (fallen / RAIN_SECONDS).coerceIn(0f, 1f)
            // slows to a stop, and goes on when the reader moves through the hours
            val phase = (1 - (1 - still) * (1 - still)) * 3.2f + scroll.value / size.height * 0.8f
            val shown = scroll.value.toFloat()..(scroll.value + scroll.viewportSize).toFloat()
            val ripple = 1.5.dp.toPx() * (1 - still)
            fun surface(at: Float): Float {
                val level = smooth.at(at)
                val wave = sin(at / 9.dp.toPx() + fallen * 5) * ripple * (level * 8).coerceAtMost(1f)
                return size.height * (1 - level) + wave
            }
            stretches.forEach { stretch ->
                val left = maxOf(x(stretch.fromMs), shown.start)
                val right = minOf(x(stretch.toMs), shown.endInclusive)
                if (right <= left) return@forEach
                val snow = stretch.kind == Kind.Snow
                val strength = if (stretch.counts) 1f else 0.45f
                val step = 2.dp.toPx()
                val across = generateSequence(left) { it + step }.takeWhile { it < right }.toList() + right
                fun trace(depth: Float) = Path().apply {
                    across.forEachIndexed { i, at ->
                        val y = size.height - (size.height - surface(at)) * depth
                        if (i == 0) moveTo(at, y) else lineTo(at, y)
                    }
                }
                val top = trace(1f)
                if (snow) {
                    val bank = Path().apply {
                        addPath(top)
                        lineTo(right, size.height)
                        lineTo(left, size.height)
                        close()
                    }
                    drawPath(bank, colors.content.copy(alpha = if (stretch.counts) 0.92f else 0.3f))
                } else {
                    // deeper water is darker
                    for (depth in 1..4) {
                        drawPath(trace(1 - depth * 0.2f), colors.content.copy(alpha = (0.5f - depth * 0.09f) * strength), style = Stroke(line))
                    }
                    drawPath(top, colors.content.copy(alpha = strength), style = Stroke(2.dp.toPx(), join = StrokeJoin.Round))
                }
                if (snow) {
                    hours.map { x(it.toInstant().toEpochMilli()) }.filter { it in left..right }.forEach {
                        drawLine(colors.background.copy(alpha = 0.7f), Offset(it, surface(it)), Offset(it, size.height), line)
                    }
                }
                fall(left, right, phase, snow, colors.content.copy(alpha = strength), smooth, ::surface)
            }
            stretches.filter { it.kind == Kind.Thunder && it.counts }.forEach { stretch ->
                val peak = points
                    .filter { it.x in x(stretch.fromMs)..x(stretch.toMs) }
                    .maxByOrNull { it.level } ?: return@forEach
                bolt(colors.content, Offset(peak.x, surface(peak.x)))
            }
            drawLine(colors.content, Offset(0f, size.height), Offset(size.width, size.height), line)
        }
        BoxWithConstraints(modifier = Modifier.fillMaxWidth().height(HOURS_HEIGHT.gridUnitsAsDp())) {
            val wide = maxWidth
            val hourWide = wide * (HOUR_MS / (toMs - fromMs).toFloat())
            hours.forEach { hour ->
                val ms = hour.toInstant().toEpochMilli()
                // too close to an edge to fit
                if (ms - fromMs < HOUR_MS / 2 || toMs - ms < HOUR_MS / 2) return@forEach
                val share = (ms - fromMs).toFloat() / (toMs - fromMs)
                Column(
                    modifier = Modifier
                        .offset(x = wide * share - hourWide / 2)
                        .width(hourWide)
                        // fades out instead of being cut off at the edge
                        .graphicsLayer {
                            val at = (wide * share).toPx() - scroll.value
                            val room = minOf(at, scroll.viewportSize - at) / (hourWide / 2).toPx()
                            alpha = ((room - 0.5f) * 3).coerceIn(0f, 1f)
                        },
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Spacer(modifier = Modifier.height(2.dp))
                    LightText(
                        text = if (hour.hour == 0) hour.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.ENGLISH) else formatTime(ms, forecast.utcOffsetSeconds),
                        variant = LightTextVariant.Detail,
                        maxLines = 1,
                    )
                    // only when it changes
                    val before = degrees[ms - HOUR_MS].takeIf { ms - HOUR_MS - fromMs >= HOUR_MS / 2 }
                    LightText(
                        text = degrees[ms]?.takeIf { it != before }?.let { "$it°" }.orEmpty(),
                        variant = LightTextVariant.Detail,
                        lighten = true,
                    )
                }
            }
        }
    }
}

// Drops or flakes on their way down to the line. The heavier it is, the more there are.
private fun DrawScope.fall(
    left: Float,
    right: Float,
    phase: Float,
    snow: Boolean,
    color: Color,
    line: SmoothLine,
    surface: (Float) -> Float,
) {
    val apart = (if (snow) 5f else 2.5f).dp.toPx()
    for (column in (left / apart).toInt()..(right / apart).toInt()) {
        val dice = Random(column)
        val x = (column + dice.nextFloat()) * apart
        val turn = dice.nextFloat()
        val start = dice.nextFloat()
        val speed = 0.8f + dice.nextFloat() * 0.4f
        if (x < left || x > right) continue
        val level = line.at(x)
        if (level <= 0f || turn > 0.12f + level * 0.88f) continue
        val ground = surface(x)
        val part = (start + phase * speed * if (snow) 0.35f else 1f) % 1f
        if (snow) {
            val y = part * ground
            drawCircle(color.copy(alpha = color.alpha * 0.8f), (1f + start * 0.8f).dp.toPx(), Offset(x + sin(part * 9 + start * 6) * apart, y))
            continue
        }
        val long = (6 + level * 16).dp.toPx()
        val y = part * (ground + long) - long
        // the last bit of the way is the splash
        if (y + long > ground) {
            val out = 2.dp.toPx() + (y + long - ground) / long * 3.dp.toPx()
            val up = ground - 3.dp.toPx()
            drawLine(color, Offset(x - out, up), Offset(x - out - 1.5.dp.toPx(), up - 1.5.dp.toPx()), 1.dp.toPx(), StrokeCap.Round)
            drawLine(color, Offset(x + out, up), Offset(x + out + 1.5.dp.toPx(), up - 1.5.dp.toPx()), 1.dp.toPx(), StrokeCap.Round)
        }
        drawLine(
            color.copy(alpha = color.alpha * 0.65f),
            Offset(x, y.coerceAtLeast(0f)),
            Offset(x, minOf(y + long, ground)),
            1.dp.toPx(),
            StrokeCap.Round,
        )
    }
}

// From the top of the chart to the water.
private fun DrawScope.bolt(color: Color, tip: Offset) {
    val lean = (tip.y * 0.08f).coerceIn(4.dp.toPx(), 14.dp.toPx())
    val points = listOf(2.2f to 0f, 0.6f to 0.38f, 2f to 0.42f, 0.3f to 0.72f, 1.4f to 0.75f, 0f to 1f)
        .map { (across, down) -> Offset(tip.x + across * lean, tip.y * down) }
    val path = Path().apply { points.forEachIndexed { i, at -> if (i == 0) moveTo(at.x, at.y) else lineTo(at.x, at.y) } }
    drawPath(path, color, style = Stroke(2.5.dp.toPx(), join = StrokeJoin.Round, cap = StrokeCap.Round))
}
