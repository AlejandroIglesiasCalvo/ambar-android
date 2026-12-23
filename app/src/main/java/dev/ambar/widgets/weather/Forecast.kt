package dev.ambar.widgets.weather

import org.json.JSONObject
import java.net.URL
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import javax.net.ssl.HttpsURLConnection
import kotlin.math.*

internal const val FIX_LIMIT = 10 * 60_000L
internal const val WEATHER_LIMIT = 45 * 60_000L

/** Only a rounded cell can reach the network. The raw fix never leaves the location adapter. */
internal class Cell private constructor(val north: Int, val east: Int, private val scale: Double) {
    companion object {
        fun from(latitude: Double, longitude: Double, ageMillis: Long, precise: Boolean = false): Cell? {
            if (ageMillis !in 0L..FIX_LIMIT || latitude !in -90.0..90.0 || longitude !in -180.0..180.0) return null
            val scale = if (precise) 100.0 else 10.0
            return Cell((latitude * scale).roundToInt(), (longitude * scale).roundToInt(), scale)
        }
    }

    fun endpoint() = URL("https://api.open-meteo.com/v1/forecast?latitude=${north / scale}&longitude=${east / scale}" +
        "&current=temperature_2m,relative_humidity_2m,weather_code,apparent_temperature,wind_speed_10m,is_day" +
        "&hourly=weather_code,precipitation_probability,precipitation,wind_gusts_10m,temperature_2m" +
        "&daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_probability_max,sunrise,sunset" +
        "&timezone=auto&timeformat=unixtime&forecast_days=7&past_days=1")
}

data class LocalWeather(
    val place: String = "",
    val degrees: Double? = null,
    val sky: String = "",
    val humidity: Int? = null,
    val tomorrow: String = "",
    val updated: Long = 0,
    val problem: String = "Activar tiempo local",
    val outlook: Outlook? = null,
    val feelsLike: Int? = null,
    val wind: Int? = null,
    val daytime: Boolean? = null
) {
    val available get() = degrees != null && place.isNotBlank() && problem.isEmpty()
    override fun toString() = "LocalWeather(available=$available)"
    fun fresh(now: Long) = available && now - updated in 0L until WEATHER_LIMIT

    internal fun encode(): JSONObject = JSONObject()
        .put("place", place).put("degrees", degrees).put("sky", sky).put("humidity", humidity)
        .put("tomorrow", tomorrow).put("updated", updated).put("problem", problem)
        .put("feelsLike", feelsLike).put("wind", wind).put("daytime", daytime)
        .apply { outlook?.let { put("outlook", it.encode()) } }

    companion object {
        internal fun decode(data: JSONObject?, now: Long): LocalWeather {
            if (data == null || data.length() == 0) return LocalWeather(problem = "Pulsa para actualizar")
            val problem = data.optString("problem")
            if (problem.isNotEmpty()) return LocalWeather(problem = problem)
            val weather = LocalWeather(data.optString("place"), data.optDouble("degrees").takeIf { it.isFinite() },
                data.optString("sky"), data.optInt("humidity", -1).takeIf { it in 0..100 },
                data.optString("tomorrow"), data.optLong("updated"), "")
            if (!weather.fresh(now)) return LocalWeather(problem = "Previsión caducada")
            return weather.copy(outlook = data.optJSONObject("outlook")?.let(Outlook::decode),
                feelsLike = data.opt("feelsLike") as? Int, wind = data.opt("wind") as? Int,
                daytime = data.opt("daytime") as? Boolean)
        }
    }
}

internal object Forecast {
    internal fun sky(code: Int) = requireNotNull(condition(code)) { "Código meteorológico no reconocido" }

    internal fun condition(code: Int?): String? = when (code) {
        0 -> "Despejado"
        1, 2 -> "Nubes y claros"
        3 -> "Nublado"
        45, 48 -> "Niebla"
        51, 53, 55, 56, 57 -> "Llovizna"
        61, 63, 65, 66, 67 -> "Lluvia"
        71, 73, 75, 77, 85, 86 -> "Nieve"
        80, 81, 82 -> "Chubascos"
        95, 96, 97, 99 -> "Tormenta"
        else -> null
    }

    // Unix instants distinguish the two occurrences of a repeated hour. Keep ISO input for
    // fixtures and older responses. Only daily boundaries use the API's fixed offset.
    internal fun instant(value: Any?, zone: ZoneId): Long = when (value) {
        is Number -> Instant.ofEpochSecond(value.toLong()).toEpochMilli()
        is String -> LocalDateTime.parse(value).atZone(zone).toInstant().toEpochMilli()
        else -> error("Falta la hora de la previsión")
    }

    fun parse(body: JSONObject, place: String, now: Long): LocalWeather {
        val current = body.getJSONObject("current")
        val zone = ZoneId.of(body.getString("timezone"))
        val observed = instant(current.get("time"), zone)
        require(now - observed in -5 * 60_000L..WEATHER_LIMIT)
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val offset = (body.opt("utc_offset_seconds") as? Number)?.let { ZoneOffset.ofTotalSeconds(it.toInt()) } ?: zone
        val daily = body.getJSONObject("daily")
        val dates = daily.getJSONArray("time")
        val days = (0 until dates.length()).associateBy { i ->
            when (val value = dates.get(i)) {
                is Number -> Instant.ofEpochSecond(value.toLong()).atZone(offset).toLocalDate()
                else -> LocalDate.parse(value.toString())
            }
        }
        val i = days.getValue(today.plusDays(1))
        val low = daily.getJSONArray("temperature_2m_min").getDouble(i)
        val high = daily.getJSONArray("temperature_2m_max").getDouble(i)
        val temperature = current.getDouble("temperature_2m")
        require(temperature in -110.0..70.0 && low in -110.0..high && high <= 70.0)
        val condition = sky(daily.getJSONArray("weather_code").getInt(i))
        return LocalWeather(place, temperature, sky(current.getInt("weather_code")),
            current.optInt("relative_humidity_2m", -1).takeIf { it in 0..100 },
            "Mañana · $condition · ${low.roundToInt()}° a ${high.roundToInt()}°", now, "",
            Outlook.parse(body, zone, today, days),
            current.optDouble("apparent_temperature").takeIf { it in -150.0..120.0 }?.roundToInt(),
            current.optDouble("wind_speed_10m").takeIf { it in 0.0..600.0 }?.roundToInt(),
            when (current.optInt("is_day", -1)) { 1 -> true; 0 -> false; else -> null })
    }

    fun request(cell: Cell): JSONObject {
        val connection = cell.endpoint().openConnection() as HttpsURLConnection
        return try {
            connection.instanceFollowRedirects = false
            connection.useCaches = false
            connection.connectTimeout = 6500
            connection.readTimeout = 7500
            connection.setRequestProperty("Accept", "application/json")
            connection.setRequestProperty("Cache-Control", "no-store")
            require(connection.responseCode == 200)
            connection.inputStream.bufferedReader(Charsets.UTF_8).use { input ->
                val body = StringBuilder()
                val block = CharArray(2048)
                while (true) {
                    val read = input.read(block)
                    if (read < 0) break
                    require(body.length + read <= 64 * 1024)
                    body.append(block, 0, read)
                }
                JSONObject(body.toString())
            }
        } finally {
            connection.disconnect()
        }
    }
}
