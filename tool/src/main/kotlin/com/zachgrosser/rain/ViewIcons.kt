package com.zachgrosser.rain

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.painter.Painter

// Drawn on 24 by 24, with the weight of LightOS's own icons.
class ViewIcon(private val view: ChartView, private val color: Color) : Painter() {
    override val intrinsicSize = Size.Unspecified

    override fun DrawScope.onDraw() = scale(size.minDimension / 24, size.minDimension / 24, Offset.Zero) {
        val pen = Stroke(1.9f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        fun draw(build: Path.() -> Unit) = drawPath(Path().apply(build), color, style = pen)
        when (view) {
            ChartView.Dog -> {
                fun limb(x1: Float, y1: Float, x2: Float, y2: Float, wide: Float) =
                    drawLine(color, Offset(x1, y1), Offset(x2, y2), wide, StrokeCap.Round)
                limb(5.5f, 12.6f, 14f, 12f, 6f)
                limb(4f, 11f, 2f, 6.5f, 2f)
                limb(4.2f, 14f, 3.6f, 20.8f, 2.4f)
                limb(7.4f, 14f, 8f, 20.8f, 2.4f)
                limb(12.6f, 14f, 12f, 20.8f, 2.4f)
                limb(15.6f, 13f, 16.4f, 20.8f, 2.4f)
                limb(14.5f, 11f, 17f, 6.8f, 5f)
                limb(17.5f, 6.8f, 21.6f, 7.8f, 2.8f)
            }
            ChartView.Heron -> {
                drawPath(
                    Path().apply {
                        moveTo(1.5f, 16.5f)
                        cubicTo(5f, 11f, 10f, 9.5f, 13.5f, 11f)
                        cubicTo(15f, 14.5f, 11f, 17.5f, 7f, 16.3f)
                        close()
                    },
                    color,
                )
                draw {
                    moveTo(12.3f, 12.3f)
                    cubicTo(18f, 10.5f, 9.5f, 7f, 13.5f, 3.6f)
                    lineTo(15f, 3.4f)
                    lineTo(22.5f, 5.6f)
                }
                draw {
                    moveTo(13.5f, 3.6f)
                    lineTo(9.3f, 4.6f)
                }
                draw {
                    moveTo(8f, 16.5f)
                    lineTo(7.2f, 22f)
                    moveTo(10.8f, 16f)
                    lineTo(12f, 22f)
                }
            }
            ChartView.Clock -> {
                drawCircle(color, 9f, Offset(12f, 12f), style = pen)
                draw {
                    moveTo(12f, 6.8f)
                    lineTo(12f, 12f)
                    lineTo(15.6f, 14.2f)
                }
            }
            ChartView.Window -> {
                drawRect(color, Offset(3.5f, 3.5f), Size(17f, 17f), style = pen)
                draw {
                    moveTo(12f, 3.5f)
                    lineTo(12f, 20.5f)
                }
                draw {
                    moveTo(3.5f, 11f)
                    lineTo(20.5f, 11f)
                }
                draw {
                    moveTo(2f, 20.5f)
                    lineTo(22f, 20.5f)
                }
            }
        }
    }
}
