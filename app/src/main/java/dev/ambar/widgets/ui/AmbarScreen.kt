package dev.ambar.widgets.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.ScrollState
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import dev.ambar.widgets.CardData
import dev.ambar.widgets.WidgetDrawing
import dev.ambar.widgets.isLock
import dev.ambar.widgets.accessories.AccessorySettings
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.ambar.widgets.Instance
import dev.ambar.widgets.Kind
import dev.ambar.widgets.Style
import dev.ambar.widgets.UiAction
import dev.ambar.widgets.UiState
import kotlin.math.roundToInt

private val Graphite = Color(0xFF171716)
private val SurfaceLow = Color(0xFF20201F)
private val SurfaceHigh = Color(0xFF292826)
private val Ink = Color(0xFFF4F0E9)
private val MutedInk = Color(0xFFBEB7AD)
private val Amber = Color(0xFFF2BB72)
private val Outline = Color(0xFF49443D)
private val Success = Color(0xFFA6D2B4)

internal val AmbarColors = darkColorScheme(
    primary = Amber,
    onPrimary = Graphite,
    primaryContainer = Color(0xFF4B3927),
    onPrimaryContainer = Color(0xFFFFE9CE),
    secondary = Amber,
    secondaryContainer = Color(0xFF493A2C),
    onSecondaryContainer = Color(0xFFFFCF90),
    surfaceContainer = SurfaceLow,
    surfaceContainerHigh = SurfaceHigh,
    surfaceContainerHighest = SurfaceHigh,
    outlineVariant = Outline,
    onSecondary = Graphite,
    background = Graphite,
    onBackground = Ink,
    surface = SurfaceLow,
    onSurface = Ink,
    surfaceVariant = SurfaceHigh,
    onSurfaceVariant = MutedInk,
    outline = Outline,
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005)
)

private data class AccentOption(val label: String, val color: Color, val value: Int)

private val AccentOptions = listOf(
    AccentOption("Ámbar", Amber, 0xFFF2BB72.toInt()),
    AccentOption("Terracota", Color(0xFFE99A7A), 0xFFE99A7A.toInt()),
    AccentOption("Salvia", Color(0xFFA9C9A8), 0xFFA9C9A8.toInt()),
    AccentOption("Lavanda", Color(0xFFC5B1E8), 0xFFC5B1E8.toInt())
)

