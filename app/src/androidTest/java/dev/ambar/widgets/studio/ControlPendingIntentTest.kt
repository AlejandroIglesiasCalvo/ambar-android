package dev.ambar.widgets.studio

import android.app.PendingIntent
import android.content.ComponentName
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Never send an intent, fetch an actual linked account, or contact a controller. */
@RunWith(AndroidJUnit4::class)
class ControlPendingIntentTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun actionsArePrivateImmutableAndSpecificToBindingWidgetAndRevision() {
        val component = ComponentName(context, ControlActivity::class.java)
        @Suppress("DEPRECATION")
        val activity = context.packageManager.getActivityInfo(component, 0)
        assertFalse(activity.exported)
        val binding = Binding("light.example", "Prueba", "light.turn_on", true, "local-test")
        val action = Block(Part.ACTION, binding = binding)
        val design = Design("Casa", Layout(listOf(action)), revision = 2L)
        val id = Int.MAX_VALUE - 1
        val handles = mutableListOf<PendingIntent>()
        fun handle(target: Int, model: Design, slot: Block): PendingIntent {
            val result = requireNotNull(ControlActivity.pending(context, target, model, slot))
            handles.add(result)
            assertTrue(result.isImmutable)
            assertTrue(result.isActivity)
            return result
        }
        try {
            val original = handle(id, design, action)
            assertEquals(original, handle(id, design, action))
            assertNotEquals(original, handle(id + 1, design, action))
            assertNotEquals(original, handle(id, design.copy(revision = 3), action))
            val replacement = action.copy(binding = binding.copy(service = "light.turn_off"))
            assertNotEquals(original, handle(id, design.copy(base = Layout(listOf(replacement))), replacement))
            assertNull(ControlActivity.pending(context, id, design, action.copy(binding = null)))
            assertNull(ControlActivity.pending(context, -1, design, action))
        } finally {
            handles.distinct().forEach { it.cancel() }
        }
    }
}
