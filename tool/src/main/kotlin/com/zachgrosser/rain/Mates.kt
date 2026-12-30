package com.zachgrosser.rain

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.sin

private const val HALF_TURN = PI.toFloat()

// Who walks along, and where they keep the rain off: the middle, half the width, and the height above the street.
// Then how many seconds the umbrella or the wing takes.
enum class Mate(
    val shelterX: Float,
    val shelterWide: Float,
    val shelterHigh: Float,
    val openSeconds: Float,
    val closeSeconds: Float,
) {
    Dog(34f, 80f, 192f, 0.8f, 0.8f),
    Heron(-36f, 74f, 182f, 1.1f, 0.95f);

    // how much of the shelter there is
    fun shelter(open: Float) = shelterWide * if (this == Dog) spreadOf(open) else open
}

private fun spreadOf(open: Float) = ((open - 0.3f) / 0.7f).coerceAtLeast(0f)

// The ground is at 0. walked counts strides.
fun Sketch.mates(mate: Mate, walked: Float, pose: Pose, wind: Float, snow: Boolean) = when (mate) {
    Mate.Dog -> childAndDog(walked, pose, wind, snow)
    Mate.Heron -> walkerAndHeron(walked, pose, wind)
}

// Two bones from one point towards another, bent at the knee or the elbow.
private fun limb(x: Float, y: Float, toX: Float, toY: Float, bone: Float, bend: Int): FloatArray {
    val far = hypot(toX - x, toY - y).coerceIn(1f, bone * 2 - 0.1f)
    val angle = atan2(toY - y, toX - x)
    val knee = angle + bend * acos((far / (2 * bone)).coerceIn(-1f, 1f))
    return floatArrayOf(x, y, x + cos(knee) * bone, y + sin(knee) * bone, x + cos(angle) * far, y + sin(angle) * far)
}

private class Foot(val x: Float, val y: Float, val tilt: Float)

private fun foot(walked: Float, reach: Float, high: Float, toes: Float = 0f): Foot {
    val part = walked - floor(walked)
    if (part < 0.6f) return Foot(mix(reach, -reach, part / 0.6f), 0f, 0f)
    val swing = (part - 0.6f) / 0.4f
    val turn = sin(swing * TURN)
    // up a little more while the toes point down
    val y = -sin(swing * HALF_TURN) * high - max(0f, turn) * toes
    return Foot(mix(-reach, reach, swing), y, turn * if (swing < 0.5f) 0.5f else 0.25f)
}

private fun Sketch.far() = shade(0.55f)

private fun Sketch.childAndDog(walked: Float, pose: Pose, wind: Float, snow: Boolean) {
    val pace = walked * 1.05f
    val sway = sin(walked * TURN * 2) * 1.6f * pose.stride
    fun paw(x: Float, offset: Float, color: Color) {
        val foot = foot(pace + offset, 13 * pose.stride, 7 * pose.stride)
        line(x, -30f, x + foot.x, foot.y - 5, 13f, color = color)
        line(x + foot.x, foot.y - 4.5f, x + foot.x + 5, foot.y - 4.5f, 9f, color = color)
    }
    paw(-34f, 0.5f, far())
    paw(26f, 0f, far())
    shifted(0f, sway) {
        stroke(9f) {
            moveTo(-46f, -62f)
            quadraticTo(-62f, -70f, -64 + pose.wag * 6, -88 + abs(pose.wag) * 3)
        }
        fill { tufts(DOG_BODY) }
        for (i in DOG_LOCKS.indices step 2) {
            val x = DOG_LOCKS[i]
            val y = DOG_LOCKS[i + 1]
            stroke(1.5f, color = paper) {
                moveTo(x, y)
                quadraticTo(x - 1, y + 7, x - 6, y + 9)
            }
        }
    }
    paw(-38f, 0f, ink)
    paw(30f, 0.5f, ink)
    shifted(-10f, 0f) { child(walked, pose, sway, wind) }
    placed(50f, -82 + sway * 1.5f - pose.open * 2, -0.03f) { dogHead(pose, snow) }
}

