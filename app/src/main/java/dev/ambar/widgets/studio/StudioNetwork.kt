package dev.ambar.widgets.studio

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.BufferedSink
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.time.Instant
import java.util.concurrent.TimeUnit

/** The entity chooser uses the display registry over a short-lived authenticated socket.
 * No subscription, unfiltered /api/states request, or fallback to the full registry. */
internal object StudioRegistry {
    private val allowed = (ControlPolicy.domains(Part.SENSOR) + ControlPolicy.domains(Part.ACTION)).toSet()

    fun filter(domains: List<String>): List<String> = domains.distinct().filter { it in allowed }

    fun request(domains: List<String>): String {
        val filtered = filter(domains)
        require(filtered.isNotEmpty())
        return JSONObject().put("id", 1).put("type", "config/entity_registry/list_for_display")
            .put("include", JSONObject().put("domains", JSONArray(filtered))).toString()
    }

    fun parse(result: JSONObject, domains: List<String>): Map<String, String> {
        if (result.optString("type") != "result" || result.optInt("id") != 1 ||
            !result.optBoolean("success")) return emptyMap()
        val rows = result.optJSONObject("result")?.optJSONArray("entities") ?: return emptyMap()
        val accepted = filter(domains)
        return buildMap {
            for (i in 0 until rows.length()) {
                val row = rows.optJSONObject(i) ?: continue
                val id = row.optString("ei")
                if (id.substringBefore('.') !in accepted || row.optBoolean("hb")) continue
                if (!ControlPolicy.supports(Part.SENSOR, id) && !ControlPolicy.supports(Part.ACTION, id)) continue
                val name = row.optString("en").filterNot { it.isISOControl() || it.category == CharCategory.FORMAT }
                    .trim().take(96).takeUnless { it.isEmpty() || it == "null" } ?: id
                put(id, name)
            }
        }
    }
}

