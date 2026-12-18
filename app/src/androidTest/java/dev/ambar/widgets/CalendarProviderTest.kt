package dev.ambar.widgets

import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.ambar.widgets.agenda.Agenda
import dev.ambar.widgets.agenda.calendarBands
import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Read-only. Run explicitly on a disposable emulator with a synthetic local calendar. */
@RunWith(AndroidJUnit4::class)
class CalendarProviderTest {
    @Test fun androidProviderEndIsExclusiveAndTheWholeShiftStaysConnected() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("ambarFixture") == "true")
        assumeTrue(Build.PRODUCT.contains("sdk") || Build.FINGERPRINT.contains("generic"))
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val monday = LocalDate.of(2035, 5, 14)
        val grid = CalendarRange.of(monday, true)
        val events = Agenda.read(context, grid.first, grid.last, includeFinishedToday = true)
        val shifts = events.mapValues { (_, rows) -> rows.filter { it.title == "AmbarFixtureDuty" } }
        for (i in 0L..6L) assertEquals(1, shifts[monday.plusDays(i)].orEmpty().size)
        assertTrue(shifts[monday.plusDays(7)].isNullOrEmpty())
        val band = calendarBands(grid.first, grid.rows, shifts).single()
        assertEquals(2, band.week)
        assertEquals(0, band.firstColumn)
        assertEquals(6, band.lastColumn)
        assertFalse(band.continuesBefore || band.continuesAfter)
    }
}
