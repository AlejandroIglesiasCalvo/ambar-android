package dev.ambar.widgets.studio

import android.content.Context
import dev.ambar.widgets.home.EncryptedStore
import dev.ambar.widgets.home.HomeClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** Reuses Casa's authorization and the existing shared worker; no continuous service. */
internal object StudioHome {
    private val vault = EncryptedStore("ambar_sensor_cache", "dev.ambar.widgets.sensors.v1")
    private val refreshLock = Mutex()
    private val cacheLock = Any()
    private class Cache(val owner: String, val values: Map<String, Reading>)
    private var cache: Cache? = null
    private var generation = 0L

    fun account(c: Context): String = HomeClient.studioAccount(c)

    /** Keep the picker useful even when an older HA rejects filtered discovery. */
    suspend fun entities(c: Context, domains: List<String>): Map<String, String> = withContext(Dispatchers.IO) {
        val wanted = StudioRegistry.filter(domains)
        if (wanted.isEmpty()) return@withContext emptyMap()
        val owner = account(c)
        if (owner.isBlank()) return@withContext emptyMap()
        val local = HomeClient.configuredEntities(c)
            .filter { it.substringBefore('.') in wanted }
            .associateWith { it }
        val found = HomeClient.studioSession(c, owner)?.entities(wanted).orEmpty()
        if (owner == account(c)) local + found else emptyMap()
    }

    private fun load(c: Context, owner: String): Map<String, Reading> = synchronized(cacheLock) {
        val current = cache
        if (current != null) return if (current.owner == owner) current.values else emptyMap()
        val root = vault.load(c) ?: return emptyMap()
        if (root.optString("owner") != owner) return emptyMap()
        val rows = root.optJSONObject("rows") ?: return emptyMap()
        val result = buildMap {
            for (id in rows.keys()) {
                val row = rows.optJSONObject(id) ?: continue
                val value = SensorReadings.decode(row) ?: continue
                put(id, value)
            }
        }
        cache = Cache(owner, result)
        result
    }

    /** Local snapshot only. The renderer never performs network I/O. */
    fun reading(c: Context, binding: Binding): Reading? {
        if (!ControlPolicy.valid(Part.SENSOR, binding) || binding.account != account(c)) return null
        return load(c, binding.account)[binding.entity]?.let { SensorReadings.asOf(it, System.currentTimeMillis()) }
    }

    /** At most one state and one optional history query per distinct selected sensor. */
    internal fun requests(blocks: List<Block>, owner: String): Map<String, Boolean> {
        if (owner.isBlank()) return emptyMap()
        val requests = linkedMapOf<String, Boolean>()
        for (block in blocks) {
            if (block.part !in listOf(Part.SENSOR, Part.GRAPH, Part.GAUGE)) continue
            val binding = block.binding ?: continue
            if (binding.account != owner || !ControlPolicy.valid(block.part, binding)) continue
            requests[binding.entity] = requests[binding.entity] == true || block.part == Part.GRAPH
        }
        return requests
    }

    suspend fun refresh(c: Context, blocks: List<Block>): Boolean = withContext(Dispatchers.IO) {
        refreshLock.withLock {
            val epoch = synchronized(cacheLock) { generation }
            val owner = account(c)
            val requested = requests(blocks, owner)
            if (requested.isEmpty()) {
                synchronized(cacheLock) {
                    if (generation == epoch && (cache?.values?.isNotEmpty() != false)) {
                        vault.clear(c)
                        cache = Cache(owner, emptyMap())
                    }
                }
                return@withLock true
            }
            val previous = load(c, owner)
            val session = HomeClient.studioSession(c, owner)
            val now = System.currentTimeMillis()
            val workers = Semaphore(4)
            val rows = coroutineScope {
                requested.map { (id, graph) ->
                    async {
                        workers.withPermit {
                            currentCoroutineContext().ensureActive()
                            val old = previous[id]
                            val current = if (session != null && account(c) == owner) {
                                SensorReadings.fromState(id, session.state(id), now)
                            } else null
                            val reading = when {
                                current == null -> old?.copy(stale = true,
                                    samples = if (graph && now - old.timestamp in 0L..86_400_000L)
                                        old.samples else emptyList())
                                graph && session != null -> {
                                    currentCoroutineContext().ensureActive()
                                    val range = SensorHistory(old?.takeIf { it.unit == current.unit }, now)
                                    val raw = if (account(c) == owner) session.history(id, range) else null
                                    current.copy(samples = range.samples(id, raw))
                                }
                                else -> current
                            }
                            reading?.let { id to it }
                        }
                    }
                }.awaitAll().filterNotNull().toMap()
            }
            currentCoroutineContext().ensureActive()
            if (owner != account(c)) return@withLock false
            val encoded = JSONObject()
            for ((id, row) in rows) encoded.put(id, SensorReadings.encode(row))
            val saved = synchronized(cacheLock) {
                if (epoch != generation) return@synchronized false
                cache = Cache(owner, rows)
                vault.save(c, JSONObject().put("owner", owner).put("rows", encoded))
            }
            saved && rows.values.any { !it.stale }
        }
    }

    suspend fun execute(c: Context, binding: Binding, stillCurrent: () -> Boolean = { true }): Boolean =
        withContext(Dispatchers.IO) {
            if (!ControlPolicy.valid(Part.ACTION, binding) || !ControlActivity.unlocked(c)) return@withContext false
            val session = HomeClient.studioSession(c, binding.account) ?: return@withContext false
            currentCoroutineContext().ensureActive()
            session.post(binding) {
                account(c) == binding.account && stillCurrent() && ControlActivity.unlocked(c)
            }
        }

    fun clear(c: Context) {
        synchronized(cacheLock) {
            generation++
            cache = null
            vault.clear(c, removeKey = true)
        }
    }
}
