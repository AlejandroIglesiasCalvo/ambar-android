package dev.ambar.widgets.studio

import android.Manifest
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.database.Cursor
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.os.Process
import android.os.SystemClock
import android.system.Os
import android.system.OsConstants
import android.system.StructPollfd
import dev.ambar.widgets.Store
import java.io.ByteArrayOutputStream
import java.io.FileNotFoundException
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicReference

/**
 * Single-use delivery from the Android shell, never an exported activity with a trusted extra.
 * Only shell can write. No design, local name, binding or reading is returned to the caller.
 */
class StudioProvider : ContentProvider() {
    private val active = AtomicReference<String?>(null)
    @Volatile private var lastFailure: String? = null

    override fun onCreate() = true

    private fun shell(): Context {
        val c = requireNotNull(context)
        val uid = try { Binder.getCallingUidOrThrow() } catch (_: IllegalStateException) { -1 }
        if (uid != Process.SHELL_UID ||
            c.checkCallingPermission(Manifest.permission.DUMP) != PackageManager.PERMISSION_GRANTED) {
            throw SecurityException("Solo para ADB autorizado.")
        }
        return c
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val c = shell() // Check Binder identity before starting the background reader.
        if (mode != "w" || uri.authority != c.packageName + ".studio" ||
            uri.query != null || uri.fragment != null) throw FileNotFoundException()
        val p = uri.pathSegments
        val nonce = p.lastOrNull()?.takeIf { NONCE.matches(it) } ?: throw FileNotFoundException()
        val widget: Int?
        val version: Long
        when {
            p.size == 3 && p[0] == "v1" && p[1] == "library" -> {
                widget = null
                version = 0L
            }
            p.size == 5 && p[0] == "v1" && p[1] == "widget" -> {
                widget = p[2].toIntOrNull()?.takeIf { it > 0 } ?: throw FileNotFoundException()
                version = p[3].toLongOrNull()?.takeIf { it >= 0L } ?: throw FileNotFoundException()
            }
            else -> throw FileNotFoundException()
        }
        if (!active.compareAndSet(null, nonce)) throw FileNotFoundException("Envío en curso.")
        try {
            val identity = Binder.clearCallingIdentity()
            try {
                if (StudioStore.receipt(c, nonce) != null) throw FileNotFoundException("Envío repetido.")
            } finally {
                Binder.restoreCallingIdentity(identity)
            }
            val (reader, writer) = ParcelFileDescriptor.createPipe()
            Thread({
                try {
                    val text = readDocument(reader)
                    if (StudioStore.accept(c, nonce, widget, version, text)) {
                        if (widget != null) StudioRuntime.changed(c, widget)
                    } else lastFailure = nonce
                } catch (_: Exception) {
                    lastFailure = nonce
                } finally {
                    active.compareAndSet(nonce, null)
                }
            }, "AmbarDesign").start()
            return writer
        } catch (e: Exception) {
            active.compareAndSet(nonce, null)
            throw e
        }
    }

    private fun readDocument(reader: ParcelFileDescriptor): String =
        ParcelFileDescriptor.AutoCloseInputStream(reader).use { stream ->
            val poll = StructPollfd().apply {
                fd = reader.fileDescriptor
                events = OsConstants.POLLIN.toShort()
            }
            val deadline = SystemClock.elapsedRealtime() + 15_000L
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(4096)
            while (true) {
                val left = (deadline - SystemClock.elapsedRealtime()).toInt()
                require(left > 0 && Os.poll(arrayOf(poll), left) > 0)
                val n = stream.read(buffer)
                if (n < 0) break
                require(out.size() + n <= DesignCodec.MAX_BYTES)
                out.write(buffer, 0, n)
            }
            Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(out.toByteArray())).toString()
        }

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
        val c = shell()
        val identity = Binder.clearCallingIdentity()
        try {
            return Bundle().apply {
                when (method) {
                    "revision" -> {
                        val id = requireNotNull(arg?.toIntOrNull())
                        require(Store.widgets(c).any { it.id == id })
                        putLong("revision", StudioStore.revision(c, id))
                    }
                    "receipt" -> {
                        require(arg != null && NONCE.matches(arg))
                        val revision = StudioStore.receipt(c, arg)
                        val result = when {
                            active.get() == arg -> "PENDING"
                            revision != null -> "APPLIED"
                            lastFailure == arg -> "REJECTED"
                            else -> "UNKNOWN"
                        }
                        putString("result", result)
                        if (revision != null) putLong("revision", revision)
                    }
                    else -> throw IllegalArgumentException("Operación desconocida.")
                }
            }
        } finally {
            Binder.restoreCallingIdentity(identity)
        }
    }

    override fun getType(uri: Uri): String? = null
    override fun query(uri: Uri, projection: Array<out String>?, selection: String?,
        selectionArgs: Array<out String>?, sortOrder: String?): Cursor? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = throw UnsupportedOperationException()
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int =
        throw UnsupportedOperationException()
    override fun update(uri: Uri, values: ContentValues?, selection: String?,
        selectionArgs: Array<out String>?): Int = throw UnsupportedOperationException()

    private companion object {
        val NONCE = Regex("[A-Za-z0-9_-]{16,64}")
    }
}
