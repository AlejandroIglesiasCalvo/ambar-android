package dev.ambar.widgets.studio

import android.app.KeyguardManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.PowerManager
import android.os.SystemClock
import android.os.UserManager
import android.view.MotionEvent
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import dev.ambar.widgets.Tasks
import dev.ambar.widgets.ui.AmbarColors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Non-exported. The only entry point is the immutable one-shot action attached to a live widget. */
class ControlActivity : ComponentActivity() {
    companion object {
        private const val EXTRA_WIDGET = "controlWidget"
        private const val VALID_FOR_MS = 30_000L
        private val gate = ControlGate()
        private val redraw = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        internal fun pending(
            c: Context, widgetId: Int, design: Design, block: Block
        ): PendingIntent? {
            val token = ControlPolicy.token(widgetId, design, block) ?: return null
            val intent = Intent(c, ControlActivity::class.java).apply {
                identifier = token
                putExtra(EXTRA_WIDGET, widgetId)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_MULTIPLE_TASK or
                    Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS or Intent.FLAG_ACTIVITY_NO_HISTORY)
            }
            return PendingIntent.getActivity(c, widgetId, intent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_ONE_SHOT)
        }

        internal fun unlocked(c: Context): Boolean {
            val lock = c.getSystemService(KeyguardManager::class.java) ?: return false
            return !lock.isDeviceLocked && !lock.isKeyguardLocked &&
                c.getSystemService(UserManager::class.java)?.isUserUnlocked == true &&
                c.getSystemService(PowerManager::class.java)?.isInteractive == true
        }
    }

    private var widget = -1
    private var token = ""
    private var startedAt = 0L
    private var ownsPress = false
    private var press: ControlPress? = null
    private var operation: Job? = null
    private var sending by mutableStateOf(false)
    private var target by mutableStateOf<Binding?>(null)
    @Volatile private var inForeground = false
    @Volatile private var attempted = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        widget = intent.getIntExtra(EXTRA_WIDGET, -1)
        token = intent.identifier.orEmpty()
        startedAt = SystemClock.elapsedRealtime()
        if (savedInstanceState != null || widget <= 0 ||
            (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) != 0 ||
            !unlocked(this) || !gate.begin(token, startedAt)
        ) {
            finish()
            return
        }
        ownsPress = true
        setContent {
            BackHandler { finish() }
            MaterialTheme(colorScheme = AmbarColors) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    Box(Modifier.safeDrawingPadding().padding(20.dp), contentAlignment = Alignment.Center) {
                        val selected = target
                        if (selected == null || sending) {
                            CircularProgressIndicator()
                        } else {
                            Surface(
                                shape = RoundedCornerShape(24.dp),
                                color = MaterialTheme.colorScheme.surfaceContainer
                            ) {
                                Column(
                                    Modifier.widthIn(max = 400.dp).verticalScroll(rememberScrollState()).padding(22.dp),
                                    verticalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    Text("Home Assistant", style = MaterialTheme.typography.labelLarge,
                                        color = MaterialTheme.colorScheme.primary)
                                    Text(ControlPolicy.title(selected), style = MaterialTheme.typography.headlineSmall)
                                    Text(selected.label, style = MaterialTheme.typography.titleMedium)
                                    Text(selected.entity, style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    Button(onClick = { submit(selected, true) }, modifier = Modifier.fillMaxWidth()) {
                                        Text("Confirmar acción")
                                    }
                                    TextButton(onClick = { finish() }, modifier = Modifier.fillMaxWidth()) {
                                        Text("Cancelar")
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (!ownsPress || isFinishing || operation != null) return
        inForeground = true
        lifecycleScope.launch {
            delay(VALID_FOR_MS)
            if (!sending) finish()
        }
        operation = lifecycleScope.launch {
            val selected = withContext(Dispatchers.IO) { current() }
            if (selected == null || !ready()) {
                dismissWith("El botón ha cambiado o ya no está vinculado.")
                return@launch
            }
            press = ControlPress(selected)
            if (selected.confirm) target = selected else submit(selected, false)
        }
    }

    private fun ready() = inForeground && unlocked(applicationContext) &&
        SystemClock.elapsedRealtime() - startedAt in 0 until VALID_FOR_MS

    private fun current(): Binding? = runCatching {
        val c = applicationContext
        val owner = AppWidgetManager.getInstance(c).getAppWidgetInfo(widget)?.provider?.packageName
        if (owner == c.packageName) {
            ControlPolicy.resolve(widget, StudioStore.get(c, widget), token, StudioHome.account(c))
        } else null
    }.getOrNull()

    private fun submit(chosen: Binding, confirmed: Boolean) {
        if (sending || isFinishing) return
        sending = true
        operation = lifecycleScope.launch {
            val result = try {
                withContext(Dispatchers.IO) {
                    if (press?.take(current(), ready(), confirmed) != true) return@withContext null
                    attempted = true
                    // Recheck after a possible wait for the connection or OAuth refresh.
                    StudioHome.execute(applicationContext, chosen) { current() == chosen && ready() }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                false
            }
            dismissWith(when (result) {
                true -> "Acción enviada a Home Assistant."
                false -> "Resultado sin confirmar. Comprueba el dispositivo."
                null -> "Acción cancelada. Vuelve a pulsar el botón."
            })
        }
    }

    private fun dismissWith(message: String) {
        if (inForeground && unlocked(this)) Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
        finish()
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if ((ev.flags and (MotionEvent.FLAG_WINDOW_IS_OBSCURED or
                MotionEvent.FLAG_WINDOW_IS_PARTIALLY_OBSCURED)) != 0) {
            finish()
            return true
        }
        return super.dispatchTouchEvent(ev)
    }

    override fun onPause() {
        inForeground = false
        press?.cancel()
        operation?.cancel()
        if (!isFinishing) finish()
        super.onPause()
    }

    override fun onDestroy() {
        super.onDestroy()
        if (widget <= 0 || token.isBlank()) return
        val app = applicationContext
        // Never retry a command. Restore the consumed one-shot link even after cancellation.
        redraw.launch {
            operation?.join()
            if (ownsPress) gate.end(token, SystemClock.elapsedRealtime())
            runCatching { Tasks.redraw(app) { it.id == widget } }
            if (attempted) runCatching { Tasks.requestHome(app, true) }
        }
    }
}
