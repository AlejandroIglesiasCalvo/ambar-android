package dev.ambar.widgets

import dev.ambar.widgets.studio.StudioRuntime
import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.pm.PackageManager
import dev.ambar.widgets.accessories.AccessoryBluetoothReceiver
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.util.SizeF
import android.widget.RemoteViews
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import dev.ambar.widgets.accessories.Accessories
import dev.ambar.widgets.agenda.LockAgenda
import java.time.ZoneId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Direct AppWidgetHostView children let the launcher handle TextClock and list scrolling. */
internal object LockTasks {
    private const val BATTERIES = "lock.accessories"
    private const val BOUNDARY = "lock.next"
    private val lock = Mutex()

    fun needsAccessories(c: Context, items: List<Instance>) =
        items.any { StudioRuntime.batteries(c, it) } && Accessories.enabled(c)

    fun sync(c: Context, items: List<Instance>) {
        if (items.none { it.kind.isLock }) {
            alarm(c, PendingIntent.FLAG_NO_CREATE)?.let { c.getSystemService(AlarmManager::class.java).cancel(it) }
        }
        // Even a filtered manifest broadcast can start a cold process. Listen only after opt-in.
        val receiver = ComponentName(c, AccessoryBluetoothReceiver::class.java)
        val active = needsAccessories(c, items)
        Accessories.listen(c, active)
        val state = if (active) PackageManager.COMPONENT_ENABLED_STATE_ENABLED
            else PackageManager.COMPONENT_ENABLED_STATE_DEFAULT
        val pm = c.packageManager
        if (pm.getComponentEnabledSetting(receiver) != state) {
            pm.setComponentEnabledSetting(receiver, state, PackageManager.DONT_KILL_APP)
        }
        if (!active && items.none { it.kind == Kind.LOCK_AGENDA }) WorkManager.getInstance(c).cancelUniqueWork(BATTERIES)
    }

    /** Coalesce simultaneous profile broadcasts. No scanning, service or extra periodic wake-up. */
    fun accessoriesChanged(c: Context) {
        val app = c.applicationContext
        if (Store.widgets(app).none { StudioRuntime.batteries(app, it) }) return
        WorkManager.getInstance(app).enqueueUniqueWork(BATTERIES, ExistingWorkPolicy.REPLACE,
            OneTimeWorkRequestBuilder<LockBatteryWorker>()
                .setInitialDelay(1, java.util.concurrent.TimeUnit.SECONDS).build())
    }

    suspend fun pollAccessories(c: Context) {
        if (needsAccessories(c, Store.widgets(c))) Accessories.refresh(c)
    }

    private fun alarm(c: Context, mode: Int) = PendingIntent.getBroadcast(c, 0,
        Intent(c, LockAction::class.java).setAction(BOUNDARY), mode or PendingIntent.FLAG_IMMUTABLE)

    private fun schedule(c: Context, whenMs: Long) {
        // RTC never wakes the device. Doze may defer this refresh until its next maintenance window.
        c.getSystemService(AlarmManager::class.java).set(AlarmManager.RTC, whenMs,
            requireNotNull(alarm(c, PendingIntent.FLAG_UPDATE_CURRENT)))
    }

    @Suppress("DEPRECATION")
    internal fun sizes(kind: Kind, options: Bundle): List<SizeF> {
        val sizes = options.getParcelableArrayList<SizeF>(AppWidgetManager.OPTION_APPWIDGET_SIZES)
            .orEmpty().filter { it.width in 60f..1800f && it.height in 40f..1800f }.distinct()
        // On Samsung legacy minima can both be zero even when appWidgetSizes is populated.
        if (sizes.isNotEmpty()) return sizes.sortedBy { it.width }.let { ordered ->
            if (ordered.size <= 4) ordered else listOf(ordered.first(), ordered.last())
        }
        val w = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH).toFloat()
        val h = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT).toFloat()
        return listOf(SizeF(w.takeIf { it in 60f..1800f } ?: 328f,
            h.takeIf { it in 40f..1800f } ?: if (kind == Kind.LOCK_CLOCK) 117f else 188f))
    }

    suspend fun redraw(c: Context, requested: List<Instance>, page: Int = 0) = withContext(Dispatchers.IO) {
        lock.withLock {
            val manager = AppWidgetManager.getInstance(c)
            val all = Store.widgets(c).filter { it.kind.isLock }
            val items = all.filter { item -> requested.any { it.id == item.id && it.kind == item.kind } }
            if (items.isEmpty()) return@withLock
            val now = System.currentTimeMillis()
            val zone = ZoneId.systemDefault()
            var next = java.time.Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
                .plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
            for (item in items) {
                val model = CardData.load(c, item)
                val day = if (item.kind == Kind.LOCK_AGENDA) LockAgenda.build(model.dayAppointments(), now, zone) else null
                if (day != null) next = minOf(next, day.nextChange)
                val devices = if (day != null && item.style.details) Accessories.snapshot(c) else emptyList()
                val design = StudioRuntime.design(c, item)
                if (design != null) {
                    manager.updateAppWidget(item.id, StudioRuntime.views(c, item,
                        manager.getAppWidgetOptions(item.id), design, model))
                    continue
                }
                val variants = sizes(item.kind, manager.getAppWidgetOptions(item.id)).associateWith { dim ->
                    LockViews.render(c, model, dim.width, dim.height, now, day, devices, page)
                }
                val views = if (variants.size > 1) RemoteViews(variants) else variants.values.first()
                manager.updateAppWidget(item.id, views)
            }
            // An independent weather update must not postpone an existing calendar boundary.
            if (items.any { it.kind == Kind.LOCK_AGENDA } || all.none { it.kind == Kind.LOCK_AGENDA }) schedule(c, next)
        }
    }

    fun boundary(intent: Intent) = intent.action == BOUNDARY
}

class LockAction : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val c = context.applicationContext
        val id = intent.getIntExtra("widget", -1)
        val items = Store.widgets(c).filter {
            if (LockTasks.boundary(intent)) it.kind.isLock
            else intent.action == "lock.page" && it.id == id && it.kind == Kind.LOCK_AGENDA
        }
        if (items.isEmpty()) return
        val result = goAsync()
        CoroutineScope(Dispatchers.IO + SupervisorJob()).launch {
            try { LockTasks.redraw(c, items, intent.getIntExtra("page", 0).coerceAtLeast(0)) }
            finally { result.finish() }
        }
    }
}

class LockBatteryWorker(c: Context, args: WorkerParameters) : CoroutineWorker(c, args) {
    override suspend fun doWork(): Result {
        val c = applicationContext
        Tasks.sync(c)
        Tasks.redraw(c) { StudioRuntime.batteries(c, it) }
        if (LockTasks.needsAccessories(c, Store.widgets(c))) {
            LockTasks.pollAccessories(c)
            Tasks.redraw(c) { StudioRuntime.batteries(c, it) }
        }
        return Result.success()
    }
}
