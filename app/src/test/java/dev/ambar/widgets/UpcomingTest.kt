package dev.ambar.widgets

import dev.ambar.widgets.agenda.Appointment
import dev.ambar.widgets.home.HomeValueParser
import dev.ambar.widgets.home.HomeSnapshot
import dev.ambar.widgets.home.toHomeSnapshot
import dev.ambar.widgets.home.toJson
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

class UpcomingTest {
    private val today = LocalDate.of(2026,12,18)
    private val event = Appointment(1,1000,2000,true,"Viaje",0)
    private val second = Appointment(2,3000,4000,false,"Café",0)
    private fun data() = CardData(Instance(3,Kind.TODAY),today,today,mapOf(
        today to listOf(event),
        today.plusDays(1) to listOf(event,second),
        today.plusDays(2) to listOf(second.copy(id=3))
    ))
    @Test fun compactCardLooksAheadWithoutRepeatingMultiDayEvents() {
        assertEquals(listOf(today to event, today.plusDays(1) to second),data().upcoming(2))
    }
    @Test fun explicitDateAndMonthlyAgendaStayWithinTheSelectedDay() {
        assertTrue(data().copy(selected=today.minusDays(1)).upcoming(2).isEmpty())
        assertEquals(listOf(today to event), data().copy(instance = Instance(4,Kind.MONTH)).upcoming(3))
    }
    @Test fun weatherPicksTomorrowAndShowsBothTemperatures() {
        val tomorrow = LocalDate.now().plusDays(1).toString()
        val entry = JSONObject().put("datetime", tomorrow).put("condition", "sunny").put("temperature",18.5).put("templow",9)
        val rows = org.json.JSONArray().put(JSONObject().put("datetime",LocalDate.now().toString()).put("temperature",12)).put(entry)
        val service = JSONObject().put("weather.example",JSONObject().put("forecast",rows))
        val response = JSONObject().put("result",JSONObject().put("response",service))
        assertEquals("Mañana · Soleado · 9° a 18,5°", HomeValueParser.forecast(response,"weather.example"))
    }
    @Test fun freshnessDoesNotHidePartialResults() {
        val snapshot = HomeSnapshot(temperature=15.0, watts=null, stale=false, partial=true, updated=1797772500000)
        assertEquals(snapshot, snapshot.toJson().toHomeSnapshot())
    }
}
