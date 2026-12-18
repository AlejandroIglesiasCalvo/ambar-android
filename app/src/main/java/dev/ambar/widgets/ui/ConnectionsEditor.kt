package dev.ambar.widgets.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import dev.ambar.widgets.Connections
import dev.ambar.widgets.UiAction
import dev.ambar.widgets.UiState

private val ConnectionFields = listOf(
    ConnectionFieldSpec(
        key = "HA_URL",
        label = "Servidor HTTPS",
        help = "URL HTTPS del servidor, sin ruta.",
        keyboardType = KeyboardType.Uri
    ),
    ConnectionFieldSpec(
        key = "DASHBOARD_PATH",
        label = "Ruta del panel",
        help = "Opcional. Ruta relativa del panel; debe empezar por / y no incluir dominio."
    ),
    ConnectionFieldSpec(
        key = "DOT_URL",
        label = "Enlace de Dot",
        help = "Opcional. Enlace HTTPS con la ruta /dots o /dots/.",
        keyboardType = KeyboardType.Uri
    ),
    ConnectionFieldSpec("TEMPERATURE_ENTITY", "Entidad de temperatura", "Entidad de Home Assistant en minúsculas."),
    ConnectionFieldSpec("WEATHER_ENTITY", "Entidad meteorológica", "Entidad de Home Assistant en minúsculas."),
    ConnectionFieldSpec("POWER_ENTITY", "Entidad de potencia", "Entidad de Home Assistant en minúsculas."),
    ConnectionFieldSpec("PLUG_POWER_ENTITY", "Potencia del enchufe", "Entidad de Home Assistant en minúsculas."),
    ConnectionFieldSpec("ENERGY_ENTITY", "Entidad de energía diaria", "Entidad de Home Assistant en minúsculas."),
    ConnectionFieldSpec(
        "ENERGY_ATTRIBUTE",
        "Atributo de energía diaria",
        "Opcional. En blanco, se usa el estado del sensor de energía diaria."
    ),
    ConnectionFieldSpec(
        "MONTH_ATTRIBUTE",
        "Atributo mensual",
        "Opcional. Escribe state para usar el estado del mismo sensor de energía; otro nombre lee un atributo de ese sensor."
    ),
    ConnectionFieldSpec(
        "YESTERDAY_ATTRIBUTE",
        "Atributo de energía de ayer",
        "Opcional. Atributo del mismo sensor de energía."
    ),
    ConnectionFieldSpec(
        "INVOICE_ATTRIBUTE",
        "Atributo de importe",
        "Opcional. Atributo del mismo sensor de energía."
    ),
    ConnectionFieldSpec(
        "PROJECTED_ATTRIBUTE",
        "Atributo de proyección",
        "Opcional. Atributo del mismo sensor de energía."
    ),
    ConnectionFieldSpec("COUNTER_ENTITY", "Entidad del contador", "Entidad de Home Assistant en minúsculas."),
    ConnectionFieldSpec("COUNTER_LABEL", "Etiqueta del contador", "Opcional. Nombre mostrado en el widget."),
    ConnectionFieldSpec("VACUUM_ENTITY", "Entidad del aspirador", "Entidad de Home Assistant en minúsculas."),
    ConnectionFieldSpec("VACUUM_LABEL", "Etiqueta del aspirador", "Opcional. Nombre mostrado en el widget."),
    ConnectionFieldSpec("VACUUM_BATTERY_ENTITY", "Entidad de batería del aspirador", "Entidad de Home Assistant en minúsculas."),
    ConnectionFieldSpec("BELL_BATTERY_ENTITY", "Entidad de batería del timbre", "Entidad de Home Assistant en minúsculas."),
    ConnectionFieldSpec("BELL_LABEL", "Etiqueta del timbre", "Opcional. Nombre mostrado en el widget."),
    ConnectionFieldSpec("ISSUES_ENTITY", "Entidad de incidencias", "Entidad de Home Assistant en minúsculas."),
    ConnectionFieldSpec(
        "ISSUES_ATTRIBUTE",
        "Atributo de incidencias",
        "Opcional. Atributo de la entidad de incidencias."
    ),
    ConnectionFieldSpec("ISSUES_LABEL", "Etiqueta de incidencias", "Opcional. Nombre mostrado en el widget.")
)

