package com.zachgrosser.rain

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.thelightphone.sdk.ui.LightThemeTokens
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.random.Random
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val RAIN_SECONDS = 9f
private const val SNOW_SECONDS = 16f
private const val FADE_SECONDS = 2f
private const val SPLASH_SECONDS = 0.35f
private const val BOLT_SECONDS = 0.45f
private val BOLTS_AT = listOf(1.4f, 5.6f)

data class Falling(val kind: Kind, val count: Int)

fun falling(forecast: Forecast, nowMs: Long): Falling? = when (val rain = nowcast(forecast, nowMs)) {
    Nowcast.Dry -> null
    is Nowcast.Rain -> {
        val count = when {
            !rain.raining -> 9
            rain.weather.kind == Kind.Thunder -> 80
            rain.weather.intensity == Intensity.Light -> 24
            rain.weather.intensity == Intensity.Moderate -> 46
            else -> 80
        }
        Falling(rain.weather.kind, count)
    }
}

// Rain or snow that lands on whatever is drawn in content, then stops after a few seconds. A new key starts it again.
@Composable
fun RainOnWords(falling: Falling?, key: Any?, modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    val words = rememberGraphicsLayer()
    val shower = remember { Shower() }
    var frame by remember { mutableLongStateOf(0L) }
    val color = LightThemeTokens.colors.content

    LaunchedEffect(falling, key) {
        shower.clear()
        frame++
        if (falling == null) return@LaunchedEffect
        // The words have to be drawn once before the rain can land on them. On a locked phone that takes a while.
        repeat(2) { withFrameNanos { } }
        while (words.size == IntSize.Zero) withFrameNanos { }
        val image = words.toImageBitmap()
        val landing = withContext(Dispatchers.Default) { firstPixels(image) }
        shower.start(falling, landing, image.height)
        var last = withFrameNanos { it }
        while (!shower.over) {
            withFrameNanos { now ->
                shower.advance(((now - last) / 1e9f).coerceAtMost(0.05f))
                last = now
                frame++
            }
        }
    }

    Box(modifier = modifier) {
        Canvas(modifier = Modifier.matchParentSize().clipToBounds()) {
            if (frame > 0) shower.draw(this, color)
        }
        Box(
            modifier = Modifier
                .matchParentSize()
                .drawWithContent {
                    words.record { this@drawWithContent.drawContent() }
                    drawLayer(words)
                },
            content = content,
        )
    }
}

// For every column of pixels, how far a drop falls before it hits something.
private fun firstPixels(image: ImageBitmap): IntArray {
    val pixels = IntArray(image.width * image.height)
    image.readPixels(pixels)
    return IntArray(image.width) { x ->
        var y = 0
        while (y < image.height && (pixels[y * image.width + x] ushr 24) < 90) y++
        y
    }
}

// Distances are in fractions of the width, so it looks the same on every screen.
private class Shower {
    private class Drop(var x: Float, var y: Float, val speed: Float, val length: Float, val sway: Float)
    private class Splash(val x: Float, val y: Float, var age: Float = 0f)
    private class Bolt(val atSeconds: Float, val points: List<Offset>)

    private var kind = Kind.Rain
    private var drops = emptyList<Drop>()
    private var bolts = emptyList<Bolt>()
    private val splashes = mutableListOf<Splash>()
    private var landing = IntArray(0)
    private var pile = FloatArray(0)
    private var bottom = 0f
    private var seconds = 0f

    private val snow get() = kind == Kind.Snow
    private val lasts get() = if (snow) SNOW_SECONDS else RAIN_SECONDS
    val over get() = seconds >= lasts

    fun start(falling: Falling, landing: IntArray, heightPx: Int) {
        this.landing = landing
        kind = falling.kind
        pile = FloatArray(landing.size)
        bottom = heightPx / landing.size.toFloat()
        seconds = 0f
        drops = List(if (snow) falling.count * 2 else falling.count) {
            val x = Random.nextFloat()
            Drop(
                x = x,
                y = Random.nextFloat() * landingAt(x) - 0.04f,
                speed = if (snow) 0.07f + Random.nextFloat() * 0.06f else 0.38f + Random.nextFloat() * 0.22f,
                length = if (snow) 0.003f + Random.nextFloat() * 0.003f else 0.022f + Random.nextFloat() * 0.022f,
                sway = Random.nextFloat() * 6.28f,
            )
        }
        bolts = if (kind == Kind.Thunder) BOLTS_AT.map { Bolt(it, strike()) } else emptyList()
    }

