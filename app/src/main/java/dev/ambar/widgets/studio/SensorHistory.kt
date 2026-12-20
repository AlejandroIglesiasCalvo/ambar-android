package dev.ambar.widgets.studio

import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant

/**
 * One day of half-hour samples, plus the latest partial bin. Keep the closed
 * bins when the worker runs late or early, and read only the missing interval.
 */
internal class SensorHistory(previous: Reading?, val end: Long) {
    companion object {
        const val STEP = 1_800_000L
        const val SLOTS = 48
    }

    private val anchor = end / STEP * STEP
    private val prior = previous?.takeIf {
        it.samples.size == SLOTS + 1 && end - it.timestamp in 0 until SLOTS * STEP
    }
    private val retained = if (prior == null) emptyList() else {
        val shift = ((anchor - prior.timestamp / STEP * STEP) / STEP).toInt()
        prior.samples.dropLast(1).drop(shift)
    }
    val start = anchor - (SLOTS - retained.size) * STEP

    private fun gaps(): List<Float?> =
        if (retained.none { it != null }) emptyList()
        else retained + List(SLOTS + 1 - retained.size) { null }

    /** Minimal responses omit entity_id on intermediate states. Only one entity is requested. */
    fun samples(entity: String, raw: String?): List<Float?> {
        if (raw.isNullOrBlank()) return gaps()
        val series = try { JSONArray(raw) } catch (_: Exception) { return gaps() }
        val events = series.optJSONArray(0) ?: return gaps()
        if (series.length() != 1 || events.optJSONObject(0)?.optString("entity_id") != entity) return gaps()
        val result = retained.toMutableList()
        var next = start + STEP
        var value: Float? = null
        var last = Long.MIN_VALUE
        for (i in 0 until events.length()) {
            val event = events.optJSONObject(i) ?: return gaps()
            if (event.has("entity_id") && event.optString("entity_id") != entity) return gaps()
            val instant = try {
                Instant.parse(event.optString("last_changed")).toEpochMilli()
            } catch (_: Exception) { return gaps() }
            if (instant < last) return gaps()
            if (instant > end) break
            while (next < instant && next <= anchor) {
                result += value
                next += STEP
            }
            // Unknown and unavailable break the series until a valid state arrives.
            value = event.optString("state").toFloatOrNull()?.takeIf { it.isFinite() }
            last = instant
        }
        while (next <= anchor) {
            result += value
            next += STEP
        }
        result += value
        return result.takeIf { data -> data.any { it != null } }.orEmpty()
    }
}

/** Only the fields used for display persist. Never retain device attributes or complete history. */
internal object SensorReadings {
    private const val FRESH = 45 * 60_000L
    private fun clean(value: String, max: Int): String =
        value.filterNot { it.isISOControl() || it.category == CharCategory.FORMAT }.trim().take(max)

    fun fromState(entity: String, raw: String?, now: Long): Reading? {
        val json = try { JSONObject(raw ?: return null) } catch (_: Exception) { return null }
        if (json.optString("entity_id") != entity || json.isNull("state")) return null
        val value = clean(json.optString("state"), 96)
        if (value.isBlank() || value in setOf("unknown", "unavailable", "null")) return null
        val attributes = json.optJSONObject("attributes")
        val unit = if (attributes == null || attributes.isNull("unit_of_measurement")) ""
        else clean(attributes.optString("unit_of_measurement"), 24)
        return Reading(value, unit, timestamp = now)
    }

    fun asOf(r: Reading, now: Long): Reading {
        val age = now - r.timestamp
        return if (age in 0L..FRESH) r else r.copy(stale = true)
    }

    fun encode(r: Reading): JSONObject {
        val points = JSONArray()
        for (p in r.samples) points.put(p?.takeIf { it.isFinite() } ?: JSONObject.NULL)
        return JSONObject().put("at", r.timestamp).put("value", r.value).put("unit", r.unit)
            .put("stale", r.stale).put("points", points)
    }

    fun decode(row: JSONObject): Reading? {
        val stamp = row.optLong("at", 0L).takeIf { it > 0L } ?: return null
        val points = row.optJSONArray("points")?.takeIf { it.length() == SensorHistory.SLOTS + 1 }
        val samples = if (points == null) emptyList() else List(points.length()) {
            points.optDouble(it, Double.NaN).toFloat().takeIf { v -> v.isFinite() }
        }
        return Reading(clean(row.optString("value"), 96), clean(row.optString("unit"), 24),
            samples, row.optBoolean("stale"), stamp)
    }
}
