package dev.ambar.widgets

import android.content.Context
import dev.ambar.widgets.home.ConnectionVault
import org.json.JSONObject
import java.net.URI

/** Inputs belong to this installation. The public build has no preset server or entity. */
data class Connections(val values: Map<String, String> = emptyMap()) {
    operator fun get(key: String) = values[key].orEmpty()

    val ready: Boolean get() = this["HA_URL"].isNotBlank() &&
        fields.any { it.endsWith("_ENTITY") && this[it].isNotBlank() } && validationError() == null

    fun normalized() = Connections(values.mapValues { (key, value) ->
        val text = value.trim()
        if (key == "HA_URL" || key == "DOT_URL") text.removeSuffix("/") else text
    }.filterValues { it.isNotBlank() })

    fun validationError(): String? {
        for ((key, value) in values) {
            if (key !in fields) return "Campo de conexión desconocido."
            if (value.isEmpty()) continue
            when {
                key == "HA_URL" && !origin(value, false) ->
                    return "Usa un servidor HTTPS sin rutas, parámetros ni credenciales."
                key == "DOT_URL" && !origin(value, true) ->
                    return "El enlace de Dot debe usar HTTPS y terminar en /dots, sin parámetros."
                key == "DASHBOARD_PATH" && !panel.matches(value) ->
                    return "La ruta del panel debe empezar por / y contener solo segmentos de ruta."
                key.endsWith("_ENTITY") && !entity.matches(value) ->
                    return "Revisa las entidades. Usa dominio.identificador en minúsculas."
                key.endsWith("_ATTRIBUTE") && !attribute.matches(value) ->
                    return "Usa solo letras, números y guiones bajos en los atributos."
                key.endsWith("_LABEL") && (value.length > 24 ||
                    !value.all { it.isLetterOrDigit() || it in " _-" }) ->
                    return "Las etiquetas admiten hasta 24 letras, números, espacios y guiones."
            }
        }
        return null
    }

    // Avoid including addresses and labels in diagnostic strings from UI state.
    override fun toString() = "Connections(fields=${values.size})"

    companion object {
        val fields = listOf(
            "HA_URL", "DASHBOARD_PATH", "DOT_URL", "TEMPERATURE_ENTITY", "WEATHER_ENTITY",
            "POWER_ENTITY", "PLUG_POWER_ENTITY", "ENERGY_ENTITY", "ENERGY_ATTRIBUTE",
            "YESTERDAY_ATTRIBUTE", "MONTH_ATTRIBUTE", "INVOICE_ATTRIBUTE", "PROJECTED_ATTRIBUTE",
            "COUNTER_ENTITY", "COUNTER_LABEL", "VACUUM_ENTITY", "VACUUM_LABEL",
            "VACUUM_BATTERY_ENTITY", "BELL_BATTERY_ENTITY", "BELL_LABEL",
            "ISSUES_ENTITY", "ISSUES_LABEL", "ISSUES_ATTRIBUTE"
        )
        private val entity = Regex("""[a-z][a-z0-9_]{0,62}\.[a-z0-9_]{1,190}""")
        private val attribute = Regex("[a-zA-Z0-9_]{1,100}")
        private val panel = Regex("""/(?:[A-Za-z0-9_-]+(?:/[A-Za-z0-9_-]+)*/?)?""")
        private fun origin(input: String, dot: Boolean): Boolean {
            val uri = runCatching { URI(input).parseServerAuthority() }.getOrNull() ?: return false
            return uri.scheme == "https" && !uri.host.isNullOrBlank() && uri.rawUserInfo == null &&
                uri.rawQuery == null && uri.rawFragment == null && '%' !in uri.rawAuthority &&
                !uri.rawAuthority.endsWith(':') && (uri.port == -1 || uri.port in 1..65535) &&
                if (dot) uri.rawPath in listOf("/dots", "/dots/") else uri.rawPath in listOf("", "/")
        }

        @Volatile private var cached: Connections? = null
        @Synchronized fun read(context: Context): Connections {
            cached?.let { return it }
            val json = ConnectionVault.load(context.applicationContext) ?: return Connections()
            val config = Connections(fields.associateWith { json.optString(it, "") }).normalized()
            return (config.takeIf { it.validationError() == null } ?: Connections()).also { cached = it }
        }

        @Synchronized internal fun persist(context: Context, candidate: Connections): Boolean {
            if (candidate.validationError() != null) return false
            val clean = candidate.normalized()
            val json = JSONObject().apply { clean.values.forEach { (k, v) -> put(k, v) } }
            if (!ConnectionVault.save(context.applicationContext, json)) return false
            cached = clean
            return true
        }
    }
}
