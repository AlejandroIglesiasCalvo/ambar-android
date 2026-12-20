package dev.ambar.widgets.agenda

import java.security.MessageDigest
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.Base64
import java.util.Locale

/** Reserve one of the three monthly markers for a muted birthday even on a crowded day. */
internal fun monthlyDots(events: List<Appointment>): List<Appointment> {
    val first = events.take(3)
    if (first.any { it.dotOnly }) return first
    val muted = events.firstOrNull { it.dotOnly } ?: return first
    return first.take(2) + muted
}

internal data class BirthdayKey(val token: String, val annual: Boolean)

/** A local calendar ID scopes every key. Neither the title nor a contact is an identifier. */
internal object BirthdayRules {
    private val label = Regex("""(?:^|[^\p{L}])(?:cumple(?:años|anos)?|birthdays?|anniversaire|aniversari|geburtstag)(?:$|[^\p{L}])""",
        RegexOption.IGNORE_CASE)

    /** Labels help sort the picker only. An unlabelled all-day entry is still selectable. */
    fun suggested(title: String, calendar: String): Boolean =
        label.containsMatchIn(title) || label.containsMatchIn(calendar) || "🎂" in title

    fun day(event: Appointment): LocalDate? {
        if (!event.allDay || event.id <= 0 || event.calendarId <= 0 ||
            event.end - event.start != 86_400_000L) return null
        return Instant.ofEpochMilli(event.start).atZone(ZoneOffset.UTC).toLocalDate()
    }

    /** Annual recurrence determines the scope of a user choice, never the choice itself. */
    fun yearly(rule: String?): Boolean {
        if (rule.isNullOrBlank() || ',' in rule || '\n' in rule) return false
        val parts = rule.trim().uppercase(Locale.ROOT).removePrefix("RRULE:").split(';')
        return "FREQ=YEARLY" in parts && parts.none {
            it.startsWith("BY") && !it.startsWith("BYMONTH=") && !it.startsWith("BYMONTHDAY=")
        }
    }

    /**
     * Only the provider can link an exception to its annual parent. Without a verified series,
     * scope the choice to this one occurrence. Recreated entries with new IDs remain visible.
     */
    fun key(event: Appointment, annualParent: Long? = null, uid: String? = null): BirthdayKey? {
        if (day(event) == null) return null
        val parent = annualParent?.takeIf { it > 0 }
        val subject = if (parent == null) {
            "one/" + event.id + "/" + event.start
        } else {
            "yearly/" + parent
        }
        val identity = "birthday/v1/" + event.calendarId + "/" + subject + "/" + uid.orEmpty()
        val bytes = MessageDigest.getInstance("SHA-256").digest(identity.toByteArray(Charsets.UTF_8))
        return BirthdayKey(Base64.getUrlEncoder().withoutPadding().encodeToString(bytes), parent != null)
    }
}
