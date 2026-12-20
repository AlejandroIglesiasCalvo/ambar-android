package dev.ambar.widgets

import android.app.NotificationManager
import android.os.Build
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.ambar.widgets.weather.*
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Instant
import java.time.ZoneOffset

@RunWith(AndroidJUnit4::class)
class WeatherNoticesTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val manager = context.getSystemService(NotificationManager::class.java)
    private fun fixture(now: Long): LocalWeather {
        val today = Instant.ofEpochMilli(now).atZone(ZoneOffset.UTC).toLocalDate()
        val start = today.atStartOfDay(ZoneOffset.UTC).toEpochSecond()
        val dry = List(48) { 0 }
        val hour = ((now / 1000 - start) / 3600).toInt()
        val hourly = JSONObject().put("time", JSONArray(List(48) { start + it * 3600 }))
            .put("weather_code", JSONArray(dry).put(hour + 1, 97))
            .put("temperature_2m", JSONArray(List(48) { 13 }))
            .put("precipitation_probability", JSONArray(dry)).put("precipitation", JSONArray(dry))
            .put("wind_gusts_10m", JSONArray(dry))
        val body = JSONObject().put("hourly", hourly).put("timezone", "UTC")
            .put("current", JSONObject().put("time", now / 1000).put("temperature_2m", 13).put("weather_code", 97))
            .put("daily", JSONObject().put("time", JSONArray(listOf(start, start + 86400)))
                .put("temperature_2m_min", JSONArray("[6,7]")).put("temperature_2m_max", JSONArray("[14,15]"))
                .put("weather_code", JSONArray("[97,1]")))
        return Forecast.parse(body, "Localidad de prueba", now)
    }

    private fun notes() = manager.activeNotifications.filter { it.notification.channelId in
        setOf(WeatherNotices.MORNING, WeatherNotices.ALERT) }

    @Test fun deliveredOnlyAfterConfirmedExitAndPermission() {
        val mode = InstrumentationRegistry.getArguments().getString("testNotices")
        assumeTrue(Build.PRODUCT.contains("sdk") && Build.MODEL.contains("x86_64") &&
            mode in listOf("denied", "granted"))
        check(!WeatherNotices.enabled(context))
        val original = WeatherNotices.schedule(context)
        val schedule = QuietHours(true, 22 * 60 + 30, 7 * 60 + 45)
        assertEquals(mode == "granted", WeatherNotices.allowed(context))
        val now = System.currentTimeMillis()
        val data = fixture(now)
        try {
            assertTrue(WeatherNotices.saveSchedule(context, schedule))
            assertEquals(schedule, WeatherNotices.schedule(context))
            assertFalse(WeatherNotices.enabled(context))
            WeatherNotices.enable(context, true)
            for (id in listOf(WeatherNotices.ALERT, WeatherNotices.MORNING)) {
                val channel = manager.getNotificationChannel(id)
                assertFalse(channel.canBypassDnd())
                assertEquals(NotificationManager.IMPORTANCE_DEFAULT, channel.importance)
            }
            WeatherNotices.observe(context, data) { Rest.ASLEEP }
            WeatherNotices.observe(context, data) { Rest.UNKNOWN }
            WeatherNotices.observe(context, data.copy(updated = now - WEATHER_LIMIT)) { Rest.AWAKE }
            SystemClock.sleep(350)
            assertTrue(notes().isEmpty())
            WeatherNotices.observe(context, data) { Rest.AWAKE }
            SystemClock.sleep(450)
            if (mode == "denied") {
                assertTrue(notes().isEmpty())
                return
            }
            val first = notes().single()
            assertEquals(WeatherNotices.MORNING, first.notification.channelId)
            WeatherNotices.observe(context, data) { Rest.AWAKE }
            SystemClock.sleep(300)
            assertEquals(first.postTime, notes().single().postTime)
            WeatherNotices.enable(context, false)
            SystemClock.sleep(250)
            assertTrue(notes().isEmpty())
            assertEquals(schedule, WeatherNotices.schedule(context))
            assertTrue(WeatherNotices.saveSchedule(context, schedule.copy(enabled = false)))
            WeatherNotices.enable(context, true)
            WeatherNotices.observe(context, data) { Rest.AWAKE }
            SystemClock.sleep(450)
            assertEquals(WeatherNotices.ALERT, notes().single().notification.channelId)
            WeatherNotices.observe(context, null) { Rest.ASLEEP }
            SystemClock.sleep(300)
            assertTrue(notes().isEmpty())
        } finally {
            WeatherNotices.saveSchedule(context, original)
            WeatherNotices.enable(context, false)
        }
    }
}
