package dev.ambar.widgets.weather

import org.json.JSONObject
import java.net.URL
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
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
        "&current=temperature_2m,relative_humidity_2m,weather_code" +
        "&daily=weather_code,temperature_2m_max,temperature_2m_min&timezone=auto&forecast_days=2")
}

data class LocalWeather(
    val place: String = "",
    val degrees: Double? = null,
    val sky: String = "",
    val humidity: Int? = null,
    val tomorrow: String = "",
    val updated: Long = 0,
    val problem: String = "Activar tiempo local"
) {
    val available get() = degrees != null && place.isNotBlank() && problem.isEmpty()
    override fun toString() = "LocalWeather(available=$available)"
    fun fresh(now: Long) = available && now - updated in 0L until WEATHER_LIMIT

    internal fun encode(): JSONObject = JSONObject()
        .put("place", place).put("degrees", degrees).put("sky", sky).put("humidity", humidity)
        .put("tomorrow", tomorrow).put("updated", updated).put("problem", problem)

    companion object {
        internal fun decode(data: JSONObject?, now: Long): LocalWeather {
            if (data == null || data.length() == 0) return LocalWeather(problem = "Pulsa para actualizar")
            val problem = data.optString("problem")
            if (problem.isNotEmpty()) return LocalWeather(problem = problem)
            val weather = LocalWeather(data.optString("place"), data.optDouble("degrees").takeIf { it.isFinite() },
                data.optString("sky"), data.optInt("humidity", -1).takeIf { it in 0..100 },
                data.optString("tomorrow"), data.optLong("updated"), "")
            return if (weather.fresh(now)) weather else LocalWeather(problem = "Previsión caducada")
        }
    }
}

internal object Forecast {
    private fun sky(code: Int): String = when (code) {
        0 -> "Despejado"
        1, 2 -> "Nubes y claros"
        3 -> "Nublado"
        45, 48 -> "Niebla"
        51, 53, 55, 56, 57 -> "Llovizna"
        61, 63, 65, 66, 67 -> "Lluvia"
        71, 73, 75, 77, 85, 86 -> "Nieve"
        80, 81, 82 -> "Chubascos"
        95, 96, 99 -> "Tormenta"
        else -> error("Código meteorológico no reconocido")
    }

    fun parse(body: JSONObject, place: String, now: Long): LocalWeather {
        val current = body.getJSONObject("current")
        val zone = ZoneId.of(body.getString("timezone"))
        val observed = LocalDateTime.parse(current.getString("time")).atZone(zone).toInstant().toEpochMilli()
        require(now - observed in -5 * 60_000L..WEATHER_LIMIT)
        val tomorrow = Instant.ofEpochMilli(now).atZone(zone).toLocalDate().plusDays(1)
        val daily = body.getJSONObject("daily")
        val dates = daily.getJSONArray("time")
        val i = (0 until dates.length()).first { dates.optString(it) == tomorrow.toString() }
        val low = daily.getJSONArray("temperature_2m_min").getDouble(i)
        val high = daily.getJSONArray("temperature_2m_max").getDouble(i)
        val temperature = current.getDouble("temperature_2m")
        require(temperature in -110.0..70.0 && low in -110.0..high && high <= 70.0)
        val condition = sky(daily.getJSONArray("weather_code").getInt(i))
        return LocalWeather(place, temperature, sky(current.getInt("weather_code")),
            current.optInt("relative_humidity_2m", -1).takeIf { it in 0..100 },
            "Mañana · $condition · ${low.roundToInt()}° a ${high.roundToInt()}°", now, "")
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
