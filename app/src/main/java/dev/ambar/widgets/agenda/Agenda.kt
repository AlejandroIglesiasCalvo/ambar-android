package dev.ambar.widgets.agenda

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.database.sqlite.SQLiteException
import android.provider.CalendarContract
import android.provider.CalendarContract.Attendees
import android.provider.CalendarContract.Calendars
import android.provider.CalendarContract.Events
import android.provider.CalendarContract.Instances
import java.time.LocalDate
import java.time.ZoneId

/** Local, read-only access to the current Android user's visible calendars. */
object Agenda {
    private const val SAMSUNG_CALENDAR_PACKAGE = "com.samsung.android.calendar"
    private const val DEFAULT_EVENT_COLOR = 0xff607d8b.toInt()
    private const val RANGE_PADDING_MILLIS = 24L * 60L * 60L * 1000L

    private val eventProjection = arrayOf(
        Instances.EVENT_ID,
        Instances.BEGIN,
        Instances.END,
        Instances.ALL_DAY,
        Instances.TITLE,
        Instances.EVENT_COLOR,
        Events.CALENDAR_ID,
        Instances.STATUS,
        Instances.SELF_ATTENDEE_STATUS
    )

    fun allowed(context: Context): Boolean =
        context.checkSelfPermission(Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED

    /**
     * Reads instances overlapping the inclusive local-date range. The result contains only dates
     * with appointments; absent dates have no entries.
     */
    fun read(
        context: Context,
        from: LocalDate,
        through: LocalDate,
        includeFinishedToday: Boolean = false,
        includePlace: Boolean = false
    ): Map<LocalDate, List<Appointment>> =
        query(context, from, through, includeFinishedToday, includePlace, null)

    /** Restrict the longer picker query to visible all-day events in the next twelve months. */
    internal fun birthdayChoices(context: Context, today: LocalDate = LocalDate.now()): List<BirthdayChoice> {
        val choices = mutableListOf<BirthdayChoice>()
        query(context, today, today.plusYears(1).minusDays(1), true, false, choices)
        return choices.distinctBy { it.key.token }.sortedBy { it.day }
    }

    private fun query(
        context: Context,
        from: LocalDate,
        through: LocalDate,
        includeFinishedToday: Boolean,
        includePlace: Boolean,
        choices: MutableList<BirthdayChoice>?
    ): Map<LocalDate, List<Appointment>> {
        if (from.isAfter(through) || !allowed(context)) return emptyMap()

        val zone = ZoneId.systemDefault()
        val begin: Long
        val end: Long
        try {
            val localBegin = from.atStartOfDay(zone).toInstant().toEpochMilli()
            val localEnd = through.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
            // All-day instances use UTC dates and may start outside the selected local-day window.
            begin = localBegin - RANGE_PADDING_MILLIS
            end = localEnd + RANGE_PADDING_MILLIS
        } catch (_: RuntimeException) {
            return emptyMap()
        }

        return try {
            val resolver = context.contentResolver
            val labels = if (choices != null) mutableMapOf<Long, String>() else null
            val calendarColors = visibleCalendars(context, labels)
            if (calendarColors.isEmpty()) return emptyMap()
            val selected = if (choices != null) emptySet() else BirthdaySelection.read(context).orEmpty()
            val needIdentity = choices != null || selected.isNotEmpty()

            val calendarIds = calendarColors.keys.toList()
            val selection = buildString {
                append("${Events.CALENDAR_ID} IN (")
                append(calendarIds.joinToString(",") { "?" })
                append(") AND COALESCE(${Instances.STATUS}, 0) != ?")
                append(" AND COALESCE(${Instances.SELF_ATTENDEE_STATUS}, 0) != ?")
                if (choices != null) append(" AND ${Instances.ALL_DAY} = 1")
            }
            val selectionArgs = calendarIds.map { it.toString() } + listOf(
                Events.STATUS_CANCELED.toString(),
                Attendees.ATTENDEE_STATUS_DECLINED.toString()
            )
            val uri = Instances.CONTENT_URI.buildUpon().also { builder ->
                ContentUris.appendId(builder, begin)
                ContentUris.appendId(builder, end)
            }.build()

            val grouped = LinkedHashMap<LocalDate, MutableList<Appointment>>()
            val columns = if (includePlace) eventProjection + Events.EVENT_LOCATION else eventProjection
            fun fetch(fields: Array<String>) = resolver.query(
                uri, fields, selection, selectionArgs.toTypedArray(),
                "${Instances.BEGIN} ASC, ${Instances.END} ASC, ${Instances.EVENT_ID} ASC"
            )
            // Some OEM calendars expose only the basic projection. Keep those rows visible
            // and allow choosing an individual occurrence without assuming a series.
            fun withSeries(includeUid: Boolean) = try {
                val series = columns + arrayOf(Events.RRULE, Events.ORIGINAL_ID)
                fetch(if (includeUid) series + Events.UID_2445 else series)
            } catch (_: IllegalArgumentException) {
                null
            } catch (_: SQLiteException) {
                null
            }
            val result = if (needIdentity) withSeries(true) ?: withSeries(false) ?: fetch(columns)
                else fetch(columns)
            result?.use { cursor ->
                val idColumn = cursor.getColumnIndexOrThrow(Instances.EVENT_ID)
                val beginColumn = cursor.getColumnIndexOrThrow(Instances.BEGIN)
                val endColumn = cursor.getColumnIndexOrThrow(Instances.END)
                val allDayColumn = cursor.getColumnIndexOrThrow(Instances.ALL_DAY)
                val titleColumn = cursor.getColumnIndexOrThrow(Instances.TITLE)
                val eventColorColumn = cursor.getColumnIndexOrThrow(Instances.EVENT_COLOR)
                val calendarColumn = cursor.getColumnIndexOrThrow(Events.CALENDAR_ID)
                val placeColumn = if (includePlace) cursor.getColumnIndex(Events.EVENT_LOCATION) else -1
                val identity = if (needIdentity) BirthdayIdentity(resolver, cursor) else null

                while (cursor.moveToNext()) {
                    val startMillis = cursor.getLong(beginColumn)
                    val endMillis = cursor.getLong(endColumn)
                    val calendarId = cursor.getLong(calendarColumn)
                    val eventColor = if (cursor.isNull(eventColorColumn)) {
                        null
                    } else {
                        cursor.getInt(eventColorColumn)
                    }
                    val entry = Appointment(
                        id = cursor.getLong(idColumn),
                        start = startMillis,
                        end = endMillis,
                        allDay = cursor.getInt(allDayColumn) != 0,
                        title = cursor.getString(titleColumn).orEmpty(),
                        color = eventColor ?: calendarColors[calendarId] ?: DEFAULT_EVENT_COLOR,
                        calendarId = calendarId,
                        place = if (placeColumn < 0) "" else cursor.getString(placeColumn).orEmpty()
                    )
                    val key = identity?.key(entry)
                    if (choices != null) {
                        val day = BirthdayRules.day(entry) ?: continue
                        if (key != null && day in from..through) {
                            choices.add(BirthdayChoice(key, day, entry, labels?.get(calendarId).orEmpty()))
                        }
                        continue
                    }
                    val appointment = if (key != null && key.token in selected) entry.copy(dotOnly = true) else entry

                    AgendaLogic.datesCovered(
                        startMillis = startMillis,
                        endMillis = endMillis,
                        allDay = appointment.allDay,
                        zone = zone
                    ).asSequence()
                        .filter { date -> !date.isBefore(from) && !date.isAfter(through) }
                        .forEach { date -> grouped.getOrPut(date) { mutableListOf() } += appointment }
                }
            }

            val today = LocalDate.now(zone)
            val now = System.currentTimeMillis()
            grouped.mapValues { (date, appointments) ->
                AgendaLogic.sortForDate(appointments, date, today, now, includeFinishedToday)
            }
        } catch (_: SecurityException) {
            choices?.clear()
            emptyMap()
        }
    }

    /** Opens the requested date in Samsung Calendar when available, otherwise a calendar app. */
    fun open(context: Context, date: LocalDate): Intent {
        val zone = ZoneId.systemDefault()
        val startOfDay = date.atStartOfDay(zone).toInstant().toEpochMilli()
        val dateUri = CalendarContract.CONTENT_URI.buildUpon()
            .appendPath("time")
            .appendPath(startOfDay.toString())
            .build()
        return preferredCalendarIntent(context, Intent(Intent.ACTION_VIEW, dateUri))
    }

    /** Opens a new-event editor prefilled for [date]; saving remains an explicit calendar-app action. */
    fun create(context: Context, date: LocalDate): Intent {
        val start = date.atTime(9, 0).atZone(ZoneId.systemDefault())
        val beginMillis = start.toInstant().toEpochMilli()
        val endMillis = start.plusHours(1).toInstant().toEpochMilli()
        val intent = Intent(Intent.ACTION_INSERT, Events.CONTENT_URI)
            .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, beginMillis)
            .putExtra(CalendarContract.EXTRA_EVENT_END_TIME, endMillis)
            .putExtra(CalendarContract.EXTRA_EVENT_ALL_DAY, false)
        return preferredCalendarIntent(context, intent)
    }

