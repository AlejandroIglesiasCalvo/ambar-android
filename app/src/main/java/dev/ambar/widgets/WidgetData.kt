package dev.ambar.widgets

import dev.ambar.widgets.studio.StudioRuntime
import dev.ambar.widgets.studio.StudioStore
import android.appwidget.AppWidgetManager
import dev.ambar.widgets.weather.LocalWeather
import dev.ambar.widgets.weather.WeatherRuntime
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
val Kind.isLock get() = this == Kind.LOCK_AGENDA || this == Kind.LOCK_CLOCK
val Kind.isCalendar get() = this == Kind.TODAY || this == Kind.MONTH || this == Kind.LOCK_AGENDA
val Kind.isHome get() = this == Kind.HOME
val Kind.hasWeather get() = this == Kind.WEATHER || this == Kind.LOCK_CLOCK || isHome
val Kind.receiver get() = when (this) {
    Kind.CUSTOM -> CustomReceiver::class.java
    Kind.TODAY -> TodayReceiver::class.java
    Kind.MONTH -> MonthReceiver::class.java
    Kind.HOME -> HomeReceiver::class.java
    Kind.CLOCK -> ClockReceiver::class.java
    Kind.WEATHER -> WeatherReceiver::class.java
    Kind.LOCK_CLOCK -> LockClockReceiver::class.java
    Kind.LOCK_AGENDA -> LockAgendaReceiver::class.java
}
fun Context.component(kind: Kind) = ComponentName(this, kind.receiver)

object Links {
    private const val CHAT = "com.openai.chatgpt"
    private const val COMPANION = "io.homeassistant.companion.android"

    fun dot(context: Context): Intent {
        val url = Connections.read(context)["DOT_URL"]
        if (url.isNotEmpty()) {
            val link = Intent(Intent.ACTION_VIEW, Uri.parse(url))
                .addCategory(Intent.CATEGORY_BROWSABLE).setPackage(CHAT)
            if (link.resolveActivity(context.packageManager) != null) return link
        }
        return context.packageManager.getLaunchIntentForPackage(CHAT)
            ?: settings(context).putExtra("missingChat", true)
    }