private val DOG_BODY = floatArrayOf(
    -48f, -66f, -30f, -73f, -10f, -72f, 10f, -74f, 28f, -80f, 42f, -72f, 44f, -54f, 37f, -34f,
    24f, -28f, 12f, -24f, 0f, -27f, -12f, -23f, -24f, -27f, -36f, -23f, -47f, -30f, -53f, -46f, -48f, -66f,
)
private val DOG_LOCKS = floatArrayOf(-34f, -52f, -20f, -42f, 18f, -44f, 26f, -58f)

// A shaggy outline: every stretch bulges out a little.
private fun Path.tufts(points: FloatArray) {
    moveTo(points[0], points[1])
    for (i in 2 until points.size step 2) {
        val x = points[i - 2]
        val y = points[i - 1]
        val toX = points[i]
        val toY = points[i + 1]
        val long = hypot(toX - x, toY - y)
        quadraticTo((x + toX) / 2 + (toY - y) / long * 5, (y + toY) / 2 - (toX - x) / long * 5, toX, toY)
    }
}

private fun Sketch.dogHead(pose: Pose, snow: Boolean) {
    // its umbrella: folded across its mouth when it's dry, and swung up before it opens
    val lifted = (pose.open / 0.5f).coerceAtMost(1f)
    placed(mix(16f, 17f, lifted), mix(10f, 9f, lifted), mix(1.4f, -0.42f - pose.flipped * 0.06f, lifted)) {
        shifted(0f, 25 * (1 - lifted)) { umbrella(96f, 72f, 32f, spreadOf(pose.open), pose.flipped, snow) }
    }
    cut(1f) {
        moveTo(-17f, 12f)
        cubicTo(-22f, -8f, -10f, -20f, 2f, -18f)
        cubicTo(9f, -18f, 13f, -12f, 15f, -7f)
        quadraticTo(27f, -7f, 30f, 0f)
        quadraticTo(31f, 9f, 22f, 10f)
        quadraticTo(12f, 13f, 8f, 19f)
        quadraticTo(-6f, 24f, -17f, 12f)
    }
    dot(28f, -1f, 3.2f, color = paper)
    stroke(1.5f, color = paper) {
        moveTo(27f, 6f)
        quadraticTo(20f, 9f, 12f, 6f)
    }
    // a fringe instead of eyes
    for (x in 2..12 step 5) {
        stroke(1.5f, color = paper) {
            moveTo(x - 2f, -14f)
            quadraticTo(x + 3f, -9f, x + 1f, -3f)
        }
    }
    cut(1.1f) {
        moveTo(-6f, -15f)
        cubicTo(-18f, -13f, -21f, 6f, -14f, 15f)
        quadraticTo(-8f, 13f, -4f, 5f)
        quadraticTo(-1f, -6f, -6f, -15f)
    }
}

private fun Sketch.child(walked: Float, pose: Pose, sway: Float, wind: Float) {
    boot(walked + 0.6f, -32f, 14f, 12f, pose, far())
    boot(walked + 0.1f, -32f, 14f, 12f, pose, ink)
    shifted(0f, abs(sway) * 0.7f) {
        cut {
            moveTo(-6f, -66f)
            cubicTo(-13f, -56f, -17f, -40f, -21 - sway - wind * 2, -25f)
            quadraticTo(-1f, -19f, 18 + sway, -25f)
            cubicTo(16f, -42f, 13f, -56f, 6f, -66f)
        }
        stroke(1.5f, color = paper) {
            moveTo(3f, -60f)
            quadraticTo(6f, -44f, 7f, -22f)
        }
        for (i in 0..2) dot(1f + i, -54f + i * 10, 1.4f, color = paper)
        cut { addOval(Rect(-11.5f, -90.5f, 13.5f, -65.5f)) }
        face(3f, -78f, 10.5f)
        cut(1.2f) {
            moveTo(9f, -89f)
            cubicTo(4f, -96f, -10f, -101f, -17f, -100f)
            cubicTo(-15f, -92f, -16f, -76f, -10f, -64f)
            quadraticTo(-3f, -62f, 3f, -65f)
            cubicTo(-5f, -73f, -3f, -84f, 9f, -89f)
        }
        arm(2f, -60f, 22f, -62 + sway, 13f, 6f)
    }
}

