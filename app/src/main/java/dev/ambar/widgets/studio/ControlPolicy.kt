package dev.ambar.widgets.studio

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.security.MessageDigest
import java.util.Base64

/** Only a binding selected locally can describe an operation. Never trust a template's caption. */
internal object ControlPolicy {
    private val idPattern = Regex("[a-z][a-z0-9_]{0,62}\\.[a-z0-9_]{1,190}")
    private val temperature = Regex("[0-9]{1,2}(\\.[0-9])?")
    private val operations = linkedMapOf(
        "light.turn_on" to "Encender",
        "light.turn_off" to "Apagar",
        "switch.turn_on" to "Encender",
        "switch.turn_off" to "Apagar",
        "vacuum.start" to "Limpiar",
        "vacuum.pause" to "Pausar",
        "vacuum.stop" to "Detener",
        "vacuum.return_to_base" to "Volver a la base",
        "climate.set_temperature" to "Ajustar temperatura",
        "climate.turn_on" to "Encender",
        "climate.turn_off" to "Apagar",
        "scene.turn_on" to "Activar escena",
        "automation.trigger" to "Ejecutar automatización",
        "script.turn_on" to "Ejecutar script"
    )

    fun domains(part: Part): List<String> = when (part) {
        Part.ACTION -> operations.keys.map { it.substringBefore('.') }.distinct()
        Part.SENSOR -> listOf("sensor", "binary_sensor", "counter", "input_number", "number", "input_boolean")
        Part.GRAPH, Part.GAUGE -> listOf("sensor", "counter", "input_number", "number")
        else -> emptyList()
    }

    fun supports(part: Part, entity: String): Boolean =
        idPattern.matches(entity) && entity.substringAfter('.') !in setOf("all", "none") &&
            entity.substringBefore('.') in domains(part)

    fun options(entity: String) = operations.filterKeys { it.substringBefore('.') == entity.substringBefore('.') }

    fun title(binding: Binding): String = when (binding.service) {
        "climate.set_temperature" -> "Ajustar a ${binding.parameter.replace('.', ',')} °C"
        else -> operations[binding.service] ?: "Sin acción"
    }

    fun valid(part: Part, b: Binding): Boolean {
        if (!supports(part, b.entity) || b.account.isBlank() || b.label.isBlank() ||
            b.label.length > 32 || b.label.any { it.isISOControl() || it.category == CharCategory.FORMAT }
        ) return false
        if (part != Part.ACTION) return b.service.isEmpty() && b.parameter.isEmpty()
        if (b.service !in options(b.entity)) return false
        return if (b.service == "climate.set_temperature") {
            temperature.matches(b.parameter) && b.parameter.toFloat() in 5f..35f
        } else b.parameter.isEmpty()
    }

    /**
     * The OS sees only this opaque ID. Intent equality includes the identifier but not extras.
     * Two layout variants may reuse a block key for different local bindings.
     */
    fun token(widget: Int, design: Design, block: Block): String? {
        val b = block.binding ?: return null
        if (widget <= 0 || block.part != Part.ACTION || !valid(Part.ACTION, b)) return null
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).use {
            it.writeInt(widget)
            it.writeUTF(design.id)
            it.writeLong(design.revision)
            it.writeUTF(block.key)
            it.writeUTF(b.entity)
            it.writeUTF(b.label)
            it.writeUTF(b.service)
            it.writeUTF(b.parameter)
            it.writeBoolean(b.confirm)
            it.writeUTF(b.account)
        }
        return Base64.getUrlEncoder().withoutPadding().encodeToString(
            MessageDigest.getInstance("SHA-256").digest(bytes.toByteArray())
        )
    }

    fun resolve(widget: Int, design: Design?, token: String, account: String): Binding? {
        if (design == null || account.isBlank() || token.isBlank()) return null
        return design.blocks().firstOrNull {
            it.binding?.account == account && ControlPolicy.token(widget, design, it) == token
        }?.binding
    }
}

/** Serialises presses while a dialog or request is in flight, then debounces its rearmed button. */
internal class ControlGate {
    private var active: String? = null
    private var last: String? = null
    private var releasedAt = 0L

    @Synchronized fun begin(token: String, now: Long): Boolean {
        if (token.isBlank() || active != null || (token == last && now - releasedAt < 1_000L)) return false
        active = token
        return true
    }

    @Synchronized fun end(token: String, now: Long) {
        if (active == token) {
            active = null
            last = token
            releasedAt = now
        }
    }
}

/** Single-use decision. An expired or cancelled dialog cannot be resumed after unlocking. */
internal class ControlPress(private val chosen: Binding) {
    private var done = false

    @Synchronized fun cancel() { done = true }

    @Synchronized fun take(current: Binding?, unlocked: Boolean, confirmed: Boolean): Boolean {
        if (done) return false
        done = true
        return unlocked && current == chosen && (!chosen.confirm || confirmed)
    }
}
