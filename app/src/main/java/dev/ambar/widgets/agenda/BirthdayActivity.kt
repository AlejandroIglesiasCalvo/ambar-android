package dev.ambar.widgets.agenda

import android.app.Application
import android.content.ActivityNotFoundException
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.ambar.widgets.Tasks
import dev.ambar.widgets.ui.AmbarColors
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class BirthdayActivity : ComponentActivity() {
    private val picker by viewModels<BirthdayPicker>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MaterialTheme(colorScheme = AmbarColors) {
                BirthdayScreen(picker, close = ::finish) { choice ->
                    try {
                        startActivity(Agenda.detail(this, choice.event))
                    } catch (_: ActivityNotFoundException) {
                        picker.message = "No hay una aplicación de calendario disponible."
                    } catch (_: SecurityException) {
                        picker.message = "No se puede abrir esta cita en el calendario."
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        picker.reload()
    }
}

/** Keep picker data and search text in memory only, even when the phone unfolds. */
internal class BirthdayPicker(private val app: Application) : AndroidViewModel(app) {
    var choices by mutableStateOf(emptyList<BirthdayChoice>())
        private set
    var selected by mutableStateOf(emptySet<String>())
        private set
    var loading by mutableStateOf(false)
        private set
    var saving by mutableStateOf(false)
        private set
    var message by mutableStateOf("")
    var search by mutableStateOf("")
    var filter by mutableStateOf(BirthdayFilter.SUGGESTED)

    fun reload() {
        if (loading || saving) return
        message = ""
        if (!Agenda.allowed(app)) {
            choices = emptyList()
            selected = emptySet()
            message = "Activa la lectura de calendario en Ámbar para elegir tus cumpleaños."
            return
        }
        loading = true
        viewModelScope.launch {
            try {
                val (saved, rows) = withContext(Dispatchers.IO) {
                    BirthdaySelection.read(app) to Agenda.birthdayChoices(app)
                }
                check(saved != null && Agenda.allowed(app))
                selected = saved
                choices = rows
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                choices = emptyList()
                selected = emptySet()
                message = "No se han podido leer los cumpleaños. Vuelve a abrir esta pantalla."
            } finally {
                loading = false
            }
        }
    }

    fun change(key: BirthdayKey?, enabled: Boolean) {
        if (saving || loading || !Agenda.allowed(app)) return
        saving = true
        message = ""
        viewModelScope.launch {
            try {
                // A quick Back must not leave the displayed widgets behind a committed preference.
                val (saved, redrawn) = withContext(Dispatchers.IO + NonCancellable) {
                    val next = BirthdaySelection.update(app, key, enabled)
                    val refreshed = next != null && runCatching { Tasks.redraw(app) { dev.ambar.widgets.studio.StudioRuntime.calendar(app, it) } }.isSuccess
                    next to refreshed
                }
                if (saved != null) {
                    selected = saved
                    if (!redrawn) message = "Cambio guardado. Los widgets se actualizarán en el próximo refresco."
                } else message = "No se ha podido guardar el cambio."
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                message = "No se ha podido guardar el cambio."
            } finally {
                saving = false
            }
        }
    }
}

internal enum class BirthdayFilter(val title: String) {
    SUGGESTED("Sugerencias"), SELECTED("Solo punto"), ALL("Todo el día")
}

private val dateFormat = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.forLanguageTag("es-ES"))

@Composable
private fun BirthdayScreen(picker: BirthdayPicker, close: () -> Unit, open: (BirthdayChoice) -> Unit) {
    val choices = picker.choices
    val selected = picker.selected
    val filter = picker.filter
    val search = picker.search.trim()
    val shown = remember(choices, selected, filter, search) {
        choices.filter { row ->
            val include = when (filter) {
                BirthdayFilter.SUGGESTED -> search.isNotEmpty() || row.suggested || row.key.token in selected
                BirthdayFilter.SELECTED -> row.key.token in selected
                BirthdayFilter.ALL -> true
            }
            include && (row.event.title.contains(search, ignoreCase = true) ||
                row.calendar.contains(search, ignoreCase = true))
        }
    }
    var reset by remember { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    Surface(color = colors.background, modifier = Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().safeDrawingPadding(), contentAlignment = Alignment.TopCenter) {
            Column(Modifier.widthIn(max = 720.dp).fillMaxSize().padding(horizontal = 18.dp)) {
                Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Cumpleaños", style = type.headlineSmall, modifier = Modifier.weight(1f))
                    TextButton(onClick = close) { Text("Cerrar") }
                }
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = PaddingValues(bottom = 24.dp)
                ) {
                    item {
                        Text("Solo punto", style = type.titleMedium, color = colors.primary)
                        Text("Activa el interruptor para dejar solo un punto en el mes. La cita desaparece de la agenda, de Hoy y del bloqueo. El calendario y sus avisos se conservan.",
                            color = colors.onSurfaceVariant, style = type.bodyMedium)
                    }
                    item {
                        OutlinedTextField(
                            value = picker.search, onValueChange = { picker.search = it },
                            modifier = Modifier.fillMaxWidth(), singleLine = true,
                            label = { Text("Buscar por nombre o calendario") },
                            trailingIcon = if (picker.search.isNotEmpty()) {
                                { TextButton(onClick = { picker.search = "" }) { Text("Borrar") } }
                            } else null
                        )
                    }
                    item {
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            BirthdayFilter.entries.forEach { option ->
                                FilterChip(selected = filter == option, onClick = { picker.filter = option },
                                    label = { Text(option.title) })
                            }
                        }
                    }
                    if (picker.message.isNotEmpty()) item {
                        Text(picker.message, color = colors.error, style = type.bodyMedium)
                    }
                    if (picker.loading) {
                        item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
                    } else {
                        if (selected.isNotEmpty() && filter == BirthdayFilter.SELECTED) item {
                            TextButton(onClick = { reset = true }, enabled = !picker.saving) {
                                Text("Volver a mostrar todos")
                            }
                        }
                        if (picker.message.isEmpty() || shown.isNotEmpty()) item {
                            val hint = when {
                                filter == BirthdayFilter.SELECTED && shown.isEmpty() ->
                                    "No hay coincidencias marcadas para los próximos 12 meses."
                                filter == BirthdayFilter.SUGGESTED && search.isEmpty() ->
                                    "Próximos 12 meses. Si falta un cumpleaños, busca su nombre o abre «Todo el día»."
                                shown.isEmpty() -> "No hay coincidencias para los próximos 12 meses."
                                filter != BirthdayFilter.SELECTED -> "Citas de un día completo en los próximos 12 meses."
                                else -> "Desactiva el interruptor para recuperar la cita en la agenda."
                            }
                            Text(hint, color = colors.onSurfaceVariant, style = type.bodySmall)
                        }
                        items(shown, key = { it.key.token }) { row ->
                            val checked = row.key.token in selected
                            Card(modifier = Modifier.fillMaxWidth()) {
                                Column(Modifier.fillMaxWidth()) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth().toggleable(
                                            value = checked, enabled = !picker.saving, role = Role.Switch,
                                            onValueChange = { picker.change(row.key, it) }
                                        ).padding(start = 16.dp, end = 12.dp, top = 14.dp, bottom = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(Modifier.weight(1f).padding(end = 8.dp)) {
                                            Text(row.event.title.ifBlank { "Sin título" }, style = type.titleMedium)
                                            Text(listOf(dateFormat.format(row.day), row.calendar)
                                                .filter { it.isNotBlank() }.joinToString(" · "),
                                                style = type.bodySmall, color = colors.onSurfaceVariant)
                                        }
                                        Switch(checked = checked, onCheckedChange = null, enabled = !picker.saving)
                                    }
                                    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically) {
                                        Text(if (row.key.annual) "Serie anual" else "Solo esta fecha",
                                            style = type.labelMedium, color = if (checked) colors.primary else colors.onSurfaceVariant,
                                            modifier = Modifier.weight(1f))
                                        TextButton(onClick = { open(row) }) { Text("Ver en calendario") }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    if (reset) AlertDialog(
        onDismissRequest = { reset = false },
        title = { Text("¿Volver a mostrar todos?") },
        text = { Text("Se quitarán todas las marcas «Solo punto», incluidas las de fechas que ya han pasado.") },
        confirmButton = { TextButton(onClick = { reset = false; picker.change(null, false) }) { Text("Mostrar todos") } },
        dismissButton = { TextButton(onClick = { reset = false }) { Text("Cancelar") } }
    )
}