/** Pantalla de configuración de Ámbar. El estado y las acciones pertenecen al llamador. */
@Composable
fun AmbarScreen(state: UiState, onAction: (UiAction) -> Unit) {
    var draftStyle by remember(state.editing?.id, state.editing?.style) {
        mutableStateOf(state.editing?.style ?: Style())
    }
    var confirmLogout by remember { mutableStateOf(false) }

    MaterialTheme(colorScheme = AmbarColors) {
        Surface(modifier = Modifier.fillMaxSize(), color = Graphite) {
            BoxWithConstraints(modifier = Modifier.fillMaxSize().safeDrawingPadding()) {
                val expanded = maxWidth >= 600.dp
                val compactHomeScroll = rememberScrollState()
                val editScroll = remember(state.editingConnections, state.editing?.id) { ScrollState(0) }
                val compactScroll = if (state.editingConnections || state.editing != null) {
                    editScroll
                } else {
                    compactHomeScroll
                }
                val expandedListScroll = rememberScrollState()
                val expandedHomeScroll = rememberScrollState()
                val expandedEditorScroll = remember(state.editingConnections, state.editing?.id) { ScrollState(0) }
                val expandedRightScroll = if (state.editingConnections || state.editing != null) {
                    expandedEditorScroll
                } else {
                    expandedHomeScroll
                }

                Column(modifier = Modifier.fillMaxSize()) {
                    Header(
                        busy = state.busy,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 20.dp, end = 20.dp, top = 11.dp, bottom = 16.dp)
                    )

                    state.message?.let { message ->
                        MessageCard(
                            message = message,
                            onDismiss = { onAction(UiAction.Dismiss) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 20.dp)
                                .padding(bottom = 12.dp)
                        )
                    }
                    state.connectionError?.let { error ->
                        MessageCard(
                            message = error,
                            onDismiss = null,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 20.dp)
                                .padding(bottom = 12.dp)
                        )
                    }

                    if (expanded) {
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth()
                                .padding(horizontal = 24.dp, vertical = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(20.dp)
                        ) {
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxHeight()
                                    .verticalScroll(expandedListScroll),
                                verticalArrangement = Arrangement.spacedBy(16.dp)
                            ) {
                                StudioButton(state.busy)
                                WidgetLibrary(state, onAction)
                                ConfiguredWidgets(state.instances, onAction)
                            }

                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxHeight()
                                    .verticalScroll(expandedRightScroll),
                                verticalArrangement = Arrangement.spacedBy(16.dp)
                            ) {
                                val editing = state.editing
                                if (editing != null) {
                                    InstanceEditor(
                                        instance = editing,
                                        style = draftStyle,
                                        busy = state.busy,
                                        onStyleChange = { draftStyle = it },
                                        onSave = {
                                            onAction(UiAction.Save(editing.copy(style = draftStyle)))
                                        },
                                        onCancel = { onAction(UiAction.Cancel) }
                                    )
                                    CalendarAccess(state, onAction)
                                    LocalWeatherAccess()
                                    AccessorySettings()
                                    ConnectionSettingsPanel(state, onAction) { confirmLogout = true }
                                    DotAccess(state.busy, onAction)
                                } else if (state.editingConnections) {
                                    ConnectionSettingsPanel(state, onAction) { confirmLogout = true }
                                } else {
                                    ConnectionSettingsPanel(state, onAction) { confirmLogout = true }
                                    IntroCard()
                                    CalendarAccess(state, onAction)
                                    LocalWeatherAccess()
                                    AccessorySettings()
                                    DotAccess(state.busy, onAction)
                                }
                            }
                        }
                    } else {
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth()
                                .verticalScroll(compactScroll)
                                .padding(horizontal = 20.dp)
                                .padding(bottom = 24.dp),
                            verticalArrangement = Arrangement.spacedBy(16.dp)
                        ) {
                            val editing = state.editing
                            if (editing != null) {
                                InstanceEditor(
                                    instance = editing,
                                    style = draftStyle,
                                    busy = state.busy,
                                    onStyleChange = { draftStyle = it },
                                    onSave = {
                                        onAction(UiAction.Save(editing.copy(style = draftStyle)))
                                    },
                                    onCancel = { onAction(UiAction.Cancel) }
                                )
                            } else if (state.editingConnections) {
                                ConnectionSettingsPanel(state, onAction) { confirmLogout = true }
                            } else {
                                StudioButton(state.busy)
                                ConnectionSettingsPanel(state, onAction) { confirmLogout = true }
                                WidgetLibrary(state, onAction)
                                ConfiguredWidgets(state.instances, onAction)
                                CalendarAccess(state, onAction)
                                LocalWeatherAccess()
                                AccessorySettings()
                                DotAccess(state.busy, onAction)
                            }
                        }
                    }
                }

                if (confirmLogout) {
                    AlertDialog(
                        onDismissRequest = { confirmLogout = false },
                        title = { Text("Cerrar sesión en Mi casa") },
                        text = { Text("Se cerrará la sesión de la cuenta vinculada en Ámbar.") },
                        confirmButton = {
                            TextButton(
                                onClick = {
                                    confirmLogout = false
                                    onAction(UiAction.Logout)
                                },
                                enabled = !state.busy
                            ) {
                                Text("Cerrar sesión")
                            }
                        },
                        dismissButton = {
                            TextButton(onClick = { confirmLogout = false }) {
                                Text("Cancelar")
                            }
                        },
                        containerColor = SurfaceHigh,
                        titleContentColor = Ink,
                        textContentColor = MutedInk
                    )
                }
            }
        }
    }
}

