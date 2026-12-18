package dev.ambar.widgets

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
            Triple(Kind.TODAY,240,115),Triple(Kind.HOME,168,190),Triple(Kind.CLOCK,142,90)
        )
        instrumentation.runOnMainSync {
            for ((kind, width, height) in specs) {
                val demo = CardData.sample(kind)
                val style = if (width <= 280 && kind == Kind.MONTH) Style(scale=1.15f) else Style()
                val model = demo.copy(preview=false,instance=Instance(15000+kind.ordinal,kind,style),
                    selected=if (width==280) LocalDate.of(2027,5,1) else demo.selected)
                val rv = WidgetDrawing.render(context, model,width.toFloat(),height.toFloat())
                val parcel = Parcel.obtain()
                val copy = try {
                    rv.writeToParcel(parcel,0)
                    assertTrue("Demasiado grande en Binder",parcel.dataSize() < 850000)
                    parcel.setDataPosition(0)
                    RemoteViews.CREATOR.createFromParcel(parcel)
                } finally { parcel.recycle() }
                val container=FrameLayout(context)
                val widget=copy.apply(context,container)
                container.addView(widget)
                val w = (width*context.resources.displayMetrics.density).toInt()
                val h = (height*context.resources.displayMetrics.density).toInt()
                container.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
                container.layout(0,0,w,h)
                val hits=widget.findViewById<FrameLayout>(R.id.targets)
                val minimum = when (kind) {
                    Kind.TODAY -> 12
                    Kind.CLOCK -> 2
                    Kind.MONTH -> 42
                    Kind.HOME -> 7
                    Kind.WEATHER -> 4
                }
                assertTrue("$kind controles "+hits.childCount, hits.childCount>=minimum)
                for(i in 0 until hits.childCount) {
                    val hit=hits.getChildAt(i)
                    assertTrue("$kind #$i ancho",hit.width>0 && hit.height>0)
                    assertTrue("$kind #$i límites",hit.left>=-1&&hit.top>=-1&&hit.right<=w+1&&hit.bottom<=h+1)
                    assertFalse(hit.contentDescription.isNullOrBlank())
                    assertTrue(hit.hasOnClickListeners())
                }
                val result=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888)
                container.draw(Canvas(result))
                assertTrue(result.getPixel(w/2,h/2)!=0)
                context.openFileOutput("sample-$kind-$width.png",0).use { result.compress(Bitmap.CompressFormat.PNG,100,it) }
            }
        }
    }
    @Test fun preferencesAreIsolatedAndRemoved() {
        try {
            val day=LocalDate.now()
            Store.select(context,45671,day.plusDays(2))
            assertEquals(day,Store.selected(context,45672,day))
            assertEquals(day.plusDays(2),Store.selected(context,45671,day))
        } finally { Store.delete(context,45671) }
        assertEquals(LocalDate.now(),Store.selected(context,45671,LocalDate.now()))
    }
}
