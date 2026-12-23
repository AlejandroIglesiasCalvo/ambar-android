package dev.ambar.widgets.weather

import dev.ambar.widgets.studio.StudioRuntime
import android.Manifest.permission.ACCESS_BACKGROUND_LOCATION
import android.Manifest.permission.ACCESS_COARSE_LOCATION
import android.Manifest.permission.ACCESS_FINE_LOCATION
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.location.LocationRequest
import android.net.ConnectivityManager
import android.os.CancellationSignal
import android.os.SystemClock
import androidx.work.*
import dev.ambar.widgets.*
import dev.ambar.widgets.home.WeatherVault
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume

internal object AreaFix {
    private fun point(fix: Location?, precise: Boolean): LocalPoint? {
        fix ?: return null
        val age = SystemClock.elapsedRealtimeNanos() - fix.elapsedRealtimeNanos
        if (age < 0 || !fix.hasAccuracy()) return null
        return LocalPoint.from(fix.latitude, fix.longitude, fix.accuracy, age / 1_000_000L, precise)
    }

    @SuppressLint("MissingPermission")
    private suspend fun once(c: Context, manager: LocationManager, provider: String, quality: Int,
                             duration: Long, precise: Boolean): LocalPoint? {
        val request = LocationRequest.Builder(0).setQuality(quality)
            .setDurationMillis(duration).setMaxUpdates(1).build()
        return try {
            suspendCancellableCoroutine { continuation ->
                val cancel = CancellationSignal()
                continuation.invokeOnCancellation { cancel.cancel() }
                manager.getCurrentLocation(provider, request, cancel, c.mainExecutor) { fix ->
                    if (continuation.isActive) continuation.resume(point(fix, precise))
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: RuntimeException) {
            // One provider may be missing, denied or disabled while another is usable.
            null
        }
    }

    /** One bounded acquisition. Cancel the remaining providers as soon as a good fix arrives. */
    @SuppressLint("MissingPermission")
    suspend fun current(c: Context, foreground: Boolean): LocalPoint? {
        if (!WeatherRuntime.allowed(c)) return null
        val manager = c.getSystemService(LocationManager::class.java) ?: return null
        if (!manager.isLocationEnabled) return null
        val precise = WeatherRuntime.precise(c)
        val providers = buildList {
            add(LocationManager.FUSED_PROVIDER)
            add(LocationManager.NETWORK_PROVIDER)
            if (precise) add(LocationManager.GPS_PROVIDER)
        }.filter { runCatching { manager.hasProvider(it) && manager.isProviderEnabled(it) }.getOrDefault(false) }
        if (providers.isEmpty()) return null
        val target = if (precise) 150f else 3000f
        val recent = providers.mapNotNull {
            point(runCatching { manager.getLastKnownLocation(it) }.getOrNull(), precise)
        }.sortedBy { it.age }
        if (!foreground) recent.firstOrNull { it.age < 90_000L && it.accuracy <= target }?.let { return it }
        val duration = if (foreground && precise) 20_000L else 10_000L
        var best: LocalPoint? = null
        withTimeoutOrNull(duration + 500L) {
            val replies = kotlinx.coroutines.channels.Channel<LocalPoint?>(providers.size)
            val jobs = providers.map { provider ->
                launch {
                    val gps = provider == LocationManager.GPS_PROVIDER
                    // Give fused/network a head start. No direct GPS when using approximate location.
                    if (gps) delay(if (foreground) 800L else 3000L)
                    val quality = if (gps || (precise && foreground && provider == LocationManager.FUSED_PROVIDER))
                        LocationRequest.QUALITY_HIGH_ACCURACY else LocationRequest.QUALITY_BALANCED_POWER_ACCURACY
                    replies.trySend(once(c, manager, provider, quality, duration, precise))
                }
            }
            try {
                for (i in providers.indices) {
                    val candidate = replies.receive() ?: continue
                    if (candidate.accuracy < (best?.accuracy ?: Float.MAX_VALUE)) best = candidate
                    if (candidate.accuracy <= target) break
                }
            } finally {
                jobs.forEach { it.cancel() }
                replies.close()
            }
        }
        // Never substitute a stale fix. Prefer a recent accurate fix over a network estimate across town.
        val current = best
        if (current != null && current.accuracy <= target) return current
        return recent.firstOrNull { it.age < 90_000L && it.accuracy <= target } ?: current
            ?: recent.firstOrNull { it.age + duration + 500L <= FIX_LIMIT }
    }
}

internal object WeatherRuntime {
    private const val JOB = "weather.local.periodic"
    private const val EXPIRY = "weather.local.expiry"
    private val lock = Mutex()
    private fun prefs(c: Context) = c.getSharedPreferences("weather_privacy", Context.MODE_PRIVATE)
    fun enabled(c: Context) = prefs(c).getBoolean("open_meteo_consent_v1", false)
    fun allowed(c: Context) = c.checkSelfPermission(ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
    fun precise(c: Context) = enabled(c) && prefs(c).getBoolean("precise_forecast_v1", false) &&
        c.checkSelfPermission(ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
    fun automatic(c: Context) = enabled(c) && allowed(c) &&
        c.checkSelfPermission(ACCESS_BACKGROUND_LOCATION) == PackageManager.PERMISSION_GRANTED
    fun locationOn(c: Context) = c.getSystemService(LocationManager::class.java)?.isLocationEnabled == true
    internal fun blocked(c: Context): String? = when {
        !enabled(c) -> "Activar tiempo local"
        !allowed(c) -> "Sin permiso de ubicación"
        !locationOn(c) -> "Ubicación desactivada"
        else -> null
    }

    fun snapshot(c: Context, now: Long = System.currentTimeMillis()): LocalWeather {
        blocked(c)?.let { return LocalWeather(problem = it) }
        return LocalWeather.decode(WeatherVault.load(c), now)
    }

    fun needed(c: Context) = Store.widgets(c).any { StudioRuntime.weather(c, it) }

    fun sync(c: Context, needed: Boolean) {
        val work = WorkManager.getInstance(c)
        if (needed && automatic(c)) {
            // No connectivity constraint. An offline tick must remove stale data from both views.
            work.enqueueUniquePeriodicWork(JOB, ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<LocalWeatherWorker>(30, TimeUnit.MINUTES)
                    .setInitialDelay(30, TimeUnit.MINUTES).build())
        } else work.cancelUniqueWork(JOB)
        if (!needed || !enabled(c) || !allowed(c)) work.cancelUniqueWork(EXPIRY)
    }

    suspend fun consent(c: Context, value: Boolean, precise: Boolean = false) = withContext(Dispatchers.IO) {
        prefs(c).edit().putBoolean("open_meteo_consent_v1", value)
            .putBoolean("precise_forecast_v1", value && precise).commit()
        if (!value) {
            lock.withLock {
                WeatherVault.clear(c, removeKey = true)
                WeatherNotices.enable(c, false)
            }
        }
        sync(c, needed(c))
        if (!value) Tasks.redraw(c) { StudioRuntime.weather(c, it) }
    }

    // Passing a foreground activity's visibility check prevents requests after a user leaves it.
    suspend fun refresh(
        c: Context, visible: (() -> Boolean)? = null,
        source: suspend (Context, Boolean) -> LocalPoint? = AreaFix::current,
        fetch: (Cell) -> JSONObject = Forecast::request
    ): LocalWeather = withContext(Dispatchers.IO) {
        lock.withLock {
            WeatherNotices.observe(c)
            fun authorized() = blocked(c) == null && (visible?.invoke() == true || automatic(c))
            if (!authorized()) return@withLock snapshot(c)
            val previous = snapshot(c)
            if (visible == null && previous.fresh(System.currentTimeMillis()) &&
                System.currentTimeMillis() - previous.updated < 5 * 60_000L) {
                WeatherNotices.observe(c, previous)
                return@withLock previous
            }
            val next = try {
                if (c.getSystemService(ConnectivityManager::class.java)?.activeNetwork == null) {
                    throw java.io.IOException()
                }
                val fine = precise(c)
                val point = source(c, visible != null)
                ensureActive()
                if (!authorized()) return@withLock snapshot(c)
                if (point == null) LocalWeather(problem = "Sin ubicación reciente") else {
                    val place = point.place { c.assets.open(it) }
                    ensureActive()
                    if (!authorized() || fine != precise(c)) return@withLock snapshot(c)
                    Forecast.parse(fetch(point.cell), place, System.currentTimeMillis())
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: SecurityException) {
                LocalWeather(problem = "Sin acceso a ubicación")
            } catch (_: Exception) {
                // In particular, never log URLs or the text of network exceptions.
                LocalWeather(problem = "Tiempo no disponible")
            }
            ensureActive()
            if (!authorized()) return@withLock snapshot(c)
            if (!WeatherVault.save(c, next.encode())) {
                WeatherVault.clear(c)
                return@withLock LocalWeather(problem = "Tiempo no disponible")
            }
            if (next.available && authorized()) WeatherNotices.observe(c, next)
            if (next.available && needed(c)) {
                // A local redraw, even for "while using". This worker never reads location.
                WorkManager.getInstance(c).enqueueUniqueWork(EXPIRY, ExistingWorkPolicy.REPLACE,
                    OneTimeWorkRequestBuilder<WeatherExpiryWorker>()
                        .setInitialDelay(WEATHER_LIMIT, TimeUnit.MILLISECONDS).build())
            }
            next
        }
    }

    suspend fun redraw(c: Context) = Tasks.redraw(c) { StudioRuntime.weather(c, it) }

    suspend fun age(c: Context) = withContext(Dispatchers.IO) {
        lock.withLock {
            WeatherNotices.observe(c)
            val stored = WeatherVault.load(c)
            if (!enabled(c) || !allowed(c) || !locationOn(c) ||
                (stored != null && stored.optLong("updated") > 0L &&
                    !LocalWeather.decode(stored, System.currentTimeMillis()).available)
            ) WeatherVault.clear(c)
        }
        redraw(c)
    }
}

class LocalWeatherWorker(c: Context, p: WorkerParameters) : CoroutineWorker(c, p) {
    override suspend fun doWork(): Result {
        val c = applicationContext
        val needed = WeatherRuntime.needed(c)
        if (needed && WeatherRuntime.automatic(c)) {
            WeatherRuntime.refresh(c)
            WeatherRuntime.redraw(c)
        } else {
            WeatherRuntime.age(c)
            WeatherRuntime.sync(c, needed)
        }
        return Result.success()
    }
}

class WeatherExpiryWorker(c: Context, p: WorkerParameters) : CoroutineWorker(c, p) {
    override suspend fun doWork(): Result {
        WeatherRuntime.age(applicationContext)
        return Result.success()
    }
}
