package dev.ambar.widgets.accessories

import android.Manifest
import android.annotation.SuppressLint
import androidx.annotation.RequiresApi
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattConnectionSettings
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.SystemClock
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import android.content.pm.PackageManager
import android.os.Build
import dev.ambar.widgets.LockTasks
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.asExecutor
import java.util.UUID
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine

/** A single Android permission covers all current connections. No discovery, bonding or disk cache. */
object Accessories {
    private const val REFRESH_BUDGET_MS = 6_000L
    private val batteryServiceUuid = UUID.fromString("0000180f-0000-1000-8000-00805f9b34fb")
    private val batteryLevelUuid = UUID.fromString("00002a19-0000-1000-8000-00805f9b34fb")
    private val gattCallbackExecutor: Executor = Dispatchers.IO.asExecutor()
    private val readings = LiveBatteries<BluetoothDevice>()
    private val refreshLock = Mutex()

    // Optional protected Android broadcast. Some stacks report HFP levels only this way.
    internal const val BATTERY_CHANGED = "android.bluetooth.device.action.BATTERY_LEVEL_CHANGED"
    private const val BATTERY_EXTRA = "android.bluetooth.device.extra.BATTERY_LEVEL"
    private val receiver = AccessoryBluetoothReceiver()
    private var listening = false

    fun enabled(c: Context): Boolean =
        c.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

    @Synchronized fun listen(c: Context, needed: Boolean) {
        val app = c.applicationContext
        if (!needed) readings.clear()
        if (listening == needed) return
        if (needed) {
            // Connection broadcasts can cold-start the process. The optional level event may
            // only reach runtime receivers, so also subscribe for this process's lifetime.
            ContextCompat.registerReceiver(app, receiver, IntentFilter(BATTERY_CHANGED),
                "android.permission.BLUETOOTH_PRIVILEGED", null, ContextCompat.RECEIVER_EXPORTED)
        } else {
            app.unregisterReceiver(receiver)
        }
        listening = needed
    }

    /** Android 17 can verify classic as well as LE links directly. On older releases
     * only keep levels on connections that we can validate through the GATT manager. */
    @SuppressLint("MissingPermission")
    private fun connected(manager: BluetoothManager, d: BluetoothDevice): Boolean = try {
        if (Build.VERSION.SDK_INT >= 37) {
            d.isConnected(BluetoothDevice.TRANSPORT_BREDR) || d.isConnected(BluetoothDevice.TRANSPORT_LE)
        } else isGattConnected(manager, d)
    } catch (_: RuntimeException) {
        false
    }

    @SuppressLint("MissingPermission")
    private fun activeManager(c: Context): BluetoothManager? = try {
        if (!enabled(c)) null else c.getSystemService(BluetoothManager::class.java)
            ?.takeIf { it.adapter?.isEnabled == true }
    } catch (_: RuntimeException) {
        null
    }

    fun snapshot(c: Context): List<AccessoryLevel> {
        val manager = activeManager(c) ?: return clearAndEmpty()
        val checked = readings.devices()
        val live = checked.filterTo(mutableSetOf()) { connected(manager, it) }
        return readings.visible(checked, live, SystemClock.elapsedRealtime())
    }

    /** Opportunistically read the standard Battery Service on existing LE links only. */
    @SuppressLint("MissingPermission")
    suspend fun refresh(c: Context) = refreshLock.withLock {
        val context = c.applicationContext
        val manager = activeManager(context) ?: return@withLock readings.clear()
        withTimeoutOrNull(REFRESH_BUDGET_MS) {
            withContext(Dispatchers.IO) {
                val devices = try {
                    manager.getConnectedDevices(BluetoothProfile.GATT).distinct()
                } catch (_: RuntimeException) {
                    emptyList()
                }
                devices.map { device ->
                    async {
                        val ticket = readings.begin(device)
                        var level: AccessoryLevel? = null
                        try {
                            val percent = readBattery(context, manager, device)
                            if (percent != null && isGattConnected(manager, device) && enabled(context)) {
                                level = AccessoryLevel(deviceName(device), percent)
                            }
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: RuntimeException) {
                            // A disappearing device must not cancel reads on other connections.
                        } finally {
                            readings.finish(device, ticket, level, SystemClock.elapsedRealtime())
                        }
                    }
                }.awaitAll()
            }
        }
        Unit
    }

