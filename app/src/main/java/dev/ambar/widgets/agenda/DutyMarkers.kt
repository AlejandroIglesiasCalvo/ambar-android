package dev.ambar.widgets.agenda

import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.util.Locale

private val dutyWord = Regex("""(?<![\p{L}\p{N}])(?:guardias?|on[ _-]?call)(?![\p{L}\p{N}])""")
private val spaces = Regex("""\s+""")
private data class DutyKey(val calendar: Long, val title: String, val at: LocalTime?, val color: Int)

/**
 * The monthly grid alone can join consecutive one-day on-call entries. The original instances,
 * IDs and times remain in CardData.events for selection, agenda rows and calendar intents.
 */
internal fun monthMarkers(
    byDay: Map<LocalDate, List<Appointment>>,
    zone: ZoneId = ZoneId.systemDefault()
): Map<LocalDate, List<Appointment>> {
    val series = mutableMapOf<DutyKey, MutableMap<LocalDate, MutableList<Appointment>>>()
    for ((date, items) in byDay) {
        for (event in items) {
            if (event.dotOnly) continue
            val title = event.title.trim().lowercase(Locale.ROOT).replace(spaces, " ")
            if (!dutyWord.containsMatchIn(title)) continue
            val range = AgendaLogic.occupiedRange(event.start, event.end, event.allDay, zone) ?: continue
            if (range.start != date || range.endInclusive != date) continue
            val at = if (event.allDay) null else Instant.ofEpochMilli(event.start).atZone(zone).toLocalTime()
            val key = DutyKey(event.calendarId, title, at, event.color)
            series.getOrPut(key) { mutableMapOf() }.getOrPut(date) { mutableListOf() }.add(event)
        }
    }
    val markers = mutableMapOf<Appointment, Appointment>()
    for (days in series.values) {
        val run = mutableListOf<Appointment>()
        fun finish() {
            if (run.size > 1) {
                val last = run.last()
                val marker = run.first().copy(end = maxOf(last.start + 1, last.end))
                run.forEach { markers[it] = marker }
            }
            run.clear()
        }
        var previous: LocalDate? = null
        for ((date, entries) in days.toSortedMap()) {
            // An ambiguous day or a gap breaks the line. Never fill in missing weekend shifts.
            if (previous != date.minusDays(1) || entries.size != 1) finish()
            if (entries.size == 1) run += entries.single()
            previous = date
        }
        finish()
    }
    if (markers.isEmpty()) return byDay
    return byDay.mapValues { (_, entries) -> entries.map { markers[it] ?: it } }
}
