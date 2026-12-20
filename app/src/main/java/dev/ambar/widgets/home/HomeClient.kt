package dev.ambar.widgets.home

import android.content.Context
import android.net.Uri
import dev.ambar.widgets.studio.StudioHome
import dev.ambar.widgets.studio.StudioSession
import dev.ambar.widgets.studio.StudioStore
import dev.ambar.widgets.Connections
import dev.ambar.widgets.Kind
import dev.ambar.widgets.Store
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
import java.net.URI
import java.net.URL
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.Locale
import java.util.concurrent.TimeUnit

/** Owns the Home Assistant login, token renewal and the original Casa readouts. */
object HomeClient {
    private const val LOOPBACK_HOST = "127.0.0.1"
    private const val CLIENT_PATH = "/ambar"
    private const val CALLBACK_PATH = "/ambar/callback"
    private const val PENDING_TTL_MS = 10 * 60 * 1000L
    private const val TOKEN_REFRESH_MARGIN_MS = 30_000L
    private const val SNAPSHOT_FRESH_MS = 45 * 60 * 1000L
    private const val MAX_HTTP_BODY_BYTES = 512 * 1024
    private const val SNAPSHOT_KEY = "snapshot"
    private const val SNAPSHOT_ORIGIN_KEY = "snapshot_origin"
    private const val SNAPSHOT_CONFIG_KEY = "snapshot_configuration"
    private const val STUDIO_ACCOUNT = "studio_account"
    private const val CREDENTIALS_KEY = "credentials"
    private const val PENDING_KEY = "pending_oauth"

    private val operationMutex = Mutex()
    private val secureRandom = SecureRandom()

    /** Creates and stores a one-use PKCE challenge for the supplied loopback listener port. */
    fun loginUri(context: Context, port: Int): Uri {
        require(port in 1..65_535) { "El puerto local no es válido" }
        val appContext = context.applicationContext
        val configuration = configuration(appContext)
            ?: throw IllegalStateException("Home Assistant no está configurado")
        val root = HomeVault.load(appContext)
            ?: throw IllegalStateException("No se pudo leer el estado protegido")
        check(bindStoredState(appContext, root, configuration)) {
            "No se pudo limpiar el estado anterior de Home Assistant"
        }

        val verifier = randomUrlToken(32)
        val state = randomUrlToken(32)
        val clientId = "http://$LOOPBACK_HOST:$port$CLIENT_PATH"
        val redirectUri = "$clientId/callback"
        val now = System.currentTimeMillis()
        root.put(
            PENDING_KEY,
            JSONObject()
                .put("port", port)
                .put("state", state)
                .put("verifier", verifier)
                .put("client_id", clientId)
                .put("redirect_uri", redirectUri)
                .put("origin", configuration.baseUrl)
                .put("configuration", configuration.fingerprint)
                .put("expires_at", now + PENDING_TTL_MS)
        )
        check(HomeVault.save(appContext, root)) { "No se pudo guardar el inicio de sesión protegido" }

        return Uri.parse("${configuration.baseUrl}/auth/authorize").buildUpon()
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
        val appContext = context.applicationContext
        val configuration = configuration(appContext) ?: return@withLock false
        withContext(Dispatchers.IO) { authorizeInternal(appContext, uri, configuration) }
    }

    fun linked(context: Context): Boolean {
        val root = HomeVault.load(context.applicationContext) ?: return false
        val credentials = root.optJSONObject(CREDENTIALS_KEY) ?: return false
        // Keep orphaned credentials visible as linked so the user can explicitly clear them.
        return credentials.nonEmptyString("refresh_token") != null &&
            credentials.nonEmptyString("client_id") != null
    }

