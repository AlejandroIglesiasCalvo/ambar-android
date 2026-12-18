package dev.ambar.widgets.home

import org.json.JSONObject
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Values shown by the home widgets. No entity identifiers or raw API payloads escape this package. */
data class HomeSnapshot(
    val temperature: Double? = null,
    val watts: Double? = null,
    val kwh: Double? = null,
    val visits: Int? = null,
    val mop: String? = null,
    val weather: String? = null,
    val forecast: String? = null,
    val issues: Int? = null,
    val updated: Long = 0L,
    val stale: Boolean = true,
    val partial: Boolean = false
)

internal object HomeValueParser {
    fun number(value: String?): Double? = value
        ?.trim()
        ?.takeUnless { it.isEmpty() || it.equals("unknown", ignoreCase = true) || it.equals("unavailable", ignoreCase = true) }
        ?.toDoubleOrNull()
        ?.takeIf { it.isFinite() }

    fun count(value: String?): Int? = value
        ?.trim()
        ?.takeUnless { it.isEmpty() || it.equals("unknown", ignoreCase = true) || it.equals("unavailable", ignoreCase = true) }
        ?.toIntOrNull()
        ?.takeIf { it >= 0 }

    fun vacuumState(value: String?): String? = when (value?.trim()?.lowercase()) {
        "docked" -> "En la base"
        "cleaning" -> "Limpiando"
        "idle" -> "En espera"
        "paused" -> "Pausada"
        "returning" -> "Volviendo a la base"
        "error" -> "Error"
        "unavailable" -> "Sin conexión"
        "unknown" -> "Desconocida"
        "on" -> "Activa"
        "off" -> "Inactiva"
        null, "" -> null
        else -> null
    }

    fun weatherCondition(value: String?): String? = when (value?.trim()?.lowercase()) {
        "clear-night" -> "Despejado"
        "cloudy" -> "Nublado"
        "exceptional" -> "Condiciones excepcionales"
        "fog" -> "Niebla"
        "hail" -> "Granizo"
        "lightning" -> "Tormenta"
        "lightning-rainy" -> "Tormenta con lluvia"
        "partlycloudy" -> "Parcialmente nublado"
        "pouring" -> "Lluvia intensa"
        "rainy" -> "Lluvia"
        "snowy" -> "Nieve"
        "snowy-rainy" -> "Nieve y lluvia"
        "sunny" -> "Soleado"
        "windy" -> "Viento"
        "windy-variant" -> "Viento y nubes"
        null, "", "unknown", "unavailable" -> null
        else -> null
    }

    fun forecast(response: JSONObject, entityId: String): String? {
        val result = response.optJSONObject("result") ?: return null
        val serviceResponse = result.optJSONObject("response") ?: return null
        val entity = serviceResponse.optJSONObject(entityId) ?: return null
        val items = entity.optJSONArray("forecast") ?: return null
        val today = LocalDate.now()
        val days = (0 until items.length()).mapNotNull { i ->
            val entry = items.optJSONObject(i) ?: return@mapNotNull null
            val day = entry.optStringOrNull("datetime")?.let { raw ->
                runCatching { Instant.parse(raw).atZone(ZoneId.systemDefault()).toLocalDate() }
                    .getOrElse { runCatching { LocalDate.parse(raw.take(10)) }.getOrNull() }
            }
            day to entry
        }
        val (date, first) = days.firstOrNull { it.first == today.plusDays(1) }
            ?: days.firstOrNull { it.first == null || !it.first!!.isBefore(today) }
            ?: return null
        val condition = weatherCondition(first.optStringOrNull("condition"))
        val temperature = jsonNumber(first, "temperature")
        val min = jsonNumber(first, "templow")
        if (condition == null && temperature == null) return null
        val whenText = when (date) {
            null -> null
            today -> "Hoy"
            today.plusDays(1) -> "Mañana"
            else -> date.format(DateTimeFormatter.ofPattern("d MMM", Locale.forLanguageTag("es-ES")))
        }
        val range = temperature?.let {
            (min?.let { low -> formatNumber(low)+"° a " } ?: "") + formatNumber(it) + "°"
        }
        return listOfNotNull(whenText, condition, range).joinToString(" · ")
    }

    private fun jsonNumber(json: JSONObject, key: String): Double? {
        if (!json.has(key) || json.isNull(key)) return null
        val raw = json.opt(key)
        val number = when (raw) {
            is Number -> raw.toDouble()
            is String -> number(raw)
            else -> null
        }
        return number?.takeIf { it.isFinite() }
    }

    internal fun formatNumber(value: Double): String = BigDecimal.valueOf(value)
        .stripTrailingZeros()
        .toPlainString().replace('.', ',')

    private fun JSONObject.optStringOrNull(key: String): String? {
        if (!has(key) || isNull(key)) return null
        return opt(key)?.toString()
    }
}

internal fun JSONObject.toHomeSnapshot(): HomeSnapshot = HomeSnapshot(
    temperature = nullableNumber("temperature"),
    watts = nullableNumber("watts"),
    kwh = nullableNumber("kwh"),
    visits = nullableInt("visits"),
    mop = nullableString("mop"),
    weather = nullableString("weather"),
    forecast = nullableString("forecast"),
    issues = nullableInt("issues"),
    updated = optLong("updated", 0L).coerceAtLeast(0L),
    stale = optBoolean("stale", true),
    partial = optBoolean("partial", false)
)

internal fun HomeSnapshot.toJson(): JSONObject = JSONObject()
    .putNullable("temperature", temperature)
    .putNullable("watts", watts)
    .putNullable("kwh", kwh)
    .putNullable("visits", visits)
    .putNullable("mop", mop)
    .putNullable("weather", weather)
    .putNullable("forecast", forecast)
    .putNullable("issues", issues)
    .put("updated", updated)
    .put("stale", stale)
    .put("partial", partial)

private fun JSONObject.nullableNumber(key: String): Double? {
    if (!has(key) || isNull(key)) return null
    val raw = opt(key)
    return when (raw) {
        is Number -> raw.toDouble().takeIf { it.isFinite() }
        is String -> HomeValueParser.number(raw)
        else -> null
    }
}

private fun JSONObject.nullableInt(key: String): Int? {
    if (!has(key) || isNull(key)) return null
    val raw = opt(key)
    return when (raw) {
        is Number -> raw.toInt().takeIf { it >= 0 && raw.toDouble() == it.toDouble() }
        is String -> HomeValueParser.count(raw)
        else -> null
    }
}

private fun JSONObject.nullableString(key: String): String? =
    if (!has(key) || isNull(key)) null else opt(key)?.toString()

private fun JSONObject.putNullable(key: String, value: Any?): JSONObject =
    put(key, value ?: JSONObject.NULL)
