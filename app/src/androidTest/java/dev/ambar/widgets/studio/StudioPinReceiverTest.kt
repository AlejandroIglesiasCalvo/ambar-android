package dev.ambar.widgets.studio

import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class StudioPinReceiverTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val prefs = instrumentation.targetContext.getSharedPreferences("test_pinning", Context.MODE_PRIVATE)
    private val app = object : ContextWrapper(instrumentation.targetContext) {
        override fun getSharedPreferences(name: String?, mode: Int): SharedPreferences = prefs
    }

    @After fun reset() { prefs.edit().clear().apply() }

    private fun ticket(age: Long = 0L) {
        prefs.edit().putString("request", "one-shot").putLong("time", System.currentTimeMillis() - age)
            .putString("design", "example").putLong("revision", 14)
            .putStringSet("before", setOf("4", "5")).apply()
    }

    private fun callback(widget: Int, nonce: String = "one-shot"): Intent =
        Intent(app.packageName + ".studio.PINNED")
            .setData(Uri.Builder().scheme("ambar-pin").authority(app.packageName).appendPath(nonce).build())
            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widget)
            .putExtra("design", "this extra is not trusted")

    @Test fun onlyFreshRequestCanBindANewWidgetOnce() {
        ticket()
        assertNull(StudioPin.consume(app, callback(8, "wrong-ticket")))
        val result = StudioPin.consume(app, callback(8))
        assertEquals(StudioPin.Ticket(8, "example", 14), result)
        assertNull(StudioPin.consume(app, callback(9)))
    }

    @Test fun refusesExistingWidgetInvalidIdAndExpiredRequest() {
        ticket()
        assertNull(StudioPin.consume(app, callback(4)))
        ticket()
        assertNull(StudioPin.consume(app, callback(AppWidgetManager.INVALID_APPWIDGET_ID)))
        ticket(16 * 60_000L)
        assertNull(StudioPin.consume(app, callback(8)))
    }
}
