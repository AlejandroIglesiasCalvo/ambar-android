package dev.ambar.widgets.home

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeValueParserTest {
    @Test
    fun parsesFiniteMeasurementsAndRejectsUnavailableValues() {
        assertEquals(231.5, HomeValueParser.number(" 231.5 ")!!, 0.0)
        assertEquals(0.0, HomeValueParser.number("0")!!, 0.0)
        assertNull(HomeValueParser.number("unavailable"))
        assertNull(HomeValueParser.number("NaN"))
        assertNull(HomeValueParser.count("-1"))
        assertEquals(12, HomeValueParser.count("12"))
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
            """{"result":{"response":{"weather.example":{"forecast":[{"condition":"rainy","temperature":17.5}]}}}}"""
        )

        assertEquals("Lluvia · 17,5°", HomeValueParser.forecast(response, "weather.example"))
        assertNull(HomeValueParser.forecast(response, "weather.unrelated"))
    }

    @Test
    fun cachedSnapshotRoundTripsNullsAndFreshness() {
        val expected = HomeSnapshot(
            temperature = 14.25,
            watts = 231.0,
            kwh = null,
            visits = 3,
            mop = "En la base",
            weather = "Nublado",
            forecast = null,
            issues = 1,
            updated = 1_798_000_000_000L,
            stale = false
        )

        assertEquals(expected, expected.toJson().toHomeSnapshot())
        assertTrue(HomeSnapshot().stale)
    }

    @Test
    fun createsTheRfc7636S256Challenge() {
        val verifier = "dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"

        assertEquals("E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM", HomeClient.pkceChallenge(verifier))
    }
}
