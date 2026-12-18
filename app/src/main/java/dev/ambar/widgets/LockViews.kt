package dev.ambar.widgets

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import androidx.core.net.toUri
import androidx.core.graphics.createBitmap
import androidx.core.graphics.withClip
import android.util.TypedValue
import android.view.View
import android.widget.RemoteViews
import androidx.core.graphics.ColorUtils
import dev.ambar.widgets.accessories.AccessoryLevel
import dev.ambar.widgets.agenda.Agenda
import dev.ambar.widgets.agenda.LockAgenda
import dev.ambar.widgets.agenda.LockDay
import dev.ambar.widgets.agenda.LockRow
import dev.ambar.widgets.weather.WeatherActivity
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.*

/** Both pieces use host-native text, so the clock ticks and the list moves while Ámbar sleeps. */
internal object LockViews {
    private val ivory = 0xfffcf8ee.toInt()
    private val mist = 0xffd8e1e2.toInt()
    private val navy = 0xff102b37.toInt()
    private val daily = DateTimeFormatter.ofPattern("EEEE, d 'de' MMMM", spanish)
    private val brief = DateTimeFormatter.ofPattern("EEE, d MMM", spanish)

    fun render(c: Context, model: CardData, width: Float, height: Float, now: Long = System.currentTimeMillis(),
               day: LockDay? = null, devices: List<AccessoryLevel> = emptyList(), page: Int = 0): RemoteViews {
        val style = model.instance.style
        if (model.instance.kind == Kind.LOCK_CLOCK) return clock(c, model, width, height, now)
        val zone = ZoneId.systemDefault()
        val at = if (model.preview) model.today.atTime(14, 25).atZone(zone).toInstant().toEpochMilli() else now
        val agenda = day ?: LockAgenda.build(model.dayAppointments(), at, zone)
        val rows = if (model.granted && !model.error) agenda.allDay + agenda.timed else emptyList()
        return LockList(c, model, width, height).build(rows,
            if (style.details) devices.filter { it.percent in 0..100 } else emptyList(), page)
    }

