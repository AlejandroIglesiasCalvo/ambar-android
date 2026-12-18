package dev.ambar.widgets.home

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

class HouseReadingsTest {
    private val now = Instant.parse("2026-12-18T12:00:00Z")
    private val zone = ZoneId.of("Europe/Madrid")
    private val energyAttributes = JSONObject()
        .put("yesterday_demo", "8").put("invoice_demo", 20)
        .put("projection_demo", "30")
    private fun sample(
        energy: JSONObject? = energyAttributes, visits: Int? = 2,
        changed: String? = "2026-12-18T08:00:00Z", monthAttribute: String? = "state"
    ) = HouseReadings.fromSensors(
        energyAttributes = energy,
        energyState = "120",
        monthAttribute = monthAttribute,
        yesterdayAttribute = "yesterday_demo",
        invoiceAttribute = "invoice_demo",
        projectedAttribute = "projection_demo",
        plugs = "150",
        humidity = "25",
        mopBattery = "80",
        bellBattery = "60",
        visits = visits,
        lastChange = changed,
        now = now,
        zone = zone
    )

    @Test fun energyAndHouseDataSurviveStorageAndUpgrade() {
        val readings = sample()
        assertEquals(8.0, readings.yesterday!!, 0.0001)
        assertEquals(120.0, readings.month!!, 0.0001)
        assertEquals(20.0, readings.invoice!!, 0.0001)
        assertEquals(30.0, readings.projected!!, 0.0001)
        assertEquals(80, readings.mopBattery)
        assertEquals(60, readings.bellBattery)
        assertEquals(25, readings.humidity)
        val state = HomeSnapshot(watts=500.0,details=readings)
        assertEquals(state,state.toJson().toHomeSnapshot())
        assertEquals(HouseReadings(),JSONObject().put("watts",42).toHomeSnapshot().details)
    }
    @Test fun noNegativeRemainderOrDivideByZero() {
        val data = sample()
        assertEquals(350.0,data.remainingWatts(500.0)!!,0.001)
        assertEquals(150f/500f,data.plugShare(500.0)!!,0.001f)
        assertNull(data.plugShare(100.0))
        assertNull(data.remainingWatts(100.0))
        assertNull(HouseReadings(plugs=0.0).plugShare(0.0))
        assertNull(data.plugShare(null))
        assertNull(HouseReadings().remainingWatts(10.0))
    }
    @Test fun displayedPowerBalancesAndIssueGroupsAreLimitedToKnownNames() {
        assertEquals(150.0,HouseReadings(plugs=250.0).displayedRemainder(400.0)!!,0.001)
        assertNull(HouseReadings(plugs=500.0).displayedRemainder(400.0))
        assertEquals("Grupo 1, Grupo 2", HouseReadings.issueNames("Grupo 1, Grupo 2"))
        assertNull(HouseReadings.issueNames("sensor.demo"))
        assertNull(HouseReadings.issueNames("<script>"))
    }
    @Test fun missingOrBrokenReadingsAreNotZero() {
        assertNull(sample(JSONObject().put("other_demo", 4)).projected)
        assertNull(sample(null).invoice)
        for (invalid in listOf("120","-2","unavailable","unknown","NaN",null)) {
            assertNull(HouseReadings.percent(invalid))
        }
        assertEquals(0,HouseReadings.percent("0"))
        assertNull(sample(monthAttribute = "").month)
    }
    @Test fun dailyCounterResetOrOldLastChangeIsNotAVisit() {
        assertNotNull(sample().lastVisit)
        assertNull(sample(visits=0).lastVisit)
        assertNull(sample(changed="2026-12-17T17:00:00Z").lastVisit)
        assertNull(sample(changed="2026-12-19T08:00:00Z").lastVisit)
        assertNull(sample(changed="invalid").lastVisit)
    }
}
