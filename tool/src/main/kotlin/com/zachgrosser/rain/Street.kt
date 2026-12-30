package com.zachgrosser.rain

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.sin

private const val KM_PER_DEGREE = 111.2
private const val FAINT = 0.34f

private class Area(val latitude: Double, val longitude: Double, val km: Double) {
    fun holds(lat: Double, lon: Double): Boolean {
        val east = ((lon - longitude + 540) % 360 - 180) * cos(Math.toRadians(latitude))
        return hypot(lat - latitude, east) * KM_PER_DEGREE <= km
    }
}

// What's behind the walkers. apart is the distance from one house to the next.
enum class Street(val apart: Float) {
    Canal(58f), City(62f), Town(86f);

    companion object {
        // Amsterdam, Haarlem, Leiden, Delft, Gouda, Utrecht, Alkmaar, Hoorn, Dordrecht and Groningen
        private val canals = listOf(
            Area(52.37, 4.9, 9.0), Area(52.38, 4.64, 4.0), Area(52.16, 4.49, 4.0), Area(52.01, 4.36, 3.0),
            Area(52.01, 4.71, 3.0), Area(52.09, 5.12, 5.0), Area(52.63, 4.75, 3.0), Area(52.64, 5.06, 3.0),
            Area(51.81, 4.67, 4.0), Area(53.22, 6.57, 5.0),
        )
        private val cities by lazy {
            BIG_CITIES.trim().split(Regex("\\s+")).map { city ->
                val (lat, lon, km) = city.split(",").map(String::toInt)
                Area(lat / 100.0, lon / 100.0, km.toDouble())
            }
        }

        fun at(latitude: Double, longitude: Double): Street = when {
            canals.any { it.holds(latitude, longitude) } -> Canal
            cities.any { it.holds(latitude, longitude) } -> City
            else -> Town
        }
    }
}

fun Sketch.backdrop(street: Street, passed: Float, ground: Float, night: Boolean) {
    when (street) {
        Street.Canal -> Unit
        Street.City -> skyline(passed * 0.45f, ground)
        Street.Town -> hills(passed * 0.45f, ground)
    }
    for (i in floor(passed / street.apart).toInt() - 1..((passed + PAGE_WIDTH) / street.apart).toInt()) {
        val left = i * street.apart - passed
        when (street) {
            Street.Canal -> canalHouse(left, ground, i, night)
            Street.City -> tower(left, ground, i, night)
            Street.Town -> if (Math.floorMod(i, 7) == 4) church(left, ground, night) else cottage(left, ground, i, night)
        }
    }
    drawLater()
}

private fun Sketch.outlined(build: Path.() -> Unit) {
    val shape = Path().apply(build)
    drawPath(shape, paper)
    drawPath(shape, ink, FAINT, Stroke(1.5f))
}

private fun Sketch.window(x: Float, y: Float, wide: Float, tall: Float, lit: Boolean) {
    if (lit) drawRect(ink, Offset(x, y), Size(wide, tall), 0.62f) else frame(Offset(x, y), Size(wide, tall))
}

private fun Sketch.skyline(passed: Float, ground: Float) {
    val apart = 31f
    for (i in floor(passed / apart).toInt() - 1..((passed + PAGE_WIDTH) / apart).toInt()) {
        val tall = 120 + dice(i, 21) * 95
        drawRect(shade(0.12f), Offset(i * apart - passed, ground - tall), Size(20 + dice(i, 22) * 11, tall))
    }
}

