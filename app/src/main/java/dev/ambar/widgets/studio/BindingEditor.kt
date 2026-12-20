package dev.ambar.widgets.studio

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private fun cleanLabel(value: String): String = value
    .filterNot { it.isISOControl() || it.category == CharCategory.FORMAT }
    .trim().take(32).dropLastWhile { it.isHighSurrogate() }.trimEnd()

@Composable
internal fun BindingEditor(block: Block, onSave: (Block) -> Unit, onCancel: () -> Unit) {
    val app = LocalContext.current.applicationContext
    val part = block.part
    val isAction = part == Part.ACTION
    val domainList = remember(part) { ControlPolicy.domains(part) }
    val original = block.binding
    var account by remember(block) { mutableStateOf("") }
    var fetching by remember(block) { mutableStateOf(true) }
    var retry by remember(block) { mutableStateOf(0) }
    var registry by remember(block) { mutableStateOf(emptyMap<String, String>()) }
    var query by remember(block) { mutableStateOf("") }
    var entity by remember(block) { mutableStateOf(original?.entity.orEmpty()) }
    var label by remember(block) { mutableStateOf(original?.label.orEmpty()) }
    var service by remember(block) { mutableStateOf(original?.service.orEmpty()) }
    var parameter by remember(block) { mutableStateOf(original?.parameter.orEmpty()) }
    var confirm by remember(block) { mutableStateOf(original?.confirm ?: true) }
    var saving by remember(block) { mutableStateOf(false) }
    val binding = Binding(entity, cleanLabel(label), service, confirm, account, parameter.replace(',', '.'))
    val valid = ControlPolicy.valid(part, binding)
    val choices = remember(registry, query) {
        val search = query.trim()
        registry.entries.filter {
            it.key.contains(search, ignoreCase = true) || it.value.contains(search, ignoreCase = true)
        }.sortedBy { it.value.lowercase() }
    }

    LaunchedEffect(block, retry) {
        fetching = true
        registry = emptyMap()
        val active = withContext(Dispatchers.IO) { StudioHome.account(app) }
        if (active != (account.ifBlank { original?.account.orEmpty() })) {
            entity = ""
            label = ""
            service = ""
            parameter = ""
            confirm = true
        }
        account = active
        if (active.isNotBlank()) {
            try {
                val results = withContext(Dispatchers.IO) {
                    StudioHome.entities(app, domainList).filterKeys { ControlPolicy.supports(part, it) }
                }
                if (active == withContext(Dispatchers.IO) { StudioHome.account(app) }) registry = results
                else account = ""
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // Older servers can reject a filtered request. Manual IDs remain available.
            }
        }
        fetching = false
    }

    fun select(id: String) {
        entity = id
        label = cleanLabel(registry[id].orEmpty()).ifBlank {
            cleanLabel(id.substringAfter('.').replace('_', ' '))
        }
        service = ""
        parameter = ""
        confirm = true
    }

    Dialog(
        onDismissRequest = onCancel,
        properties = DialogProperties(
            usePlatformDefaultWidth = false, decorFitsSystemWindows = false,
            securePolicy = SecureFlagPolicy.SecureOn, dismissOnClickOutside = false
        )
    ) {
        val focus = LocalFocusManager.current
        Surface(
            modifier = Modifier.safeDrawingPadding().padding(12.dp).widthIn(max = 480.dp).fillMaxWidth(),
            shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surfaceContainer
        ) {
            Column(Modifier.padding(horizontal = 18.dp, vertical = 14.dp)) {
                Column(
                    Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text("Home Assistant", style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary)
                    Text(part.label, style = MaterialTheme.typography.headlineSmall)
                    if (fetching) LinearProgressIndicator(Modifier.fillMaxWidth())
                    if (!fetching && account.isBlank()) {
                        Text("Vincula tu cuenta de Home Assistant en Ámbar antes de elegir una entidad.")
                    } else if (account.isNotBlank() && entity.isBlank()) {
                        OutlinedTextField(
                            value = query, onValueChange = { query = it.take(254) },
                            label = { Text("Nombre o identificador") },
                            placeholder = { Text(if (isAction) "dominio.dispositivo" else "dominio.sensor") },
                            modifier = Modifier.fillMaxWidth(), singleLine = true,
                            keyboardOptions = KeyboardOptions(autoCorrectEnabled = false)
                        )
                        val typed = query.trim()
                        if (ControlPolicy.supports(part, typed) && typed !in registry) {
                            TextButton(onClick = {
                                focus.clearFocus()
                                select(typed)
                            }) { Text("Usar «$typed»") }
                        }
                        if (!fetching && choices.isEmpty()) {
                            Text(
                                if (registry.isEmpty()) "No se pudo obtener la lista. Puedes introducir el identificador de Home Assistant."
                                else "No hay coincidencias. Puedes introducir el identificador completo.",
                                style = MaterialTheme.typography.bodyMedium
                            )
                            Text("Puedes usar ${domainList.joinToString()}.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                            TextButton(onClick = { retry++ }) { Text("Volver a buscar") }
                        }
                        if (choices.isNotEmpty()) {
                            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 220.dp)) {
                                items(choices, key = { it.key }) { (id, name) ->
                                    Column(Modifier.fillMaxWidth().clickable {
                                        focus.clearFocus()
                                        select(id)
                                    }.padding(vertical = 10.dp)) {
                                        Text(cleanLabel(name).ifBlank { id }, style = MaterialTheme.typography.titleSmall)
                                        Text(id, style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                                }
                            }
                        }
                    } else if (account.isNotBlank()) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(entity, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                            TextButton(onClick = { entity = ""; query = "" }) { Text("Cambiar") }
                        }
                        OutlinedTextField(
                            value = label, onValueChange = { label = it.take(32).dropLastWhile { ch -> ch.isHighSurrogate() } },
                            label = { Text("Nombre en el widget") }, singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        if (isAction) {
                            Text("Acción al tocar", style = MaterialTheme.typography.titleSmall)
                            ControlPolicy.options(entity).forEach { (id, caption) ->
                                Row(
                                    Modifier.fillMaxWidth().heightIn(min = 48.dp)
                                        .selectable(selected = service == id, role = Role.RadioButton) {
                                            if (service != id) {
                                                service = id
                                                parameter = ""
                                                confirm = true
                                            }
                                            focus.clearFocus()
                                        },
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    RadioButton(selected = service == id, onClick = null)
                                    Text(caption)
                                }
                            }
                            if (service == "climate.set_temperature") {
                                OutlinedTextField(
                                    value = parameter, onValueChange = { if (it.length <= 8) parameter = it },
                                    label = { Text("Temperatura en °C") }, singleLine = true,
                                    supportingText = { Text("El dispositivo debe usar °C. Elige entre 5 y 35, con un decimal como máximo.") },
                                    isError = parameter.isNotEmpty() && !valid, modifier = Modifier.fillMaxWidth(),
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal)
                                )
                            }
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                            Row(
                                Modifier.fillMaxWidth().heightIn(min = 48.dp)
                                    .toggleable(value = confirm, enabled = service.isNotEmpty(),
                                        role = Role.Switch, onValueChange = { confirm = it }),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Text("Pedir confirmación", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                                Switch(checked = confirm, onCheckedChange = null, enabled = service.isNotEmpty())
                            }
                            Text(
                                if (confirm) "Verás la acción y su destino antes de enviarla."
                                else "Un toque con el móvil desbloqueado enviará la orden.",
                                color = if (confirm) MaterialTheme.colorScheme.onSurfaceVariant
                                    else MaterialTheme.colorScheme.primary,
                                style = MaterialTheme.typography.bodyMedium
                            )
                        } else if (part != Part.SENSOR) {
                            Text(
                                if (part == Part.GRAPH) "Elige un sensor numérico con historial de las últimas 24 horas."
                                else "El indicador necesita un valor numérico.",
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                style = MaterialTheme.typography.bodyMedium
                            )
                        }
                    }
                    if (original != null) {
                        TextButton(onClick = { onSave(block.copy(key = UUID.randomUUID().toString(), binding = null)) }) {
                            Text("Quitar vínculo")
                        }
                    }
                }
                Row(
                    Modifier.fillMaxWidth().padding(top = 12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(onClick = onCancel) { Text("Cancelar") }
                    Button(
                        enabled = valid && !saving,
                        onClick = {
                            if (!saving && valid) {
                                saving = true
                                val key = if (original == binding) block.key else UUID.randomUUID().toString()
                                onSave(block.copy(key = key, binding = binding))
                            }
                        }
                    ) { Text("Vincular") }
                }
            }
        }
    }
}
