package dev.ambar.widgets

import dev.ambar.widgets.studio.StudioRuntime
import dev.ambar.widgets.studio.StudioHome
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
                    emit((if (last == null && revision == 0L) initial else data()) to revision)
                    last = revision
                }
            }
        }.flowOn(Dispatchers.IO)
        provideContent {
            val frame by cards.collectAsState(initial to 0L)
            val model = frame.first
            val size = LocalSize.current
            val remote = remember(frame, size) {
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
    override fun onAppWidgetOptionsChanged(
        context: Context, appWidgetManager: AppWidgetManager, appWidgetId: Int, newOptions: Bundle
    ) {
        super.onAppWidgetOptionsChanged(context, appWidgetManager, appWidgetId, newOptions)
        StudioRuntime.resized(context, appWidgetId)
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
class CustomReceiver : DirectReceiver()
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
        StudioRuntime.resized(context, id)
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
        WeatherRuntime.sync(c, widgets.any { StudioRuntime.weather(c, it) })
        val calendar = widgets.any { StudioRuntime.calendar(c, it) } && Agenda.allowed(c)
        if (calendar) observe(c) else work.cancelUniqueWork(EVENTS)
        if (calendar || widgets.any { StudioRuntime.clock(c, it) } || LockTasks.needsAccessories(c, widgets)) {
            work.enqueueUniquePeriodicWork(EVENT_JOB, ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<CalendarWorker>(30, TimeUnit.MINUTES)
                    .setInitialDelay(30, TimeUnit.MINUTES).build())
        } else {
            work.cancelUniqueWork(EVENT_JOB)
        }
        if (widgets.any { StudioRuntime.home(c, it) } && HomeClient.linked(c) && Connections.read(c).ready) {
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
        if (!Agenda.allowed(c) || Store.widgets(c).none { StudioRuntime.calendar(c, it) }) return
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
        val (months, others) = home.partition { it.kind == Kind.MONTH || it.kind == Kind.CUSTOM }
        if (months.isNotEmpty()) withContext(Dispatchers.IO) {
            monthLock.withLock {
                // Use each widget's own host dimensions even when its display is folded.
                val host = AppWidgetManager.getInstance(c)
                val current = Store.widgets(c).associateBy { it.id }
                for (id in months.map { it.id }) {
                    val item = current[id]?.takeIf { it.kind == Kind.MONTH || it.kind == Kind.CUSTOM } ?: continue
                    val options = host.getAppWidgetOptions(id)
                    val w = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH)
                    val h = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT)
                    val model = CardData.load(c, item)
                    val view = StudioRuntime.design(c, item)?.let { design ->
                        StudioRuntime.views(c, item, options, design, model)
                    } ?: WidgetDrawing.render(c, model, w.toFloat(), h.toFloat())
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
        val installed = Store.widgets(c)
        if (installed.none { StudioRuntime.home(c, it) } || !HomeClient.linked(c) || !Connections.read(c).ready) {
            Tasks.sync(c)
            return Result.success()
        }
        val manual = inputData.getBoolean(FROM_TAP, false)
        val success = try {
            if (manual) {
                Tasks.manualRefresh = true
                Tasks.redraw(c) { StudioRuntime.home(c, it) }
            }
            val standard = installed.none { StudioRuntime.builtInHome(c, it) } ||
                HomeClient.refresh(c, minimumAgeMs = if (manual) 3_000L else 10 * 60_000L)
            val blocks = installed.flatMap { StudioRuntime.displayed(c, it) }
            StudioHome.refresh(c, blocks) && standard
        } finally {
            if (manual) Tasks.manualRefresh = false
            Tasks.redraw(c) { StudioRuntime.home(c, it) }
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
        val stale = Store.widgets(c).any { StudioRuntime.builtInHome(c, it) } && HomeClient.linked(c) && HomeClient.snapshot(c).stale
        LockTasks.pollAccessories(c)
        Tasks.redraw(c) { StudioRuntime.calendar(c, it) || StudioRuntime.clock(c, it) ||
            StudioRuntime.batteries(c, it) || StudioRuntime.weather(c, it) ||
            (StudioRuntime.design(c, it) != null && StudioRuntime.home(c, it)) ||
            (it.kind.isHome && (stale || !WeatherRuntime.snapshot(c).available)) }
        Tasks.sync(c)
        return Result.success()
    }
}
class ChangeWorker(c: Context, args: WorkerParameters) : CoroutineWorker(c, args) {
    override suspend fun doWork(): Result {
        Tasks.observe(applicationContext, next = true)
        Tasks.redraw(applicationContext) { StudioRuntime.calendar(applicationContext, it) }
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
            if (replaced && Store.widgets(c).any { StudioRuntime.builtInHome(c, it) } &&
                HomeClient.linked(c) && HomeClient.snapshot(c).stale) Tasks.requestHome(c)
            Tasks.redraw(c) {
                intent.action != Intent.ACTION_PROVIDER_CHANGED || StudioRuntime.calendar(c, it)
            }
        }
    }
}
class WidgetAction : BroadcastReceiver() {
    companion object { const val RETURN_TODAY = "calendar.today" }

    override fun onReceive(context: Context, intent: Intent) {
        val c = context.applicationContext
        val id = intent.getIntExtra("widget", -1)
        val current = Store.widgets(c).firstOrNull { it.id == id } ?: return
        if (intent.action == "studio.refresh") {
            runShort { StudioRuntime.refreshFromTap(c, current) }
        } else if (current.kind.isHome && intent.action == "refresh") {
            Tasks.requestHome(c, fromTap = true)
        } else if ((intent.action == "select" || intent.action == RETURN_TODAY) && StudioRuntime.calendar(c, current)) {
            val applied = StudioRuntime.design(c, current)
            if (intent.hasExtra("revision") && applied?.revision != intent.getLongExtra("revision", -1L)) return
            if (intent.action == RETURN_TODAY) {
                Store.returnToToday(c, id)
            } else {
                val day = intent.getLongExtra("day", Long.MAX_VALUE)
                if (day !in -365243..3652424) return
                Store.select(c, id, LocalDate.ofEpochDay(day))
            }
            runShort { Tasks.redraw(c) { it.id == id } }
        }
    }
}
