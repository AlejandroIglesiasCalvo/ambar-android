package dev.ambar.widgets

import android.Manifest
import android.app.Application
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewModelScope
import dev.ambar.widgets.agenda.Agenda
import dev.ambar.widgets.home.HomeClient
import dev.ambar.widgets.ui.AmbarScreen
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    private val vm: Dashboard by viewModels()
    private val calendar = registerForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        vm.update()
        if (!allowed) vm.tell("Permite leer el calendario en Ajustes de Android para mostrar tus citas.")
        vm.refreshWidgets()
    }
    private val configureId get() = if (intent.action == AppWidgetManager.ACTION_APPWIDGET_CONFIGURE)
        intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, -1) else -1

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(statusBarStyle = androidx.activity.SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = androidx.activity.SystemBarStyle.dark(android.graphics.Color.TRANSPARENT))
        val editing = if (configureId > 0) configureId else intent.getIntExtra("editWidget", -1)
        if (configureId > 0) setResult(RESULT_CANCELED, resultIntent())
        vm.update()
        if (savedInstanceState == null && editing > 0) {
            val item = vm.state.instances.firstOrNull { it.id == editing }
            if (item != null) vm.edit(item) else if (configureId > 0) { finish(); return }
        }
        setContent {
            val state = vm.state
            BackHandler(state.editing != null) { act(UiAction.Cancel) }
            AmbarScreen(state, ::act)
        }
        if (savedInstanceState == null && configureId < 0) {
            lifecycleScope.launch(Dispatchers.Default) { publishPreviews(applicationContext) }
        }
    }
    override fun onResume() {
        super.onResume()
        vm.update()
    }
    private fun resultIntent() = Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, configureId)
    private fun act(action: UiAction) {
        when (action) {
            is UiAction.Edit -> vm.edit(action.instance)
            is UiAction.Save -> {
                if (action.instance.id != vm.state.editing?.id) return
                Store.save(this, action.instance)
                vm.edit(null)
                vm.update()
                vm.refreshWidgets(action.instance.id)
                if (configureId > 0) { setResult(RESULT_OK, resultIntent()); finish() }
                else vm.tell("Ajustes guardados")
            }
            UiAction.Cancel -> if (configureId > 0) finish() else vm.edit(null)
            UiAction.Calendar -> if (Agenda.allowed(this)) {
                startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    android.net.Uri.parse("package:" + packageName)))
            } else calendar.launch(Manifest.permission.READ_CALENDAR)
            UiAction.Dot -> try {
                startActivity(Links.dot(this))
            } catch (_: ActivityNotFoundException) { vm.tell("Instala ChatGPT para abrir Dot.") }
            UiAction.Login, UiAction.Refresh, UiAction.Logout -> vm.account(action)
            UiAction.Dismiss -> vm.tell(null)
            is UiAction.Pin -> {
                val manager = AppWidgetManager.getInstance(this)
                val sent = runCatching {
                    val preview = WidgetDrawing.preview(this, action.kind)
                    manager.requestPinAppWidget(component(action.kind), Bundle().apply {
                        putParcelable(AppWidgetManager.EXTRA_APPWIDGET_PREVIEW, preview)
                    }, null)
                }.getOrDefault(false)
                if (!sent) vm.tell("Mantén pulsado el escritorio y elige Widgets › Ámbar.")
            }
        }
    }
}

private fun publishPreviews(c: Context) {
    if (Build.VERSION.SDK_INT < 35) return
    val manager = AppWidgetManager.getInstance(c)
    val category = AppWidgetProviderInfo.WIDGET_CATEGORY_HOME_SCREEN
    val providers = manager.installedProviders.associateBy { it.provider }
    for (kind in Kind.entries) {
        val component = c.component(kind)
        val info = providers[component] ?: continue
        if (info.generatedPreviewCategories and category != 0) continue
        val success = runCatching {
            manager.setWidgetPreview(component, category, WidgetDrawing.preview(c, kind))
        }.getOrDefault(false)
        if (!success) break
    }
}

class Dashboard(private val app: Application) : AndroidViewModel(app) {
    var state by mutableStateOf(UiState())
        private set
    fun update() {
        val linked = HomeClient.linked(app)
        val last = if (linked) HomeClient.snapshot(app) else null
        state = state.copy(instances = Store.widgets(app), calendar = Agenda.allowed(app), linked = linked,
            pinSupported = AppWidgetManager.getInstance(app).isRequestPinAppWidgetSupported,
            homeStatus = when {
                last == null -> "Sin vincular"
                last.updated == 0L -> "Pendiente de la primera lectura"
                else -> freshness(app, last)
            })
    }
    fun tell(message: String?) { state = state.copy(message = message) }
    fun edit(item: Instance?) { state = state.copy(editing = item, message = null) }
    fun refreshWidgets(target: Int? = null) {
        viewModelScope.launch(Dispatchers.IO) {
            Tasks.sync(app)
            Tasks.redraw(app) { target == null || it.id == target }
        }
    }
    fun account(action: UiAction) {
        if (state.busy) return
        state = state.copy(busy = true, message = null)
        viewModelScope.launch {
            val message = try {
                when (action) {
                    UiAction.Login -> {
                        val accepted = LocalLogin.link(app) { uri ->
                            app.startActivity(Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        }
                        when {
                            !accepted -> "No se completó el acceso a Home Assistant. Vuelve a intentarlo."
                            withContext(Dispatchers.IO) { HomeClient.refresh(app) } -> "Casa vinculada y actualizada"
                            else -> "Casa vinculada. Falta recibir la primera lectura."
                        }
                    }
                    UiAction.Logout -> {
                        withContext(Dispatchers.IO) { HomeClient.logout(app) }
                        "Se ha cerrado la sesión de Casa"
                    }
                    else -> if (withContext(Dispatchers.IO) { HomeClient.refresh(app) }) "Casa actualizada"
                        else "No se ha podido actualizar Casa. Comprueba la conexión."
                }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { "No se pudo completar la conexión con Home Assistant." }
            state = state.copy(busy = false, message = message)
            update()
            refreshWidgets()
        }
    }
}
