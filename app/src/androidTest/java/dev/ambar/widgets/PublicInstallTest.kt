package dev.ambar.widgets

import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.ambar.widgets.home.ConnectionVault
import dev.ambar.widgets.home.HomeClient
import dev.ambar.widgets.home.HomeVault
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PublicInstallTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    @Test fun publicBuildIsDisconnectedAndSettingsAreLocal() {
        assumeTrue(Build.PRODUCT.contains("sdk"))
        assumeTrue(HomeVault.load(context)?.length()==0)
        val blank = Connections.read(context)
        assertTrue(blank.values.isEmpty())
        assertEquals(23, Connections.fields.distinct().size)
        assertTrue(Connections.fields.all { blank[it].isEmpty() })
        assertFalse(blank.ready)
        assertFalse(Connections.persist(context, Connections(mapOf("HA_URL" to "http://example.invalid"))))
        assertTrue(Connections.read(context).values.isEmpty())
        assertFalse(HomeClient.linked(context))
        assertTrue(HomeClient.snapshot(context).stale)
        assertEquals(MainActivity::class.java.name, Links.home(context).component?.className)
        assertNull(Links.dot(context).data)
        assertTrue(runCatching { HomeClient.loginUri(context, 40400) }.isFailure)
        val config = Connections(mapOf("HA_URL" to "https://example.invalid", "WEATHER_ENTITY" to "weather.demo"))
        try {
            assertTrue(Connections.persist(context,config))
            assertEquals(config, Connections.read(context))
            assertTrue(Connections.read(context).ready)
            val login = HomeClient.loginUri(context, 40400)
            assertEquals("https", login.scheme)
            assertEquals("example.invalid", login.host)
            assertEquals("/auth/authorize", login.path)
            assertEquals(config["HA_URL"], ConnectionVault.load(context)?.getString("HA_URL"))
            assertTrue(context.getSharedPreferences("ambar_connections",0).all.values.none {
                it.toString().contains("example.invalid") || it.toString().contains("weather.demo")
            })
            assertFalse(HomeClient.linked(context))

            // Changing servers must discard the previous challenge, session and cached readings.
            val root = requireNotNull(HomeVault.load(context))
            val pending = root.getJSONObject("pending_oauth")
            val origin = pending.getString("origin")
            val fingerprint = pending.getString("configuration")
            root.put("credentials", JSONObject().put("origin", origin)
                .put("client_id", pending.getString("client_id"))
                .put("refresh_token", "demo"))
                .put("snapshot_origin", origin)
                .put("snapshot_configuration", fingerprint)
                .put("snapshot", JSONObject().put("temperature", 20.0))
            assertTrue(HomeVault.save(context, root))
            assertTrue(HomeClient.linked(context))
            assertEquals(20.0, HomeClient.snapshot(context).temperature!!, 0.001)
            val second = Connections(config.values + ("HA_URL" to "https://second.invalid"))
            assertTrue(Connections.persist(context, second))
            assertNull(HomeClient.snapshot(context).temperature)
            assertFalse(HomeClient.linked(context))
            assertEquals(0, HomeVault.load(context)?.length())
        } finally {
            HomeVault.clear(context, true)
            assertTrue(Connections.persist(context,Connections()))
        }
        assertTrue(Connections.read(context).values.isEmpty())
    }
}
