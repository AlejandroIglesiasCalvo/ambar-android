package dev.ambar.widgets.accessories

import dev.ambar.widgets.studio.StudioRuntime
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dev.ambar.widgets.Tasks
import dev.ambar.widgets.LockTasks
import dev.ambar.widgets.Store
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** Short, local redraws on both lock surfaces, even while periodic work is deferred. */
class AccessoryBluetoothReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val c = context.applicationContext
        val items = Store.widgets(c).filter { StudioRuntime.batteries(c, it) }
        val needed = LockTasks.needsAccessories(c, items)
        Accessories.listen(c, needed)
        if (!needed || !Accessories.onBluetoothBroadcast(c, intent)) return
        val result = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                Tasks.redraw(c) { StudioRuntime.batteries(c, it) }
            } finally {
                result.finish()
            }
        }
    }
}
