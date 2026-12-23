package dev.ambar.widgets.weather

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.sp
import dev.ambar.widgets.spanish
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import kotlin.math.roundToInt

private val hourDescription = DateTimeFormatter.ofPattern("EEEE HH:mm", spanish)
private val dayDescription = DateTimeFormatter.ofPattern("d 'de' MMMM", spanish)

@Composable
internal fun HourlyForecast(data: LocalWeather, hours: List<ForecastHour>, now: Long) {
    val outlook = data.outlook
    ForecastPanel {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            SectionTitle("Por horas")
            Spacer(Modifier.weight(1f))
            val rain = outlook?.rain(now).orEmpty()
            if (rain.isNotEmpty()) Text(rain, color = Amber, fontSize = 14.sp)
        }
        if (hours.isEmpty() || outlook == null) {
            Text("Sin previsión por horas", color = Muted)
            if (data.tomorrow.isNotBlank()) Text(data.tomorrow)
            return@ForecastPanel
        }
        val temperatures = hours.map { hour ->
            if (hour.time <= now) data.degrees?.roundToInt() else hour.temperature
        }
        val values = temperatures.filterNotNull()
        val low = values.minOrNull() ?: 0
        val range = ((values.maxOrNull() ?: 0) - low).coerceAtLeast(4)
        val levels = temperatures.map { it?.let { 1f - (it - low).toFloat() / range } }
        val scroll = rememberScrollState()
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val min = 48.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
            val count = (maxWidth / min).toInt().coerceAtLeast(1)
            HourCurve(Modifier.horizontalScroll(scroll), maxWidth / count, hours, levels, temperatures, now, outlook)
        }
        Canvas(Modifier.fillMaxWidth().height(3.dp)) {
            if (scroll.maxValue == 0) return@Canvas
            val width = size.width * scroll.viewportSize / (scroll.maxValue.toFloat() + scroll.viewportSize)
            val x = (size.width - width) * scroll.value / scroll.maxValue
            drawLine(Muted.copy(alpha = .14f), Offset(0f, center.y), Offset(size.width, center.y),
                size.height, StrokeCap.Round)
            drawLine(Muted.copy(alpha = .65f), Offset(x, center.y), Offset(x + width, center.y),
                size.height, StrokeCap.Round)
        }
    }
}