    /** Update in broadcast order before any asynchronous redraw or worker starts. */
    internal fun onBluetoothBroadcast(c: Context, intent: Intent): Boolean {
        if (!enabled(c)) {
            readings.clear()
            return false
        }
        when (intent.action) {
            BATTERY_CHANGED -> {
                val device = broadcastDevice(intent) ?: return false
                val percent = intent.getIntExtra(BATTERY_EXTRA, -1)
                if (percent !in 0..100) readings.forget(device)
                else readings.report(device, AccessoryLevel(deviceName(device), percent),
                    SystemClock.elapsedRealtime())
            }
            BluetoothAdapter.ACTION_STATE_CHANGED -> {
                when (intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR)) {
                    BluetoothAdapter.STATE_TURNING_OFF, BluetoothAdapter.STATE_OFF -> readings.clear()
                    BluetoothAdapter.STATE_ON -> LockTasks.accessoriesChanged(c)
                    else -> return false
                }
            }
            BluetoothDevice.ACTION_ACL_DISCONNECTED -> {
                val device = broadcastDevice(intent)
                if (device != null) readings.forget(device) else readings.clear()
            }
            BluetoothDevice.ACTION_ACL_CONNECTED -> LockTasks.accessoriesChanged(c)
            BluetoothAdapter.ACTION_CONNECTION_STATE_CHANGED -> {
                if (intent.getIntExtra(BluetoothAdapter.EXTRA_CONNECTION_STATE, -1) ==
                    BluetoothAdapter.STATE_CONNECTED) LockTasks.accessoriesChanged(c)
            }
            else -> return false
        }
        return true
    }

    @Suppress("DEPRECATION")
    private fun broadcastDevice(intent: Intent): BluetoothDevice? = try {
        intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE) as? BluetoothDevice
    } catch (_: RuntimeException) {
        null
    }

    private fun clearAndEmpty(): List<AccessoryLevel> {
        readings.clear()
        return emptyList()
    }

    @SuppressLint("MissingPermission")
    private fun deviceName(device: BluetoothDevice): String = try {
        device.name?.replace(Regex("[\\p{Cntrl}\\p{Cf}]"), "")?.trim()?.takeIf { it.isNotEmpty() }?.take(48)
            ?: "Accesorio Bluetooth"
    } catch (_: RuntimeException) {
        "Accesorio Bluetooth"
    }

    @SuppressLint("MissingPermission")
    private suspend fun readBattery(
        context: Context,
        manager: BluetoothManager,
        device: BluetoothDevice
    ): Int? {
        if (!enabled(context) || !isGattConnected(manager, device)) return null
        return suspendCancellableCoroutine { continuation ->
            val gattReference = AtomicReference<BluetoothGatt?>(null)
            val finished = AtomicBoolean(false)

            @SuppressLint("MissingPermission")
            fun closeGatt() {
                val gatt = gattReference.getAndSet(null)
                try {
                    gatt?.close()
                } catch (_: SecurityException) {
                    // Closing is best effort; the reading is already discarded.
                } catch (_: RuntimeException) {
                    // Closing is best effort; the reading is already discarded.
                }
            }

            @SuppressLint("MissingPermission")
            fun finish(value: Int?) {
                if (!finished.compareAndSet(false, true)) return
                closeGatt()
                try {
                    if (continuation.isActive) continuation.resume(value)
                } catch (_: IllegalStateException) {
                    // A concurrent cancellation has already discarded the reading.
                }
            }

            val callback = object : BluetoothGattCallback() {
                @SuppressLint("MissingPermission")
                override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
                    try {
                        if (!enabled(context)) {
                            finish(null)
                            return
                        }
                        if (status != BluetoothGatt.GATT_SUCCESS || newState == BluetoothProfile.STATE_DISCONNECTED) {
                            finish(null)
                            return
                        }
                        if (newState == BluetoothProfile.STATE_CONNECTED && !gatt.discoverServices()) finish(null)
                    } catch (_: SecurityException) {
                        finish(null)
                    } catch (_: RuntimeException) {
                        finish(null)
                    }
                }

                @SuppressLint("MissingPermission")
                override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
                    try {
                        if (!enabled(context) || status != BluetoothGatt.GATT_SUCCESS) {
                            finish(null)
                            return
                        }
                        val characteristic = gatt.getService(batteryServiceUuid)
                            ?.getCharacteristic(batteryLevelUuid)
                        if (characteristic == null ||
                            (characteristic.properties and BluetoothGattCharacteristic.PROPERTY_READ) == 0 ||
                            !gatt.readCharacteristic(characteristic)
                        ) finish(null)
                    } catch (_: SecurityException) {
                        finish(null)
                    } catch (_: RuntimeException) {
                        finish(null)
                    }
                }

                @SuppressLint("MissingPermission")
                override fun onCharacteristicRead(
                    gatt: BluetoothGatt,
                    characteristic: BluetoothGattCharacteristic,
                    value: ByteArray,
                    status: Int
                ) {
                    try {
                        if (characteristic.uuid != batteryLevelUuid || status != BluetoothGatt.GATT_SUCCESS) {
                            finish(null)
                        } else {
                            finish(AccessoryLogic.batteryPercent(value))
                        }
                    } catch (_: SecurityException) {
                        finish(null)
                    } catch (_: RuntimeException) {
                        finish(null)
                    }
                }

                @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
                @SuppressLint("MissingPermission")
                override fun onCharacteristicRead(
                    gatt: BluetoothGatt,
                    characteristic: BluetoothGattCharacteristic,
                    status: Int
                ) {
                    try {
                        if (characteristic.uuid != batteryLevelUuid || status != BluetoothGatt.GATT_SUCCESS) {
                            finish(null)
                        } else {
                            val value = try {
                                if (enabled(context)) characteristic.value else null
                            } catch (_: SecurityException) {
                                null
                            } catch (_: RuntimeException) {
                                null
                            }
                            finish(AccessoryLogic.batteryPercent(value))
                        }
                    } catch (_: SecurityException) {
                        finish(null)
                    } catch (_: RuntimeException) {
                        finish(null)
                    }
                }
            }

            continuation.invokeOnCancellation {
                finished.set(true)
                closeGatt()
            }

            try {
                if (!continuation.isActive || !enabled(context) ||
                    !isGattConnected(manager, device) || finished.get()
                ) {
                    finish(null)
                    return@suspendCancellableCoroutine
                }
                @SuppressLint("MissingPermission")
                val gatt = if (Build.VERSION.SDK_INT >= 37) {
                    connectGattApi37(device, callback)
                } else {
                    @Suppress("DEPRECATION") // Android 12–16 have no connection-settings overload.
                    device.connectGatt(context, false, callback, BluetoothDevice.TRANSPORT_LE)
                }
                if (gatt == null) {
                    finish(null)
                } else {
                    gattReference.set(gatt)
                    if (finished.get()) closeGatt()
                }
            } catch (_: SecurityException) {
                finish(null)
            } catch (_: RuntimeException) {
                finish(null)
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun isGattConnected(manager: BluetoothManager, device: BluetoothDevice): Boolean = try {
        manager.getConnectionState(device, BluetoothProfile.GATT) == BluetoothProfile.STATE_CONNECTED
    } catch (_: SecurityException) {
        false
    } catch (_: RuntimeException) {
        false
    }

    @RequiresApi(37)
    @SuppressLint("MissingPermission")
    private fun connectGattApi37(
        device: BluetoothDevice,
        callback: BluetoothGattCallback
    ): BluetoothGatt? {
        val settings = BluetoothGattConnectionSettings.Builder()
            .setAutoConnectEnabled(false)
            .setAutomaticMtuEnabled(false)
            .setOpportunisticEnabled(true)
            .setTransport(BluetoothDevice.TRANSPORT_LE)
            .build()
        return device.connectGatt(settings, gattCallbackExecutor, callback)
    }
}
