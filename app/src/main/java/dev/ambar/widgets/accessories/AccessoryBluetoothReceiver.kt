package dev.ambar.widgets.accessories

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dev.ambar.widgets.Kind
import dev.ambar.widgets.LockTasks
import dev.ambar.widgets.Store
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** Short, local redraws on both lock surfaces, even while periodic work is deferred. */
class AccessoryBluetoothReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val c = context.applicationContext
        val items = Store.widgets(c).filter { it.kind == Kind.LOCK_AGENDA && it.style.details }
        val needed = LockTasks.needsAccessories(c, items)
        Accessories.listen(c, needed)
        if (!needed || !Accessories.onBluetoothBroadcast(c, intent)) return
        val result = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                LockTasks.redraw(c, items)
            } finally {
                result.finish()
            }
        }
    }
}
