package dev.ambar.widgets.studio

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import java.util.UUID
import kotlin.math.abs
import kotlin.math.roundToInt

private val categories = listOf(
    "Tu día" to listOf(Part.DATE, Part.CLOCK, Part.WEATHER, Part.FORECAST, Part.MONTH, Part.AGENDA,
        Part.ACCESSORIES, Part.TEXT),
    "Home Assistant" to listOf(Part.POWER, Part.ENERGY, Part.SENSOR, Part.GRAPH, Part.GAUGE, Part.ACTION),
    "Accesos" to listOf(Part.DOT, Part.HOME, Part.REFRESH, Part.SETTINGS)
)

private val Part.usesBinding get() = this == Part.SENSOR || this == Part.GRAPH ||
    this == Part.GAUGE || this == Part.ACTION

private val Block.subtitle: String get() = when {
    part.usesBinding -> binding?.label?.takeIf { it.isNotBlank() } ?: "Sin vincular"
    part == Part.TEXT -> text.ifBlank { "Sin texto" }
    part == Part.AGENDA -> if (count == 1) "Una cita" else "Hasta $count citas"
    part == Part.ACCESSORIES -> if (count == 1) "Un accesorio" else "Hasta $count accesorios"
    span == 2 -> "Fila completa"
    else -> "Una celda"
}

@Composable
internal fun PartPicker(onSelect: (Part) -> Unit, onCancel: () -> Unit) {
    val theme = MaterialTheme.colorScheme
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text("Añadir bloque") },
        text = {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(7.dp)) {
                categories.forEach { (label, parts) ->
                    Text(label, style = MaterialTheme.typography.titleSmall, color = theme.primary,
                        modifier = Modifier.padding(vertical = 4.dp))
                    parts.chunked(2).forEach { pair ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                            pair.forEach { part ->
                                Box(Modifier.weight(1f).heightIn(min = 54.dp)
                                    .clip(RoundedCornerShape(14.dp)).background(theme.surface)
                                    .clickable(onClickLabel = "Añadir ${part.label}") { onSelect(part) }
                                    .padding(horizontal = 8.dp, vertical = 7.dp),
                                    contentAlignment = Alignment.CenterStart) {
                                    Text(part.label, style = MaterialTheme.typography.labelLarge,
                                        color = theme.onSurface)
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onCancel) { Text("Cancelar") } }
    )
}

@Composable
internal fun BlockSequence(draft: EditorDraft) {
    val list = draft.current.blocks
    FilledTonalButton(onClick = { draft.adding = true }, modifier = Modifier.fillMaxWidth(),
        enabled = list.size < 12) {
        Icon(Icons.Filled.Add, null)
        Spacer(Modifier.width(6.dp))
        Text(if (list.size < 12) "Añadir bloque" else "Límite de 12 bloques")
    }
    if (list.isEmpty()) return
    EditorNote("Toca un bloque para editarlo. Arrastra el tirador izquierdo para moverlo.")
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        list.forEachIndexed { index, block ->
            key(block.key) {
                BlockRow(draft, block, index, list.lastIndex)
            }
        }
    }
}

@Composable
private fun BlockRow(draft: EditorDraft, block: Block, index: Int, lastIndex: Int) {
    val colors = MaterialTheme.colorScheme
    var offset by remember { mutableFloatStateOf(0f) }
    var dragging by remember { mutableStateOf(false) }
    var rowSize by remember { mutableIntStateOf(0) }
    val shape = RoundedCornerShape(16.dp)
    Row(Modifier.fillMaxWidth()
        .onSizeChanged { rowSize = it.height }
        .zIndex(if (dragging) 1f else 0f)
        .graphicsLayer { translationY = offset }
        .clip(shape).background(if (dragging) colors.primaryContainer else colors.surfaceContainer),
        verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width(46.dp).height(62.dp).pointerInput(block.key) {
            fun stop() { offset = 0f; dragging = false }
            detectVerticalDragGestures(
                onDragStart = { dragging = true },
                onDragEnd = ::stop,
                onDragCancel = ::stop,
                onVerticalDrag = { change, amount ->
                    change.consume()
                    val step = rowSize + 6.dp.toPx()
                    offset += amount
                    if (abs(offset) >= step * .5f) {
                        val shift = draft.move(block.key, (offset / step).roundToInt())
                        offset = if (shift == 0) 0f else offset - step * shift
                    }
                }
            )
        }, contentAlignment = Alignment.Center) {
            Icon(Icons.Filled.Menu, "Arrastrar ${block.part.label}", tint = colors.onSurfaceVariant)
        }
        Row(Modifier.weight(1f).heightIn(min = 58.dp)
            .clickable(onClickLabel = "Editar ${block.part.label}") { draft.edit(block.key) }
            .padding(vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(block.part.label, style = MaterialTheme.typography.titleSmall, maxLines = 1,
                    overflow = TextOverflow.Ellipsis)
                Text(block.subtitle, style = MaterialTheme.typography.bodySmall, maxLines = 1,
                    overflow = TextOverflow.Ellipsis, color = colors.onSurfaceVariant)
            }
            Icon(Icons.Filled.Edit, null, modifier = Modifier.size(16.dp), tint = colors.primary)
        }
        IconButton(onClick = { draft.move(block.key, -1) }, enabled = index > 0) {
            Icon(Icons.Filled.KeyboardArrowUp, "Subir ${block.part.label}")
        }
        IconButton(onClick = { draft.move(block.key, 1) }, enabled = index < lastIndex) {
            Icon(Icons.Filled.KeyboardArrowDown, "Bajar ${block.part.label}")
        }
    }
}

