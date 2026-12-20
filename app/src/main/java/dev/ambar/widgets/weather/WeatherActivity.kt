package dev.ambar.widgets.weather

import android.Manifest
import android.app.TimePickerDialog
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Build
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale

/** Explicit opt-in before the first location query. No background permission prompt. */
class WeatherActivity : ComponentActivity() {
    companion object {
        fun intent(context: Context, refresh: Boolean = false) =
            Intent(context, WeatherActivity::class.java).putExtra("refreshLocal", refresh)
    }

    private var opted by mutableStateOf(false)
    private var granted by mutableStateOf(false)
    private var precise by mutableStateOf(false)
    private var auto by mutableStateOf(false)
    private var hasWeatherWidget by mutableStateOf(false)
    private var alerts by mutableStateOf(false)
    private var notificationsAllowed by mutableStateOf(false)
    private var quiet by mutableStateOf(QuietHours())
    private var preview by mutableStateOf("")
    private var busy by mutableStateOf(false)
    private var status by mutableStateOf("")
    @Volatile private var visible = false
    private var quick = false
    private var afterGrant = false
    private var returningFromSettings = false
    private val request = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        readState()
        afterGrant = granted
        if (!granted) status = "Sin permiso. Puedes cambiarlo en Ajustes de Android."
        if (granted && visible) updateNow()
    }

    private val requestNotifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok && WeatherNotices.allowed(this)) changeAlerts(true) else {
            status = "Los avisos están desactivados. La previsión del widget sigue disponible."
            readState()
        }
    }

    private fun notificationSettings() {
        startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
    }

    private fun changeAlerts(value: Boolean) {
        if (value && !WeatherNotices.allowed(this)) {
            if (Build.VERSION.SDK_INT >= 33) requestNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
            else notificationSettings()
        } else {
            busy = true
            lifecycleScope.launch {
                try {
                    withContext(Dispatchers.IO) { WeatherNotices.enable(applicationContext, value) }
                    status = ""
                    readState()
                } finally { busy = false }
            }
        }
    }

    private fun changeQuietHours(value: QuietHours) {
        if (!value.valid) {
            status = "Elige horas distintas para empezar y terminar el descanso."
            return
        }
        busy = true
        lifecycleScope.launch {
            try {
                val saved = withContext(Dispatchers.IO) { WeatherNotices.saveSchedule(applicationContext, value) }
                status = if (saved) "" else "No se ha podido guardar el horario de descanso."
                readState()
            } finally { busy = false }
        }
    }

    private fun pickTime(start: Boolean) {
        val minute = if (start) quiet.start else quiet.end
        TimePickerDialog(this, { _, hour, minutes ->
            val selected = hour * 60 + minutes
            changeQuietHours(if (start) quiet.copy(start = selected) else quiet.copy(end = selected))
        }, minute / 60, minute % 60, true).show()
    }

    @Composable
    private fun QuietHoursEditor() {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Silenciar durante el descanso", Modifier.weight(1f))
            Switch(checked = quiet.enabled, enabled = !busy,
                onCheckedChange = { changeQuietHours(quiet.copy(enabled = it)) })
        }
        if (!quiet.enabled) return
        fun time(minutes: Int) = String.format(Locale.ROOT, "%02d:%02d", minutes / 60, minutes % 60)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(modifier = Modifier.weight(1f), enabled = !busy, onClick = { pickTime(true) }) {
                Text("Desde " + time(quiet.start))
            }
            OutlinedButton(modifier = Modifier.weight(1f), enabled = !busy, onClick = { pickTime(false) }) {
                Text("Hasta " + time(quiet.end))
            }
        }
        Text("Durante este horario local, Ámbar pausa los avisos del tiempo todos los días.")
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Resumen al terminar el descanso", Modifier.weight(1f))
            Switch(checked = quiet.summary, enabled = !busy,
                onCheckedChange = { changeQuietHours(quiet.copy(summary = it)) })
        }
        if (quiet.summary) Text("Recibirás el resumen con la primera previsión reciente tras el descanso.")
    }

    private fun activate(fine: Boolean) {
        busy = true
        lifecycleScope.launch {
            try {
                WeatherRuntime.consent(applicationContext, true, fine)
                readState()
            } finally { busy = false }
            if (fine && !precise) {
                request.launch(arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION))
            } else if (!granted) request.launch(arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION))
            else if (visible) updateNow()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        quick = intent.getBooleanExtra("refreshLocal", false) && savedInstanceState == null
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(primary = Color(0xfff2bb72),
                background = Color(0xff202123), surface = Color(0xff202123))) {
                Surface(Modifier.fillMaxSize()) {
                    Column(Modifier.safeDrawingPadding().verticalScroll(rememberScrollState()).padding(24.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        Text("Tiempo local", style = MaterialTheme.typography.headlineMedium)
                        Text(when {
                            busy -> "Actualizando…"
                            !opted -> "Desactivado"
                            !granted -> "Sin acceso a ubicación"
                            auto && hasWeatherWidget -> "Automático · cada 30 min"
                            else -> "Actualización al tocar"
                        }, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.titleMedium)
                        if (opted && granted) Text(if (precise) "Ubicación precisa" else "Ubicación aproximada")
                        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                        if (status.isNotEmpty()) Text(status)
                        if (status == "Sin ubicación reciente") {
                            Text("Activa la ubicación del móvil y vuelve a intentarlo con esta pantalla abierta. La búsqueda puede tardar hasta 20 segundos.")
                        }
                        if (opted && granted) {
                            Button(modifier = Modifier.fillMaxWidth(), enabled = !busy, onClick = { updateNow() }) {
                                Text("Actualizar ahora")
                            }
                        }
                        if (opted && granted) {
                            if (preview.isNotBlank()) Text(preview)
                            HorizontalDivider()
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("Avisos del tiempo", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                                Switch(checked = alerts, onCheckedChange = ::changeAlerts, enabled = !busy)
                            }
                            Text("Lluvia, tormentas, viento, posibles heladas y cambios de temperatura. Se respeta el sonido del sistema. El aviso llega en la actualización disponible.")
                            if (alerts) {
                                if (!hasWeatherWidget) Text("Añade un widget con previsión para que los avisos se actualicen en segundo plano.")
                                if (!auto) Text("Para recibir avisos con la app cerrada, permite la ubicación en segundo plano.")
                                QuietHoursEditor()
                            }
                            if (!notificationsAllowed && alerts) Text("Android tiene bloqueadas las notificaciones de Ámbar.")
                            TextButton(onClick = ::notificationSettings) { Text("Configurar notificaciones en Android") }
                            HorizontalDivider()
                        }
                        Text("Ámbar calcula el municipio en el móvil. Para obtener la previsión envía a Open-Meteo por HTTPS las coordenadas redondeadas a 0,01° con ubicación precisa o a 0,1° con aproximada.")
                        Text("Open-Meteo ve tu IP y puede conservar registros con esos datos hasta 90 días. Ámbar guarda cifrada solo la última previsión con su zona, sin coordenadas ni historial.")
                        if (!precise) {
                            Button(modifier = Modifier.fillMaxWidth(), enabled = !busy, onClick = { activate(true) }) {
                                Text("Usar ubicación precisa")
                            }
                            if (!opted || !granted) {
                                OutlinedButton(modifier = Modifier.fillMaxWidth(), enabled = !busy, onClick = { activate(false) }) {
                                    Text("Usar ubicación aproximada")
                                }
                            } else {
                                Text("Si Android no muestra el aviso, activa «Usar ubicación precisa» en Permisos › Ubicación.")
                            }
                        } else {
                            OutlinedButton(modifier = Modifier.fillMaxWidth(), enabled = !busy, onClick = { activate(false) }) {
                                Text("Volver a la aproximada")
                            }
                        }
                        HorizontalDivider()
                        Text("Actualización automática", style = MaterialTheme.typography.titleLarge)
                        Text("Con «Mientras se usa», toca el punto del widget para actualizar. Para hacerlo con la app cerrada, elige " +
                            "Permisos › Ubicación › Permitir siempre en Ajustes. Es opcional. La precisión se elige por separado. Se hace una consulta puntual por ciclo, " +
                            "sin seguimiento continuo. Android puede aplazarla.")
                        if (opted) {
                            OutlinedButton(onClick = {
                                returningFromSettings = true
                                startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
                            }, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text("Abrir ajustes de Android") }
                            TextButton(onClick = {
                                lifecycleScope.launch {
                                    busy = true
                                    try {
                                        WeatherRuntime.consent(applicationContext, false)
                                        readState()
                                        status = "Previsión borrada. Puedes retirar el permiso en Ajustes de Android."
                                    } finally { busy = false }
                                }
                            }, enabled = !busy) { Text("Desactivar y borrar previsión") }
                        }
                        Text("Datos de Open-Meteo · open-meteo.com\nZonas de GeoNames · geonames.org\nCC BY 4.0 · nombres y previsiones adaptados\nMunicipios · Obra derivada de BDLJE CC-BY 4.0 ign.es",
                            style = MaterialTheme.typography.bodySmall)
                        TextButton(onClick = { finish() }) { Text("Cerrar") }
                    }
                }
            }
        }
    }

    private fun readState() {
        opted = WeatherRuntime.enabled(this)
        granted = WeatherRuntime.allowed(this)
        precise = WeatherRuntime.precise(this)
        auto = WeatherRuntime.automatic(this)
        hasWeatherWidget = opted && granted && WeatherRuntime.needed(this)
        alerts = WeatherNotices.enabled(this)
        notificationsAllowed = WeatherNotices.allowed(this)
        quiet = WeatherNotices.schedule(this)
        val now = System.currentTimeMillis()
        preview = if (opted && granted) WeatherRuntime.snapshot(this, now).outlook?.rain(now).orEmpty() else ""
    }

    override fun onResume() {
        super.onResume()
        visible = true
        readState()
        val refresh = quick || afterGrant || returningFromSettings
        returningFromSettings = false
        if (refresh && opted && granted) updateNow()
        else {
            quick = false
            lifecycleScope.launch {
                val c = applicationContext
                WeatherRuntime.sync(c, WeatherRuntime.needed(c))
                if (opted && (!granted || !WeatherRuntime.locationOn(c))) WeatherRuntime.age(c)
            }
        }
    }

    override fun onPause() {
        visible = false
        super.onPause()
    }

    private fun updateNow() {
        afterGrant = false
        status = ""
        if (busy) return
        busy = true
        lifecycleScope.launch {
            val c = applicationContext
            try {
                readState()
                WeatherRuntime.sync(c, WeatherRuntime.needed(c))
                val result = WeatherRuntime.refresh(c, visible = { visible })
                WeatherRuntime.redraw(c)
                readState()
                status = if (result.available) "Zona de ${result.place} · ${result.sky}\n${result.tomorrow}" else result.problem
                if (quick && result.available) finish()
            } finally {
                quick = false
                busy = false
            }
        }
    }
}