    // New authorizations get a random, local namespace. Existing installations have
    // no such field yet. Keep their opaque namespace stable across token rotation.
    private fun studioIdentity(root: JSONObject, origin: String): String {
        val credentials = root.optJSONObject(CREDENTIALS_KEY) ?: return ""
        if (credentials.nonEmptyString("origin") != origin) return ""
        val refresh = credentials.nonEmptyString("refresh_token") ?: return ""
        val client = credentials.nonEmptyString("client_id") ?: return ""
        return root.nonEmptyString(STUDIO_ACCOUNT) ?: Base64.getUrlEncoder().withoutPadding().encodeToString(
            MessageDigest.getInstance("SHA-256").digest(
                "local-studio\n$origin\n$client\n$refresh".toByteArray(StandardCharsets.UTF_8)
            )
        )
    }

    internal fun studioAccount(context: Context): String {
        val app = context.applicationContext
        val config = configuration(app) ?: return ""
        val root = HomeVault.load(app) ?: return ""
        return studioIdentity(root, config.baseUrl)
    }

    internal fun configuredEntities(context: Context): List<String> =
        configuration(context.applicationContext)?.stateEntities(expanded = true).orEmpty()

    /** No new authorization and no token in the editor or its saved state. */
    internal suspend fun studioSession(context: Context, expected: String): StudioSession? =
        withContext(Dispatchers.IO) {
            val app = context.applicationContext
            operationMutex.withLock {
                val config = configuration(app) ?: return@withContext null
                val root = HomeVault.load(app) ?: return@withContext null
                if (expected.isBlank() || expected != studioIdentity(root, config.baseUrl)) return@withContext null
                val previous = readCredentials(root) ?: return@withContext null
                val fresh = ensureFreshAccessToken(app, root, config, previous) ?: return@withContext null
                if (!configurationStillCurrent(app, config)) return@withContext null
                StudioSession(config.baseUrl, fresh.accessToken)
            }
        }

    private fun resetStudio(context: Context) {
        StudioHome.clear(context)
        StudioStore.clearBindings(context)
    }

    suspend fun logout(context: Context) = operationMutex.withLock {
        withContext(Dispatchers.IO) {
            val appContext = context.applicationContext
            val configuration = configuration(appContext)
            val root = HomeVault.load(appContext)
            val credentials = root?.optJSONObject(CREDENTIALS_KEY)?.let(::parseCredentials)
            if (configuration != null && credentials != null &&
                credentials.origin == configuration.baseUrl &&
                configurationStillCurrent(appContext, configuration)
            ) {
                // Home Assistant revokes refresh tokens through the token endpoint.
                httpRequest(
                    appContext,
                    configuration,
                    path = "/auth/token",
                    method = "POST",
                    form = linkedMapOf("action" to "revoke", "token" to credentials.refreshToken)
                )
            }
            HomeVault.clear(appContext, removeKey = true)
            resetStudio(appContext)
        }
    }

    /** Refreshes only configured Home Assistant entities. */
    suspend fun refresh(context: Context, minimumAgeMs: Long = 0): Boolean = operationMutex.withLock {
        withContext(Dispatchers.IO) {
            val app = context.applicationContext
            val configuration = configuration(app) ?: return@withContext false
            val root = HomeVault.load(app) ?: return@withContext false
            if (!bindStoredState(app, root, configuration)) return@withContext false

            val expanded = Store.widgets(app).any { it.kind == Kind.HOME && it.style.details }
            val requestedEntities = configuration.stateEntities(expanded)
            if (requestedEntities.isEmpty()) return@withContext linked(app)

            val previous = snapshotFor(root, configuration)
            if (minimumAgeMs > 0 && !previous.stale && !previous.partial &&
                System.currentTimeMillis() - previous.updated in 0L until minimumAgeMs
            ) return@withContext true

            refreshInternal(app, root, configuration, requestedEntities, expanded, previous)
        }
    }

    fun snapshot(context: Context): HomeSnapshot {
        val appContext = context.applicationContext
        val configuration = configuration(appContext) ?: return HomeSnapshot()
        val root = HomeVault.load(appContext) ?: return HomeSnapshot()
        if (!bindStoredState(appContext, root, configuration)) return HomeSnapshot()
        return snapshotFor(root, configuration)
    }