private val ConnectionGroups = listOf(
    ConnectionGroup(
        title = "Servidor y acceso",
        description = "Dirección del servidor, ruta del panel y acceso opcional a Dot.",
        keys = listOf("HA_URL", "DASHBOARD_PATH", "DOT_URL"),
        initiallyExpanded = true
    ),
    ConnectionGroup(
        title = "Temperatura y tiempo",
        description = "Entidades que aportan temperatura y condiciones meteorológicas.",
        keys = listOf("TEMPERATURE_ENTITY", "WEATHER_ENTITY")
    ),
    ConnectionGroup(
        title = "Energía",
        description = "Potencia, energía diaria e indicadores del mismo sensor.",
        keys = listOf(
            "POWER_ENTITY",
            "PLUG_POWER_ENTITY",
            "ENERGY_ENTITY",
            "ENERGY_ATTRIBUTE",
            "MONTH_ATTRIBUTE",
            "YESTERDAY_ATTRIBUTE",
            "INVOICE_ATTRIBUTE",
            "PROJECTED_ATTRIBUTE"
        )
    ),
    ConnectionGroup(
        title = "Contadores y dispositivos",
        description = "Entidades y etiquetas opcionales de los dispositivos de Casa.",
        keys = listOf(
            "COUNTER_ENTITY",
            "COUNTER_LABEL",
            "VACUUM_ENTITY",
            "VACUUM_LABEL",
            "VACUUM_BATTERY_ENTITY",
            "BELL_BATTERY_ENTITY",
            "BELL_LABEL"
        )
    ),
    ConnectionGroup(
        title = "Incidencias",
        description = "Entidad, atributo y etiqueta opcional del resumen de incidencias.",
        keys = listOf("ISSUES_ENTITY", "ISSUES_ATTRIBUTE", "ISSUES_LABEL")
    )
)

private data class ConnectionFieldSpec(
    val key: String,
    val label: String,
    val help: String,
    val keyboardType: KeyboardType = KeyboardType.Text
)

private data class ConnectionGroup(
    val title: String,
    val description: String,
    val keys: List<String>,
    val initiallyExpanded: Boolean = false
)

@Composable
internal fun ConnectionSettingsPanel(
    state: UiState,
    onAction: (UiAction) -> Unit,
    onAskLogout: () -> Unit
) {
    if (state.editingConnections) {
        ConnectionsEditor(
            connections = state.connections,
            editable = !state.linked && !state.busy && !state.linking,
            linked = state.linked,
            onAction = onAction
        )
    } else {
        ConnectionOverview(state, onAction, onAskLogout)
    }
}

@Composable
private fun ConnectionOverview(
    state: UiState,
    onAction: (UiAction) -> Unit,
    onAskLogout: () -> Unit
) {
    val canEdit = !state.linked && !state.busy && !state.linking
    val urlsValid = state.connections.urlsValid()
    val canLink = state.connections.ready && urlsValid && canEdit

    ConnectionCard {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Mi casa", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurface)
                Text(
                    "Configura las conexiones de Ámbar con Home Assistant.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            val status = when {
                state.linked -> "Cuenta vinculada"
                state.linking -> "Vinculando cuenta"
                state.busy -> "Operación en curso"
                canLink -> "Listo para vincular"
                !urlsValid -> "Revisa el formato de las URL"
                else -> "Falta configuración"
            }
            ConnectionStatus(status, positive = state.linked || canLink)

            Text(
                when {
                    state.linked -> "Cierra sesión en Mi casa para editar las conexiones."
                    state.linking -> "Espera a que termine la vinculación o cancélala para editar."
                    state.busy -> "Espera a que termine la operación para editar las conexiones."
                    canLink -> "El servidor y al menos una entidad están configurados."
                    !urlsValid -> "Revisa que el servidor use HTTPS sin ruta y que el enlace opcional de Dot apunte a /dots."
                    else -> "Añade la URL del servidor y al menos una entidad para activar la vinculación."
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            OutlinedButton(
                onClick = { onAction(UiAction.EditConnections) },
                enabled = canEdit,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Configurar conexiones")
            }

            when {
                state.linked -> {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        androidx.compose.material3.FilledTonalButton(
                            onClick = { onAction(UiAction.Refresh) },
                            enabled = !state.busy,
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Actualizar")
                        }
                        TextButton(
                            onClick = onAskLogout,
                            enabled = !state.busy,
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Cerrar sesión")
                        }
                    }
                }

                state.linking -> {
                    OutlinedButton(
                        onClick = { onAction(UiAction.StopLogin) },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Cancelar vinculación")
                    }
                }

                canLink -> {
                    Button(
                        onClick = { onAction(UiAction.Login) },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Vincular")
                    }
                }
            }
        }
    }
}

