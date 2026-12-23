package dev.ambar.widgets

import android.app.Activity
import android.appwidget.AppWidgetHostView
import android.content.Intent
import android.os.Build
import android.os.SystemClock
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.FrameLayout
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.ambar.widgets.home.WeatherVault
import dev.ambar.widgets.studio.*
import dev.ambar.widgets.weather.*
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Instant
import java.time.ZoneId

/** Opt in on a disposable emulator only. The fixture never needs a location fix or a network. */
@RunWith(AndroidJUnit4::class)
class ForecastScreenTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val args = InstrumentationRegistry.getArguments()

    private fun sample(): LocalWeather {
        val now = System.currentTimeMillis()
        val zone = ZoneId.of("Europe/Madrid")
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val hour = now / 3_600_000L * 3600L
        val days = (0L..6L).map { today.plusDays(it) }
        val daylight = args.getString("night") != "true"
        val body = JSONObject().put("timezone", zone.id)
            .put("current", JSONObject().put("time", now / 1000).put("temperature_2m", 12)
                .put("weather_code", 2).put("is_day", if (daylight) 1 else 0)
                .put("relative_humidity_2m", 74).put("wind_speed_10m", 14).put("apparent_temperature", 10))
            .put("daily", JSONObject().put("time", JSONArray(days.map { it.toString() }))
                .put("sunrise", JSONArray(days.map { it.atTime(if (daylight) 8 else 10, 15).atZone(zone).toEpochSecond() }))
                .put("sunset", JSONArray(days.map { it.atTime(18, 30).atZone(zone).toEpochSecond() }))
                .put("temperature_2m_min", JSONArray("[7,8,6,5,8,10,9]"))
                .put("temperature_2m_max", JSONArray("[17,15,12,14,16,19,18]"))
                .put("weather_code", JSONArray("[2,61,95,3,1,0,2]"))
                .put("precipitation_probability_max", JSONArray("[20,85,90,35,10,0,15]")))
            .put("hourly", JSONObject().put("time", JSONArray(List(27) { hour + it * 3600 }))
                .put("weather_code", JSONArray(List(27) { listOf(2, 2, 1, 0, 0, 2, 3, 3)[it % 8] }))
                .put("precipitation_probability", JSONArray(List(27) { listOf(5, 5, 5, 0, 0, 10, 15, 20)[it % 8] }))
                .put("precipitation", JSONArray(List(27) { 0 }))
                .put("temperature_2m", JSONArray(List(27) { listOf(12, 13, 15, 16, 17, 16, 15, 14)[it % 8] })))
        return Forecast.parse(body, "Villa Clara", now)
    }

    private fun AccessibilityNodeInfo.find(label: String): AccessibilityNodeInfo? {
        if (text?.toString() == label || contentDescription?.toString() == label) return this
        for (i in 0 until childCount) getChild(i)?.find(label)?.let { return it }
        return null
    }

    private fun waitFor(label: String): AccessibilityNodeInfo {
        repeat(70) {
            val root = instrumentation.uiAutomation.rootInActiveWindow
            root?.find(label)?.let { return it }
            SystemClock.sleep(100)
        }
        error("No aparece $label")
    }

    @Test fun widgetOpensForecastAndSettingsRemainSeparate() {
        assumeTrue(Build.PRODUCT.contains("sdk") && Build.MODEL.contains("x86_64"))
        assumeTrue(args.getString("mockWeather") == "screen")
        check(!WeatherRuntime.enabled(context) && WeatherRuntime.allowed(context))
        val data = sample()
        runBlocking { WeatherRuntime.consent(context, true) }
        try {
            assertTrue(WeatherVault.save(context, data.encode()))
            val host = instrumentation.startActivitySync(Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            try {
                fun open(tap: () -> Unit): Activity {
                    val monitor = instrumentation.addMonitor(WeatherActivity::class.java.name, null, false)
                    instrumentation.runOnMainSync(tap)
                    val activity = requireNotNull(instrumentation.waitForMonitorWithTimeout(monitor, 5000))
                    assertFalse(activity.intent.getBooleanExtra("refreshLocal", false))
                    waitFor("Por horas")
                    waitFor("Próximos 7 días")
                    waitFor(data.place)
                    return activity
                }
                fun widget(kind: Kind, width: Int, height: Int, prefix: String) {
                    val item = Instance(20571 + kind.ordinal, kind, kind.defaultStyle(width, height))
                    val card = CardData.sample(kind).copy(instance = item, preview = false, linked = true, localWeather = data)
                    val remote = WidgetDrawing.render(context, card, width.toFloat(), height.toFloat())
                    val screen = open {
                        val frame = AppWidgetHostView(host)
                        host.setContentView(frame)
                        val view = remote.apply(host, frame)
                        frame.addView(view)
                        val target = if (kind == Kind.LOCK_CLOCK) view.findViewById<View>(R.id.lock_weather) else {
                            val targets = view.findViewById<FrameLayout>(R.id.targets)
                            (0 until targets.childCount).map { targets.getChildAt(it) }
                                .first { it.contentDescription.toString().startsWith(prefix) }
                        }
                        assertTrue(target.performClick())
                    }
                    try {
                        if (kind == Kind.WEATHER && width == 376) {
                            args.getString("previewSeconds")?.toLong()?.coerceIn(0, 180)?.let {
                                SystemClock.sleep(it * 1000)
                            }
                            val settings = instrumentation.addMonitor(WeatherSettingsActivity::class.java.name, null, false)
                            val icon = waitFor("Ajustes de Tiempo")
                            assertTrue((if (icon.isClickable) icon else icon.parent)
                                .performAction(AccessibilityNodeInfo.ACTION_CLICK))
                            val config = requireNotNull(instrumentation.waitForMonitorWithTimeout(settings, 5000))
                            waitFor("Actualizar ahora")
                            instrumentation.runOnMainSync { config.finish() }
                            waitFor("Por horas")
                        }
                    } finally { instrumentation.runOnMainSync { screen.finish() } }
                }
                widget(Kind.WEATHER, 376, 210, "Zona de")
                widget(Kind.WEATHER, 313, 67, "Zona de")
                widget(Kind.HOME, 466, 721, "Ver previsión")
                widget(Kind.HOME, 211, 294, "Zona de")
                widget(Kind.LOCK_CLOCK, 328, 117, "")
                for (part in listOf(Part.WEATHER, Part.FORECAST)) {
                    val block = Block(part)
                    val design = Design("Prueba", Layout(listOf(block)))
                    val card = CardData.sample(Kind.WEATHER).copy(preview = false,
                        instance = Instance(20700, Kind.CUSTOM, Kind.CUSTOM.defaultStyle()))
                    val screen = open { requireNotNull(StudioRuntime.tap(host, card, design, block)).send() }
                    instrumentation.runOnMainSync { screen.finish() }
                }
            } finally { instrumentation.runOnMainSync { host.finish() } }
        } finally { runBlocking { WeatherRuntime.consent(context, false) } }
    }
}
