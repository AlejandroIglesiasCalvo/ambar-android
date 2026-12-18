package dev.ambar.widgets

import android.content.Intent
import android.appwidget.AppWidgetHostView
import android.widget.ListView
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.widget.FrameLayout
import android.widget.TextClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.ambar.widgets.agenda.Appointment
import java.time.ZoneId
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class InnerLayoutTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext

    /** Attach a real TextClock, then draw the three panels in the launcher's inner proportions. */
    @Test fun clockAndTouchTargetsWorkOnTheInnerScreen() {
        assumeTrue(android.os.Build.PRODUCT.contains("sdk"))
        val activity = instrumentation.startActivitySync(
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
        try {
            instrumentation.waitForIdleSync()
            for ((kind, width, height) in listOf(
                Triple(Kind.CLOCK,211,137), Triple(Kind.HOME,466,721), Triple(Kind.MONTH,466,721)
            )) {
                val demo = CardData.sample(kind)
                val style = kind.defaultStyle(width,height)
                val item = Instance(21000 + kind.ordinal, kind, style)
                val sample = demo.copy(instance = item, preview = false)
                val model = if (kind == Kind.MONTH) addWorkweek(sample) else sample
                val remote = WidgetDrawing.render(context, model, width.toFloat(), height.toFloat())
                instrumentation.runOnMainSync {
                    val host = AppWidgetHostView(activity)
                    activity.setContentView(host)
                    val view = remote.apply(activity, host)
                    host.addView(view)
                    val w = (width * context.resources.displayMetrics.density).toInt()
                    val h = (height * context.resources.displayMetrics.density).toInt()
                    host.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
                    host.layout(0,0,w,h)
                    val targets = view.findViewById<FrameLayout>(R.id.targets)
                    val labels = (0 until targets.childCount).map { targets.getChildAt(it).contentDescription.toString() }
                    when (kind) {
                        Kind.CLOCK -> {
                            assertTrue(view.findViewById<TextClock>(R.id.hour).text.contains(":"))
                            assertTrue("Abrir Dot en ChatGPT" in labels && "Abrir reloj" in labels)
                            assertTrue(labels.any { it.startsWith("Abrir calendario, ") })
                            for (i in 0 until targets.childCount) {
                                val hit = targets.getChildAt(i)
                                assertTrue(hit.hasOnClickListeners())
                                for (j in 0 until i) {
                                    val other = targets.getChildAt(j)
                                    assertTrue(hit.left >= other.right || hit.right <= other.left ||
                                        hit.top >= other.bottom || hit.bottom <= other.top)
                                }
                            }
                        }
                        Kind.MONTH -> {
                            assertEquals(5, labels.count { it.contains("guardias consecutivas") })
                            assertTrue("Abrir Dot en ChatGPT" in labels)
                            val list = view.findViewById<ListView>(R.id.day_list)
                            assertEquals(4, list.count)
                            assertTrue(list.getChildAt(0).findViewById<View>(R.id.appointment)
                                .contentDescription.contains("Guardia de equipo"))
                        }
                        Kind.HOME -> assertTrue("Actualizar datos de Casa" in labels)
                        else -> fail()
                    }
                    val result = Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888)
                    host.draw(Canvas(result))
                    context.openFileOutput("inner-$kind.png",0).use { result.compress(Bitmap.CompressFormat.PNG,100,it) }
                    result.recycle()
                }
            }
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
        }
    }

    private fun addWorkweek(data: CardData): CardData {
        val events = data.events.mapValues { (_, rows) -> rows.filter { it.id != -100L } }.toMutableMap()
        for (day in 14..18) {
            val date = data.today.withDayOfMonth(day)
            val start = date.atTime(10,0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
            val event = Appointment(day.toLong(), start, start + 8 * 3600000, false,
                "Guardia de equipo", 0xffbeabed.toInt(), 1L)
            events[date] = listOf(event) + events[date].orEmpty()
        }
        return data.copy(events = events)
    }
}
