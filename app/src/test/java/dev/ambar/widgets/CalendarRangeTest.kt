package dev.ambar.widgets

import org.junit.Assert.*
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate

class CalendarRangeTest {
    @Test fun viewMatchesMondayCalendarForEveryMonthOverLeapCycle() {
        for (year in 2024..2031) for (month in 1..12) {
            val selected = LocalDate.of(year, month, 18)
            val range = CalendarRange.of(selected, true)
            assertEquals(DayOfWeek.MONDAY, range.first.dayOfWeek)
            assertEquals(DayOfWeek.SUNDAY, range.last.dayOfWeek)
            assertTrue(range.rows in 4..6)
            assertFalse(range.first.isAfter(selected.withDayOfMonth(1)))
            assertFalse(range.last.isBefore(selected.withDayOfMonth(selected.lengthOfMonth())))
        }
    }
    @Test fun weekAcrossYearBoundary() {
        val week = CalendarRange.of(LocalDate.of(2027, 1, 1), false)
        assertEquals(LocalDate.of(2026, 12, 28), week.first)
        assertEquals(LocalDate.of(2027, 1, 3), week.last)
    }
    @Test fun monthNavigationClampsDay() {
        assertEquals(LocalDate.of(2028,2,29), CalendarRange.shift(LocalDate.of(2028,1,31),1))
        assertEquals(LocalDate.of(2026,2,28), CalendarRange.shift(LocalDate.of(2026,3,31),-1))
    }
}
