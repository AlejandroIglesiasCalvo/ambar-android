package dev.ambar.widgets

import org.junit.Assert.*
import org.junit.Test

class ConnectionsTest {
    private val source = mapOf("HA_URL" to "https://example.invalid", "POWER_ENTITY" to "sensor.demo")
    @Test fun noConfiguredValuesByDefault() {
        val blank = Connections()
        assertTrue(blank.values.isEmpty())
        assertFalse(blank.ready)
        assertTrue(Connections.fields.all { blank[it].isEmpty() })
        assertNull(blank.validationError())
        assertEquals(blank, Connections(mapOf("HA_URL" to "  ")).normalized())
        assertFalse(Connections(mapOf("POWER_ENTITY" to "sensor.demo")).ready)
    }

    @Test fun onlyServerNeededBeforeSelectingSensors() {
        val server = Connections(mapOf("HA_URL" to " https://example.invalid:8123/ ")).normalized()
        assertTrue(server.ready)
        assertFalse(server.hasEntities)
        assertFalse(Connections(mapOf("HA_URL" to "https://user@example.invalid")).ready)
    }

    @Test fun validServerAndOneEntityAreEnough() {
        val data = Connections(source + ("HA_URL" to " https://example.invalid:8123/ ")).normalized()
        assertEquals("https://example.invalid:8123", data["HA_URL"])
        assertTrue(data.ready)
        assertTrue(data.hasEntities)
        assertFalse(data.toString().contains("example.invalid"))
        assertNull(Connections(source + ("DASHBOARD_PATH" to "/dashboard/default")).validationError())
        assertNull(Connections(mapOf("DOT_URL" to "https://example.invalid/dots")).validationError())
    }

    @Test fun noCredentialsPathsQueriesOrInvalidPortsInOrigins() {
        listOf("http://example.invalid", "https://u@example.invalid", "https://example.invalid/login",
            "https://example.invalid?x=1", "https://example.invalid#ref", "https://example.invalid:70000",
            "https://example.invalid:", "https://example.invalid/%2f", "https://example.invalid@",
            "https:///home", "file:///test").forEach { url ->
            val config = Connections(source + ("HA_URL" to url))
            assertNotNull(url, config.validationError())
            assertFalse(config.ready)
        }
    }

    @Test fun panelAndSensorAreNotFreeFormUrls() {
        listOf("DASHBOARD_PATH" to "//example.invalid", "DASHBOARD_PATH" to "/a/..",
            "DASHBOARD_PATH" to "/here?key=value", "POWER_ENTITY" to "sensor.a/state",
            "POWER_ENTITY" to "sensor.a#b", "ENERGY_ATTRIBUTE" to "extra/daily",
            "COUNTER_LABEL" to "private\ntext", "DOT_URL" to "https://example.invalid/dots?key=value",
            "DOT_URL" to "https://example.invalid/anything", "UNKNOWN" to "a"
        ).forEach { invalid -> assertNotNull(Connections(source + invalid).validationError()) }
    }
}
