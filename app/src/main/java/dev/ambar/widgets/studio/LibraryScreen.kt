package dev.ambar.widgets.studio

import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import dev.ambar.widgets.CardData
import dev.ambar.widgets.Kind
import dev.ambar.widgets.isLock

@Composable
internal fun LibraryScreen(
    model: LibraryModel,
    close: () -> Unit,
    pin: (Design) -> Unit,
    importFile: () -> Unit
) {
    val theme = MaterialTheme.colorScheme
    val target = model.destination
    val savedScroll = rememberLazyGridState()
    val presetScroll = rememberLazyGridState()
    val installedScroll = rememberLazyGridState()
    val selecting = model.configuring
    val show = remember(model.placed, selecting) {
        Shelf.entries.filter { it != Shelf.PLACED || !selecting && model.placed.isNotEmpty() }
    }
    val active = model.shelf.takeIf { it in show } ?: Shelf.SAVED
    val controlsEnabled = !model.busy
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 630.dp
        val inset = if (wide) 24.dp else 16.dp
        val headerCompact = maxHeight < 420.dp
        Column(Modifier.fillMaxSize()) {
            Row(
                Modifier.fillMaxWidth().padding(start = inset - 8.dp, end = inset, top = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = close, enabled = controlsEnabled) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, if (selecting) "Cancelar" else "Volver a Ámbar")
                }
                Text(if (selecting) "Elige un diseño" else "Mis widgets",
                    Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.SemiBold)
                if (!headerCompact) TextButton(onClick = importFile, enabled = controlsEnabled) {
                    Text("Importar")
                }
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = inset).padding(top = 5.dp)
                .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Button(onClick = { model.edit(Presets.blank()) }, enabled = controlsEnabled) {
                    Icon(Icons.Default.Add, null, Modifier.size(20.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Crear desde cero")
                }
                if (headerCompact) TextButton(onClick = importFile, enabled = controlsEnabled) {
                    Text("Importar")
                } else if (wide) {
                    Text(if (selecting) "Se aplicará a este widget." else "Vistas previas con datos de ejemplo",
                        style = MaterialTheme.typography.bodyMedium, color = theme.onSurfaceVariant)
                }
            }
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())
                .padding(horizontal = inset, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                show.forEach { tab ->
                    FilterChip(
                        selected = active == tab, enabled = controlsEnabled,
                        onClick = { model.shelf = tab }, label = { Text(tab.title) }
                    )
                }
            }
            if (!headerCompact && !wide) {
                Text(if (selecting) "Elige o crea un diseño para este widget." else "Vistas previas con datos de ejemplo",
                    Modifier.padding(horizontal = inset).padding(bottom = 10.dp),
                    color = theme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            }
            if (active == Shelf.SAVED && model.saved.isEmpty()) {
                EmptyShelf(inset, onPresets = { model.shelf = Shelf.PRESETS })
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(292.dp),
                    state = when (active) {
                        Shelf.SAVED -> savedScroll
                        Shelf.PLACED -> installedScroll
                        Shelf.PRESETS -> presetScroll
                    },
                    contentPadding = PaddingValues(start = inset, end = inset, bottom = 26.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    when (active) {
                        Shelf.PLACED -> items(model.placed, key = { "placed-${it.instance.id}" }) { slot ->
                            val d = remember(slot) { slot.startingPoint() }
                            LibraryCard(
                                design = d, title = slot.title, subtitle = slot.size +
                                    if (slot.design == null) " · Original" else " · ${d.name}",
                                enabled = controlsEnabled,
                                primary = "Editar diseño", onPrimary = { model.edit(d, slot) },
                                menu = buildList {
                                    add(LibraryItem("Visibilidad") { model.dialog = LibraryDialog.Visibility(slot) })
                                    add(LibraryItem("Guardar una copia") { model.save(d.libraryCopy()) })
                                    if (slot.canUndo) add(LibraryItem("Deshacer último cambio") {
                                        model.dialog = LibraryDialog.Restore(slot, undo = true)
                                    })
                                    if (slot.design != null) add(LibraryItem("Restaurar diseño original") {
                                        model.dialog = LibraryDialog.Restore(slot, undo = false)
                                    })
                                }
                            )
                        }
                        Shelf.SAVED, Shelf.PRESETS -> {
                            val preset = active == Shelf.PRESETS
                            items(if (preset) model.presets else model.saved, key = { it.id }) { d ->
                                val count = d.base.blocks.size
                                val details = if (d.compact != null || d.wide != null)
                                    "Tamaños personalizados" else "Adaptable"
                                LibraryCard(
                                    design = d, title = d.name,
                                    subtitle = if (count == 1) "1 bloque · $details" else "$count bloques · $details",
                                    enabled = controlsEnabled,
                                    primary = when {
                                        target != null -> "Usar"
                                        preset -> "Usar plantilla"
                                        else -> "Añadir al inicio"
                                    },
                                    onPrimary = {
                                        when {
                                            target != null -> model.dialog = LibraryDialog.Apply(d, target)
                                            preset -> model.edit(d.libraryCopy())
                                            else -> pin(d)
                                        }
                                    },
                                    secondary = when {
                                        target != null || !preset -> "Editar"
                                        else -> "Guardar"
                                    },
                                    onSecondary = {
                                        when {
                                            target != null -> model.edit(d.libraryCopy(), target)
                                            preset -> model.save(d.libraryCopy())
                                            else -> model.edit(d, null)
                                        }
                                    },
                                    menu = buildList {
                                        if (target == null && model.placed.isNotEmpty()) {
                                            add(LibraryItem("Aplicar a un widget") {
                                                model.dialog = LibraryDialog.Choose(d)
                                            })
                                        }
                                        if (!preset) add(LibraryItem("Duplicar") { model.save(d.libraryCopy(true)) })
                                        add(LibraryItem("Exportar plantilla") { model.dialog = LibraryDialog.Export(d) })
                                        if (!preset && target == null) add(LibraryItem("Eliminar") {
                                            model.dialog = LibraryDialog.Delete(d)
                                        })
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

private data class LibraryItem(val label: String, val select: () -> Unit)

@Composable
private fun LibraryCard(
    design: Design, title: String, subtitle: String, enabled: Boolean,
    primary: String, onPrimary: () -> Unit,
    secondary: String? = null, onSecondary: () -> Unit = {},
    menu: List<LibraryItem>
) {
    val theme = MaterialTheme.colorScheme
    var expanded by remember { mutableStateOf(false) }
    Surface(
        modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(22.dp),
        color = theme.surfaceContainer, border = BorderStroke(1.dp, theme.outlineVariant)
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth().padding(start = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(subtitle, style = MaterialTheme.typography.bodySmall, color = theme.onSurfaceVariant,
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                Box {
                    IconButton(onClick = { expanded = true }, enabled = enabled) {
                        Icon(Icons.Default.MoreVert, "Opciones de $title")
                    }
                    DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                        menu.forEach { item ->
                            DropdownMenuItem(text = { Text(item.label) }, onClick = {
                                expanded = false
                                item.select()
                            })
                        }
                    }
                }
            }
            LibraryPreview(design)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                FilledTonalButton(
                    onClick = onPrimary, enabled = enabled, modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp)
                ) { Text(primary) }
                if (secondary != null) TextButton(onClick = onSecondary, enabled = enabled) {
                    Text(secondary)
                }
            }
        }
    }
}

@Composable
private fun LibraryPreview(design: Design) {
    val colors = listOf(Color(0xff866e53), Color(0xff515251), Color(0xff354c53))
    BoxWithConstraints(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(15.dp))
            .background(Brush.linearGradient(colors)).padding(8.dp),
        contentAlignment = Alignment.Center
    ) {
        val w = maxWidth.value
        val layout = design.layout(w)
        val h = StudioLayout.recommendedHeight(layout, w).coerceIn(108f, 210f)
        val description = layout.blocks.joinToString(", ") { it.part.label }
        key(design, w, h) {
            AndroidView(
                modifier = Modifier.fillMaxWidth().height(h.dp).semantics {
                    contentDescription = "Vista previa con datos de ejemplo. $description"
                },
                factory = { c ->
                    FrameLayout(c).apply {
                        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
                        val child = runCatching {
                            StudioDrawing.render(c, design, CardData.sample(Kind.TODAY), w, h)
                                .apply(c, this)
                        }.getOrElse { TextView(c).apply { text = "Vista previa no disponible" } }
                        addView(child)
                    }
                }
            )
        }
    }
}

@Composable
private fun EmptyShelf(inset: androidx.compose.ui.unit.Dp, onPresets: () -> Unit) {
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(inset),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Guarda tu primer diseño", style = MaterialTheme.typography.titleLarge)
        Text("Crea un widget, adapta una plantilla o importa un archivo de Ámbar.",
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        FilledTonalButton(onClick = onPresets) { Text("Ver plantillas") }
    }
}

@Composable
internal fun LibraryError(modifier: Modifier, retry: () -> Unit, close: () -> Unit) {
    Column(modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("No se pudo abrir la biblioteca.", style = MaterialTheme.typography.titleMedium)
        Button(onClick = retry) { Text("Reintentar") }
        TextButton(onClick = close) { Text("Volver") }
    }
}

@Composable
internal fun LibraryPrompt(model: LibraryModel, dialog: LibraryDialog, export: (Design) -> Unit) {
    val dismiss = { model.dialog = null }
    val style = (dialog as? LibraryDialog.Visibility)?.destination?.instance?.style
    var titles by remember(dialog) { mutableStateOf(style?.titles == true) }
    var details by remember(dialog) { mutableStateOf(style?.details == true) }
    val title = when (dialog) {
        is LibraryDialog.Visibility -> "Visibilidad"
        is LibraryDialog.Import -> "Importar plantilla"
        is LibraryDialog.Export -> "Exportar plantilla"
        is LibraryDialog.Delete -> "Eliminar de la biblioteca"
        is LibraryDialog.Choose -> "Elige dónde aplicarlo"
        is LibraryDialog.Apply -> "Aplicar diseño"
        is LibraryDialog.Restore -> if (dialog.undo) "Deshacer último cambio" else "Restaurar diseño original"
    }
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                when (dialog) {
                    is LibraryDialog.Visibility -> {
                        Text(dialog.destination.title, style = MaterialTheme.typography.titleMedium)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Mostrar títulos de citas", Modifier.weight(1f))
                            Switch(titles, { titles = it }, Modifier.semantics { contentDescription = "Mostrar títulos de citas" })
                        }
                        Text("Al desactivarlo, las citas aparecerán como «Ocupado».")
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Mostrar detalles", Modifier.weight(1f))
                            Switch(details, { details = it }, Modifier.semantics { contentDescription = "Mostrar detalles" })
                        }
                        Text("Este ajuste controla los detalles del diseño original y las baterías de accesorios. Los sensores que añadas se verán en pantalla.")
                    }
                    is LibraryDialog.Import -> {
                        Text(dialog.design.name, style = MaterialTheme.typography.titleMedium)
                        LibraryPreview(dialog.design)
                        Text("Vista previa con datos de ejemplo. Elige los sensores y las acciones en este móvil antes de usarlos.")
                    }
                    is LibraryDialog.Export -> Text(
                        "El archivo conservará la distribución y los estilos. Se omitirán el nombre del diseño, los textos y las conexiones locales."
                    )
                    is LibraryDialog.Delete -> Text(
                        "Se eliminará «${dialog.design.name}». Los widgets que ya tienes en pantalla conservarán su diseño."
                    )
                    is LibraryDialog.Choose -> {
                        Text("Solo cambiará el widget que elijas.")
                        model.placed.forEach { slot ->
                            FilledTonalButton(
                                modifier = Modifier.fillMaxWidth(),
                                onClick = { model.dialog = LibraryDialog.Apply(dialog.design, slot) }
                            ) {
                                Column(Modifier.fillMaxWidth()) {
                                    Text(slot.title)
                                    Text(slot.size, style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                    }
                    is LibraryDialog.Apply -> {
                        Text("Se aplicará «${dialog.design.name}» a ${dialog.destination.title}.")
                        LibraryPreview(dialog.design)
                        if (dialog.destination.instance.kind.isLock) {
                            Text("Cualquiera podrá ver los datos visibles en el bloqueo. Los controles de casa requieren desbloquear el móvil.")
                        } else Text("Vista previa con datos de ejemplo. Los demás widgets conservarán su diseño.")
                    }
                    is LibraryDialog.Restore -> {
                        val choice = if (dialog.undo) "anterior" else "original"
                        Text("Se recuperará el diseño $choice de ${dialog.destination.title}. Las demás copias y la biblioteca seguirán igual.")
                    }
                }
            }
        },
        confirmButton = {
            when (dialog) {
                is LibraryDialog.Visibility -> Button(onClick = {
                    model.visibility(dialog.destination, titles, details)
                }) { Text("Guardar") }
                is LibraryDialog.Import -> Button(onClick = { model.save(dialog.design) }) { Text("Importar") }
                is LibraryDialog.Export -> Button(onClick = { export(dialog.design) }) { Text("Exportar") }
                is LibraryDialog.Delete -> Button(onClick = { model.remove(dialog.design) }) { Text("Eliminar") }
                is LibraryDialog.Choose -> Unit
                is LibraryDialog.Apply -> Button(onClick = { model.change(dialog.destination, dialog.design) }) {
                    Text("Aplicar")
                }
                is LibraryDialog.Restore -> Button(onClick = { model.change(dialog.destination, undo = dialog.undo) }) {
                    Text(if (dialog.undo) "Deshacer" else "Restaurar")
                }
            }
        },
        dismissButton = { TextButton(onClick = dismiss) { Text("Cancelar") } }
    )
}
