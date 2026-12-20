package dev.ambar.widgets.studio

import dev.ambar.widgets.Kind
import java.util.UUID

internal enum class Part(val label: String) {
    DATE("Fecha"), CLOCK("Hora"), WEATHER("Tiempo"), FORECAST("Previsión"),
    AGENDA("Próximas citas"), MONTH("Calendario"), ACCESSORIES("Baterías"),
    POWER("Potencia"), ENERGY("Consumo de hoy"), SENSOR("Sensor"), GRAPH("Gráfica · 24 h"),
    GAUGE("Indicador"), ACTION("Botón de casa"), DOT("Dot"), HOME("Abrir Casa"),
    REFRESH("Actualizar"), SETTINGS("Ajustes"), TEXT("Texto")
}
internal data class Binding(
    val entity: String = "", val label: String = "", val service: String = "",
    val confirm: Boolean = true, val account: String = "", val parameter: String = ""
)
internal data class Block(
    val part: Part, val key: String = UUID.randomUUID().toString(),
    val span: Int = 1, val weight: Int = 1, val count: Int = 2,
    val text: String = "", val min: Float = 0f, val max: Float = 100f,
    val binding: Binding? = null
)
internal data class Layout(
    val blocks: List<Block>, val accent: Int = 0xfff2bb72.toInt(),
    val opacity: Int = 75, val scale: Float = 1f, val columns: Int = 0
)
internal data class Design(
    val name: String, val base: Layout, val compact: Layout? = null,
    val wide: Layout? = null, val id: String = UUID.randomUUID().toString(),
    val revision: Long = 0L
) {
    fun layout(width: Float): Layout = (if (width < 380f) compact else wide) ?: base
    fun blocks(): List<Block> = listOfNotNull(base, compact, wide).flatMap { it.blocks }
    fun has(vararg parts: Part) = blocks().any { it.part in parts }
}
internal data class Reading(
    val value: String = "", val unit: String = "", val samples: List<Float?> = emptyList(),
    val stale: Boolean = false, val timestamp: Long = 0L
)
