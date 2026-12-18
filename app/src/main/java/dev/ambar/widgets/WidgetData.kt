package dev.ambar.widgets

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.AlarmClock
import dev.ambar.widgets.agenda.Agenda
import dev.ambar.widgets.agenda.Appointment
import dev.ambar.widgets.home.HomeClient
import dev.ambar.widgets.home.HomeSnapshot
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.util.Locale

val spanish = Locale.forLanguageTag("es-ES")
val Kind.isCalendar get() = this == Kind.TODAY || this == Kind.MONTH
val Kind.isHome get() = this == Kind.HOME || this == Kind.WEATHER
val Kind.receiver get() = when (this) {
    Kind.TODAY -> TodayReceiver::class.java
    Kind.MONTH -> MonthReceiver::class.java
    Kind.HOME -> HomeReceiver::class.java
    Kind.CLOCK -> ClockReceiver::class.java
    Kind.WEATHER -> WeatherReceiver::class.java
}
fun Context.component(kind: Kind) = ComponentName(this, kind.receiver)

object Links {
    fun dot(context: Context): Intent {
        val app = "com.openai.chatgpt"
        if (BuildConfig.DOT_URL.isNotBlank()) {
            val link = Intent(Intent.ACTION_VIEW, Uri.parse(BuildConfig.DOT_URL))
                .addCategory(Intent.CATEGORY_BROWSABLE).setPackage(app)
            if (link.resolveActivity(context.packageManager) != null) return link
        }
        return context.packageManager.getLaunchIntentForPackage(app)
            ?: Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(app)
    }
    fun home() = Intent(Intent.ACTION_VIEW, Uri.parse(BuildConfig.HA_URL + BuildConfig.DASHBOARD_PATH))
    fun clock(context: Context): Intent =
        context.packageManager.getLaunchIntentForPackage("com.sec.android.app.clockpackage")
            ?: Intent(AlarmClock.ACTION_SHOW_ALARMS)
    fun settings(context: Context, id: Int? = null) =
        Intent(context, MainActivity::class.java).apply { if (id != null) putExtra("editWidget", id) }
}

/** Local widget configuration only. Events are never written to storage here. */
object Store {
    private fun prefs(c: Context) = c.getSharedPreferences("widget_config", Context.MODE_PRIVATE)
    fun widgets(c: Context): List<Instance> {
        val mgr = AppWidgetManager.getInstance(c)
        return Kind.entries.flatMap { kind ->
            mgr.getAppWidgetIds(c.component(kind)).map { id -> Instance(id, kind, style(c, id)) }
        }
    }
    private fun style(c: Context, id: Int) = with(prefs(c)) {
        val default = Style()
        Style(
            getInt("$id.opacity", default.opacity).coerceIn(55, 100),
            getFloat("$id.scale", default.scale).coerceIn(.85f, 1.15f),
            getInt("$id.accent", default.accent), getBoolean("$id.titles", true),
            getBoolean("$id.details", true)
        )
    }
    fun save(c: Context, instance: Instance) {
        val (id, _, style) = instance
        prefs(c).edit().putInt("$id.opacity", style.opacity).putFloat("$id.scale", style.scale)
            .putInt("$id.accent", style.accent).putBoolean("$id.titles", style.titles)
            .putBoolean("$id.details", style.details).apply()
    }
    fun select(c: Context, id: Int, date: LocalDate) {
        prefs(c).edit().putLong("$id.day", date.toEpochDay())
            .putLong("$id.setAt", LocalDate.now().toEpochDay()).apply()
    }
    fun selected(c: Context, id: Int, today: LocalDate): LocalDate = with(prefs(c)) {
        if (getLong("$id.setAt", -1L) != today.toEpochDay()) today
        else LocalDate.ofEpochDay(getLong("$id.day", today.toEpochDay()))
    }
    fun delete(c: Context, id: Int) {
        val p = prefs(c)
        val edit = p.edit()
        p.all.keys.filter { it.startsWith("$id.") }.forEach { edit.remove(it) }
        edit.apply()
    }
}

