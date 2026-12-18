package dev.ambar.widgets

import android.content.Context
import android.net.Uri
import android.os.SystemClock
import dev.ambar.widgets.home.HomeClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.net.InetAddress
import java.net.ServerSocket
import java.net.SocketTimeoutException
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import kotlin.coroutines.coroutineContext

/** OAuth uses a local listener for this session only. */
internal object Loopback {
    const val HOST = "127.0.0.1"
    fun client(port: Int): Uri = Uri.Builder().scheme("http").encodedAuthority("$HOST:$port")
        .path("/ambar").build()
    fun callback(port: Int): Uri = client(port).buildUpon().appendPath("callback").build()
}

/** An ephemeral RFC 8252 callback. The browser handles credentials and MFA, never the app. */
internal object LocalLogin {
    suspend fun link(
        c: Context,
        origin: Uri = Uri.parse(BuildConfig.HA_URL),
        launch: (Uri) -> Unit
    ): Boolean = withContext(Dispatchers.IO) {
        require(origin.scheme == "https" && !origin.host.isNullOrBlank())
        ServerSocket(0, 3, InetAddress.getByName(Loopback.HOST)).use { listener ->
            listener.soTimeout = 1000
            val port = listener.localPort
            val auth = HomeClient.loginUri(c, port, origin)
            val state = requireNotNull(auth.getQueryParameter("state"))
            val redirect = requireNotNull(auth.getQueryParameter("redirect_uri"))
            require(redirect == Loopback.callback(port).toString())
            withContext(Dispatchers.Main) { launch(auth) }
            val deadline = SystemClock.elapsedRealtime() + 300_000
            while (SystemClock.elapsedRealtime() < deadline) {
                coroutineContext.ensureActive()
                val socket = try { listener.accept() } catch (_: SocketTimeoutException) { continue }
                val accepted = socket.use { client ->
                    client.soTimeout = 2000
                    try {
                        val input = client.getInputStream().buffered()
                        val request = StringBuilder()
                        while (request.length < 16384 && !request.endsWith("\r\n\r\n")) {
                            val byte = input.read()
                            if (byte < 0) break
                            request.append(byte.toChar())
                        }
                        val lines = request.toString().split("\r\n")
                        val first = lines.first().split(" ")
                        val target = first.getOrNull(1).orEmpty()
                        val host = lines.singleOrNull { it.startsWith("Host:", ignoreCase = true) }
                            ?.substringAfter(':')?.trim()
                        val url = Loopback.callback(port).buildUpon().encodedQuery(target.substringAfter('?', "")).build()
                        val valid = client.inetAddress.isLoopbackAddress &&
                            host == Loopback.HOST + ":" + port && first.first() == "GET" &&
                            target.startsWith("/ambar/callback?") && url.fragment == null &&
                            url.getQueryParameters("state").singleOrNull()?.let {
                                MessageDigest.isEqual(state.toByteArray(), it.toByteArray())
                            } == true && (url.getQueryParameters("code").size == 1 ||
                            url.getQueryParameters("error").size == 1)
                        val message = if (valid) "Vuelve a Ámbar para comprobar la conexión." else "Solicitud no válida."
                        val body = ("<!doctype html><meta charset=utf-8><meta name=viewport content=\"width=device-width, initial-scale=1\">" +
                            "<title>Ámbar</title><body style='background:#1d1e20;color:#fff4e5;padding:2rem;font:18px system-ui'>" +
                            "<h1 style='color:#f2bb72'>Ámbar</h1><p>$message</p></body>").toByteArray()
                        val response = if (valid) "200 OK" else "400 Bad Request"
                        val headers = "HTTP/1.1 $response\r\nConnection: close\r\nContent-Type: text/html; charset=utf-8\r\n" +
                            "Content-Security-Policy: default-src 'none'; style-src 'unsafe-inline'; frame-ancestors 'none'\r\n" +
                            "Referrer-Policy: no-referrer\r\nCache-Control: no-store\r\nContent-Length: " + body.size + "\r\n\r\n"
                        client.getOutputStream().apply {
                            write(headers.toByteArray(StandardCharsets.US_ASCII))
                            write(body)
                            flush()
                        }
                        url.takeIf { valid }
                    } catch (_: java.io.IOException) { null } catch (_: IllegalArgumentException) { null }
                }
                if (accepted != null) {
                    listener.close()
                    return@withContext HomeClient.authorize(c, accepted)
                }
            }
            false
        }
    }
}
