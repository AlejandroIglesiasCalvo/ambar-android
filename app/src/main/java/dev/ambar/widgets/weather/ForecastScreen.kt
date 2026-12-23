package dev.ambar.widgets.weather

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.ambar.widgets.R
import dev.ambar.widgets.spanish
import dev.ambar.widgets.ui.AmbarColors
import dev.ambar.widgets.ui.SurfaceCard
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt

internal val Amber = AmbarColors.primary
internal val Ink = AmbarColors.onSurface
internal val Muted = AmbarColors.onSurfaceVariant
internal val ClockFormat = DateTimeFormatter.ofPattern("HH:mm")
private val dateFormat = DateTimeFormatter.ofPattern("EEEE, d 'de' MMMM", spanish)

@Composable
internal fun ForecastScreen(
    snapshot: LocalWeather?, now: Long, busy: Boolean, canRefresh: Boolean,
    onBack: () -> Unit, onRefresh: () -> Unit, onSettings: () -> Unit
) {
    val data = snapshot?.takeIf { it.fresh(now) }
    val outlook = data?.outlook
    val current = outlook?.local(now) ?: Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault())
    val days = outlook?.upcomingDays(now).orEmpty()
    val today = days.firstOrNull { it.date == current.toLocalDate() }
    val hours = outlook?.upcomingHours(now, data.daytime).orEmpty()
    val night = outlook?.isNight(now, data.daytime) ?: (data?.daytime == false)
    Surface(Modifier.fillMaxSize(), color = AmbarColors.background, contentColor = Ink) {
        BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding(), contentAlignment = Alignment.TopCenter) {
            val wide = maxWidth >= 680.dp
            val gutter = if (wide) 24.dp else 16.dp
            Column(Modifier.widthIn(max = 1000.dp).fillMaxWidth()) {
                Row(Modifier.padding(horizontal = gutter - 8.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Volver") }
                    Column(Modifier.weight(1f).padding(horizontal = 4.dp)) {
                        Text(data?.place ?: "Tiempo", Modifier.semantics { heading() },
                            style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold,
                            maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(current.format(dateFormat).replaceFirstChar { it.titlecase(spanish) },
                            style = MaterialTheme.typography.bodySmall, color = Muted)
                    }
                    if (canRefresh) IconButton(onClick = onRefresh, enabled = !busy) {
                        if (busy) CircularProgressIndicator(Modifier.size(20.dp), color = Amber, strokeWidth = 2.dp)
                        else Icon(Icons.Default.Refresh, "Actualizar previsión", tint = Amber)
                    }
                    IconButton(onClick = onSettings) { Icon(Icons.Default.Settings, "Ajustes de Tiempo", tint = Muted) }
                }
                Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = gutter, vertical = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    if (data == null) {
                        if (busy || snapshot == null) {
                            LinearProgressIndicator(Modifier.fillMaxWidth())
                            Text("Buscando la previsión…", color = Muted)
                        } else {
                            ForecastPanel {
                                SectionTitle(snapshot.problem)
                                Text(if (canRefresh) "Comprueba la conexión y vuelve a intentarlo con la ubicación activa."
                                    else "Configura la ubicación para consultar el tiempo de tu zona.", color = Muted)
                                Button(onClick = if (canRefresh) onRefresh else onSettings) {
                                    Text(if (canRefresh) "Reintentar" else "Configurar Tiempo")
                                }
                            }
                        }
                    } else {
                        CurrentConditions(data, today, night)
                        if (wide && outlook != null && days.isNotEmpty()) {
                            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                                    HourlyForecast(data, hours, now)
                                    Conditions(data, today, now)
                                }
                                Box(Modifier.weight(1f)) { DailyForecast(outlook, days, now, wide = true) }
                            }
                        } else {
                            HourlyForecast(data, hours, now)
                            if (outlook != null && days.isNotEmpty()) DailyForecast(outlook, days, now)
                            Conditions(data, today, now)
                        }
                        val updated = outlook?.local(data.updated)
                            ?: Instant.ofEpochMilli(data.updated).atZone(ZoneId.systemDefault())
                        Text("Ámbar  ·  Open-Meteo  ·  Actualizado a las ${updated.format(ClockFormat)}",
                            Modifier.align(Alignment.CenterHorizontally).padding(vertical = 8.dp),
                            color = Muted, style = MaterialTheme.typography.bodySmall)
                    }
                    Spacer(Modifier.height(8.dp))
                }
            }
        }
    }
}

@Composable
internal fun ForecastPanel(content: @Composable ColumnScope.() -> Unit) {
    SurfaceCard {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
    }
}

@Composable
internal fun SectionTitle(label: String) {
    Text(label, Modifier.semantics { heading() }, fontWeight = FontWeight.SemiBold,
        style = MaterialTheme.typography.titleMedium, color = Ink)
}

/** Map luminance to the application's warm palette, retaining the lighthouse highlights. */
private fun landscapeTint(night: Boolean, clear: Boolean): ColorFilter {
    val tint = if (clear) AmbarColors.primary else AmbarColors.onPrimaryContainer
    val light = if (night) .82f else 1.24f
    val matrix = ColorMatrix()
    listOf(tint.red, tint.green, tint.blue).forEachIndexed { row, value ->
        matrix[row, 0] = .25f * light * value
        matrix[row, 1] = .60f * light * value
        matrix[row, 2] = .15f * light * value
        matrix[row, 4] = 8f
    }
    return ColorFilter.colorMatrix(matrix)
}

@Composable
private fun CurrentConditions(data: LocalWeather, today: Day?, night: Boolean) {
    val clear = data.sky == Forecast.sky(0) || data.sky == Forecast.sky(2)
    val filter = remember(night, clear) { landscapeTint(night, clear) }
    val base = AmbarColors.surface
    SurfaceCard(padding = PaddingValues(0.dp)) {
        Box(Modifier.fillMaxWidth()) {
            Image(painterResource(R.drawable.weather_coast), null, Modifier.matchParentSize(),
                contentScale = ContentScale.Crop, alignment = BiasAlignment(1f, -.23f), colorFilter = filter)
            Box(Modifier.matchParentSize().background(Brush.horizontalGradient(
                0f to base, .24f to base.copy(alpha = .94f), .58f to base.copy(alpha = .48f),
                .85f to Color.Transparent)).background(Brush.verticalGradient(
                .5f to Color.Transparent, 1f to base.copy(alpha = .82f))))
            Column(Modifier.padding(horizontal = 20.dp, vertical = 16.dp)) {
                Text("${data.degrees!!.roundToInt()}°", color = Ink, fontSize = 72.sp, lineHeight = 76.sp,
                    letterSpacing = (-3).sp, fontWeight = FontWeight.Medium)
                Text(data.sky, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold,
                    color = Amber)
                Spacer(Modifier.height(14.dp))
                if (today != null) {
                    Text("↑ ${today.high.roundToInt()}°    ↓ ${today.low.roundToInt()}°",
                        style = MaterialTheme.typography.titleMedium, color = Ink)
                }
                data.feelsLike?.let {
                    Text("Sensación térmica $it°", style = MaterialTheme.typography.bodyMedium, color = Ink)
                }
            }
        }
    }
}