@Composable
private fun Header(busy: Boolean, modifier: Modifier = Modifier) {
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically) {
        BrandGem(modifier = Modifier.size(44.dp))
        Spacer(Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = "Ámbar",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.SemiBold,
                color = Ink
            )
            Text(
                text = "Widgets de inicio y bloqueo",
                style = MaterialTheme.typography.bodyMedium,
                color = MutedInk
            )
        }
        if (busy) {
            CircularProgressIndicator(
                modifier = Modifier.size(20.dp),
                color = Amber,
                strokeWidth = 2.dp
            )
        }
    }
}

@Composable
private fun IntroCard() {
    SurfaceCard {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Personaliza Ámbar", style = MaterialTheme.typography.titleLarge, color = Ink)
            Text(
                "Añade widgets y ajusta cada uno por separado. Puedes usar el calendario sin vincular ninguna cuenta.",
                style = MaterialTheme.typography.bodyMedium,
                color = MutedInk
            )
        }
    }
}

@Composable
private fun StudioButton(busy: Boolean, widgetId: Int? = null) {
    val context = LocalContext.current
    Button(
        onClick = {
            val intent = android.content.Intent(context, dev.ambar.widgets.studio.StudioActivity::class.java)
            if (widgetId != null) intent.putExtra("widget", widgetId)
            context.startActivity(intent)
        },
        enabled = !busy,
        modifier = Modifier.fillMaxWidth()
    ) {
        Text(if (widgetId == null) "Mis widgets" else "Editar diseño")
    }
}

@Composable
private fun WidgetLibrary(state: UiState, onAction: (UiAction) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SectionHeading(
            title = "Añadir al escritorio",
            supportingText = "Elige el tamaño y la ubicación en la pantalla de inicio."
        )
        if (!state.pinSupported) {
            MessageCard(
                message = "Este lanzador no permite añadir widgets desde la app. Puedes incorporarlos desde la pantalla de inicio.",
                onDismiss = null
            )
        }
        listOf(Kind.WEATHER, Kind.MONTH, Kind.TODAY, Kind.CLOCK, Kind.HOME).forEach { kind ->
            WidgetOption(
                kind = kind,
                enabled = state.pinSupported && !state.busy,
                onClick = { onAction(UiAction.Pin(kind)) }
            )
        }
        SectionHeading(
            title = "Pantalla de bloqueo",
            supportingText = "En Samsung, abre LockStar, entra en Widgets de aplicaciones y elige Ámbar. Añade cada pieza por separado."
        )
        SurfaceCard {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                listOf(Kind.LOCK_CLOCK, Kind.LOCK_AGENDA).forEach { kind ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        KindIcon(kind, modifier = Modifier.size(40.dp))
                        Spacer(Modifier.width(10.dp))
                        Column {
                            Text(kind.title, style = MaterialTheme.typography.titleSmall, color = Ink)
                            Text(widgetDescription(kind), style = MaterialTheme.typography.bodySmall, color = MutedInk)
                        }
                    }
                }
                Text(
                    "En la pantalla de bloqueo pueden verse títulos, lugares y nombres de accesorios. Puedes ocultarlos en los ajustes de cada pieza.",
                    color = Amber,
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }
    }
}

@Composable
private fun WidgetOption(kind: Kind, enabled: Boolean, onClick: () -> Unit) {
    SurfaceCard(padding = PaddingValues(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            KindIcon(kind, modifier = Modifier.size(46.dp))
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    kind.title,
                    style = MaterialTheme.typography.titleSmall,
                    color = Ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    widgetDescription(kind),
                    style = MaterialTheme.typography.bodySmall,
                    color = MutedInk,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    kind.size,
                    style = MaterialTheme.typography.labelSmall,
                    color = Amber
                )
            }
            Spacer(Modifier.width(6.dp))
            FilledTonalButton(
                onClick = onClick,
                enabled = enabled,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                modifier = Modifier.semantics {
                    contentDescription = "Añadir ${kind.title} a inicio"
                }
            ) {
                Text("Añadir", maxLines = 1)
            }
        }
    }
}

