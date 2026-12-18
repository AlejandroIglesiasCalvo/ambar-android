package dev.ambar.widgets

import android.appwidget.AppWidgetManager
import dev.ambar.widgets.weather.WeatherRuntime
import android.appwidget.AppWidgetProvider
import android.os.Bundle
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
import androidx.work.BackoffPolicy
import androidx.work.NetworkType
import androidx.work.OutOfQuotaPolicy
import androidx.work.workDataOf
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
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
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
/**
 * One UI requires setRemoteAdapter to run on the root AppWidgetHostView. Glance's
 * AndroidRemoteViews wrapper inserts another parent and the launcher drops the rows.
 * Keep the same component and IDs, but publish the entire monthly panel directly.
 */
class MonthReceiver : DirectReceiver()
class LockClockReceiver : DirectReceiver()
class LockAgendaReceiver : DirectReceiver()

abstract class DirectReceiver : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        Tasks.sync(context)
        runShort { Tasks.redraw(context.applicationContext) { it.id in ids } }
        if (this is LockAgendaReceiver && dev.ambar.widgets.accessories.Accessories.enabled(context)) {
            LockTasks.accessoriesChanged(context)
        }
    }
    override fun onAppWidgetOptionsChanged(
        context: Context, manager: AppWidgetManager, id: Int, options: Bundle
    ) {
        runShort { Tasks.redraw(context.applicationContext) { it.id == id } }
    }
    override fun onDeleted(context: Context, ids: IntArray) {
        ids.forEach { Store.delete(context, it) }
        Tasks.sync(context, ids.toSet())
    }
    override fun onDisabled(context: Context) = Tasks.sync(context)
}
class ClockReceiver : AmbarReceiver(Kind.CLOCK)
class HomeReceiver : AmbarReceiver(Kind.HOME)
class WeatherReceiver : AmbarReceiver(Kind.WEATHER)

object Tasks {
    private val monthLock = Mutex()
    private const val HOUSE_JOB = "house.periodic"
    private const val HOUSE_ONCE = "house.once"
    private const val HOUSE_TAP = "house.tap"
    private val network = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
    @Volatile var manualRefresh = false
        internal set
    private const val EVENTS = "events.changes"
    private const val EVENT_JOB = "events.clock"
    fun sync(c: Context, exclude: Set<Int> = emptySet(), migrate: Boolean = false) {
        val widgets = Store.widgets(c).filterNot { it.id in exclude }
        val work = WorkManager.getInstance(c)
        LockTasks.sync(c, widgets)
        WeatherRuntime.sync(c, widgets.any { it.kind == Kind.WEATHER || it.kind == Kind.LOCK_CLOCK } ||
            (widgets.any { it.kind.isHome } && HomeClient.linked(c)))
        val calendar = widgets.any { it.kind.isCalendar } && Agenda.allowed(c)
        if (calendar) observe(c) else work.cancelUniqueWork(EVENTS)
        if (calendar || LockTasks.needsAccessories(c, widgets)) {
            work.enqueueUniquePeriodicWork(EVENT_JOB, ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<CalendarWorker>(30, TimeUnit.MINUTES)
                    .setInitialDelay(30, TimeUnit.MINUTES).build())
        } else {
            work.cancelUniqueWork(EVENT_JOB)
        }
        if (widgets.any { it.kind.isHome } && HomeClient.linked(c) && Connections.read(c).ready) {
            val policy = if (migrate) ExistingPeriodicWorkPolicy.UPDATE else ExistingPeriodicWorkPolicy.KEEP
            work.enqueueUniquePeriodicWork(HOUSE_JOB, policy,
                PeriodicWorkRequestBuilder<HomeWorker>(30, TimeUnit.MINUTES)
                    .setConstraints(network)
                    .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 5, TimeUnit.MINUTES)
                    .build())
        } else {
            work.cancelUniqueWork(HOUSE_JOB)
            work.cancelUniqueWork(HOUSE_ONCE)
            work.cancelUniqueWork(HOUSE_TAP)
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
    fun requestHome(c: Context, fromTap: Boolean = false) {
        val request = OneTimeWorkRequestBuilder<HomeWorker>()
            .setInputData(workDataOf(HomeWorker.FROM_TAP to fromTap))
            .setConstraints(network)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 5, TimeUnit.MINUTES)
        if (fromTap) request.setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
        // An explicit new tap can supersede an earlier failed tap waiting for backoff.
        // Keeping an already-running request prevents rapid taps from restarting its HTTP calls.
        val policy = if (fromTap && !manualRefresh) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP
        WorkManager.getInstance(c).enqueueUniqueWork(
            if (fromTap) HOUSE_TAP else HOUSE_ONCE, policy, request.build())
    }
    suspend fun redraw(c: Context, filter: (Instance) -> Boolean = { true }) {
        val manager = GlanceAppWidgetManager(c)
        val items = Store.widgets(c).filter(filter)
        if (items.isEmpty()) return
        val (locks, home) = items.partition { it.kind.isLock }
        if (locks.isNotEmpty()) LockTasks.redraw(c, locks)
        val (months, others) = home.partition { it.kind == Kind.MONTH }
        if (months.isNotEmpty()) withContext(Dispatchers.IO) {
            monthLock.withLock {
                // Use each widget's own host dimensions even when its display is folded.
                val host = AppWidgetManager.getInstance(c)
                val current = Store.widgets(c).associateBy { it.id }
                for (id in months.map { it.id }) {
                    val item = current[id]?.takeIf { it.kind == Kind.MONTH } ?: continue
                    val options = host.getAppWidgetOptions(id)
                    val w = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH)
                    val h = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT)
                    val view = WidgetDrawing.render(c, CardData.load(c, item), w.toFloat(), h.toFloat())
                    host.updateAppWidget(id, view)
                }
            }
        }
        if (others.isEmpty()) return
        revisions.update { source -> source.toMutableMap().also { out ->
            others.forEach { out[it.id] = (out[it.id] ?: 0) + 1L }
        } }
        others.forEach { item ->
            val id = runCatching { manager.getGlanceIdBy(item.id) }.getOrNull() ?: return@forEach
            AmbarWidget(item.kind).update(c, id)
        }
    }
}

