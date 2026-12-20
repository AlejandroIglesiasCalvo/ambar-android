package dev.ambar.widgets.studio

import android.content.Context
import dev.ambar.widgets.Store
import dev.ambar.widgets.Style
import dev.ambar.widgets.home.EncryptedStore
import dev.ambar.widgets.isLock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

/**
 * Each widget holds a snapshot, not an alias to the library. Edits and rollbacks publish
 * one encrypted record containing the new state, prior state, and increasing revision.
 */
internal object StudioStore {
    private val vault = EncryptedStore("ambar_designs", "dev.ambar.widgets.designs.v1")
    private const val LIBRARY_LIMIT = 64
    private const val STORAGE_LIMIT = 2 * 1024 * 1024
    private var cache: JSONObject? = null
    private val changes = MutableStateFlow(0L)
    val generation = changes.asStateFlow()

    private fun load(c: Context): JSONObject? = cache ?: vault.load(c)?.also { cache = it }

    private fun JSONObject.section(name: String): JSONObject = optJSONObject(name)
        ?: JSONObject().also { put(name, it) }

    private fun JSONObject.slot(id: Int) = section("widgets").section(id.toString())

    private fun state(c: Context, id: Int): JSONObject? =
        load(c)?.optJSONObject("widgets")?.optJSONObject(id.toString())

    private inline fun edit(c: Context, change: (JSONObject) -> Unit): Boolean = synchronized(this) {
        try {
            // Work on a private copy. Invalid input or a failed commit cannot mutate the live design.
            val root = JSONObject(requireNotNull(load(c)).toString())
            change(root)
            if (root.toString().toByteArray().size > STORAGE_LIMIT || !vault.save(c, root)) false
            else {
                cache = root
                changes.value += 1L
                true
            }
        } catch (_: Exception) {
            false
        }
    }

    @Synchronized fun library(c: Context): List<Design> {
        val items = load(c)?.optJSONObject("library") ?: return emptyList()
        return items.keys().asSequence().mapNotNull { id ->
            runCatching { DesignCodec.stored(items.getJSONObject(id)) }.getOrNull()
        }.toList().sortedBy { it.name.lowercase() }
    }

    private fun add(root: JSONObject, d: Design) {
        val items = root.section("library")
        val existing = items.optJSONObject(d.id)
        require(existing != null || items.length() < LIBRARY_LIMIT)
        val version = existing?.getLong("revision") ?: 0L
        require(d.revision == version)
        items.put(d.id, DesignCodec.local(d.copy(revision = version + 1)))
    }

    fun save(c: Context, d: Design): Boolean = edit(c) { add(it, d) }

    fun remove(c: Context, id: String, expectedRevision: Long? = null): Boolean = edit(c) {
        val items = it.section("library")
        val entry = items.getJSONObject(id)
        require(expectedRevision == null || expectedRevision == entry.getLong("revision"))
        items.remove(id)
    }

    @Synchronized fun get(c: Context, id: Int): Design? {
        val d = state(c, id)?.optJSONObject("current")?.optJSONObject("design") ?: return null
        return runCatching { DesignCodec.stored(d) }.getOrNull()
    }

    /** Style-only shell edits leave native widgets on their original renderer. */
    @Synchronized fun classic(c: Context, id: Int, original: Style): Style {
        val style = state(c, id)?.optJSONObject("current")?.optJSONObject("style") ?: return original
        return original.copy(accent = style.getInt("accent"), opacity = style.getInt("opacity"),
            scale = style.getDouble("scale").toFloat())
    }

    @Synchronized fun revision(c: Context, id: Int): Long = state(c, id)?.optLong("revision") ?: 0L

    @Synchronized fun canUndo(c: Context, id: Int): Boolean = state(c, id)?.has("prior") == true

    private fun replace(slot: JSONObject, current: JSONObject, keepPrior: Boolean = true) {
        val next = slot.optLong("revision") + 1
        if (keepPrior) slot.put("prior", slot.optJSONObject("current") ?: JSONObject())
        else slot.remove("prior")
        current.optJSONObject("design")?.put("revision", next)
        slot.put("current", current).put("revision", next)
    }

    private fun snapshot(d: Design) = JSONObject().put("design", DesignCodec.local(d))