@Composable
private fun ConfiguredWidgets(instances: List<Instance>, onAction: (UiAction) -> Unit) {
    if (instances.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SectionHeading(title = "Tus widgets")
        instances.forEach { instance ->
            ConfiguredWidget(instance = instance, onClick = { onAction(UiAction.Edit(instance)) })
        }
    }
}

@Composable
private fun ConfiguredWidget(instance: Instance, onClick: () -> Unit) {
    SurfaceCard(padding = PaddingValues(horizontal = 12.dp, vertical = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            KindIcon(instance.kind, modifier = Modifier.size(42.dp))
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(instance.kind.title, style = MaterialTheme.typography.titleSmall, color = Ink)
                Text(
                    "${instance.kind.size} · N.º ${instance.id}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MutedInk
                )
            }
            TextButton(onClick = onClick, contentPadding = PaddingValues(horizontal = 10.dp)) {
                Text("Configurar")
            }
        }
    }
}

@Composable
private fun InstanceEditor(
    instance: Instance,
    style: Style,
    busy: Boolean,
    onStyleChange: (Style) -> Unit,
    onSave: () -> Unit,
    onCancel: () -> Unit
) {
    SurfaceCard(padding = PaddingValues(18.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(18.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                KindIcon(instance.kind, modifier = Modifier.size(44.dp))
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text("Ajustes del widget", style = MaterialTheme.typography.titleLarge, color = Ink)
                    Text(
                        "${instance.kind.title} · N.º ${instance.id}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MutedInk
                    )
                }
                TextButton(onClick = onCancel, enabled = !busy) { Text("Cancelar") }
            }

            StudioButton(busy, instance.id)
            if (instance.kind == Kind.CUSTOM) return@Column
            LivePreview(instance, style)
            val maxTransparency = if (instance.kind.isLock) 100 else 45
            SliderSetting(
                title = "Transparencia del fondo",
                valueLabel = "${(100 - style.opacity).coerceIn(0, maxTransparency)} %",
                value = (100 - style.opacity).toFloat().coerceIn(0f, maxTransparency.toFloat()),
                valueRange = 0f..maxTransparency.toFloat(),
                steps = maxTransparency - 1,
                enabled = !busy,
                onValueChange = { transparency ->
                    onStyleChange(
                        style.copy(opacity = (100 - transparency.roundToInt()).coerceIn(100 - maxTransparency, 100))
                    )
                }
            )

            SliderSetting(
                title = "Tamaño del texto",
                valueLabel = "${(style.scale * 100).roundToInt()} %",
                value = style.scale.coerceIn(0.85f, 1.15f),
                valueRange = 0.85f..1.15f,
                steps = 14,
                enabled = !busy,
                onValueChange = { scale -> onStyleChange(style.copy(scale = scale)) }
            )

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Color de acento", style = MaterialTheme.typography.titleSmall, color = Ink)
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    AccentOptions.chunked(2).forEach { rowOptions ->
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            rowOptions.forEach { option ->
                                val selected = style.accent == option.value
                                FilterChip(
                                    selected = selected,
                                    onClick = { onStyleChange(style.copy(accent = option.value)) },
                                    enabled = !busy,
                                    label = { Text(option.label, maxLines = 1) },
                                    leadingIcon = {
                                        Box(
                                            modifier = Modifier
                                                .size(12.dp)
                                                .clip(CircleShape)
                                                .background(option.color)
                                        )
                                    },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }
                }
            }

            if (instance.kind == Kind.LOCK_CLOCK) {
                PreferenceSwitch(
                    "Mostrar la hora",
                    "Desactívala si prefieres conservar el reloj de Samsung.",
                    style.showClock,
                    !busy
                ) {
                    onStyleChange(style.copy(showClock = it))
                }
                PreferenceSwitch(
                    "Texto oscuro",
                    "Para fondos claros.",
                    style.darkInk,
                    !busy
                ) {
                    onStyleChange(style.copy(darkInk = it))
                }
            }
            if (instance.kind == Kind.LOCK_AGENDA) {
                PreferenceSwitch(
                    "Pasar citas con botones",
                    "Actívalo si el editor de bloqueo no permite deslizar la lista.",
                    style.pageButtons,
                    !busy
                ) {
                    onStyleChange(style.copy(pageButtons = it))
                }
            }

            if (instance.kind == Kind.TODAY || instance.kind == Kind.MONTH || instance.kind == Kind.LOCK_AGENDA) {
                PreferenceSwitch(
                    title = "Mostrar títulos de citas",
                    supportingText = "Si lo desactivas, las citas se mostrarán como «Ocupado».",
                    checked = style.titles,
                    enabled = !busy,
                    onCheckedChange = { onStyleChange(style.copy(titles = it)) }
                )
            }

            if (instance.kind != Kind.CLOCK) PreferenceSwitch(
                title = "Mostrar detalles",
                supportingText = detailDescription(instance.kind),
                checked = style.details,
                enabled = !busy,
                onCheckedChange = { onStyleChange(style.copy(details = it)) }
            )

            Button(
                onClick = onSave,
                enabled = !busy,
                modifier = Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp)
            ) {
                Text("Guardar")
            }
        }
    }
}

