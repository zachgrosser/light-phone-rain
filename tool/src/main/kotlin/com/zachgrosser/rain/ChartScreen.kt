package com.zachgrosser.rain

import android.view.KeyEvent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import com.thelightphone.sdk.SealedLightActivity
import com.thelightphone.sdk.SimpleLightScreen
import com.thelightphone.sdk.ui.LightBarButton
import com.thelightphone.sdk.ui.LightText
import com.thelightphone.sdk.ui.LightTextVariant
import com.thelightphone.sdk.ui.LightThemeTokens
import com.thelightphone.sdk.ui.LightTopBar
import com.thelightphone.sdk.ui.LightTopBarCenter
import com.thelightphone.sdk.ui.gridUnitsAsDp
import com.thelightphone.sdk.ui.lightClickable
import java.time.Instant
import java.time.ZoneOffset
import kotlin.math.abs
import kotlin.math.sin
import kotlinx.coroutines.flow.first

private const val HOUR_MS = 3_600_000L
private const val WINDOW_HOURS = 6
private const val MOVING_SECONDS = 9f
private const val SLOW_FRAME_NANOS = 30_000_000L

// what the Light Phone III sends when the wheel turns
private const val WHEEL_UP = 317
private const val WHEEL_DOWN = 318

// hoursWide is how far a drag across the whole screen goes
enum class ChartView(val label: String, val hoursWide: Float, val mate: Mate? = null) {
    Dog("dog", 7.7f, Mate.Dog),
    Heron("heron", 7.7f, Mate.Heron),
    Clock("clock", 7f),
    Window("window", 6f);

    val next: ChartView get() = entries[(ordinal + 1) % entries.size]

    // null once every view has been shown: then it's the main screen's turn
    fun nextInRound(first: ChartView): ChartView? = next.takeIf { it != first }
}

class ChartScreen(
    sealedActivity: SealedLightActivity,
    private val forecast: Forecast,
    private val nowMs: Long,
    private val imperial: Boolean,
    private var firstView: ChartView,
    private val onView: (ChartView) -> Unit,
) : SimpleLightScreen<Unit>(sealedActivity) {
    private val track = Track(forecast, nowMs, imperial)
    private val motion = Motion(track)
    private var view by mutableStateOf(firstView)

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        when (keyCode) {
            WHEEL_UP -> motion.moveBy(-0.5f)
            WHEEL_DOWN -> motion.moveBy(0.5f)
            else -> return false
        }
        return true
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent) = keyCode == WHEEL_UP || keyCode == WHEEL_DOWN

    @Composable
    override fun Content() {
        LaunchedEffect(Unit) { motion.run() }
        RainTheme {
            ChartContent(
                forecast = forecast,
                track = track,
                motion = motion,
                imperial = imperial,
                view = view,
                onNextView = {
                    view = view.next
                    firstView = view
                    onView(view)
                    motion.restart()
                },
                // Taps don't change the remembered view, or the round would skip the others next time.
                onTap = {
                    val next = view.nextInRound(firstView)
                    if (next == null) {
                        goBack()
                    } else {
                        view = next
                        motion.restart()
                    }
                },
                onBack = { goBack() },
            )
        }
    }
}

// Where the reader is, and everything that moves. Android's animations can be switched off on a Light Phone,
// so this counts the frames itself.
class Motion(private val track: Track) {
    private var wanted by mutableFloatStateOf(0f)
    private var left by mutableFloatStateOf(MOVING_SECONDS)
    var ahead by mutableFloatStateOf(0f)
        private set
    private var open by mutableFloatStateOf(if (track.counts(track.now)) 1f else 0f)
    private var flipped by mutableFloatStateOf(if (stormy()) 1f else 0f)
    private var stride by mutableFloatStateOf(STANDING)

    // slows down to a stop, and goes on when the reader moves through the hours
    val moved: Float get() {
        val still = left / MOVING_SECONDS
        return (1 - still * still) * 5 + ahead * 0.9f
    }

    val pose: Pose get() = Pose(open, flipped, stride, sin(left * 13) * left / MOVING_SECONDS)

    fun moveBy(hours: Float): Float {
        val before = wanted
        wanted = (wanted + hours).coerceIn(0f, track.furthest)
        return wanted - before
    }

    fun restart() {
        left = MOVING_SECONDS
    }

    suspend fun run() {
        while (true) {
            var last = withFrameNanos { it }
            while (left > 0 || ahead != wanted || settling) {
                withFrameNanos { now ->
                    // rain on its own doesn't need every frame
                    if (ahead == wanted && !settling && now - last < SLOW_FRAME_NANOS) return@withFrameNanos
                    step(((now - last) / 1e9f).coerceAtMost(0.05f))
                    last = now
                }
            }
            snapshotFlow { left > 0 || ahead != wanted }.first { it }
        }
    }

    private var settling = false