private fun Sketch.walkerAndHeron(walked: Float, pose: Pose, wind: Float) {
    val bob = abs(sin(walked * TURN)) * 1.8f * pose.stride
    val sway = sin(walked * TURN * 2) * 2 * pose.stride
    val raining = pose.open > 0.5f
    fun birdLeg(offset: Float, color: Color) {
        val foot = foot(walked + offset, 15 * pose.stride, 13 * pose.stride)
        val x = 34 + foot.x
        stroke(3f, color = color) { through(limb(32f, -58 + bob, x, foot.y - 1, 30f, 1)) }
        stroke(2.4f, color = color) { through(floatArrayOf(x - 6, foot.y - 0.5f, x, foot.y - 1, x + 11, foot.y - 0.5f)) }
    }
    birdLeg(0.5f, far())
    shifted(-24f, 0f) {
        boot(walked + 0.5f, -46 + bob, 20f, 16f, pose, far())
        boot(walked, -46 + bob, 20f, 16f, pose, ink)
        shifted(0f, bob) {
            if (!raining) {
                stroke(5f) {
                    moveTo(-3f, -92f)
                    cubicTo(-14f, -95 + sway, -20f, -85 - sway, -30 - wind * 6, -90 + sway * 2 - wind * 3)
                }
            }
            coat(sway, wind)
            arm(0f, -82f, mix(9 - sway * 2, 15f, pose.open), mix(-50f, -66f, pose.open), 18f, 7f)
            face(2f, -104f, 10.5f)
            if (raining) placed(1f, -105f, 0f, 11.5f) { rainHood() } else beanie(2f, -104f, 10.5f)
        }
    }
    birdLeg(0f, ink)
    shifted(34f, bob) { heron(pose, sway, wind) }
}

private fun Sketch.coat(sway: Float, wind: Float) {
    fill {
        moveTo(-6f, -91f)
        cubicTo(-13f, -77f, -15.3f, -55f, -18 - sway - wind * 2, -33f)
        quadraticTo(-2f, -27f, 14.8f + sway, -33f)
        cubicTo(13f, -57f, 12f, -77f, 6f, -91f)
        close()
    }
    stroke(1.5f, color = paper) {
        moveTo(4.5f, -84f)
        quadraticTo(8f, -62f, 9f, -31f)
    }
    for (y in listOf(-75f, -62f, -49f)) dot(3f, y, 1.4f, color = paper)
    line(-9f, -52f, -1f, -50f, 1.5f, color = paper)
}

private fun Sketch.heron(pose: Pose, sway: Float, wind: Float) {
    val open = pose.open
    val x = 21 + sway * 0.8f
    val y = -128f
    cut {
        moveTo(14f, -84f)
        cubicTo(20f, -66f, 6f, -50f, -10f, -50f)
        cubicTo(-22f, -50f, -32f, -45f, -42f, -38f)
        cubicTo(-36f, -56f, -22f, -78f, -4f, -86f)
    }
    stroke(9f) {
        moveTo(8f, -80f)
        cubicTo(28f, -92f, -4f, -106f, x - 9, y + 4)
    }
    for (i in 0..1) {
        stroke(1.3f, color = paper) {
            moveTo(9f + i * 3, -92f + i * 3)
            quadraticTo(13f, -87f, 11f, -78f)
        }
    }
    fill { addOval(Rect(x - 12.5f, y - 7, x + 6.5f, y + 7)) }
    fill {
        moveTo(x + 3, y - 5)
        quadraticTo(x + 20, y - 1, x + 38, y + 6)
        quadraticTo(x + 18, y + 6, x + 2, y + 5)
        close()
    }
    line(x + 7, y + 1.6f, x + 31, y + 4.6f, 1.2f, color = paper)
    dot(x + 1, y - 1.5f, 1.8f, color = paper)
    stroke(1.5f, color = paper) {
        moveTo(x - 3, y - 4)
        quadraticTo(x - 9, y - 4, x - 12, y)
    }
    stroke(2.2f) {
        moveTo(x - 9, y - 3)
        quadraticTo(x - 20, y - 3, x - 29 - wind * 3, y + 4 + sway)
        moveTo(x - 9, y - 1)
        quadraticTo(x - 18, y + 2, x - 24 - wind * 3, y + 9 + sway)
    }
    wing(open, pose.flipped)
}

