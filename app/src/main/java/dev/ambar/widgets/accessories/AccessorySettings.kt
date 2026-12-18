package dev.ambar.widgets.accessories

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import dev.ambar.widgets.LockTasks

@Composable
fun AccessorySettings() {
    val context = LocalContext.current.applicationContext
    var granted by remember { mutableStateOf(Accessories.enabled(context)) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        granted = Accessories.enabled(context)
    }
    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        granted = Accessories.enabled(context)
        LockTasks.accessoriesChanged(context)
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text("Batería de accesorios", style = MaterialTheme.typography.titleMedium)
            Text(
                "La agenda muestra automáticamente el nombre y la batería de los accesorios conectados que comparten su nivel. Ambos datos se ven con el móvil bloqueado. Al desconectarlos, desaparecen.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (granted) {
                Text("Detección automática activa", color = MaterialTheme.colorScheme.primary,
                    style = MaterialTheme.typography.bodyMedium)
            } else {
                Button(onClick = { request.launch(Manifest.permission.BLUETOOTH_CONNECT) }) {
                    Text("Permitir dispositivos cercanos")
                }
            }
        }
    }
}
