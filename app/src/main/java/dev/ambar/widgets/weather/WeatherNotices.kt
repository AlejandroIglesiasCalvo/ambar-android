package dev.ambar.widgets.weather

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import dev.ambar.widgets.R
import java.time.ZoneId

internal object WeatherNotices {
    const val ALERT = "weather_episodes"
    const val MORNING = "weather_morning"
    private const val ALERT_ID = 4211
    private const val MORNING_ID = 4212
    private const val PREFS = "weather_notices"

    fun schedule(c: Context): QuietHours = with(prefs(c)) {
        val defaults = QuietHours()
        QuietHours(getBoolean("quiet", defaults.enabled), getInt("from", defaults.start),
            getInt("until", defaults.end), getBoolean("summary", defaults.summary))
    }

    private fun rest(c: Context) = schedule(c).rest(System.currentTimeMillis(), ZoneId.systemDefault())

    @Synchronized fun saveSchedule(c: Context, value: QuietHours): Boolean {
        require(value.valid)
        val settings = prefs(c)
        val state = DeliveryState.decode(settings.getString("state", null)).copy(slept = 0)
        val saved = settings.edit().putBoolean("quiet", value.enabled).putInt("from", value.start)
            .putInt("until", value.end).putBoolean("summary", value.summary)
            .putLong("observed", System.currentTimeMillis()).putString("state", state.encode()).commit()
        if (saved) observe(c)
        return saved
    }

    private fun prefs(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    fun enabled(c: Context) = prefs(c).getBoolean("enabled", false)
    fun allowed(c: Context) = (Build.VERSION.SDK_INT < 33 ||
        c.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) &&
        c.getSystemService(NotificationManager::class.java).areNotificationsEnabled()

    fun channels(c: Context) {
        val manager = c.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannels(listOf(
            NotificationChannel(ALERT, "Avisos del tiempo", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "Precipitación, tormentas, viento, heladas y cambios de temperatura"
            },
            NotificationChannel(MORNING, "Tiempo al despertar", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "Resumen al terminar el horario de descanso"
            }
        ))
    }

    private fun cancel(c: Context) {
        val manager = c.getSystemService(NotificationManager::class.java)
        manager.cancel(ALERT_ID)
        manager.cancel(MORNING_ID)
    }

    @Synchronized fun enable(c: Context, value: Boolean) {
        if (value) {
            channels(c)
            prefs(c).edit().putBoolean("enabled", true)
                .putLong("observed", System.currentTimeMillis()).commit()
            observe(c)
        } else {
            prefs(c).edit().remove("enabled").remove("state").remove("observed").commit()
            cancel(c)
        }
    }

    /** Called even if the request fails. Observing sleep never depends on internet or location. */
    @Synchronized fun observe(c: Context, data: LocalWeather? = null, mode: () -> Rest = { rest(c) }) {
        if (!enabled(c)) return
        val now = System.currentTimeMillis()
        val current = mode()
        val permitted = allowed(c)
        val manager = c.getSystemService(NotificationManager::class.java)
        val settings = prefs(c)
        val quiet = schedule(c)
        val zone = ZoneId.systemDefault()
        val last = settings.getLong("observed", 0L)
        val saved = DeliveryState.decode(settings.getString("state", null))
        val before = if (current == Rest.AWAKE && quiet.crossedEnd(last, now, zone)) saved.copy(slept = now)
            else saved
        if (current != Rest.AWAKE || !permitted) cancel(c)
        val result = briefing(before, current, now, zone, data,
            permitted && manager.getNotificationChannel(ALERT)?.importance != NotificationManager.IMPORTANCE_NONE,
            permitted && quiet.enabled && quiet.summary && manager.getNotificationChannel(MORNING)?.importance != NotificationManager.IMPORTANCE_NONE)
        if (result.text.isNotBlank()) {
            if (data == null || !permitted || !enabled(c)) return
            val channel = if (result.morning) MORNING else ALERT
            val id = if (result.morning) MORNING_ID else ALERT_ID
            val tap = PendingIntent.getActivity(c, id, WeatherActivity.intent(c),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            val note = Notification.Builder(c, channel)
                .setSmallIcon(R.drawable.ic_weather)
                .setContentTitle(if (result.morning) "El tiempo de hoy" else "Aviso del tiempo")
                .setContentText(result.text)
                .setStyle(Notification.BigTextStyle().bigText(result.text))
                .setContentIntent(tap)
                .setVisibility(Notification.VISIBILITY_PRIVATE)
                .setTimeoutAfter((data.updated + WEATHER_LIMIT - now).coerceAtLeast(1L))
                .setAutoCancel(true)
                .build()
            // Never wake the phone or bypass DND. Recheck after a potentially slow network call.
            if (mode() != Rest.AWAKE || !allowed(c) || !data.fresh(System.currentTimeMillis())) return
            try {
                manager.notify(id, note)
            } catch (_: SecurityException) {
                return // Permission revoked during delivery. Don't consume the episode.
            }
        }
        if (result.state != saved || quiet.enabled && quiet.summary && now / 60_000 != last / 60_000) {
            settings.edit().putString("state", result.state.encode()).putLong("observed", now).commit()
        }
    }
}
