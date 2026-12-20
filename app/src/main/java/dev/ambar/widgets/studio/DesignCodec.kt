package dev.ambar.widgets.studio

import dev.ambar.widgets.Style
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** Separate local storage, portable templates, and shell-only visual changes. */
internal object DesignCodec {
    const val MAX_BYTES = 65_536
    private val key = Regex("[A-Za-z0-9_.-]{1,96}")
    private val color = Regex("#[a-fA-F0-9]{6}")
    private val entity = Regex("[a-z][a-z0-9_]{0,62}\\.[a-z0-9_]{1,190}")
    private val forbidden = Regex("[\\p{Cc}\\u202A-\\u202E\\u2066-\\u2069]")
    private val bindable = setOf(Part.ACTION, Part.SENSOR, Part.GAUGE, Part.GRAPH)

    private fun plain(value: String, max: Int): Boolean =
        value.length <= max && !forbidden.containsMatchIn(value) &&
            value.toByteArray().toString(Charsets.UTF_8) == value

    private fun validate(d: Design) {
        require(key.matches(d.id) && d.revision >= 0L)
        require(plain(d.name, 64) && d.name.isNotBlank())
        for (l in listOfNotNull(d.base, d.compact, d.wide)) {
            require(l.blocks.size in 1..12 && l.columns in 0..2)
            require(l.opacity in 0..100 && l.scale in .85f..1.15f)
            require(l.accent ushr 24 == 255)
            val keys = mutableSetOf<String>()
            for (b in l.blocks) {
                require(key.matches(b.key) && keys.add(b.key))
                require(b.span in 1..2 && b.weight in 1..3 && b.count in 1..6)
                require(plain(b.text, 160))
                require(b.min >= -1e9f && b.max <= 1e9f && b.min < b.max)
                val link = b.binding ?: continue
                require(b.part in bindable && entity.matches(link.entity))
                require(plain(link.label, 160) && plain(link.account, 256) && plain(link.parameter, 96))
                if (b.part == Part.ACTION) {
                    require(entity.matches(link.service) && link.account.isNotBlank())
                    require(link.entity.substringAfter('.') !in setOf("all", "none"))
                } else require(link.service.isEmpty() && link.parameter.isEmpty())
            }
        }
    }

    /** Never transfer names, free text, local IDs, sensor identifiers, readings, or permissions. */
    fun export(d: Design): String = encode(d, false).toString()

    fun decode(text: String): Design = checked { design(document(text), false) }

    internal fun local(d: Design): JSONObject = encode(d, true)
    internal fun stored(json: JSONObject): Design = design(json, true)

    internal fun nativeStyle(old: Style, lock: Boolean, text: String): Style = checked {
        val root = document(text)
        root.only("base")
        val base = root.getJSONObject("base")
        base.only("opacity", "scale", "accent")
        require(base.length() > 0)
        val updated = old.copy(accent = base.accent(old.accent),
            opacity = base.integer("opacity", old.opacity), scale = base.number("scale", old.scale))
        require(updated.opacity in (if (lock) 0 else 55)..100 && updated.scale in .85f..1.15f)
        updated
    }

    private fun encode(d: Design, local: Boolean): JSONObject {
        validate(d)
        fun layout(l: Layout) = JSONObject().apply {
            put("accent", "#" + (l.accent and 0xffffff).toString(16).padStart(6, '0'))
            put("opacity", l.opacity)
            put("scale", l.scale.toDouble())
            put("columns", l.columns)
            put("blocks", JSONArray().apply {
                for (b in l.blocks) put(JSONObject().apply {
                    put("part", b.part.name)
                    put("span", b.span)
                    put("weight", b.weight)
                    put("count", b.count)
                    put("min", b.min.toDouble())
                    put("max", b.max.toDouble())
                    if (local) {
                        put("key", b.key)
                        put("text", b.text)
                        b.binding?.let { link ->
                            put("binding", JSONObject().apply {
                                put("entity", link.entity)
                                put("label", link.label)
                                put("service", link.service)
                                put("confirm", link.confirm)
                                put("account", link.account)
                                put("parameter", link.parameter)
                            })
                        }
                    }
                })
            })
        }
        return JSONObject().apply {
            put("version", 1)
            put("name", if (local) d.name else "Diseño compartido")
            put("base", layout(d.base))
            d.compact?.let { put("compact", layout(it)) }
            d.wide?.let { put("wide", layout(it)) }
            if (local) {
                put("id", d.id)
                put("revision", d.revision)
            }
        }
    }

