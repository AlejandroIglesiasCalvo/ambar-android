package dev.ambar.widgets

import android.appwidget.AppWidgetHostView
import android.view.View
import android.widget.FrameLayout
import android.widget.ListView
import android.widget.TextView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DayListTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    @Test fun scrollPastThreeInTheRealAdapterAndKeepTheGridFixed() {
        instrumentation.runOnMainSync {
            val sample = CardData.sample(Kind.MONTH)
            val date = sample.today
            val base = sample.events.getValue(date).last()
            val events = (1..24).map { base.copy(id=it.toLong(), title="Cita $it") }
            for ((width,height) in listOf(376 to 679, 466 to 721)) {
                val host = AppWidgetHostView(context)
                val data = sample.copy(instance=Instance(16224,Kind.MONTH), preview=false,
                    events=mapOf(date to events))
                val root = WidgetDrawing.render(context, data, width.toFloat(), height.toFloat()).apply(context, host)
                host.addView(root)
                val w=(width*context.resources.displayMetrics.density).toInt()
                val h=(height*context.resources.displayMetrics.density).toInt()
                fun layout() {
                    host.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
                    host.layout(0,0,w,h)
                }
                layout()
                val list = root.findViewById<ListView>(R.id.day_list)
                val grid = root.findViewById<FrameLayout>(R.id.targets)
                val bottom = (0 until grid.childCount).maxOf { grid.getChildAt(it).bottom }
                val prev = grid.getChildAt(0).top
                assertTrue("Los botones no cubren la lista",bottom <= list.top)
                assertEquals(24, list.count)
                assertTrue(list.canScrollVertically(1))
                assertEquals("Cita 1",list.getChildAt(0).findViewById<TextView>(R.id.event_title).text.toString())
                list.scrollListBy(h*10)
                layout()
                assertTrue(list.firstVisiblePosition > 0)
                assertTrue(list.canScrollVertically(-1))
                list.setSelection(23)
                layout()
                assertEquals(23, list.lastVisiblePosition)
                val last=list.getChildAt(23 - list.firstVisiblePosition)
                assertEquals("Cita 24",last.findViewById<TextView>(R.id.event_title).text.toString())
                assertEquals(prev,grid.getChildAt(0).top)
                val empty = data.copy(selected=date.plusDays(1))
                WidgetDrawing.render(context, empty, width.toFloat(), height.toFloat()).reapply(context,root)
                layout()
                assertEquals(View.GONE,list.visibility)
                assertEquals(0,list.count)
            }
        }
    }
}
