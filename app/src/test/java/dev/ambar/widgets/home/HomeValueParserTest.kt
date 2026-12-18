package dev.ambar.widgets.home

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeValueParserTest {
    @Test
    fun parsesFiniteMeasurementsAndRejectsUnavailableValues() {
        assertEquals(240.0, HomeValueParser.number(" 240 ")!!, 0.0)
        assertEquals(0.0, HomeValueParser.number("0")!!, 0.0)
        assertNull(HomeValueParser.number("unavailable"))
        assertNull(HomeValueParser.number("NaN"))
        assertNull(HomeValueParser.count("-1"))
        assertEquals(12, HomeValueParser.count("12"))
    }

    @Test
    fun usesOnlyConfiguredEnergyAttributesAndAllowsStateForMonthlyValue() {
        val attributes = JSONObject().put("daily_demo", "9").put("month_demo", 120)

        assertEquals(9.0, HomeValueParser.configuredNumber("7", attributes, "daily_demo", true)!!, 0.0)
        assertEquals(7.0, HomeValueParser.configuredNumber("7", attributes, "", true)!!, 0.0)
        assertEquals(120.0, HomeValueParser.configuredNumber("7", attributes, "month_demo", false)!!, 0.0)
        assertEquals(7.0, HomeValueParser.configuredNumber("7", attributes, "state", false)!!, 0.0)
        assertNull(HomeValueParser.configuredNumber("7", attributes, "", false))
        assertNull(HomeValueParser.attributeNumber(attributes, "not_configured"))
    }

    @Test
    fun usesDedicatedTemperatureBeforeStandardWeatherAttributes() {
        val attributes = JSONObject().put("temperature", 18).put("humidity", 45)

        assertEquals(20.0, HomeValueParser.weatherTemperature("20", attributes)!!, 0.0)
        assertEquals(18.0, HomeValueParser.weatherTemperature("unavailable", attributes)!!, 0.0)
        assertNull(HomeValueParser.weatherTemperature(null, JSONObject()))
        assertEquals(45, HomeValueParser.weatherHumidity(attributes))
        assertNull(HomeValueParser.weatherHumidity(JSONObject().put("humidity", 120)))
    }

    @Test
    fun mapsKnownVacuumAndWeatherStatesIntoSpanish() {
        assertEquals("En la base", HomeValueParser.vacuumState("docked"))
        assertEquals("Volviendo a la base", HomeValueParser.vacuumState("returning"))
        assertEquals("Sin conexión", HomeValueParser.vacuumState("unavailable"))
        assertEquals("Parcialmente nublado", HomeValueParser.weatherCondition("partlycloudy"))
        assertEquals("Tormenta con lluvia", HomeValueParser.weatherCondition("lightning-rainy"))
        assertNull(HomeValueParser.weatherCondition("unavailable"))
        assertNull(HomeValueParser.weatherCondition("custom-condition"))
    }

    @Test
    fun extractsOnlyTheRequestedWeatherEntityForecast() {
        val response = JSONObject(
            """{"result":{"response":{"weather.demo":{"forecast":[{"condition":"rainy","temperature":20}]}}}}"""
        )

        assertEquals("Lluvia · 20°", HomeValueParser.forecast(response, "weather.demo"))
        assertNull(HomeValueParser.forecast(response, "weather.other_demo"))
    }

    @Test
    fun cachedSnapshotRoundTripsNullsAndFreshness() {
        val expected = HomeSnapshot(
            temperature = 15.0,
            watts = 500.0,
            kwh = null,
            visits = 3,
            mop = "En la base",
            weather = "Nublado",
            forecast = null,
            issues = 1,
            updated = 1_800_000_000_000L,
            stale = false
        )

        assertEquals(expected, expected.toJson().toHomeSnapshot())
        assertTrue(HomeSnapshot().stale)
        val unsafeGroups = HomeSnapshot(details = HouseReadings(issueGroups = "sensor.demo"))
        assertNull(unsafeGroups.toJson().toHomeSnapshot().details.issueGroups)
    }

    @Test
    fun createsTheRfc7636S256Challenge() {
        val verifier = "dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"

        assertEquals("E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM", HomeClient.pkceChallenge(verifier))
    }
}