// Folded along the body, or lifted over the other one's head. A storm bends it back.
private fun Sketch.wing(open: Float, bent: Float) {
    val feathers = 7
    val shoulderX = 4f
    val shoulderY = -80f
    val tipX = mix(-34f, mix(-108f, -88f, bent), open)
    val tipY = mix(-44f, mix(-134f, -184f, bent), open)
    val topX = mix(-14f, mix(-52f, -18f, bent), open)
    val topY = mix(-84f, mix(-198f, -174f, bent), open)
    val hemX = mix(-6f, -34f, open)
    val hemY = mix(-50f, mix(-132f, -134f, bent), open)
    fun curve(tip: Float, middle: Float, shoulder: Float, part: Float): Float {
        val rest = 1 - part
        return rest * rest * tip + 2 * rest * part * middle + part * part * shoulder
    }
    val xs = FloatArray(feathers + 1) { curve(tipX, hemX, shoulderX, it / feathers.toFloat()) }
    val ys = FloatArray(feathers + 1) { curve(tipY, hemY, shoulderY, it / feathers.toFloat()) }
    cut(1.3f) {
        moveTo(shoulderX, shoulderY)
        quadraticTo(topX, topY, tipX, tipY)
        for (i in 0 until feathers) {
            val hang = mix(3f, 11f, open) * (1 - i * 0.7f / feathers)
            quadraticTo((xs[i] + xs[i + 1]) / 2 + 1, (ys[i] + ys[i + 1]) / 2 + hang, xs[i + 1], ys[i + 1])
        }
    }
    for (i in 1 until feathers - 1) {
        val edgeX = curve(tipX, topX, shoulderX, i / feathers.toFloat())
        val edgeY = curve(tipY, topY, shoulderY, i / feathers.toFloat())
        stroke(1.3f, color = paper) {
            moveTo(xs[i], ys[i])
            quadraticTo((xs[i] + edgeX) / 2 - 2, (ys[i] + edgeY) / 2, mix(xs[i], edgeX, 0.72f), mix(ys[i], edgeY, 0.72f))
        }
    }
}

private fun Sketch.boot(walked: Float, hip: Float, bone: Float, reach: Float, pose: Pose, color: Color) {
    val foot = foot(walked, reach * pose.stride, 10 * pose.stride, toes = 6 * pose.stride)
    stroke(7f, color = color) { through(limb(0f, hip, foot.x, foot.y - 9, bone, -1)) }
    placed(foot.x, foot.y, foot.tilt * pose.stride) {
        fill(color = color) {
            moveTo(-5.5f, -17f)
            lineTo(5f, -17f)
            lineTo(5.5f, -8f)
            quadraticTo(14f, -7f, 14.5f, 0f)
            lineTo(-6f, 0f)
            close()
        }
        line(-6f, -13.5f, 5.6f, -13.5f, 1.4f, color = paper)
    }
}

private fun Sketch.arm(x: Float, y: Float, handX: Float, handY: Float, bone: Float, wide: Float) {
    val arm = limb(x, y, handX, handY, bone, 1)
    stroke(wide + 3.4f, color = paper) { through(arm) }
    stroke(wide) { through(arm) }
    dot(arm[4], arm[5], wide * 0.62f)
}

private fun Sketch.face(x: Float, y: Float, radius: Float) = placed(x, y, 0f, radius) {
    fill { addOval(Rect(-0.95f, -1f, 0.95f, 1f)) }
    fill {
        moveTo(0.75f, -0.3f)
        quadraticTo(1.55f, 0.15f, 0.75f, 0.4f)
        close()
    }
    dot(0.5f, -0.08f, 0.15f, color = paper)
    stroke(0.13f, color = paper) { arc(0.5f, 0.42f, 0.27f, 0.25f, 1.5f, true) }
}

