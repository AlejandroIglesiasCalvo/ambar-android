package dev.ambar.widgets.agenda

import android.content.ContentResolver
import android.database.Cursor
import android.provider.CalendarContract.Events
import java.time.LocalDate

/** Only held by the picker while it is open. */
internal data class BirthdayChoice(
    val key: BirthdayKey,
    val day: LocalDate,
    val event: Appointment,
    val calendar: String
) {
    val suggested = BirthdayRules.suggested(event.title, calendar)
}

/** Resolve the same identity in the picker and in every widget's CalendarContract query. */
internal class BirthdayIdentity(private val resolver: ContentResolver, private val cursor: Cursor) {
    private val rule = cursor.getColumnIndex(Events.RRULE)
    private val original = cursor.getColumnIndex(Events.ORIGINAL_ID)
    private val uid = cursor.getColumnIndex(Events.UID_2445)
    private data class Parent(val annual: Boolean, val uid: String?)
    private val parents = mutableMapOf<Pair<Long, Long>, Parent>()

    fun key(event: Appointment): BirthdayKey? {
        if (BirthdayRules.day(event) == null) return null
        val series = if (original >= 0 && !cursor.isNull(original)) cursor.getLong(original) else 0L
        val eventUid = if (uid >= 0) cursor.getString(uid) else null
        if (series > 0) {
            // An exception may be outside the window containing the original occurrence.
            val parent = parents.getOrPut(event.calendarId to series) { parentOf(event.calendarId, series) }
            if (parent.annual) return BirthdayRules.key(event, series, parent.uid)
        } else if (rule >= 0 && BirthdayRules.yearly(cursor.getString(rule))) {
            return BirthdayRules.key(event, event.id, eventUid)
        }
        return BirthdayRules.key(event, uid = eventUid)
    }

    private fun parentOf(calendarId: Long, id: Long): Parent {
        val unknown = Parent(false, null)
        return try {
            val fields = arrayOf(Events.ALL_DAY, Events.RRULE)
            resolver.query(
                Events.CONTENT_URI, if (uid >= 0) fields + Events.UID_2445 else fields,
                "${Events.CALENDAR_ID} = ? AND ${Events._ID} = ?",
                arrayOf(calendarId.toString(), id.toString()), null
            )?.use { result ->
                if (result.moveToFirst() && result.getInt(0) == 1 && BirthdayRules.yearly(result.getString(1))) {
                    Parent(true, if (uid >= 0) result.getString(2) else null)
                } else unknown
            } ?: unknown
        } catch (_: RuntimeException) {
            unknown
        }
    }
}
