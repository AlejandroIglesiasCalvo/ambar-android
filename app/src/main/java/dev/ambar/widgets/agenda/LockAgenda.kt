package dev.ambar.widgets.agenda

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

data class LockRow(
    val event: Appointment,
    val title: String,
    val time: String,
    val highlighted: Boolean,
    val ongoing: Boolean
)

data class LockDay(
    val allDay: List<LockRow>,
    val timed: List<LockRow>,
    val nextChange: Long
)

object LockAgenda {
    private val spanish = Locale.forLanguageTag("es-ES")
    private val clock24 = DateTimeFormatter.ofPattern("HH:mm", spanish)
    private val dayMonth = DateTimeFormatter.ofPattern("d MMM", spanish)

    fun build(events: List<Appointment>, now: Long, zone: ZoneId): LockDay {
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val nextLocalDay = today
            .plusDays(1)
            .atStartOfDay(zone)
            .toInstant()
            .toEpochMilli()
        val unique = events.filterNot { it.dotOnly }.distinctBy(::occurrenceKey)
            .filter { it.end >= it.start }

        val activeAllDay = unique.filter { event ->
            if (!event.allDay) return@filter false
            val dates = allDayDates(event)
            dates != null && !today.isBefore(dates.first) && !today.isAfter(dates.second)
        }
        val activeTimed = unique.filter { !it.allDay && it.start < nextLocalDay && it.end > now }

        val sortedAllDay = activeAllDay.sortedWith(
            compareBy<Appointment> { it.start }
                .thenBy { it.end }
                .thenBy { it.id }
        )
        val sortedTimed = activeTimed.sortedWith(
            compareBy<Appointment> { !isOngoing(it, now) }
                .thenBy { it.start }
                .thenBy { it.end }
                .thenBy { it.id }
        )

        val highlightedKey = sortedTimed.firstOrNull()?.let(::occurrenceKey)

        val allDayRows = sortedAllDay.map { event ->
            LockRow(
                event = event,
                title = cleanTitle(event.title),
                time = formatAllDay(event),
                highlighted = false,
                ongoing = true
            )
        }
        val timedRows = sortedTimed.map { event ->
            val ongoing = isOngoing(event, now)
            LockRow(
                event = event,
                title = cleanTitle(event.title),
                time = formatTimed(event, today, zone),
                highlighted = occurrenceKey(event) == highlightedKey,
                ongoing = ongoing
            )
        }

        val nextTransition = sequence {
            yield(nextLocalDay)
            for (event in activeTimed) {
                if (event.start > now) yield(event.start)
                if (event.end > now) yield(event.end)
            }
        }.filter { it > now }.minOrNull() ?: nextLocalDay

        return LockDay(
            allDay = allDayRows,
            timed = timedRows,
            nextChange = nextTransition
        )
    }

    private fun occurrenceKey(event: Appointment) =
        OccurrenceKey(event.id, event.start, event.end, event.allDay)

    private fun isOngoing(event: Appointment, now: Long): Boolean =
        event.start <= now && now < event.end

    private fun cleanTitle(title: String): String =
        title.replace(Regex("\\s+"), " ").trim().ifEmpty { "Sin título" }

    private fun formatTimed(event: Appointment, today: LocalDate, zone: ZoneId): String {
        val start = Instant.ofEpochMilli(event.start).atZone(zone)
        val end = Instant.ofEpochMilli(event.end).atZone(zone)
        val startTime = clock24.format(start)
        val endTime = clock24.format(end)
        val startDate = start.toLocalDate()
        val endDate = end.toLocalDate()
        val through = if (endDate.isAfter(today)) "24:00" else endTime
        return if (startDate.isBefore(today)) "Hasta $through" else "$startTime–$through"
    }

    private fun formatAllDay(event: Appointment): String {
        val dates = allDayDates(event) ?: return "Todo el día"
        val firstDate = dates.first
        val lastDate = dates.second
        if (firstDate == lastDate) return "Todo el día"

        if (firstDate.year != lastDate.year) {
            return "${dayMonth.format(firstDate).withoutFinalDot()} ${firstDate.year}–" +
                "${dayMonth.format(lastDate).withoutFinalDot()} ${lastDate.year}"
        }
        if (firstDate.month == lastDate.month) {
            return "${firstDate.dayOfMonth}–${lastDate.dayOfMonth} ${monthName(lastDate)}"
        }
        return "${dayMonth.format(firstDate).withoutFinalDot()}–" +
            dayMonth.format(lastDate).withoutFinalDot()
    }

    private fun allDayDates(event: Appointment): Pair<LocalDate, LocalDate>? {
        if (event.end < event.start) return null
        val lastOccupiedMillis = if (event.end > event.start) event.end - 1L else event.start
        return Instant.ofEpochMilli(event.start).atZone(ZoneOffset.UTC).toLocalDate() to
            Instant.ofEpochMilli(lastOccupiedMillis).atZone(ZoneOffset.UTC).toLocalDate()
    }

    private fun monthName(date: LocalDate): String =
        DateTimeFormatter.ofPattern("MMM", spanish).format(date).withoutFinalDot()

    private fun String.withoutFinalDot(): String = removeSuffix(".")

    private data class OccurrenceKey(
        val id: Long,
        val start: Long,
        val end: Long,
        val allDay: Boolean
    )
}