@Composable
private fun ConnectionsEditor(
    connections: Connections,
    editable: Boolean,
    linked: Boolean,
    onAction: (UiAction) -> Unit
) {
    var values by remember(connections.values) { mutableStateOf(connections.values.toMap()) }
    var confirmClear by remember { mutableStateOf(false) }
    val serverUrl = values["HA_URL"].orEmpty()
    val dotUrl = values["DOT_URL"].orEmpty()
    val urlsValid = connectionUrlError("HA_URL", serverUrl) == null &&
        connectionUrlError("DOT_URL", dotUrl) == null

    ConnectionCard {
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Configurar conexiones", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurface)
                Text(
                    "Los cambios se aplican al guardar. No introduzcas tokens ni contraseñas.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            if (!editable) {
                ConnectionNotice(
                    if (linked) {
                        "Cierra sesión en Mi casa para editar las conexiones."
                    } else {
                        "Espera a que termine la operación para editar las conexiones."
                    }
                )
                TextButton(
                    onClick = { onAction(UiAction.CancelConnections) },
                    modifier = Modifier.align(Alignment.End)
                ) {
                    Text("Volver")
                }
            } else {
                Text(
                    "Puedes guardar el formulario vacío. Para vincular, se necesita el servidor y al menos una entidad.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                ConnectionGroups.forEach { group ->
                    ConnectionSection(
                        group = group,
                        values = values,
                        enabled = editable,
                        onValueChange = { key, value -> values = values + (key to value) }
                    )
                }

                OutlinedButton(
                    onClick = { confirmClear = true },
                    enabled = editable,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Borrar campos")
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(
                        onClick = { onAction(UiAction.CancelConnections) },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Cancelar")
                    }
                    Button(
                        onClick = {
                            val cleanValues = values.mapValues { it.value.trim() }
                                .filterValues { it.isNotEmpty() }
                            onAction(UiAction.SaveConnections(Connections(cleanValues).normalized()))
                        },
                        enabled = editable && urlsValid,
                        modifier = Modifier.weight(1.2f)
                    ) {
                        Text("Guardar")
                    }
                }
            }
        }
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("¿Borrar todos los campos?") },
            text = { Text("Se vaciará este borrador. Los cambios solo se aplicarán si después pulsas Guardar.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        values = emptyMap()
                        confirmClear = false
                    },
                    enabled = editable
                ) {
                    Text("Borrar campos")
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmClear = false }) {
                    Text("Cancelar")
                }
            }
        )
    }
}

@Composable
private fun ConnectionSection(
    group: ConnectionGroup,
    values: Map<String, String>,
    enabled: Boolean,
    onValueChange: (String, String) -> Unit
) {
    var expanded by remember(group.title) { mutableStateOf(group.initiallyExpanded) }

    ConnectionCard {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(group.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text(
                        group.description,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                TextButton(onClick = { expanded = !expanded }) {
                    Text(if (expanded) "Ocultar" else "Editar")
                }
            }

            if (expanded) {
                val fields = ConnectionFields.filter { it.key in group.keys }
                fields.forEach { field ->
                    ConnectionInput(
                        field = field,
                        value = values[field.key].orEmpty(),
                        enabled = enabled,
                        onValueChange = { onValueChange(field.key, it) }
                    )
                }
            }
        }
    }
}

@Composable
private fun ConnectionInput(
    field: ConnectionFieldSpec,
    value: String,
    enabled: Boolean,
    onValueChange: (String) -> Unit
) {
    val validationMessage = if (field.key == "HA_URL" || field.key == "DOT_URL") {
        connectionUrlError(field.key, value)
    } else {
        null
    }

    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(field.label) },
        supportingText = {
            Text(validationMessage ?: field.help)
        },
        isError = validationMessage != null,
        enabled = enabled,
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = field.keyboardType),
        modifier = Modifier.fillMaxWidth()
    )
}

@Composable
private fun ConnectionStatus(label: String, positive: Boolean) {
    val color = if (positive) Color(0xFFA6D2B4) else MaterialTheme.colorScheme.primary
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Spacer(
            modifier = Modifier
                .size(9.dp)
                .clip(CircleShape)
                .background(color)
        )
        Text(label, style = MaterialTheme.typography.bodyMedium, color = color)
    }
}

@Composable
private fun ConnectionNotice(message: String) {
    Card(
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)
    ) {
        Text(
            message,
            modifier = Modifier.padding(14.dp),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}

@Composable
private fun ConnectionCard(content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)
    ) {
        Column(modifier = Modifier.padding(16.dp), content = content)
    }
}

private fun Connections.urlsValid(): Boolean =
    connectionUrlError("HA_URL", this["HA_URL"]) == null &&
        connectionUrlError("DOT_URL", this["DOT_URL"]) == null

private fun connectionUrlError(key: String, value: String): String? {
    if (value.isBlank()) return null
    return Connections(mapOf(key to value)).normalized().validationError()
}
