package dev.ambar.widgets.studio

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import dev.ambar.widgets.CardData
import dev.ambar.widgets.Kind
import dev.ambar.widgets.component
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.util.UUID

/**
 * The launcher supplies the new widget ID only after it accepts a pin. Keep an opaque,
 * short-lived reference to the saved revision instead of putting a design in the intent.
 */
internal object StudioPin {
    private const val PREFS = "studio_pending_pin"
    private const val LIFETIME_MS = 15 * 60_000L

    fun request(c: Context, design: Design): Boolean {
        val manager = AppWidgetManager.getInstance(c)
        if (!manager.isRequestPinAppWidgetSupported) return false
        val provider = c.component(Kind.CUSTOM)
        val nonce = UUID.randomUUID().toString()
        val before = manager.getAppWidgetIds(provider).map(Int::toString).toSet()
        // A new request supersedes a launcher dialog that may have been dismissed.
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear()
            .putString("request", nonce).putLong("time", System.currentTimeMillis())
            .putString("design", design.id).putLong("revision", design.revision)
            .putStringSet("before", before).apply()
        val target = Intent(c, StudioPinReceiver::class.java).apply {
            action = c.packageName + ".studio.PINNED"
            data = Uri.Builder().scheme("ambar-pin").authority(c.packageName).appendPath(nonce).build()
        }
        // Mutable only so the launcher can add EXTRA_APPWIDGET_ID. The destination, data URI
        // and action are fixed, and the receiving component is not exported.
        val success = PendingIntent.getBroadcast(c, 0, target,
            PendingIntent.FLAG_ONE_SHOT or PendingIntent.FLAG_MUTABLE)
        val sent = runCatching {
            val extras = Bundle().apply {
                putParcelable(AppWidgetManager.EXTRA_APPWIDGET_PREVIEW, StudioDrawing.render(
                    c, design, CardData.sample(Kind.TODAY), 313f, 166f
                ))
            }
            manager.requestPinAppWidget(provider, extras, success)
        }.getOrDefault(false)
        if (!sent) {
            success.cancel()
            c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear().apply()
        }
        return sent
    }

    /** Consume the request synchronously while the receiver still owns the callback. */
    fun consume(c: Context, intent: Intent): Ticket? {
        val uri = intent.data ?: return null
        if (intent.action != c.packageName + ".studio.PINNED" || uri.scheme != "ambar-pin" ||
            uri.authority != c.packageName || uri.pathSegments.size != 1) return null
        val prefs = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (uri.lastPathSegment != prefs.getString("request", null)) return null
        val id = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        val age = System.currentTimeMillis() - prefs.getLong("time", 0L)
        val before = prefs.getStringSet("before", emptySet()).orEmpty()
        val design = prefs.getString("design", null) ?: return null
        val revision = prefs.getLong("revision", -1)
        prefs.edit().clear().apply()
        if (age !in 0L..LIFETIME_MS || id <= 0 || id.toString() in before || revision < 0L) return null
        return Ticket(id, design, revision)
    }

    data class Ticket(val widget: Int, val design: String, val revision: Long)
}

class StudioPinReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext
        val ticket = StudioPin.consume(app, intent) ?: return
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val installed = runCatching {
                    AppWidgetManager.getInstance(app).getAppWidgetIds(app.component(Kind.CUSTOM))
                }.getOrNull() ?: return@launch
                if (ticket.widget !in installed) return@launch
                // Check both revisions in one transaction. A logout, edit or first setup
                // while the launcher was open must invalidate the original request.
                val applied = synchronized(StudioStore) {
                    val design = StudioStore.library(app).find {
                        it.id == ticket.design && it.revision == ticket.revision
                    } ?: return@synchronized false
                    StudioStore.apply(app, ticket.widget, design, 0L)
                }
                if (applied) StudioRuntime.changed(app, ticket.widget)
            } finally {
                pending.finish()
            }
        }
    }
}
