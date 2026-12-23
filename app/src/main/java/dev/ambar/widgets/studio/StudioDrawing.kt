package dev.ambar.widgets.studio

import android.app.PendingIntent
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.text.TextPaint
import android.text.TextUtils
import android.text.format.DateFormat
import android.util.TypedValue.COMPLEX_UNIT_DIP
import android.util.TypedValue.COMPLEX_UNIT_PX
import android.view.View
import android.widget.RemoteViews
import androidx.core.graphics.ColorUtils
import androidx.core.graphics.createBitmap
import dev.ambar.widgets.CalendarRange
import dev.ambar.widgets.CardData
import dev.ambar.widgets.Kind
import dev.ambar.widgets.R
import dev.ambar.widgets.accessories.Accessories
import dev.ambar.widgets.accessories.AccessoryLevel
import dev.ambar.widgets.agenda.AgendaLogic
import dev.ambar.widgets.agenda.calendarBands
import dev.ambar.widgets.agenda.monthMarkers
import dev.ambar.widgets.agenda.monthlyDots
import dev.ambar.widgets.bindDayList
import dev.ambar.widgets.spanish
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

internal object StudioDrawing {
    /** This entry point only reads local snapshots. It never schedules a job or sends an action. */
    fun render(c: Context, design: Design, data: CardData, width: Float, height: Float): RemoteViews =
        StudioPanel(c, design, data, width.takeIf { it.isFinite() && it >= 60f }?.coerceAtMost(1800f) ?: 313f,
            height.takeIf { it.isFinite() && it >= 40f }?.coerceAtMost(2300f) ?: 166f).render()
}

