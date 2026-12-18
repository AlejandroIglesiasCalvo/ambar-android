package dev.ambar.widgets.home

import android.content.Context
import dev.ambar.widgets.BuildConfig
import dev.ambar.widgets.Loopback
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.TimeUnit

/** Read-only Home Assistant integration for the approved home widget data. */
object HomeClient {
    private val HA_BASE = BuildConfig.HA_URL
    private const val CALLBACK_PATH = "/ambar/callback"
    private const val PENDING_TTL_MS = 10 * 60 * 1000L
    private const val TOKEN_REFRESH_MARGIN_MS = 30_000L
    private const val SNAPSHOT_FRESH_MS = 45 * 60 * 1000L
    private const val MAX_HTTP_BODY_BYTES = 512 * 1024
    private const val SNAPSHOT_KEY = "snapshot"
    private const val CREDENTIALS_KEY = "credentials"
    private const val PENDING_KEY = "pending_oauth"

    private val TEMP_ENTITY = BuildConfig.TEMPERATURE_ENTITY
    private val WATTS_ENTITY = BuildConfig.POWER_ENTITY
    private val KWH_ENTITY = BuildConfig.ENERGY_ENTITY
    private val VISITS_ENTITY = BuildConfig.COUNTER_ENTITY
    private val MOP_ENTITY = BuildConfig.VACUUM_ENTITY
    private val WEATHER_ENTITY = BuildConfig.WEATHER_ENTITY
    private val ISSUES_ENTITY = BuildConfig.ISSUES_ENTITY

    val configured: Boolean
        get() = HA_BASE.isNotBlank() && ALLOWED_STATE_ENTITIES.isNotEmpty()

    private val operationMutex = Mutex()
    private val secureRandom = SecureRandom()

    /** Creates and stores a one-use PKCE challenge for the supplied loopback listener port. */
    internal fun loginUri(context: Context, port: Int, origin: Uri): Uri {
        require(port in 1..65_535) { "El puerto local no es válido" }
        val appContext = context.applicationContext
        val root = HomeVault.load(appContext) ?: throw IllegalStateException("No se pudo leer el estado protegido")
        val verifier = randomUrlToken(32)
        val state = randomUrlToken(32)
        val clientId = Loopback.client(port).toString()
        val redirectUri = Loopback.callback(port).toString()
        val now = System.currentTimeMillis()
        root.put(
            PENDING_KEY,
            JSONObject()
                .put("origin", origin.toString())
                .put("port", port)
                .put("state", state)
                .put("verifier", verifier)
                .put("client_id", clientId)
                .put("redirect_uri", redirectUri)
                .put("expires_at", now + PENDING_TTL_MS)
        )
        check(HomeVault.save(appContext, root)) { "No se pudo guardar el inicio de sesión protegido" }

        return origin.buildUpon().path("/auth/authorize")
            .appendQueryParameter("response_type", "code")
            .appendQueryParameter("client_id", clientId)
            .appendQueryParameter("redirect_uri", redirectUri)
            .appendQueryParameter("state", state)
            .appendQueryParameter("code_challenge", pkceChallenge(verifier))
            .appendQueryParameter("code_challenge_method", "S256")
            .build()
    }

    /** Accepts only the callback for the pending loopback listener, port, path, and state. */
    suspend fun authorize(context: Context, uri: Uri): Boolean = operationMutex.withLock {
        withContext(Dispatchers.IO) { authorizeInternal(context.applicationContext, uri) }
    }

    fun linked(context: Context): Boolean {
        val root = HomeVault.load(context.applicationContext) ?: return false
        return configured && credentials(root) != null
    }

    suspend fun logout(context: Context) = operationMutex.withLock {
        withContext(Dispatchers.IO) {
            val appContext = context.applicationContext
            val root = HomeVault.load(appContext)
            val refreshToken = root?.let(::credentials)?.refreshToken
            if (refreshToken != null) {
                httpRequest(
                    path = "/auth/revoke",
                    method = "POST",
                    form = linkedMapOf("token" to refreshToken)
                )
            }
            HomeVault.clear(appContext, removeKey = true)
        }
    }

    /** Refreshes only the allowlisted states and the response-only weather forecast. */
    suspend fun refresh(context: Context): Boolean = operationMutex.withLock {
        withContext(Dispatchers.IO) { refreshInternal(context.applicationContext) }
    }

    fun snapshot(context: Context): HomeSnapshot {
        val root = HomeVault.load(context.applicationContext) ?: return HomeSnapshot()
        val snapshot = root.optJSONObject(SNAPSHOT_KEY)?.toHomeSnapshot() ?: HomeSnapshot()
        val age = System.currentTimeMillis() - snapshot.updated
        return if (snapshot.updated <= 0L || age < 0L || age > SNAPSHOT_FRESH_MS) {
            snapshot.copy(stale = true)
        } else {
            snapshot
        }
    }

