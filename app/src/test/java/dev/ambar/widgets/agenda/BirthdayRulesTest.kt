package dev.ambar.widgets.agenda

import dev.ambar.widgets.CardData
import dev.ambar.widgets.Instance
import dev.ambar.widgets.Kind
import java.time.LocalDate
import java.time.ZoneOffset
import org.junit.Assert.*
import org.junit.Test

class BirthdayRulesTest {
    private val date = LocalDate.of(2027, 2, 14)
    private fun birthday(id: Long, day: LocalDate = date, calendar: Long = 1): Appointment {
        val start = day.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        return Appointment(id, start, start + 86_400_000L, true, "Cumpleaños de Ana", 11, calendar)
    }

    @Test fun noChoiceIsImplicitAndNamesNeverLinkEntries() {
        val event = birthday(41)
        assertFalse(event.dotOnly)
        assertTrue(BirthdayRules.suggested(event.title, "Agenda"))
        assertTrue(BirthdayRules.suggested("Ana", "Cumpleaños"))
        assertFalse(BirthdayRules.suggested("Cena con Ana", "Agenda"))
        val key = requireNotNull(BirthdayRules.key(event, event.id))
        assertEquals(key, BirthdayRules.key(event.copy(title = "Otro título"), event.id))
        assertNotEquals(key, BirthdayRules.key(birthday(42), 42))
        assertNotEquals(key, BirthdayRules.key(birthday(41, calendar = 2), 41))
        assertFalse(key.token.contains(event.title))
        assertTrue(key.token.matches(Regex("[A-Za-z0-9_-]{43}")))
    }

    @Test fun onlyConfirmedSeriesApplyToAnotherYearOrAnException() {
        val first = birthday(41)
        val later = birthday(41, date.plusYears(1))
        val moved = birthday(57, date.plusYears(1).plusDays(1))
        val linked = BirthdayRules.key(first, 41, "series-a")
        assertEquals(linked, BirthdayRules.key(later, 41, "series-a"))
        assertEquals(linked, BirthdayRules.key(moved, 41, "series-a"))
        assertNotEquals(linked, BirthdayRules.key(moved, 41, "series-b"))
        assertNotEquals(linked, BirthdayRules.key(moved))
        assertNotEquals(BirthdayRules.key(first), BirthdayRules.key(later))
        assertNotEquals(BirthdayRules.key(first), BirthdayRules.key(birthday(72)))
        assertTrue(BirthdayRules.yearly("RRULE:FREQ=YEARLY;BYMONTH=2;BYMONTHDAY=14"))
        assertFalse(BirthdayRules.yearly("FREQ=WEEKLY"))
        assertFalse(BirthdayRules.yearly("FREQ=YEARLY;BYMONTH=2,3"))
        assertFalse(BirthdayRules.yearly(null))
    }

    @Test fun trainingsDinnersAndMultiDayTripsAreNotBirthdayCandidates() {
        val base = birthday(1)
        for (name in listOf("Entrenamiento", "Cena con Ana", "Cumpleaños de Ana")) {
            assertNull(BirthdayRules.key(base.copy(title = name, allDay = false), 1))
        }
        assertNull(BirthdayRules.key(base.copy(end = base.end + 86_400_000L)))
        assertNull(BirthdayRules.key(base.copy(calendarId = 0)))
        assertEquals(date, BirthdayRules.day(base))
    }

    @Test fun monthlyMarkerSurvivesCrowdedDayWhileOtherRowsAndCountsRemain() {
        val muted = birthday(1).copy(dotOnly = true)
        val other = birthday(2)
        val dinner = birthday(3).copy(title = "Cena con Ana", allDay = false)
        val training = birthday(4).copy(title = "Entrenamiento", allDay = false)
        val added = birthday(5)
        val rows = listOf(other, dinner, training, added, muted)
        val data = CardData(Instance(1, Kind.MONTH), date, date, events = mapOf(date to rows), granted = true)
        assertEquals(listOf(other, dinner, muted), monthlyDots(rows))
        assertEquals(listOf(other, dinner, training, added), data.dayAppointments())
        assertEquals(4, data.upcoming(8).size)
        val lock = LockAgenda.build(rows, muted.start, ZoneOffset.UTC)
        assertEquals(listOf(2L, 5L), lock.allDay.map { it.event.id })
        assertEquals(listOf(3L, 4L), lock.timed.map { it.event.id })
    }

    @Test fun aDayWithJustOneMutedBirthdayStaysEmptyInListsButKeepsItsDot() {
        val muted = birthday(1).copy(dotOnly = true)
        val next = birthday(2, date.plusDays(1))
        val events = mapOf(date to listOf(muted), date.plusDays(1) to listOf(next))
        val data = CardData(Instance(1, Kind.MONTH), date, date, events, granted = true)
        assertEquals(listOf(muted), monthlyDots(events.getValue(date)))
        assertTrue(data.dayAppointments().isEmpty())
        assertTrue(data.upcoming(3).isEmpty())
        val today = data.copy(instance = Instance(2, Kind.TODAY))
        assertEquals(listOf(date.plusDays(1) to next), today.upcoming(1))
        assertTrue(LockAgenda.build(listOf(muted), muted.start, ZoneOffset.UTC).allDay.isEmpty())
        val restored = data.copy(events = mapOf(date to listOf(muted.copy(dotOnly = false))))
        assertEquals(listOf(birthday(1)), restored.dayAppointments())
    }
}
