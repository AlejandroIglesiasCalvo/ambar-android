package dev.ambar.widgets.studio

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.retain.retain
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.ambar.widgets.Instance
import dev.ambar.widgets.isLock
import kotlin.math.roundToInt

internal enum class DraftSize(val label: String) {
    BASE("Auto"), COMPACT("Compacto"), WIDE("Amplio");

    fun overrideIn(d: Design): Layout? = when (this) {
        BASE -> d.base
        COMPACT -> d.compact
        WIDE -> d.wide
    }

    fun set(d: Design, layout: Layout?): Design = when (this) {
        BASE -> d.copy(base = requireNotNull(layout))
        COMPACT -> d.copy(compact = layout)
        WIDE -> d.copy(wide = layout)
    }
}

/** Retained for configuration changes only. No account data or draft goes into the saved-state bundle. */
internal class EditorDraft(val initial: Design, start: DraftSize) {
    var design by mutableStateOf(initial)
        private set
    var format by mutableStateOf(start)
        private set
    val current get() = format.overrideIn(design) ?: design.base
    val custom get() = format != DraftSize.BASE && format.overrideIn(design) != null
    // If just one surface follows Auto, use that surface to preview Auto edits.
    val previewFormat get() = when {
        format != DraftSize.BASE -> format
        design.compact != null && design.wide == null -> DraftSize.WIDE
        design.wide != null && design.compact == null -> DraftSize.COMPACT
        else -> DraftSize.BASE
    }
    val changed get() = design != initial
    var appearance by mutableStateOf(false)
    var adding by mutableStateOf(false)
    var editing by mutableStateOf<String?>(null)
        private set
    val block get() = current.blocks.firstOrNull { it.key == editing }
    var limits by mutableStateOf<Pair<String, String>?>(null)
        private set
    val invalidLimits get() = limits?.let { gaugeLimits(it.first, it.second) == null } == true
    val error: String? get() = when {
        invalidLimits -> "El mínimo debe ser menor que el máximo."
        design.name.isBlank() -> "Da un nombre al diseño."
        else -> DraftSize.entries.firstOrNull { it.overrideIn(design)?.blocks?.isEmpty() == true }
            ?.let { "Añade un bloque en ${it.label}." }
    }

    fun rename(name: String) { design = design.copy(name = name.trim()) }

    fun select(size: DraftSize) {
        if (size == format) return
        edit(null)
        format = size
    }

    fun reset() {
        if (!custom) return
        edit(null)
        design = format.set(design, null)
    }

    fun update(layout: Layout) {
        if (layout != current) design = format.set(design, layout)
    }

    fun edit(key: String?) {
        editing = key
        limits = null
    }

    fun add(part: Part) {
        if (current.blocks.size >= 12) return
        val large = part in setOf(Part.GRAPH, Part.MONTH, Part.AGENDA, Part.ACCESSORIES, Part.TEXT, Part.ACTION)
        val newBlock = Block(part, span = if (large) 2 else 1,
            weight = when (part) { Part.MONTH -> 3; Part.GRAPH, Part.AGENDA -> 2; else -> 1 },
            text = if (part == Part.TEXT) "Mi texto" else "")
        update(current.copy(blocks = current.blocks + newBlock))
        adding = false
        appearance = false
        edit(newBlock.key)
    }

    fun replace(value: Block) {
        val old = block ?: return
        if (old.part != value.part) return
        update(current.copy(blocks = current.blocks.map { if (it.key == old.key) value else it }))
        editing = value.key
    }

    fun range(low: String, high: String) {
        val item = block?.takeIf { it.part == Part.GAUGE } ?: return
        limits = low to high
        val bounds = gaugeLimits(low, high) ?: return
        replace(item.copy(min = bounds.first, max = bounds.second))
    }

    fun remove() {
        val key = editing ?: return
        update(current.copy(blocks = current.blocks.filterNot { it.key == key }))
        edit(null)
    }

    /** Returns the number of rows moved, so the drag handle can stay under the finger. */
    fun move(key: String, delta: Int): Int {
        val list = current.blocks
        val from = list.indexOfFirst { it.key == key }
        if (from < 0) return 0
        val to = (from + delta).coerceIn(list.indices)
        if (from != to) {
            val ordered = list.toMutableList()
            ordered.add(to, ordered.removeAt(from))
            update(current.copy(blocks = ordered))
        }
        return to - from
    }
}

