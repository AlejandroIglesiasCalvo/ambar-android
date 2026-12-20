package dev.ambar.widgets

import android.app.Activity
import android.app.PendingIntent
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.util.TypedValue.COMPLEX_UNIT_PX
import android.view.View
import android.widget.RemoteViews
import dev.ambar.widgets.agenda.Agenda
import dev.ambar.widgets.agenda.Appointment

/**
 * Only this part of the calendar scrolls. A small inline adapter (API 31+) reuses the
 * calendar query that built the month. It needs neither a service nor an event cache.
 */
internal fun bindDayList(
    context: Context, views: RemoteViews, model: CardData, events: List<Appointment>,
    sx: Float, sy: Float, unit: Float, top: Float, available: Float, rowHeight: Float,
    color: (Int) -> Int
) {
    val list = R.id.day_list
    val style = model.instance.style
    views.setViewVisibility(list, View.VISIBLE)
    views.setViewLayoutMargin(list, RemoteViews.MARGIN_TOP, top * sy, COMPLEX_UNIT_PX)
    views.setViewLayoutMargin(list, RemoteViews.MARGIN_LEFT, 27f * sx, COMPLEX_UNIT_PX)
    views.setViewLayoutMargin(list, RemoteViews.MARGIN_RIGHT, 25f * sx, COMPLEX_UNIT_PX)
    views.setViewLayoutHeight(list, available * sy, COMPLEX_UNIT_PX)
    val rows = RemoteViews.RemoteCollectionItems.Builder().setViewTypeCount(1).setHasStableIds(true)
    val template = Intent(context, EventActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    views.setPendingIntentTemplate(list, PendingIntent.getActivity(
        context, model.instance.id, template, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
    ))
    for (event in events) {
        val time = event.allDayRange() ?: event.time(context, model.selected)
        val title = if (!style.titles) "Ocupado" else event.title.replace('\n',' ').replace('\r',' ').ifBlank { "Sin título" }
        val row = RemoteViews(context.packageName, R.layout.appointment)
        row.setViewLayoutHeight(R.id.event_time, rowHeight * sy, COMPLEX_UNIT_PX)
        row.setViewLayoutWidth(R.id.event_time, 115f * sx, COMPLEX_UNIT_PX)
        row.setViewLayoutWidth(R.id.event_color, 5f * unit, COMPLEX_UNIT_PX)
        row.setViewLayoutHeight(R.id.event_color, 22f * unit, COMPLEX_UNIT_PX)
        row.setViewLayoutMargin(R.id.event_title, RemoteViews.MARGIN_LEFT, 13f * sx, COMPLEX_UNIT_PX)
        row.setTextViewText(R.id.event_time, time)
        row.setTextViewText(R.id.event_title, title)
        if (style.darkInk) {
            row.setTextColor(R.id.event_time, 0xff334e56.toInt())
            row.setTextColor(R.id.event_title, 0xff132c36.toInt())
        }
        val size = if (time.length >= 10) 17.2f else 19.5f
        row.setTextViewTextSize(R.id.event_time, COMPLEX_UNIT_PX, size * unit * style.scale.coerceAtMost(1.05f))
        row.setTextViewTextSize(R.id.event_title, COMPLEX_UNIT_PX, 21f * unit * style.scale)
        row.setInt(R.id.event_color, "setBackgroundColor", color(event.color))
        row.setContentDescription(R.id.appointment, "$time, $title")
        // The launcher only supplies occurrence keys to a private, fixed destination.
        // Neither the event title nor an arbitrary target URI goes into the intent.
        row.setOnClickFillInIntent(R.id.appointment, Intent()
            .putExtra("eventId", event.id).putExtra("begin", event.start)
            .putExtra("end", event.end).putExtra("allDay", event.allDay))
        val occurrence = event.id xor event.start.rotateLeft(21) xor event.end.rotateLeft(42)
        rows.addItem(occurrence, row)
    }
    views.setRemoteAdapter(list, rows.build())
    views.setScrollPosition(list, 0)
}

/** Rebuild the CalendarContract URI here, not from caller-controlled intent data. */
class EventActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        try {
            val id = intent.getLongExtra("eventId", -1)
            val begin = intent.getLongExtra("begin", Long.MIN_VALUE)
            val end = intent.getLongExtra("end", Long.MIN_VALUE)
            if (id > 0 && begin != Long.MIN_VALUE && end >= begin && Agenda.allowed(this)) {
                val occurrence = Appointment(id, begin, end, intent.getBooleanExtra("allDay", false), "", 0)
                startActivity(Agenda.detail(this, occurrence))
            }
        } catch (_: ActivityNotFoundException) {
            startActivity(Links.settings(this))
        } finally {
            finish()
        }
    }
}