@Composable
private fun HourCurve(
    modifier: Modifier, width: Dp, hours: List<ForecastHour>,
    levels: List<Float?>, temperatures: List<Int?>, now: Long, outlook: Outlook
) {
    val labelHeight = with(LocalDensity.current) { 24.sp.toDp() }
    Row(modifier.drawBehind {
        val step = width.roundToPx().toFloat()
        val shade = Brush.verticalGradient(listOf(Amber.copy(alpha = .17f), Color.Transparent),
            startY = size.height - 44.dp.toPx(), endY = size.height)
        var previous: Offset? = null
        levels.forEachIndexed { index, level ->
            val point = level?.let { Offset(step * (index + .5f), size.height - (40 - 32 * it).dp.toPx()) }
            val last = previous
            if (point != null && last != null && hours[index].time - hours[index - 1].time == 3_600_000L) {
                val line = Path().apply {
                    moveTo(last.x, last.y)
                    cubicTo(last.x + step / 2, last.y, point.x - step / 2, point.y, point.x, point.y)
                }
                drawPath(line, Amber, style = Stroke(width = 2.dp.toPx()))
                line.lineTo(point.x, size.height)
                line.lineTo(last.x, size.height)
                line.close()
                drawPath(line, shade)
            }
            if (last != null) drawCircle(Ink, 3.dp.toPx(), last)
            previous = point
        }
        previous?.let { drawCircle(Ink, 3.dp.toPx(), it) }
    }) {
        hours.forEachIndexed { i, hour ->
            val time = outlook.local(hour.time)
            val label = when {
                hour.time <= now -> "Ahora"
                time.minute != 0 -> time.format(ClockFormat)
                else -> "${time.hour} h"
            }
            val description = listOfNotNull(
                if (hour.time <= now) "Ahora" else time.format(hourDescription),
                Forecast.condition(hour.code),
                hour.probability?.let { "$it % de precipitación" },
                temperatures[i]?.let { "$it grados" }
            ).joinToString(", ")
            Column(Modifier.width(width).clearAndSetSemantics { contentDescription = description },
                horizontalAlignment = Alignment.CenterHorizontally) {
                Text(label, color = if (hour.time <= now) Amber else Ink, fontSize = 13.sp)
                Spacer(Modifier.height(6.dp))
                WeatherSymbol(hour.code, hour.night)
                Spacer(Modifier.height(4.dp))
                Chance(hour.probability)
                Box(Modifier.height(labelHeight + 44.dp)) {
                    Text(temperatures[i]?.let { "$it°" } ?: "—",
                        Modifier.offset(y = (32 * (levels[i] ?: .5f)).dp),
                        fontSize = 15.sp, lineHeight = 18.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
internal fun DailyForecast(outlook: Outlook, days: List<Day>, now: Long, wide: Boolean = false) {
    val first = outlook.local(now).toLocalDate()
    val minimum = days.minOf { it.low }
    val range = (days.maxOf { it.high } - minimum).coerceAtLeast(1.0)
    var selected by rememberSaveable { mutableStateOf<Long?>(null) }
    ForecastPanel {
        SectionTitle(if (days.size == 7) "Próximos 7 días" else "Por días")
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
            val compact = maxWidth < 288.dp * scale
            val showRain = maxWidth >= 260.dp * scale
            val temperatureWidth = (if (minimum <= -9.5) 36.dp else 27.dp) * scale
            Column {
                days.forEach { day ->
                    val epoch = day.date.toEpochDay()
                    val expanded = selected == epoch
                    val label = when (day.date) {
                        first -> "Hoy"
                        first.plusDays(1) -> "Mañana"
                        else -> day.date.dayOfWeek.getDisplayName(TextStyle.FULL, spanish)
                            .replaceFirstChar { it.titlecase(spanish) }
                    }
                    val name = Forecast.condition(day.code)
                    val low = day.low.roundToInt()
                    val high = day.high.roundToInt()
                    val description = listOfNotNull(label, name, day.probability?.let { "$it % de precipitación" },
                        "Mínima $low grados", "Máxima $high grados").joinToString(", ")
                    Row(Modifier.fillMaxWidth().heightIn(min = if (wide) 58.dp else 48.dp)
                        .semantics(mergeDescendants = true) {
                            stateDescription = if (expanded) "Desplegado" else "Contraído"
                        }
                        .clickable(onClickLabel = if (expanded) "Ocultar detalle" else "Ver detalle") {
                            selected = if (expanded) null else epoch
                        }.clearAndSetSemantics { contentDescription = description },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(label, if (compact) Modifier.weight(1f)
                            else Modifier.width(78.dp * scale), fontSize = 15.sp,
                            fontWeight = if (day.date == first) FontWeight.SemiBold else FontWeight.Normal)
                        if (showRain) Box(Modifier.width(48.dp * scale),
                            contentAlignment = Alignment.Center) {
                            Chance(day.probability)
                        }
                        WeatherSymbol(day.code)
                        Spacer(Modifier.width(4.dp))
                        Text("$low°", Modifier.width(temperatureWidth), color = Muted, fontSize = 14.sp,
                            textAlign = TextAlign.End)
                        if (!compact) Canvas(Modifier.weight(1f).height(5.dp)) {
                            val left = center.y
                            val right = (size.width - left).coerceAtLeast(left)
                            fun point(t: Double) = Offset(left + (right - left) * ((t - minimum) / range).toFloat(), left)
                            drawLine(Ink.copy(alpha = .14f), Offset(left, left), Offset(right, left),
                                size.height, StrokeCap.Round)
                            drawLine(Brush.horizontalGradient(listOf(Muted, Amber)), point(day.low), point(day.high),
                                size.height, StrokeCap.Round)
                        } else Text("/", fontSize = 14.sp)
                        Text("$high°", Modifier.width(temperatureWidth), fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                        Icon(if (expanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                            null, Modifier.size(16.dp), tint = Muted)
                    }
                    if (expanded) {
                        Column(Modifier.fillMaxWidth().padding(bottom = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(listOfNotNull(day.date.format(dayDescription),
                                name, day.probability?.takeUnless { showRain }?.let { "Precipitación $it %" })
                                .joinToString("  ·  "),
                                color = Amber, fontSize = 14.sp)
                            val sun = listOfNotNull(
                                day.sunrise?.let { "Amanecer ${outlook.local(it).format(ClockFormat)}" },
                                day.sunset?.let { "Puesta de sol ${outlook.local(it).format(ClockFormat)}" })
                            if (sun.isNotEmpty()) Text(sun.joinToString("  ·  "), color = Muted, fontSize = 14.sp)
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun Conditions(data: LocalWeather, today: Day?, now: Long) {
    val outlook = data.outlook
    val details = listOfNotNull(
        data.humidity?.let { "Humedad" to "$it %" }, data.wind?.let { "Viento" to "$it km/h" },
        today?.sunrise?.let { "Amanecer" to outlook?.local(it)?.format(ClockFormat) },
        today?.sunset?.let { "Puesta de sol" to outlook?.local(it)?.format(ClockFormat) }
    )
    if (details.isEmpty()) return
    ForecastPanel {
        SectionTitle("Hoy")
        details.chunked(2).forEach { pair ->
            Row(Modifier.fillMaxWidth()) {
                pair.forEach { (label, value) ->
                    Column(Modifier.weight(1f).semantics(mergeDescendants = true) {}) {
                        Text(label, color = Muted, fontSize = 14.sp)
                        Text(value.orEmpty(), fontWeight = FontWeight.Medium, fontSize = 22.sp)
                    }
                }
            }
        }
        if (today?.sunrise != null && today.sunset != null && today.sunset > today.sunrise) {
            val position = (now - today.sunrise).toFloat() / (today.sunset - today.sunrise)
            Canvas(Modifier.fillMaxWidth().height(40.dp)) {
                val path = Path().apply {
                    moveTo(0f, size.height)
                    quadraticTo(center.x, -size.height * .6f, size.width, size.height)
                }
                drawPath(path, Amber.copy(alpha = .65f), style = Stroke(2.dp.toPx()))
                if (position in 0f..1f) drawCircle(Amber, 6.dp.toPx(),
                    Offset(position * size.width, size.height * (1f - 3.2f * position * (1f - position))))
            }
        }
    }
}
