package dev.ambar.widgets.accessories

internal object AccessoryLogic {
    fun batteryPercent(value: ByteArray?): Int? {
        if (value == null || value.size != 1) return null
        return (value[0].toInt() and 0xFF).takeIf { it in 0..100 }
    }
}

/**
 * In-memory readings keyed by BluetoothDevice. Each read has a ticket so a late callback
 * cannot restore a disconnected device or overwrite a more recent platform notification.
 */
internal class LiveBatteries<D : Any> {
    private data class Reading(val level: AccessoryLevel, val at: Long, val fromGatt: Boolean)
    private val readings = mutableMapOf<D, Reading>()
    private val pending = mutableMapOf<D, Any>()

    @Synchronized fun begin(device: D): Any = Any().also { pending[device] = it }

    @Synchronized fun finish(device: D, ticket: Any, level: AccessoryLevel?, now: Long) {
        if (pending[device] !== ticket) return
        pending.remove(device)
        if (level != null && level.percent in 0..100) {
            readings[device] = Reading(level, now, true)
        } else if (readings[device]?.fromGatt == true) {
            readings.remove(device)
        }
    }

    @Synchronized fun report(device: D, level: AccessoryLevel, now: Long) {
        if (level.percent !in 0..100) {
            forget(device)
            return
        }
        pending.remove(device)
        readings[device] = Reading(level, now, false)
    }

    @Synchronized fun forget(device: D) {
        pending.remove(device)
        readings.remove(device)
    }

    @Synchronized fun clear() {
        pending.clear()
        readings.clear()
    }

    @Synchronized fun devices(): Set<D> = readings.keys.toSet()

    @Synchronized fun visible(checked: Set<D>, connected: Set<D>, now: Long): List<AccessoryLevel> {
        // Only prune devices checked by this snapshot. A new report may have arrived in between.
        readings.entries.removeAll { (device, reading) ->
            (device in checked && device !in connected) || now - reading.at !in 0L..MAX_AGE_MS
        }
        return readings.filterKeys { it in connected }.values.map { it.level }
            .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
    }

    companion object {
        const val MAX_AGE_MS = 60 * 60 * 1000L
    }
}
