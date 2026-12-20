package dev.ambar.widgets.studio

import android.appwidget.AppWidgetManager
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.first
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.ambar.widgets.ui.AmbarColors

class StudioActivity : ComponentActivity() {
    private val model by viewModels<LibraryModel>()
    private val configuring get() = intent.action == AppWidgetManager.ACTION_APPWIDGET_CONFIGURE
    private val hostId get() = if (configuring)
        intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
    else AppWidgetManager.INVALID_APPWIDGET_ID

    private val open = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) model.importFile(uri)
    }
    private val create = registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) {
        model.export(it)
    }

    private fun hostResult() = Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, hostId)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (configuring) {
            setResult(RESULT_CANCELED, hostResult())
            if (hostId <= 0) {
                finish()
                return
            }
        }
        val bars = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        enableEdgeToEdge(statusBarStyle = bars, navigationBarStyle = bars)
        setContent {
            MaterialTheme(colorScheme = AmbarColors) {
                val snackbar = remember { SnackbarHostState() }
                // A pin callback or an ADB delivery can complete after onResume has loaded the shelf.
                // Keep the draft and its original revision: a later save must still detect conflicts.
                val generation by StudioStore.generation.collectAsStateWithLifecycle()
                LaunchedEffect(generation) {
                    snapshotFlow { model.busy }.first { !it }
                    if (model.initialized && model.lastRead != generation) load()
                }
                LaunchedEffect(model.message) {
                    val text = model.message ?: return@LaunchedEffect
                    snackbar.showSnackbar(text)
                    model.message = null
                }
                LaunchedEffect(model.completed, model.invalidTarget) {
                    if (model.completed && configuring) {
                        setResult(RESULT_OK, hostResult())
                        finish()
                    } else if (model.invalidTarget) finish()
                }
                Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    Box(modifier = Modifier.fillMaxSize().safeDrawingPadding()) {
                        val editing = model.editing
                        when {
                            model.invalidTarget || model.completed -> Unit
                            editing != null -> key(editing.key) {
                                DesignEditor(editing.initial, editing.placement?.instance,
                                    model::finishEdit, model::cancelEdit)
                            }
                            model.initialized -> LibraryScreen(
                                model, close = ::finish, pin = ::pin, importFile = ::importFile
                            )
                            model.busy -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                            else -> LibraryError(Modifier.align(Alignment.Center),
                                retry = ::load, close = ::finish)
                        }
                        if (model.busy && model.initialized) {
                            LinearProgressIndicator(Modifier.align(Alignment.TopCenter).fillMaxWidth())
                        }
                        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).padding(10.dp))
                        model.dialog?.let { LibraryPrompt(model, it, ::exportFile) }
                        BackHandler(enabled = model.busy) { /* Finish the current transaction first. */ }
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (!isFinishing) load()
    }

    private fun load() {
        model.load(hostId, if (configuring) -1 else intent.getIntExtra("widget", -1))
    }

    private fun importFile() {
        runCatching { open.launch(arrayOf("application/json", "text/plain", "application/octet-stream")) }
            .onFailure { model.showMessage("No hay un selector de archivos disponible.") }
    }

    private fun exportFile(design: Design) {
        model.prepareExport(design)
        runCatching { create.launch("ambar-widget.json") }.onFailure {
            model.export(null)
            model.showMessage("No se pudo abrir el selector de archivos.")
        }
    }

    private fun pin(design: Design) {
        if (!runCatching { StudioPin.request(this, design) }.getOrDefault(false)) {
            model.showMessage("Mantén pulsado el escritorio y elige el widget personalizable de Ámbar.")
        }
    }
}
