package dev.ambar.widgets.studio

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.RemoteViews
import dev.ambar.widgets.*
import dev.ambar.widgets.agenda.Agenda
import dev.ambar.widgets.home.HomeClient
import dev.ambar.widgets.home.HomeSnapshot
import dev.ambar.widgets.weather.LocalWeather
import dev.ambar.widgets.weather.WeatherActivity
import dev.ambar.widgets.weather.WeatherRuntime
import kotlinx.coroutines.*
import java.time.LocalDate

/** One dependency graph for both widget hosts. No work is scheduled for a library draft. */
internal object StudioRuntime {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val starter by lazy { Presets.forKind(Kind.CUSTOM) }

    fun design(c: Context, item: Instance): Design? =
        (if (item.id > 0) StudioStore.get(c, item.id) else null)
            ?: starter.takeIf { item.kind == Kind.CUSTOM }

    fun calendar(c: Context, item: Instance): Boolean =
        design(c, item)?.has(Part.AGENDA, Part.MONTH) ?: item.kind.isCalendar

    fun weather(c: Context, item: Instance): Boolean =
        design(c, item)?.has(Part.WEATHER, Part.FORECAST)
            ?: (item.kind == Kind.WEATHER || item.kind == Kind.LOCK_CLOCK ||
                (item.kind.isHome && HomeClient.linked(c)))

    fun builtInHome(c: Context, item: Instance): Boolean =
        design(c, item)?.has(Part.POWER, Part.ENERGY) ?: item.kind.isHome

    fun home(c: Context, item: Instance): Boolean {
        val design = design(c, item) ?: return item.kind.isHome
        return design.has(Part.ENERGY, Part.POWER) || design.blocks().any {
            it.part in listOf(Part.GRAPH, Part.SENSOR, Part.GAUGE) && it.binding != null
        }
    }

    fun batteries(c: Context, item: Instance): Boolean =
        item.style.details && (design(c, item)?.has(Part.ACCESSORIES) ?: (item.kind == Kind.LOCK_AGENDA))

    fun clock(c: Context, item: Instance) = design(c, item)?.has(Part.DATE, Part.CLOCK) == true

    /** Discard variants that are only saved in the editor. Host sizes can include both rotations. */
    fun displayed(c: Context, item: Instance): List<Block> {
        val design = design(c, item) ?: return emptyList()
        val options = android.appwidget.AppWidgetManager.getInstance(c).getAppWidgetOptions(item.id)
        return LockTasks.sizes(item.kind, options).map { design.layout(it.width) }
            .distinct().flatMap { it.blocks }
    }

    fun resized(c: Context, id: Int) {
        val d = StudioStore.get(c, id) ?: return
        if (!d.has(Part.GRAPH, Part.GAUGE, Part.SENSOR)) return
        val app = c.applicationContext
        scope.launch {
            val item = Store.widgets(app).firstOrNull { it.id == id } ?: return@launch
            if (HomeClient.linked(app) && displayed(app, item).any {
                    it.binding != null && it.part in listOf(Part.GRAPH, Part.SENSOR, Part.GAUGE)
                }) Tasks.requestHome(app)
        }
    }

    fun changed(c: Context, id: Int) {
        val app = c.applicationContext
        scope.launch {
            val item = Store.widgets(app).firstOrNull { it.id == id } ?: return@launch
            Tasks.sync(app)
            Tasks.redraw(app) { it.id == id }
            if (home(app, item) && HomeClient.linked(app)) Tasks.requestHome(app, true)
            if (batteries(app, item)) LockTasks.accessoriesChanged(app)
        }
    }