    private fun step(seconds: Float) {
        left = (left - seconds).coerceAtLeast(0f)
        val before = ahead
        ahead = ease(ahead, wanted, seconds * 11, 0.002f)
        val at = track.now + ahead
        val openTo = if (track.counts(at)) 1f else 0f
        val flipTo = if (stormy()) 1f else 0f
        val strideTo = if (abs(ahead - before) > 0.0008f) 1f else STANDING
        open = ease(open, openTo, seconds * 9)
        flipped = ease(flipped, flipTo, seconds * 10)
        stride = ease(stride, strideTo, seconds * 7)
        settling = open != openTo || flipped != flipTo || stride != STANDING
    }

    private fun stormy(): Boolean {
        val at = track.now + ahead
        return track.counts(at) && track.kind(at) == Kind.Thunder && track.level(at) > LEVELS[0] + LEVELS[1]
    }

    private fun ease(from: Float, to: Float, part: Float, close: Float = 0.004f) =
        if (abs(to - from) < close) to else from + (to - from) * part.coerceAtMost(1f)

    private companion object {
        const val STANDING = 0.38f
    }
}

@Composable
private fun ChartContent(
    forecast: Forecast,
    track: Track,
    motion: Motion,
    imperial: Boolean,
    view: ChartView,
    onNextView: () -> Unit,
    onTap: () -> Unit,
    onBack: () -> Unit,
) {
    val colors = LightThemeTokens.colors
    val fromMs by remember(track) { derivedStateOf { track.msAt(track.now + motion.ahead) } }
    val offset = forecast.utcOffsetSeconds
    val time = if (fromMs == track.nowMs) "Now" else formatTime(fromMs, offset)
    val summary = when (view) {
        ChartView.Dog, ChartView.Heron -> walkWords(forecast, track.steps, fromMs)
        ChartView.Clock -> chartSummary(forecast, track.steps, fromMs, fromMs + CLOCK_HOURS * HOUR_MS, imperial)
        ChartView.Window -> chartSummary(forecast, track.steps, fromMs, fromMs + WINDOW_HOURS * HOUR_MS, imperial)
    }
    val title = when (view) {
        ChartView.Dog, ChartView.Heron -> dayName(fromMs, track.nowMs, offset) + time
        ChartView.Clock -> summary.headline
        ChartView.Window -> "Next hours"
    }
    val measurer = rememberTextMeasurer(cacheSize = 80)
    val textStyle = LightThemeTokens.typography.copy
    val pens = remember { Pens() }
    val unit = 1f.gridUnitsAsDp()
    var width by remember { mutableFloatStateOf(1f) }
    val drag = remember(view) {
        ScrollableState { pixels -> -motion.moveBy(-pixels / width * view.hoursWide) * width / view.hoursWide }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .onSizeChanged { width = it.width.toFloat().coerceAtLeast(1f) }
            .scrollable(drag, Orientation.Horizontal),
    ) {
        LightTopBar(
            leftButton = backButton(onBack),
            center = LightTopBarCenter.Text(title),
            rightButton = LightBarButton.Icon(
                painter = remember(view, colors) { ViewIcon(view.next, colors.content) },
                onClick = onNextView,
                contentDescription = "Show the ${view.next.label}",
            ),
        )
        Column(modifier = Modifier.weight(1f).fillMaxWidth().lightClickable(onClick = onTap)) {
            if (view != ChartView.Clock) {
                Column(modifier = Modifier.fillMaxWidth().padding(start = unit, end = unit, top = unit)) {
                    if (view == ChartView.Window) {
                        LightText(
                            text = "${dayName(fromMs, track.nowMs, offset)}${formatTime(fromMs, offset)} to ${formatTime(fromMs + WINDOW_HOURS * HOUR_MS, offset)}",
                            variant = LightTextVariant.Detail,
                            lighten = true,
                        )
                    }
                    LightText(text = summary.headline, variant = LightTextVariant.Heading, maxLines = 2)
                    LightText(
                        text = summary.detail.orEmpty(),
                        variant = if (view.mate != null) LightTextVariant.Fine else LightTextVariant.Detail,
                        lighten = view.mate != null,
                    )
                }
            }
            val step = track.step(track.now + (fromMs - track.nowMs) / HOUR_MS.toFloat())
            val weather = when {
                step == null || step.mm == 0.0 -> "Dry"
                step.counts -> listOf(step).weather().label
                else -> "A few drops"
            }
            Canvas(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(top = if (view == ChartView.Window) unit else 0.dp)
                    .clipToBounds()
                    .semantics { contentDescription = "$time: $weather. ${summary.headline}" },
            ) {
                val from = track.now + motion.ahead
                with(Sketch(this, colors.content, colors.background, measurer, textStyle, pens)) {
                    when (view) {
                        ChartView.Dog -> walk(Mate.Dog, track, from, motion.moved, motion.pose)
                        ChartView.Heron -> walk(Mate.Heron, track, from, motion.moved, motion.pose)
                        ChartView.Clock -> clock(track, from, motion.moved, time, weather)
                        ChartView.Window -> window(track, from, motion.moved)
                    }
                }
            }
        }
    }
}

private fun dayName(ms: Long, nowMs: Long, utcOffsetSeconds: Int): String {
    fun date(at: Long) = Instant.ofEpochMilli(at).atOffset(ZoneOffset.ofTotalSeconds(utcOffsetSeconds)).toLocalDate()
    return if (date(ms) == date(nowMs)) "" else "Tomorrow, "
}
