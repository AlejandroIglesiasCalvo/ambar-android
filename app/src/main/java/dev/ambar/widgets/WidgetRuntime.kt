package dev.ambar.widgets

import android.appwidget.AppWidgetManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.CalendarContract
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.LocalSize
import androidx.glance.appwidget.AndroidRemoteViews
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.provideContent
import androidx.glance.layout.fillMaxSize
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import dev.ambar.widgets.agenda.Agenda
import dev.ambar.widgets.home.HomeClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.util.concurrent.TimeUnit

private val revisions = MutableStateFlow<Map<Int, Long>>(emptyMap())

class AmbarWidget(private val kind: Kind) : GlanceAppWidget() {
    override val sizeMode = SizeMode.Exact
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val widgetId = GlanceAppWidgetManager(context).getAppWidgetId(id)
        fun data(): CardData {
            val item = Store.widgets(context).find { it.id == widgetId } ?: Instance(widgetId, kind)
            return CardData.load(context, item)
        }
        val initial = data()
        val updates = revisions.map { it[widgetId] ?: 0L }
        val cards = kotlinx.coroutines.flow.flow {
            var last: Long? = null
            updates.collect { revision ->
                if (revision != last) {
                    emit(if (last == null && revision == 0L) initial else data())
                    last = revision
                }
            }
        }.flowOn(Dispatchers.IO)
        provideContent {
            val model by cards.collectAsState(initial)
            val size = LocalSize.current
            val remote = remember(model, size) {
                WidgetDrawing.render(context, model, size.width.value, size.height.value)
            }
            AndroidRemoteViews(remote, GlanceModifier.fillMaxSize())
        }
    }
}

abstract class AmbarReceiver(val kind: Kind) : GlanceAppWidgetReceiver() {
    override val glanceAppWidget = AmbarWidget(kind)
    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        super.onUpdate(context, appWidgetManager, appWidgetIds)
        Tasks.sync(context)
        if (kind.isHome && HomeClient.linked(context) && HomeClient.snapshot(context).stale) {
            Tasks.requestHome(context)
        }
    }
    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        super.onDeleted(context, appWidgetIds)
        appWidgetIds.forEach { Store.delete(context, it) }
        revisions.update { it - appWidgetIds.toSet() }
        Tasks.sync(context, appWidgetIds.toSet())
    }
    override fun onDisabled(context: Context) {
        super.onDisabled(context)
        Tasks.sync(context)
    }
}
class TodayReceiver : AmbarReceiver(Kind.TODAY)
class MonthReceiver : AmbarReceiver(Kind.MONTH)
class ClockReceiver : AmbarReceiver(Kind.CLOCK)
class HomeReceiver : AmbarReceiver(Kind.HOME)
class WeatherReceiver : AmbarReceiver(Kind.WEATHER)

object Tasks {
    private const val HOUSE_JOB = "house.periodic"
    private const val HOUSE_ONCE = "house.once"
    private const val EVENTS = "events.changes"
    private const val EVENT_JOB = "events.clock"
    fun sync(c: Context, exclude: Set<Int> = emptySet()) {
        val widgets = Store.widgets(c).filterNot { it.id in exclude }
        val work = WorkManager.getInstance(c)
        if (widgets.any { it.kind.isCalendar } && Agenda.allowed(c)) {
            observe(c)
            work.enqueueUniquePeriodicWork(EVENT_JOB, ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<CalendarWorker>(30, TimeUnit.MINUTES)
                    .setInitialDelay(30, TimeUnit.MINUTES).build())
        } else {
            work.cancelUniqueWork(EVENT_JOB)
            work.cancelUniqueWork(EVENTS)
        }
        if (widgets.any { it.kind.isHome } && HomeClient.linked(c)) {
            work.enqueueUniquePeriodicWork(HOUSE_JOB, ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<HomeWorker>(30, TimeUnit.MINUTES)
                    .setInitialDelay(30, TimeUnit.MINUTES).build())
        } else {
            work.cancelUniqueWork(HOUSE_JOB)
            work.cancelUniqueWork(HOUSE_ONCE)
        }
    }

