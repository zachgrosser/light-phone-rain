package com.zachgrosser.rain

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.rotateRad
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

// The charts are drawn on a page this wide, and scaled to the screen.
const val PAGE_WIDTH = 523f

const val TURN = 2 * PI.toFloat()

fun mix(a: Float, b: Float, part: Float) = a + (b - a) * part

// The same number between 0 and 1 for the same input, so nothing jumps between frames.
fun dice(a: Int, b: Int = 0): Float {
    var x = a * 374761393 + b * 668265263
    x = (x xor (x ushr 13)) * 1274126177
    return ((x xor (x ushr 16)) and 0xffffff) / 16777216f
}

class Sketch(
    scope: DrawScope,
    val ink: Color,
    val paper: Color,
    private val measurer: TextMeasurer,
    private val textStyle: TextStyle,
    private val pens: Pens,
) : DrawScope by scope {
    private val unit = size.width / PAGE_WIDTH
    val pageHeight = size.height / unit

    fun page(draw: () -> Unit) = scale(unit, unit, Offset.Zero) { draw() }

    fun shifted(x: Float, y: Float, draw: () -> Unit) = translate(x, y) { draw() }

    fun turned(angle: Float, draw: () -> Unit) = rotateRad(angle, Offset.Zero) { draw() }

    fun enlarged(by: Float, draw: () -> Unit) = scale(by, by, Offset.Zero) { draw() }

    fun placed(x: Float, y: Float, angle: Float = 0f, size: Float = 1f, draw: () -> Unit) =
        shifted(x, y) { turned(angle) { enlarged(size, draw) } }

    fun inside(shape: Path, draw: () -> Unit) = clipPath(shape) { draw() }

    fun above(ground: Float, draw: () -> Unit) = clipRect(0f, 0f, PAGE_WIDTH, ground) { draw() }

    fun shade(part: Float) = lerp(paper, ink, part)

    fun line(x1: Float, y1: Float, x2: Float, y2: Float, wide: Float = 1f, alpha: Float = 1f, color: Color = ink) =
        drawLine(color, Offset(x1, y1), Offset(x2, y2), wide, StrokeCap.Round, alpha = alpha.coerceIn(0f, 1f))

    fun dot(x: Float, y: Float, radius: Float, alpha: Float = 1f, color: Color = ink) =
        drawCircle(color, radius, Offset(x, y), alpha.coerceIn(0f, 1f))

    // These wait for drawLater, which draws them all at once.
    fun later(x1: Float, y1: Float, x2: Float, y2: Float, wide: Float, alpha: Float = 1f, color: Color = ink) =
        pens.add(x1, y1, x2, y2, wide, alpha, color)

    fun dotLater(x: Float, y: Float, radius: Float, alpha: Float = 1f) = pens.add(x, y, x, y, radius * 2, alpha, ink)

    fun drawLater() = pens.drawOn(drawContext.canvas.nativeCanvas)

    fun fill(alpha: Float = 1f, color: Color = ink, build: Path.() -> Unit) =
        drawPath(Path().apply(build), color, alpha.coerceIn(0f, 1f))

    // A shape with a thin gap around it, to keep it apart from what's behind it.
    fun cut(gap: Float = 1.6f, build: Path.() -> Unit) {
        val shape = Path().apply(build).apply { close() }
        drawPath(shape, paper, style = Stroke(gap * 2, cap = StrokeCap.Round, join = StrokeJoin.Round))
        drawPath(shape, ink)
    }

    fun stroke(wide: Float, alpha: Float = 1f, color: Color = ink, build: Path.() -> Unit) = drawPath(
        Path().apply(build),
        color,
        alpha.coerceIn(0f, 1f),
        Stroke(wide, cap = StrokeCap.Round, join = StrokeJoin.Round),
    )

    // Not inside page(): text is measured at its real size, so it stays sharp. y is the baseline.
    fun label(text: String, x: Float, y: Float, tall: Float, alpha: Float = 1f) {
        if (alpha <= 0f || text.isEmpty()) return
        val measured = measurer.measure(text, textStyle.copy(fontSize = (tall * unit).toSp(), lineHeight = (tall * unit * 1.2f).toSp()), maxLines = 1, softWrap = false)
        // the degree sign hangs outside, so the number itself is centered
        val hang = if (text.endsWith("°")) tall * unit * 0.12f else 0f
        drawText(measured, ink, Offset(x * unit - measured.size.width / 2f + hang, y * unit - measured.firstBaseline), alpha.coerceAtMost(1f))
    }

    fun sun(x: Float, y: Float, radius: Float, alpha: Float = 1f) {
        dot(x, y, radius, alpha)
        for (i in 0 until 12) {
            val angle = i / 12f * TURN
            val from = radius * 1.4f
            val to = radius * if (i % 2 == 0) 1.95f else 1.7f
            line(x + cos(angle) * from, y + sin(angle) * from, x + cos(angle) * to, y + sin(angle) * to, 2f, alpha)
        }
    }

    fun moon(x: Float, y: Float, radius: Float, alpha: Float = 1f) = fill(alpha) {
        arc(x, y, radius, -1.2f, 3.1f, true)
        arc(x - radius * 0.45f, y - radius * 0.2f, radius * 0.9f, 1.55f, -2.5f, false)
        close()
    }
}

// Angles in radians, clockwise from the right.
fun Path.arc(x: Float, y: Float, radius: Float, from: Float, sweep: Float, moveFirst: Boolean) =
    arcTo(Rect(Offset(x, y), radius), from * 360 / TURN, sweep * 360 / TURN, moveFirst)

fun Path.through(points: FloatArray) {
    moveTo(points[0], points[1])
    for (i in 2 until points.size step 2) lineTo(points[i], points[i + 1])
}
