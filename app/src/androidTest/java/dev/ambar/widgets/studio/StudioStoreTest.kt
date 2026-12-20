package dev.ambar.widgets.studio

import android.Manifest
import android.content.ComponentName
import android.net.Uri
import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class StudioStoreTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext
    private val widget = Int.MAX_VALUE - 700
    private val fixture = Design("Prueba local", Layout(listOf(
        Block(Part.DATE), Block(Part.ACTION, binding =
            Binding("light.example", "Luz de prueba", "light.turn_on", false, "example-account"))
    )))

    @Test fun providerIsClosedToApplicationsEvenWithALocalResolver() {
        val name = ComponentName(app, StudioProvider::class.java)
        @Suppress("DEPRECATION")
        val info = app.packageManager.getProviderInfo(name, 0)
        assertTrue(info.exported)
        assertFalse(info.grantUriPermissions)
        assertEquals(Manifest.permission.DUMP, info.readPermission)
        assertEquals(Manifest.permission.DUMP, info.writePermission)
        val uri = Uri.parse("content://" + app.packageName + ".studio")
        try {
            app.contentResolver.call(uri, "receipt", UUID.randomUUID().toString(), null)
            fail("La consulta debe rechazar a cualquier proceso salvo shell.")
        } catch (_: SecurityException) { }
        try {
            val path = uri.buildUpon().appendPath("v1").appendPath("library")
                .appendPath(UUID.randomUUID().toString()).build()
            app.contentResolver.openFileDescriptor(path, "w")?.close()
            fail("No se debe abrir un canal desde una aplicación.")
        } catch (_: SecurityException) { }
    }

    @Test fun editingOneCopyKeepsLibraryAndOtherWidgetIndependent() {
        assertEquals(0L, StudioStore.revision(app, widget))
        try {
            assertTrue(StudioStore.save(app, fixture))
            assertFalse(StudioStore.save(app, fixture))
            val saved = StudioStore.library(app).single { it.id == fixture.id }
            assertEquals(fixture.copy(revision = 1), saved)
            assertFalse(StudioStore.remove(app, fixture.id, saved.revision + 1))
            assertTrue(StudioStore.apply(app, widget, saved, 0L))
            assertTrue(StudioStore.apply(app, widget + 1, saved, 0L))
            val updated = saved.copy(base = saved.base.copy(opacity = 25))
            assertFalse(StudioStore.apply(app, widget, updated, 0L))
            assertTrue(StudioStore.apply(app, widget, updated, 1L))
            assertEquals(updated.copy(revision = 2L), StudioStore.get(app, widget))
            assertEquals(saved, StudioStore.get(app, widget + 1))
            assertEquals(saved, StudioStore.library(app).single { it.id == fixture.id })
            assertFalse(StudioStore.undo(app, widget, 1L))
            assertTrue(StudioStore.undo(app, widget, 2L))
            assertEquals(saved.copy(revision = 3L), StudioStore.get(app, widget))
            assertFalse(StudioStore.canUndo(app, widget))
            assertFalse(StudioStore.restore(app, widget, 2L))
            assertTrue(StudioStore.restore(app, widget, 3L))
            assertNull(StudioStore.get(app, widget))
            assertEquals(4L, StudioStore.revision(app, widget))
            assertFalse(StudioStore.apply(app, widget, updated, 2L))
            assertTrue(StudioStore.canUndo(app, widget))
        } finally {
            StudioStore.delete(app, widget)
            StudioStore.delete(app, widget + 1)
            StudioStore.remove(app, fixture.id)
        }
    }

    @Test fun invalidChangesDoNotConsumeARevisionOrDamagePriorState() {
        try {
            assertTrue(StudioStore.apply(app, widget, fixture))
            assertFalse(StudioStore.apply(app, widget, Presets.blank(), 1L))
            assertEquals(fixture.copy(revision = 1L), StudioStore.get(app, widget))
            assertTrue(StudioStore.undo(app, widget))
            assertNull(StudioStore.get(app, widget))
            assertEquals(2L, StudioStore.revision(app, widget))
        } finally {
            StudioStore.delete(app, widget)
        }
    }

    @Test fun shellReceiptsAreTransactionalAndSignOutCannotBeUndone() {
        // Never clear a real user's choices. This scenario uses an isolated emulator.
        assumeTrue(Build.MODEL == "Android SDK built for x86_64")
        assumeTrue(StudioStore.library(app).isEmpty())
        val nonce = UUID.randomUUID().toString()
        val portable = DesignCodec.export(fixture)
        var imported: Design? = null
        try {
            assertFalse(StudioStore.accept(app, nonce, null, 0, "{}"))
            assertNull(StudioStore.receipt(app, nonce))
            assertTrue(StudioStore.accept(app, nonce, null, 0, portable))
            imported = StudioStore.library(app).single()
            assertTrue(imported.blocks().none { it.binding != null })
            assertEquals(1L, StudioStore.receipt(app, nonce))
            assertFalse(StudioStore.accept(app, nonce, null, 0, portable))
            assertEquals(1, StudioStore.library(app).size)
            assertTrue(StudioStore.save(app, fixture))
            assertTrue(StudioStore.apply(app, widget, fixture))
            assertTrue(StudioStore.apply(app, widget, fixture))
            StudioStore.clearBindings(app)
            assertTrue(StudioStore.library(app).all { d -> d.blocks().none { it.binding != null } })
            assertTrue(StudioStore.get(app, widget)!!.blocks().none { it.binding != null })
            assertTrue(StudioStore.undo(app, widget))
            assertTrue(StudioStore.get(app, widget)!!.blocks().none { it.binding != null })
        } finally {
            StudioStore.delete(app, widget)
            StudioStore.remove(app, fixture.id)
            imported?.let { StudioStore.remove(app, it.id) }
        }
    }
}