    internal fun pkceChallenge(verifier: String): String = Base64.getUrlEncoder().withoutPadding()
        .encodeToString(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(StandardCharsets.US_ASCII)))

    private suspend fun authorizeInternal(context: Context, uri: Uri): Boolean {
        val root = HomeVault.load(context) ?: return false
        val pending = root.optJSONObject(PENDING_KEY) ?: return false
        if (!isExpectedCallback(uri, pending)) return false

        val expectedState = pending.nonEmptyString("state") ?: return false
        val callbackState = uri.getQueryParameters("state").singleOrNull() ?: return false
        if (!constantTimeEquals(expectedState, callbackState)) return false

        val now = System.currentTimeMillis()
        if (pending.optLong("expires_at", 0L) < now || uri.getQueryParameter("error") != null) {
            root.remove(PENDING_KEY)
            HomeVault.save(context, root)
            return false
        }

        if (!configured || pending.nonEmptyString("origin") != HA_BASE) return false
        val code = uri.getQueryParameters("code").singleOrNull()
            ?.takeIf { it.isNotBlank() && it.length <= 4_096 }
            ?: return false
        val clientId = pending.nonEmptyString("client_id") ?: return false
        val verifier = pending.nonEmptyString("verifier") ?: return false
        root.remove(PENDING_KEY)
        if (!HomeVault.save(context, root)) return false

        val response = httpRequest(
            path = "/auth/token",
            method = "POST",
            form = linkedMapOf(
                "grant_type" to "authorization_code",
                "code" to code,
                "client_id" to clientId,
                "code_verifier" to verifier
            )
        ) ?: return false
        if (response.status !in 200..299) return false

        val tokenJson = parseJson(response.body) ?: return false
        val accessToken = tokenJson.nonEmptyString("access_token") ?: return false
        val refreshToken = tokenJson.nonEmptyString("refresh_token") ?: return false
        val expiresIn = tokenJson.longValue("expires_in")?.coerceIn(1L, TimeUnit.DAYS.toSeconds(365)) ?: return false
        val expiresAt = now + TimeUnit.SECONDS.toMillis(expiresIn)
        root.remove(SNAPSHOT_KEY)
        root.put(
            CREDENTIALS_KEY,
            JSONObject()
                .put("origin", HA_BASE)
                .put("access_token", accessToken)
                .put("refresh_token", refreshToken)
                .put("client_id", clientId)
                .put("expires_at", expiresAt)
        )
        return HomeVault.save(context, root)
    }

    private fun isExpectedCallback(uri: Uri, pending: JSONObject): Boolean {
        val port = pending.optInt("port", -1)
        return uri.scheme == "http" &&
            uri.host == Loopback.HOST &&
            uri.port == port &&
            uri.encodedPath == CALLBACK_PATH &&
            uri.encodedUserInfo == null &&
            uri.fragment == null &&
            uri.getQueryParameters("state").size == 1 &&
            ((uri.getQueryParameters("code").size == 1 && uri.getQueryParameters("error").isEmpty()) ||
                (uri.getQueryParameters("error").size == 1 && uri.getQueryParameters("code").isEmpty()))
    }

    private suspend fun refreshInternal(context: Context): Boolean {
        val root = HomeVault.load(context) ?: return false
        val previous = root.optJSONObject(SNAPSHOT_KEY)?.toHomeSnapshot() ?: HomeSnapshot()
        val initialCredentials = credentials(root) ?: return markStale(context, root, previous)
        var currentCredentials = ensureFreshAccessToken(context, root, initialCredentials)
            ?: return markStale(context, root, previous)

        var results = fetchAllowedStates(currentCredentials.accessToken)
        if (results.values.any { it.status == 401 }) {
            currentCredentials = requestRefreshedTokens(context, root, currentCredentials)
                ?: return markStale(context, root, previous)
            results = results.mapValues { (entityId, result) ->
                if (result.status == 401) fetchState(entityId, currentCredentials.accessToken) else result
            }
        }

        val allStatesFetched = ALLOWED_STATE_ENTITIES.all { results[it]?.state != null }
        val anyStateFetched = results.values.any { it.state != null }
        val weatherState = results[WEATHER_ENTITY]?.state?.state
        val forecastResponse = if (HomeValueParser.weatherCondition(weatherState) != null) {
            fetchForecast(currentCredentials.accessToken)
        } else {
            null
        }
        val forecast = forecastResponse?.let { HomeValueParser.forecast(it, WEATHER_ENTITY) }

        val next = HomeSnapshot(
            temperature = stateValue(results, TEMP_ENTITY, previous.temperature) { HomeValueParser.number(it) },
            watts = stateValue(results, WATTS_ENTITY, previous.watts) { HomeValueParser.number(it) },
            kwh = if (KWH_ENTITY.isEmpty()) null else results[KWH_ENTITY]?.state?.let { entity ->
                val key = BuildConfig.ENERGY_ATTRIBUTE
                HomeValueParser.number(if (key.isEmpty()) entity.state else entity.attributes.nonEmptyString(key))
            } ?: if (results[KWH_ENTITY]?.status == 200) null else previous.kwh,
            visits = stateValue(results, VISITS_ENTITY, previous.visits) { HomeValueParser.count(it) },
            mop = stateValue(results, MOP_ENTITY, previous.mop) { HomeValueParser.vacuumState(it) },
            weather = stateValue(results, WEATHER_ENTITY, previous.weather) { HomeValueParser.weatherCondition(it) },
            forecast = forecast ?: if (!anyStateFetched) previous.forecast else null,
            issues = stateValue(results, ISSUES_ENTITY, previous.issues) { HomeValueParser.count(it) },
            updated = if (anyStateFetched) System.currentTimeMillis() else previous.updated,
            stale = !anyStateFetched,
            partial = anyStateFetched && (!allStatesFetched || (WEATHER_ENTITY.isNotEmpty() && forecast == null))
        )
        root.put(SNAPSHOT_KEY, next.toJson())
        val saved = HomeVault.save(context, root)
        return saved && anyStateFetched
    }

    private fun fetchForecast(accessToken: String): JSONObject? {
        val response = httpRequest(
            path = "/api/services/weather/get_forecasts?return_response",
            method = "POST",
            bearerToken = accessToken,
            jsonBody = JSONObject()
                .put("entity_id", WEATHER_ENTITY)
                .put("type", "daily")
                .toString()
        ) ?: return null
        if (response.status !in 200..299) return null
        return parseJson(response.body)?.let { responseJson ->
            val serviceResponse = responseJson.optJSONObject("service_response") ?: return@let null
            val weather = serviceResponse.optJSONObject(WEATHER_ENTITY) ?: return@let null
            if (weather.optJSONArray("forecast") == null) return@let null
            JSONObject().put("result", JSONObject().put("response", serviceResponse))
        }
    }

    private fun <T> stateValue(
        results: Map<String, StateResult>,
        entityId: String,
        previous: T?,
        parse: (String?) -> T?
    ): T? {
        if (entityId.isEmpty()) return null
        val result = results[entityId] ?: return previous
        if (result.status != 200) return previous
        return parse(result.state?.state)
    }

    private suspend fun fetchAllowedStates(accessToken: String): Map<String, StateResult> = coroutineScope {
        ALLOWED_STATE_ENTITIES.map { entityId ->
            async(Dispatchers.IO) { entityId to fetchState(entityId, accessToken) }
        }.awaitAll().toMap()
    }

    private fun fetchState(entityId: String, accessToken: String): StateResult {
        val response = httpRequest(
            path = "/api/states/$entityId",
            method = "GET",
            bearerToken = accessToken
        ) ?: return StateResult(status = -1)
        if (response.status != 200) return StateResult(status = response.status)
        val json = parseJson(response.body) ?: return StateResult(status = -1)
        if (json.nonEmptyString("entity_id") != entityId) return StateResult(status = -1)
        val state = json.nonEmptyString("state")
        val attributes = json.optJSONObject("attributes") ?: JSONObject()
        return StateResult(status = 200, state = EntityState(state, attributes))
    }

    private fun ensureFreshAccessToken(context: Context, root: JSONObject, credentials: Credentials): Credentials? {
        if (credentials.accessToken.isNotBlank() &&
            credentials.expiresAt > System.currentTimeMillis() + TOKEN_REFRESH_MARGIN_MS
        ) return credentials
        return requestRefreshedTokens(context, root, credentials)
    }

    private fun requestRefreshedTokens(
        context: Context,
        root: JSONObject,
        credentials: Credentials
    ): Credentials? {
        val response = httpRequest(
            path = "/auth/token",
            method = "POST",
            form = linkedMapOf(
                "grant_type" to "refresh_token",
                "refresh_token" to credentials.refreshToken,
                "client_id" to credentials.clientId
            )
        ) ?: return null
        if (response.status !in 200..299) return null
        val json = parseJson(response.body) ?: return null
        val accessToken = json.nonEmptyString("access_token") ?: return null
        val refreshToken = json.nonEmptyString("refresh_token") ?: credentials.refreshToken
        val expiresIn = json.longValue("expires_in")?.coerceIn(1L, TimeUnit.DAYS.toSeconds(365)) ?: return null
        val updated = Credentials(
            accessToken = accessToken,
            refreshToken = refreshToken,
            clientId = credentials.clientId,
            expiresAt = System.currentTimeMillis() + TimeUnit.SECONDS.toMillis(expiresIn)
        )
        root.put(CREDENTIALS_KEY, updated.toJson())
        return updated.takeIf { HomeVault.save(context, root) }
    }

    private fun credentials(root: JSONObject): Credentials? {
        val stored = root.optJSONObject(CREDENTIALS_KEY) ?: return null
        // Never send an existing access or refresh token to a newly configured host.
        if (!configured || stored.nonEmptyString("origin") != HA_BASE) return null
        return Credentials(
            accessToken = stored.nonEmptyString("access_token") ?: "",
            refreshToken = stored.nonEmptyString("refresh_token") ?: return null,
            clientId = stored.nonEmptyString("client_id") ?: return null,
            expiresAt = stored.optLong("expires_at", 0L).coerceAtLeast(0L)
        )
    }

    private fun markStale(context: Context, root: JSONObject, previous: HomeSnapshot): Boolean {
        root.put(SNAPSHOT_KEY, previous.copy(stale = true).toJson())
        HomeVault.save(context, root)
        return false
    }

    private fun httpRequest(
        path: String,
        method: String,
        bearerToken: String? = null,
        form: Map<String, String>? = null,
        jsonBody: String? = null
    ): HttpResponse? {
        var connection: HttpURLConnection? = null
        return try {
            connection = URL("$HA_BASE$path").openConnection() as HttpURLConnection
            connection.connectTimeout = 8_000
            connection.readTimeout = 12_000
            connection.instanceFollowRedirects = false
            connection.requestMethod = method
            connection.setRequestProperty("Accept", "application/json")
            if (bearerToken != null) connection.setRequestProperty("Authorization", "Bearer $bearerToken")
            if (form != null) {
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
                val encoded = form.entries.joinToString("&") { (key, value) ->
                    "${formEncode(key)}=${formEncode(value)}"
                }
                connection.outputStream.use { it.write(encoded.toByteArray(StandardCharsets.UTF_8)) }
            }
            if (jsonBody != null) {
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                connection.outputStream.use { it.write(jsonBody.toByteArray(StandardCharsets.UTF_8)) }
            }
            val status = connection.responseCode
            val stream = if (status in 200..399) connection.inputStream else connection.errorStream
            HttpResponse(status, stream?.use(::readBoundedText).orEmpty())
        } catch (_: Exception) {
            null
        } finally {
            connection?.disconnect()
        }
    }

    private fun readBoundedText(stream: InputStream): String {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(8_192)
        var total = 0
        while (true) {
            val count = stream.read(buffer)
            if (count < 0) break
            total += count
            require(total <= MAX_HTTP_BODY_BYTES) { "Home Assistant response exceeded the size limit" }
            output.write(buffer, 0, count)
        }
        return output.toString(StandardCharsets.UTF_8.name())
    }

    private fun parseJson(body: String): JSONObject? = try {
        JSONObject(body)
    } catch (_: Exception) {
        null
    }

    private fun randomUrlToken(byteCount: Int): String {
        val bytes = ByteArray(byteCount).also(secureRandom::nextBytes)
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }

    private fun constantTimeEquals(expected: String, actual: String): Boolean = MessageDigest.isEqual(
        expected.toByteArray(StandardCharsets.UTF_8), actual.toByteArray(StandardCharsets.UTF_8)
    )

    private fun formEncode(value: String): String = URLEncoder.encode(value, StandardCharsets.UTF_8.name())

    private fun JSONObject.nonEmptyString(key: String): String? =
        optString(key).takeUnless { it.isBlank() || it == "null" }

    private fun JSONObject.longValue(key: String): Long? {
        if (!has(key) || isNull(key)) return null
        return when (val value = opt(key)) {
            is Number -> value.toLong().takeIf { it > 0L && value.toDouble() == it.toDouble() }
            is String -> value.toLongOrNull()?.takeIf { it > 0L }
            else -> null
        }
    }

    private data class HttpResponse(val status: Int, val body: String)

    private data class EntityState(val state: String?, val attributes: JSONObject)

    private data class StateResult(val status: Int, val state: EntityState? = null)

    private data class Credentials(
        val accessToken: String,
        val refreshToken: String,
        val clientId: String,
        val expiresAt: Long
    ) {
        fun toJson(): JSONObject = JSONObject()
            .put("origin", HA_BASE)
            .put("access_token", accessToken)
            .put("refresh_token", refreshToken)
            .put("client_id", clientId)
            .put("expires_at", expiresAt)
    }

    private val ALLOWED_STATE_ENTITIES = listOf(
        TEMP_ENTITY,
        WATTS_ENTITY,
        KWH_ENTITY,
        VISITS_ENTITY,
        MOP_ENTITY,
        WEATHER_ENTITY,
        ISSUES_ENTITY
    ).filter(String::isNotBlank).distinct()
}
