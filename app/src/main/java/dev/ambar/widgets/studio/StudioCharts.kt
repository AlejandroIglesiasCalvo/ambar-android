package dev.ambar.widgets.studio

import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import androidx.core.graphics.ColorUtils
import kotlin.math.min

/** Discontinuities are explicit. Unknown readings must not be joined or replaced with zero. */
internal object StudioCharts {
    val sample = listOf(17f, 19f, 18.5f, 20f, 21f, 21.3f, 20.5f, 20.9f, null, 21f, 21.7f, 21.5f)

    fun series(canvas: Canvas, area: RectF, samples: List<Float?>, color: Int): Boolean {
        val points = samples.map { it?.takeIf(Float::isFinite) }
        val low = points.filterNotNull().minOrNull()?.toDouble() ?: return false
        val high = points.filterNotNull().maxOrNull()!!.toDouble()
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            strokeWidth = 2f
            this.color = color
        }
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(0f, area.top, 0f, area.bottom, ColorUtils.setAlphaComponent(color, 72),
                ColorUtils.setAlphaComponent(color, 0), Shader.TileMode.CLAMP)
        }
        var previous: Float? = null
        var startX = 0f
        var previousX = 0f
        val path = Path()
        fun finish() {
            if (previous == null) return
            paint.style = Paint.Style.STROKE
            canvas.drawPath(path, paint)
            path.lineTo(previousX, area.bottom)
            path.lineTo(startX, area.bottom)
            path.close()
            canvas.drawPath(path, fill)
            path.rewind()
            paint.style = Paint.Style.FILL
            if (startX == previousX) canvas.drawCircle(previousX, previous!!, 1.7f, paint)
            previous = null
        }
        points.forEachIndexed { index, value ->
            val x = if (points.size == 1) area.centerX() else area.left + area.width() * index / points.lastIndex
            if (value == null) finish() else {
                val y = if (low == high) area.centerY()
                    else area.bottom - ((value - low) / (high - low)).toFloat() * area.height()
                if (previous == null) {
                    startX = x
                    path.moveTo(x, y)
                } else path.lineTo(x, y)
                previous = y
                previousX = x
                if (index == points.lastIndex) canvas.drawCircle(x, y, 2.6f, paint)
            }
        }
        finish()
        return true
    }

    fun gauge(canvas: Canvas, area: RectF, fraction: Float, track: Int, tint: Int) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = track }
        val radius = area.height() / 2f
        canvas.drawRoundRect(area, radius, radius, paint)
        if (!fraction.isFinite() || fraction <= 0f) return
        val w = area.width() * min(fraction, 1f)
        paint.color = tint
        canvas.drawRoundRect(area.left, area.top, area.left + w, area.bottom, radius, radius, paint)
    }

    private fun glyph(canvas: Canvas, x: Float, y: Float, size: Float, color: Int, draw: (Paint) -> Unit) {
        val saved = canvas.save()
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            style = Paint.Style.STROKE
            strokeWidth = 1.9f
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        canvas.translate(x, y - size / 2)
        canvas.scale(size / 24f, size / 24f)
        draw(paint)
        canvas.restoreToCount(saved)
    }

    fun sky(canvas: Canvas, name: String, size: Float, cy: Float, tint: Int) {
        glyph(canvas, 0f, cy, size, tint) { paint ->
            when (name) {
                "Despejado" -> {
                    canvas.drawCircle(12f, 12f, 5f, paint)
                    repeat(8) {
                        canvas.drawLine(12f, 1.5f, 12f, 4f, paint)
                        canvas.rotate(45f, 12f, 12f)
                    }
                }
                "Niebla" -> repeat(4) {
                    val y = 5f + it * 4.5f
                    val shift = if (it % 2 == 0) 3f else 0f
                    canvas.drawLine(2f + shift, y, 19f + shift, y, paint)
                }
                else -> {
                    if (name == "Nubes y claros") {
                        canvas.drawArc(RectF(11f, 3f, 20f, 12f), 202f, 180f, false, paint)
                        canvas.drawLine(16f, .8f, 16f, 1f, paint)
                        canvas.drawLine(21f, 3f, 22f, 2f, paint)
                        canvas.drawLine(22f, 8f, 23f, 8f, paint)
                    }
                    val cloud = Path().apply {
                        moveTo(6f, 17f)
                        cubicTo(1f, 17f, .6f, 10f, 6f, 9.5f)
                        cubicTo(7f, 4f, 15f, 4f, 16f, 10f)
                        cubicTo(23.5f, 8f, 23.8f, 17f, 18f, 17f)
                        close()
                    }
                    canvas.drawPath(cloud, paint)
                    when (name) {
                        "Tormenta" -> canvas.drawPath(Path().apply {
                            moveTo(13f, 16f)
                            lineTo(10f, 20f)
                            lineTo(14f, 20f)
                            lineTo(12f, 23f)
                        }, paint)
                        "Lluvia", "Llovizna", "Chubascos" -> repeat(3) {
                            val x = 7f + it * 5f
                            canvas.drawLine(x, 20f, x - 1f, 22f, paint)
                        }
                        "Nieve" -> repeat(3) { canvas.drawCircle(7f + it * 5f, 21f, .6f, paint) }
                    }
                }
            }
        }
    }

    fun icon(canvas: Canvas, part: Part, x: Float, y: Float, size: Float, color: Int) {
        glyph(canvas, x, y, size, color) { paint ->
            when (part) {
                Part.DOT -> {
                    paint.strokeWidth = 2.6f
                    listOf(2f, 6f, 9f, 5f, 2.5f).forEachIndexed { i, radius ->
                        val cx = 3f + 4.5f * i
                        canvas.drawLine(cx, 12f - radius, cx, 12f + radius, paint)
                    }
                }
                Part.HOME -> canvas.drawPath(Path().apply {
                    moveTo(3f, 10f)
                    lineTo(12f, 2f)
                    lineTo(21f, 10f)
                    lineTo(21f, 21f)
                    lineTo(15f, 21f)
                    lineTo(15f, 14f)
                    lineTo(9f, 14f)
                    lineTo(9f, 21f)
                    lineTo(3f, 21f)
                    close()
                }, paint)
                Part.SETTINGS -> repeat(3) {
                    val cy = 5f + 7f * it
                    val cx = if (it == 1) 15f else 8f
                    canvas.drawLine(2f, cy, cx - 2.4f, cy, paint)
                    canvas.drawLine(cx + 2.4f, cy, 22f, cy, paint)
                    canvas.drawCircle(cx, cy, 2.4f, paint)
                }
                Part.REFRESH -> repeat(2) {
                    canvas.drawArc(RectF(3.5f, 3.5f, 20.5f, 20.5f), 202f, 136f, false, paint)
                    canvas.drawLine(20f, 4f, 20f, 9f, paint)
                    canvas.drawLine(20f, 9f, 15f, 9f, paint)
                    canvas.rotate(180f, 12f, 12f)
                }
                else -> Unit
            }
        }
    }
}
