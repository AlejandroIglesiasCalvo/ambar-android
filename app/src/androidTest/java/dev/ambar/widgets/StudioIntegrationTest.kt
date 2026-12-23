package dev.ambar.widgets

import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetHostView
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo.WIDGET_CATEGORY_HOME_SCREEN
import android.appwidget.AppWidgetProviderInfo.WIDGET_CATEGORY_KEYGUARD
import android.content.ComponentName
import android.graphics.drawable.BitmapDrawable
import android.os.Build
import android.os.Bundle
import android.os.Parcel
import android.os.StrictMode
import android.os.SystemClock
import android.util.SizeF
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.RemoteViews
import android.widget.TextClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.ambar.widgets.home.HomeClient
import dev.ambar.widgets.studio.Block
import dev.ambar.widgets.studio.Design
import dev.ambar.widgets.studio.Layout
import dev.ambar.widgets.studio.Part
import dev.ambar.widgets.studio.StudioDrawing
import dev.ambar.widgets.studio.StudioRuntime
import dev.ambar.widgets.studio.StudioStore
import dev.ambar.widgets.weather.LocalWeather
import dev.ambar.widgets.weather.WeatherRuntime
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.roundToInt

@RunWith(AndroidJUnit4::class)
class StudioIntegrationTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val c = instrumentation.targetContext
    private val cover = SizeF(328f, 160f)
    private val inner = SizeF(576f, 180f)

    private fun template(name: String, weather: Boolean = false): Design {
        fun variant(label: String, columns: Int) = Layout(listOf(
            Block(Part.TEXT, text = "$name $label"), Block(Part.CLOCK),
            Block(if (weather) Part.WEATHER else Part.SETTINGS), Block(Part.REFRESH)
        ), columns = columns)
        return Design(name, variant("base", 2), variant("exterior", 1), variant("interior", 2))
    }

    private fun options(category: Int, vararg sizes: SizeF) = Bundle().apply {
        putInt(AppWidgetManager.OPTION_APPWIDGET_HOST_CATEGORY, category)
        putParcelableArrayList(AppWidgetManager.OPTION_APPWIDGET_SIZES, ArrayList(sizes.toList()))
        putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, sizes.minOf { it.width.toInt() })
        putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, sizes.maxOf { it.width.toInt() })
        putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, sizes.minOf { it.height.toInt() })
        putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, sizes.maxOf { it.height.toInt() })
    }

    private fun parcel(view: RemoteViews): RemoteViews {
        val p = Parcel.obtain()
        return try {
            view.writeToParcel(p, 0)
            assertTrue("RemoteViews demasiado grande para Binder", p.dataSize() < 850_000)
            p.setDataPosition(0)
            RemoteViews.CREATOR.createFromParcel(p)
        } finally { p.recycle() }
    }

    private fun View.measureAt(size: SizeF) {
        val density = c.resources.displayMetrics.density
        val w = (size.width * density).roundToInt()
        val h = (size.height * density).roundToInt()
        measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
        layout(0, 0, w, h)
    }

    private fun View.blocks(): List<View> {
        val targets = findViewById<FrameLayout>(R.id.targets) ?: return emptyList()
        return List(targets.childCount) { targets.getChildAt(it) }
    }

    @Test fun adaptiveRemoteViewsSurviveParcelAndRenderWithoutNetwork() {
        val day = LocalDate.of(2031, 2, 8)
        val data = CardData(Instance(0, Kind.CUSTOM), day, day,
            localWeather = LocalWeather(problem = "Sin conexión"))
        val design = template("Prueba", weather = true)
        val network = AtomicBoolean()
        val old = StrictMode.getThreadPolicy()
        try {
            StrictMode.setThreadPolicy(StrictMode.ThreadPolicy.Builder(old).detectNetwork()
                .penaltyListener({ it.run() }) { network.set(true) }.build())
            val sizes = options(WIDGET_CATEGORY_HOME_SCREEN, inner, cover)
            // Parcel both variants together, as one update on a foldable launcher.
            parcel(StudioRuntime.views(c, data.instance, sizes, design, data))
            for ((size, expected) in listOf(
                cover to "exterior", SizeF(379f, 167f) to "exterior",
                SizeF(380f, 167f) to "interior", inner to "interior",
                SizeF(466f, 721f) to "base"
            )) {
                val d = if (expected == "base") design.copy(wide = null) else design
                val view = parcel(StudioDrawing.render(c, d, data, size.width, size.height))
                instrumentation.runOnMainSync {
                    val host = AppWidgetHostView(c)
                    val root = view.apply(c, host)
                    host.addView(root)
                    host.measureAt(size)
                    val blocks = root.blocks()
                    assertEquals(4, blocks.size)
                    assertEquals("Prueba $expected", blocks[0].contentDescription)
                    assertTrue(blocks[1] is TextClock)
                    assertEquals("Sin conexión", blocks[2].contentDescription)
                    assertEquals("Actualizar", blocks[3].contentDescription)
                    assertEquals(expected == "exterior", blocks[1].top > blocks[0].top)
                    for ((i, hit) in blocks.withIndex()) {
                        assertTrue(hit.width > 0 && hit.height > 0)
                        assertTrue(hit.left >= 0 && hit.top >= 0 &&
                            hit.right <= root.width + 1 && hit.bottom <= root.height + 1)
                        for (other in blocks.take(i)) {
                            assertTrue(hit.left >= other.right || hit.right <= other.left ||
                                hit.top >= other.bottom || hit.bottom <= other.top)
                        }
                    }
                    val surface = root.findViewById<ImageView>(R.id.surface).drawable as BitmapDrawable
                    val image = surface.bitmap
                    assertTrue(image.width * image.height <= 905_000)
                    assertNotEquals(0, image.getPixel(image.width / 2, image.height / 2))
                }
            }
        } finally { StrictMode.setThreadPolicy(old) }
        assertFalse("El renderizado intentó usar la red", network.get())
    }

    // Only the host tests require BIND_APPWIDGET. The runner must explicitly opt in
    // on a clean API 37 x86_64 AVD. Never request permissions or change the device network.
    private fun withHost(hostId: Int, test: Fixture.() -> Unit) {
        assumeTrue(InstrumentationRegistry.getArguments().getString("ambarStudio") == "true")
        check(Build.VERSION.SDK_INT == 37 && Build.PRODUCT.contains("sdk") &&
            "x86_64" in Build.SUPPORTED_ABIS)
        check(!HomeClient.linked(c) && !WeatherRuntime.enabled(c))
        val fixture = Fixture(hostId)
        try { fixture.test() } finally { fixture.close() }
    }

    private inner class Fixture(hostId: Int) {
        val manager = AppWidgetManager.getInstance(c)
        private val host = AppWidgetHost(c, hostId)
        private val ids = mutableListOf<Int>()

        fun bind(kind: Kind, size: SizeF, lock: Boolean = kind.isLock): Instance {
            val id = host.allocateAppWidgetId()
            ids += id
            val category = if (lock) WIDGET_CATEGORY_KEYGUARD else WIDGET_CATEGORY_HOME_SCREEN
            check(manager.bindAppWidgetIdIfAllowed(id, c.component(kind), options(category, size))) {
                "Falta el permiso de vinculación del emulador para $kind"
            }
            val info = requireNotNull(manager.getAppWidgetInfo(id))
            assertEquals(c.component(kind), info.provider)
            assertTrue(info.widgetCategory and category != 0)
            val actual = manager.getAppWidgetOptions(id)
            assertEquals(category, actual.getInt(AppWidgetManager.OPTION_APPWIDGET_HOST_CATEGORY))
            assertEquals(listOf(size), LockTasks.sizes(kind, actual))
            return Store.widgets(c).single { it.id == id }.also { assertEquals(kind, it.kind) }
        }

        fun redraw() = runBlocking { Tasks.redraw(c) { it.id in ids } }

        fun await(item: Instance, marker: String? = null, native: Int? = null) =
            awaitView(item, "$marker, $native") { root ->
                val clock = root.findViewById<TextClock>(R.id.studio_clock)
                if (native != null) {
                    clock == null && root.findViewById<View>(native) != null
                } else {
                    val blocks = root.blocks()
                    clock != null && blocks.size == 4 && blocks[0].contentDescription == marker &&
                        !blocks[0].hasOnClickListeners() && blocks[3].hasOnClickListeners()
                }
            }

        // createView retrieves what Android has actually stored. Glance publishes asynchronously.
        fun awaitView(item: Instance, expected: String, matches: (AppWidgetHostView) -> Boolean) {
            val until = SystemClock.elapsedRealtime() + 15_000
            val info = requireNotNull(manager.getAppWidgetInfo(item.id))
            val size = LockTasks.sizes(item.kind, manager.getAppWidgetOptions(item.id)).single()
            do {
                var ready = false
                instrumentation.runOnMainSync {
                    val root = host.createView(c, item.id, info)
                    root.setPadding(0, 0, 0, 0)
                    root.measureAt(size)
                    ready = matches(root)
                }
                if (ready) return
                SystemClock.sleep(100)
            } while (SystemClock.elapsedRealtime() < until)
            fail("Android no publicó la vista esperada de ${item.kind} #${item.id} ($expected)")
        }

        fun close() {
            ids.forEach { host.deleteAppWidgetId(it); Store.delete(c, it) }
            host.deleteHost()
            Tasks.sync(c)
            assertTrue(Store.widgets(c).none { it.id in ids })
            ids.forEach { assertEquals(0L, StudioStore.revision(c, it)) }
        }
    }

    @Test fun todayButtonReturnsOnlyTappedCalendarToToday() = withHost(8093) {
        val outer = bind(Kind.MONTH, SizeF(376f, 679f))
        val inside = bind(Kind.MONTH, SizeF(466f, 721f))
        val custom = bind(Kind.CUSTOM, SizeF(328f, 540f))
        val design = Design("Mes", Layout(listOf(Block(Part.MONTH, span = 2, weight = 3))))
        assertTrue(StudioStore.apply(c, custom.id, design, 0L))
        val today = LocalDate.now()
        val expected = linkedMapOf(
            outer to today.minusYears(1).minusMonths(2),
            inside to today.plusYears(1).plusMonths(3),
            custom to today.minusYears(2).minusMonths(4)
        )
        expected.forEach { (item, date) -> Store.select(c, item.id, date) }
        redraw()

        fun checkCalendar(item: Instance, date: LocalDate, tap: Boolean) {
            val month = date.format(DateTimeFormatter.ofPattern("MMMM yyyy", spanish))
            val day = date.format(DateTimeFormatter.ofPattern("EEEE d 'de' MMMM", spanish))
            awaitView(item, date.toString()) { root ->
                val targets = root.blocks()
                val title = targets.firstOrNull {
                    it.contentDescription.toString().startsWith(month, ignoreCase = true)
                } ?: return@awaitView false
                assertTrue(title.hasOnClickListeners())
                assertTrue(targets.any {
                    val label = it.contentDescription.toString()
                    label.contains(day) && (item == custom || label.contains(", seleccionado"))
                })
                val button = targets.single { it.contentDescription == "Volver a hoy" }
                assertTrue(button.width in 1 until root.width / 3 && button.height > 0)
                assertTrue(button.top < root.height / 4)
                val controls = listOf("Mes anterior", "Mes siguiente") +
                    if (item == inside) listOf("Abrir Dot en ChatGPT") else emptyList()
                for (label in controls) {
                    val control = targets.single { it.contentDescription == label }
                    assertTrue(control.hasOnClickListeners())
                    assertTrue(button.right <= control.left + 1 || control.right <= button.left + 1)
                }
                if (tap) assertTrue(button.performClick())
                true
            }
        }

        for (item in expected.keys.toList()) {
            checkCalendar(item, expected.getValue(item), tap = true)
            checkCalendar(item, today, tap = false)
            expected[item] = today
            expected.forEach { (other, date) -> assertEquals(date, Store.selected(c, other.id, today)) }
        }
    }

    @Test fun customProviderBindsHomeAndKeyguardAndKeepsSnapshotsIndependent() = withHost(8091) {
        assertEquals(ComponentName(c, CustomReceiver::class.java), c.component(Kind.CUSTOM))
        val home = bind(Kind.CUSTOM, cover)
        val lock = bind(Kind.CUSTOM, inner, lock = true)
        assertNotEquals(home.id, lock.id)
        assertNull(StudioStore.get(c, home.id))
        assertNotNull(StudioRuntime.design(c, home))
        val draft = template("Uno")
        try {
            assertTrue(StudioStore.save(c, draft))
            val saved = StudioStore.library(c).single { it.id == draft.id }
            for (item in listOf(home, lock)) {
                assertTrue(StudioStore.apply(c, item.id, saved, 0L))
                assertFalse(StudioRuntime.home(c, item))
                assertFalse(StudioRuntime.weather(c, item))
                assertFalse(StudioRuntime.calendar(c, item))
                assertTrue(StudioRuntime.clock(c, item))
            }
            assertTrue(StudioStore.save(c, saved.copy(name = "Edición")))
            assertFalse(StudioStore.save(c, saved))
            assertTrue(StudioStore.remove(c, saved.id))
            redraw()
            await(home, "Uno exterior")
            await(lock, "Uno interior")

            assertTrue(StudioStore.apply(c, home.id, template("Dos"), 1L))
            assertFalse(StudioStore.apply(c, home.id, saved, 1L))
            runBlocking { StudioRuntime.refreshFromTap(c, home) }
            await(home, "Dos exterior")
            manager.updateAppWidgetOptions(home.id, options(WIDGET_CATEGORY_HOME_SCREEN, inner))
            await(home, "Dos interior")
            await(lock, "Uno interior")
            assertEquals(saved, StudioStore.get(c, lock.id))
            assertEquals(2L, StudioStore.revision(c, home.id))
        } finally {
            if (StudioStore.library(c).any { it.id == draft.id }) StudioStore.remove(c, draft.id)
        }
    }

    @Test fun replacingNativeAndLockWidgetsThenUndoingAndRestoringKeepsIdentity() = withHost(8092) {
        val month = bind(Kind.MONTH, SizeF(328f, 540f))
        val other = bind(Kind.MONTH, SizeF(430f, 540f))
        val clock = bind(Kind.CLOCK, SizeF(250f, 144f))
        val header = bind(Kind.LOCK_CLOCK, cover)
        val agenda = bind(Kind.LOCK_AGENDA, inner)
        val originals = mapOf(month to R.id.day_list, clock to R.id.hour,
            header to R.id.lock_time, agenda to R.id.lock_panel)
        val selected = LocalDate.now().plusDays(4)
        Store.select(c, month.id, selected)
        redraw()
        originals.forEach { (item, view) -> await(item, native = view) }
        for (item in originals.keys) {
            assertNull(StudioRuntime.design(c, item))
            assertTrue(StudioStore.apply(c, item.id, template(item.kind.name), 0L))
            assertTrue(StudioStore.canUndo(c, item.id))
            assertFalse(StudioRuntime.calendar(c, item))
            assertFalse(StudioRuntime.weather(c, item))
            assertFalse(StudioRuntime.batteries(c, item))
        }
        redraw()
        originals.keys.forEach { item ->
            val variant = if (item == agenda) "interior" else "exterior"
            await(item, "${item.kind.name} $variant")
        }
        await(other, native = R.id.day_list)
        assertNull(StudioStore.get(c, other.id))
        assertTrue(StudioRuntime.calendar(c, other))
        for (item in originals.keys) {
            if (item == month || item == header) {
                assertTrue(StudioStore.undo(c, item.id))
                assertFalse(StudioStore.canUndo(c, item.id))
                assertFalse(StudioStore.undo(c, item.id))
            } else {
                assertTrue(StudioStore.restore(c, item.id))
                assertTrue(StudioStore.canUndo(c, item.id))
            }
            assertNull(StudioRuntime.design(c, item))
            assertEquals(2L, StudioStore.revision(c, item.id))
            assertEquals(item, Store.widgets(c).single { it.id == item.id })
        }
        redraw()
        originals.forEach { (item, view) -> await(item, native = view) }
        assertEquals(selected, Store.selected(c, month.id, LocalDate.now()))
        assertTrue(StudioRuntime.calendar(c, month))
        assertTrue(StudioRuntime.calendar(c, agenda))
        assertTrue(StudioRuntime.weather(c, header))
        assertTrue(StudioRuntime.batteries(c, agenda))
    }
}