@Composable
private fun SliderSetting(
    title: String,
    valueLabel: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    steps: Int,
    enabled: Boolean,
    onValueChange: (Float) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = Ink, modifier = Modifier.weight(1f))
            Text(valueLabel, style = MaterialTheme.typography.labelLarge, color = Amber)
        }
        Slider(
            value = value,
            onValueChange = onValueChange,
            valueRange = valueRange,
            steps = steps,
            enabled = enabled
        )
    }
}

@Composable
private fun PreferenceSwitch(
    title: String,
    supportingText: String,
    checked: Boolean,
    enabled: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = Ink)
            Text(supportingText, style = MaterialTheme.typography.bodySmall, color = MutedInk)
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange, enabled = enabled)
    }
}

@Composable
private fun CalendarAccess(state: UiState, onAction: (UiAction) -> Unit) {
    val context = LocalContext.current
    ServiceCard(
        title = "Calendario",
        description = "Ámbar necesita permiso de lectura para mostrar tus citas.",
        status = if (state.calendar) "Permiso concedido" else "Permiso necesario",
        positive = state.calendar,
        busy = state.busy,
        actionLabel = if (state.calendar) "Gestionar acceso" else "Conceder acceso",
        onAction = { onAction(UiAction.Calendar) },
        extra = {
            if (state.calendar) TextButton(
                onClick = {
                    context.startActivity(android.content.Intent(context,
                        dev.ambar.widgets.agenda.BirthdayActivity::class.java))
                },
                modifier = Modifier.fillMaxWidth()
            ) { Text("Cumpleaños · Solo punto") }
        }
    )
}

@Composable
private fun ServiceCard(
    title: String,
    description: String,
    status: String,
    positive: Boolean,
    busy: Boolean,
    actionLabel: String,
    onAction: () -> Unit,
    extra: @Composable () -> Unit = {}
) {
    SurfaceCard {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            SectionHeading(title = title, supportingText = description)
            StatusLine(label = status, positive = positive)
            FilledTonalButton(
                onClick = onAction,
                enabled = !busy,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(actionLabel)
            }
            extra()
        }
    }
}