private fun Sketch.tower(left: Float, ground: Float, number: Int, night: Boolean) {
    val wide = 38 + dice(number, 1) * 17
    val tall = 88 + dice(number, 2) * 92
    val top = ground - tall
    val right = left + wide
    val middle = left + wide / 2
    when ((dice(number, 3) * 5).toInt()) {
        // narrower towards the top, with a mast
        0 -> {
            line(middle, top - 30, middle, top - 50, 1.5f, FAINT)
            outlined {
                through(
                    floatArrayOf(
                        left, ground, left, top, left + 7, top, left + 7, top - 16, left + 14, top - 16, left + 14, top - 30,
                        right - 14, top - 30, right - 14, top - 16, right - 7, top - 16, right - 7, top, right, top, right, ground,
                    ),
                )
            }
        }
        // a water tank on the roof
        1 -> {
            outlined { through(floatArrayOf(left, ground, left, top, right, top, right, ground)) }
            line(middle - 6, top - 1, middle - 5, top - 9, 1.5f, FAINT)
            line(middle + 6, top - 1, middle + 5, top - 9, 1.5f, FAINT)
            outlined {
                through(floatArrayOf(middle - 8, top - 9, middle - 8, top - 22, middle, top - 29, middle + 8, top - 22, middle + 8, top - 9))
                close()
            }
        }
        // a slanted roof
        2 -> outlined { through(floatArrayOf(left, ground, left, top - 24, right, top, right, ground)) }
        // a round one
        3 -> outlined {
            moveTo(left, ground)
            lineTo(left, top)
            cubicTo(left, top - 26, right, top - 26, right, top)
            lineTo(right, ground)
        }
        else -> {
            outlined { through(floatArrayOf(left, ground, left, top, right, top, right, ground)) }
            outlined { through(floatArrayOf(left + 8, top, left + 8, top - 8, middle + 4, top - 8, middle + 4, top)) }
        }
    }
    val columns = 4
    val between = wide / (columns + 1)
    var y = top + 9
    var row = 0
    while (y < ground - 34) {
        for (column in 1..columns) {
            val x = left + between * column
            val lit = night && dice(number * 31 + row, column) > 0.66f
            later(x, y, x, y + 6, if (lit) 4.5f else 2.6f, if (lit) 0.72f else 0.28f)
        }
        y += 14
        row++
    }
    // the shop downstairs
    line(left, ground - 24, right, ground - 24, 1.5f, FAINT)
    window(left + 6, ground - 17, wide * 0.4f, 11f, night && dice(number, 4) > 0.4f)
    frame(Offset(right - 15, ground - 18), Size(9f, 18f))
}

private fun Sketch.hills(passed: Float, ground: Float) = fill(color = shade(0.15f)) {
    fun high(x: Float) = 62 + sin((x + passed) / 95) * 20 + sin((x + passed) / 41 + 2) * 6
    moveTo(0f, ground)
    for (x in 0..PAGE_WIDTH.toInt() + 8 step 8) lineTo(x.toFloat(), ground - high(x.toFloat()))
    lineTo(PAGE_WIDTH + 8, ground)
    close()
}

private fun Sketch.cottage(left: Float, ground: Float, number: Int, night: Boolean) {
    val wide = 46 + dice(number, 1) * 12
    val walls = 34 + dice(number, 2) * 12
    val top = ground - walls
    val right = left + wide
    val roof = 24 + dice(number, 3) * 10
    val gable = dice(number, 4) < 0.5f
    val chimney = if (gable) right - 15 else left + 14
    outlined { through(floatArrayOf(chimney, top, chimney, top - roof - 7, chimney + 7, top - roof - 7, chimney + 7, top)) }
    outlined {
        if (gable) {
            through(floatArrayOf(left, ground, left, top, left - 4, top + 3, left + wide / 2, top - roof, right + 4, top + 3, right, top, right, ground))
        } else {
            through(floatArrayOf(left, ground, left, top, right, top, right, ground))
        }
    }
    if (!gable) {
        outlined {
            through(floatArrayOf(left - 4, top + 2, left + 6, top - roof, right - 6, top - roof, right + 4, top + 2))
            close()
        }
    }
    window(left + 7, top + 10, 11f, 12f, night && dice(number, 5) > 0.45f)
    window(right - 18, top + 10, 11f, 12f, night && dice(number, 6) > 0.45f)
    if (gable) window(left + wide / 2 - 4, top - 10, 8f, 9f, night && dice(number, 7) > 0.6f)
    frame(Offset(left + wide / 2 - 5, ground - 20), Size(10f, 20f))
    tree(right + 15, ground, number)
}

private fun Sketch.tree(x: Float, ground: Float, number: Int) {
    val tall = 40 + dice(number, 8) * 22
    line(x, ground, x, ground - tall * 0.6f, 2f, FAINT)
    if (dice(number, 9) < 0.4f) {
        outlined {
            moveTo(x, ground - tall - 18)
            cubicTo(x + 11, ground - tall, x + 9, ground - 12, x, ground - 11)
            cubicTo(x - 9, ground - 12, x - 11, ground - tall, x, ground - tall - 18)
        }
    } else {
        outlined { arc(x, ground - tall, 11 + dice(number, 10) * 3, 0f, 2 * PI.toFloat() - 0.01f, true); close() }
    }
}

