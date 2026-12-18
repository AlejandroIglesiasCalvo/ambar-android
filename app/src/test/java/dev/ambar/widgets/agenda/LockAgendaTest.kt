package dev.ambar.widgets.agenda

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LockAgendaTest {
    @Test
    fun `today drops finished events and puts ongoing before upcoming`() {
        val now = instant("2026-06-15T10:30:00Z")
        val finished = event(1, "2026-06-15T08:00:00Z", "2026-06-15T09:00:00Z")
        val ongoing = event(2, "2026-06-15T10:00:00Z", "2026-06-15T11:00:00Z", "En curso")
        val upcoming = event(3, "2026-06-15T12:00:00Z", "2026-06-15T13:00:00Z", "Siguiente")

        val result = LockAgenda.build(listOf(upcoming, finished, ongoing), now, ZoneOffset.UTC)

        assertEquals(listOf(2L, 3L), result.timed.map { it.event.id })
        assertEquals("10:00–11:00", result.timed[0].time)
        assertEquals("En curso", result.timed[0].title)
        assertTrue(result.timed[0].ongoing)
        assertTrue(result.timed[0].highlighted)
        assertFalse(result.timed[1].ongoing)
        assertFalse(result.timed[1].highlighted)
        assertEquals(instant("2026-06-15T11:00:00Z"), result.nextChange)
    }

    @Test
    fun `first upcoming event is highlighted when nothing is ongoing`() {
        val now = instant("2026-06-15T09:00:00Z")
        val later = event(4, "2026-06-15T12:00:00Z", "2026-06-15T13:00:00Z")
        val next = event(5, "2026-06-15T10:00:00Z", "2026-06-15T10:30:00Z")

        val result = LockAgenda.build(listOf(later, next), now, ZoneOffset.UTC)

        assertEquals(listOf(5L, 4L), result.timed.map { it.event.id })
        assertTrue(result.timed.first().highlighted)
        assertEquals(instant("2026-06-15T10:00:00Z"), result.nextChange)
    }

    @Test
    fun `all-day dates use UTC and show a range for multi-day events`() {
        val now = instant("2026-12-16T12:00:00Z")
        val singleDay = event(6, "2026-12-16T00:00:00Z", "2026-12-17T00:00:00Z", "Festivo", true)
        val multiDay = event(7, "2026-12-14T00:00:00Z", "2026-12-21T00:00:00Z", "Actividad de varios días", true)

        val result = LockAgenda.build(listOf(singleDay, multiDay), now, ZoneId.of("America/Los_Angeles"))

        assertEquals(listOf(7L, 6L), result.allDay.map { it.event.id })
        assertEquals("14–20 dic", result.allDay[0].time)
        assertEquals("Todo el día", result.allDay[1].time)
        assertTrue(result.allDay[0].ongoing)
        assertFalse(result.allDay[0].highlighted)
        assertTrue(result.allDay[1].ongoing)
        assertEquals(instant("2026-12-17T08:00:00Z"), result.nextChange)
    }

    @Test
    fun `all-day and timed appointments use their respective UTC and local clocks`() {
        val now = instant("2026-06-01T18:00:00Z")
        val allDay = event(8, "2026-06-01T00:00:00Z", "2026-06-02T00:00:00Z", "Día", true)
        val timed = event(9, "2026-06-01T20:00:00Z", "2026-06-01T21:00:00Z", "Evento de prueba")

        val result = LockAgenda.build(listOf(allDay, timed), now, ZoneId.of("America/Los_Angeles"))

        assertEquals("Todo el día", result.allDay.single().time)
        assertEquals("13:00–14:00", result.timed.single().time)
        assertTrue(result.allDay.single().ongoing)
        assertFalse(result.allDay.single().highlighted)
        assertFalse(result.timed.single().ongoing)
        assertTrue(result.timed.single().highlighted)
        assertEquals(instant("2026-06-01T20:00:00Z"), result.nextChange)
    }

    @Test
    fun `multi-day timed appointment formats the current local segment across DST`() {
        val now = instant("2026-03-29T01:00:00Z")
        val overnight = event(10, "2026-03-28T22:30:00Z", "2026-03-29T03:30:00Z")

        val result = LockAgenda.build(listOf(overnight), now, ZoneId.of("Europe/Madrid"))

        assertEquals("Hasta 05:30", result.timed.single().time)
        assertTrue(result.timed.single().ongoing)
        assertEquals(instant("2026-03-29T03:30:00Z"), result.nextChange)
    }

    @Test
    fun `overnight appointment shows todays segment ending at midnight`() {
        val now = instant("2026-06-15T20:00:00Z")
        val overnight = event(16, "2026-06-15T23:00:00Z", "2026-06-16T02:00:00Z")

        val result = LockAgenda.build(listOf(overnight), now, ZoneOffset.UTC)

        assertEquals("23:00–24:00", result.timed.single().time)
        assertTrue(result.timed.single().highlighted)
        assertEquals(instant("2026-06-15T23:00:00Z"), result.nextChange)
    }

    @Test
    fun `all-day range crossing a year keeps inclusive UTC end date`() {
        val now = instant("2026-12-31T12:00:00Z")
        val event = event(17, "2026-12-31T00:00:00Z", "2027-01-03T00:00:00Z", "Año nuevo", true)

        val result = LockAgenda.build(listOf(event), now, ZoneOffset.UTC)

        assertEquals("31 dic 2026–2 ene 2027", result.allDay.single().time)
    }

    @Test
    fun `all-day event remains for its local date after its UTC end and adds no UTC transition`() {
        val now = instant("2026-06-02T03:00:00Z") // 20:00 on June 1 in Los Angeles
        val todayAllDay = event(14, "2026-06-01T00:00:00Z", "2026-06-02T00:00:00Z", "Festivo", true)
        val tomorrowAllDay = event(15, "2026-06-02T00:00:00Z", "2026-06-03T00:00:00Z", "Mañana", true)

        val result = LockAgenda.build(
            listOf(todayAllDay, tomorrowAllDay),
            now,
            ZoneId.of("America/Los_Angeles")
        )

        assertEquals(listOf(todayAllDay.id), result.allDay.map { it.event.id })
        assertTrue(result.allDay.single().ongoing)
        assertFalse(result.allDay.single().highlighted)
        assertEquals(instant("2026-06-02T07:00:00Z"), result.nextChange)
    }

    @Test
    fun `duplicate occurrence rows collapse but repeated instances remain distinct`() {
        val repeatedMonday = event(11, "2026-06-15T10:00:00Z", "2026-06-15T11:00:00Z")
        val repeatedAfternoon = event(11, "2026-06-15T16:00:00Z", "2026-06-15T17:00:00Z")
        val tomorrow = event(11, "2026-06-16T00:00:00Z", "2026-06-16T01:00:00Z")
        val now = instant("2026-06-15T09:00:00Z")

        val result = LockAgenda.build(
            listOf(repeatedMonday, repeatedMonday, repeatedAfternoon, tomorrow),
            now,
            ZoneOffset.UTC
        )

        assertEquals(listOf(11L, 11L), result.timed.map { it.event.id })
        assertEquals(2, result.timed.map { it.event.start }.distinct().size)
    }

    @Test
    fun `titles collapse newlines and whitespace`() {
        val now = instant("2026-06-15T09:00:00Z")
        val event = event(
            12,
            "2026-06-15T10:00:00Z",
            "2026-06-15T11:00:00Z",
            "  Evento\n\t pendiente\r\n de prueba  "
        )

        val result = LockAgenda.build(listOf(event), now, ZoneOffset.UTC)

        assertEquals("Evento pendiente de prueba", result.timed.single().title)
    }

    @Test
    fun `empty and already-finished agendas still transition at the next local midnight`() {
        val now = instant("2026-03-28T23:30:00Z")
        val nextLocalMidnight = instant("2026-03-29T22:00:00Z")
        val finished = event(13, "2026-03-28T20:00:00Z", "2026-03-28T21:00:00Z")
        val finishedAllDay = event(18, "2026-03-28T00:00:00Z", "2026-03-29T00:00:00Z", allDay = true)
        val zone = ZoneId.of("Europe/Madrid")

        val empty = LockAgenda.build(emptyList(), now, zone)
        val pastOnly = LockAgenda.build(listOf(finished, finishedAllDay), now, zone)

        assertTrue(empty.allDay.isEmpty())
        assertTrue(empty.timed.isEmpty())
        assertEquals(nextLocalMidnight, empty.nextChange)
        assertTrue(pastOnly.timed.isEmpty())
        assertTrue(pastOnly.allDay.isEmpty())
        assertEquals(nextLocalMidnight, pastOnly.nextChange)
    }

    private fun event(
        id: Long,
        start: String,
        end: String,
        title: String = "Evento $id",
        allDay: Boolean = false
    ) = Appointment(
        id = id,
        start = instant(start),
        end = instant(end),
        allDay = allDay,
        title = title,
        color = id.toInt()
    )

    private fun instant(value: String): Long = Instant.parse(value).toEpochMilli()
}
