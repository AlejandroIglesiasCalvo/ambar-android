package dev.ambar.widgets.agenda

import android.content.Context
import android.text.format.DateFormat
import java.time.LocalDate
import java.time.ZoneId

data class Appointment(
    val id: Long,
    val start: Long,
    val end: Long,
    val allDay: Boolean,
    val title: String,
    val color: Int
) {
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
