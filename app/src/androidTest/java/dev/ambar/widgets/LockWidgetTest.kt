package dev.ambar.widgets

import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetHostView
import dev.ambar.widgets.accessories.Accessories
import dev.ambar.widgets.accessories.LiveBatteries
import dev.ambar.widgets.accessories.AccessoryBluetoothReceiver
import kotlinx.coroutines.runBlocking
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Build
import android.os.Bundle
import android.os.Parcel
import android.util.SizeF
import android.view.View
import android.view.ViewGroup
import android.widget.ListView
import android.widget.RemoteViews
import android.widget.TextClock
import android.widget.TextView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.ambar.widgets.accessories.AccessoryLevel
import dev.ambar.widgets.agenda.Appointment
import dev.ambar.widgets.weather.LocalWeather
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset

@RunWith(AndroidJUnit4::class)
class LockWidgetTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val c = instrumentation.targetContext
    private val args = InstrumentationRegistry.getArguments()
    private val date = LocalDate.of(2026,12,18)
    private fun time(h:Int,m:Int=0) = date.atTime(h,m).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    private val now = time(14,25)
    private val start = date.withDayOfMonth(14).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
    private val stamp = "14:25"
    private val events = listOf(
        Appointment(501,start,start+7*86400000L,true,"Actividad de varios días",0xff8ad0b7.toInt()),
        Appointment(502,time(13),time(14),false,"Evento finalizado",0),
        Appointment(503,time(17,30),time(19),false,"Evento B",0,place="Lugar de prueba"),
        Appointment(504,time(20,15),time(22),false,"Evento C",0xffb5c8ef.toInt())
    )
    private val levels = listOf(AccessoryLevel("Dispositivo A",82), AccessoryLevel("Dispositivo B",64))
    private fun sample(kind:Kind, style:Style=kind.defaultStyle(), rows:List<Appointment> = events) =
        CardData(Instance(9001,kind,style),date,date,mapOf(date to rows),granted=true,localWeather =
            LocalWeather("Previsión",12.0,"Nubes y claros",70,
                "Mañana · Sol",now,""))

    private fun host(data:CardData,w:Int,h:Int, devices:List<AccessoryLevel> = emptyList(),
                     page:Int=0, capture:String?=null, verify:(View)->Unit) {
        val rv=LockViews.render(c,data,w.toFloat(),h.toFloat(),now,devices=devices,page=page)
        instrumentation.runOnMainSync {
            val p=Parcel.obtain()
            val copy = try {
                rv.writeToParcel(p,0)
                assertTrue(p.dataSize()<850000)
                p.setDataPosition(0)
                RemoteViews.CREATOR.createFromParcel(p)
            } finally { p.recycle() }
            val host = AppWidgetHostView(c)
            val root=copy.apply(c,host)
            host.addView(root)
            if (data.instance.kind==Kind.LOCK_CLOCK) {
                val clock=root.findViewById<TextClock>(R.id.lock_time)
                assertEquals("HH:mm",clock.format24Hour.toString())
                // Freeze the emulator's presentation only. The production XML always follows Android time.
                if (capture!=null) {
                    clock.format24Hour="'$stamp'"
                    clock.format12Hour="'$stamp'"
                }
            }
            val width=(w*c.resources.displayMetrics.density).toInt()
            val height=(h*c.resources.displayMetrics.density).toInt()
            host.measure(View.MeasureSpec.makeMeasureSpec(width,View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height,View.MeasureSpec.EXACTLY))
            host.layout(0,0,width,height)
            verify(root)
            if (capture!=null && args.getString("lockSamples")=="true" && Build.PRODUCT.contains("sdk")) {
                val img=Bitmap.createBitmap(width,height,Bitmap.Config.ARGB_8888)
                host.draw(Canvas(img))
                c.openFileOutput("lock-$capture.png",0).use { img.compress(Bitmap.CompressFormat.PNG,100,it) }
                img.recycle()
            }
        }
    }

    @Test fun upperPieceAdaptsToBothWallpapersAndScreens() {
        for ((w,h) in listOf(328 to 118,576 to 116)) for (dark in listOf(false,true)) {
            val kind=Kind.LOCK_CLOCK
            val data=sample(kind,kind.defaultStyle().copy(darkInk=dark))
            host(data,w,h,capture="clock-$w-$dark") { root ->
                val clock=root.findViewById<TextClock>(R.id.lock_time)
                assertTrue(clock.width>0 && clock.height>0)
                assertEquals(0,clock.layout.getEllipsisCount(0))
                assertEquals("12°",root.findViewById<TextView>(R.id.lock_temp).text.toString())
                assertEquals(View.VISIBLE,root.findViewById<TextView>(if (w<460) R.id.lock_date else R.id.lock_date_wide).visibility)
                assertTrue(root.findViewById<View>(R.id.lock_weather).hasOnClickListeners())
            }
        }
        for ((w,h) in listOf(210 to 74, 286 to 116, 328 to 118, 576 to 116)) {
            val styled=sample(Kind.LOCK_CLOCK,Style(scale=1.15f,opacity=70))
            host(styled,w,h) {
                val clock=it.findViewById<TextClock>(R.id.lock_time)
                val width=clock.paint.measureText("08:58")
                assertTrue("clock at $w: $width > ${clock.width}", width <= clock.width + 2f)
                assertTrue(clock.height>0)
                val town=it.findViewById<TextView>(R.id.lock_place)
                assertTrue(town.height>0 && town.width>0)
                assertEquals(0,town.layout.getEllipsisCount(0))
            }
        }
        val fallback=sample(Kind.LOCK_CLOCK,Style(showClock=false))
        host(fallback.copy(localWeather=LocalWeather(problem="Sin previsión reciente")),284,96) {
            assertEquals(View.GONE,it.findViewById<View>(R.id.lock_time_group).visibility)
            assertEquals("Sin previsión",it.findViewById<TextView>(R.id.lock_place).text.toString())
        }
    }

    @Test fun agendaOmitsFinishedEventsAndLeavesNoEmptyBatterySlot() {
        for ((w,h) in listOf(328 to 208,576 to 228)) for (n in 0..2) {
            host(sample(Kind.LOCK_AGENDA),w,h,levels.take(n),capture="agenda-$w-$n") { view ->
                val panel=view.findViewById<View>(R.id.lock_panel)
                val group=view.findViewById<ViewGroup>(R.id.lock_static)
                assertEquals(3,group.childCount)
                val titles=(0 until group.childCount).map { group.getChildAt(it).contentDescription.toString() }
                assertTrue(titles.first().contains("14–20 dic"))
                assertTrue(titles[1].contains("17:30–19:00") && titles[1].contains("Lugar de prueba"))
                assertFalse(titles.any { it.contains("Evento finalizado") })
                assertTrue(group.getChildAt(2).bottom <= group.height + 2)
                assertTrue(panel.bottom <= view.height)
                val strip = view.findViewById<ViewGroup>(R.id.lock_accessories)
                assertEquals(if (n==0) View.GONE else View.VISIBLE,strip.visibility)
                if (n>0) {
                    assertEquals(if (n==1) View.GONE else View.VISIBLE,
                        strip.findViewById<View>(R.id.lock_battery2).visibility)
                    assertTrue(strip.findViewById<TextView>(R.id.lock_battery_text).text.contains("82 %"))
                }
            }
        }
    }

    @Test fun hiddenTitlesEmptyAndPermissionDenied() {
        val base=sample(Kind.LOCK_AGENDA,Style(titles=false))
        host(base,328,208, listOf(AccessoryLevel("Desconectado",-1))) {
            val group=it.findViewById<ViewGroup>(R.id.lock_static)
            val label=group.getChildAt(1).contentDescription.toString()
            assertTrue(label.contains("Ocupado") && !label.contains("Lugar de prueba") && !label.contains("Evento B"))
            assertEquals(View.GONE,it.findViewById<View>(R.id.lock_accessories).visibility)
        }
        for (ok in listOf(true,false)) host(base.copy(granted=ok,events=if (ok) emptyMap() else base.events),328,208,
            capture=if (ok) "empty-328" else null) {
            assertEquals(0,it.findViewById<ViewGroup>(R.id.lock_static).childCount)
            val text=it.findViewById<TextView>(R.id.lock_empty)
            assertEquals(if (ok) "Sin más citas hoy" else "Permite leer el calendario",text.text.toString())
            assertTrue(it.findViewById<View>(R.id.lock_panel).height < it.height*.7)
        }
    }

    @Test fun privacyAndEmptyDaysReflowAtBothWidths() {
        for ((w,h) in listOf(328 to 208,576 to 228)) for(n in 0..2) {
            val kind=Kind.LOCK_AGENDA
            val base=sample(kind,kind.defaultStyle().copy(titles=false))
            host(base,w,h,levels.take(n),capture="titles-hidden-$w-$n") {
                assertFalse(it.findViewById<View>(R.id.lock_row).contentDescription.contains("Actividad de varios días"))
                assertEquals("Ocupado",it.findViewById<TextView>(R.id.lock_row_title).text)
            }
            host(base.copy(events=emptyMap()),w,h,levels.take(n),capture="free-$w-$n") {
                assertEquals("Sin más citas hoy",it.findViewById<TextView>(R.id.lock_empty).text)
                assertTrue(it.findViewById<View>(R.id.lock_panel).height < h*c.resources.displayMetrics.density*.7)
            }
        }
    }

    @Test fun overflowCanBeScrolledOrPaged() {
        val many=(0..7).map { Appointment(600L+it,time(15+it),time(16+it),false,"Evento $it",0) }
        val data=sample(Kind.LOCK_AGENDA,rows=many)
        host(data,328,208) {
            val list=it.findViewById<ListView>(R.id.lock_list)
            assertEquals(View.VISIBLE,list.visibility)
            assertEquals(many.size,list.adapter.count)
            assertTrue(list.canScrollVertically(1))
            list.setSelection(6)
        }
        val manual=data.copy(instance=data.instance.copy(style=Style(pageButtons=true)))
        host(manual,328,208,page=Int.MAX_VALUE) {
            assertTrue(it.findViewById<View>(R.id.lock_next).hasOnClickListeners())
            assertTrue(it.findViewById<View>(R.id.lock_prev).hasOnClickListeners())
            val group=it.findViewById<ViewGroup>(R.id.lock_static)
            assertFalse(group.getChildAt(0).contentDescription.contains("Evento 0"))
            assertTrue(group.getChildAt(group.childCount-1).contentDescription.contains("Evento 7"))
        }
    }

    @Test fun liveAccessoriesChangeOnBothSurfacesWithoutAnEmptySlot() {
        val readings = LiveBatteries<String>()
        val data = sample(Kind.LOCK_AGENDA)
        fun checkRow(connected: Set<String>, vararg values: Int) {
            val current = readings.visible(readings.devices(), connected, 100)
            for ((width, height) in listOf(330 to 208, 506 to 216)) {
                host(data, width, height, current) { view ->
                    val row = view.findViewById<ViewGroup>(R.id.lock_accessories)
                    assertEquals(if (values.isEmpty()) View.GONE else View.VISIBLE, row.visibility)
                    if (values.isEmpty()) {
                        assertEquals(0, row.childCount)
                    } else {
                        assertTrue(row.findViewById<TextView>(R.id.lock_battery_text).text.contains(values.first().toString() + " %"))
                        val second = row.findViewById<TextView>(R.id.lock_battery_text2)
                        assertEquals(if (values.size == 2) View.VISIBLE else View.GONE, second.visibility)
                        if (values.size == 2) assertTrue(second.text.contains(values.last().toString() + " %"))
                    }
                }
            }
        }
        checkRow(emptySet())
        readings.report("a", levels[0], 10)
        checkRow(setOf("a"), 82)
        readings.report("b", levels[1], 20)
        checkRow(setOf("a", "b"), 82, 64)
        checkRow(setOf("b"), 64)
        readings.report("b", levels[1].copy(percent = 61), 30)
        checkRow(setOf("b"), 61)
        checkRow(emptySet())
    }

    @Test fun bothPiecesBindAndUseOnlyTheAndroidPermission() {
        org.junit.Assume.assumeTrue(args.getString("lockBind") == "true" && Build.PRODUCT.contains("sdk"))
        val host=AppWidgetHost(c, 7762)
        val mgr=AppWidgetManager.getInstance(c)
        val ids=mutableListOf<Int>()
        try {
            for (kind in listOf(Kind.LOCK_CLOCK,Kind.LOCK_AGENDA)) {
                val id=host.allocateAppWidgetId()
                ids.add(id)
                val high=kind==Kind.LOCK_AGENDA
                val dims=arrayListOf(SizeF(328f,if(high) 208f else 118f),SizeF(576f,if(high) 228f else 116f))
                val opts=Bundle().apply {
                    putInt(AppWidgetManager.OPTION_APPWIDGET_HOST_CATEGORY,AppWidgetProviderInfo.WIDGET_CATEGORY_KEYGUARD)
                    putParcelableArrayList(AppWidgetManager.OPTION_APPWIDGET_SIZES,dims)
                }
                check(mgr.bindAppWidgetIdIfAllowed(id,c.component(kind),opts))
                val found=Store.widgets(c).single { it.id==id }
                assertEquals(kind.defaultStyle(),found.style)
                assertEquals(dims,LockTasks.sizes(kind,mgr.getAppWidgetOptions(id)))
                Store.save(c,found.copy(style=found.style.copy(darkInk=!high,pageButtons=high,opacity=if(high) 68 else 0)))
            }
            val items=Store.widgets(c).filter { it.id in ids }
            assertEquals(2,items.size)
            assertTrue(items.single { it.kind==Kind.LOCK_CLOCK }.style.darkInk)
            assertTrue(items.single { it.kind==Kind.LOCK_AGENDA }.style.pageButtons)
            assertEquals(0,items.single { it.kind==Kind.LOCK_CLOCK }.style.opacity)
            assertEquals(68,items.single { it.kind==Kind.LOCK_AGENDA }.style.opacity)
            val allowed = args.getString("lockAuto") == "true"
            assertEquals(allowed, Accessories.enabled(c))
            assertEquals(allowed, LockTasks.needsAccessories(c,items))
            val receiver = android.content.ComponentName(c, AccessoryBluetoothReceiver::class.java)
            val pm = c.packageManager
            LockTasks.sync(c,items)
            assertEquals(allowed, pm.getComponentEnabledSetting(receiver) ==
                android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_ENABLED)
            runBlocking { LockTasks.pollAccessories(c) }
            assertTrue(Accessories.snapshot(c).isEmpty())
            runBlocking { LockTasks.redraw(c,items) }
            if (allowed) {
                val hidden = items.map { it.copy(style = it.style.copy(details = false)) }
                assertFalse(LockTasks.needsAccessories(c,hidden))
                LockTasks.sync(c,hidden)
                assertEquals(android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DEFAULT,
                    pm.getComponentEnabledSetting(receiver))
            }
        } finally {
            ids.forEach { host.deleteAppWidgetId(it); Store.delete(c,it) }
            host.deleteHost()
            Tasks.sync(c)
        }
    }

    @Test fun lockHostHasIndependentProvidersAndFallbackDimensions() {
        val mgr=AppWidgetManager.getInstance(c)
        for (kind in listOf(Kind.LOCK_CLOCK,Kind.LOCK_AGENDA)) {
            val provider=mgr.installedProviders.first { it.provider==c.component(kind) }
            assertTrue(provider.widgetCategory and AppWidgetProviderInfo.WIDGET_CATEGORY_KEYGUARD!=0)
            assertTrue(provider.widgetCategory and AppWidgetProviderInfo.WIDGET_CATEGORY_HOME_SCREEN!=0)
            val dims=arrayListOf(SizeF(328f,114f),SizeF(576f,128f))
            val options=Bundle().apply { putParcelableArrayList(AppWidgetManager.OPTION_APPWIDGET_SIZES,dims) }
            assertEquals(dims,LockTasks.sizes(kind,options))
            assertEquals(328f,LockTasks.sizes(kind,Bundle()).single().width,0f)
        }
    }
}