    private fun RemoteViews.show(id: Int, visible: Boolean) =
        setViewVisibility(id, if (visible) View.VISIBLE else View.GONE)
    private fun RemoteViews.font(id: Int, size: Float) = setTextViewTextSize(id, TypedValue.COMPLEX_UNIT_DIP, size)
    private fun RemoteViews.high(id: Int, size: Float) = setViewLayoutHeight(id, size, TypedValue.COMPLEX_UNIT_DIP)
    private fun RemoteViews.wide(id: Int, size: Float) = setViewLayoutWidth(id, size, TypedValue.COMPLEX_UNIT_DIP)
    private fun Context.px(dp: Float) = (dp * resources.displayMetrics.density).roundToInt()
    private fun action(c: Context, id: Int, intent: Intent) = PendingIntent.getActivity(c, id, intent,
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    private fun panel(width: Float, height: Float, opacity: Int, accent: Int): Bitmap {
        val w = width.roundToInt().coerceIn(1, 900)
        val h = height.roundToInt().coerceIn(1, 500)
        val result = createBitmap(w, h)
        if (opacity == 0) return result
        val canvas = Canvas(result)
        val alpha = (255 * opacity / 100).coerceIn(0, 255)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        val radius = minOf(22f, h * .22f)
        val tone = ColorUtils.blendARGB(0xff10212a.toInt(), accent, .062f)
        p.shader = LinearGradient(0f, 0f, w*.77f, h.toFloat(), ColorUtils.setAlphaComponent(tone,alpha),
            Color.argb(alpha, 12, 24, 31), Shader.TileMode.CLAMP)
        canvas.drawRoundRect(0f,0f,w.toFloat(),h.toFloat(),radius,radius,p)
        p.shader = null
        p.style = Paint.Style.STROKE
        p.strokeWidth = .7f
        p.color = Color.argb(alpha / 5, 245, 239, 216)
        canvas.drawRoundRect(.5f,.5f,w-.5f,h-.5f,radius,radius,p)
        return result
    }

    private fun clock(c: Context, model: CardData, w: Float, h: Float, now: Long): RemoteViews {
        val item = model.instance
        val s = item.style
        val weather = model.localWeather
        val ready = weather.available && (model.preview || weather.fresh(now))
        val wide = w >= 460 && s.showClock
        val space = minOf(w / 330, h / 108, 1.28f).coerceAtLeast(.58f)
        val color = if (s.darkInk) navy else ivory
        val key = if (s.darkInk) ColorUtils.blendARGB(s.accent, navy, .60f) else s.accent
        val pad = c.px(if (s.opacity == 0) 4f else 14f)
        val date = model.today
        val content = (w - 2*pad/c.resources.displayMetrics.density - 1f).coerceAtLeast(1f)
        val timeSize = minOf((if (wide) .157f else .234f) * w, h * (if (wide) .8f else .69f), 105f)
        val maxTime = content * (if (wide) .197f else .262f)
        val label = (if (content >= 309) daily else brief).format(date).replace(".", "").uppercase(spanish)
        val place = if (ready) weather.place else "Sin previsión"
        val sky = if (ready) weather.sky else if (weather.available) "Caducada" else weather.problem
        val temp = if (ready) "${weather.degrees!!.roundToInt()}°" else "—"
        return RemoteViews(c.packageName, R.layout.lock_clock).apply {
            setImageViewBitmap(R.id.lock_back, panel(w, h, s.opacity, s.accent))
            setViewPadding(R.id.lock_header, pad, 0, pad, 0)
            show(R.id.lock_time, s.showClock)
            show(R.id.lock_time_group, s.showClock)
            show(R.id.lock_date, !wide)
            show(R.id.lock_date_wide, wide)
            show(R.id.lock_rule, s.showClock)
            font(R.id.lock_time, minOf(maxTime, timeSize * s.scale.coerceAtMost(1.05f)))
            setTextColor(R.id.lock_time, color)
            setTextViewText(R.id.lock_date, label)
            font(R.id.lock_date, minOf(11.25f * space * s.scale, w * .033f))
            setTextColor(R.id.lock_date, color)
            setViewPadding(R.id.lock_date, c.px(4f),0,0,0)
            setTextViewText(R.id.lock_date_wide, daily.format(date).replaceFirstChar { it.uppercase() }.replace(", ", "\n"))
            font(R.id.lock_date_wide, minOf(17f * space * s.scale, w * .030f))
            setTextColor(R.id.lock_date_wide, color)
            high(R.id.lock_rule, h*.49f)
            setInt(R.id.lock_rule, "setBackgroundColor", ColorUtils.setAlphaComponent(color, 90))
            val icon = (if (w < 250) 21f else 27f) * space
            wide(R.id.lock_icon, icon)
            high(R.id.lock_icon, icon)
            setImageViewBitmap(R.id.lock_icon, weatherIcon(if (ready) weather.sky else "", key))
            setTextViewText(R.id.lock_temp, temp)
            font(R.id.lock_temp, 27f * space * s.scale)
            setTextColor(R.id.lock_temp, color)
            setTextViewText(R.id.lock_place, place)
            font(R.id.lock_place, 14f * space * s.scale)
            setTextColor(R.id.lock_place, color)
            setTextViewText(R.id.lock_sky, sky)
            font(R.id.lock_sky, 11.6f * space * s.scale)
            setTextColor(R.id.lock_sky, ColorUtils.setAlphaComponent(color, 226))
            show(R.id.lock_sky, (s.details || !ready) && h >= 72f)
            setContentDescription(R.id.lock_weather, "$place · $temp · $sky")
            if (!model.preview) {
                setOnClickPendingIntent(R.id.lock_time_group, action(c, item.id, Links.clock(c)))
                setOnClickPendingIntent(R.id.lock_date_wide, action(c, item.id, Agenda.open(c,date)))
                setOnClickPendingIntent(R.id.lock_weather, action(c, item.id, WeatherActivity.intent(c)))
            }
        }
    }

    private fun weatherIcon(sky: String, tint: Int): Bitmap {
        val result = createBitmap(132,132)
        val g = Canvas(result).apply { scale(4f,4f) }
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = tint
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            strokeWidth = 2.05f
        }
        fun line(x: Float, y: Float, u: Float, v: Float) = g.drawLine(x, y, u, v, p)
        fun sun(x: Float, y: Float, r: Float, rays: IntRange) {
            g.drawCircle(x,y,r,p)
            for (i in rays) {
                val angle = i * Math.PI / 4.0
                val dx = cos(angle).toFloat()
                val dy = sin(angle).toFloat()
                line(x+dx*(r+3),y+dy*(r+3),x+dx*(r+5.5f),y+dy*(r+5.5f))
            }
        }
        when (sky) {
            "" -> { g.drawCircle(16f,16f,12f,p); line(16f,10f,16f,17f); line(16f,22f,16f,22.2f) }
            "Despejado" -> sun(16f,16f,8f,0..7)
            "Niebla" -> for (i in 0..3) line(4f+(i%2)*4,9f+i*5,25f+(i%2)*4,9f+i*5)
            else -> {
                if (sky == "Nubes y claros") {
                    g.withClip(0f,0f,33f,11.8f) { sun(11f,12f,5.4f,4..8) }
                    g.translate(0f,5f)
                }
                if (sky == "Nublado") g.translate(0f,2f)
                val cloud = Path().apply {
                    moveTo(9f,22f)
                    cubicTo(1f,22f,1f,11f,9f,11f)
                    cubicTo(11f,2.4f,23f,3.8f,24f,13f)
                    cubicTo(32f,12f,33f,22f,25f,22f)
                    close()
                }
                g.drawPath(cloud,p)
                when (sky) {
                    "Nieve" -> for (i in 0..2) g.drawCircle(10f+i*7,27f,.8f,p)
                    "Lluvia","Llovizna","Chubascos" -> for (i in 0..2) line(11f+i*6,25.5f,9f+i*6,29f)
                    "Tormenta" -> { line(18f,23f,14f,27f); line(14f,27f,19f,27f); line(19f,27f,16f,31f) }
                }
            }
        }
        return result
    }