@Composable
private fun StatusLine(label: String, positive: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(
            modifier = Modifier
                .size(9.dp)
                .clip(CircleShape)
                .background(if (positive) Success else Amber)
        )
        Text(
            label,
            style = MaterialTheme.typography.bodyMedium,
            color = if (positive) Success else Amber
        )
    }
}

@Composable
private fun LocalWeatherAccess() {
    val context = androidx.compose.ui.platform.LocalContext.current
    SurfaceCard {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            SectionHeading(title = "Tiempo local")
            Text("Elige la precisión de tu ubicación, los avisos y tu horario de descanso.",
                style = MaterialTheme.typography.bodyMedium, color = MutedInk)
            FilledTonalButton(
                onClick = { context.startActivity(dev.ambar.widgets.weather.WeatherActivity.intent(context)) },
                modifier = Modifier.fillMaxWidth()
            ) { Text("Ver previsión") }
            FilledTonalButton(
                onClick = { context.startActivity(dev.ambar.widgets.weather.WeatherSettingsActivity.intent(context)) },
                modifier = Modifier.fillMaxWidth()
            ) { Text("Configurar Tiempo") }
        }
    }
}

@Composable
private fun DotAccess(busy: Boolean, onAction: (UiAction) -> Unit) {
    SurfaceCard {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            SectionHeading(title = "Acceso a Dot")
            Text(
                "Abre la app oficial de ChatGPT. Para hablar con Dot, puede que tengas que tocar el icono del teléfono.",
                style = MaterialTheme.typography.bodyMedium,
                color = MutedInk
            )
            FilledTonalButton(
                onClick = { onAction(UiAction.Dot) },
                enabled = !busy,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Abrir ChatGPT")
            }
        }
    }
}

@Composable
private fun MessageCard(message: String, onDismiss: (() -> Unit)?, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier,
        color = Color(0xFF352B20),
        shape = RoundedCornerShape(18.dp),
        border = BorderStroke(1.dp, Color(0xFF665138))
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(message, style = MaterialTheme.typography.bodySmall, color = Ink, modifier = Modifier.weight(1f))
            if (onDismiss != null) {
                TextButton(onClick = onDismiss, contentPadding = PaddingValues(horizontal = 8.dp)) {
                    Text("Cerrar")
                }
            }
        }
    }
}

@Composable
private fun SectionHeading(title: String, supportingText: String? = null) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = Ink)
        supportingText?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MutedInk)
        }
    }
}

@Composable
internal fun SurfaceCard(
    modifier: Modifier = Modifier,
    padding: PaddingValues = PaddingValues(16.dp),
    content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        border = BorderStroke(1.dp, Outline),
        colors = CardDefaults.cardColors(containerColor = SurfaceLow)
    ) {
        Column(modifier = Modifier.padding(padding), content = content)
    }
}

@Composable
private fun BrandGem(modifier: Modifier = Modifier) {
    androidx.compose.foundation.Image(
        painter = androidx.compose.ui.res.painterResource(dev.ambar.widgets.R.drawable.gem),
        contentDescription = null,
        modifier = modifier.graphicsLayer { scaleX = 1.35f; scaleY = 1.35f }
    )
}