    /** Opens the calendar editor for an existing event. This method does not modify the event. */
    fun detail(context: Context, event: Appointment): Intent {
        val eventUri = ContentUris.withAppendedId(Events.CONTENT_URI, event.id)
        val intent = Intent(Intent.ACTION_VIEW, eventUri)
            .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, event.start)
            .putExtra(CalendarContract.EXTRA_EVENT_END_TIME, event.end)
            .putExtra(CalendarContract.EXTRA_EVENT_ALL_DAY, event.allDay)
        return preferredCalendarIntent(context, intent)
    }

    private fun visibleCalendars(context: Context, labels: MutableMap<Long, String>?): Map<Long, Int?> {
        val colors = LinkedHashMap<Long, Int?>()
        val fields = arrayOf(Calendars._ID, Calendars.CALENDAR_COLOR)
        context.contentResolver.query(
            Calendars.CONTENT_URI,
            if (labels == null) fields else fields + Calendars.CALENDAR_DISPLAY_NAME,
            "${Calendars.VISIBLE} = ?",
            arrayOf("1"),
            "${Calendars._ID} ASC"
        )?.use { cursor ->
            val idColumn = cursor.getColumnIndexOrThrow(Calendars._ID)
            val colorColumn = cursor.getColumnIndex(Calendars.CALENDAR_COLOR)
            val nameColumn = if (labels != null) cursor.getColumnIndex(Calendars.CALENDAR_DISPLAY_NAME) else -1
            while (cursor.moveToNext()) {
                val id = cursor.getLong(idColumn)
                if (nameColumn >= 0) labels?.put(id, cursor.getString(nameColumn).orEmpty())
                colors[id] = if (colorColumn >= 0 && !cursor.isNull(colorColumn)) {
                    cursor.getInt(colorColumn)
                } else {
                    null
                }
            }
        }
        return colors
    }

    private fun preferredCalendarIntent(context: Context, fallback: Intent): Intent {
        val samsungIntent = Intent(fallback).setPackage(SAMSUNG_CALENDAR_PACKAGE)
        return if (samsungIntent.resolveActivity(context.packageManager) != null) {
            samsungIntent
        } else {
            fallback
        }
    }
}
