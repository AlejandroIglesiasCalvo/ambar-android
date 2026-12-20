package dev.ambar.widgets

import android.Manifest
import dev.ambar.widgets.weather.WeatherRuntime
import android.app.Application
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.browser.customtabs.CustomTabsIntent
import kotlinx.coroutines.Job
import kotlinx.coroutines.withTimeoutOrNull
import java.lang.ref.WeakReference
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
import dev.ambar.widgets.home.HomeVault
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
        if (intent.getBooleanExtra("missingChat", false)) vm.tell("Instala ChatGPT para abrir Dot.")
        if (savedInstanceState == null && editing > 0) {
            val item = vm.state.instances.firstOrNull { it.id == editing }
            if (item != null) vm.edit(item) else if (configureId > 0) { finish(); return }
        }
        setContent {
            val state = vm.state
            BackHandler(state.editing != null || state.editingConnections) {
                act(if (state.editingConnections) UiAction.CancelConnections else UiAction.Cancel)
            }
            AmbarScreen(state, ::act)
        }
        if (savedInstanceState == null && configureId < 0) {
            lifecycleScope.launch(Dispatchers.Default) { publishPreviews(applicationContext) }
        }
    }
    override fun onResume() {
        super.onResume()
        // Permission changes made in Android settings also affect existing widgets.
        if (Store.widgets(applicationContext).any { it.kind == Kind.LOCK_AGENDA }) {
            lifecycleScope.launch(Dispatchers.IO) {
                val app = applicationContext
                Tasks.sync(app)
                if (LockTasks.needsAccessories(app, Store.widgets(app))) LockTasks.accessoriesChanged(app)
                else Tasks.redraw(app) { it.kind == Kind.LOCK_AGENDA }
            }
        }
        vm.update()
        val app = applicationContext
        if (WeatherRuntime.enabled(app)) lifecycleScope.launch(Dispatchers.IO) {
            WeatherRuntime.sync(app, WeatherRuntime.needed(app))
            if (!WeatherRuntime.allowed(app) || !WeatherRuntime.locationOn(app)) WeatherRuntime.age(app)
        }
    }
    private fun resultIntent() = Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, configureId)
    private fun act(action: UiAction) {
        when (action) {
            is UiAction.Edit -> {
                if (action.instance.kind == Kind.CUSTOM) {
                    startActivity(Intent(this, dev.ambar.widgets.studio.StudioActivity::class.java)
                        .putExtra("widget", action.instance.id))
                    return
                }
                vm.edit(action.instance)
            }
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
            UiAction.EditConnections -> vm.editConnections(true)
            UiAction.CancelConnections -> vm.editConnections(false)
            is UiAction.SaveConnections -> vm.saveConnections(action.value)
            UiAction.Calendar -> if (Agenda.allowed(this)) {
                startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    android.net.Uri.parse("package:" + packageName)))
            } else calendar.launch(Manifest.permission.READ_CALENDAR)
            UiAction.Dot -> try {
                val intent = Links.dot(this)
                if (intent.getBooleanExtra("missingChat", false)) vm.tell("Instala ChatGPT para abrir Dot.")
                else startActivity(intent)
            } catch (_: ActivityNotFoundException) { vm.tell("Instala ChatGPT para abrir Dot.") }
            UiAction.Login -> {
                val owner = WeakReference(this)
                vm.account(action) { auth ->
                    val activity = owner.get()?.takeUnless { it.isDestroyed || it.isFinishing }
                        ?: throw IllegalStateException("Actividad no disponible")
                    val height = activity.windowManager.currentWindowMetrics.bounds.height()
                    val tab = CustomTabsIntent.Builder()
                        .setInitialActivityHeightPx((height * .87f).toInt())
                        .setShowTitle(true)
                        .setShareState(CustomTabsIntent.SHARE_STATE_OFF)
                        .build()
                    tab.launchUrl(activity, auth)
                }
            }
            UiAction.StopLogin -> vm.cancelLogin()
            UiAction.Refresh, UiAction.Logout -> vm.account(action)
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
    val providers = manager.installedProviders.associateBy { it.provider }
    for (kind in Kind.entries) {
        val component = c.component(kind)
        val info = providers[component] ?: continue
        val category = AppWidgetProviderInfo.WIDGET_CATEGORY_HOME_SCREEN or
            (if (kind.isLock) AppWidgetProviderInfo.WIDGET_CATEGORY_KEYGUARD else 0)
        if ((info.generatedPreviewCategories and category) == category) continue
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
        val connections = Connections.read(app)
        val last = if (linked) HomeClient.snapshot(app) else null
        state = state.copy(instances = Store.widgets(app), calendar = Agenda.allowed(app), linked = linked,
            connections = connections,
            pinSupported = AppWidgetManager.getInstance(app).isRequestPinAppWidgetSupported,
            homeStatus = when {
                last == null -> "Sin vincular"
                !connections.hasEntities -> "Vinculada · elige sensores en Mis widgets"
                last.updated == 0L -> "Pendiente de la primera lectura"
                else -> freshness(app, last)
            })
    }
    fun tell(message: String?) { state = state.copy(message = message) }
    fun edit(item: Instance?) { state = state.copy(editing = item, message = null) }
    private fun hasHomeWidgets() = Store.widgets(app).any { dev.ambar.widgets.studio.StudioRuntime.home(app, it) }

    fun refreshWidgets(target: Int? = null, refreshHome: Boolean = false) {
        viewModelScope.launch(Dispatchers.IO) {
            Tasks.sync(app)
            if (refreshHome && HomeClient.linked(app) && hasHomeWidgets()) Tasks.requestHome(app, true)
            Tasks.redraw(app) { target == null || it.id == target }
        }
    }
    fun editConnections(edit: Boolean) {
        if (edit && (state.busy || state.linked || state.linking)) return
        state = state.copy(editingConnections = edit, connectionError = null, message = null)
    }

    fun saveConnections(draft: Connections) {
        if (!state.editingConnections || state.busy || state.linking || HomeClient.linked(app)) return
        val candidate = draft.normalized()
        val error = candidate.validationError()
        if (error != null) {
            state = state.copy(connectionError = error)
            return
        }
        state = state.copy(busy = true, connectionError = null)
        viewModelScope.launch {
            val saved = withContext(Dispatchers.IO) {
                if (HomeClient.linked(app)) false else {
                    val previous = Connections.read(app)
                    if (previous != candidate) {
                        HomeVault.clear(app, removeKey = true)
                        if (previous["HA_URL"] != candidate["HA_URL"]) {
                            dev.ambar.widgets.studio.StudioHome.clear(app)
                            dev.ambar.widgets.studio.StudioStore.clearBindings(app)
                        }
                    }
                    Connections.persist(app, candidate)
                }
            }
            state = state.copy(busy = false, editingConnections = !saved,
                connectionError = if (saved) null else "No se pudieron guardar las conexiones en el dispositivo.")
            update()
            if (saved) {
                tell(if (candidate.values.isEmpty()) "Conexiones vacías" else "Conexiones guardadas")
                refreshWidgets()
            }
        }
    }

    private var operation: Job? = null

    fun cancelLogin() {
        if (state.linking) operation?.cancel()
    }

    fun account(action: UiAction, openBrowser: ((android.net.Uri) -> Unit)? = null) {
        if (state.busy || state.editingConnections) return
        if (action == UiAction.Login && !state.connections.ready) {
            editConnections(true)
            return
        }
        state = state.copy(busy = true, linking = action == UiAction.Login, message = null)
        operation = viewModelScope.launch {
            val message = try {
                when (action) {
                    UiAction.Login -> {
                        val outcome = LoginService.during(app) {
                            withTimeoutOrNull(159_000L) {
                                val accepted = LocalLogin.link(app, requireNotNull(openBrowser))
                                if (!accepted) {
                                    "No se completó el acceso. Pulsa Vincular Home Assistant para iniciar otro intento."
                                } else if (!state.connections.hasEntities) {
                                    "Casa vinculada. Elige sensores en Mis widgets."
                                } else {
                                    state = state.copy(linking = false, message = "Leyendo los datos de Casa…")
                                    if (withContext(Dispatchers.IO) { HomeClient.refresh(app) }) {
                                        "Casa vinculada y actualizada"
                                    } else "Casa vinculada. Falta recibir la primera lectura."
                                }
                            }
                        }
                        outcome ?: if (HomeClient.linked(app)) "Casa vinculada. Actualiza para comprobar los datos."
                            else "La autorización ha caducado. Pulsa Vincular Home Assistant para repetirla."
                    }
                    UiAction.Logout -> {
                        withContext(Dispatchers.IO) { HomeClient.logout(app) }
                        "Se ha cerrado la sesión de Casa"
                    }
                    else -> when {
                        !state.connections.hasEntities -> {
                            if (withContext(Dispatchers.IO) { hasHomeWidgets() }) "Actualización solicitada para tus widgets de Casa."
                            else "Casa vinculada. Elige sensores en Mis widgets."
                        }
                        withContext(Dispatchers.IO) { HomeClient.refresh(app) } -> "Casa actualizada"
                        else -> "No se ha podido actualizar Casa. Comprueba la conexión."
                    }
                }
            } catch (e: CancellationException) {
                state = state.copy(busy = false, linking = false, message = "Vinculación cancelada.")
                update()
                throw e
            } catch (_: Exception) { "No se pudo completar la conexión con Home Assistant." }
            state = state.copy(busy = false, linking = false, message = message)
            update()
            refreshWidgets(refreshHome = action == UiAction.Login || action == UiAction.Refresh)
        }
    }
}