@Composable
private fun LivePreview(instance: Instance, style: Style) {
    val context = LocalContext.current
    val kind = instance.kind
    val aspect = when (kind) {
        Kind.CUSTOM, Kind.TODAY, Kind.WEATHER -> 313f/166
        Kind.CLOCK -> 211f/137
        Kind.LOCK_CLOCK, Kind.LOCK_AGENDA -> remember(instance.id) {
            val options = android.appwidget.AppWidgetManager.getInstance(context).getAppWidgetOptions(instance.id)
            val dimensions = dev.ambar.widgets.LockTasks.sizes(kind, options).first()
            (dimensions.width / dimensions.height).coerceIn(1.05f, 5.2f)
        }
        Kind.HOME, Kind.MONTH -> remember(instance.id) {
            val options = android.appwidget.AppWidgetManager.getInstance(context).getAppWidgetOptions(instance.id)
            val width = options.getInt(android.appwidget.AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH)
            val height = options.getInt(android.appwidget.AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT)
            if (width > 0 && height > 0) width.toFloat() / height else if (kind == Kind.HOME) 211f/294 else 313f/566
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Vista previa con datos de ejemplo", style = MaterialTheme.typography.labelMedium, color = MutedInk)
        BoxWithConstraints(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(
            Brush.linearGradient(when {
                kind == Kind.LOCK_CLOCK && style.darkInk -> listOf(Color(0xFFC9D8F4), Color(0xFFB4C7E4))
                kind.isLock -> listOf(Color(0xFF185773), Color(0xFF0A3546))
                else -> listOf(Color(0xFF897154), Color(0xFF3B4D54))
            })
        ).padding(10.dp), contentAlignment = Alignment.Center) {
            val width = minOf(maxWidth, 224.dp * aspect)
            val height = width / aspect
            val remote = remember(kind, style, width, height) {
                val data = CardData.sample(kind).copy(instance = instance.copy(id = -1, style = style))
                WidgetDrawing.render(context, data, width.value, height.value)
            }
            AndroidView(
                factory = { android.widget.FrameLayout(it) },
                update = { frame ->
                    if (kind.isLock) frame.removeAllViews()
                    if (frame.childCount == 0) frame.addView(remote.apply(context, frame))
                    else remote.reapply(context, frame.getChildAt(0))
                },
                modifier = Modifier.width(width).aspectRatio(aspect)
            )
        }
    }
}

@Composable
private fun KindIcon(kind: Kind, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier,
        color = SurfaceHigh,
        shape = RoundedCornerShape(16.dp)
    ) {
        Canvas(modifier = Modifier.padding(9.dp).fillMaxSize()) {
            drawKindGlyph(kind)
        }
    }
}

