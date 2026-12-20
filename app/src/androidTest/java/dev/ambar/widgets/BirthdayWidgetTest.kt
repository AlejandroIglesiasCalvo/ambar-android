package dev.ambar.widgets

import android.appwidget.AppWidgetHostView
import android.os.Build
import android.provider.CalendarContract.Reminders
import android.view.View
import android.view.ViewGroup
import android.widget.ListView
import android.widget.TextView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.ambar.widgets.agenda.Agenda
import dev.ambar.widgets.agenda.Appointment
import dev.ambar.widgets.agenda.BirthdaySelection
import java.time.LocalDate
import java.time.ZoneOffset
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class BirthdayWidgetTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext

    @Test fun monthlyAndLockRowsDisappearAndComeBackOnBothSurfaces() {
        instrumentation.runOnMainSync {
            val sample = CardData.sample(Kind.MONTH)
            val date = sample.today
            val start = date.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
            val one = Appointment(62, start, start + 86_400_000L, true, "Cumpleaños de Ana", 11, 1)
            val two = one.copy(id = 63)
            val muted = one.copy(dotOnly = true)
            for ((width, height) in listOf(376 to 679, 466 to 721)) {
                val host = AppWidgetHostView(context)
                val data = sample.copy(instance = Instance(16117, Kind.MONTH), preview = false)
                fun monthly(entries: List<Appointment>) = WidgetDrawing.render(
                    context, data.copy(events = mapOf(date to entries)), width.toFloat(), height.toFloat()
                )
                val root = monthly(listOf(one, two)).apply(context, host)
                host.addView(root)
                fun count(): Int {
                    val density = context.resources.displayMetrics.density
                    val w = (width * density).toInt()
                    val h = (height * density).toInt()
                    host.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
                    host.layout(0, 0, w, h)
                    return root.findViewById<ListView>(R.id.day_list).count
                }
                assertEquals(2, count())
                monthly(listOf(muted, two)).reapply(context, root)
                assertEquals(1, count())
                monthly(listOf(muted)).reapply(context, root)
                assertEquals(0, count())
                monthly(listOf(one)).reapply(context, root)
                assertEquals(1, count())
            }
            for ((width, height) in listOf(330f to 208f, 506f to 216f)) {
                val host = AppWidgetHostView(context)
                fun lock(entries: List<Appointment>) = LockViews.render(context,
                    sample.copy(instance = Instance(16118, Kind.LOCK_AGENDA), events = mapOf(date to entries)),
                    width, height).apply(context, host)
                val remaining = lock(listOf(muted, two))
                assertEquals(1, remaining.findViewById<ViewGroup>(R.id.lock_static).childCount)
                assertEquals("1 cita", remaining.findViewById<TextView>(R.id.lock_count).text.toString())
                val empty = lock(listOf(muted))
                assertEquals(0, empty.findViewById<ViewGroup>(R.id.lock_static).childCount)
                assertEquals(View.VISIBLE, empty.findViewById<View>(R.id.lock_empty).visibility)
                assertEquals(2, lock(listOf(one, two)).findViewById<ViewGroup>(R.id.lock_static).childCount)
            }
        }
    }

    /** Optional, against a synthetic annual fixture on a clean emulator. Never writes the calendar. */
    @Test fun annualProviderChoiceSurvivesASecondYearAndCanBeUndone() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("ambarBirthday") == "true")
        assumeTrue(Build.PRODUCT.contains("sdk") && Build.MODEL.contains("x86_64"))
        val date = LocalDate.of(2027, 2, 14)
        val title = "AmbarFixtureBirthday"
        val choice = Agenda.birthdayChoices(context, date).single { it.event.title == title }
        assertTrue(choice.key.annual)
        assertEquals(date, choice.day)
        assumeTrue(BirthdaySelection.read(context)?.isEmpty() == true)
        fun occurrence(day: LocalDate) = Agenda.read(context, day, day, includeFinishedToday = true)
            .getValue(day).single { it.title == title }
        fun reminders(): List<Pair<Int, Int>> {
            val rows = mutableListOf<Pair<Int, Int>>()
            context.contentResolver.query(Reminders.CONTENT_URI, arrayOf(Reminders.MINUTES, Reminders.METHOD),
                "${Reminders.EVENT_ID} = ?", arrayOf(choice.event.id.toString()), Reminders._ID)?.use { cursor ->
                while (cursor.moveToNext()) rows.add(cursor.getInt(0) to cursor.getInt(1))
            }
            return rows
        }
        val original = occurrence(date)
        val originalReminders = reminders()
        assertFalse(original.dotOnly)
        try {
            assertEquals(setOf(choice.key.token), BirthdaySelection.update(context, choice.key, true))
            assertTrue(occurrence(date).dotOnly)
            assertTrue(occurrence(date.plusYears(1)).dotOnly)
            assertEquals(choice.key, Agenda.birthdayChoices(context, date.plusYears(1))
                .single { it.event.title == title }.key)
        } finally {
            assertEquals(emptySet<String>(), BirthdaySelection.update(context, choice.key, false))
        }
        assertEquals(original, occurrence(date))
        assertFalse(occurrence(date.plusYears(1)).dotOnly)
        assertEquals(originalReminders, reminders())
    }
}
