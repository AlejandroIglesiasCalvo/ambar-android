package dev.ambar.widgets.agenda

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AgendaLogicTest {
    private val madrid = ZoneId.of("Europe/Madrid")

    @Test
    fun `timed event crossing midnight covers both local dates across DST`() {
        val start = Instant.parse("2026-03-28T22:30:00Z").toEpochMilli()
        val end = Instant.parse("2026-03-29T01:30:00Z").toEpochMilli()

        assertEquals(
            listOf(LocalDate.parse("2026-03-28"), LocalDate.parse("2026-03-29")),
            AgendaLogic.datesCovered(start, end, allDay = false, zone = madrid)
        )
    }

    @Test
    fun `event ending exactly at midnight does not occupy the next date`() {
        val start = Instant.parse("2026-05-01T22:00:00Z").toEpochMilli()
        val end = Instant.parse("2026-05-02T00:00:00Z").toEpochMilli()

        assertEquals(
            listOf(LocalDate.parse("2026-05-01")),
            AgendaLogic.datesCovered(start, end, allDay = false, zone = ZoneOffset.UTC)
        )
    }

    @Test
    fun `all-day event uses UTC dates regardless of local timezone`() {
        val start = Instant.parse("2026-03-29T00:00:00Z").toEpochMilli()
        val end = Instant.parse("2026-03-30T00:00:00Z").toEpochMilli()

        assertEquals(
            listOf(LocalDate.parse("2026-03-29")),
            AgendaLogic.datesCovered(start, end, allDay = true, zone = ZoneId.of("America/Los_Angeles"))
        )
    }

    @Test
    fun `today drops past events and sorts active before upcoming while other dates keep all`() {
        val today = LocalDate.parse("2026-05-01")
        val now = Instant.parse("2026-05-01T10:00:00Z").toEpochMilli()
        val past = appointment(1, "2026-05-01T08:00:00Z", "2026-05-01T09:00:00Z")
        val active = appointment(2, "2026-05-01T09:30:00Z", "2026-05-01T10:30:00Z")
        val upcoming = appointment(3, "2026-05-01T11:00:00Z", "2026-05-01T12:00:00Z")

        assertEquals(
            listOf(2L, 3L),
            AgendaLogic.sortForDate(listOf(upcoming, past, active), today, today, now).map(Appointment::id)
        )
        assertEquals(
            listOf(1L, 2L, 3L),
            AgendaLogic.sortForDate(listOf(upcoming, past, active), today.plusDays(1), today, now)
                .map(Appointment::id)
        )
    }

    @Test
    fun `repeated provider rows for the same occurrence are deduplicated`() {
        val event = appointment(10, "2026-05-01T08:00:00Z", "2026-05-01T09:00:00Z")

        assertEquals(listOf(event), AgendaLogic.distinct(listOf(event, event)))
        assertEquals(
            listOf(10L, 10L),
            AgendaLogic.distinct(
                listOf(event, appointment(10, "2026-05-02T08:00:00Z", "2026-05-02T09:00:00Z"))
            ).map(Appointment::id)
        )
    }

    @Test
    fun `clock format follows 12 or 24 hour preference and Spanish labels`() {
        val instant = Instant.parse("2026-05-01T14:05:00Z").toEpochMilli()

        assertEquals("16:05", AgendaLogic.formatClock(instant, madrid, is24Hour = true))
        assertTrue(AgendaLogic.formatClock(instant, madrid, is24Hour = false).startsWith("4:05"))
    }

    @Test
    fun `appointment time labels all-day and overnight continuation`() {
        val previousDay = Instant.parse("2026-05-01T22:00:00Z").toEpochMilli()

        assertEquals(
            "Todo el día",
            AgendaLogic.timeLabel(previousDay, true, LocalDate.parse("2026-05-02"), madrid, true)
        )
        assertEquals(
            "En curso",
            AgendaLogic.timeLabel(previousDay, false, LocalDate.parse("2026-05-02"), ZoneOffset.UTC, true)
        )
    }

    private fun appointment(id: Long, start: String, end: String) = Appointment(
        id = id,
        start = Instant.parse(start).toEpochMilli(),
        end = Instant.parse(end).toEpochMilli(),
        allDay = false,
        title = "Evento $id",
        color = 0
    )
}
