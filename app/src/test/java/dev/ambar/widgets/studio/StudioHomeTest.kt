package dev.ambar.widgets.studio

import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException
import java.time.Instant

/** Responses are intercepted in memory, before DNS or a network connection. */
class StudioHomeTest {
    private val now = Instant.parse("2026-01-03T00:00:00Z").toEpochMilli()
    private val sensor = Binding("sensor.example", "Sensor", account = "account")
    private val action = Binding("light.example", "Lamp", "light.turn_on", account = "account")

    private fun session(handler: (Request) -> Pair<Int, String>): StudioSession {
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val (code, body) = handler(request)
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                .code(code).message("Fixture").body(body.toResponseBody()).build()
        }.build()
        return StudioSession("https://example.invalid", "synthetic", client)
    }

    private fun payload(request: Request) = JSONObject(Buffer().apply {
        val body = requireNotNull(request.body)
        assertTrue(body.isOneShot())
        body.writeTo(this)
    }.readUtf8())

    @Test fun onlyLocalSensorsAreReadAndOneQueryCanServeSeveralBlocks() {
        val blocks = listOf(
            Block(Part.GAUGE, binding = sensor),
            Block(Part.GRAPH, binding = sensor),
            Block(Part.ACTION, binding = action),
            Block(Part.SENSOR, binding = sensor),
            Block(Part.SENSOR, binding = sensor.copy(entity = "sensor.other", account = "other")),
            Block(Part.GRAPH, binding = sensor.copy(entity = "sensor.all")),
            Block(Part.SENSOR, binding = sensor.copy(entity = "binary_sensor.open")),
            Block(Part.GRAPH, binding = sensor.copy(entity = "binary_sensor.open")),
            Block(Part.SENSOR, binding = sensor.copy(entity = "sensor.any?old")),
            Block(Part.SENSOR),
            Block(Part.TEXT, binding = sensor)
        )
        assertEquals(mapOf(sensor.entity to true, "binary_sensor.open" to false),
            StudioHome.requests(blocks, sensor.account))
        assertTrue(StudioHome.requests(blocks, "").isEmpty())
    }

    @Test fun pickerOnlyRequestsSelectedDomains() {
        assertTrue(runCatching { StudioRegistry.request(emptyList()) }.isFailure)
        assertTrue(runCatching { StudioRegistry.request(listOf("unknown")) }.isFailure)
        val query = JSONObject(StudioRegistry.request(listOf("sensor", "sensor", "unknown")))
        val domains = query.getJSONObject("include").getJSONArray("domains")
        assertEquals(1, domains.length())
        assertEquals("sensor", domains.getString(0))
        assertEquals("config/entity_registry/list_for_display", query.getString("type"))
    }

    @Test fun registryFilterChecksReplyAndDiscardsPrivateMetadata() {
        val response = JSONObject("""{"type":"result","id":1,"success":true,"result":{"entities":[
          {"ei":"sensor.example","en":"Room","pl":"private","di":"secret"},
          {"ei":"sensor.hidden","en":"Hidden","hb":true},
          {"ei":"binary_sensor.test"},
          {"ei":"light.example","en":"Lamp"},
          {"ei":"sensor.all"},
          {"ei":"sensor.invalid!"}
        ]}}""")
        val domains = listOf("sensor", "binary_sensor")
        assertEquals(mapOf("sensor.example" to "Room", "binary_sensor.test" to "binary_sensor.test"),
            StudioRegistry.parse(response, domains))
        assertTrue(StudioRegistry.parse(response.put("success", false), domains).isEmpty())
        assertTrue(StudioRegistry.parse(response.put("success", true).put("id", 2), domains).isEmpty())
    }

    @Test fun limitsServerSelectionAndReadsToValidatedEntities() {
        var requests = 0
        val s = session { request ->
            requests++
            assertEquals("GET", request.method)
            assertEquals("Bearer synthetic", request.header("Authorization"))
            assertTrue(request.url.isHttps)
            if (request.url.encodedPath.contains("/history/")) {
                assertEquals(sensor.entity, request.url.queryParameter("filter_entity_id"))
                assertEquals("1", request.url.queryParameter("no_attributes"))
                assertEquals("1", request.url.queryParameter("minimal_response"))
                assertEquals(Instant.ofEpochMilli(now).toString(), request.url.queryParameter("end_time"))
                assertFalse(request.url.toString().contains("synthetic"))
            } else assertEquals("/api/states/sensor.example", request.url.encodedPath)
            200 to "[]"
        }
        val range = SensorHistory(null, now)
        assertNull(s.state("sensor.demo/else"))
        assertNull(s.history("light.example", range))
        assertEquals("[]", s.state(sensor.entity))
        assertEquals("[]", s.history(sensor.entity, range))
        assertEquals(2, requests)
    }

    @Test fun currentStateIsMinimalAndExpires() {
        val raw = """{"entity_id":"sensor.example","state":"24.5","attributes":{"unit_of_measurement":"°C","secret":"private"}}"""
        val r = requireNotNull(SensorReadings.fromState(sensor.entity, raw, now))
        assertEquals("24.5", r.value)
        assertEquals("°C", r.unit)
        assertFalse(SensorReadings.asOf(r, now + 60_000).stale)
        assertTrue(SensorReadings.asOf(r, now - 1).stale)
        assertTrue(SensorReadings.asOf(r, now + 46 * 60_000).stale)
        assertFalse(SensorReadings.encode(r).toString().contains("private"))
        assertNull(SensorReadings.fromState("sensor.other", raw, now))
        assertNull(SensorReadings.fromState(sensor.entity, raw.replace("24.5", "unavailable"), now))
        assertNull(SensorReadings.fromState(sensor.entity, null, now))
    }

    private fun history(vararg points: Pair<Int, String>): String {
        val rows = JSONArray()
        points.forEachIndexed { index, (halfHours, v) ->
            val time = now + halfHours * SensorHistory.STEP
            val row = JSONObject().put("state", v).put("last_changed", Instant.ofEpochMilli(time).toString())
            if (index == 0) row.put("entity_id", sensor.entity)
            rows.put(row)
        }
        return JSONArray().put(rows).toString()
    }

    @Test fun oneDayWithGapsUsesActualTimestamps() {
        val range = SensorHistory(null, now)
        assertEquals(now - 86_400_000, range.start)
        val raw = history(-48 to "9.5", -46 to "unknown", -44 to "0", -1 to "8")
        val samples = range.samples(sensor.entity, raw)
        assertEquals(49, samples.size)
        assertEquals(9.5f, samples[0])
        assertNull(samples[1])
        assertNull(samples[2])
        assertEquals(0f, samples[3])
        assertEquals(8f, samples.last())
        val reading = Reading(value = "8", samples = samples, timestamp = now)
        assertEquals(reading, SensorReadings.decode(SensorReadings.encode(reading)))
    }

    @Test fun missingHistoryAndWrongResponsesDoNotBecomeZero() {
        val range = SensorHistory(null, now)
        val invalid = listOf(null, "[]", "[[]]", "bad", history(-22 to "NaN"),
            history(-22 to "3", -24 to "5"), history(-20 to "Infinity"),
            history(-6 to "3").replace(sensor.entity, "sensor.other"))
        for (raw in invalid) assertTrue(range.samples(sensor.entity, raw).isEmpty())
    }

    @Test fun laterPollOnlyRequestsNewBins() {
        val prior = Reading(timestamp = now, samples = List(49) { it.toFloat() })
        val range = SensorHistory(prior, now + 2 * SensorHistory.STEP + 500L)
        assertEquals(now, range.start)
        val samples = range.samples(sensor.entity, history(0 to "5", 2 to "7"))
        assertEquals(49, samples.size)
        assertEquals(2f, samples.first())
        assertEquals(5f, samples[46])
        assertEquals(7f, samples[47])
        assertEquals(7f, samples[48])
        assertNull(range.samples(sensor.entity, null).last())
        val pastDay = SensorHistory(prior, now + 90_000_000L)
        assertTrue(pastDay.samples(sensor.entity, null).isEmpty())
    }

    @Test fun blockedOrInvalidActionNeverReachesTransport() = runBlocking {
        var sent = 0
        val client = session { sent++; 200 to "[]" }
        assertFalse(client.post(action) { false })
        for (b in listOf(
            action.copy(entity = "light.all"),
            action.copy(entity = "light.other,light.any"),
            action.copy(service = "switch.turn_on"),
            action.copy(service = "light.toggle"),
            action.copy(service = "light.turn_on?"),
            action.copy(parameter = "payload"),
            action.copy(account = "")
        )) assertFalse(client.post(b) { true })
        assertEquals(0, sent)
    }

    @Test fun actionPostsOneExplicitTargetAndNeverSkipsAutomationConditions() = runBlocking {
        val requests = mutableListOf<Request>()
        val client = session {
            if (it.method == "GET") {
                assertEquals("/api/states/climate.example", it.url.encodedPath)
                200 to """{"entity_id":"climate.example","attributes":{"temperature_unit":"°C","min_temp":10,"max_temp":30}}"""
            } else {
                requests += it
                200 to "[]"
            }
        }
        assertTrue(client.post(action) { true })
        val auto = action.copy(entity = "automation.example", service = "automation.trigger")
        assertTrue(client.post(auto) { true })
        val temp = action.copy(entity = "climate.example", service = "climate.set_temperature", parameter = "21.5")
        assertTrue(client.post(temp) { true })
        assertEquals(3, requests.size)
        assertEquals("/api/services/light/turn_on", requests.first().url.encodedPath)
        assertEquals("POST", requests.first().method)
        assertEquals(action.entity, payload(requests.first()).getString("entity_id"))
        assertFalse(payload(requests[1]).getBoolean("skip_condition"))
        assertEquals(21.5, payload(requests.last()).getDouble("temperature"), 0.001)
    }

    @Test fun incompatibleThermostatUnitOrLimitsPreventAction() = runBlocking {
        val temp = action.copy(entity = "climate.example", service = "climate.set_temperature", parameter = "21.5")
        for (attr in listOf("""{"temperature_unit":"°F"}""", """{"temperature_unit":"°C","max_temp":20}""", "{}")) {
            val client = session {
                assertEquals("GET", it.method)
                200 to """{"entity_id":"climate.example","attributes":$attr}"""
            }
            assertFalse(client.post(temp) { true })
        }
    }

    @Test fun lostResponseOrPermissionErrorDoesNotReplayAction() = runBlocking {
        var calls = 0
        val client = session {
            calls++
            if (calls == 1) throw IOException("offline")
            401 to ""
        }
        assertFalse(client.post(action) { true })
        assertEquals(1, calls)
        assertFalse(client.post(action) { true })
        assertEquals(2, calls)
    }
}
