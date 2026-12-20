package dev.ambar.widgets

import android.appwidget.AppWidgetHostView
import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetManager
import androidx.work.WorkManager
import java.util.concurrent.TimeUnit
import android.graphics.Bitmap
import android.graphics.Canvas
import android.location.Location
import android.location.LocationManager
import android.location.provider.ProviderProperties
import android.os.Build
import android.os.SystemClock
import android.view.View
import android.widget.FrameLayout
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.ambar.widgets.home.WeatherVault
import dev.ambar.widgets.weather.*
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDateTime
import java.time.ZoneOffset

/** Explicit opt-in on a disposable emulator only. Never use a phone's position or real account. */
@RunWith(AndroidJUnit4::class)
class WeatherRenderTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val c = instrumentation.targetContext
    private fun disposable(mode: String) {
        assumeTrue(Build.PRODUCT.contains("sdk") && Build.MODEL.contains("x86_64"))
        assumeTrue(InstrumentationRegistry.getArguments().getString("mockWeather") == mode)
        check(!WeatherRuntime.enabled(c))
    }

    private data class Panel(val bitmap: Bitmap, val labels: List<String>)
    private fun picture(kind: Kind, width: Int, height: Int, key: String, data: LocalWeather): Panel {
        val item = Instance(20571 + kind.ordinal, kind, kind.defaultStyle(width, height))
        val real = CardData.load(c, item)
        assertEquals(data, real.localWeather)
        // Keep real routing for local weather. Inject the same domestic readings into every frame.
        val fakeHome = CardData.sample(Kind.HOME).home.copy(temperature = 65.0, weather = "DOMESTIC",
            forecast = "NEVER USE THIS FORECAST", updated = 1_800_000_000_000L)
        val model = real.copy(home = fakeHome, linked = kind == Kind.HOME)
        val remote = WidgetDrawing.render(c, model, width.toFloat(), height.toFloat())
        lateinit var panel: Panel
        instrumentation.runOnMainSync {
            val host = AppWidgetHostView(c)
            val root = remote.apply(c, host)
            host.addView(root)
            val w = (width * c.resources.displayMetrics.density).toInt()
            val h = (height * c.resources.displayMetrics.density).toInt()
            host.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
            host.layout(0, 0, w, h)
            val targets = root.findViewById<FrameLayout>(R.id.targets)
            val labels = (0 until targets.childCount).map { targets.getChildAt(it).contentDescription.toString() }
            val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            host.draw(Canvas(bitmap))
            panel = Panel(bitmap, labels)
        }
        c.openFileOutput("demo-$key-$width.png", 0).use { panel.bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        val labels = panel.labels.joinToString()
        assertFalse(labels.contains("DOMESTIC") || labels.contains("NEVER USE"))
        if (data.available) {
            assertTrue(labels.contains(data.place))
            assertTrue(labels.contains(data.tomorrow))
        } else {
            assertTrue(labels.contains("Tiempo no disponible") && labels.contains(data.problem))
        }
        if (kind == Kind.WEATHER) {
            assertTrue(labels.contains("Abrir Dot en ChatGPT"))
            assertTrue(labels.contains("Abrir calendario"))
        } else assertTrue(labels.contains("Actualizar datos de Casa"))
        return panel
    }

    private fun render(name: String, data: LocalWeather): List<Panel> = listOf(
        picture(Kind.WEATHER, 376, 210, name, data), picture(Kind.HOME, 466, 721, name, data),
        picture(Kind.WEATHER, 313, 67, name, data), picture(Kind.HOME, 211, 294, name, data)
    )

    @Test fun rainLineOnBothLayoutsExpiresWithTheForecast() {
        disposable("rain")
        val now = System.currentTimeMillis()
        val body = reply(true)
        val start = now / 3_600_000L * 3600
        body.put("hourly", JSONObject()
            .put("time", org.json.JSONArray(List(6) { start + it * 3600 }))
            .put("weather_code", org.json.JSONArray("[0,0,97,0,0,0]"))
            .put("precipitation_probability", org.json.JSONArray("[0,0,98,0,0,0]"))
            .put("precipitation", org.json.JSONArray("[0,0,2,0,0,0]")))
        val data = Forecast.parse(body, "Lugar de prueba", now)
        checkNotNull(data.outlook)
        runBlocking {
            WeatherRuntime.consent(c, true)
            try {
                assertTrue(WeatherVault.save(c, data.encode()))
                render("rain", data).forEach {
                    assertTrue(it.labels.joinToString().contains("Tormenta"))
                    it.bitmap.recycle()
                }
                assertTrue(WeatherVault.save(c, data.copy(updated = now - WEATHER_LIMIT).encode()))
                val stale = WeatherRuntime.snapshot(c)
                assertFalse(stale.available)
                render("rain-expired", stale).forEach {
                    assertFalse(it.labels.joinToString().contains("Tormenta"))
                    it.bitmap.recycle()
                }
            } finally { WeatherRuntime.consent(c, false) }
        }
    }

    @Test fun noAccessCannotReadLocationOrDisplayHouseAsLocal() {
        disposable("denied")
        runBlocking {
            check(!WeatherRuntime.allowed(c))
            try {
                WeatherRuntime.consent(c, true)
                WeatherVault.save(c, CardData.sample(Kind.WEATHER).localWeather.encode())
                val result = WeatherRuntime.refresh(c, { true }, { _, _ -> error("unexpected fix") },
                    { error("unexpected request") })
                assertEquals("Sin permiso de ubicación", result.problem)
                render("denied", result).forEach { it.bitmap.recycle() }
            } finally { WeatherRuntime.consent(c, false) }
        }
    }

    @Test fun schedulingNeedsExplicitBackgroundAccessAndAWidget() {
        disposable("schedule")
        val host = AppWidgetHost(c, 7109)
        val work = WorkManager.getInstance(c)
        fun jobs(name: String) = work.getWorkInfosForUniqueWork(name)
            .get(5, TimeUnit.SECONDS).filterNot { it.state.isFinished }
        val id = host.allocateAppWidgetId()
        try {
            val manager = AppWidgetManager.getInstance(c)
            check(manager.bindAppWidgetIdIfAllowed(id, c.component(Kind.WEATHER)))
            assertTrue(Store.widgets(c).any { it.id == id })
            Tasks.sync(c)
            assertTrue(jobs("weather.local.periodic").isEmpty())
            runBlocking { WeatherRuntime.consent(c, true) }
            Tasks.sync(c)
            Tasks.sync(c)
            val repeat = jobs("weather.local.periodic")
            check(WeatherRuntime.automatic(c))
            assertEquals(1, repeat.size)
            assertEquals(30 * 60_000L, repeat.single().periodicityInfo!!.repeatIntervalMillis)
            assertTrue(jobs("house.periodic").isEmpty())
            runBlocking { WeatherRuntime.consent(c, false) }
            assertTrue(jobs("weather.local.periodic").isEmpty())
        } finally {
            host.deleteAppWidgetId(id)
            host.deleteHost()
            runBlocking { WeatherRuntime.consent(c, false) }
        }
    }

    private fun reply(first: Boolean): JSONObject {
        val now = LocalDateTime.now(ZoneOffset.UTC).withSecond(0).withNano(0)
        val d = now.toLocalDate()
        return JSONObject("""{"timezone":"UTC","current":{"time":"$now","temperature_2m":${if(first) 17 else 5},
            "relative_humidity_2m":60,"weather_code":${if(first) 0 else 61}},"daily":{
            "time":["$d","${d.plusDays(1)}"],"weather_code":[2,${if(first) 1 else 63}],
            "temperature_2m_min":[0,${if(first) 11 else 1}],"temperature_2m_max":[1,${if(first) 22 else 9}]}}""")
    }

    @Test fun twoMockLocationsChangeBothSurfacesAndFailuresNeverFallback() {
        disposable("enabled")
        val manager = c.getSystemService(LocationManager::class.java)
        val provider = LocationManager.FUSED_PROVIDER
        manager.addTestProvider(provider, ProviderProperties.Builder().build())
        try {
            manager.setTestProviderEnabled(provider, true)
            runBlocking {
                WeatherRuntime.consent(c, true)
                check(WeatherRuntime.automatic(c))
                suspend fun simulate(first: Boolean): LocalWeather {
                    val point = Location(provider).apply {
                        latitude = if (first) 50.001 else 40.001
                        longitude = if (first) 10.001 else -105.001
                        accuracy = 1000f
                        time = System.currentTimeMillis()
                        elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()
                    }
                    manager.setTestProviderLocation(provider, point)
                    kotlinx.coroutines.delay(200)
                    var called = false
                    val result = WeatherRuntime.refresh(c, visible = if (first) null else ({ true }), fetch = { cell ->
                        assertEquals(if (first) 500 else 400, cell.north)
                        assertEquals(if (first) 100 else -1050, cell.east)
                        called = true
                        reply(first)
                    })
                    assertTrue("No synthetic fix: ${result.problem}", called && result.available)
                    assertTrue(result.place != "Zona actual")
                    return result
                }
                val a = simulate(true)
                val before = render("a", a)
                // Drop the emulator's rate-limited coarse cache between two separate journeys.
                manager.removeTestProvider(provider)
                manager.addTestProvider(provider, ProviderProperties.Builder().build())
                manager.setTestProviderEnabled(provider, true)
                val b = simulate(false)
                assertNotEquals(a.place, b.place)
                assertNotEquals(a.tomorrow, b.tomorrow)
                val after = render("b", b)
                for ((i, pair) in before.zip(after).withIndex()) {
                    val (old, new) = pair
                    assertFalse(old.bitmap.sameAs(new.bitmap))
                    if (i == 1 || i == 3) {
                        val h = old.bitmap.height
                        val y = if (i == 1) h * 142 / 680 else h * 120 / 415
                        fun rest(image: Bitmap) = Bitmap.createBitmap(image, 0, y, image.width, h-y)
                        assertTrue("Domestic metrics changed", rest(old.bitmap).sameAs(rest(new.bitmap)))
                    }
                    old.bitmap.recycle()
                    new.bitmap.recycle()
                }
                val stored = requireNotNull(WeatherVault.load(c))
                assertFalse(stored.toString().contains(a.place))
                assertTrue(stored.keys().asSequence().all { it in setOf("place","degrees","sky","humidity","tomorrow","updated","problem") })
                stored.put("updated", System.currentTimeMillis() - WEATHER_LIMIT - 1)
                WeatherVault.save(c, stored)
                val expired = WeatherRuntime.snapshot(c)
                assertEquals("Previsión caducada", expired.problem)
                render("expired", expired).forEach { it.bitmap.recycle() }
                val unavailable = WeatherRuntime.refresh(c, { true }, source = { _, _ -> null }, fetch = { error("unexpected network") })
                assertEquals("Sin ubicación reciente", unavailable.problem)
                render("oldfix", unavailable).forEach { it.bitmap.recycle() }
                val offline = WeatherRuntime.refresh(c, { true }, source = { _, _ -> LocalPoint.from(40.0, -105.0, 30f, 0, false) },
                    fetch = { throw java.io.IOException() })
                assertFalse(offline.available)
                render("offline", offline).forEach { it.bitmap.recycle() }
            }
        } finally {
            manager.removeTestProvider(provider)
            runBlocking { WeatherRuntime.consent(c, false) }
        }
    }

    @Test fun preciseGpsResolvesMunicipalitiesWhenOtherProvidersAreUnreliable() {
        disposable("precise")
        val manager = c.getSystemService(LocationManager::class.java)
        val providers = listOf(LocationManager.FUSED_PROVIDER, LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER)
        val created = mutableListOf<String>()
        fun simulate(provider: String, lat: Double, lon: Double, uncertainty: Float) {
            manager.setTestProviderLocation(provider, Location(provider).apply {
                latitude = lat
                longitude = lon
                accuracy = uncertainty
                time = System.currentTimeMillis()
                elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()
            })
        }
        try {
            for (provider in providers) {
                manager.addTestProvider(provider, ProviderProperties.Builder().build())
                created.add(provider)
                manager.setTestProviderEnabled(provider, true)
            }
            runBlocking {
                // An existing generic consent never enables more granular HTTP requests.
                WeatherRuntime.consent(c, true)
                assertFalse(WeatherRuntime.precise(c))
                WeatherRuntime.consent(c, true, precise = true)
                assertTrue(WeatherRuntime.precise(c))
                suspend fun travel(first: Boolean, lat: Double, lon: Double, city: String, grid: String) {
                    simulate(LocationManager.FUSED_PROVIDER, 50.0, 10.0, 7000f)
                    simulate(LocationManager.NETWORK_PROVIDER, 50.0, 10.0, 7000f)
                    simulate(LocationManager.GPS_PROVIDER, lat, lon, 12f)
                    kotlinx.coroutines.delay(240)
                    var requested = false
                    val result = WeatherRuntime.refresh(c, visible = { true }, fetch = { cell ->
                        assertTrue(cell.endpoint().query.startsWith(grid))
                        requested = true
                        reply(first)
                    })
                    assertTrue(requested)
                    assertEquals(city, result.place)
                    render(if (first) "precise-a" else "precise-b", result).forEach { it.bitmap.recycle() }
                }
                travel(true, 40.41673, -3.70391, "Madrid", "latitude=40.42&longitude=-3.7&")
                travel(false, 41.38611, 2.17023, "Barcelona", "latitude=41.39&longitude=2.17&")
                WeatherRuntime.consent(c, false)
                assertFalse(WeatherRuntime.precise(c))
                assertEquals(0, WeatherVault.load(c)?.length())
            }
        } finally {
            created.reversed().forEach { manager.removeTestProvider(it) }
            runBlocking { WeatherRuntime.consent(c, false) }
        }
    }
}