    fun observe(c: Context, next: Boolean = false) {
        if (!Agenda.allowed(c) || Store.widgets(c).none { it.kind.isCalendar }) return
        val constraint = Constraints.Builder()
            .addContentUriTrigger(CalendarContract.CONTENT_URI, true)
            .setTriggerContentUpdateDelay(2, TimeUnit.SECONDS)
            .setTriggerContentMaxDelay(20, TimeUnit.SECONDS)
            .build()
        WorkManager.getInstance(c).enqueueUniqueWork(EVENTS,
            if (next) ExistingWorkPolicy.APPEND_OR_REPLACE else ExistingWorkPolicy.KEEP,
            OneTimeWorkRequestBuilder<ChangeWorker>().setConstraints(constraint).build())
    }
    fun requestHome(c: Context) {
        WorkManager.getInstance(c).enqueueUniqueWork(HOUSE_ONCE, ExistingWorkPolicy.KEEP,
            OneTimeWorkRequestBuilder<HomeWorker>().build())
    }
    suspend fun redraw(c: Context, filter: (Instance) -> Boolean = { true }) {
        val manager = GlanceAppWidgetManager(c)
        val items = Store.widgets(c).filter(filter)
        if (items.isEmpty()) return
        revisions.update { source -> source.toMutableMap().also { out ->
            items.forEach { out[it.id] = (out[it.id] ?: 0) + 1L }
        } }
        items.forEach { item ->
            val id = runCatching { manager.getGlanceIdBy(item.id) }.getOrNull() ?: return@forEach
            AmbarWidget(item.kind).update(c, id)
        }
    }
}

class HomeWorker(c: Context, args: WorkerParameters) : CoroutineWorker(c, args) {
    override suspend fun doWork(): Result {
        val c = applicationContext
        if (Store.widgets(c).none { it.kind.isHome } || !HomeClient.linked(c)) {
            Tasks.sync(c)
            return Result.success()
        }
        HomeClient.refresh(c)
        Tasks.redraw(c) { it.kind.isHome }
        return Result.success()
    }
}
class CalendarWorker(c: Context, args: WorkerParameters) : CoroutineWorker(c, args) {
    override suspend fun doWork(): Result {
        Tasks.redraw(applicationContext) { it.kind.isCalendar }
        Tasks.sync(applicationContext)
        return Result.success()
    }
}
class ChangeWorker(c: Context, args: WorkerParameters) : CoroutineWorker(c, args) {
    override suspend fun doWork(): Result {
        Tasks.observe(applicationContext, next = true)
        Tasks.redraw(applicationContext) { it.kind.isCalendar }
        return Result.success()
    }
}
private fun BroadcastReceiver.runShort(action: suspend () -> Unit) {
    val result = goAsync()
    CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
        try { action() } finally { result.finish() }
    }
}

class Changes : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val c = context.applicationContext
        if (Store.widgets(c).isEmpty()) return
        runShort {
            Tasks.sync(c)
            Tasks.redraw(c) {
                intent.action != Intent.ACTION_PROVIDER_CHANGED || it.kind.isCalendar
            }
        }
    }
}
class WidgetAction : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val c = context.applicationContext
        val id = intent.getIntExtra("widget", -1)
        val current = Store.widgets(c).firstOrNull { it.id == id } ?: return
        if (current.kind.isHome && intent.action == "refresh") {
            Tasks.requestHome(c)
        } else if (current.kind.isCalendar && intent.action == "select") {
            val day = intent.getLongExtra("day", Long.MAX_VALUE)
            if (day !in -365243..3652424) return
            Store.select(c, id, LocalDate.ofEpochDay(day))
            runShort { Tasks.redraw(c) { it.id == id } }
        }
    }
}