class HomeWorker(c: Context, args: WorkerParameters) : CoroutineWorker(c, args) {
    companion object { const val FROM_TAP = "user_requested" }
    override suspend fun doWork(): Result {
        val c = applicationContext
        if (Store.widgets(c).none { it.kind.isHome } || !HomeClient.linked(c) || !Connections.read(c).ready) {
            Tasks.sync(c)
            return Result.success()
        }
        val manual = inputData.getBoolean(FROM_TAP, false)
        val success = try {
            if (manual) {
                Tasks.manualRefresh = true
                Tasks.redraw(c) { it.kind.isHome }
            }
            HomeClient.refresh(c, minimumAgeMs = if (manual) 3_000L else 10 * 60_000L)
        } finally {
            if (manual) Tasks.manualRefresh = false
            Tasks.redraw(c) { it.kind.isHome }
        }
        // A failed HTTP exchange is not a successful sync. Keep the last reading and
        // let Android retry with backoff, capped at two retries per scheduled cycle.
        return when {
            success -> Result.success()
            runAttemptCount < 2 -> Result.retry()
            else -> Result.failure()
        }
    }
}
class CalendarWorker(c: Context, args: WorkerParameters) : CoroutineWorker(c, args) {
    override suspend fun doWork(): Result {
        val c = applicationContext
        // When Android defers network jobs offline, also age the cached timestamp on this local
        // tick. This never starts a network request or schedules a separate alarm.
        val stale = Store.widgets(c).any { it.kind.isHome } && HomeClient.linked(c) && HomeClient.snapshot(c).stale
        LockTasks.pollAccessories(c)
        Tasks.redraw(c) { it.kind.isCalendar || it.kind == Kind.WEATHER || it.kind == Kind.LOCK_CLOCK ||
            (it.kind.isHome && (stale || !WeatherRuntime.snapshot(c).available)) }
        Tasks.sync(c)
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
            val replaced = intent.action == Intent.ACTION_MY_PACKAGE_REPLACED
            if (replaced) c.deleteSharedPreferences("accessory_settings")
            Tasks.sync(c, migrate = replaced)
            if ((replaced || intent.action == Intent.ACTION_BOOT_COMPLETED) &&
                LockTasks.needsAccessories(c, Store.widgets(c))) LockTasks.accessoriesChanged(c)
            if (replaced && Store.widgets(c).any { it.kind.isHome } &&
                HomeClient.linked(c) && HomeClient.snapshot(c).stale) Tasks.requestHome(c)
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
            Tasks.requestHome(c, fromTap = true)
        } else if (current.kind.isCalendar && intent.action == "select") {
            val day = intent.getLongExtra("day", Long.MAX_VALUE)
            if (day !in -365243..3652424) return
            Store.select(c, id, LocalDate.ofEpochDay(day))
            runShort { Tasks.redraw(c) { it.id == id } }
        }
    }
}