private fun Sketch.church(left: Float, ground: Float, night: Boolean) {
    outlined { through(floatArrayOf(left + 24, ground, left + 24, ground - 42, left + 30, ground - 68, left + 70, ground - 68, left + 76, ground - 42, left + 76, ground)) }
    line(left + 24, ground - 42, left + 76, ground - 42, 1.5f, FAINT)
    outlined {
        through(floatArrayOf(left + 2, ground, left + 2, ground - 92, left - 1, ground - 92, left + 14, ground - 146, left + 29, ground - 92, left + 26, ground - 92, left + 26, ground))
    }
    line(left + 2, ground - 92, left + 26, ground - 92, 1.5f, FAINT)
    line(left + 14, ground - 148, left + 14, ground - 159, 1.5f, FAINT)
    line(left + 10, ground - 155, left + 18, ground - 155, 1.5f, FAINT)
    drawCircle(ink, 6.5f, Offset(left + 14, ground - 78), FAINT, Stroke(1.5f))
    line(left + 14, ground - 78, left + 14, ground - 82, 1.3f, FAINT)
    line(left + 14, ground - 78, left + 17, ground - 77, 1.3f, FAINT)
    for (x in listOf(34f, 48f, 62f)) {
        val shape = Path().apply {
            moveTo(left + x, ground - 14)
            lineTo(left + x, ground - 27)
            quadraticTo(left + x + 4, ground - 36, left + x + 8, ground - 27)
            lineTo(left + x + 8, ground - 14)
            close()
        }
        if (night) drawPath(shape, ink, 0.62f) else drawPath(shape, ink, FAINT, Stroke(1.5f))
    }
    frame(Offset(left + 9, ground - 22), Size(10f, 22f))
}

private fun Sketch.canalHouse(left: Float, ground: Float, number: Int, night: Boolean) {
    val wide = 40 + dice(number, 1) * 16
    val tall = 92 + dice(number, 2) * 52
    val top = ground - tall
    val right = left + wide
    val middle = left + wide / 2
    val outline = Path().apply {
        moveTo(left, ground)
        lineTo(left, top)
        when ((dice(number, 3) * 4).toInt()) {
            // stepped, bell, neck and straight gables
            0 -> {
                for (step in 0..3) {
                    lineTo(left + step * wide / 9, top - step * 7)
                    lineTo(left + step * wide / 9, top - (step + 1) * 7)
                }
                for (step in 3 downTo 0) {
                    lineTo(right - step * wide / 9, top - (step + 1) * 7)
                    lineTo(right - step * wide / 9, top - step * 7)
                }
            }
            1 -> {
                cubicTo(left + 2, top - 14, middle - 11, top - 8, middle - 10, top - 25)
                quadraticTo(middle, top - 36, middle + 10, top - 25)
                cubicTo(middle + 11, top - 8, right - 2, top - 14, right, top)
            }
            2 -> {
                lineTo(middle - 9, top)
                lineTo(middle - 9, top - 20)
                lineTo(middle, top - 30)
                lineTo(middle + 9, top - 20)
                lineTo(middle + 9, top)
                lineTo(right, top)
            }
            else -> {
                lineTo(left - 2, top - 6)
                lineTo(right + 2, top - 6)
                lineTo(right, top)
            }
        }
        lineTo(right, ground)
    }
    drawPath(outline, paper)
    drawPath(outline, ink, 0.34f, Stroke(1.5f))
    var row = 0
    while (row * 29 < tall - 42) {
        for (column in 0..1) {
            val corner = Offset(left + wide * (0.2f + column * 0.36f), top + 11 + row * 29)
            val pane = Size(wide * 0.24f, 16f)
            if (night && dice(number * 9 + row, column) > 0.62f) drawRect(ink, corner, pane, 0.62f)
            else frame(corner, pane)
        }
        row++
    }
    frame(Offset(left + wide * 0.36f, ground - 22), Size(wide * 0.28f, 22f))
}

private fun Sketch.frame(corner: Offset, size: Size) {
    val right = corner.x + size.width
    val bottom = corner.y + size.height
    later(corner.x, corner.y, right, corner.y, 1.5f, 0.34f)
    later(right, corner.y, right, bottom, 1.5f, 0.34f)
    later(right, bottom, corner.x, bottom, 1.5f, 0.34f)
    later(corner.x, bottom, corner.x, corner.y, 1.5f, 0.34f)
}