    private class LockList(val c: Context, val model: CardData, val w: Float, val h: Float) {
        private val item = model.instance
        private val s = item.style
        private val unit = (w / 320).coerceIn(.75f,1.15f)
        private val textScale = s.scale * unit
        private val inset = (w * .052f).coerceIn(8f,22f)
        private val band = min(38f * unit, h * .30f)
        private val pad = min(10f, h * .055f)
        private val batteryH = 27f * unit

        fun build(rows: List<LockRow>, levels: List<AccessoryLevel>, requestedPage: Int): RemoteViews {
            val footRows = minOf((levels.size + 1) / 2, ((h - band - pad*2 - 35*unit) / batteryH).toInt().coerceAtLeast(0))
            val room = (h - band - pad*2 - footRows * batteryH - 2).coerceAtLeast(1f)
            val capacity = (room / (37.5f * textScale)).toInt().coerceAtLeast(1)
            val rowH = minOf(room / capacity, 48f * textScale)
            val visible = minOf(capacity, rows.size.coerceAtLeast(1))
            val panelHeight = minOf(h, band + pad*2 + 2 + visible * rowH + footRows*batteryH)
            val overflow = rows.size > capacity
            val paging = overflow && (s.pageButtons || rows.size > 30 || model.preview)
            val pageCount = (rows.size + capacity - 1) / capacity
            val page = if (paging) requestedPage.coerceIn(0, pageCount-1) else 0
            val list = overflow && !paging
            val id = item.id
            return RemoteViews(c.packageName, R.layout.lock_agenda).apply {
                high(R.id.lock_panel, panelHeight)
                setImageViewBitmap(R.id.lock_back, panel(w, panelHeight, s.opacity, s.accent))
                setViewPadding(R.id.lock_body, c.px(inset), c.px(pad), c.px(inset), c.px(pad))
                high(R.id.lock_strip, band)
                setTextViewText(R.id.lock_today, "HOY")
                font(R.id.lock_today, 12.6f * textScale)
                setTextColor(R.id.lock_today, s.accent)
                setTextViewText(R.id.lock_count, when {
                    paging -> "${page+1} / $pageCount"
                    rows.isEmpty() -> ""
                    rows.any { it.ongoing && !it.event.allDay } -> "En curso"
                    rows.size == 1 -> "1 cita"
                    else -> "${rows.size} citas"
                })
                font(R.id.lock_count, 12.5f * textScale)
                setContentDescription(R.id.lock_strip,"Abrir calendario de hoy")
                if (!model.preview) setOnClickPendingIntent(R.id.lock_strip, action(c, id,
                    if (model.granted) Agenda.open(c,model.today) else Links.settings(c,id)))
                show(R.id.lock_prev, paging)
                show(R.id.lock_next, paging)
                if (paging && !model.preview) {
                    setContentDescription(R.id.lock_prev,"Citas anteriores")
                    setContentDescription(R.id.lock_next,"Citas siguientes")
                    setOnClickPendingIntent(R.id.lock_prev,turn((page + pageCount - 1) % pageCount))
                    setOnClickPendingIntent(R.id.lock_next,turn((page + 1) % pageCount))
                }
                show(R.id.lock_empty, rows.isEmpty())
                if (rows.isEmpty()) {
                    setTextViewText(R.id.lock_empty, when {
                        !model.granted -> "Permite leer el calendario"
                        model.error -> "Agenda no disponible"
                        else -> "Sin más citas hoy"
                    })
                    font(R.id.lock_empty, 14f*textScale)
                    if (!model.preview) setOnClickPendingIntent(R.id.lock_empty,action(c,id,
                        if (model.granted) Agenda.open(c,model.today) else Links.settings(c,id)))
                }
                removeAllViews(R.id.lock_static)
                show(R.id.lock_static, rows.isNotEmpty() && !list)
                show(R.id.lock_list, list)
                if (list) {
                    val collection = RemoteViews.RemoteCollectionItems.Builder().setViewTypeCount(1).setHasStableIds(true)
                    val template = Intent(c,EventActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    setPendingIntentTemplate(R.id.lock_list,PendingIntent.getActivity(c,id,template,
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE))
                    for (r in rows) {
                        val e = r.event
                        collection.addItem(e.id xor e.start.rotateLeft(21) xor e.end.rotateLeft(42),row(r,rowH,true))
                    }
                    setRemoteAdapter(R.id.lock_list,collection.build())
                    setScrollPosition(R.id.lock_list, 0)
                } else {
                    rows.drop(page*capacity).take(capacity).forEach {
                        addView(R.id.lock_static, row(it,rowH,false))
                    }
                }
                removeAllViews(R.id.lock_accessories)
                show(R.id.lock_accessories, footRows > 0)
                repeat(footRows) { i ->
                    addView(R.id.lock_accessories, batteryRow(levels[i*2], levels.getOrNull(i*2+1)))
                }
            }
        }

        private fun turn(page: Int): PendingIntent {
            val intent = Intent(c,LockAction::class.java).setAction("lock.page")
                .setData("ambar://lock/${item.id}/$page".toUri())
                .putExtra("widget",item.id).putExtra("page",page)
            return PendingIntent.getBroadcast(c,item.id,intent,PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        }

        private fun row(r: LockRow, height: Float, inList: Boolean): RemoteViews {
            val e = r.event
            val place = if (s.titles && s.details) e.place.replace(Regex("\\s+")," ").trim().take(240) else ""
            val title = if (s.titles) r.title.take(512) else "Ocupado"
            val extra = place.isNotEmpty() && height >= 31f * textScale
            val largeTime = r.time.length > 12
            val time = if (largeTime) r.time.replace("–", "–\n") else r.time
            val tint = when {
                r.highlighted -> s.accent
                e.allDay -> 0xff95d4c6.toInt()
                else -> ColorUtils.blendARGB(e.color or Color.BLACK,ivory,.40f)
            }
            return RemoteViews(c.packageName, R.layout.lock_row).apply {
                high(R.id.lock_row_time,height)
                wide(R.id.lock_row_time,minOf(99f * textScale, w * .335f))
                setTextViewText(R.id.lock_row_time,time)
                setInt(R.id.lock_row_time,"setMaxLines", if (largeTime) 2 else 1)
                font(R.id.lock_row_time, minOf((if (largeTime) 10.6f else 13.2f)*textScale,w*.048f))
                setTextColor(R.id.lock_row_time, if (r.highlighted || e.allDay) tint else mist)
                high(R.id.lock_row_bar,minOf(height*.53f,25f))
                val marker = createBitmap(10,70)
                Canvas(marker).drawRoundRect(0f,0f,10f,70f,5f,5f,Paint(Paint.ANTI_ALIAS_FLAG).apply {color=tint})
                setImageViewBitmap(R.id.lock_row_bar, marker)
                setViewPadding(R.id.lock_row_body,c.px(10*unit),0,0,0)
                setTextViewText(R.id.lock_row_title,title)
                setTextColor(R.id.lock_row_title, if (r.highlighted) s.accent else ivory)
                setInt(R.id.lock_row_title, "setMaxLines", if (extra || height < 36*textScale) 1 else 2)
                font(R.id.lock_row_title, 14.6f * textScale)
                show(R.id.lock_row_place,extra)
                setTextViewText(R.id.lock_row_place, place)
                font(R.id.lock_row_place,11.4f*textScale)
                setContentDescription(R.id.lock_row, listOf(r.time,title,place).filter(String::isNotEmpty).joinToString(", "))
                if (!model.preview) {
                    val intent = Intent().putExtra("eventId",e.id).putExtra("begin",e.start)
                        .putExtra("end",e.end).putExtra("allDay",e.allDay)
                    if (inList) setOnClickFillInIntent(R.id.lock_row,intent)
                    else {
                        intent.setClass(c,EventActivity::class.java).setAction("lock.event")
                            .setData("ambar://event/${item.id}/${e.id}/${e.start}".toUri())
                        setOnClickPendingIntent(R.id.lock_row,action(c,item.id,intent))
                    }
                }
            }
        }

        private fun batteryRow(a: AccessoryLevel,b: AccessoryLevel?) =
            RemoteViews(c.packageName,R.layout.lock_accessory).apply {
                high(R.id.lock_devices, batteryH)
                fun bind(icon: Int, label: Int, level: AccessoryLevel) {
                    val pct = level.percent
                    val image = createBitmap(88,56)
                    val canvas = Canvas(image)
                    val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color=mist; strokeWidth=5f; style=Paint.Style.STROKE }
                    canvas.drawRoundRect(3f,7f,75f,49f,9f,9f,p)
                    p.style=Paint.Style.FILL
                    canvas.drawRoundRect(80f,20f,87f,36f,3f,3f,p)
                    p.color=if (pct <= 15) 0xffffa487.toInt() else s.accent
                    if (pct>0) canvas.drawRoundRect(10f,14f,10f+.58f*pct,42f,4f,4f,p)
                    setImageViewBitmap(icon,image)
                    val max = ((w-(if (b==null) 102 else 152))/(if (b==null) 8 else 15)).toInt().coerceIn(3,30)
                    val name = level.name.let { if (it.length>max) it.take(max-1)+"…" else it }
                    setTextViewText(label,"$name  $pct %")
                    setContentDescription(label,"${level.name} · $pct %")
                    font(label,12f * textScale)
                }
                bind(R.id.lock_battery, R.id.lock_battery_text,a)
                show(R.id.lock_battery2,b!=null)
                show(R.id.lock_battery_text2,b!=null)
                if (b!=null) bind(R.id.lock_battery2, R.id.lock_battery_text2,b)
            }
    }
}
