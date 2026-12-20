package dev.ambar.widgets.studio

import android.app.Application
import android.appwidget.AppWidgetManager
import android.content.ContentResolver
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.ambar.widgets.Instance
import dev.ambar.widgets.Kind
import dev.ambar.widgets.LockTasks
import dev.ambar.widgets.Tasks
import dev.ambar.widgets.Store
import dev.ambar.widgets.component
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.InputStream
import java.util.UUID
import kotlin.math.roundToInt

internal enum class Shelf(val title: String) {
    SAVED("Guardados"), PRESETS("Plantillas"), PLACED("En pantalla")
}

internal data class Placement(
    val instance: Instance, val design: Design?, val revision: Long, val canUndo: Boolean,
    val size: String
) {
    val title get() = "${instance.kind.title} · N.º ${instance.id}"
    fun startingPoint(): Design {
        design?.let { return it }
        val original = Presets.forKind(instance.kind)
        val style = instance.style
        if (instance.kind == Kind.CUSTOM) return original
        return original.copy(base = original.base.copy(
            opacity = style.opacity, accent = style.accent, scale = style.scale
        ))
    }
}

internal data class EditSession(
    val initial: Design, val placement: Placement?, val key: String = UUID.randomUUID().toString()
)

internal sealed interface LibraryDialog {
    data class Import(val design: Design) : LibraryDialog
    data class Export(val design: Design) : LibraryDialog
    data class Delete(val design: Design) : LibraryDialog
    data class Choose(val design: Design) : LibraryDialog
    data class Apply(val design: Design, val destination: Placement) : LibraryDialog
    data class Visibility(val destination: Placement) : LibraryDialog
    data class Restore(val destination: Placement, val undo: Boolean) : LibraryDialog
}

internal fun Design.libraryCopy(duplicate: Boolean = false): Design {
    val title = if (duplicate) "Copia de " + name.take(55).dropLastWhile { it.isHighSurrogate() } else name
    return copy(id = UUID.randomUUID().toString(), revision = 0L, name = title)
}

/** Limit the stream before JSON parsing. SAF providers need not report a length. */
internal fun readTemplate(input: InputStream): Design {
    val buffer = ByteArray(DesignCodec.MAX_BYTES + 1)
    var used = 0
    while (used < buffer.size) {
        val n = input.read(buffer, used, buffer.size - used)
        if (n < 0) break
        require(n > 0)
        used += n
    }
    require(used in 1..DesignCodec.MAX_BYTES)
    return DesignCodec.decode(buffer.decodeToString(0, used, throwOnInvalidSequence = true))
}

/** Designs and bindings stay in the model on rotation. Never put them into saved instance state. */
internal class LibraryModel(private val app: Application) : AndroidViewModel(app) {
    val presets = Presets.all()
    var shelf by mutableStateOf(Shelf.SAVED)
    var saved by mutableStateOf(emptyList<Design>())
        private set
    var placed by mutableStateOf(emptyList<Placement>())
        private set
    var editing by mutableStateOf<EditSession?>(null)
        private set
    var dialog by mutableStateOf<LibraryDialog?>(null)
    var message by mutableStateOf<String?>(null)
    var busy by mutableStateOf(false)
        private set
    var initialized by mutableStateOf(false)
        private set
    var completed by mutableStateOf(false)
        private set
    var invalidTarget by mutableStateOf(false)
        private set
    private var exportPending: Design? = null
    private var configureId = AppWidgetManager.INVALID_APPWIDGET_ID
    val configuring get() = configureId > 0
    val destination get() = placed.firstOrNull { it.instance.id == configureId }

    fun showMessage(text: String) { message = text }

    private fun perform(error: String, work: suspend () -> Unit) {
        if (busy) return
        busy = true
        viewModelScope.launch {
            try {
                work()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                message = error
            } finally {
                busy = false
            }
        }
    }

    var lastRead = -1L
        private set

    private suspend fun refresh() {
        val generation = StudioStore.generation.value
        val (library, current) = withContext(Dispatchers.IO) {
            val manager = AppWidgetManager.getInstance(app)
            StudioStore.library(app) to Store.widgets(app).map { instance ->
                val id = instance.id
                val options = manager.getAppWidgetOptions(id)
                val dimensions = LockTasks.sizes(instance.kind, options).firstOrNull()
                val size = dimensions?.let { "${it.width.roundToInt()} × ${it.height.roundToInt()} dp" }
                    ?: instance.kind.size
                synchronized(StudioStore) {
                    Placement(instance, StudioStore.get(app, id), StudioStore.revision(app, id),
                        StudioStore.canUndo(app, id), size)
                }
            }
        }
        saved = library
        placed = current
        lastRead = generation
        if (configuring && destination?.instance?.kind != Kind.CUSTOM) invalidTarget = true
    }

