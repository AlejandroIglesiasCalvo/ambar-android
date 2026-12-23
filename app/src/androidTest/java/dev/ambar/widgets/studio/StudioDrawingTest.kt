package dev.ambar.widgets.studio

import android.appwidget.AppWidgetHostView
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.RectF
import android.os.Parcel
import android.view.View
import android.widget.FrameLayout
import android.widget.ListView
import android.widget.RemoteViews
import android.widget.TextClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.ambar.widgets.CardData
import dev.ambar.widgets.Instance
import dev.ambar.widgets.Kind
import dev.ambar.widgets.R
import dev.ambar.widgets.Style
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.roundToInt

@RunWith(AndroidJUnit4::class)
class StudioDrawingTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val c = instrumentation.targetContext
    private val density = c.resources.displayMetrics.density

    private fun render(design: Design, model: CardData, width: Float, height: Float): View {
        val original = StudioDrawing.render(c, design, model, width, height)
        val parcel = Parcel.obtain()
        val copy = try {
            original.writeToParcel(parcel, 0)
            assertTrue(parcel.dataSize() < 850000)
            parcel.setDataPosition(0)
            RemoteViews.CREATOR.createFromParcel(parcel)
        } finally {
            parcel.recycle()
        }
        val host = AppWidgetHostView(c)
        val view = copy.apply(c, host)
        host.addView(view)
        val w = (width * density).roundToInt()
        val h = (height * density).roundToInt()
        host.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
        host.layout(0, 0, w, h)
        return view
    }

    private fun targets(root: View): List<View> {
        val frame = root.findViewById<FrameLayout>(R.id.targets)
        val targets = List(frame.childCount) { frame.getChildAt(it) }
        val list = root.findViewById<ListView>(R.id.day_list)
        val children = if (list.visibility == View.VISIBLE) targets + list else targets
        for ((i, child) in children.withIndex()) {
            assertTrue(child.width > 0 && child.height > 0)
            assertTrue(child.left >= 0 && child.top >= 0)
            assertTrue(child.right <= root.width + 1 && child.bottom <= root.height + 1)
            for (other in children.take(i)) {
                assertTrue("Dos controles se solapan", child.right <= other.left + 1 ||
                    child.left >= other.right - 1 || child.top >= other.bottom - 1 ||
                    child.bottom <= other.top + 1)
            }
        }
        return targets
    }

    @Test fun everyPartSurvivesParcelAndPreviewsCannotLaunchActions() {
        instrumentation.runOnMainSync {
            val sample = CardData.sample(Kind.CUSTOM)
            for (parts in Part.entries.chunked(6)) {
                val design = Design("Prueba", Layout(parts.map { Block(it) }, scale = 1.15f))
                for (width in listOf(313f, 470f)) {
                    val root = render(design, sample, width, 326f)
                    val children = targets(root)
                    assertEquals(parts.size, children.size)
                    assertFalse(children.any { it.hasOnClickListeners() })
                    if (Part.CLOCK in parts) assertTrue(children.any { it is TextClock })
                }
            }
        }
    }

    @Test fun monthNavigationAndScrollableDayRespectPrivacyAndNearbyButtons() {
        instrumentation.runOnMainSync {
            val sample = CardData.sample(Kind.MONTH)
            val date = sample.selected
            val events = sample.dayAppointments()
            val hidden = events.first().copy(id = -345, title = "Privado", dotOnly = true)
            val data = sample.copy(preview = false, events = sample.events + (date to (events + hidden)))
            val blocks = listOf(Block(Part.MONTH, span = 2, weight = 3),
                Block(Part.AGENDA, weight = 2, count = 2), Block(Part.DOT))
            val design = Design("Prueba", Layout(blocks))
            for (kind in listOf(Kind.MONTH, Kind.CUSTOM)) {
                val model = data.copy(instance = Instance(34520 + kind.ordinal, kind, Style(titles = false)))
                val root = render(design, model, 470f, 412f)
                val list = root.findViewById<ListView>(R.id.day_list)
                assertEquals(View.VISIBLE, list.visibility)
                assertEquals(events.size, list.count)
                assertTrue(list.canScrollVertically(1))
                val first = list.getChildAt(0).findViewById<View>(R.id.appointment)
                assertTrue(first.contentDescription.toString().contains("Ocupado"))
                val children = targets(root)
                assertTrue(children.count { it.hasOnClickListeners() } >= 38)
                val descriptions = children.map { it.contentDescription.toString() }
                assertTrue("Mes anterior" in descriptions && "Mes siguiente" in descriptions)
                assertTrue(children.single { it.contentDescription == "Volver a hoy" }.hasOnClickListeners())
                assertTrue("Abrir Dot en ChatGPT" in descriptions)
                assertTrue(descriptions.none { it.contains("Guardia") || it.contains("Privado") })

                val revoked = StudioDrawing.render(c, design, model.copy(granted = false), 470f, 412f)
                revoked.reapply(c, root)
                assertEquals(View.GONE, list.visibility)
                assertEquals(0, list.count)
            }
        }
    }

    @Test fun unboundOrUnreadableButtonsNeverBecomeActive() {
        instrumentation.runOnMainSync {
            val sample = CardData.sample(Kind.CUSTOM)
            val data = sample.copy(preview = false, instance = Instance(34542, Kind.CUSTOM))
            val binding = Binding("light.example", "Luz", "light.turn_on", account = "example")
            val spoof = Block(Part.ACTION, text = "Apagar")
            val design = Design("Prueba", Layout(listOf(spoof, spoof.copy(key = "two", binding = binding))))
            val preview = targets(render(design, sample, 360f, 60f))
            assertEquals("Vincular en Ámbar", preview.first().contentDescription.toString())
            assertEquals("Encender · Luz", preview.last().contentDescription.toString())
            assertFalse(preview.any { it.hasOnClickListeners() })
            val live = targets(render(design, data, 360f, 41f))
            assertFalse(live.any { it.hasOnClickListeners() })
            val disconnected = targets(render(design, data.copy(linked = false), 360f, 60f))
            assertTrue(disconnected.all { it.contentDescription == "Vincular en Ámbar" })
            assertFalse(disconnected.any { it.hasOnClickListeners() })
        }
    }

    @Test fun hiddenAccessoriesLeaveNoPanelsOrHitTargets() {
        instrumentation.runOnMainSync {
            val sample = CardData.sample(Kind.LOCK_AGENDA)
            val data = sample.copy(instance = sample.instance.copy(style = Style(details = false)))
            val design = Design("Prueba", Layout(listOf(Block(Part.ACCESSORIES))))
            val root = render(design, data, 263f, 80f)
            assertTrue(targets(root).isEmpty())
            val image = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
            root.draw(Canvas(image))
            assertEquals(0, Color.alpha(image.getPixel(root.width / 2, root.height / 2)))
        }
    }

    @Test fun missingHistoryIsAnActualGap() {
        val image = Bitmap.createBitmap(100, 50, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(image)
        val area = RectF(2f, 2f, 98f, 48f)
        assertFalse(StudioCharts.series(canvas, area, listOf(null, Float.NaN), Color.YELLOW))
        assertTrue(StudioCharts.series(canvas, area, listOf(1f, 2f, null, 2f, 3f), Color.YELLOW))
        assertTrue((0 until image.height).all { image.getPixel(50, it) == 0 })
        assertTrue((0 until image.height).any { image.getPixel(12, it) != 0 })
    }
}