    private fun design(root: JSONObject, local: Boolean): Design {
        if (!local) root.only("version", "name", "base", "compact", "wide")
        require(root.integer("version", 0) == 1)
        fun block(j: JSONObject): Block {
            if (!local) j.only("part", "span", "weight", "count", "min", "max", "text")
            val part = Part.valueOf(j.get("part") as String)
            val link = if (local && j.has("binding")) j.getJSONObject("binding").let {
                Binding(it.getString("entity"), it.getString("label"), it.getString("service"),
                    it.getBoolean("confirm"), it.getString("account"), it.getString("parameter"))
            } else null
            return Block(
                part, if (local) j.getString("key") else UUID.randomUUID().toString(),
                j.integer("span", 1), j.integer("weight", 1), j.integer("count", 2),
                if (j.has("text")) j.get("text") as String else "",
                j.number("min", 0f), j.number("max", 100f), link
            ).also { if (!local && part != Part.TEXT) require(it.text.isEmpty()) }
        }
        fun layout(j: JSONObject): Layout {
            if (!local) j.only("accent", "opacity", "scale", "columns", "blocks")
            val items = j.getJSONArray("blocks")
            require(items.length() in 1..12)
            return Layout(List(items.length()) { block(items.getJSONObject(it)) },
                j.accent(0xfff2bb72.toInt()), j.integer("opacity", 75), j.number("scale", 1f),
                j.integer("columns", 0))
        }
        return Design(
            if (root.has("name")) root.get("name") as String else "Diseño importado",
            layout(root.getJSONObject("base")),
            if (root.has("compact")) layout(root.getJSONObject("compact")) else null,
            if (root.has("wide")) layout(root.getJSONObject("wide")) else null,
            if (local) root.getString("id") else UUID.randomUUID().toString(),
            if (local) root.getLong("revision") else 0
        ).also(::validate)
    }

    /** Patches cannot insert a block, expose another source, edit a label or target a service. */
    internal fun visual(d: Design, text: String): Design = checked {
        val root = document(text)
        root.only("base", "compact", "wide")
        require(root.length() > 0)
        fun patch(name: String, current: Layout?): Layout? {
            if (!root.has(name)) return current
            val l = requireNotNull(current)
            val j = root.getJSONObject(name)
            require(j.length() > 0)
            if (l.blocks.any { it.part == Part.ACTION }) j.only("accent", "opacity", "scale")
            else j.only("accent", "opacity", "scale", "columns", "order")
            val blocks = if (j.has("order")) {
                val order = j.getJSONArray("order")
                require(order.length() == l.blocks.size)
                val indices = List(order.length()) { order.get(it) as Int }
                require(indices.toSet() == l.blocks.indices.toSet())
                indices.map { l.blocks[it] }
            } else l.blocks
            return l.copy(blocks = blocks, accent = j.accent(l.accent),
                opacity = j.integer("opacity", l.opacity), scale = j.number("scale", l.scale),
                columns = j.integer("columns", l.columns))
        }
        d.copy(base = requireNotNull(patch("base", d.base)), compact = patch("compact", d.compact),
            wide = patch("wide", d.wide)).also(::validate)
    }

    private fun JSONObject.only(vararg names: String) {
        require(keys().asSequence().all { it in names })
    }

    private fun JSONObject.integer(name: String, default: Int): Int =
        if (has(name)) get(name) as Int else default

    private fun JSONObject.number(name: String, default: Float): Float =
        if (has(name)) (get(name) as Number).toFloat() else default

    private fun JSONObject.accent(default: Int): Int {
        if (!has("accent")) return default
        val s = get("accent") as String
        require(color.matches(s))
        return 0xff000000.toInt() or s.drop(1).toInt(16)
    }

    private inline fun <T> checked(read: () -> T): T = try {
        read()
    } catch (_: Exception) {
        // org.json errors can quote input, including a file accidentally selected by a user.
        throw IllegalArgumentException("Diseño no válido o incompatible con esta versión de Ámbar.")
    }

    private fun document(text: String): JSONObject {
        require(text.length <= MAX_BYTES && text.toByteArray().size <= MAX_BYTES)
        JsonShape(text).validate()
        return JSONObject(text)
    }
}

/**
 * Android's org.json accepts comments, unquoted names, duplicate properties and trailing data.
 * Restrict imported documents to the shallow v1 grammar before using the platform decoder.
 */
private class JsonShape(private val input: String) {
    private var pos = 0

    fun validate() {
        value(0)
        ws()
        require(pos == input.length)
    }

    private fun ws() {
        while (pos < input.length && input[pos] in " \t\r\n") pos++
    }

    private fun take(c: Char): Boolean {
        ws()
        if (input.getOrNull(pos) != c) return false
        pos++
        return true
    }

    private fun value(depth: Int) {
        require(depth <= 5)
        when {
            take('{') -> {
                val seen = mutableSetOf<String>()
                if (take('}')) return
                do {
                    require(take('"'))
                    val start = pos
                    while (input.getOrNull(pos)?.isLetter() == true) pos++
                    require(pos - start in 1..16 && seen.add(input.substring(start, pos)))
                    require(input[pos++] == '"' && take(':') && seen.size <= 12)
                    value(depth + 1)
                } while (take(','))
                require(take('}'))
            }
            take('[') -> {
                if (take(']')) return
                var count = 0
                do {
                    require(++count <= 12)
                    value(depth + 1)
                } while (take(','))
                require(take(']'))
            }
            take('"') -> {
                while (true) {
                    val ch = input[pos++]
                    if (ch == '"') return
                    require(ch >= ' ')
                    if (ch == '\\') {
                        val escape = input[pos++]
                        if (escape == 'u') repeat(4) { require(input[pos++].digitToIntOrNull(16) != null) }
                        else require(escape in "\"\\/bfnrt")
                    }
                }
            }
            else -> {
                val start = pos
                while (pos < input.length && input[pos] in "0123456789.+-eE") pos++
                require(pos - start in 1..32 && NUMBER.matches(input.substring(start, pos)))
            }
        }
    }

    companion object {
        private val NUMBER = Regex("-?(0|[1-9][0-9]*)(\\.[0-9]+)?([Ee][+-]?[0-9]+)?")
    }
}
