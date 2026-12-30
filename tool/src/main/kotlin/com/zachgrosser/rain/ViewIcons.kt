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
            ChartView.Walk -> {
                draw {
                    moveTo(3f, 12.5f)
                    cubicTo(3f, 1.5f, 21f, 1.5f, 21f, 12.5f)
                    quadraticTo(18f, 9.8f, 15f, 12.5f)
                    quadraticTo(12f, 9.8f, 9f, 12.5f)
                    quadraticTo(6f, 9.8f, 3f, 12.5f)
                    close()
                }
                draw {
                    moveTo(12f, 11.5f)
                    lineTo(12f, 19f)
                    cubicTo(12f, 22f, 8f, 22f, 8f, 19f)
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
