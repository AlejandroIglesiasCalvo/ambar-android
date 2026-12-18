package dev.ambar.widgets

import dev.ambar.widgets.agenda.Appointment
import java.time.LocalDate
import java.time.ZoneOffset
import org.junit.Assert.*
import org.junit.Test

class CalendarDisplayTest {
    private fun allDay(first: String, until: String): Appointment {
        fun utc(day: String) = LocalDate.parse(day).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        return Appointment(12, utc(first), utc(until), true, "Guardia", 0)
    }

    @Test fun labelEndsOnTheLastOccupiedDate() {
        val shift = allDay("2035-05-14", "2035-05-21")
        assertTrue(shift.allDayRange()!!.startsWith("14–20 may"))
        assertNull(shift.copy(allDay = false).allDayRange())
        assertNull(allDay("2035-05-18", "2035-05-19").allDayRange())
        assertNull(shift.copy(end = shift.start).allDayRange())
    }

    @Test fun labelDisambiguatesMonthsAndYears() {
        assertEquals("29/12–4/1", allDay("2026-12-29", "2027-01-05").allDayRange())
        assertEquals("28/2–1/3", allDay("2028-02-28", "2028-03-02").allDayRange())
    }

    @Test fun theGridAndDayListRetainCompletedAppointments() {
        val today = LocalDate.of(2035, 5, 18)
        val overnight = Appointment(1, 0, 1000, false, "Turno", 1)
        val next = overnight.copy(id = 2, start = 3000, end = 4000)
        val grid = dev.ambar.widgets.agenda.AgendaLogic.sortForDate(
            listOf(overnight, next), today, today, 2000, includeFinishedToday = true)
        val card = CardData(Instance(3, Kind.MONTH), today, today, mapOf(today to grid))
        assertEquals(2, grid.size)
        assertEquals(listOf(overnight, next), card.dayAppointments())
    }

    @Test fun listKeepsEveryOccurrenceOnlyOnceAndChangesWithSelection() {
        val date = LocalDate.of(2035, 5, 18)
        val rows = (1..52).map { Appointment(3, it * 1000L, it * 1000L + 1, false, "Evento $it", it) }
        val next = date.plusDays(1)
        val card = CardData(Instance(3, Kind.MONTH), date, date,
            mapOf(date to rows + rows[3], next to listOf(rows[2])))
        assertEquals(rows, card.dayAppointments())
        assertEquals(listOf(rows[2]), card.copy(selected=next).dayAppointments())
        assertTrue(card.copy(selected=date.minusDays(1)).dayAppointments().isEmpty())
    }

    @Test fun innerMonthAndCoverHaveIndependentProportions() {
        assertTrue(isInnerMonth(466,721))
        assertTrue(isInnerMonth(594,721))
        assertFalse(isInnerMonth(376,679))
        assertFalse(isInnerMonth(0,0))
        assertEquals(80, Kind.MONTH.defaultStyle(466,721).opacity)
    }

    @Test fun weatherUsesALighterBackgroundOnlyForTheDefault() {
        assertEquals(72, Instance(20, Kind.WEATHER).style.opacity)
        assertEquals(95, Instance(21, Kind.MONTH).style.opacity)
        assertEquals(90, Instance(22, Kind.WEATHER, Style(opacity = 90)).style.opacity)
    }
}