@Composable
internal fun EditorPartSettings(draft: EditorDraft, block: Block) {
    val theme = MaterialTheme.colorScheme
    var bindingDialog by remember(block.key) { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = { draft.edit(null) }) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, "Volver a los bloques")
        }
        Text(block.part.label, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
        TextButton(onClick = { draft.edit(null) }, enabled = !draft.invalidLimits) { Text("Hecho") }
    }
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp))
        .background(theme.surfaceContainer).padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (block.part.usesBinding) {
            block.binding?.let { link ->
                Text(link.label.ifBlank { link.entity }, style = MaterialTheme.typography.titleSmall)
                if (block.part == Part.ACTION) {
                    EditorNote(if (link.confirm) "Pide confirmación al pulsar." else "Se ejecuta con un toque tras desbloquear.")
                }
            }
            FilledTonalButton(onClick = { bindingDialog = true }, modifier = Modifier.fillMaxWidth()) {
                Text(if (block.part == Part.ACTION) "Configurar acción" else "Elegir sensor")
            }
            if (block.binding != null) {
                TextButton(onClick = {
                    draft.replace(block.copy(binding = null, key = UUID.randomUUID().toString()))
                }) {
                    Text("Quitar vínculo")
                }
            }
            if (block.part == Part.GAUGE) GaugeRange(draft, block)
        }
        when (block.part) {
            Part.TEXT -> OutlinedTextField(
                value = block.text, onValueChange = { draft.replace(block.copy(text = cleanInput(it, 160))) },
                label = { Text("Texto del widget") }, singleLine = true,
                supportingText = { Text("${block.text.length} / 160") }, modifier = Modifier.fillMaxWidth()
            )
            Part.AGENDA, Part.ACCESSORIES -> EditorSlider(
                if (block.part == Part.AGENDA) "Citas visibles" else "Accesorios visibles",
                block.count.toString(), block.count.toFloat(), 1f..6f, 4
            ) { draft.replace(block.copy(count = it.roundToInt().coerceIn(1, 6))) }
            else -> Unit
        }
        Text("Ancho", style = MaterialTheme.typography.titleSmall)
        EditorChoice(listOf("Una celda", "Fila completa"), block.span - 1) {
            draft.replace(block.copy(span = it + 1))
        }
        Text("Altura relativa", style = MaterialTheme.typography.titleSmall)
        EditorChoice(listOf("Baja", "Media", "Alta"), block.weight - 1) {
            draft.replace(block.copy(weight = it + 1))
        }
        TextButton(onClick = draft::remove, modifier = Modifier.fillMaxWidth()) {
            Icon(Icons.Filled.Delete, null, tint = theme.error)
            Spacer(Modifier.width(6.dp))
            Text("Quitar bloque", color = theme.error)
        }
    }
    if (bindingDialog) {
        BindingEditor(block, onSave = { updated ->
            draft.replace(updated)
            bindingDialog = false
        }, onCancel = { bindingDialog = false })
    }
}

@Composable
private fun GaugeRange(draft: EditorDraft, block: Block) {
    val (low, high) = draft.limits ?: (block.min.toString() to block.max.toString())
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(low, onValueChange = { draft.range(it.take(18), high) },
            label = { Text("Mínimo") }, singleLine = true, isError = draft.invalidLimits,
            modifier = Modifier.weight(1f))
        OutlinedTextField(high, onValueChange = { draft.range(low, it.take(18)) },
            label = { Text("Máximo") }, singleLine = true, isError = draft.invalidLimits,
            modifier = Modifier.weight(1f))
    }
    if (draft.invalidLimits) {
        Text("Introduce dos números entre −1.000.000.000 y 1.000.000.000. El mínimo debe ser menor que el máximo.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
    }
}