    fun clear() {
        drops = emptyList()
        bolts = emptyList()
        splashes.clear()
        pile = FloatArray(0)
    }

    private fun column(x: Float) = (x * landing.size).toInt().coerceIn(landing.indices)

    private fun landingAt(x: Float): Float = column(x).let { landing[it] / landing.size.toFloat() - pile[it] }

    // From the top of the screen to the top of a letter.
    private fun strike(): List<Offset> {
        val x = List(40) { 0.1f + Random.nextFloat() * 0.6f }.minBy { landingAt(it).let { y -> if (y < 0.12f) 9f else y } }
        val y = landingAt(x)
        val steps = 6
        val from = x + 0.08f + Random.nextFloat() * 0.08f
        return List(steps + 1) {
            val part = it / steps.toFloat()
            val jag = if (it == 0 || it == steps) 0f else (if (it % 2 == 0) 0.03f else -0.03f) * (0.5f + Random.nextFloat())
            Offset(from + (x - from) * part + jag, y * part)
        }
    }

    fun advance(dt: Float) {
        seconds += dt
        for (drop in drops) {
            drop.y += drop.speed * dt
            if (snow) drop.x = (drop.x + sin(seconds * 1.3f + drop.sway) * 0.03f * dt).coerceIn(0f, 0.999f)
            val ground = landingAt(drop.x)
            if (drop.y + drop.length >= ground) {
                if (snow) settle(drop) else if (ground < bottom) splashes += Splash(drop.x, ground)
                drop.x = Random.nextFloat()
                drop.y = -drop.length - Random.nextFloat() * 0.1f
            }
        }
        splashes.forEach { it.age += dt }
        splashes.removeAll { it.age >= SPLASH_SECONDS }
    }

    private fun settle(flake: Drop) {
        // blown in from the side, under a letter
        if (flake.y > landingAt(flake.x) + 0.02f) return
        val middle = column(flake.x)
        val wide = (landing.size * 0.012f).toInt().coerceAtLeast(1)
        for (i in (middle - wide).coerceAtLeast(0)..(middle + wide).coerceAtMost(landing.lastIndex)) {
            // only on the same letter, not down its side
            if (abs(landing[i] - landing[middle]) > wide) continue
            val share = 1 - abs(i - middle) / (wide + 1f)
            pile[i] = (pile[i] + 0.0035f * share).coerceAtMost(0.016f)
        }
    }

    fun draw(scope: DrawScope, color: Color) = with(scope) {
        val strength = ((lasts - seconds) / FADE_SECONDS).coerceIn(0f, 1f)
        val stroke = 1.3.dp.toPx()
        fun line(x1: Float, y1: Float, x2: Float, y2: Float, alpha: Float) = drawLine(
            color.copy(alpha = alpha * strength),
            Offset(x1 * size.width, y1 * size.width),
            Offset(x2 * size.width, y2 * size.width),
            stroke,
            StrokeCap.Round,
        )
        if (snow) {
            drops.forEach {
                drawCircle(color.copy(alpha = 0.7f * strength), it.length * size.width, Offset(it.x * size.width, it.y * size.width))
            }
            pile.forEachIndexed { x, high ->
                if (high > 0) {
                    val ground = landing[x].toFloat()
                    drawLine(color.copy(alpha = 0.8f), Offset(x + 0.5f, ground - high * size.width), Offset(x + 0.5f, ground + 1), 1.5f)
                }
            }
            return@with
        }
        drops.forEach { line(it.x, it.y, it.x, it.y + it.length, 0.5f) }
        splashes.forEach { splash ->
            val age = splash.age / SPLASH_SECONDS
            val out = 0.006f + age * 0.017f
            val up = splash.y - 0.004f - 0.015f * sin(age * PI.toFloat())
            line(splash.x - out, up, splash.x - out - 0.004f, up - 0.003f, 0.6f * (1 - age))
            line(splash.x + out, up, splash.x + out + 0.004f, up - 0.003f, 0.6f * (1 - age))
        }
        bolts.forEach { bolt ->
            val age = (seconds - bolt.atSeconds) / BOLT_SECONDS
            if (age in 0f..1f) {
                bolt.points.zipWithNext { a, b ->
                    drawLine(color.copy(alpha = 1 - age * age), a * size.width, b * size.width, 2.5.dp.toPx(), StrokeCap.Round)
                }
            }
        }
    }
}