    fun apply(c: Context, id: Int, d: Design, expectedRevision: Long? = null): Boolean = edit(c) {
        require(id > 0)
        val slot = it.slot(id)
        require(expectedRevision == null || slot.optLong("revision") == expectedRevision)
        replace(slot, snapshot(d))
    }

    fun restore(c: Context, id: Int, expectedRevision: Long? = null): Boolean = edit(c) {
        require(id > 0)
        val slot = it.slot(id)
        require(expectedRevision == null || expectedRevision == slot.optLong("revision"))
        replace(slot, JSONObject())
    }

    fun undo(c: Context, id: Int, expectedRevision: Long? = null): Boolean = edit(c) {
        val slot = it.slot(id)
        require(expectedRevision == null || expectedRevision == slot.optLong("revision"))
        replace(slot, slot.getJSONObject("prior"), keepPrior = false)
    }

    fun nativeSaved(c: Context, id: Int) {
        edit(c) {
            val slot = it.slot(id)
            val current = slot.optJSONObject("current") ?: JSONObject()
            current.remove("style")
            replace(slot, current, keepPrior = false)
        }
    }

    fun delete(c: Context, id: Int) {
        edit(c) { it.optJSONObject("widgets")?.remove(id.toString()) }
    }

    /** Logging out must also invalidate old click tokens and bindings in undo snapshots. */
    fun clearBindings(c: Context) {
        edit(c) { root ->
            fun clean(json: JSONObject): Boolean {
                val d = DesignCodec.stored(json)
                if (d.blocks().none { it.binding != null }) return false
                fun unbind(l: Layout) = l.copy(blocks = l.blocks.map { it.copy(binding = null) })
                val updated = DesignCodec.local(d.copy(
                    base = unbind(d.base), compact = d.compact?.let(::unbind),
                    wide = d.wide?.let(::unbind), revision = d.revision + 1))
                updated.keys().forEach { json.put(it, updated.get(it)) }
                return true
            }
            val items = root.section("library")
            items.keys().forEach { clean(items.getJSONObject(it)) }
            val slots = root.section("widgets")
            slots.keys().forEach { id ->
                val slot = slots.getJSONObject(id)
                slot.optJSONObject("prior")?.optJSONObject("design")?.let(::clean)
                val d = slot.optJSONObject("current")?.optJSONObject("design")
                if (d != null && clean(d)) slot.put("revision", d.getLong("revision"))
            }
        }
    }

    /** Only the provider can submit these after checking the calling UID. */
    @Synchronized internal fun accept(c: Context, nonce: String, id: Int?, expected: Long, text: String): Boolean {
        val native = if (id == null) null else {
            Store.widgets(c).firstOrNull { it.id == id } ?: return false
        }
        return edit(c) { root ->
            val receipts = root.optJSONArray("receipts") ?: JSONArray()
            require((0 until receipts.length()).none { receipts.getJSONObject(it).getString("n") == nonce })
            if (native == null) {
                add(root, DesignCodec.decode(text))
            } else {
                val slot = root.slot(native.id)
                require(expected == slot.optLong("revision"))
                val current = StudioRuntime.design(c, native)
                if (current != null) {
                    val updated = DesignCodec.visual(current, text)
                    replace(slot, snapshot(updated))
                } else {
                    val style = DesignCodec.nativeStyle(native.style, native.kind.isLock, text)
                    val visual = JSONObject().put("accent", style.accent).put("opacity", style.opacity)
                        .put("scale", style.scale.toDouble())
                    replace(slot, JSONObject().put("style", visual))
                }
            }
            // Persist an acknowledgement with the write, including across provider process death.
            val last = JSONArray()
            for (i in maxOf(0, receipts.length() - 63) until receipts.length()) last.put(receipts.get(i))
            last.put(JSONObject().put("n", nonce).put("r", if (id != null) expected + 1 else 1L))
            root.put("receipts", last)
        }
    }

    @Synchronized internal fun receipt(c: Context, nonce: String): Long? {
        val a = load(c)?.optJSONArray("receipts") ?: return null
        for (i in 0 until a.length()) {
            val r = a.getJSONObject(i)
            if (r.getString("n") == nonce) return r.getLong("r")
        }
        return null
    }
}
