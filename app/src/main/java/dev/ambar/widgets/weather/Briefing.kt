package dev.ambar.widgets.weather

import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId

internal enum class Rest { AWAKE, ASLEEP, UNKNOWN }

/** Minutes on the device's local clock. The end minute belongs to the awake interval. */
internal data class QuietHours(
    val enabled: Boolean = false,
    val start: Int = 23 * 60,
    val end: Int = 7 * 60,
    val summary: Boolean = true
) {
    val valid get() = start in 0..1439 && end in 0..1439 && start != end

    fun rest(now: Long, zone: ZoneId): Rest {
        if (!enabled) return Rest.AWAKE
        if (!valid) return Rest.UNKNOWN
        val minute = Instant.ofEpochMilli(now).atZone(zone).toLocalTime().toSecondOfDay() / 60
        val quiet = if (start < end) minute in start until end else minute >= start || minute < end
        return if (quiet) Rest.ASLEEP else Rest.AWAKE
    }

    // WorkManager may skip the entire quiet interval. Catch the most recent end
    // on the next ordinary refresh without a new alarm or a location request.
    fun crossedEnd(last: Long, now: Long, zone: ZoneId): Boolean {
        if (!enabled || !summary || last <= 0L || last >= now || rest(now, zone) != Rest.AWAKE) return false
        val local = Instant.ofEpochMilli(now).atZone(zone)
        val day = if (local.toLocalTime().toSecondOfDay() / 60 < end) local.toLocalDate().minusDays(1)
            else local.toLocalDate()
        val wake = day.atTime(end / 60, end % 60).atZone(zone).toInstant().toEpochMilli()
        return last < wake && wake <= now
    }
}

internal data class Episode(val kind: String, val start: Long, val end: Long, val severity: Int) {
    fun covers(a: WeatherAlert): Boolean =
        kind == a.kind && start < a.end && end > a.start && severity >= a.severity
}

internal data class DeliveryState(
    val slept: Long = 0, val day: Long = Long.MIN_VALUE, val episodes: List<Episode> = emptyList()
) {
    // No names, coordinates, weather text or travel history. Prune expired intervals on each tick.
    fun encode(): String = JSONObject().put("sleep", slept).put("day", day)
        .put("seen", JSONArray(episodes.map { JSONArray(listOf(it.kind, it.start, it.end, it.severity)) }))
        .toString()

    companion object {
        fun decode(raw: String?): DeliveryState = runCatching {
            val value = JSONObject(raw ?: return DeliveryState())
            val rows = value.getJSONArray("seen")
            DeliveryState(value.getLong("sleep"), value.getLong("day"), List(rows.length()) { i ->
                val row = rows.getJSONArray(i)
                Episode(row.getString(0), row.getLong(1), row.getLong(2), row.getInt(3))
            })
        }.getOrDefault(DeliveryState())
    }
}

internal data class Briefing(val state: DeliveryState, val text: String = "", val morning: Boolean = false)

/** One shared decision per refresh. Advance the returned state only after successful delivery. */
internal fun briefing(
    before: DeliveryState, mode: Rest, now: Long, zone: ZoneId, weather: LocalWeather?,
    canAlert: Boolean = true, canSummarize: Boolean = true
): Briefing {
    val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate().toEpochDay()
    val seen = before.episodes.filter { it.end > now }
    val sleep = before.slept.takeIf { now - it in 0..24 * 3_600_000L } ?: 0L
    val current = before.copy(slept = if (mode == Rest.ASLEEP) now else sleep, episodes = seen)
    val forecast = weather?.takeIf { it.fresh(now) }?.outlook
    if (mode != Rest.AWAKE || forecast == null) return Briefing(current)

    val summary = if (sleep > 0 && today > current.day && canSummarize) forecast.summary(now) else ""
    val next = current.copy(slept = if (summary.isNotBlank() || today <= current.day || !canSummarize) 0 else sleep)
    val due = forecast.alerts(now).filter { a -> a.end > now && seen.none { it.covers(a) } }
    val morning = summary.isNotBlank()
    if (!morning && (due.isEmpty() || !canAlert)) return Briefing(next)
    // The summary covers any warning already due. A later episode still gets its own lead time.
    val included = if (morning) forecast.dailyRisks(now) else due
    val newlySeen = due.filter { a -> included.any { it.kind == a.kind && it.start == a.start && it.end == a.end } }
        .map { Episode(it.kind, it.start, it.end, it.severity) }
    val finalState = next.copy(day = if (morning) today else next.day, episodes = seen + newlySeen)
    return Briefing(finalState, if (morning) summary else due.joinToString(". ") { it.text }, morning)
}