    fun load(c: Context, item: Instance, design: Design): CardData {
        val today = LocalDate.now()
        val monthly = design.has(Part.MONTH)
        val day = if (monthly) Store.selected(c, item.id, today) else today
        val allowed = (monthly || design.has(Part.AGENDA)) && Agenda.allowed(c)
        val events = runCatching {
            if (!allowed) emptyMap() else {
                val range = CalendarRange.of(day, monthly)
                Agenda.read(c, if (monthly) range.first else today,
                    if (monthly) range.last else today.plusDays(7),
                    includeFinishedToday = monthly, includePlace = false)
            }
        }
        val linked = design.has(Part.ENERGY, Part.POWER, Part.HOME, Part.GRAPH, Part.GAUGE,
            Part.ACTION, Part.SENSOR) && HomeClient.linked(c)
        return CardData(
            item, day, today, events.getOrDefault(emptyMap()), granted = allowed,
            linked = linked, error = events.isFailure, refreshing = Tasks.manualRefresh,
            home = if (linked && design.has(Part.ENERGY, Part.POWER)) HomeClient.snapshot(c) else HomeSnapshot(),
            localWeather = if (design.has(Part.WEATHER, Part.FORECAST)) WeatherRuntime.snapshot(c) else LocalWeather()
        )
    }

    fun views(c: Context, item: Instance, options: Bundle, design: Design, data: CardData): RemoteViews {
        val sizes = LockTasks.sizes(item.kind, options)
        val rendered = sizes.associateWith { size ->
            StudioDrawing.render(c, design, data, size.width, size.height)
        }
        return if (rendered.size == 1) rendered.values.first() else RemoteViews(rendered)
    }

    /** A null date follows the device's current day, even when the host reuses yesterday's view. */
    fun tapDay(c: Context, data: CardData, design: Design, block: Block, day: LocalDate?): PendingIntent? {
        val id = data.instance.id
        if (id <= 0 || data.preview || block.part != Part.MONTH) return null
        val pick = Intent(c, WidgetAction::class.java)
            .setAction(if (day == null) WidgetAction.RETURN_TODAY else "select")
            .setIdentifier("day/$id/${design.revision}/${block.key}/${day?.toEpochDay() ?: "today"}")
            .putExtra("widget", id)
            .putExtra("revision", design.revision).addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
        if (day != null) pick.putExtra("day", day.toEpochDay())
        return PendingIntent.getBroadcast(c, 0, pick,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    fun tap(c: Context, data: CardData, design: Design, block: Block): PendingIntent? {
        val id = data.instance.id
        if (data.preview || id <= 0) return null
        val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        val code = "$id/${design.revision}/${block.key}/${block.part}".hashCode()
        val edit = Intent(c, StudioActivity::class.java).putExtra("widget", id)
        val intent = when (block.part) {
            Part.ACTION -> return if (block.binding == null) null else ControlActivity.pending(c, id, design, block)
            Part.DOT -> Links.dot(c)
            Part.CLOCK -> Links.clock(c)
            Part.DATE, Part.MONTH, Part.AGENDA -> Agenda.open(c, data.selected)
            Part.WEATHER, Part.FORECAST -> WeatherActivity.intent(c)
            Part.HOME, Part.ENERGY, Part.POWER -> Links.home(c)
            Part.SENSOR, Part.GRAPH, Part.GAUGE -> if (block.binding == null) edit else Links.home(c)
            Part.REFRESH -> return PendingIntent.getBroadcast(c, code,
                Intent(c, WidgetAction::class.java).setAction("studio.refresh").putExtra("widget", id)
                    .addFlags(Intent.FLAG_RECEIVER_FOREGROUND), flags)
            Part.SETTINGS -> edit
            Part.ACCESSORIES, Part.TEXT -> return null
        }
        return PendingIntent.getActivity(c, code, intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), flags)
    }

    suspend fun refreshFromTap(c: Context, item: Instance) {
        val d = design(c, item) ?: return
        if (!d.has(Part.REFRESH)) return
        if (home(c, item) && HomeClient.linked(c)) Tasks.requestHome(c, true)
        if (batteries(c, item)) LockTasks.accessoriesChanged(c)
        if (weather(c, item) && WeatherRuntime.automatic(c)) {
            withTimeoutOrNull(7_500L) { WeatherRuntime.refresh(c) }
            WeatherRuntime.redraw(c)
        }
        Tasks.redraw(c) { it.id == item.id }
    }
}
