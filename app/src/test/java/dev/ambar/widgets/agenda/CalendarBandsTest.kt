package dev.ambar.widgets.agenda

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CalendarBandsTest {
    @Test
    fun `one Monday through Sunday occurrence spans the complete week`() {
        val event = allDay(1, "2026-06-01", "2026-06-08")
        val byDay = days(event, "2026-06-01", "2026-06-02", "2026-06-03", "2026-06-04", "2026-06-05", "2026-06-06", "2026-06-07")

        val bands = calendarBands(LocalDate.parse("2026-06-01"), 1, byDay, ZoneOffset.UTC)

        assertEquals(1, bands.size)
        assertBand(bands.single(), week = 0, first = 0, last = 6, lane = 0)
        assertFalse(bands.single().continuesBefore)
        assertFalse(bands.single().continuesAfter)
    }

    @Test
    fun `event crossing a week and month boundary gets a clipped band in each row`() {
        val event = allDay(2, "2026-03-31", "2026-04-07")
        val byDay = days(
            event,
            "2026-03-31", "2026-04-01", "2026-04-02", "2026-04-03",
            "2026-04-04", "2026-04-05", "2026-04-06"
        )

        val bands = calendarBands(LocalDate.parse("2026-03-30"), 2, byDay, ZoneOffset.UTC)

        assertEquals(2, bands.size)
        assertBand(bands[0], week = 0, first = 1, last = 6, lane = 0)
        assertTrue(bands[0].continuesAfter)
        assertFalse(bands[0].continuesBefore)
        assertBand(bands[1], week = 1, first = 0, last = 0, lane = 0)
        assertTrue(bands[1].continuesBefore)
        assertFalse(bands[1].continuesAfter)
    }

    @Test
    fun `dates absent from input do not get invented inside a span`() {
        val event = appointment(3, "2026-06-01T09:00:00Z", "2026-06-04T10:00:00Z")
        val byDay = days(event, "2026-06-01", "2026-06-04")

        val bands = calendarBands(LocalDate.parse("2026-06-01"), 1, byDay, ZoneOffset.UTC)

        assertEquals(listOf(0 to 0, 3 to 3), bands.map { it.firstColumn to it.lastColumn })
        assertTrue(bands[0].continuesAfter)
        assertTrue(bands[1].continuesBefore)
    }

    @Test
    fun `distinct daily occurrences with the same recurring event id stay separate`() {
        val monday = appointment(42, "2026-06-01T09:00:00Z", "2026-06-01T10:00:00Z")
        val tuesday = appointment(42, "2026-06-02T09:00:00Z", "2026-06-02T10:00:00Z")
        val byDay = mapOf(
            LocalDate.parse("2026-06-01") to listOf(monday),
            LocalDate.parse("2026-06-02") to listOf(tuesday)
        )

        val bands = calendarBands(LocalDate.parse("2026-06-01"), 1, byDay, ZoneOffset.UTC)

        assertTrue(bands.isEmpty())
    }

    @Test
    fun `duplicate rows for the same occurrence produce one band`() {
        val event = allDay(4, "2026-06-01", "2026-06-03")
        val day = LocalDate.parse("2026-06-01")

        val bands = calendarBands(day, 1, mapOf(day to listOf(event, event)), ZoneOffset.UTC)

        assertEquals(1, bands.size)
        assertBand(bands.single(), week = 0, first = 0, last = 0, lane = 0)
    }

    @Test
    fun `only two overlapping lanes are drawn and longer spans take priority`() {
        val short = allDay(5, "2026-06-01", "2026-06-03")
        val longA = allDay(6, "2026-06-02", "2026-06-06")
        val longB = allDay(7, "2026-06-02", "2026-06-06")
        val byDay = linkedMapOf<LocalDate, List<Appointment>>()
        byDay[LocalDate.parse("2026-06-01")] = listOf(short)
        byDay[LocalDate.parse("2026-06-02")] = listOf(short, longA, longB)
        for (date in listOf("2026-06-03", "2026-06-04", "2026-06-05")) {
            byDay[LocalDate.parse(date)] = listOf(longA, longB)
        }

        val bands = calendarBands(LocalDate.parse("2026-06-01"), 1, byDay, ZoneOffset.UTC)

        assertEquals(listOf(6L, 7L), bands.map { it.appointment.id }.distinct().sorted())
        assertEquals(setOf(0, 1), bands.map(CalendarBand::lane).toSet())
        assertTrue(bands.all { it.appointment.id != short.id })
    }

    @Test
    fun `continuing occurrence keeps its lane in the next week when available`() {
        val long = allDay(8, "2026-06-05", "2026-06-10")
        val shorter = allDay(9, "2026-06-05", "2026-06-08")
        val byDay = linkedMapOf<LocalDate, List<Appointment>>()
        byDay[LocalDate.parse("2026-06-05")] = listOf(long, shorter)
        byDay[LocalDate.parse("2026-06-06")] = listOf(long, shorter)
        byDay[LocalDate.parse("2026-06-07")] = listOf(long, shorter)
        byDay[LocalDate.parse("2026-06-08")] = listOf(long)
        byDay[LocalDate.parse("2026-06-09")] = listOf(long)

        val bands = calendarBands(LocalDate.parse("2026-06-01"), 2, byDay, ZoneOffset.UTC)
        val longBands = bands.filter { it.appointment.id == long.id }

        assertEquals(listOf(0, 1), longBands.map(CalendarBand::week))
        assertEquals(1, longBands.map(CalendarBand::lane).distinct().size)
    }

    @Test
    fun `all-day dates use UTC and end-exclusive bounds`() {
        val event = allDay(10, "2026-03-29", "2026-03-30")
        val byDay = days(event, "2026-03-29")

        val bands = calendarBands(
            LocalDate.parse("2026-03-23"),
            1,
            byDay,
            ZoneId.of("America/Los_Angeles")
        )

        assertTrue(bands.isEmpty())
    }

    @Test
    fun `timed event across the Madrid spring DST change covers both local dates`() {
        val event = appointment(11, "2026-03-28T22:30:00Z", "2026-03-29T01:30:00Z")
        val byDay = days(event, "2026-03-28", "2026-03-29")

        val bands = calendarBands(
            LocalDate.parse("2026-03-23"),
            1,
            byDay,
            ZoneId.of("Europe/Madrid")
        )

        assertEquals(1, bands.size)
        assertBand(bands.single(), week = 0, first = 5, last = 6, lane = 0)
        assertFalse(bands.single().continuesBefore)
        assertFalse(bands.single().continuesAfter)
    }

    @Test
    fun `timed event ending at midnight does not occupy the following date`() {
        val event = appointment(12, "2026-06-01T22:00:00Z", "2026-06-02T00:00:00Z")
        val byDay = days(event, "2026-06-01")

        val bands = calendarBands(LocalDate.parse("2026-06-01"), 1, byDay, ZoneOffset.UTC)

        assertTrue(bands.isEmpty())
    }

    private fun assertBand(
        band: CalendarBand,
        week: Int,
        first: Int,
        last: Int,
        lane: Int
    ) {
        assertEquals(week, band.week)
        assertEquals(first, band.firstColumn)
        assertEquals(last, band.lastColumn)
        assertEquals(lane, band.lane)
    }

    private fun days(event: Appointment, vararg dates: String): Map<LocalDate, List<Appointment>> =
        dates.associate { LocalDate.parse(it) to listOf(event) }

    private fun allDay(id: Long, startDate: String, endDateExclusive: String): Appointment = appointment(
        id = id,
        start = "${startDate}T00:00:00Z",
        end = "${endDateExclusive}T00:00:00Z",
        allDay = true
    )

    private fun appointment(id: Long, start: String, end: String, allDay: Boolean = false) = Appointment(
        id = id,
        start = Instant.parse(start).toEpochMilli(),
        end = Instant.parse(end).toEpochMilli(),
        allDay = allDay,
        title = "Event $id",
        color = id.toInt()
    )
}
