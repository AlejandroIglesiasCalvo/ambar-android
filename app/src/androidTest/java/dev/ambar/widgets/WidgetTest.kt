package dev.ambar.widgets

import android.appwidget.AppWidgetHostView
import android.widget.ListView
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Parcel
import android.view.View
import android.widget.FrameLayout
import android.widget.RemoteViews
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate

@RunWith(AndroidJUnit4::class)
class WidgetTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    @Test fun allFiveFitAndExposeActionsAfterBinderRoundTrip() {
        val specs = listOf(
            Triple(Kind.TODAY,313,166), Triple(Kind.MONTH,371,451), Triple(Kind.CLOCK,211,137),
            Triple(Kind.HOME,211,294),Triple(Kind.WEATHER,313,166),Triple(Kind.MONTH,280,300),
            Triple(Kind.TODAY,240,115),Triple(Kind.HOME,168,190),Triple(Kind.CLOCK,142,90),
            Triple(Kind.WEATHER,376,210),Triple(Kind.WEATHER,313,67),Triple(Kind.MONTH,376,679),
            Triple(Kind.MONTH,466,721)
        )
        instrumentation.runOnMainSync {
            for ((kind, width, height) in specs) {
                val demo = CardData.sample(kind)
                val style = if (width <= 280 && kind == Kind.MONTH) Style(scale=1.15f) else demo.instance.style
                val model = demo.copy(preview=false,instance=Instance(15000+kind.ordinal,kind,style),
                    selected=when (width) {
                        280 -> LocalDate.of(2027,5,1)
                        466 -> LocalDate.of(2027,9,15)
                        else -> demo.selected
                    })
                val rv = WidgetDrawing.render(context, model,width.toFloat(),height.toFloat())
                val parcel = Parcel.obtain()
                val copy = try {
                    rv.writeToParcel(parcel,0)
                    assertTrue("Demasiado grande en Binder",parcel.dataSize() < 850000)
                    parcel.setDataPosition(0)
                    RemoteViews.CREATOR.createFromParcel(parcel)
                } finally { parcel.recycle() }
                val container=AppWidgetHostView(context)
                val widget=copy.apply(context,container)
                container.addView(widget)
                val w = (width*context.resources.displayMetrics.density).toInt()
                val h = (height*context.resources.displayMetrics.density).toInt()
                container.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
                container.layout(0,0,w,h)
                val hits=widget.findViewById<FrameLayout>(R.id.targets)
                val minimum = when (kind) {
                    Kind.CUSTOM -> error("Covered by StudioIntegrationTest")
                    Kind.TODAY -> 12
                    Kind.CLOCK -> 2
                    Kind.MONTH -> 33
                    Kind.HOME -> 7
                    Kind.WEATHER -> 4
                    Kind.LOCK_CLOCK, Kind.LOCK_AGENDA -> error("Covered by LockWidgetTest")
                }
                assertTrue("$kind controles "+hits.childCount, hits.childCount>=minimum)
                for(i in 0 until hits.childCount) {
                    val hit=hits.getChildAt(i)
                    assertTrue("$kind #$i ancho",hit.width>0 && hit.height>0)
                    assertTrue("$kind #$i límites",hit.left>=-1&&hit.top>=-1&&hit.right<=w+1&&hit.bottom<=h+1)
                    assertFalse(hit.contentDescription.isNullOrBlank())
                    assertTrue(hit.hasOnClickListeners())
                }
                if (kind == Kind.MONTH) {
                    val controls = (0 until hits.childCount).map { hits.getChildAt(it) }
                    val today = controls.single { it.contentDescription == "Volver a hoy" }
                    for (other in controls.filter { it !== today && it.top < today.bottom }) {
                        assertTrue("Hoy se solapa con ${other.contentDescription} a ${width}dp",
                            today.right <= other.left + 1 || other.right <= today.left + 1)
                    }
                }
                val result=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888)
                container.draw(Canvas(result))
                assertTrue(result.getPixel(w/2,h/2)!=0)
                if (kind == Kind.WEATHER) {
                    val actions = (0 until hits.childCount).map { hits.getChildAt(it).contentDescription.toString() }
                    assertTrue(actions.contains("Abrir Dot en ChatGPT"))
                    assertTrue(actions.any { it.startsWith("Abrir calendario, Viernes, 18 may.") })
                    assertTrue(actions.any { it.startsWith("Actualizar tiempo local") })
                    if (height >= 166) {
                        assertEquals("El fondo debe quedar visible", 0, result.getPixel(w/2,h*9/10))
                        assertTrue(android.graphics.Color.alpha(result.getPixel(w/2, h/15)) in 170..200)
                    }
                }
                context.openFileOutput("sample-$kind-$width-$height.png",0).use { result.compress(Bitmap.CompressFormat.PNG,100,it) }
            }
        }
    }
    @Test fun shiftConnectsEveryDayOfTheWeekAndCanBeHidden() {
        instrumentation.runOnMainSync {
            val model = CardData.sample(Kind.MONTH).copy(preview = false)
            val host = AppWidgetHostView(context)
            val width = (376 * context.resources.displayMetrics.density).toInt()
            val height = (679 * context.resources.displayMetrics.density).toInt()
            val y = ((115f + (2 + .765f) * 298f / 5) * height / 624).toInt()
            for (details in listOf(true, false)) {
                val data = model.copy(instance = Instance(19579, Kind.MONTH, Style(details = details, titles = false)))
                val widget = WidgetDrawing.render(context, data, 376f, 679f).apply(context, host)
                widget.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
                widget.layout(0, 0, width, height)
                val target = widget.findViewById<FrameLayout>(R.id.targets)
                val labels = (0 until target.childCount).map { target.getChildAt(it).contentDescription.toString() }
                assertEquals(if (details) 7 else 0, labels.count { it.contains("varios días") })
                assertTrue(labels.none { it.contains("Festival") })
                val list = widget.findViewById<ListView>(R.id.day_list)
                assertEquals(4, list.count)
                val label = list.getChildAt(0).findViewById<View>(R.id.appointment).contentDescription.toString()
                assertTrue(label, label.contains("14–20") && label.contains("Ocupado"))
                assertFalse(label.contains("Festival"))
                val image = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                widget.draw(Canvas(image))
                for (column in 0..6) {
                    val x = ((21f + (column + .5f) * 476f / 7f) * width / 518f).toInt()
                    assertEquals("Tramo en el día $column", details,
                        android.graphics.Color.green(image.getPixel(x, y)) > 130)
                }
                image.recycle()
            }
        }
    }

    @Test fun coverUsesJustATappableStatusDotForNetworkState() {
        instrumentation.runOnMainSync {
            val sample = CardData.sample(Kind.WEATHER).copy(preview = false)
            val ok = sample.localWeather
            for ((reading, green) in listOf(ok to true, ok.copy(problem="Sin permiso de ubicación") to false,
                ok.copy(problem="Sin red") to false, ok.copy(updated=0) to false)) {
                for ((width,height) in listOf(376 to 210, 313 to 67)) {
                    val widget = WidgetDrawing.render(context, sample.copy(localWeather=reading),
                        width.toFloat(), height.toFloat()).apply(context, AppWidgetHostView(context))
                    val image = (widget.findViewById<android.widget.ImageView>(R.id.surface)
                        .drawable as android.graphics.drawable.BitmapDrawable).bitmap
                    val oneRow = height == 67
                    val x = ((if (oneRow) 334f else 318f) * image.width / 497).toInt()
                    val y = if (oneRow) (71f * image.height / 104).toInt() else (39f * image.width / 497).toInt()
                    val color = image.getPixel(x,y)
                    assertEquals(green, android.graphics.Color.green(color) > android.graphics.Color.red(color))
                }
            }
        }
    }

    @Test fun dateAndDotStayAvailableWithoutHomeAssistant() {
        instrumentation.runOnMainSync {
            val model = CardData.sample(Kind.WEATHER).copy(preview = false, linked = false)
            listOf(67f, 166f).forEach { h ->
                val host = AppWidgetHostView(context)
                val view = WidgetDrawing.render(context, model, 313f, h).apply(context, host)
                val targets = view.findViewById<FrameLayout>(R.id.targets)
                val labels = (0 until targets.childCount).map { targets.getChildAt(it).contentDescription.toString() }
                assertTrue(labels.any { it.startsWith("Abrir calendario") })
                assertTrue("Abrir Dot en ChatGPT" in labels)
                assertTrue(labels.none { it.contains("Home Assistant") })
                assertTrue(labels.any { it.startsWith("Actualizar tiempo local") })
                assertTrue(labels.any { it.contains(model.localWeather.place) })
            }
        }
    }
    @Test fun preferencesAreIsolatedAndRemoved() {
        try {
            val day=LocalDate.now()
            Store.select(context,45671,day.plusDays(2))
            assertEquals(day,Store.selected(context,45672,day))
            assertEquals(day.plusDays(2),Store.selected(context,45671,day))
            Store.returnToToday(context,45671)
            assertEquals(day,Store.selected(context,45671,day))
            assertEquals(day.plusDays(1),Store.selected(context,45671,day.plusDays(1)))
            Store.select(context,45671,day.minusDays(1))
        } finally { Store.delete(context,45671) }
        assertEquals(LocalDate.now(),Store.selected(context,45671,LocalDate.now()))
    }
}