private fun Sketch.beanie(x: Float, y: Float, radius: Float) = placed(x, y, 0f, radius) {
    stroke(0.15f, color = paper) {
        moveTo(-1f, -0.34f)
        quadraticTo(0f, -0.68f, 1f, -0.4f)
    }
    fill {
        moveTo(-1.05f, -0.48f)
        cubicTo(-1.1f, -1.75f, 1.05f, -1.9f, 1.05f, -0.55f)
        quadraticTo(0f, -0.82f, -1.05f, -0.48f)
        close()
    }
    dot(-0.1f, -1.65f, 0.36f)
}

// The pleated plastic hood that's called a rain-mate.
private fun Sketch.rainHood() {
    cut(0.13f) {
        moveTo(0.72f, -0.95f)
        cubicTo(0.2f, -1.75f, -1.35f, -1.5f, -1.42f, -0.35f)
        cubicTo(-1.45f, 0.35f, -1.1f, 0.85f, -0.95f, 1.25f)
        quadraticTo(-0.3f, 0.95f, 0.42f, 1.12f)
        cubicTo(-0.25f, 0.5f, -0.1f, -0.45f, 0.72f, -0.95f)
    }
    fun pleat(x: Float, y: Float, viaX: Float, viaY: Float) = stroke(0.11f, color = paper) {
        moveTo(x, y)
        quadraticTo(viaX, viaY, -0.62f, 0.82f)
    }
    pleat(0.3f, -1.18f, -0.35f, -0.35f)
    pleat(-0.28f, -1.32f, -0.62f, -0.35f)
    pleat(-0.88f, -1.1f, -0.85f, -0.2f)
    pleat(-1.3f, -0.5f, -1f, 0.1f)
    // the bow under the chin
    cut(0.09f) { through(floatArrayOf(0.42f, 1.2f, 0.02f, 1f, 0.02f, 1.55f, 0.42f, 1.28f, 0.86f, 1.52f, 0.86f, 0.98f)) }
}

// Held at 0. In a storm it turns inside out.
private fun Sketch.umbrella(long: Float, fullWidth: Float, fullHeight: Float, open: Float, flipped: Float, snow: Boolean) {
    // the ribs swing out from the pole, so the cloth starts long and narrow
    val wide = mix(5f, fullWidth, sin(open * HALF_TURN / 2))
    val high = mix(38f, fullHeight, open) + 10 * sin(open * HALF_TURN)
    val tall = high * (1 - flipped * 1.75f)
    val top = -mix(long * 0.64f, long, open)
    val rim = top + high * 0.93f * (1 - flipped)
    line(0f, 9f, 0f, top, 2.6f)
    stroke(2.6f) { arc(-4f, 9f, 4f, 0f, HALF_TURN, true) }
    fun Path.dome() {
        moveTo(-wide, rim)
        cubicTo(-wide * 0.86f, rim - tall * 1.34f, wide * 0.86f, rim - tall * 1.34f, wide, rim)
    }
    cut {
        dome()
        for (i in 0..5) {
            val start = wide - i * wide / 3
            quadraticTo(start - wide / 6, rim - (if (flipped > 0.5f) -4 else 7) * open, start - wide / 3, rim)
        }
    }
    if (open > 0) for (i in -2..2) {
        val x = i * wide / 3
        stroke(1.4f * (open * 4).coerceAtMost(1f), color = paper) {
            moveTo(x, rim - 1)
            quadraticTo(x * 0.84f, rim - tall * 0.8f, 0f, rim - tall)
        }
    }
    line(0f, rim - tall, 0f, rim - tall - 8, 2.6f)
    if (!snow || open < 0.9f) return
    fun edge(part: Float) = rim - tall * (0.5f + 0.3f * sin(part * HALF_TURN))
    fun Path.drift() {
        moveTo(-wide * 0.8f, edge(0f))
        for (i in 0 until 8) {
            val start = wide * (-0.8f + i * 0.2f)
            quadraticTo(start + wide * 0.1f, edge((i + 0.5f) / 8) + 9, start + wide * 0.2f, edge((i + 1) / 8f))
        }
    }
    inside(Path().apply { dome() }) {
        fill {
            drift()
            lineTo(wide, rim - tall * 2)
            lineTo(-wide, rim - tall * 2)
            close()
        }
        stroke(1.7f, color = paper) { drift() }
    }
}
