package dev.ambar.widgets.weather

import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.abs
import kotlin.math.roundToInt

data class WeatherAlert(
    val kind: String,
    val start: Long,
    val end: Long,
    val severity: Int,
    val text: String
)

private const val HOUR = 3_600_000L
private const val EVENING = 18
private const val SNOW = -1
private const val UNCERTAIN = -2

internal data class Day(
    val date: LocalDate, val low: Double, val high: Double, val change: Double?,
    val code: Int?, val probability: Int?, val sunrise: Long?, val sunset: Long?
) {
    fun daylight(time: Long): Boolean? =
        if (sunrise != null && sunset != null && sunrise < sunset) time in sunrise until sunset else null
}

internal data class ForecastHour(
    val time: Long, val temperature: Int?, val code: Int?, val probability: Int?, val night: Boolean
)

// Open-Meteo's precipitation, precipitation codes, probability and gusts describe the
// preceding hour. Temperature is an instantaneous reading at the timestamp itself.
private data class Hour(
    val time: Long, val code: Int?, val probability: Double?, val mm: Double?,
    val gust: Double?, val temperature: Double?
) {
    val start get() = time - HOUR

    fun wet(): Int? = when {
        code in setOf(95, 96, 97, 99) -> 3
        code in setOf(71, 73, 75, 77, 85, 86) -> SNOW
        code in setOf(65, 67, 82) || (mm ?: 0.0) >= 7.5 -> 2
        code in setOf(51, 53, 55, 56, 57, 61, 63, 66, 80, 81) ||
            (mm ?: 0.0) >= 0.1 || (probability ?: 0.0) >= 60 -> 1
        code !in setOf(0, 1, 2, 3, 45, 48) || mm == null || probability == null -> null
        probability >= 30 || mm > 0 -> UNCERTAIN
        else -> 0
    }
}

private data class Signal(val start: Long, val label: String, val severity: Int, val leadHours: Int)