private class StudioPanel(
    private val context: Context,
    private val design: Design,
    private val data: CardData,
    private val width: Float,
    private val height: Float
) {
    private val layout = design.layout(width)
    private val style = data.instance.style
    private val metrics = context.resources.displayMetrics
    private val density = metrics.density
    // Android accounts for the sum of all the bitmaps of a responsive RemoteViews.
    private val pixelLimit = min(900000f, metrics.widthPixels * metrics.heightPixels * .34f)
    private val factor = min(density, sqrt(pixelLimit / (width * height)))
    private val image = createBitmap((width * factor).roundToInt().coerceAtLeast(1),
        (height * factor).roundToInt().coerceAtLeast(1))
    private val canvas = Canvas(image).also { it.scale(image.width / width, image.height / height) }
    private val remote = RemoteViews(context.packageName, R.layout.studio_render)
    private val brush = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG)
    private val lightPaper = style.darkInk
    private val ink = if (lightPaper) 0xff132c36.toInt() else 0xfffaf6ef.toInt()
    private val muted = if (lightPaper) 0xff334e56.toInt() else 0xffd0cdc7.toInt()
    private val line = ColorUtils.setAlphaComponent(ink, 42)
    private val key = layout.accent or Color.BLACK
    private val accent = if (lightPaper) ColorUtils.blendARGB(key, ink, .65f) else key
    private val onAccent = if (ColorUtils.calculateLuminance(accent) > .3) 0xff251d13.toInt() else Color.WHITE
    private val scale = layout.scale.coerceIn(.85f, 1.15f)
    private val now = System.currentTimeMillis()
    private val direct = data.instance.kind == Kind.CUSTOM || data.instance.kind == Kind.MONTH
    private val calendar = layout.blocks.firstOrNull { it.part == Part.MONTH }
    private val account by lazy { if (data.linked && !data.preview) StudioHome.account(context) else "" }
    private val levels: List<AccessoryLevel> by lazy {
        when {
            !style.details -> emptyList()
            data.preview -> listOf(AccessoryLevel("Auriculares", 82), AccessoryLevel("Reloj", 64))
            else -> Accessories.snapshot(context).filter { it.percent in 0..100 }
        }
    }

    fun render(): RemoteViews {
        remote.removeAllViews(R.id.targets)
        remote.setContentDescription(R.id.targets, null)
        remote.setViewVisibility(R.id.day_list, View.GONE)
        val active = layout.blocks.filterNot { it.part == Part.ACCESSORIES && levels.isEmpty() }
        val cells = StudioLayout.cells(layout.copy(blocks = active), width, height)
        val tooSmall = cells.any { it.height < 18f }
        val list = if (direct && calendar != null && !data.preview && !tooSmall && data.granted &&
            !data.error && data.dayAppointments().isNotEmpty()) {
            cells.firstOrNull { it.block.part == Part.AGENDA && it.width >= 154f && it.height >= 33f }
        } else null
        if (direct && !data.preview && list == null) {
            // Samsung may reapply the previous view after a permission or layout change.
            remote.setRemoteAdapter(R.id.day_list,
                RemoteViews.RemoteCollectionItems.Builder().setViewTypeCount(1).build())
        }
        if (cells.isEmpty() && layout.blocks.isNotEmpty()) {
            // Accessory-only layouts disappear on disconnect, including the background and hit areas.
            remote.setImageViewBitmap(R.id.surface, image)
            return remote
        }
        background()
        when {
            cells.isEmpty() -> message("Añade un bloque")
            tooSmall -> message("Amplía el widget")
            else -> cells.forEach { cell ->
                if (cell.x == 0f && cell.y > 0f) rule(14f, cell.y, width - 14f, cell.y)
                if (cell.x > 0f) rule(cell.x, cell.y + 8f, cell.x, cell.y + cell.height - 8f)
                val saved = canvas.save()
                canvas.translate(cell.x, cell.y)
                canvas.clipRect(0f, 0f, cell.width, cell.height)
                val pad = (cell.width * .075f).coerceIn(6f, 16f)
                canvas.translate(pad, 0f)
                val result = draw(cell, pad, cell === list)
                canvas.restoreToCount(saved)
                if (result != null) target(cell, result)
            }
        }
        remote.setImageViewBitmap(R.id.surface, image)
        return remote
    }

    private fun background() {
        val alpha = layout.opacity.coerceIn(0, 100) * 255 / 100
        if (alpha == 0) return
        val radius = minOf(25f, height * .32f, width * .26f)
        val start = if (lightPaper) 0xfff8f2e7.toInt() else 0xff282725.toInt()
        val end = if (lightPaper) 0xffdce9ec.toInt() else 0xff161a1c.toInt()
        brush.shader = LinearGradient(0f, 0f, width * .83f, height,
            ColorUtils.setAlphaComponent(ColorUtils.blendARGB(start, key, .072f), alpha),
            ColorUtils.setAlphaComponent(end, alpha), Shader.TileMode.CLAMP)
        canvas.drawRoundRect(0f, 0f, width, height, radius, radius, brush)
        brush.shader = null
        brush.style = Paint.Style.STROKE
        brush.color = ColorUtils.setAlphaComponent(ink, alpha / 7)
        brush.strokeWidth = .65f
        canvas.drawRoundRect(.5f, .5f, width - .5f, height - .5f, radius, radius, brush)
        brush.style = Paint.Style.FILL
    }

    private fun message(value: String) {
        label(value, 6f, height / 2f, width - 12f, 14f, centered = true)
        remote.setContentDescription(R.id.targets, value)
    }

    private data class Drawn(val label: String, val enabled: Boolean = true)

    private fun target(cell: StudioLayout.Cell, drawn: Drawn, calendarAction: PendingIntent? = null) {
        val clock = cell.block.part == Part.CLOCK
        val action = when {
            data.preview || !drawn.enabled -> null
            calendarAction != null -> calendarAction
            else -> StudioRuntime.tap(context, data, design, cell.block)
        }
        val res = when {
            clock -> R.layout.studio_render_clock
            action != null -> R.layout.touch
            else -> R.layout.studio_render_description
        }
        val hit = if (clock) R.id.studio_clock else R.id.hit
        val x = (cell.x * density).roundToInt()
        val y = (cell.y * density).roundToInt()
        val right = ((cell.x + cell.width) * density).roundToInt()
        val bottom = ((cell.y + cell.height) * density).roundToInt()
        val view = RemoteViews(context.packageName, res).apply {
            // Round shared edges, rather than sizes, to keep adjacent targets disjoint.
            setViewLayoutWidth(hit, (right - x).toFloat(), COMPLEX_UNIT_PX)
            setViewLayoutHeight(hit, (bottom - y).toFloat(), COMPLEX_UNIT_PX)
            setViewLayoutMargin(hit, RemoteViews.MARGIN_LEFT, x.toFloat(), COMPLEX_UNIT_PX)
            setViewLayoutMargin(hit, RemoteViews.MARGIN_TOP, y.toFloat(), COMPLEX_UNIT_PX)
            if (clock) {
                val digits = if (DateFormat.is24HourFormat(context)) 2.8f else 4.7f
                val size = minOf(94f * scale, cell.height * .69f, (cell.width - 10f) / digits)
                setTextViewTextSize(hit, COMPLEX_UNIT_DIP, size)
                setTextColor(hit, ink)
            } else setContentDescription(hit, drawn.label)
            if (action != null) setOnClickPendingIntent(hit, action)
        }
        remote.addView(R.id.targets, view)
    }

    private fun draw(cell: StudioLayout.Cell, pad: Float, scroll: Boolean): Drawn? {
        val block = cell.block
        val w = cell.width - 2f * pad
        val h = cell.height
        val description = when (block.part) {
            Part.CLOCK -> "Hora"
            Part.DATE -> date(w, h)
            Part.WEATHER, Part.FORECAST -> weather(w, h, block.part == Part.FORECAST)
            Part.MONTH -> return month(cell, w, pad)
            Part.AGENDA -> return appointments(cell, w, scroll)
            Part.ACCESSORIES -> batteries(block, w, h)
            Part.POWER, Part.ENERGY, Part.SENSOR, Part.GRAPH, Part.GAUGE -> metric(block, w, h)
            Part.ACTION -> return action(block, w, h)
            Part.TEXT -> block.text.ifBlank { "Texto" }.let {
                label(it, 0f, h / 2, w, min(h * .48f, 23f), centered = true)
                return Drawn(it, false)
            }
            Part.DOT, Part.REFRESH, Part.HOME, Part.SETTINGS -> shortcut(block.part, w, h)
        }
        return Drawn(description)
    }

    private fun label(value: String, x: Float, y: Float, w: Float, size: Float, color: Int = ink,
                      weight: Int = 520, centered: Boolean = false, textScale: Float = scale): Boolean {
        if (w <= 1f) return false
        val text = value.replace('\n', ' ').replace('\r', ' ').take(200)
        brush.color = color
        brush.textSize = size * textScale
        brush.typeface = Typeface.create(Typeface.DEFAULT, weight, false)
        brush.letterSpacing = if (size >= 19f) -.032f else -.008f
        brush.textAlign = if (centered) Paint.Align.CENTER else Paint.Align.LEFT
        val length = brush.measureText(text)
        if (length > w) brush.textSize *= (w / length).coerceAtLeast(.83f)
        val visible = TextUtils.ellipsize(text, brush, w, TextUtils.TruncateAt.END).toString()
        if (layout.opacity < 75 && !lightPaper && color != onAccent)
            brush.setShadowLayer(1.7f, 0f, .8f, 0x85000000.toInt())
        canvas.drawText(visible, if (centered) x + w / 2 else x, y - (brush.ascent() + brush.descent()) / 2, brush)
        brush.clearShadowLayer()
        return visible == text
    }

    private fun rule(x: Float, y: Float, endX: Float, endY: Float, color: Int = line, weight: Float = .75f) {
        brush.color = color
        brush.strokeWidth = weight
        brush.strokeCap = Paint.Cap.ROUND
        canvas.drawLine(x, y, endX, endY, brush)
    }

    private fun dot(x: Float, y: Float, radius: Float, color: Int) {
        brush.color = color
        canvas.drawCircle(x, y, radius, brush)
    }

    private fun date(w: Float, h: Float): String {
        val full = data.today.format(DateTimeFormatter.ofPattern("EEEE, d 'de' MMMM", spanish))
            .replaceFirstChar { it.uppercase() }
        if (w < 182f && h > 42f) {
            label(full.substringBefore(','), 0f, h * .33f, w, min(14f, h * .26f), accent, 620)
            label(full.substringAfter(", "), 0f, h * .67f, w, min(18f, h * .28f), ink, 620)
        } else {
            val text = if (w > 174f) full else data.today.format(DateTimeFormatter.ofPattern("EEE, d MMM", spanish))
            label(text, 0f, h / 2, w, minOf(22f, w / 11f, h * .52f).coerceAtLeast(10f), ink, 620)
        }
        return full
    }

    private fun weather(w: Float, h: Float, forecast: Boolean): String {
        val weather = data.localWeather
        val ready = weather.available && (data.preview || weather.fresh(now))
        val rain = if (ready) weather.outlook?.rain(now).orEmpty() else ""
        val value = when {
            !ready -> weather.problem.ifEmpty { "Previsión caducada" }
            forecast -> rain.ifBlank { weather.tomorrow.ifBlank { weather.sky } }
            else -> "${weather.degrees?.roundToInt()}°"
        }
        val subtitle = when {
            !ready -> "Tiempo local"
            forecast -> weather.tomorrow.takeIf { it.isNotBlank() && it != value } ?: weather.sky
            else -> weather.place
        }
        val icon = minOf(h * .57f, w * .24f, 43f)
        val x = if (forecast || !ready || w < 90f) 0f else icon + 7f
        if (x != 0f) StudioCharts.sky(canvas, weather.sky, icon, h / 2, accent)
        val two = h >= 43f
        val size = if (ready && !forecast) minOf(31f, h * .43f, w * .25f) else min(15f, h * .35f)
        label(value, x, if (two) h * .35f else h / 2, w - x, size, if (ready) ink else muted, 630)
        if (two) {
            val caption = if (!forecast && w >= 210f && ready) "$subtitle · ${rain.ifBlank { weather.sky }}" else subtitle
            label(caption, x, h * .74f, w - x, min(13f, h * .22f), if (ready) muted else accent)
        }
        return if (!ready) value else listOf(value, subtitle, weather.sky, rain).filter(String::isNotBlank).distinct().joinToString(", ")
    }

    /** A monthly layout follows the selected day. An independent agenda looks a week ahead. */
    private fun appointments(cell: StudioLayout.Cell, w: Float, scroll: Boolean): Drawn? {
        val block = cell.block
        val head = if (calendar != null && cell.height >= 80f && cell.width >= 154f) 25f else 0f
        if (head != 0f) {
            val date = data.selected.format(DateTimeFormatter.ofPattern("EEEE d", spanish))
            val day = if (data.selected == data.today) "Hoy, $date" else date.replaceFirstChar { it.uppercase() }
            val count = data.dayAppointments().size
            val caption = if (!data.granted || data.error || w < 208f) day
                else "$day   ·   $count " + if (count == 1) "cita" else "citas"
            label(caption, 0f, head * .56f, w, 13f, accent, 650)
            if (scroll) target(cell.copy(height = head), Drawn("Abrir calendario, $caption"))
        }
        val h = cell.height - head
        if (!scroll) {
            canvas.translate(0f, head)
            return Drawn(agenda(block, w, h))
        }
        // The inline adapter is scoped to this cell, including in two-column layouts.
        val horizontal = (cell.width / 516f).coerceIn(.445f, .78f)
        val unit = (cell.width / 416f).coerceIn(.50f, .73f)
        val inset = (cell.width - w) / 2
        val model = data.copy(instance = data.instance.copy(style = style.copy(scale = scale)))
        val available = h - 5f
        val rowHeight = (available / block.count.coerceIn(1, 6)).coerceIn(27f, 48f)
        bindDayList(context, remote, model, data.dayAppointments(), horizontal * density, density,
            unit * density, cell.y + head + 2f, available, rowHeight, ::marker)
        remote.setViewLayoutMargin(R.id.day_list, RemoteViews.MARGIN_LEFT, cell.x + inset, COMPLEX_UNIT_DIP)
        remote.setViewLayoutMargin(R.id.day_list, RemoteViews.MARGIN_RIGHT,
            width - cell.x - cell.width + inset, COMPLEX_UNIT_DIP)
        return null
    }

    private fun agenda(block: Block, w: Float, h: Float): String {
        val today = data.today
        val days = if (calendar != null) sequenceOf(data.selected)
            else (0..7).asSequence().map { today.plusDays(it.toLong()) }
        val rows = days.flatMap { day ->
            AgendaLogic.sortForDate(data.events[day].orEmpty().filterNot { it.dotOnly }, day, today,
                if (data.preview) Long.MIN_VALUE else now,
                includeFinishedToday = calendar != null).asSequence().map { day to it }
        }.distinctBy { (_, event) -> Triple(event.id, event.start, event.end) }
            .take(min(block.count.coerceIn(1, 6), (h / 19f).toInt().coerceAtLeast(1))).toList()
        val emptyLabel = when {
            !data.granted -> "Permitir calendario"
            data.error -> "Agenda no disponible"
            rows.isEmpty() -> if (calendar != null) "Sin citas este día" else "Sin próximas citas"
            else -> null
        }
        if (emptyLabel != null) {
            label(emptyLabel, 0f, h / 2, w, min(h * .5f, 14f), muted)
            return emptyLabel
        }
        val step = min(36f, h / rows.size)
        val timeWidth = min(74f, w * .37f)
        val first = (h - rows.size * step) / 2 + step / 2
        val size = minOf(step * .55f, 15f, (w * .11f).coerceAtLeast(10f))
        val labels = mutableListOf<String>()
        for ((index, entry) in rows.withIndex()) {
            val (day, event) = entry
            val whenText = when {
                calendar == null && day > today -> day.format(DateTimeFormatter.ofPattern("EEE d", spanish))
                event.allDay -> event.allDayRange() ?: "Todo el día"
                else -> event.time(context, day)
            }
            val shortTime = if (whenText == "Todo el día" && timeWidth < 63f) "Día" else whenText
            val name = if (style.titles) event.title.ifBlank { "Sin título" } else "Ocupado"
            val cy = first + index * step
            if (w >= 106f) {
                label(shortTime, 0f, cy, timeWidth - 5f, size * .9f, muted)
                rule(timeWidth, cy - size * .44f, timeWidth, cy + size * .44f,
                    marker(event.color), 2f)
                label(name, timeWidth + 8f, cy, w - timeWidth - 8f, size)
            } else label("$shortTime · $name", 0f, cy, w, size)
            labels += "$whenText, $name"
        }
        return labels.joinToString(". ")
    }

    private fun marker(color: Int): Int {
        val opaque = color or Color.BLACK
        return if (ColorUtils.calculateLuminance(opaque) < .14f) ColorUtils.blendARGB(opaque, Color.WHITE, .4f)
        else opaque
    }

    private fun month(cell: StudioLayout.Cell, w: Float, pad: Float): Drawn? {
        val h = cell.height
        val selected = data.selected
        val month = selected.format(DateTimeFormatter.ofPattern("MMMM yyyy", spanish)).replaceFirstChar { it.uppercase() }
        val range = CalendarRange.of(selected, true)
        val singleWeek = h < 36f + range.rows * 15f
        val days = if (singleWeek) CalendarRange.of(selected, false) else range
        if (h < 43f || w < 105f) {
            label(month, 0f, h / 2, w, min(16f, h * .5f), accent, 650, true)
            return Drawn(month)
        }
        val markers = if (style.details && data.granted && !data.error) monthMarkers(data.events) else emptyMap()
        val bands = calendarBands(days.first, days.rows, markers)
        val columnWidth = w / 7f
        val heading = if (h >= 75f) min(h * .16f, 31f).coerceAtLeast(21f) else 0f
        val interactive = cell.block === calendar && direct && w >= 144f
        val arrows = (interactive || data.preview) && w >= 192f
        fun dayTarget(day: LocalDate?, name: String, x: Float, y: Float, width: Float, height: Float) {
            if (!interactive || data.preview) return
            target(cell.copy(x = cell.x + pad + x, y = cell.y + y, width = width, height = height),
                Drawn(name), StudioRuntime.tapDay(context, data, design, cell.block, day))
        }
        if (heading > 0) {
            val arrow = if (arrows) 32f else 0f
            val todayWidth = if (interactive || (data.preview && w >= 144f)) 48f else 0f
            val navigation = w - 2f * arrow
            val monthWidth = navigation - todayWidth
            val caption = if (monthWidth >= 148f) month else
                selected.format(DateTimeFormatter.ofPattern("MMM yyyy", spanish)).replaceFirstChar { it.uppercase() }
            label(caption, 0f, heading * .56f, monthWidth, min(17f, heading * .56f), ink, 660)
            dayTarget(null, "$month, volver a hoy", 0f, 0f, monthWidth, heading)
            if (todayWidth > 0f) {
                val radius = min(12f, heading * .44f)
                val cy = heading / 2f
                brush.color = ColorUtils.setAlphaComponent(accent, 46)
                canvas.drawRoundRect(monthWidth + 2f, cy - radius, navigation - 2f, cy + radius,
                    radius, radius, brush)
                label("Hoy", monthWidth, cy, todayWidth, min(13f, heading * .55f), accent, 650, true)
                dayTarget(null, "Volver a hoy", monthWidth, 0f, todayWidth, heading)
            }
            if (arrows) {
                for (n in 0..1) {
                    val x = navigation + arrow * n
                    label(if (n == 0) "‹" else "›", x, heading * .51f, arrow,
                        min(23f, heading * .89f), accent, 650, true, 1f)
                    val next = if (singleWeek) selected.plusWeeks(2L * n - 1)
                        else CalendarRange.shift(selected, 2L * n - 1)
                    val period = if (singleWeek) "Semana" else "Mes"
                    dayTarget(next, if (n == 0) "$period anterior" else "$period siguiente",
                        x, 0f, arrow, heading)
                }
            }
        }
        val weekdayHeight = min(18f, h * .24f)
        val rowHeight = (h - heading - weekdayHeight - 3f) / days.rows
        for (i in 0..6) {
            label("LMXJVSD"[i].toString(), i * columnWidth, heading + weekdayHeight / 2, columnWidth,
                min(11f, weekdayHeight * .74f), muted, 500, true, 1f)
        }
        for (i in 0 until days.rows) {
            val segments = bands.filter { it.week == i }
            val top = heading + weekdayHeight + i * rowHeight
            val size = minOf(16f * scale, rowHeight * .47f, columnWidth * .6f)
            for (j in 0..6) {
                val d = days.first.plusDays(i * 7L + j)
                val center = (j + .5f) * columnWidth
                val dateY = top + rowHeight * .36f
                val visible = segments.filter { j in it.firstColumn..it.lastColumn }
                if (interactive && !data.preview) {
                    val date = d.format(DateTimeFormatter.ofPattern("EEEE d 'de' MMMM", spanish))
                    dayTarget(d, if (visible.isEmpty()) date else "$date, varios días",
                        j * columnWidth, top, columnWidth, rowHeight)
                }
                if (d == selected) dot(center, dateY, size * .73f, accent)
                val color = when {
                    d == selected -> onAccent
                    d == data.today -> accent
                    d.month == selected.month -> ink
                    else -> ColorUtils.setAlphaComponent(ink, 128)
                }
                label(d.dayOfMonth.toString(), j * columnWidth, dateY, columnWidth, size, color, 550, true, 1f)
                val dots = monthlyDots(markers[d].orEmpty().filterNot { e -> visible.any { e == it.appointment } })
                val r = min(1.7f, rowHeight * .053f)
                dots.forEachIndexed { n, e ->
                    dot(center + (n - (dots.size - 1) / 2f) * r * 3, top + .932f * rowHeight,
                        r, marker(e.color))
                }
            }
            for (segment in segments) {
                val from = (segment.firstColumn + if (segment.continuesBefore) .015f else .24f) * columnWidth
                val through = (segment.lastColumn + if (segment.continuesAfter) .985f else .76f) * columnWidth
                val y = top + (.714f + .11f * segment.lane) * rowHeight
                rule(from, y, through, y, marker(segment.appointment.color), min(2.4f, rowHeight * .08f))
            }
        }
        if (interactive && !data.preview) return null
        return Drawn(if (singleWeek) "Semana del ${days.first.dayOfMonth}, $month" else month)
    }

    private fun batteries(block: Block, w: Float, h: Float): String {
        val devices = levels.take(min(block.count.coerceIn(1, 6), (h / 19f).toInt().coerceAtLeast(1)))
        if (devices.isEmpty()) return "Baterías"
        val step = min(32f, h / devices.size)
        val start = (h - devices.size * step) / 2 + step / 2
        devices.forEachIndexed { index, item ->
            val y = start + step * index
            val color = if (item.percent <= 15) 0xfff49e77.toInt() else accent
            val bar = if (w >= 150f) 38f else 0f
            if (bar > 0) {
                StudioCharts.gauge(canvas, RectF(0f, y - 2.5f, bar - 7f, y + 2.5f), item.percent / 100f, line, color)
            }
            label(item.name, bar, y, w - bar - 44f, min(14f, step * .55f))
            label("${item.percent} %", w - 42f, y, 42f, min(13f, step * .54f), color, 640, true)
        }
        return devices.joinToString(", ") { "${it.name} ${it.percent} %" }
    }

    private fun metric(block: Block, w: Float, h: Float): String {
        val builtIn = block.part == Part.POWER || block.part == Part.ENERGY
        val reading = when {
            builtIn -> {
                val home = data.home
                val power = block.part == Part.POWER
                val n = if (power) home.watts else home.kwh
                n?.takeIf { it.isFinite() && (data.preview || data.linked) }?.let {
                    val text = if (power) "%.0f".format(spanish, it) else "%.2f".format(spanish, it)
                        .trimEnd('0').trimEnd(',')
                    Reading(text, if (power) "W" else "kWh", stale = home.stale || now - home.updated !in 0L..2700000L)
                }
            }
            data.preview -> Reading("21,5", "°C", StudioCharts.sample)
            else -> block.binding?.let { StudioHome.reading(context, it) }
        }
        val value = when {
            reading == null || reading.value.isBlank() -> when {
                !builtIn && block.binding == null -> "Elegir sensor"
                !data.linked -> "Vincular Casa"
                else -> "Sin datos"
            }
            else -> {
                val shown = if (reading.value.toDoubleOrNull() != null) reading.value.replace('.', ',') else reading.value
                "$shown ${reading.unit}".trim()
            }
        }
        val sensorName = block.binding?.label?.takeIf { it.isNotBlank() }
            ?: if (data.preview && !builtIn) "Temperatura" else block.part.label
        val title = when {
            reading?.stale == true -> "Sin actualizar · $sensorName"
            block.part == Part.GRAPH -> "$sensorName · 24 h"
            else -> sensorName
        }
        val graph = block.part == Part.GRAPH && h >= 62f
        val gauge = block.part == Part.GAUGE && h >= 52f
        val labelHeight = when {
            graph -> min(48f, h * .54f)
            gauge -> min(52f, h * .71f)
            else -> h
        }
        val compact = labelHeight < 34f
        val primary = if (compact && reading?.stale == true) "Sin actualizar" else value
        if (!compact) {
            label(title, 0f, labelHeight * .31f, w, min(12.5f, labelHeight * .27f), accent, 560)
        }
        label(primary, 0f, labelHeight * (if (compact) .5f else .7f), w,
            minOf(if (reading == null) 15f else 24f, labelHeight * (if (compact) .54f else .37f)), ink, 590)
        if (graph && reading != null) {
            val area = RectF(3f, labelHeight + 3f, w - 3f, h - 9f)
            if (!StudioCharts.series(canvas, area, reading.samples, accent)) {
                label("Sin historial", 0f, area.centerY(), w, 11.5f, muted)
            }
        } else if (gauge && reading != null) {
            val number = reading.value.replace(',', '.').toFloatOrNull()
            val extent = block.max - block.min
            val barY = labelHeight + (h - labelHeight) * .36f
            if (number != null && number.isFinite() && extent > 0f) {
                StudioCharts.gauge(canvas, RectF(0f, barY - 3f, w, barY + 3f),
                    (number - block.min) / extent, line, accent)
                if (h - barY >= 22f) {
                    label("${block.min} – ${block.max} ${reading.unit}", 0f, barY + 13f, w, 10.5f, muted)
                }
            }
        }
        return "$title, $value"
    }

    private fun action(block: Block, w: Float, h: Float): Drawn {
        val binding = block.binding?.takeIf {
            ControlPolicy.valid(Part.ACTION, it) && (data.preview || it.account == account)
        }
        val title = binding?.let(ControlPolicy::title)
        val targetName = binding?.label
        val size = min(14f, h * .26f) * scale
        val maxWidth = w - 12f
        fun fits(text: String): Boolean {
            brush.textSize = size * .83f
            brush.letterSpacing = 0f
            brush.typeface = Typeface.create(Typeface.DEFAULT, 650, false)
            return brush.measureText(text) <= maxWidth
        }
        // Never allow an imported caption or a truncated label to disguise an action.
        if (title == null || targetName == null || h < 47.99f || w < 65f || !fits(title) || !fits(targetName)) {
            val hint = if (binding == null) "Vincular en Ámbar" else "Amplía el botón"
            label(hint, 0f, h / 2, w, min(13f, h * .45f), muted, 520, true)
            return Drawn(hint, false)
        }
        val cy = h / 2f
        val buttonHeight = min(h - 5f, 58f)
        brush.color = ColorUtils.setAlphaComponent(accent, 47)
        canvas.drawRoundRect(0f, cy - buttonHeight / 2, w, cy + buttonHeight / 2, 15f, 15f, brush)
        val verbFits = label(title, 6f, cy - 8.5f, maxWidth, size, accent, 650, true, 1f)
        val nameFits = label(targetName, 6f, cy + 8.5f, maxWidth, size * .92f, ink, 520, true, 1f)
        return Drawn("$title · $targetName", verbFits && nameFits)
    }

    private fun shortcut(part: Part, w: Float, h: Float): String {
        val name = when (part) {
            Part.DOT -> "Dot"
            Part.HOME -> "Casa"
            Part.SETTINGS -> "Ajustes"
            else -> if (data.refreshing) "Actualizando…" else "Actualizar"
        }
        val buttonHeight = min(42f, h * .8f)
        val glyphSize = min(buttonHeight * .57f, 21f)
        val textSize = min(15f, buttonHeight * .5f)
        brush.textSize = textSize * scale
        brush.typeface = Typeface.create(Typeface.DEFAULT, 620, false)
        val tw = brush.measureText(name)
        val showName = tw + glyphSize + 19f <= w
        val content = glyphSize + if (showName) 7f + tw else 0f
        val bw = min(w, maxOf(content + 29f, buttonHeight))
        val x = (w - bw) / 2f
        val color = if (part == Part.DOT) onAccent else accent
        brush.color = if (part == Part.DOT) accent else ColorUtils.setAlphaComponent(accent, 40)
        canvas.drawRoundRect(x, (h - buttonHeight) / 2f, x + bw, (h + buttonHeight) / 2f,
            buttonHeight / 2f, buttonHeight / 2f, brush)
        val left = (w - content) / 2
        StudioCharts.icon(canvas, part, left, h / 2, glyphSize, color)
        if (showName) label(name, left + glyphSize + 7f, h / 2, tw + 1f, textSize, color, 630)
        return when (part) {
            Part.DOT -> "Abrir Dot en ChatGPT"
            Part.HOME -> "Abrir Home Assistant"
            Part.SETTINGS -> "Configurar widget"
            else -> name
        }
    }
}
