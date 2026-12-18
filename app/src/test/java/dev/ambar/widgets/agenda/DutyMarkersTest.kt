package dev.ambar.widgets.agenda

import dev.ambar.widgets.*
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class DutyMarkersTest {
    private val zone = ZoneId.of("Europe/Madrid")
    private val monday = LocalDate.of(2035, 5, 14)
    private fun duty(day: Int, title: String = "Guardia A", calendar: Long = 1, hour: Int = 10): Appointment {
        val begin = monday.plusDays(day.toLong()).atTime(hour, 0).atZone(zone).toInstant().toEpochMilli()
        return Appointment(day + 100L, begin, begin + 3600000L, false, title, 5, calendar)
    }
    private fun rows(vararg events: Appointment) = events.groupBy {
        java.time.Instant.ofEpochMilli(it.start).atZone(zone).toLocalDate()
    }
    private fun bands(vararg events: Appointment) = calendarBands(
        monday, 2, monthMarkers(rows(*events), zone), zone)
    @Test fun sameWeekdayShiftsFormOneMarkerButEachDayStillOpensItsOwnAppointment() {
        val data = rows(*(0..4).map { duty(it) }.toTypedArray())
        val markers = monthMarkers(data, zone)
        val band = calendarBands(monday, 1, markers, zone).single()
        assertEquals(0, band.firstColumn)
        assertEquals(4, band.lastColumn)
        assertFalse(band.continuesAfter)
        for (day in 0..4) {
            val date = monday.plusDays(day.toLong())
            assertEquals(band.appointment, markers[date]!!.single())
            val card = CardData(Instance(1, Kind.MONTH), date, monday, data)
            assertEquals(duty(day), card.dayAppointments().single())
        }
    }
    @Test fun datesCalendarsStartTimesAndNamesMatter() {
        val a = duty(0)
        assertTrue(bands(a, duty(1, calendar=2)).isEmpty())
        assertTrue(bands(a, duty(1, hour=11)).isEmpty())
        assertTrue(bands(a, duty(1, title="Guardia B")).isEmpty())
        assertTrue(bands(a, duty(2)).isEmpty())
        assertEquals(1, bands(a, duty(1, title=" GUARDIA   A ")).size)
        assertTrue(bands(duty(0,"Reunión"), duty(1,"Reunión")).isEmpty())
        assertTrue(bands(duty(0,"Vanguardia"), duty(1,"Vanguardia")).isEmpty())
    }
    @Test fun gapsAndAmbiguousDaysDoNotCreateConnections() {
        assertTrue(bands(duty(0),duty(1),duty(1).copy(id=90),duty(2)).isEmpty())
        assertEquals(listOf(0 to 1,3 to 4),bands(duty(0),duty(1),duty(3),duty(4)).map { it.firstColumn to it.lastColumn })
        val overnight = duty(0).copy(end = duty(1).end)
        val original = mapOf(monday to listOf(overnight),monday.plusDays(1) to listOf(overnight))
        assertEquals(original,monthMarkers(original, zone))
    }
    @Test fun defaultsForTheInnerLayoutLeaveTheCoverIntact() {
        assertEquals(95, Kind.MONTH.defaultStyle(376,679).opacity)
        assertEquals(80, Kind.MONTH.defaultStyle(594,721).opacity)
        assertEquals(72, Kind.WEATHER.defaultStyle().opacity)
        assertEquals(72, Kind.CLOCK.defaultStyle().opacity)
        assertEquals(76, Kind.HOME.defaultStyle().opacity)
    }
}