internal fun gaugeLimits(low: String, high: String): Pair<Float, Float>? {
    fun number(s: String) = s.trim().replace(',', '.').toFloatOrNull()?.takeIf { it in -1e9f..1e9f }
    val min = number(low) ?: return null
    val max = number(high) ?: return null
    return if (min < max) min to max else null
}

internal fun cleanInput(raw: String, limit: Int): String =
    raw.filterNot { it.isISOControl() || it in '\u202a'..'\u202e' || it in '\u2066'..'\u2069' }
        .take(limit).dropLastWhile { it.isHighSurrogate() }

@Composable
internal fun DesignEditor(initial: Design, target: Instance?, onSave: (Design) -> Unit, onCancel: () -> Unit) {
    val sizes = rememberWidgetSizes(target)
    val draft = retain(initial.id, target?.id) {
        val actual = if ((sizes.firstOrNull()?.width ?: 313f) < 380f) DraftSize.COMPACT else DraftSize.WIDE
        EditorDraft(initial, if (actual.overrideIn(initial) != null) actual else DraftSize.BASE)
    }
    var askCancel by remember { mutableStateOf(false) }
    var rename by remember { mutableStateOf(false) }
    var askReset by remember { mutableStateOf(false) }
    fun close() { if (draft.changed) askCancel = true else onCancel() }
    BackHandler {
        if (draft.editing != null) draft.edit(null) else close()
    }
    val lock = target?.kind?.isLock == true
    Column(Modifier.fillMaxSize().imePadding().padding(horizontal = 16.dp)) {
        Row(Modifier.fillMaxWidth().padding(vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            IconButton(onClick = ::close) { Icon(Icons.Filled.Close, "Cerrar editor") }
            Row(Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).clickable(
                onClickLabel = "Cambiar nombre", onClick = { rename = true }
            ).heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f, fill = false)) {
                    Text(target?.kind?.title ?: "Mis widgets", color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(draft.design.name, style = MaterialTheme.typography.titleMedium, maxLines = 1,
                        overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold)
                }
                Icon(Icons.Filled.Edit, "Cambiar nombre", modifier = Modifier.padding(horizontal = 6.dp).size(16.dp),
                    tint = MaterialTheme.colorScheme.primary)
            }
            Button(onClick = { onSave(draft.design) }, enabled = draft.error == null,
                contentPadding = PaddingValues(horizontal = 15.dp, vertical = 10.dp)) {
                Text(if (target != null) "Aplicar" else "Guardar")
            }
        }

        BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
            val expanded = maxWidth >= 630.dp && maxHeight >= 320.dp
            val short = maxHeight < 420.dp
            val previewHeight = when {
                expanded -> (maxHeight * 0.6f).coerceIn(140.dp, 430.dp)
                short -> 142.dp
                else -> (maxHeight * 0.29f).coerceIn(120.dp, 228.dp)
            }
            val paneScroll = key(draft.format, draft.editing, draft.appearance) { rememberScrollState() }
            val preview: @Composable () -> Unit = {
                EditorPreview(draft, target, sizes, previewHeight, onReset = { askReset = true })
            }
            val controls: @Composable () -> Unit = {
                EditorControls(draft, lock)
                Spacer(Modifier.height(20.dp))
            }
            if (expanded) {
                Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                    Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) { preview() }
                    Column(Modifier.weight(1f).verticalScroll(paneScroll)) { controls() }
                }
            } else if (short) {
                Column(Modifier.fillMaxSize().verticalScroll(paneScroll)) { preview(); controls() }
            } else {
                Column {
                    preview()
                    Column(Modifier.weight(1f).verticalScroll(paneScroll)) { controls() }
                }
            }
        }
    }

    if (draft.adding) PartPicker(onSelect = draft::add, onCancel = { draft.adding = false })
    if (rename) NameDialog(draft.design.name, { draft.rename(it); rename = false }, { rename = false })
    if (askCancel || askReset) {
        val reset = askReset
        fun dismiss() { askCancel = false; askReset = false }
        AlertDialog(onDismissRequest = ::dismiss, title = {
            Text(if (reset) "¿Volver al formato automático?" else "¿Descartar los cambios?")
        }, text = {
            Text(if (reset) "El formato ${draft.format.label} volverá a seguir los cambios de Auto. Los demás formatos se conservarán."
                else "El diseño guardado se mantendrá sin cambios.")
        }, confirmButton = {
            TextButton(onClick = {
                dismiss()
                if (reset) draft.reset() else onCancel()
            }) { Text(if (reset) "Restablecer" else "Descartar") }
        }, dismissButton = { TextButton(onClick = ::dismiss) { Text("Cancelar") } })
    }
}