    fun load(hostId: Int, quickId: Int) {
        configureId = hostId
        perform("No se pudo abrir la biblioteca. Vuelve a intentarlo.") {
            refresh()
            if (!initialized) {
                initialized = true
                if (saved.isEmpty()) shelf = Shelf.PRESETS
                if (!configuring && quickId > 0) {
                    shelf = Shelf.PLACED
                    val target = placed.find { it.instance.id == quickId }
                    if (target == null) message = "El widget ya no está en la pantalla."
                    else edit(target.startingPoint(), target)
                }
            }
        }
    }

    fun edit(d: Design, target: Placement? = destination) {
        editing = EditSession(d, target)
    }

    fun cancelEdit() {
        if (!busy) editing = null
    }

    fun finishEdit(design: Design) {
        val edit = editing ?: return
        val value = design.copy(id = edit.initial.id, revision = edit.initial.revision)
        if (edit.placement != null) {
            dialog = LibraryDialog.Apply(value, edit.placement)
        } else {
            save(value)
        }
    }

    fun save(d: Design) {
        dialog = null
        perform("No se pudo guardar el diseño. Comprueba los bloques y vuelve a intentarlo.") {
            if (!withContext(Dispatchers.IO) { StudioStore.save(app, d) }) {
                message = "No se pudo guardar. Revisa si la biblioteca ha cambiado o está llena."
                refresh()
                return@perform
            }
            editing = null
            refresh()
            shelf = Shelf.SAVED
            message = "Diseño guardado en la biblioteca."
        }
    }

    fun remove(d: Design) {
        dialog = null
        perform("No se pudo eliminar el diseño.") {
            val ok = withContext(Dispatchers.IO) { StudioStore.remove(app, d.id, d.revision) }
            refresh()
            message = if (ok) "Diseño eliminado." else "El diseño ha cambiado. Revisa la biblioteca."
        }
    }

    fun change(target: Placement, d: Design? = null, undo: Boolean = false) {
        dialog = null
        perform("No se pudo actualizar este widget. Revisa su configuración.") {
            val id = target.instance.id
            val changed = withContext(Dispatchers.IO) {
                val manager = AppWidgetManager.getInstance(app)
                if (id !in manager.getAppWidgetIds(app.component(target.instance.kind)) ||
                    (configuring && id != configureId)) return@withContext false
                when {
                    d != null -> StudioStore.apply(app, id, d, target.revision)
                    undo -> StudioStore.undo(app, id, target.revision)
                    else -> StudioStore.restore(app, id, target.revision)
                }.also { if (it) StudioRuntime.changed(app, id) }
            }
            if (changed) {
                editing = null
                if (configuring) {
                    completed = true
                    return@perform
                }
                shelf = Shelf.PLACED
                message = when {
                    d != null -> "Diseño aplicado solo a ${target.title}."
                    undo -> "Cambio deshecho."
                    else -> "Diseño original restaurado."
                }
            } else {
                message = "El widget ha cambiado o ya no está disponible. Vuelve a abrirlo antes de editarlo."
            }
            refresh()
        }
    }

    fun visibility(target: Placement, titles: Boolean, details: Boolean) {
        dialog = null
        perform("No se pudo guardar la visibilidad de este widget.") {
            val item = target.instance
            withContext(Dispatchers.IO) {
                val live = Store.widgets(app).single { it.id == item.id && it.kind == item.kind }
                check(live.style.titles == item.style.titles && live.style.details == item.style.details)
                check(Store.visibility(app, live.id, titles, details))
                Tasks.sync(app)
                Tasks.redraw(app) { it.id == live.id }
            }
            refresh()
            message = "Visibilidad actualizada solo para ${target.title}."
        }
    }

    fun importFile(uri: Uri) {
        perform("No se pudo leer la plantilla. Elige un archivo JSON de Ámbar de hasta 64 kB.") {
            val template = withContext(Dispatchers.IO) {
                require(uri.scheme == ContentResolver.SCHEME_CONTENT)
                requireNotNull(app.contentResolver.openInputStream(uri)).use(::readTemplate)
            }
            dialog = LibraryDialog.Import(template)
        }
    }

    fun prepareExport(d: Design) {
        dialog = null
        exportPending = d
    }

    fun export(uri: Uri?) {
        val design = exportPending
        exportPending = null
        if (uri == null) return
        if (design == null) {
            message = "Vuelve a elegir el diseño que quieras exportar."
            return
        }
        perform("No se pudo exportar la plantilla. Prueba con otra carpeta.") {
            withContext(Dispatchers.IO) {
                require(uri.scheme == ContentResolver.SCHEME_CONTENT)
                val payload = DesignCodec.export(design).toByteArray(Charsets.UTF_8)
                require(payload.size in 1..DesignCodec.MAX_BYTES)
                requireNotNull(app.contentResolver.openOutputStream(uri, "wt")).use { it.write(payload) }
            }
            message = "Plantilla exportada sin conexiones ni textos personales."
        }
    }
}