/** Contains an access token in memory only for the lifetime of a single refresh/interaction. */
internal class StudioSession(
    origin: String, private val accessToken: String, private val client: OkHttpClient = defaultClient
) {
    companion object {
        private val defaultClient by lazy {
            OkHttpClient.Builder().connectTimeout(6, TimeUnit.SECONDS).readTimeout(10, TimeUnit.SECONDS)
                .callTimeout(14, TimeUnit.SECONDS).followRedirects(false).followSslRedirects(false)
                .retryOnConnectionFailure(false).build()
        }
    }

    private val base = origin.toHttpUrl().also {
        require(it.isHttps && it.username.isEmpty() && it.password.isEmpty() && it.encodedPath == "/" &&
            it.query == null && it.fragment == null)
    }

    private fun builder(url: HttpUrl) = Request.Builder().url(url)
        .header("Accept", "application/json").header("Cache-Control", "no-store")
        .header("Authorization", "Bearer $accessToken")

    private fun get(url: HttpUrl, limit: Long): String? {
        return try {
            client.newCall(builder(url).build()).execute().use { response ->
                if (response.code != 200) return null
                val body = response.body ?: return null
                if (body.contentLength() > limit || body.source().request(limit + 1)) return null
                body.string()
            }
        } catch (_: IOException) { null } catch (_: IllegalArgumentException) { null }
    }

    fun state(entity: String): String? {
        if (!ControlPolicy.supports(Part.SENSOR, entity)) return null
        return get(base.newBuilder().addPathSegments("api/states").addPathSegment(entity).build(), 512L * 1024)
    }

    fun history(entity: String, range: SensorHistory): String? {
        if (!ControlPolicy.supports(Part.GRAPH, entity)) return null
        val url = base.newBuilder().addPathSegments("api/history/period")
            .addPathSegment(Instant.ofEpochMilli(range.start).toString())
            .addQueryParameter("filter_entity_id", entity)
            .addQueryParameter("end_time", Instant.ofEpochMilli(range.end).toString())
            .addQueryParameter("minimal_response", "1")
            .addQueryParameter("no_attributes", "1").build()
        return get(url, 2L * 1024 * 1024)
    }

    private fun acceptsCelsius(entity: String, target: Double): Boolean {
        val url = base.newBuilder().addPathSegments("api/states").addPathSegment(entity).build()
        val raw = get(url, 512L * 1024) ?: return false
        val data = try { JSONObject(raw) } catch (_: Exception) { return false }
        if (data.optString("entity_id") != entity) return false
        val attributes = data.optJSONObject("attributes") ?: return false
        if (attributes.optString("temperature_unit") != "°C") return false
        val min = attributes.optDouble("min_temp", 5.0)
        val max = attributes.optDouble("max_temp", 35.0)
        return target in min..max
    }

    /** The only POST path. No custom URL, arbitrary JSON, implicit targets or retries. */
    suspend fun post(binding: Binding, stillCurrent: () -> Boolean): Boolean {
        if (!ControlPolicy.valid(Part.ACTION, binding)) return false
        val job = currentCoroutineContext()
        job.ensureActive()
        if (!stillCurrent()) return false
        val json = JSONObject().put("entity_id", binding.entity)
        when (binding.service) {
            "automation.trigger" -> json.put("skip_condition", false)
            "climate.set_temperature" -> {
                val target = binding.parameter.toDouble()
                if (!acceptsCelsius(binding.entity, target)) return false
                json.put("temperature", target)
            }
        }
        val payload = json.toString().toByteArray(Charsets.UTF_8)
        val once = object : RequestBody() {
            override fun contentType() = "application/json; charset=utf-8".toMediaType()
            override fun contentLength(): Long = payload.size.toLong()
            override fun isOneShot() = true
            override fun writeTo(sink: BufferedSink) {
                // DNS and TLS can take time. Revalidate *after* them, before sending a target.
                if (!job.isActive || !stillCurrent()) throw IOException("Action cancelled")
                sink.write(payload)
            }
        }
        val url = base.newBuilder().addPathSegments("api/services")
            .addPathSegment(binding.service.substringBefore('.'))
            .addPathSegment(binding.service.substringAfter('.')).build()
        return try {
            val call = client.newCall(builder(url).post(once).build())
            job.ensureActive()
            if (!stillCurrent()) return false
            call.execute().use { it.isSuccessful }
        } catch (_: IOException) { false } catch (_: IllegalArgumentException) { false }
    }

    suspend fun entities(domains: List<String>): Map<String, String> {
        val accepted = StudioRegistry.filter(domains)
        if (accepted.isEmpty()) return emptyMap()
        val url = base.newBuilder().addPathSegments("api/websocket").build()
        val answer = CompletableDeferred<Map<String, String>>()
        val listener = object : WebSocketListener() {
            private var phase = 0

            override fun onMessage(webSocket: WebSocket, text: String) {
                if (answer.isCompleted) return
                if (text.length > 4 * 1024 * 1024) { answer.complete(emptyMap()); return }
                val msg = try { JSONObject(text) } catch (_: Exception) { answer.complete(emptyMap()); return }
                when {
                    phase == 0 && msg.optString("type") == "auth_required" -> {
                        phase = 1
                        val auth = JSONObject().put("type", "auth").put("access_token", accessToken)
                        if (!webSocket.send(auth.toString())) answer.complete(emptyMap())
                    }
                    phase == 1 && msg.optString("type") == "auth_ok" -> {
                        phase = 2
                        if (!webSocket.send(StudioRegistry.request(accepted))) answer.complete(emptyMap())
                    }
                    phase == 2 -> answer.complete(StudioRegistry.parse(msg, accepted))
                    else -> answer.complete(emptyMap())
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                answer.complete(emptyMap())
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                answer.complete(emptyMap())
            }
        }
        val socket = client.newWebSocket(Request.Builder().url(url).build(), listener)
        return try {
            withTimeoutOrNull(12_000) { answer.await() }.orEmpty()
        } finally {
            answer.cancel()
            socket.cancel()
        }
    }
}
