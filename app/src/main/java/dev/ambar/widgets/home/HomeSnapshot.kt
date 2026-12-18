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
    val partial: Boolean = false,
    val details: HouseReadings = HouseReadings()
)

/** Extra readings for the large dashboard. Missing values are never presented as zero. */
data class HouseReadings(
    val plugs: Double? = null,
    val yesterday: Double? = null,
    val month: Double? = null,
    val invoice: Double? = null,
    val projected: Double? = null,
    val humidity: Int? = null,
    val mopBattery: Int? = null,
    val bellBattery: Int? = null,
    val lastVisit: Long? = null,
    val issueGroups: String? = null
) {
    fun remainingWatts(total: Double?): Double? =
        if (total != null && plugs != null && plugs in 0.0..total) total - plugs else null
    fun plugShare(total: Double?): Float? =
        if (total != null && total > 0 && plugs != null && plugs in 0.0..total) (plugs / total).toFloat() else null

    /** Round totals and measured plugs first so their displayed difference also balances. */
    fun displayedRemainder(total: Double?): Double? {
        if (plugs == null || total == null || remainingWatts(total) == null) return null
        return kotlin.math.floor(total + 0.5) - kotlin.math.floor(plugs + 0.5)
    }
    companion object {
        internal fun issueNames(raw: String?): String? = HomeValueParser.safeIssueGroups(raw)

        internal fun percent(raw: String?): Int? = HomeValueParser.number(raw)
            ?.takeIf { it in 0.0..100.0 }?.let { kotlin.math.round(it).toInt() }

        internal fun fromSensors(
            energyAttributes: JSONObject?, energyState: String?, monthAttribute: String?,
            yesterdayAttribute: String?, invoiceAttribute: String?, projectedAttribute: String?,
            plugs: String?, humidity: String?, mopBattery: String?, bellBattery: String?,
            visits: Int?, lastChange: String?,
            now: Instant = Instant.now(), zone: ZoneId = ZoneId.systemDefault()
        ): HouseReadings {
            val change = lastChange?.let { runCatching { Instant.parse(it) }.getOrNull() }
            return HouseReadings(
                plugs = HomeValueParser.number(plugs)?.takeIf { it >= 0 },
                yesterday = HomeValueParser.attributeNumber(energyAttributes, yesterdayAttribute)?.takeIf { it >= 0 },
                month = HomeValueParser.configuredNumber(
                    energyState, energyAttributes, monthAttribute, stateWhenAttributeEmpty = false
                )?.takeIf { it >= 0 },
                invoice = HomeValueParser.attributeNumber(energyAttributes, invoiceAttribute)?.takeIf { it >= 0 },
                projected = HomeValueParser.attributeNumber(energyAttributes, projectedAttribute)?.takeIf { it >= 0 },
                humidity = percent(humidity), mopBattery = percent(mopBattery), bellBattery = percent(bellBattery),
                lastVisit = change?.takeIf {
                    (visits ?: 0) > 0 && !it.isAfter(now) &&
                        it.atZone(zone).toLocalDate() == now.atZone(zone).toLocalDate()
                }?.toEpochMilli()
            )
        }
    }
}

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

    fun configuredNumber(
        state: String?, attributes: JSONObject?, attributeName: String?, stateWhenAttributeEmpty: Boolean
    ): Double? {
        val name = attributeName?.trim().orEmpty()
        if (name.isEmpty()) return if (stateWhenAttributeEmpty) number(state) else null
        if (name == "state") return number(state)
        return attributeNumber(attributes, name)
    }

    fun attributeNumber(attributes: JSONObject?, attributeName: String?): Double? {
        val raw = attributeValue(attributes, attributeName) ?: return null
        val value = when (raw) {
            is Number -> raw.toDouble().takeIf { it.isFinite() }?.toString()
            is String -> raw
            else -> null
        }
        return number(value)
    }

    fun attributeText(attributes: JSONObject?, attributeName: String?): String? =
        (attributeValue(attributes, attributeName) as? String)?.takeIf { it.isNotBlank() }

    fun weatherTemperature(primaryState: String?, weatherAttributes: JSONObject?): Double? =
        number(primaryState) ?: attributeNumber(weatherAttributes, "temperature")

    fun weatherHumidity(weatherAttributes: JSONObject?): Int? =
        attributeNumber(weatherAttributes, "humidity")
            ?.takeIf { it in 0.0..100.0 }
            ?.let { kotlin.math.round(it).toInt() }

    fun safeIssueGroups(raw: String?): String? {
        val value = raw?.trim()?.takeIf { it.isNotEmpty() && it.length <= 96 } ?: return null
        if (entityIdPattern.containsMatchIn(value)) return null
        if (value.any { !(it.isLetterOrDigit() || it in " _-.,()") }) return null
        return value
    }

    private fun attributeValue(attributes: JSONObject?, attributeName: String?): Any? {
        val name = attributeName?.trim()?.takeIf { attributePattern.matches(it) } ?: return null
        if (name == "state" || attributes == null || !attributes.has(name) || attributes.isNull(name)) return null
        return attributes.opt(name)
    }

    private val attributePattern = Regex("[a-zA-Z0-9_]{1,100}")
    private val entityIdPattern = Regex("(?i)\\b[a-z][a-z0-9_]{0,62}\\.[a-z0-9_]{1,190}\\b")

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
    partial = optBoolean("partial", false),
    details = HouseReadings(
        plugs = nullableNumber("plugs"), yesterday = nullableNumber("yesterday"),
        month = nullableNumber("month"), invoice = nullableNumber("invoice"),
        projected = nullableNumber("projected"), humidity = nullableInt("humidity"),
        mopBattery = nullableInt("mopBattery"), bellBattery = nullableInt("bellBattery"),
        lastVisit = optLong("lastVisit", 0L).takeIf { it > 0L },
        issueGroups = HomeValueParser.safeIssueGroups(nullableString("issueGroups"))
    )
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
    .putNullable("plugs", details.plugs)
    .putNullable("yesterday", details.yesterday)
    .putNullable("month", details.month)
    .putNullable("invoice", details.invoice)
    .putNullable("projected", details.projected)
    .putNullable("humidity", details.humidity)
    .putNullable("mopBattery", details.mopBattery)
    .putNullable("bellBattery", details.bellBattery)
    .putNullable("lastVisit", details.lastVisit)
    .putNullable("issueGroups", HomeValueParser.safeIssueGroups(details.issueGroups))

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
