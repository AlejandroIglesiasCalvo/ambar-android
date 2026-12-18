package dev.ambar.widgets.agenda

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Pure date, ordering, and formatting rules used by [Agenda] and its unit tests. */
internal object AgendaLogic {
    private val spanish = Locale.forLanguageTag("es-ES")

    /** CalendarContract end is exclusive. All-day timestamps represent UTC calendar dates. */
    fun occupiedRange(
        startMillis: Long,
        endMillis: Long,
        allDay: Boolean,
        zone: ZoneId
    ): ClosedRange<LocalDate>? {
        if (endMillis < startMillis) return null
        val eventZone = if (allDay) ZoneOffset.UTC else zone
        val finalInstant = if (endMillis > startMillis) endMillis - 1 else startMillis
        val firstDate = Instant.ofEpochMilli(startMillis).atZone(eventZone).toLocalDate()
        val lastDate = Instant.ofEpochMilli(finalInstant).atZone(eventZone).toLocalDate()
        return (firstDate..lastDate).takeUnless { it.isEmpty() }
    }

    fun datesCovered(
        startMillis: Long,
        endMillis: Long,
        allDay: Boolean,
        zone: ZoneId
    ): List<LocalDate> {
        val range = occupiedRange(startMillis, endMillis, allDay, zone) ?: return emptyList()
        val firstDate = range.start
        val lastDate = range.endInclusive
        val dates = ArrayList<LocalDate>()
        var date = firstDate
        while (!date.isAfter(lastDate)) {
            dates += date
            if (date == LocalDate.MAX) break
            date = date.plusDays(1)
        }
        return dates
    }

    fun distinct(appointments: Iterable<Appointment>): List<Appointment> {
        val unique = LinkedHashMap<InstanceKey, Appointment>()
        for (appointment in appointments) {
            val key = InstanceKey(appointment.id, appointment.start, appointment.end)
            unique.putIfAbsent(key, appointment)
        }
        return unique.values.toList()
    }

    /** The monthly grid keeps the last day of an overnight event after its end time. */
    fun sortForDate(
        appointments: Iterable<Appointment>,
        date: LocalDate,
        today: LocalDate,
        nowMillis: Long,
        includeFinishedToday: Boolean = false
    ): List<Appointment> {
        val unique = distinct(appointments)
        val visible = if (date == today && !includeFinishedToday) {
            unique.filter { it.allDay || it.end > nowMillis }
        } else {
            unique
        }

        return visible.sortedWith(
            compareBy<Appointment> { appointment ->
                when {
                    date != today -> if (appointment.allDay) 0 else 1
                    appointment.allDay -> 0
                    appointment.start <= nowMillis -> 1
                    else -> 2
                }
            }.thenBy(Appointment::start)
                .thenBy(Appointment::end)
                .thenBy(Appointment::id)
        )
    }

    fun timeLabel(
        startMillis: Long,
        allDay: Boolean,
        date: LocalDate,
        zone: ZoneId,
        is24Hour: Boolean
    ): String {
        if (allDay) return "Todo el día"
        val start = Instant.ofEpochMilli(startMillis).atZone(zone)
        if (start.toLocalDate().isBefore(date)) return "En curso"
        return formatClock(startMillis, zone, is24Hour)
    }

    fun formatClock(millis: Long, zone: ZoneId, is24Hour: Boolean): String {
        val pattern = if (is24Hour) "HH:mm" else "h:mm a"
        return DateTimeFormatter.ofPattern(pattern, spanish)
            .format(Instant.ofEpochMilli(millis).atZone(zone))
    }

    private data class InstanceKey(val id: Long, val start: Long, val end: Long)
}
