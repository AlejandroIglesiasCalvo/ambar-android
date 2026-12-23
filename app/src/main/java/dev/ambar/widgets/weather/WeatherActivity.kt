package dev.ambar.widgets.weather

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import dev.ambar.widgets.ui.AmbarColors
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Keep the component used by existing widget and notification PendingIntents. */
class WeatherActivity : ComponentActivity() {
    companion object {
        fun intent(context: Context, refresh: Boolean = false) =
            Intent(context, WeatherActivity::class.java).putExtra("refreshLocal", refresh)
    }

    private val refresh = Channel<Unit>(Channel.CONFLATED)
    private var data by mutableStateOf<LocalWeather?>(null)
    private var busy by mutableStateOf(false)
    private var canRefresh by mutableStateOf(false)
    private var now by mutableLongStateOf(System.currentTimeMillis())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = AmbarColors) {
                ForecastScreen(data, now, busy, canRefresh, onBack = { finish() },
                    onRefresh = { refresh.trySend(Unit) },
                    onSettings = { startActivity(WeatherSettingsActivity.intent(this)) })
            }
        }
        var force = savedInstanceState == null && intent.getBooleanExtra("refreshLocal", false)
        val c = applicationContext
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                try {
                    // Re-read consent and the encrypted snapshot on return from settings.
                    canRefresh = WeatherRuntime.blocked(c) == null
                    data = withContext(Dispatchers.IO) { WeatherRuntime.snapshot(c) }
                    now = System.currentTimeMillis()
                    var request = force || data?.outlook == null || data?.daytime == null
                    force = false
                    while (isActive) {
                        if (request && canRefresh) {
                            busy = true
                            data = WeatherRuntime.refresh(c, visible = { isActive })
                            now = System.currentTimeMillis()
                            busy = false
                            WeatherRuntime.redraw(c)
                        }
                        // Follow the hourly boundary and expire an open forecast even if
                        // WorkManager is delayed. No location queries on the minute ticks.
                        val expiry = data?.takeIf { it.available }?.let { it.updated + WEATHER_LIMIT }
                        val delay = minOf(60_000L - now % 60_000L, (expiry ?: Long.MAX_VALUE) - now)
                        val manual = withTimeoutOrNull(delay.coerceAtLeast(1)) { refresh.receive() } != null
                        now = System.currentTimeMillis()
                        canRefresh = WeatherRuntime.blocked(c) == null
                        val expired = expiry != null && now >= expiry
                        data = withContext(Dispatchers.IO) { WeatherRuntime.snapshot(c) }
                        request = manual || (expired && data?.available != true)
                    }
                } finally {
                    busy = false
                    data = null
                }
            }
        }
    }
}