private fun DrawScope.drawKindGlyph(kind: Kind) {
    val scale = size.minDimension / 24f
    val offsetX = (size.width - 24f * scale) / 2f
    val offsetY = (size.height - 24f * scale) / 2f
    fun point(x: Float, y: Float) = androidx.compose.ui.geometry.Offset(offsetX + x * scale, offsetY + y * scale)
    fun line(x1: Float, y1: Float, x2: Float, y2: Float, color: Color = Amber, width: Float = 1.8f) {
        drawLine(color, point(x1, y1), point(x2, y2), width * scale, cap = StrokeCap.Round)
    }
    fun roundRect(x: Float, y: Float, w: Float, h: Float, radius: Float = 2f) {
        drawRoundRect(
            color = Amber,
            topLeft = point(x, y),
            size = androidx.compose.ui.geometry.Size(w * scale, h * scale),
            cornerRadius = androidx.compose.ui.geometry.CornerRadius(radius * scale),
            style = Stroke(width = 1.8f * scale)
        )
    }

    when (kind) {
        Kind.CUSTOM, Kind.TODAY, Kind.LOCK_AGENDA -> {
            roundRect(3f, 4f, 18f, 17f)
            line(3.5f, 9f, 20.5f, 9f)
            line(7f, 2.5f, 7f, 6f)
            line(17f, 2.5f, 17f, 6f)
            listOf(12f, 16f).forEach { y ->
                drawCircle(Amber, 0.9f * scale, point(7f, y))
                line(10f, y, 17.5f, y, MutedInk, 1.3f)
            }
        }
        Kind.MONTH -> {
            roundRect(3f, 4f, 18f, 17f)
            line(3.5f, 9f, 20.5f, 9f)
            line(7f, 2.5f, 7f, 6f)
            line(17f, 2.5f, 17f, 6f)
            listOf(7f, 12f, 17f).forEach { x ->
                listOf(12f, 16f).forEach { y ->
                    drawCircle(if (x == 12f && y == 12f) Amber else MutedInk, 0.85f * scale, point(x, y))
                }
            }
        }
        Kind.CLOCK, Kind.LOCK_CLOCK -> {
            drawCircle(Amber, 8.8f * scale, point(12f, 12f), style = Stroke(width = 1.8f * scale))
            line(12f, 12f, 12f, 6.5f)
            line(12f, 12f, 16.3f, 14.5f)
            drawCircle(Amber, 1.1f * scale, point(12f, 12f))
        }
        Kind.HOME -> {
            line(3.5f, 11.5f, 12f, 4f)
            line(12f, 4f, 20.5f, 11.5f)
            line(5.5f, 10.5f, 5.5f, 20f)
            line(18.5f, 10.5f, 18.5f, 20f)
            line(5.5f, 20f, 18.5f, 20f)
            line(10f, 20f, 10f, 14f)
            line(10f, 14f, 14f, 14f)
            line(14f, 14f, 14f, 20f)
        }
        Kind.WEATHER -> {
            drawCircle(Amber, 4f * scale, point(9f, 9f), style = Stroke(width = 1.7f * scale))
            line(9f, 2f, 9f, 3f)
            line(2.5f, 9f, 4f, 9f)
            line(14f, 4f, 15f, 3f)
            line(15f, 11f, 16f, 11f)
            val cloud = Path().apply {
                moveTo(point(5.5f, 19f).x, point(5.5f, 19f).y)
                quadraticTo(point(4f, 19f).x, point(4f, 19f).y, point(4f, 17.5f).x, point(4f, 17.5f).y)
                quadraticTo(point(4f, 16f).x, point(5.5f, 16f).y, point(6.5f, 16f).x, point(6.5f, 16f).y)
                quadraticTo(point(7f, 12.5f).x, point(8.5f, 12.5f).y, point(10f, 15f).x, point(10f, 15f).y)
                quadraticTo(point(12.5f, 13.5f).x, point(16f, 14.5f).y, point(16.5f, 16.5f).x, point(16.5f, 16.5f).y)
                quadraticTo(point(20f, 16f).x, point(20f, 16f).y, point(20f, 17.5f).x, point(20f, 17.5f).y)
                quadraticTo(point(20f, 19f).x, point(19f, 19f).y, point(17.5f, 19f).x, point(17.5f, 19f).y)
                close()
            }
            drawPath(cloud, MutedInk, style = Stroke(width = 1.7f * scale, cap = StrokeCap.Round))
        }
    }
}

private fun widgetDescription(kind: Kind): String = when (kind) {
    Kind.CUSTOM -> "Diseño personalizado"
    Kind.LOCK_CLOCK -> "Reloj, fecha y previsión meteorológica"
    Kind.LOCK_AGENDA -> "Citas de hoy y estado de los accesorios"
    Kind.TODAY -> "Agenda semanal y citas"
    Kind.MONTH -> "Calendario mensual y agenda"
    Kind.CLOCK -> "Hora y acceso a Dot"
    Kind.HOME -> "Consumo y dispositivos"
    Kind.WEATHER -> "Fecha y previsión meteorológica"
}

private fun detailDescription(kind: Kind): String = when (kind) {
    Kind.CUSTOM -> "Configura los bloques desde Mis widgets."
    Kind.LOCK_CLOCK -> "Muestra el estado del tiempo si hay espacio."
    Kind.LOCK_AGENDA -> "Puede mostrar lugares de las citas y niveles de batería de los accesorios conectados."
    Kind.HOME -> "Muestra datos de consumo y el estado de los dispositivos configurados."
    Kind.MONTH -> "Muestra indicadores en los días con eventos."
    Kind.TODAY -> "Muestra información adicional de las citas."
    Kind.WEATHER -> "Muestra previsión y condiciones meteorológicas."
    Kind.CLOCK -> "Muestra la fecha junto a la hora."
}
