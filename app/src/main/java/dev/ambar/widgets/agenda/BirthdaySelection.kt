package dev.ambar.widgets.agenda

import android.content.Context
import dev.ambar.widgets.home.EncryptedStore
import org.json.JSONArray
import org.json.JSONObject

/** Only opaque selection tokens are persisted. Titles, calendar labels and dates stay in memory. */
internal object BirthdaySelection {
    private val vault = EncryptedStore("ambar_birthday_choices", "dev.ambar.widgets.birthdays.v1")

    @Synchronized fun read(context: Context): Set<String>? {
        val payload = vault.load(context) ?: return null
        val tokens = payload.optJSONArray("dots") ?: return emptySet()
        return buildSet {
            for (i in 0 until tokens.length()) tokens.optString(i).takeIf { it.isNotBlank() }?.let { add(it) }
        }
    }

    /** A null key is an explicit reset, including entries no longer exposed by the provider. */
    @Synchronized fun update(context: Context, key: BirthdayKey?, enabled: Boolean): Set<String>? {
        val next = if (key == null) emptySet() else {
            val current = read(context) ?: return null
            if (enabled) current + key.token else current - key.token
        }
        val payload = JSONObject().put("dots", JSONArray(next.toList()))
        return next.takeIf { vault.save(context, payload) }
    }
}