@Composable
private fun NameDialog(name: String, onSave: (String) -> Unit, onCancel: () -> Unit) {
    var value by remember(name) { mutableStateOf(name) }
    AlertDialog(onDismissRequest = onCancel, title = { Text("Nombre del diseño") },
        text = {
            OutlinedTextField(value, onValueChange = { value = cleanInput(it, 64) }, singleLine = true,
                label = { Text("Nombre") }, supportingText = { Text("${value.length} / 64") })
        },
        confirmButton = { TextButton(onClick = { onSave(value) }, enabled = value.isNotBlank()) { Text("Aceptar") } },
        dismissButton = { TextButton(onClick = onCancel) { Text("Cancelar") } })
}

@Composable
private fun EditorControls(draft: EditorDraft, lock: Boolean) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        val block = draft.block
        if (block != null) {
            EditorPartSettings(draft, block)
        } else {
            EditorChoice(listOf("Bloques · ${draft.current.blocks.size}", "Apariencia"),
                if (draft.appearance) 1 else 0) { draft.appearance = it == 1 }
            if (draft.appearance) Appearance(draft.current, draft::update)
            else BlockSequence(draft)
        }
        if (!draft.invalidLimits) draft.error?.let {
            Text(it, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall)
        }
        if (lock) EditorNote("El contenido de este widget se verá con el móvil bloqueado. Los controles de casa requieren desbloqueo.")
    }
}

@Composable
internal fun EditorChoice(options: List<String>, index: Int, onChoice: (Int) -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(colors.surfaceContainer)
        .padding(3.dp)) {
        options.forEachIndexed { i, label ->
            val active = i == index
            Box(Modifier.weight(1f).heightIn(min = 44.dp).clip(RoundedCornerShape(22.dp))
                .background(if (active) colors.primary else Color.Transparent)
                .semantics { selected = active; role = Role.RadioButton }
                .clickable { onChoice(i) }.padding(horizontal = 3.dp, vertical = 6.dp),
                contentAlignment = Alignment.Center) {
                Text(label, style = MaterialTheme.typography.labelLarge,
                    color = if (active) colors.onPrimary else colors.onSurfaceVariant)
            }
        }
    }
}

@Composable
internal fun EditorNote(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier, style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant)
}

private val palette = listOf(
    "Ámbar" to 0xfff2bb72.toInt(), "Terracota" to 0xffe99a7a.toInt(),
    "Salvia" to 0xffa9c9a8.toInt(), "Lavanda" to 0xffc5b1e8.toInt(),
    "Cielo" to 0xff9eccec.toInt(), "Marfil" to 0xfff4f0e9.toInt()
)

@Composable
private fun Appearance(layout: Layout, change: (Layout) -> Unit) {
    val theme = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(theme.surfaceContainer)
        .padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Columnas", style = MaterialTheme.typography.titleSmall)
        EditorChoice(listOf("Auto", "Una", "Dos"), layout.columns) { change(layout.copy(columns = it)) }
        Text("Color de acento", style = MaterialTheme.typography.titleSmall)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            palette.forEach { (name, value) ->
                val active = layout.accent == value
                Box(Modifier.weight(1f).height(48.dp).clip(CircleShape)
                    .semantics { contentDescription = name; selected = active; role = Role.RadioButton }
                    .clickable { change(layout.copy(accent = value)) }, contentAlignment = Alignment.Center) {
                    Box(Modifier.size(32.dp).clip(CircleShape).background(Color(value)),
                        contentAlignment = Alignment.Center) {
                        if (active) Icon(Icons.Filled.Check, null, tint = theme.background)
                    }
                }
            }
        }
        EditorSlider("Opacidad", "${layout.opacity} %", layout.opacity.toFloat(), 0f..100f, 0) {
            change(layout.copy(opacity = it.roundToInt()))
        }
        EditorSlider("Tamaño del texto", "${(layout.scale * 100).roundToInt()} %", layout.scale, .85f..1.15f, 29) {
            change(layout.copy(scale = it.coerceIn(.85f, 1.15f)))
        }
    }
}

@Composable
internal fun EditorSlider(label: String, detail: String, value: Float,
                          range: ClosedFloatingPointRange<Float>, steps: Int, onChange: (Float) -> Unit) {
    Column {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(label, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
            Text(detail, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge)
        }
        Slider(value, onValueChange = onChange, valueRange = range, steps = steps,
            modifier = Modifier.semantics { contentDescription = label })
    }
}
