package dev.ambar.widgets

enum class Kind(val title: String, val size: String) {
    TODAY("Hoy", "4 × 2"), MONTH("Calendario", "4 × 6 o 5 × 6"),
    CLOCK("Reloj y Dot", "3 × 2"), HOME("Casa", "4 × 6 o 3 × 4"), WEATHER("Tiempo", "4 × 2 o 4 × 1"),
    CUSTOM("Mis widgets", "Adaptable"),
    LOCK_CLOCK("Bloqueo · Reloj", "4 × 2"), LOCK_AGENDA("Bloqueo · Agenda", "4 × 3")
}
data class Style(
    val opacity: Int = 95,  // Opacidad, de 0 a 100 en bloqueo y de 55 a 100 en inicio.
    val scale: Float = 1f,  // 0.85 … 1.15
    val accent: Int = 0xfff2bb72.toInt(),
    val titles: Boolean = true,
    val details: Boolean = true,
    val showClock: Boolean = true,
    val darkInk: Boolean = false,
    val pageButtons: Boolean = false
)
internal fun Kind.defaultStyle(width: Int = 0, height: Int = 0): Style = when (this) {
    Kind.WEATHER, Kind.CLOCK -> Style(opacity = 72)
    Kind.CUSTOM -> Style(opacity = 75)
    Kind.HOME -> Style(opacity = 76)
    // The inner 4-column calendar is wider in launcher units than the cover version.
    Kind.MONTH -> if (isInnerMonth(width, height)) Style(opacity = 80) else Style()
    Kind.TODAY -> Style()
    Kind.LOCK_CLOCK -> Style(opacity = 0)
    Kind.LOCK_AGENDA -> Style(opacity = 72)
}
internal fun isInnerMonth(width: Int, height: Int): Boolean =
    height > 0 && (width >= 420 || width > height * .70f)

data class Instance(
    val id: Int, val kind: Kind, val style: Style = kind.defaultStyle(),
    val innerMonth: Boolean? = null
)
data class UiState(
    val instances: List<Instance> = emptyList(),
    val editing: Instance? = null,
    val calendar: Boolean = false,
    val linked: Boolean = false,
    val busy: Boolean = false,
    val linking: Boolean = false,
    val homeStatus: String = "",
    val message: String? = null,
    val connections: Connections = Connections(),
    val editingConnections: Boolean = false,
    val connectionError: String? = null,
    val pinSupported: Boolean = true
)
sealed interface UiAction {
    data class Pin(val kind: Kind) : UiAction
    data class Edit(val instance: Instance) : UiAction
    data class Save(val instance: Instance) : UiAction
    data object Cancel : UiAction
    data object EditConnections : UiAction
    data object CancelConnections : UiAction
    data class SaveConnections(val value: Connections) : UiAction
    data object Calendar : UiAction
    data object Login : UiAction
    data object StopLogin : UiAction
    data object Logout : UiAction
    data object Refresh : UiAction
    data object Dot : UiAction
    data object Dismiss : UiAction
}
