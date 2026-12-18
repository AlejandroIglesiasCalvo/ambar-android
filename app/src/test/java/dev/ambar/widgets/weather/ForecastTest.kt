package dev.ambar.widgets.weather

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant

class ForecastTest {
    private val now = Instant.parse("2030-07-14T22:15:00Z").toEpochMilli()
    private fun sample() = JSONObject("""{
      "timezone":"Europe/Paris",
      "current":{"time":"2030-07-15T00:15","temperature_2m":18.4,"weather_code":2,"relative_humidity_2m":71},
      "daily":{"time":["2030-07-15","2030-07-16"],"temperature_2m_min":[5,12],
      "temperature_2m_max":[10,21],"weather_code":[0,63]}}""")

    @Test fun onlyRoundedCellsReachTheSingleHttpsEndpoint() {
        val cell = requireNotNull(Cell.from(49.9731, -104.9601, FIX_LIMIT))
        val url = cell.endpoint()
        assertEquals("https", url.protocol)
        assertEquals("api.open-meteo.com", url.host)
        assertEquals("/v1/forecast", url.path)
        assertTrue(url.query.startsWith("latitude=50.0&longitude=-105.0&"))
        assertFalse(url.query.contains("9731") || url.query.contains("9601"))
        assertFalse(url.query.contains("key") || url.query.contains("token"))
        assertFalse(cell.toString().contains("105.0"))
    }

    @Test fun rejectStaleMissingFutureAndInvalidPositions() {
        for (age in listOf(-1L, FIX_LIMIT + 1, Long.MAX_VALUE)) assertNull(Cell.from(50.0,10.0,age))
        assertNull(Cell.from(Double.NaN,10.0,0))
        assertNull(Cell.from(-91.0,10.0,0))
        assertNull(Cell.from(50.0,181.0,0))
    }

    @Test fun tomorrowBelongsToTheForecastZoneEvenAroundMidnight() {
        val data = Forecast.parse(sample(), "Demo", now)
        assertEquals("Mañana · Lluvia · 12° a 21°", data.tomorrow)
        assertEquals(71, data.humidity)
        assertEquals("Nubes y claros", data.sky)
        assertFalse(data.toString().contains("Demo"))
    }

    @Test fun staleOrIncompleteWeatherIsUnavailable() {
        val data = Forecast.parse(sample(), "Demo", now)
        assertEquals(data, LocalWeather.decode(data.encode(), now + WEATHER_LIMIT - 1))
        for (time in listOf(now - 1, now + WEATHER_LIMIT)) {
            val result = LocalWeather.decode(data.encode(), time)
            assertFalse(result.available)
            assertEquals("", result.place)
        }
        assertTrue(runCatching { Forecast.parse(sample(), "Demo", now + WEATHER_LIMIT + 1) }.isFailure)
        val missing = sample().apply { getJSONObject("daily").remove("weather_code") }
        assertTrue(runCatching { Forecast.parse(missing, "Demo", now) }.isFailure)
    }

    @Test fun preciseLookupAndNetworkUseDifferentGrids() {
        val point = requireNotNull(LocalPoint.from(40.41673, -3.70391, 20f, 0, true))
        val query = point.cell.endpoint().query
        assertTrue(query.startsWith("latitude=40.42&longitude=-3.7&"))
        assertFalse(query.contains("41673") || query.contains("70391"))
        fun name(fix: LocalPoint) = fix.place { java.io.File("src/main/assets", it).inputStream() }
        assertEquals("Madrid", name(point))
        assertEquals("Barcelona", name(requireNotNull(LocalPoint.from(41.38611, 2.17023, 50f, 0, true))))
        val coarse = requireNotNull(LocalPoint.from(40.41673, -3.70391, 2000f, 0, false))
        assertTrue(coarse.cell.endpoint().query.startsWith("latitude=40.4&longitude=-3.7&"))
        assertEquals("Madrid", name(coarse))
    }

    @Test fun rejectUnusableFixesAndAvoidGuessingACityFromLargeUncertainty() {
        assertNull(LocalPoint.from(40.0, 3.0, 20f, FIX_LIMIT + 1, true))
        assertNull(LocalPoint.from(40.0, 3.0, Float.NaN, 0, true))
        assertNull(LocalPoint.from(40.0, 3.0, 20001f, 0, true))
        val broad = requireNotNull(LocalPoint.from(40.0, 3.0, 14000f, 0, false))
        assertEquals("Zona aproximada", broad.place { error("Unexpected index lookup") })
    }
}