    fun home(context: Context): Intent {
        val config = Connections.read(context)
        if (!config.ready) return settings(context)
        val path = config["DASHBOARD_PATH"]
        val manager = context.packageManager
        if (path.isNotEmpty()) {
            val native = Intent(Intent.ACTION_VIEW, Uri.parse("homeassistant://navigate$path"))
                .addCategory(Intent.CATEGORY_BROWSABLE).setPackage(COMPANION)
            if (native.resolveActivity(manager) != null) return native
        } else manager.getLaunchIntentForPackage(COMPANION)?.let { return it }
        return Intent(Intent.ACTION_VIEW, Uri.parse(config["HA_URL"] + path))
    }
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
            mgr.getAppWidgetIds(c.component(kind)).map { id ->
                // Read the host size for this particular instance, not the current display.
                // Both calendars are refreshed while the other screen is folded away.
                val options = if (kind == Kind.MONTH) mgr.getAppWidgetOptions(id) else null
                val inner = options?.let {
                    val width = it.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH)
                    val height = it.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT)
                    if (width > 0 && height > 0) isInnerMonth(width, height) else null
                }
                Instance(id, kind, style(c, id, kind, inner), inner)
            }
        }
    }
    private fun style(c: Context, id: Int, kind: Kind, inner: Boolean?) = with(prefs(c)) {
        val default = if (inner == true) Style(opacity = 80) else kind.defaultStyle()
        StudioStore.classic(c, id, Style(
            getInt("$id.opacity", default.opacity).coerceIn(if (kind.isLock) 0 else 55, 100),
            getFloat("$id.scale", default.scale).coerceIn(.85f, 1.15f),
            getInt("$id.accent", default.accent), getBoolean("$id.titles", true),
            getBoolean("$id.details", true), getBoolean("$id.showClock", true),
            getBoolean("$id.darkInk", false), getBoolean("$id.pageButtons", false)
        ))
    }
    fun save(c: Context, instance: Instance) {
        val (id, _, style) = instance
        prefs(c).edit().putInt("$id.opacity", style.opacity).putFloat("$id.scale", style.scale)
            .putInt("$id.accent", style.accent).putBoolean("$id.titles", style.titles)
            .putBoolean("$id.details", style.details).putBoolean("$id.showClock", style.showClock)
            .putBoolean("$id.darkInk", style.darkInk).putBoolean("$id.pageButtons", style.pageButtons).apply()
        StudioStore.nativeSaved(c, id)
    }
    /** Visibility is a local choice. Changing it does not overwrite the layout or its undo slot. */
    fun visibility(c: Context, id: Int, titles: Boolean, details: Boolean): Boolean =
        prefs(c).edit().putBoolean("$id.titles", titles).putBoolean("$id.details", details).commit()

    fun select(c: Context, id: Int, date: LocalDate) {
        prefs(c).edit().putLong("$id.day", date.toEpochDay())
            .putLong("$id.setAt", LocalDate.now().toEpochDay()).apply()
    }
    fun returnToToday(c: Context, id: Int) {
        // Drop the override. The next render resolves today in the phone's current time zone.
        prefs(c).edit().remove("$id.day").remove("$id.setAt").apply()
    }
    fun selected(c: Context, id: Int, today: LocalDate): LocalDate = with(prefs(c)) {
        if (getLong("$id.setAt", -1L) != today.toEpochDay()) today
        else LocalDate.ofEpochDay(getLong("$id.day", today.toEpochDay()))
    }
    fun delete(c: Context, id: Int) {
        StudioStore.delete(c, id)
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
    val error: Boolean = false,
    val refreshing: Boolean = false,
    val localWeather: LocalWeather = LocalWeather()
) {
    /** The month shows the complete selected day, including appointments that have already ended. */
    fun dayAppointments(): List<Appointment> =
        dev.ambar.widgets.agenda.AgendaLogic.distinct(events[selected].orEmpty().filterNot { it.dotOnly })

    /** Fill gaps in the compact Today widget with clearly dated upcoming appointments. */
    fun upcoming(limit: Int): List<Pair<LocalDate, Appointment>> {
        val window = if (instance.kind == Kind.TODAY && selected == today) 0..7 else 0..0
        return window.asSequence().map { selected.plusDays(it.toLong()) }
            .flatMap { day -> events[day].orEmpty().asSequence().filterNot { it.dotOnly }.map { day to it } }
            .distinctBy { (_, event) -> Triple(event.id, event.start, event.end) }
            .take(limit).toList()
    }

    companion object {
        fun load(c: Context, item: Instance): CardData {
            StudioRuntime.design(c, item)?.let { return StudioRuntime.load(c, item, it) }
            val today = LocalDate.now()
            val date = Store.selected(c, item.id, today)
            if (item.kind == Kind.WEATHER || item.kind == Kind.LOCK_CLOCK) {
                return CardData(item, date, today, localWeather = WeatherRuntime.snapshot(c))
            }
            if (item.kind.isHome) {
                val linked = HomeClient.linked(c)
                return CardData(item, date, today, linked = linked, refreshing = Tasks.manualRefresh,
                    home = if (linked) HomeClient.snapshot(c) else HomeSnapshot(),
                    localWeather = WeatherRuntime.snapshot(c))
            }
            if (!item.kind.isCalendar || !Agenda.allowed(c)) return CardData(item, date, today)
            if (item.kind == Kind.LOCK_AGENDA) {
                val rows = runCatching {
                    Agenda.read(
                        c,
                        today,
                        today,
                        includeFinishedToday = true,
                        includePlace = item.style.titles && item.style.details
                    )
                }
                return CardData(item, today, today, rows.getOrDefault(emptyMap()), granted = true, error = rows.isFailure)
            }
            val range = CalendarRange.of(date, item.kind == Kind.MONTH)
            val through = if (item.kind == Kind.TODAY && date == today) today.plusDays(7) else range.last
            val events = runCatching {
                Agenda.read(c, range.first, through, includeFinishedToday = item.kind == Kind.MONTH)
            }
            return CardData(item, date, today, events.getOrDefault(emptyMap()), granted = true,
                error = events.isFailure)
        }

        /** Synthetic data for the widget picker and local style previews only. */
        fun sample(kind: Kind): CardData {
            val date = LocalDate.of(2035, 5, 18)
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
            } + (date to listOf(slot(18,10,"Taller de dibujo",a),
                slot(18,17,"Club de lectura",b),slot(18,20,"Cine de verano",v)))
            val sampleEvents = if (kind == Kind.MONTH || kind == Kind.LOCK_AGENDA) {
                val start = date.withDayOfMonth(14).atStartOfDay(java.time.ZoneOffset.UTC)
                val shift = Appointment(-100, start.toInstant().toEpochMilli(),
                    start.plusDays(7).toInstant().toEpochMilli(), true, "Festival", b)
                events + (14..20).associate { n ->
                    val d = date.withDayOfMonth(n)
                    d to listOf(shift) + events[d].orEmpty()
                }
            } else events
            return CardData(Instance(-1, kind), date, date, sampleEvents, true, true,
                HomeSnapshot(18.0,350.0,5.5,2,"En la base","Nubes y claros",
                    "Mañana · 12° a 20°",0,System.currentTimeMillis(),false,
                    details = dev.ambar.widgets.home.HouseReadings(150.0,8.0,100.0,25.0,50.0,
                        75,90,60,date.atTime(9,0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli())), true,
                localWeather = LocalWeather("Previsión", 18.0, "Nubes y claros", 75,
                    "Mañana · 12° a 20°", System.currentTimeMillis(), ""))
        }
    }
}