data class CalendarRange(val first: LocalDate, val rows: Int) {
    val last: LocalDate get() = first.plusDays(rows * 7L - 1L)
    companion object {
        fun of(selected: LocalDate, month: Boolean): CalendarRange {
            val base = if (month) selected.withDayOfMonth(1) else selected
            val offset = base.dayOfWeek.value - 1
            val count = if (month) (offset + base.lengthOfMonth() + 6) / 7 else 1
            return CalendarRange(base.minusDays(offset.toLong()), count)
        }
        fun shift(date: LocalDate, offset: Long): LocalDate {
            val dest = YearMonth.from(date).plusMonths(offset)
            return dest.atDay(minOf(date.dayOfMonth, dest.lengthOfMonth()))
        }
    }
}

data class CardData(
    val instance: Instance, val selected: LocalDate, val today: LocalDate,
    val events: Map<LocalDate, List<Appointment>> = emptyMap(),
    val granted: Boolean = false, val linked: Boolean = false,
    val home: HomeSnapshot = HomeSnapshot(), val preview: Boolean = false,
    val error: Boolean = false
) {
    /** Fill gaps in the compact Today widget with clearly dated upcoming appointments. */
    fun upcoming(limit: Int): List<Pair<LocalDate, Appointment>> {
        val window = if (instance.kind == Kind.TODAY && selected == today) 0..7 else 0..0
        return window.asSequence().map { selected.plusDays(it.toLong()) }
            .flatMap { day -> events[day].orEmpty().asSequence().map { day to it } }
            .distinctBy { (_, event) -> Triple(event.id, event.start, event.end) }
            .take(limit).toList()
    }

    companion object {
        fun load(c: Context, item: Instance): CardData {
            val today = LocalDate.now()
            val date = Store.selected(c, item.id, today)
            if (item.kind.isHome) {
                val linked = HomeClient.linked(c)
                return CardData(item, date, today, linked = linked,
                    home = if (linked) HomeClient.snapshot(c) else HomeSnapshot())
            }
            if (!item.kind.isCalendar || !Agenda.allowed(c)) return CardData(item, date, today)
            val range = CalendarRange.of(date, item.kind == Kind.MONTH)
            val through = if (item.kind == Kind.TODAY && date == today) today.plusDays(7) else range.last
            val events = runCatching { Agenda.read(c, range.first, through) }
            return CardData(item, date, today, events.getOrDefault(emptyMap()), granted = true,
                error = events.isFailure)
        }

        /** Synthetic data for the system widget picker only. */
        fun sample(kind: Kind): CardData {
            val date = LocalDate.of(2026, 12, 18)
            fun slot(day: Int, hour: Int, name: String, color: Int): Appointment {
                val start = date.withDayOfMonth(day).atTime(hour, if (hour == 20) 15 else 30)
                    .atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
                return Appointment(start, start, start + 3600000, false, name, color)
            }
            val a = 0xfff2bb72.toInt()
            val b = 0xff89d0be.toInt()
            val v = 0xffbeabed.toInt()
            val events = listOf(1,3,5,7,9,10,12,14,15,16,19,21,23,24,26,29,31).associate {
                date.withDayOfMonth(it) to listOf(slot(it,11,"Cita",listOf(a,b,v)[it%3]))
            } + (date to listOf(slot(18,10,"Revisión de diseño",a),
                slot(18,17,"Partido de pádel",b),slot(18,20,"Concierto acústico",v)))
            return CardData(Instance(-1, kind), date, date, events, true, true,
                HomeSnapshot(13.0,428.0,6.4,2,"En la base","Nubes y claros",
                    "Mañana · 8° a 15°",0,System.currentTimeMillis(),false), true)
        }
    }
}
