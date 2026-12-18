package dev.ambar.widgets

enum class Kind(val title: String, val size: String) {
    TODAY("Hoy", "4 × 2"), MONTH("Calendario", "5 × 6"),
    CLOCK("Reloj y Dot", "3 × 2"), HOME("Mi casa", "3 × 4"), WEATHER("Tiempo", "4 × 2")
}
data class Style(
    val opacity: Int = 95,  // 55 … 100, porcentaje opaco
    val scale: Float = 1f,  // 0.85 … 1.15
    val accent: Int = 0xfff2bb72.toInt(),
    val titles: Boolean = true,
    val details: Boolean = true
)
data class Instance(val id: Int, val kind: Kind, val style: Style = Style())
data class UiState(
    val instances: List<Instance> = emptyList(),
    val editing: Instance? = null,
    val calendar: Boolean = false,
    val linked: Boolean = false,
    val busy: Boolean = false,
    val homeStatus: String = "",
    val message: String? = null,
    val pinSupported: Boolean = true
)
sealed interface UiAction {
    data class Pin(val kind: Kind) : UiAction
    data class Edit(val instance: Instance) : UiAction
    data class Save(val instance: Instance) : UiAction
    data object Cancel : UiAction
    data object Calendar : UiAction
    data object Login : UiAction
    data object Logout : UiAction
    data object Refresh : UiAction
    data object Dot : UiAction
    data object Dismiss : UiAction
}
