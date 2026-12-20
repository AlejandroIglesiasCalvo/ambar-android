package dev.ambar.widgets.agenda

import android.content.Context
import android.text.format.DateFormat
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.time.LocalDate
import java.time.ZoneId

data class Appointment(
    val id: Long,
    val start: Long,
    val end: Long,
    val allDay: Boolean,
    val title: String,
    val color: Int,
    val calendarId: Long = 0,
    val place: String = "",
    /** A local display preference. The original calendar entry and its reminders stay intact. */
    val dotOnly: Boolean = false
) {
    /** CalendarContract stores all-day events as UTC intervals with an exclusive end. */
    internal fun allDayRange(): String? {
        if (!allDay) return null
        val range = AgendaLogic.occupiedRange(start, end, true, ZoneOffset.UTC) ?: return null
        val from = range.start
        val through = range.endInclusive
        if (from == through) return null
        if (from.year != through.year || from.month != through.month) {
            return "${from.dayOfMonth}/${from.monthValue}–${through.dayOfMonth}/${through.monthValue}"
        }
        val month = through.format(DateTimeFormatter.ofPattern("MMM", Locale.forLanguageTag("es-ES")))
        return "${from.dayOfMonth}–${through.dayOfMonth} $month"
    }

    /** Returns the Spanish time label for this appointment on [date]. */
    fun time(context: Context, date: LocalDate): String {
        if (allDay) return "Todo el día"

        return AgendaLogic.timeLabel(
            startMillis = start,
            allDay = allDay,
            date = date,
            zone = ZoneId.systemDefault(),
            is24Hour = DateFormat.is24HourFormat(context)
        )
    }
}
