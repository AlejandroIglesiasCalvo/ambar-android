package dev.ambar.widgets

import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.ambar.widgets.home.HomeClient
import dev.ambar.widgets.home.HomeVault
import java.net.InetAddress
import java.net.Socket
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LocalLoginTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    @Test fun loopbackAcceptsOnlyTheMatchingStateAndPortAndStopsAfterCancellation() {
        // This fixture never contacts Home Assistant or modifies an existing login.
        assumeTrue(android.os.Build.FINGERPRINT.contains("generic") ||
            android.os.Build.MODEL.contains("sdk_gphone") || android.os.Build.PRODUCT.contains("sdk"))
        assumeTrue(HomeVault.load(context)?.length()==0)
        assumeTrue(Connections.read(context).values.isEmpty())
        try {
            assertTrue(Connections.persist(context, Connections(mapOf(
                "HA_URL" to "https://example.invalid", "WEATHER_ENTITY" to "weather.demo"
            ))))
            runBlocking {
                withTimeout(12_000) {
                    var redirected: Uri? = null
                    var callbackChecks: kotlinx.coroutines.Deferred<Boolean>? = null
                    val result = LocalLogin.link(context) { url ->
                        val client = Uri.parse(url.getQueryParameter("client_id"))
                        val callback = Uri.parse(url.getQueryParameter("redirect_uri"))
                        val state = requireNotNull(url.getQueryParameter("state"))
                        assertEquals("S256", url.getQueryParameter("code_challenge_method"))
                        assertEquals("https",url.scheme)
                        assertEquals("example.invalid",url.host)
                        assertEquals("127.0.0.1", callback.host)
                        assertEquals(client.port, callback.port)
                        assertTrue(callback.port > 0)
                        assertEquals("/ambar/callback",callback.path)
                        assertFalse(url.toString().contains("code_verifier"))
                        redirected = callback
                        callbackChecks = async(Dispatchers.IO) {
                            fun request(path: String): String = Socket(InetAddress.getByName("127.0.0.1"),callback.port).use { socket ->
                                socket.soTimeout=2500
                                val message = "GET $path HTTP/1.1\r\nHost: 127.0.0.1:"+callback.port+"\r\nConnection: close\r\n\r\n"
                                socket.getOutputStream().write(message.toByteArray())
                                socket.getInputStream().bufferedReader().readLine()
                            }
                            assertTrue(request("/ambar/callback?state=incorrect&error=access_denied").contains("400"))
                            assertTrue(request("/other?state=$state&error=access_denied").contains("400"))
                            assertTrue(request("/ambar/callback?state=$state&error=access_denied").contains("200"))
                            true
                        }
                    }
                    assertFalse(result)
                    assertTrue(callbackChecks!!.await())
                    assertFalse(HomeClient.linked(context))
                    val port=requireNotNull(redirected).port
                    assertTrue(runCatching { Socket("127.0.0.1",port).close() }.isFailure)
                }
            }
        } finally {
            HomeVault.clear(context,true)
            Connections.persist(context, Connections())
        }
    }
}
