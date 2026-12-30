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

// Two bones from one point towards another, bent at the knee or the elbow.
private fun limb(x: Float, y: Float, toX: Float, toY: Float, bone: Float, bend: Int): FloatArray {
    val far = hypot(toX - x, toY - y).coerceIn(1f, bone * 2 - 0.1f)
    val angle = atan2(toY - y, toX - x)
    val knee = angle + bend * acos((far / (2 * bone)).coerceIn(-1f, 1f))
    return floatArrayOf(x, y, x + cos(knee) * bone, y + sin(knee) * bone, x + cos(angle) * far, y + sin(angle) * far)
}

// The ground is at 0. walked counts steps, two to a stride.
fun Sketch.walker(walked: Float, pose: Pose, wind: Float, snow: Boolean) {
    val bob = abs(sin(walked * TURN)) * 2.2f * pose.stride
    val sway = sin(walked * TURN * 2) * 2 * pose.stride

    leg(walked + 0.5f, pose.stride, -52 + bob, shade(0.6f))
    shifted(0f, bob) {
        stroke(5f) {
            moveTo(-3f, -99f)
            cubicTo(-14f, -101 + sway, -20f, -92 - sway, -30 - wind * 5, -97 + sway * 2 - wind * 3)
        }
    }
    leg(walked, pose.stride, -52 + bob, ink)
    shifted(0f, bob) {
        fill {
            moveTo(-7f, -98f)
            cubicTo(-14f, -84f, -15f, -62f, -19 - sway - wind * 2, -38f)
            quadraticTo(-2f, -33f, 15 + sway, -38f)
            cubicTo(13f, -60f, 14f, -84f, 7f, -98f)
            close()
        }
        stroke(1.6f, color = paper) {
            moveTo(5f, -92f)
            cubicTo(8f, -74f, 7f, -56f, 8f, -38f)
        }
        for (button in listOf(-80f, -68f, -56f)) dot(3.4f, button, 1.4f, color = paper)
        head()
        val open = pose.open
        val handX = mix(17f, 19f, open)
        val handY = mix(-58f, -82f, open) + sway * 0.4f
        val lean = mix(PI.toFloat() + 0.12f + sway * 0.02f, 0.1f - pose.flipped * 0.16f, open)
        shifted(handX, handY) { turned(lean) { umbrella(open, pose.flipped, snow) } }
        val arm = limb(1f, -91f, handX, handY, 21f, 1)
        stroke(10.5f, color = paper) { through(arm) }
        stroke(7f) { through(arm) }
        dot(handX, handY, 4.4f)
    }
}

private fun Sketch.leg(walked: Float, stride: Float, hip: Float, color: Color) {
    val part = walked - floor(walked)
    val reach = 17 * stride
    val onGround = part < 0.6f
    val swing = (part - 0.6f) / 0.4f
    val footX = if (onGround) mix(reach, -reach, part / 0.6f) else mix(-reach, reach, swing)
    val footY = if (onGround) 0f else -sin(swing * PI.toFloat()) * 11 * stride
    val tilt = if (onGround) 0f else if (swing < 0.5f) 0.5f * stride else -0.25f * stride
    stroke(7f, color = color) { through(limb(0f, hip, footX, footY - 7, 24f, -1)) }
    shifted(footX, footY) {
        turned(tilt) {
            fill(color = color) {
                moveTo(-5.5f, -13f)
                lineTo(4.5f, -13f)
                quadraticTo(5f, -7f, 13f, -5.5f)
                quadraticTo(15f, 0f, 12f, 0f)
                lineTo(-5.5f, 0f)
                close()
            }
        }
    }
}

private fun Sketch.head() {
    fill { addOval(Rect(-7.5f, -122.5f, 11.5f, -101.5f)) }
    fill {
        moveTo(10f, -115f)
        quadraticTo(17f, -110f, 10f, -108f)
        close()
    }
    stroke(1.6f, color = paper) {
        moveTo(-8f, -115.5f)
        quadraticTo(2f, -119f, 12f, -116f)
    }
    fill {
        moveTo(-8.4f, -117f)
        cubicTo(-9f, -130f, 12f, -132f, 12f, -117.6f)
        quadraticTo(2f, -120.5f, -8.4f, -117f)
        close()
    }
    dot(1f, -129f, 3.6f)
    dot(7.2f, -112.5f, 1.5f, color = paper)
    stroke(1.3f, color = paper) { arc(7.5f, -107.6f, 2.6f, 0.3f, 1.4f, true) }
}