/** A single forecast for one area. Calendar boundaries and display times use its own zone. */
@ConsistentCopyVisibility
data class Outlook private constructor(
    private val zone: ZoneId, private val days: List<Day>, private val hours: List<Hour>
) {
    override fun toString() = "Outlook()"

    internal fun local(time: Long) = Instant.ofEpochMilli(time).atZone(zone)

    internal fun upcomingDays(now: Long): List<Day> {
        val today = local(now).toLocalDate()
        return days.filter { it.date >= today }
    }

    // Both the scene and the current slot follow sunrise/sunset as the snapshot ages.
    internal fun isNight(time: Long, fallbackDaytime: Boolean? = null): Boolean {
        val at = local(time)
        val day = days.firstOrNull { it.date == at.toLocalDate() }
        return !(day?.daylight(time) ?: fallbackDaytime ?: (at.hour in 7..19))
    }

    // At 13:15 the first slot uses the current observation, then the 14:00 temperature.
    // Rain for 14:00–15:00 belongs to the 15:00 row. Never shift across a gap in the feed.
    internal fun upcomingHours(now: Long, currentDaytime: Boolean? = null): List<ForecastHour> {
        val byTime = hours.associateBy { it.time }
        return hours.asSequence().filter { it.time > now && it.start < now + 24 * HOUR }
            .take(24).map { end ->
                val start = byTime[end.start]
                val code = end.code?.takeIf { it >= 51 } ?: start?.code?.takeIf { it < 51 }
                    ?: end.code
                ForecastHour(end.start, start?.temperature?.roundToInt(), code, end.probability?.roundToInt(),
                    if (end.start <= now) isNight(now, currentDaytime) else isNight(end.start))
            }.toList()
    }

    private fun clock(time: Long): String {
        val t = local(time)
        return if (t.minute == 0) "${t.hour} h" else "${t.hour}:${t.minute.toString().padStart(2, '0')}"
    }

    private fun rainLabel(severity: Int) = when (severity) {
        3 -> "Tormenta"
        2 -> "Lluvia fuerte"
        SNOW -> "Nieve"
        UNCERTAIN -> "Posible lluvia"
        else -> "Lluvia"
    }

    fun rain(now: Long): String {
        val until = now + 3 * HOUR
        var covered = now
        for (h in hours) {
            if (h.time <= now) continue
            // A storm exactly three hours away can already trigger an alert. Prefer that
            // known onset over a conflicting dry label for the preceding three hours.
            if (h.start > until) break
            if (h.start > covered) return ""
            val level = h.wet()
            if (level == null) {
                if (h.start == until) break
                return ""
            }
            if (level != 0) {
                val whenText = if (h.start <= now) "ahora" else clock(h.start)
                return "${rainLabel(level)} $whenText"
            }
            covered = h.time
        }
        return if (covered >= until) "Sin lluvia · 3 h" else ""
    }

    /** Only the relevant stage of a continuous episode may trigger an advance warning. */
    fun alerts(now: Long): List<WeatherAlert> = risks(now, summary = false)

    fun dailyRisks(now: Long): List<WeatherAlert> = risks(now, summary = true)

    fun summary(now: Long): String {
        val day = days.firstOrNull { it.date == local(now).toLocalDate() } ?: return ""
        val range = "Hoy, de ${day.low.roundToInt()}° a ${day.high.roundToInt()}°"
        // A daily weather code is the day's worst condition and could be a storm that ended.
        val current = hours.firstOrNull { it.start <= now && now < it.time }
        val sky = current?.code?.takeIf { it in setOf(0, 1, 2, 3, 45, 48) }?.let(Forecast::sky)
        return (listOfNotNull(range, sky) + dailyRisks(now).map { it.text }).joinToString(". ")
    }

    private fun risks(now: Long, summary: Boolean): List<WeatherAlert> {
        val at = local(now)
        val today = at.toLocalDate()
        if (summary && days.none { it.date == today }) return emptyList()
        val tomorrow = today.plusDays(1)
        val midnight = tomorrow.atStartOfDay(zone).toInstant().toEpochMilli()
        val result = mutableListOf<WeatherAlert>()

        // Group before filtering so the identity of an episode survives a refresh, a
        // change of severity and the end of one of its individual hours.
        fun episodes(kind: String, signals: List<Signal>, nextDay: Boolean = false) {
            var first = 0
            while (first < signals.size) {
                var last = first
                while (last + 1 < signals.size && signals[last + 1].start == signals[last].start + HOUR) last++
                val peak = signals.subList(first, last + 1).filter { s ->
                    when {
                        s.start + HOUR <= now -> false
                        summary -> s.start < midnight
                        nextDay -> at.hour >= EVENING && local(s.start).toLocalDate() == tomorrow
                        else -> s.start <= now + s.leadHours * HOUR
                    }
                }.maxByOrNull { it.severity }
                if (peak != null) {
                    val whenText = when {
                        peak.start <= now -> "ahora"
                        peak.start >= midnight -> "mañana hacia las ${clock(peak.start)}"
                        else -> "hacia las ${clock(peak.start)}"
                    }
                    result.add(WeatherAlert(kind, signals[first].start, signals[last].start + HOUR,
                        peak.severity, "${peak.label} $whenText"))
                }
                first = last + 1
            }
        }

        episodes("rain", hours.mapNotNull { h ->
            val severity = h.wet()?.takeIf { it > 0 } ?: return@mapNotNull null
            Signal(h.start, rainLabel(severity), severity, severity)
        })
        episodes("wind", hours.mapNotNull { h ->
            val gust = h.gust?.takeIf { it >= 60 } ?: return@mapNotNull null
            Signal(h.start, "Rachas de ${gust.roundToInt()} km/h", if (gust >= 90) 2 else 1, 3)
        })
        if (summary || at.hour >= EVENING) {
            val date = if (summary) today else tomorrow
            val start = date.atStartOfDay(zone).toInstant().toEpochMilli()
            val end = date.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
            val temps = hours.filter { it.time in start until end }
            episodes("frost", temps.mapNotNull { h ->
                val t = h.temperature?.takeIf { it <= 0.0 } ?: return@mapNotNull null
                Signal(h.time, "Posible helada", if (t <= -5) 2 else 1, 0)
            }, nextDay = true)

            val day = days.firstOrNull { it.date == date }
            // A daily minimum alone is enough for the previous evening. By morning we
            // need hourly evidence to avoid repeating a frost that may have ended.
            if (!summary && day != null && day.low <= 0 && temps.none { (it.temperature ?: 1.0) <= 0 }) {
                result.add(WeatherAlert("frost", start, end, if (day.low <= -5) 2 else 1,
                    "Posible helada mañana, mínima de ${day.low.roundToInt()}°"))
            }
            val change = day?.change
            if (day != null && change != null && abs(change) >= 8) {
                val direction = if (change > 0) "más alta" else "más baja"
                val whenText = if (summary) "hoy" else "mañana"
                result.add(WeatherAlert("temperature", start, end, if (abs(change) >= 12) 2 else 1,
                    "Máxima $whenText ${abs(change).roundToInt()}° $direction, ${day.high.roundToInt()}°"))
            }
        }
        return result.sortedBy { it.start }
    }

    // Only the fields used for display and alerts enter the existing encrypted cache.
    internal fun encode(): JSONObject = JSONObject()
        .put("zone", zone.id)
        .put("days", JSONArray(days.map {
            JSONArray(listOf(it.date.toString(), it.low, it.high, it.change,
                it.code, it.probability, it.sunrise, it.sunset))
        }))
        .put("hours", JSONArray(hours.map {
            JSONArray(listOf(it.time, it.code, it.probability, it.mm, it.gust, it.temperature))
        }))

    companion object {
        private fun Any?.number(low: Double, high: Double) =
            (this as? Number)?.toDouble()?.takeIf { it in low..high }

        private fun Any?.code() = number(0.0, 99.0)?.takeIf { it % 1.0 == 0.0 }?.toInt()
        private fun Any?.temp() = number(-110.0, 70.0)

        internal fun parse(body: JSONObject, zone: ZoneId, today: LocalDate, dates: Map<LocalDate, Int>): Outlook? {
            val hourly = body.optJSONObject("hourly") ?: return null
            val time = hourly.optJSONArray("time") ?: return null
            // Seven forecast days and yesterday, allowing for a clock change. Only the
            // original two-day window is used for hourly alerts and cached on the device.
            if (time.length() !in 1..194) return null
            val codes = hourly.optJSONArray("weather_code")
            val probabilities = hourly.optJSONArray("precipitation_probability")
            val amounts = hourly.optJSONArray("precipitation")
            val gusts = hourly.optJSONArray("wind_gusts_10m")
            val temperatures = hourly.optJSONArray("temperature_2m")
            val start = today.atStartOfDay(zone).toInstant().toEpochMilli()
            val end = today.plusDays(2).atStartOfDay(zone).toInstant().toEpochMilli()
            val hours = (0 until time.length()).mapNotNull { i ->
                val t = runCatching { Forecast.instant(time.opt(i), zone) }.getOrNull() ?: return@mapNotNull null
                if (t !in start..end) return@mapNotNull null
                Hour(t, codes?.opt(i).code(), probabilities?.opt(i).number(0.0, 100.0),
                    amounts?.opt(i).number(0.0, 2000.0), gusts?.opt(i).number(0.0, 600.0),
                    temperatures?.opt(i).temp())
            }
            if (hours.isEmpty() || hours.zipWithNext().any { (a, b) -> b.time - a.time < HOUR }) return null
            val daily = body.getJSONObject("daily")
            val lows = daily.getJSONArray("temperature_2m_min")
            val highs = daily.getJSONArray("temperature_2m_max")
            val days = (0L..6L).mapNotNull { delta ->
                val date = today.plusDays(delta)
                val i = dates[date] ?: return@mapNotNull null
                val low = lows.opt(i).temp() ?: return@mapNotNull null
                val high = highs.opt(i).temp() ?: return@mapNotNull null
                if (low > high) return@mapNotNull null
                // Yesterday's maximum comes from the same query and is never stored.
                val change = dates[date.minusDays(1)]?.let { highs.opt(it).temp() }?.let { high - it }
                fun sun(key: String) = runCatching {
                    Forecast.instant(daily.optJSONArray(key)?.opt(i), zone)
                }.getOrNull()?.takeIf { Instant.ofEpochMilli(it).atZone(zone).toLocalDate() == date }
                Day(date, low, high, change, daily.optJSONArray("weather_code")?.opt(i).code(),
                    daily.optJSONArray("precipitation_probability_max")?.opt(i).number(0.0, 100.0)?.roundToInt(),
                    sun("sunrise"), sun("sunset"))
            }
            return Outlook(zone, days, hours)
        }

        internal fun decode(data: JSONObject): Outlook? = runCatching {
            val zone = ZoneId.of(data.getString("zone"))
            val dates = data.getJSONArray("days")
            val rows = data.getJSONArray("hours")
            require(dates.length() <= 7 && rows.length() in 1..96)
            val days = List(dates.length()) { i ->
                val row = dates.getJSONArray(i)
                Day(LocalDate.parse(row.getString(0)), row.getDouble(1), row.getDouble(2),
                    row.opt(3).number(-180.0, 180.0), row.opt(4).code(),
                    row.opt(5).number(0.0, 100.0)?.roundToInt(),
                    (row.opt(6) as? Number)?.toLong(), (row.opt(7) as? Number)?.toLong())
            }
            val hours = List(rows.length()) { i ->
                val row = rows.getJSONArray(i)
                Hour(row.getLong(0), row.opt(1).code(), row.opt(2).number(0.0, 100.0),
                    row.opt(3).number(0.0, 2000.0), row.opt(4).number(0.0, 600.0), row.opt(5).temp())
            }
            Outlook(zone, days, hours)
        }.getOrNull()
    }
}
