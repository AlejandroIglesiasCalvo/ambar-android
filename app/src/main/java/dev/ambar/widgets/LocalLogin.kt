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

/** An ephemeral RFC 8252 callback. The browser handles credentials and MFA, never the app. */
internal object LocalLogin {
    suspend fun link(c: Context, launch: (Uri) -> Unit): Boolean = withContext(Dispatchers.IO) {
        ServerSocket(0, 3, InetAddress.getByName("127.0.0.1")).use { listener ->
            listener.soTimeout = 1000
            val port = listener.localPort
            val auth = HomeClient.loginUri(c, port)
            val state = requireNotNull(auth.getQueryParameter("state"))
            val redirect = requireNotNull(auth.getQueryParameter("redirect_uri"))
            require(redirect == "http://127.0.0.1:$port/ambar/callback")
            withContext(Dispatchers.Main) { launch(auth) }
            val deadline = SystemClock.elapsedRealtime() + 130_000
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
                        val url = Uri.parse("http://127.0.0.1:$port$target")
                        val valid = client.inetAddress.isLoopbackAddress &&
                            host == "127.0.0.1:$port" && first.first() == "GET" &&
                            target.startsWith("/ambar/callback?") && url.fragment == null &&
                            url.getQueryParameters("state").singleOrNull()?.let {
                                MessageDigest.isEqual(state.toByteArray(), it.toByteArray())
                            } == true && (url.getQueryParameters("code").size == 1 ||
                            url.getQueryParameters("error").size == 1)
                        val message = when {
                            !valid -> "Solicitud no válida."
                            url.getQueryParameter("error") != null -> "Acceso cancelado. Cierra la pestaña para volver a Ámbar."
                            else -> "Autorización recibida. Cierra esta pestaña para volver a Ámbar."
                        }
                        val body = ("<!doctype html><meta charset=utf-8><meta name=viewport content=\"width=device-width, initial-scale=1\">" +
                            "<title>Ámbar</title><body style='background:#1d1e20;color:#fff4e5;padding:2rem;font:18px system-ui'>" +
                            "<h1 style='color:#f2bb72'>Ámbar</h1><p>$message</p></body>").toByteArray()
                        val response = if (valid) "200 OK" else "400 Bad Request"
                        val headers = "HTTP/1.1 $response\r\nConnection: close\r\nContent-Type: text/html; charset=utf-8\r\n" +
                            "Content-Security-Policy: default-src 'none'; style-src 'unsafe-inline'; frame-ancestors 'none'\r\n" +
                            "Referrer-Policy: no-referrer\r\nCache-Control: no-store\r\nContent-Length: " + body.size + "\r\n\r\n"
                        // A browser that closes the tab early must not discard a valid callback.
                        try {
                            client.getOutputStream().apply {
                                write(headers.toByteArray(StandardCharsets.US_ASCII))
                                write(body)
                                flush()
                            }
                        } catch (_: java.io.IOException) { /* response already validated */ }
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