// The hand is at 0. Furled it's a walking stick, and in a storm it turns inside out.
private fun Sketch.umbrella(open: Float, flipped: Float, snow: Boolean) {
    val long = 74f
    line(0f, 9f, 0f, -mix(48f, long, open), 2.6f)
    stroke(2.6f) { arc(-4f, 9f, 4f, 0f, PI.toFloat(), true) }
    if (open <= 0.08f) {
        fill {
            moveTo(-4.5f, -8f)
            quadraticTo(-3f, -30f, 0f, -46f)
            quadraticTo(3f, -30f, 4.5f, -8f)
            close()
        }
        return
    }
    val wide = 5 + 53 * open
    val tall = 30 * open * (1 - flipped * 1.7f)
    val rim = -long + 28 * (1 - flipped)
    fill {
        moveTo(-wide, rim)
        cubicTo(-wide * 0.8f, rim - tall * 1.35f, wide * 0.8f, rim - tall * 1.35f, wide, rim)
        for (i in 0..3) {
            val start = wide - i * wide / 2
            quadraticTo(start - wide / 4, rim - (if (flipped > 0.5f) -5 else 8) * open, start - wide / 2, rim)
        }
    }
    for (rib in listOf(-0.5f, 0f, 0.5f)) {
        stroke(1.5f, color = paper) {
            moveTo(rib * wide, rim - 1)
            quadraticTo(rib * wide * 0.8f, rim - tall * 0.75f, 0f, rim - tall)
        }
    }
    line(0f, rim - tall, 0f, rim - tall - 8, 2.6f)
    if (snow && open > 0.9f) {
        stroke(1.6f, color = paper) {
            fun edge(part: Float) = rim - tall * (0.62f + 0.3f * sin(part * PI.toFloat()))
            moveTo(-wide * 0.72f, edge(0f))
            for (i in 0 until 8) {
                val start = wide * (-0.72f + i * 0.18f)
                quadraticTo(start + wide * 0.09f, edge((i + 0.5f) / 8) + 9, start + wide * 0.18f, edge((i + 1) / 8f))
            }
        }
    }
}

fun Sketch.dog(walked: Float, pose: Pose) {
    val pace = walked * 1.7f
    fun leg(x: Float, offset: Float, color: Color) {
        val angle = (pace + offset) * TURN
        line(x, -13f, x + sin(angle) * 6 * pose.stride, -1 - max(0f, cos(angle)) * 3 * pose.stride, 5f, color = color)
    }
    leg(-19f, 0f, shade(0.6f))
    leg(15f, 0.5f, shade(0.6f))
    leg(-15f, 0.5f, ink)
    leg(19f, 0f, ink)
    shifted(0f, sin(walked * TURN * 2) * 1.2f * pose.stride) {
        fill {
            moveTo(-22f, -22f)
            cubicTo(-10f, -25f, 10f, -23f, 20f, -26f)
            cubicTo(30f, -22f, 28f, -9f, 18f, -9f)
            cubicTo(6f, -7f, -10f, -7f, -20f, -9f)
            cubicTo(-28f, -11f, -28f, -21f, -22f, -22f)
        }
        stroke(3.4f) {
            moveTo(-23f, -19f)
            quadraticTo(-33f, -22f, -36 + pose.wag * 3, -33 + abs(pose.wag))
        }
        fill {
            moveTo(16f, -25f)
            cubicTo(18f, -40f, 31f, -42f, 35f, -35f)
            quadraticTo(44f, -32f, 48f, -29f)
            quadraticTo(48f, -25f, 42f, -25f)
            cubicTo(34f, -24f, 30f, -22f, 26f, -17f)
            close()
        }
        dot(34f, -33f, 1.4f, color = paper)
        dot(47f, -28.5f, 1.8f, color = paper)
        val ear: Path.() -> Unit = {
            moveTo(24f, -38f)
            cubicTo(16f, -36f, 15f, -24f, 20f, -20f)
            cubicTo(27f, -21f, 28f, -31f, 24f, -38f)
            close()
        }
        fill(build = ear)
        stroke(1.6f, color = paper, build = ear)
    }
}
