package dev.ambar.widgets.weather

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.unit.dp
import dev.ambar.widgets.ui.AmbarColors

@Composable
internal fun Chance(percent: Int?) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        Canvas(Modifier.size(10.dp)) {
            scale(size.width / 12f, pivot = Offset.Zero) {
                val drop = Path().apply {
                    moveTo(6f, 1f)
                    cubicTo(4f, 4f, 2.5f, 5f, 2.5f, 7.5f)
                    cubicTo(2.5f, 12f, 9.5f, 12f, 9.5f, 7.5f)
                    cubicTo(9.5f, 5f, 8f, 4f, 6f, 1f)
                    close()
                }
                drawPath(drop, if ((percent ?: 0) >= 50) Amber else Muted, style = Stroke(1.5f))
            }
        }
        Text(percent?.let { "$it%" } ?: "—", color = Muted, style = MaterialTheme.typography.bodySmall, maxLines = 1)
    }
}

@Composable
internal fun WeatherSymbol(code: Int?, night: Boolean = false) {
    if (code == null || Forecast.condition(code) == null) {
        Box(Modifier.size(26.dp), contentAlignment = Alignment.Center) { Text("—", color = Muted) }
        return
    }
    Canvas(Modifier.size(26.dp)) {
        scale(size.width / 32f, pivot = Offset.Zero) {
            val stroke = Stroke(width = 2.2f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            if (code <= 2) {
                val center = if (code == 0) Offset(16f, 16f) else Offset(12f, 12f)
                val radius = if (code == 0) 8f else 6f
                if (night) {
                    fun disc(origin: Offset) = Path().apply { addOval(androidx.compose.ui.geometry.Rect(origin, radius + 2f)) }
                    drawPath(Path.combine(PathOperation.Difference, disc(center),
                        disc(center + Offset(radius * .78f, -radius * .72f))), Amber, style = stroke)
                } else {
                    drawCircle(Amber, radius, center, style = stroke)
                    repeat(8) { i ->
                        rotate(i * 45f, center) {
                            drawLine(Amber, center + Offset(0f, radius + 3.5f),
                                center + Offset(0f, radius + 5.5f), stroke.width, StrokeCap.Round)
                        }
                    }
                }
            }
            if (code != 0) {
                val y = when (code) { 1, 2 -> 27f; 3 -> 24f; else -> 19f }
                val cloud = Path().apply {
                    moveTo(9f, y)
                    cubicTo(1f, y, 1f, y - 10f, 8f, y - 10f)
                    cubicTo(10f, y - 19f, 22f, y - 18f, 23f, y - 10f)
                    cubicTo(31f, y - 11f, 32f, y, 24f, y)
                    close()
                }
                drawPath(cloud, AmbarColors.surface)
                drawPath(cloud, if (code == 3) Amber else Ink, style = stroke)
                when (code) {
                    45, 48 -> repeat(2) { i ->
                        val top = 23f + i * 4f
                        drawLine(Muted, Offset(7f + 3f * i, top), Offset(23f + 3f * i, top), 2f, StrokeCap.Round)
                    }
                    71, 73, 75, 77, 85, 86 -> repeat(3) { i ->
                        drawCircle(Ink, 1.8f, Offset(8f + 8f * i, if (i == 1) 28f else 24f))
                    }
                    in 95..99 -> drawPath(Path().apply {
                        moveTo(17f, 16f)
                        lineTo(11f, 24f)
                        lineTo(19f, 24f)
                        lineTo(14f, 30f)
                    }, Amber, style = stroke)
                    in 51..82 -> repeat(3) { i ->
                        val point = Offset(10f + i * 7f, if (i == 1) 25f else 23f)
                        drawLine(Amber, point, point + Offset(-2f, 4f), stroke.width, StrokeCap.Round)
                    }
                }
            }
        }
    }
}