    internal fun pkceChallenge(verifier: String): String = Base64.getUrlEncoder().withoutPadding()
        .encodeToString(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(StandardCharsets.US_ASCII)))

    private suspend fun authorizeInternal(context: Context, uri: Uri, configuration: Configuration): Boolean {
        val root = HomeVault.load(context) ?: return false
        if (!bindStoredState(context, root, configuration)) return false
        val pending = root.optJSONObject(PENDING_KEY) ?: return false
        if (pending.nonEmptyString("origin") != configuration.baseUrl ||
            pending.nonEmptyString("configuration") != configuration.fingerprint ||
            !isExpectedCallback(uri, pending)
        ) return false

        val expectedState = pending.nonEmptyString("state") ?: return false
        val callbackState = uri.getQueryParameters("state").singleOrNull() ?: return false
        if (!constantTimeEquals(expectedState, callbackState)) return false

        val now = System.currentTimeMillis()
        if (pending.optLong("expires_at", 0L) < now || uri.getQueryParameter("error") != null) {
            root.remove(PENDING_KEY)
            HomeVault.save(context, root)
            return false
        }

        val code = uri.getQueryParameters("code").singleOrNull()
            ?.takeIf { it.isNotBlank() && it.length <= 4_096 }
            ?: return false
        val clientId = pending.nonEmptyString("client_id") ?: return false
        val verifier = pending.nonEmptyString("verifier") ?: return false
        root.remove(PENDING_KEY)
        if (!HomeVault.save(context, root)) return false

        val response = httpRequest(
            context,
            configuration,
            path = "/auth/token",
            method = "POST",
            form = linkedMapOf(
                "grant_type" to "authorization_code",
                "code" to code,
                "client_id" to clientId,
                "code_verifier" to verifier
            )
        ) ?: return false
        if (response.status !in 200..299 || !configurationStillCurrent(context, configuration)) return false

        val tokenJson = parseJson(response.body) ?: return false
        val accessToken = tokenJson.nonEmptyString("access_token") ?: return false
        val refreshToken = tokenJson.nonEmptyString("refresh_token") ?: return false
        val expiresIn = tokenJson.longValue("expires_in")?.coerceIn(1L, TimeUnit.DAYS.toSeconds(365)) ?: return false
        val credentials = Credentials(
            accessToken = accessToken,
            refreshToken = refreshToken,
            clientId = clientId,
            origin = configuration.baseUrl,
            expiresAt = System.currentTimeMillis() + TimeUnit.SECONDS.toMillis(expiresIn)
        )
        root.put(CREDENTIALS_KEY, credentials.toJson())
        root.put(STUDIO_ACCOUNT, randomUrlToken(24))
        val saved = HomeVault.save(context, root)
        if (saved) resetStudio(context)
        return saved
    }

    private fun isExpectedCallback(uri: Uri, pending: JSONObject): Boolean {
        val port = pending.optInt("port", -1)
        val expectedRedirect = "http://$LOOPBACK_HOST:$port$CALLBACK_PATH"
        return pending.nonEmptyString("redirect_uri") == expectedRedirect &&
            uri.scheme == "http" &&
            uri.host == LOOPBACK_HOST &&
            uri.port == port &&
            uri.encodedPath == CALLBACK_PATH &&
            uri.encodedUserInfo == null &&
            uri.fragment == null &&
            uri.getQueryParameters("state").size == 1 &&
            ((uri.getQueryParameters("code").size == 1 && uri.getQueryParameters("error").isEmpty()) ||
                (uri.getQueryParameters("error").size == 1 && uri.getQueryParameters("code").isEmpty()))
    }

    private suspend fun refreshInternal(
        context: Context,
        root: JSONObject,
        configuration: Configuration,
        requestedEntities: List<String>,
        expanded: Boolean,
        previous: HomeSnapshot
    ): Boolean {
        val initialCredentials = readCredentials(root)?.takeIf { it.origin == configuration.baseUrl }
            ?: return markStale(context, root, configuration, previous)
        var currentCredentials = ensureFreshAccessToken(context, root, configuration, initialCredentials)
            ?: return markStale(context, root, configuration, previous)

        var results = fetchAllowedStates(context, configuration, currentCredentials.accessToken, requestedEntities)
        if (results.values.any { it.status == 401 }) {
            currentCredentials = requestRefreshedTokens(context, root, configuration, currentCredentials)
                ?: return markStale(context, root, configuration, previous)
            results = results.mapValues { (entityId, result) ->
                if (result.status == 401) fetchState(context, configuration, entityId, currentCredentials.accessToken) else result
            }
        }

        val allStatesFetched = requestedEntities.all { results[it]?.state != null }
        val anyStateFetched = requestedEntities.any { results[it]?.state != null }
        val energy = configuration.energyEntity?.let { results[it]?.state }
        val counter = configuration.counterEntity?.let { results[it]?.state }
        val issueGroups = configuration.issuesEntity?.let { results[it]?.state?.attributes }
            ?.let { attributes -> HomeValueParser.attributeText(attributes, configuration.issuesAttribute) }
            ?.let(HouseReadings::issueNames)

        val extra = when {
            !anyStateFetched -> previous.details
            !expanded -> previous.details
            else -> HouseReadings.fromSensors(
                energyAttributes = energy?.attributes,
                energyState = energy?.state,
                monthAttribute = configuration.monthAttribute,
                yesterdayAttribute = configuration.yesterdayAttribute,
                invoiceAttribute = configuration.invoiceAttribute,
                projectedAttribute = configuration.projectedAttribute,
                plugs = configuration.plugPowerEntity?.let { results[it]?.state?.state },
                humidity = null,
                mopBattery = configuration.vacuumBatteryEntity?.let { results[it]?.state?.state },
                bellBattery = configuration.bellBatteryEntity?.let { results[it]?.state?.state },
                visits = HomeValueParser.count(counter?.state),
                lastChange = counter?.changed
            ).copy(issueGroups = issueGroups)
        }
        val next = HomeSnapshot(
            watts = stateValue(results, configuration.powerEntity, previous.watts) {
                HomeValueParser.number(it)
            },
            kwh = energy?.let {
                HomeValueParser.configuredNumber(
                    it.state, it.attributes, configuration.energyAttribute, stateWhenAttributeEmpty = true
                )
            } ?: if (configuration.energyEntity?.let(results::get)?.status == 200) null else previous.kwh,
            visits = stateValue(results, configuration.counterEntity, previous.visits) {
                HomeValueParser.count(it)
            },
            mop = stateValue(results, configuration.vacuumEntity, previous.mop) {
                HomeValueParser.vacuumState(it)
            },
            issues = stateValue(results, configuration.issuesEntity, previous.issues) {
                HomeValueParser.count(it)
            },
            updated = if (anyStateFetched) System.currentTimeMillis() else previous.updated,
            stale = !anyStateFetched,
            partial = anyStateFetched && !allStatesFetched,
            details = extra
        )
        if (!configurationStillCurrent(context, configuration)) return false
        root.put(SNAPSHOT_KEY, next.toJson())
        root.put(SNAPSHOT_ORIGIN_KEY, configuration.baseUrl)
        root.put(SNAPSHOT_CONFIG_KEY, configuration.fingerprint)
        val saved = HomeVault.save(context, root)
        return saved && anyStateFetched
    }

    private fun <T> stateValue(
        results: Map<String, StateResult>,
        entityId: String?,
        previous: T?,
        parse: (String?) -> T?
    ): T? {
        if (entityId.isNullOrBlank()) return previous
        val result = results[entityId] ?: return previous
        if (result.status != 200) return previous
        return parse(result.state?.state)
    }

    private suspend fun fetchAllowedStates(
        context: Context,
        configuration: Configuration,
        accessToken: String,
        sensors: List<String>
    ): Map<String, StateResult> = coroutineScope {
        sensors.distinct().map { entityId ->
            async(Dispatchers.IO) {
                entityId to fetchState(context, configuration, entityId, accessToken)
            }
        }.awaitAll().toMap()
    }

    private fun fetchState(
        context: Context,
        configuration: Configuration,
        entityId: String,
        accessToken: String
    ): StateResult {
        if (!entityPattern.matches(entityId)) return StateResult(status = -1)
        val response = httpRequest(
            context,
            configuration,
            path = "/api/states/$entityId",
            method = "GET",
            bearerToken = accessToken
        ) ?: return StateResult(status = -1)
        if (response.status != 200) return StateResult(status = response.status)
        val json = parseJson(response.body) ?: return StateResult(status = -1)
        if (json.nonEmptyString("entity_id") != entityId) return StateResult(status = -1)
        val state = json.nonEmptyString("state")
        val attributes = json.optJSONObject("attributes") ?: JSONObject()
        return StateResult(status = 200, state = EntityState(state, attributes, json.nonEmptyString("last_changed")))
    }

    private fun ensureFreshAccessToken(
        context: Context,
        root: JSONObject,
        configuration: Configuration,
        credentials: Credentials
    ): Credentials? {
        if (credentials.origin != configuration.baseUrl) return null
        if (credentials.accessToken.isNotBlank() &&
            credentials.expiresAt > System.currentTimeMillis() + TOKEN_REFRESH_MARGIN_MS
        ) return credentials
        return requestRefreshedTokens(context, root, configuration, credentials)
    }

    private fun requestRefreshedTokens(
        context: Context,
        root: JSONObject,
        configuration: Configuration,
        credentials: Credentials
    ): Credentials? {
        if (credentials.origin != configuration.baseUrl) return null
        val response = httpRequest(
            context,
            configuration,
            path = "/auth/token",
            method = "POST",
            form = linkedMapOf(
                "grant_type" to "refresh_token",
                "refresh_token" to credentials.refreshToken,
                "client_id" to credentials.clientId
            )
        ) ?: return null
        if (response.status !in 200..299 || !configurationStillCurrent(context, configuration)) return null
        val json = parseJson(response.body) ?: return null
        val accessToken = json.nonEmptyString("access_token") ?: return null
        val refreshToken = json.nonEmptyString("refresh_token") ?: credentials.refreshToken
        val expiresIn = json.longValue("expires_in")?.coerceIn(1L, TimeUnit.DAYS.toSeconds(365)) ?: return null
        val updated = credentials.copy(
            accessToken = accessToken,
            refreshToken = refreshToken,
            expiresAt = System.currentTimeMillis() + TimeUnit.SECONDS.toMillis(expiresIn)
        )
        root.put(STUDIO_ACCOUNT, studioIdentity(root, configuration.baseUrl))
        root.put(CREDENTIALS_KEY, updated.toJson())
        return updated.takeIf { HomeVault.save(context, root) }
    }

    private fun readCredentials(root: JSONObject): Credentials? =
        root.optJSONObject(CREDENTIALS_KEY)?.let(::parseCredentials)

    private fun parseCredentials(stored: JSONObject): Credentials? {
        val refreshToken = stored.nonEmptyString("refresh_token") ?: return null
        val clientId = stored.nonEmptyString("client_id") ?: return null
        val origin = stored.nonEmptyString("origin") ?: return null
        return Credentials(
            accessToken = stored.nonEmptyString("access_token") ?: "",
            refreshToken = refreshToken,
            clientId = clientId,
            origin = origin,
            expiresAt = stored.optLong("expires_at", 0L).coerceAtLeast(0L)
        )
    }

    private fun bindStoredState(context: Context, root: JSONObject, configuration: Configuration): Boolean {
        var changed = false
        val credentials = root.optJSONObject(CREDENTIALS_KEY)
        if (credentials != null && credentials.nonEmptyString("origin") != configuration.baseUrl) {
            root.remove(CREDENTIALS_KEY)
            root.remove(STUDIO_ACCOUNT)
            resetStudio(context)
            changed = true
        }
        val pending = root.optJSONObject(PENDING_KEY)
        if (pending != null && (pending.nonEmptyString("origin") != configuration.baseUrl ||
                pending.nonEmptyString("configuration") != configuration.fingerprint)
        ) {
            root.remove(PENDING_KEY)
            changed = true
        }
        val snapshot = root.optJSONObject(SNAPSHOT_KEY)
        if (snapshot != null && (root.nonEmptyString(SNAPSHOT_ORIGIN_KEY) != configuration.baseUrl ||
                root.nonEmptyString(SNAPSHOT_CONFIG_KEY) != configuration.fingerprint)
        ) {
            root.remove(SNAPSHOT_KEY)
            root.remove(SNAPSHOT_ORIGIN_KEY)
            root.remove(SNAPSHOT_CONFIG_KEY)
            changed = true
        }
        return !changed || HomeVault.save(context, root)
    }

    private fun snapshotFor(root: JSONObject, configuration: Configuration): HomeSnapshot {
        if (root.nonEmptyString(SNAPSHOT_ORIGIN_KEY) != configuration.baseUrl ||
            root.nonEmptyString(SNAPSHOT_CONFIG_KEY) != configuration.fingerprint
        ) return HomeSnapshot()
        val snapshot = root.optJSONObject(SNAPSHOT_KEY)?.toHomeSnapshot() ?: return HomeSnapshot()
        val age = System.currentTimeMillis() - snapshot.updated
        return if (snapshot.updated <= 0L || age < 0L || age > SNAPSHOT_FRESH_MS) {
            snapshot.copy(stale = true)
        } else {
            snapshot
        }
    }

    private fun markStale(
        context: Context,
        root: JSONObject,
        configuration: Configuration,
        previous: HomeSnapshot
    ): Boolean {
        if (!configurationStillCurrent(context, configuration)) return false
        root.put(SNAPSHOT_KEY, previous.copy(stale = true).toJson())
        root.put(SNAPSHOT_ORIGIN_KEY, configuration.baseUrl)
        root.put(SNAPSHOT_CONFIG_KEY, configuration.fingerprint)
        HomeVault.save(context, root)
        return false
    }

    private fun httpRequest(
        context: Context,
        configuration: Configuration,
        path: String,
        method: String,
        bearerToken: String? = null,
        form: Map<String, String>? = null,
        jsonBody: String? = null
    ): HttpResponse? {
        if (!configurationStillCurrent(context, configuration)) return null
        var connection: HttpURLConnection? = null
        return try {
            connection = URL(configuration.baseUrl + path).openConnection() as HttpURLConnection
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

    private fun configuration(context: Context): Configuration? {
        val connections = Connections.read(context.applicationContext)
        // Authorization precedes sensor selection in the studio.
        if (connections.validationError() != null) return null
        val baseUrl = validatedHttpsBase(connections["HA_URL"]) ?: return null
        val fingerprintInput = Connections.fields.sorted().joinToString("\n") { key ->
            "$key=${connections[key]}"
        }
        val fingerprint = Base64.getUrlEncoder().withoutPadding().encodeToString(
            MessageDigest.getInstance("SHA-256").digest(fingerprintInput.toByteArray(StandardCharsets.UTF_8))
        )
        fun entity(key: String) = connections[key].takeIf { entityPattern.matches(it) }
        fun attribute(key: String) = connections[key].takeIf { it.isNotBlank() && attributePattern.matches(it) }
        return Configuration(
            baseUrl = baseUrl,
            fingerprint = fingerprint,
            powerEntity = entity("POWER_ENTITY"),
            energyEntity = entity("ENERGY_ENTITY"),
            counterEntity = entity("COUNTER_ENTITY"),
            vacuumEntity = entity("VACUUM_ENTITY"),
            issuesEntity = entity("ISSUES_ENTITY"),
            plugPowerEntity = entity("PLUG_POWER_ENTITY"),
            vacuumBatteryEntity = entity("VACUUM_BATTERY_ENTITY"),
            bellBatteryEntity = entity("BELL_BATTERY_ENTITY"),
            energyAttribute = attribute("ENERGY_ATTRIBUTE").orEmpty(),
            monthAttribute = attribute("MONTH_ATTRIBUTE").orEmpty(),
            yesterdayAttribute = attribute("YESTERDAY_ATTRIBUTE").orEmpty(),
            invoiceAttribute = attribute("INVOICE_ATTRIBUTE").orEmpty(),
            projectedAttribute = attribute("PROJECTED_ATTRIBUTE").orEmpty(),
            issuesAttribute = attribute("ISSUES_ATTRIBUTE").orEmpty()
        )
    }

    private fun validatedHttpsBase(value: String): String? {
        if (value.isBlank() || value.length > 2_048) return null
        val uri = runCatching { URI(value).parseServerAuthority() }.getOrNull() ?: return null
        if (uri.isOpaque || uri.scheme != "https" || uri.host.isNullOrBlank() ||
            uri.rawUserInfo != null || uri.rawQuery != null || uri.rawFragment != null ||
            uri.rawPath !in listOf("", "/") || '%' in uri.rawAuthority ||
            uri.port !in -1..65_535 || uri.port == 0
        ) return null
        return "https://${uri.rawAuthority.lowercase(Locale.ROOT)}"
    }

    private fun configurationStillCurrent(context: Context, expected: Configuration): Boolean {
        val current = configuration(context) ?: return false
        return current.baseUrl == expected.baseUrl && current.fingerprint == expected.fingerprint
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

    private val entityPattern = Regex("[a-z][a-z0-9_]{0,62}\\.[a-z0-9_]{1,190}")
    private val attributePattern = Regex("[a-zA-Z0-9_]{1,100}")

    private data class Configuration(
        val baseUrl: String,
        val fingerprint: String,
        val powerEntity: String?,
        val energyEntity: String?,
        val counterEntity: String?,
        val vacuumEntity: String?,
        val issuesEntity: String?,
        val plugPowerEntity: String?,
        val vacuumBatteryEntity: String?,
        val bellBatteryEntity: String?,
        val energyAttribute: String,
        val monthAttribute: String,
        val yesterdayAttribute: String,
        val invoiceAttribute: String,
        val projectedAttribute: String,
        val issuesAttribute: String
    ) {
        fun stateEntities(expanded: Boolean): List<String> = listOfNotNull(
            powerEntity,
            energyEntity,
            counterEntity,
            vacuumEntity,
            issuesEntity,
            plugPowerEntity.takeIf { expanded },
            vacuumBatteryEntity.takeIf { expanded },
            bellBatteryEntity.takeIf { expanded }
        ).distinct()
    }

    private data class HttpResponse(val status: Int, val body: String)

    private data class EntityState(val state: String?, val attributes: JSONObject, val changed: String?)

    private data class StateResult(val status: Int, val state: EntityState? = null)

    private data class Credentials(
        val accessToken: String,
        val refreshToken: String,
        val clientId: String,
        val origin: String,
        val expiresAt: Long
    ) {
        fun toJson(): JSONObject = JSONObject()
            .put("access_token", accessToken)
            .put("refresh_token", refreshToken)
            .put("client_id", clientId)
            .put("origin", origin)
            .put("expires_at", expiresAt)
    }
}
