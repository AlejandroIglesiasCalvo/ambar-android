package dev.ambar.widgets.agenda

import java.time.LocalDate
import java.time.ZoneId

internal data class CalendarBand(
    val week: Int,
    val firstColumn: Int,
    val lastColumn: Int,
    val lane: Int,
    val appointment: Appointment,
    val continuesBefore: Boolean,
    val continuesAfter: Boolean
)

private data class Occurrence(val id: Long, val start: Long, val end: Long)

private class WeekSpan(val event: Appointment, val range: ClosedRange<LocalDate>) {
    val columns = sortedSetOf<Int>()
}

/** At most two lines per week. The renderer keeps any overflow as ordinary day dots. */
internal fun calendarBands(
    first: LocalDate,
    rows: Int,
    byDay: Map<LocalDate, List<Appointment>>,
    zone: ZoneId = ZoneId.systemDefault()
): List<CalendarBand> {
    val bands = mutableListOf<CalendarBand>()
    var previous = emptyMap<Occurrence, Int>()
    for (week in 0 until rows) {
        val monday = first.plusWeeks(week.toLong())
        val spans = mutableMapOf<Occurrence, WeekSpan>()
        for (column in 0..6) {
            val date = monday.plusDays(column.toLong())
            for (event in byDay[date].orEmpty()) {
                if (event.dotOnly) continue
                val range = AgendaLogic.occupiedRange(event.start, event.end, event.allDay, zone) ?: continue
                // A single day is a dot, even when another occurrence has the same series ID or title.
                if (range.start == range.endInclusive || date !in range) continue
                val key = Occurrence(event.id, event.start, event.end)
                spans.getOrPut(key) { WeekSpan(event, range) }.columns.add(column)
            }
        }
        val ordered = spans.entries.sortedWith(
            compareByDescending<Map.Entry<Occurrence, WeekSpan>> { it.value.columns.size }
                .thenBy { it.key !in previous }
                .thenBy { it.value.columns.first() }
                .thenBy { it.key.start }.thenBy { it.key.end }.thenBy { it.key.id }
        )
        val occupied = Array(2) { mutableSetOf<Int>() }
        val placed = mutableMapOf<Occurrence, Int>()
        for ((key, span) in ordered) {
            val preferred = previous[key] ?: 0
            val lane = listOf(preferred, 1 - preferred).firstOrNull {
                span.columns.none(occupied[it]::contains)
            } ?: continue
            occupied[lane].addAll(span.columns)
            placed[key] = lane
            // Split on gaps in the provider data instead of filling dates that were not read.
            for (start in span.columns) {
                if (start - 1 in span.columns) continue
                var last = start
                while (last + 1 in span.columns) last++
                bands += CalendarBand(
                    week, start, last, lane, span.event,
                    continuesBefore = span.range.start < monday.plusDays(start.toLong()),
                    continuesAfter = span.range.endInclusive > monday.plusDays(last.toLong())
                )
            }
        }
        previous = placed
    }
    return bands.sortedWith(compareBy<CalendarBand> { it.week }.thenBy { it.lane }.thenBy { it.firstColumn })
}
