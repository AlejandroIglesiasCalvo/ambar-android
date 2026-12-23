package dev.ambar.widgets

import dev.ambar.widgets.studio.StudioRuntime
import dev.ambar.widgets.studio.StudioDrawing
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import dev.ambar.widgets.weather.WeatherActivity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.text.TextPaint
import android.text.TextUtils
import android.text.format.DateFormat
import android.util.TypedValue.COMPLEX_UNIT_PX
import android.view.View
import android.widget.RemoteViews
import androidx.core.graphics.ColorUtils
import dev.ambar.widgets.agenda.Agenda
import dev.ambar.widgets.agenda.CalendarBand
import dev.ambar.widgets.agenda.calendarBands
import dev.ambar.widgets.agenda.Appointment
import dev.ambar.widgets.agenda.monthMarkers
import dev.ambar.widgets.agenda.monthlyDots
import dev.ambar.widgets.home.HomeSnapshot
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Date
import kotlin.math.min
import kotlin.math.roundToInt

internal fun freshness(context: Context, data: HomeSnapshot): String {
    if (data.updated == 0L) return "Sin lecturas"
    val now = System.currentTimeMillis()
    val stale = data.stale || now - data.updated > 45 * 60_000 || data.updated > now + 60_000
    val date = Instant.ofEpochMilli(data.updated).atZone(ZoneId.systemDefault())
    val prefix = if (date.toLocalDate() == LocalDate.now()) "" else date.format(DateTimeFormatter.ofPattern("d MMM · ", spanish))
    val clock = DateFormat.getTimeFormat(context).format(Date(data.updated))
    return (when {
        stale -> "Sin actualizar · "
        data.partial -> "Lectura parcial · "
        else -> "Actualizado · "
    }) + prefix + clock
}

internal object WidgetDrawing {
    private val dimensions = mapOf(
        Kind.CUSTOM to (313f to 166f),
        Kind.TODAY to (313f to 166f), Kind.MONTH to (371f to 451f), Kind.CLOCK to (211f to 137f),
        Kind.HOME to (211f to 294f), Kind.WEATHER to (313f to 166f),
        Kind.LOCK_CLOCK to (328f to 117f), Kind.LOCK_AGENDA to (328f to 190f)
    )
    fun preview(c: Context, kind: Kind): RemoteViews {
        val (w, h) = dimensions.getValue(kind)
        return render(c, CardData.sample(kind), w, h)
    }
    fun render(context: Context, data: CardData, widthDp: Float, heightDp: Float): RemoteViews {
        val kind = data.instance.kind
        val (w, h) = dimensions.getValue(kind)
        val density = context.resources.displayMetrics.density
        val width = ((widthDp.takeIf { it.isFinite() && it >= 60 } ?: w) * density).roundToInt()
        val height = ((heightDp.takeIf { it.isFinite() && it >= 48 } ?: h) * density).roundToInt()
        val design = if (data.preview && kind != Kind.CUSTOM) null else StudioRuntime.design(context, data.instance)
        if (design != null) return StudioDrawing.render(context, design, data, width / density, height / density)
        val (rw, rh) = when (kind) {
            Kind.CUSTOM -> error("Falta la plantilla")
            Kind.TODAY -> 497f to 228f
            Kind.WEATHER -> 497f to if (height < width * .28f) 104f else 166f
            Kind.MONTH -> 518f to 624f
            Kind.CLOCK -> 307f to 188f
            Kind.HOME -> if (height >= width * 1.44f && data.instance.style.details) 440f to 680f else 307f to 415f
            Kind.LOCK_CLOCK, Kind.LOCK_AGENDA -> return LockViews.render(context, data, width / density, height / density)
        }
        return Panel(context, data, width, height, rw, rh).render()
    }
}

/**
 * Glance owns sizing and widget lifetime. Draw the calendar and its type at the exact
 * host size, with a matching set of accessible Android click targets. The clock itself
 * is a pair of TextClock views so the launcher handles time changes without polling.
 */
private class Panel(
    val c: Context, val model: CardData, val width: Int, val height: Int, val w: Float, val h: Float
) {
    private val item = model.instance
    private val style = item.style
    private val date = model.selected
    private val ink = 0xfff7f5ef.toInt()
    private val muted = 0xffc2c1bd.toInt()
    private val faded = 0xff929291.toInt()
    private val line = 0x25ffffff
    private val accent = style.accent
    private val dark = 0xff21190e.toInt()
    private val sx = width / w
    // Keep the bottom of the launcher's two-row cell clear of the wallpaper illustration.
    // The full-size transparent bitmap keeps One UI's touch coordinates aligned.
    private val sy = if (item.kind == Kind.WEATHER) min(height / h, sx) else height / h
    private val paintedHeight = sy * h
    private val unit = min(sx, sy)
    // Keep the bitmap below 6 MiB even when stretched across a large unfolded screen.
    private val ratio = min(1.0, kotlin.math.sqrt(1_500_000.0 / (width.toDouble() * height))).toFloat()
    private val bitmap = Bitmap.createBitmap((width*ratio).roundToInt(), (height*ratio).roundToInt(), Bitmap.Config.ARGB_8888)
    private val canvas = Canvas(bitmap).apply { scale(ratio, ratio) }
    private val p = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG)
    private val rv = RemoteViews(c.packageName, R.layout.card)
    private var serial = 0

    fun render(): RemoteViews {
        val alpha = (255 * style.opacity / 100).coerceIn(0,255)
        p.shader = LinearGradient(0f,0f,width*.7f,paintedHeight*.82f,
            Color.argb(alpha, 49, 48, 47), Color.argb(alpha, 27, 29, 31), Shader.TileMode.CLAMP)
        canvas.drawRoundRect(0f,0f,width.toFloat(),paintedHeight,37*unit,37*unit,p)
        p.shader = null
        p.color = 0x25ffffff
        p.style = Paint.Style.STROKE
        p.strokeWidth = unit
        canvas.drawRoundRect(1f, 1f, width-1f, paintedHeight-1f, 37*unit, 37*unit, p)
        p.style = Paint.Style.FILL
        rv.removeAllViews(R.id.targets)
        rv.setViewVisibility(R.id.clockline, View.GONE)
        rv.setViewVisibility(R.id.day_list, View.GONE)
        when (item.kind) {
            Kind.CUSTOM -> error("Use StudioDrawing")
            Kind.LOCK_CLOCK, Kind.LOCK_AGENDA -> error("Use LockViews")
            Kind.TODAY -> today()
            Kind.MONTH -> month()
            Kind.CLOCK -> clock()
            Kind.HOME -> house()
            Kind.WEATHER -> weather()
        }
        rv.setImageViewBitmap(R.id.surface, bitmap)
        return rv
    }

    private fun text(s: String, x: Float, y: Float, size: Float, color: Int = ink, weight: Int = 500,
                     max: Float = w - x, align: Paint.Align = Paint.Align.LEFT, shrink: Boolean = false): Float {
        p.color = color
        p.textSize = size * unit * style.scale
        p.typeface = Typeface.create(Typeface.DEFAULT, weight, false)
        p.textAlign = align
        p.letterSpacing = if (size >= 24f) -.027f else -.014f
        val clean = s.replace('\n',' ').replace('\r',' ')
        if (shrink && p.measureText(clean) > max*sx) {
            p.textSize *= (max*sx/p.measureText(clean)).coerceAtLeast(.76f)
        }
        val visible = TextUtils.ellipsize(clean,p,max*sx,TextUtils.TruncateAt.END).toString()
        if (style.opacity < 85 && color != dark) p.setShadowLayer(1.7f * unit, 0f, .8f * unit, 0x66000000)
        canvas.drawText(visible, x*sx, y*sy-(p.ascent()+p.descent())*.5f, p)
        p.clearShadowLayer()
        return p.measureText(visible)/sx
    }
    private fun center(s: String,x: Float,y: Float,size: Float,color: Int=ink,weight: Int=500,max: Float=w) =
        text(s,x,y,size,color,weight,max,Paint.Align.CENTER,true)
    private fun right(s: String,x: Float,y: Float,size: Float,color: Int=muted,max: Float=w) =
        text(s,x,y,size,color,460,max,Paint.Align.RIGHT,true)
    private fun round(x: Float,y: Float,ww: Float,hh: Float,r: Float, color: Int) {
        p.color=color
        canvas.drawRoundRect(x*sx,y*sy,(x+ww)*sx,(y+hh)*sy,r*unit,r*unit,p)
    }
    private fun circle(x: Float,y: Float,r: Float,color: Int) {
        p.color=color
        canvas.drawCircle(x*sx,y*sy,r*unit,p)
    }
    private fun stroke(x: Float,y: Float,x2: Float,y2: Float,color: Int=line,sw: Float=1.2f) {
        p.color=color
        p.strokeWidth=sw*unit
        p.strokeCap=Paint.Cap.ROUND
        canvas.drawLine(x*sx,y*sy,x2*sx,y2*sy,p)
    }
    private fun glyph(name: String,x: Float,y: Float,size: Float,color: Int=accent) {
        val radius = size*unit/24
        val save = canvas.save()
        canvas.translate(x*sx-12*radius, y*sy-12*radius)
        canvas.scale(radius,radius)
        p.color=color
        p.style=Paint.Style.STROKE
        p.strokeJoin=Paint.Join.ROUND
        p.strokeCap=Paint.Cap.ROUND
        p.strokeWidth=if (name=="voice") 2.45f else 1.8f
        fun l(a: Float,b: Float,d: Float,e: Float) = canvas.drawLine(a,b,d,e,p)
        fun path(vararg points: Int) {
            val shape = Path()
            shape.moveTo(points[0].toFloat(),points[1].toFloat())
            for (i in 2 until points.size step 2) shape.lineTo(points[i].toFloat(),points[i+1].toFloat())
            canvas.drawPath(shape,p)
        }
        when(name) {
            "plus" -> { path(12,5,12,19);path(5,12,19,12) }
            "prev" -> path(15,6,9,12,15,18)
            "next" -> path(9,6,15,12,9,18)
            "voice" -> listOf(2f,6f,9f,5.5f,2.5f).forEachIndexed { index, length ->
                val pos=3f+index*4.5f
                l(pos,12-length,pos,12+length)
            }
            "home" -> path(3,10,12,2,21,10,21,21,15,21,15,13,9,13,9,21,3,21,3,10)
            "refresh" -> {
                canvas.drawArc(RectF(3.5f,3.5f,20.5f,20.5f),204f,134f,false,p)
                path(20,4,20,9,15,9)
                canvas.drawArc(RectF(3.5f,3.5f,20.5f,20.5f),24f,134f,false,p)
                path(4,20,4,15,9,15)
            }
            "bolt" -> path(14,2,3,14,11,14,10,22,21,10,13,10,14,2)
            "chart" -> {path(5,20,5,13);path(12,20,12,4);path(19,20,19,9)}
            "bell" -> {
                val bell=Path().apply { moveTo(4f,18f);quadTo(6f,16f,6f,10f)
                    cubicTo(6f,1f,18f,1f,18f,10f);quadTo(18f,16f,20f,18f);close() }
                canvas.drawPath(bell,p)
                path(10,21,14,21)
            }
            "counter" -> {
                path(9,4,6,20);path(18,4,15,20)
                path(4,9,21,9);path(3,15,20,15)
            }
            "mop" -> {
                canvas.drawCircle(12f,12f,9.3f,p);canvas.drawCircle(12f,8f,2.25f,p)
                path(10,14,14,14);path(6,18,18,18)
            }
            "sun","cloud","rain" -> {
                if (name=="sun") {
                    canvas.drawCircle(12f,12f,5f,p)
                    repeat(8) {path(12,2,12,4);canvas.rotate(45f,12f,12f)}
                } else {
                    if(name=="cloud") {
                        canvas.drawArc(RectF(9f,4f,18f,13f),197f,161f,false,p)
                        path(14,0,14,1);path(21,3,20,4);path(21,9,23,9);path(6,3,7,4)
                    }
                    val bottom=if(name=="rain") 16f else 20f
                    val cloud=Path().apply {moveTo(6f,bottom);cubicTo(-1f,bottom,1f,bottom-10,7f,bottom-10)
                        quadTo(11f,bottom-10,13f,bottom-6);cubicTo(21f,bottom-8,20f,bottom,15f,bottom);close()}
                    canvas.drawPath(cloud,p)
                    if(name=="rain"){path(7,19,6,21);path(12,19,11,21);path(17,19,16,21)}
                }
            }
        }
        canvas.restoreToCount(save)
        p.style=Paint.Style.FILL
    }

    private fun touch(x: Float, y: Float, ww: Float, hh: Float, label: String, intent: Intent, broadcast: Boolean=false) {
        if (model.preview) return
        val hit = RemoteViews(c.packageName, R.layout.touch)
        hit.setViewLayoutWidth(R.id.hit, ww*sx, COMPLEX_UNIT_PX)
        hit.setViewLayoutHeight(R.id.hit, hh*sy, COMPLEX_UNIT_PX)
        hit.setViewLayoutMargin(R.id.hit,RemoteViews.MARGIN_LEFT,x*sx,COMPLEX_UNIT_PX)
        hit.setViewLayoutMargin(R.id.hit,RemoteViews.MARGIN_TOP,y*sy,COMPLEX_UNIT_PX)
        val index = ++serial
        val requestCode = item.id*100 + index
        val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        val action = if (broadcast) PendingIntent.getBroadcast(c,requestCode,intent,flags)
            else PendingIntent.getActivity(c,requestCode,intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),flags)
        hit.setContentDescription(R.id.hit,label)
        hit.setOnClickPendingIntent(R.id.hit,action)
        rv.addView(R.id.targets,hit)
    }
    private fun command(action: String, date: LocalDate? = null) =
        Intent(c, WidgetAction::class.java).setAction(action).putExtra("widget",item.id)
            .addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
            .apply { if (date!=null) putExtra("day",date.toEpochDay()) }
    private fun select(x: Float,y: Float,ww: Float,hh: Float,label: String,day: LocalDate) =
        touch(x,y,ww,hh,label,command("select",day),true)
    private fun dot(x: Float,y: Float,ww: Float,hh: Float, hitPadding: Float = 0f) {
        val mix=ColorUtils.blendARGB(0xff222122.toInt(),accent,.21f)
        val tint=ColorUtils.blendARGB(accent,Color.WHITE,.23f)
        round(x,y,ww,hh,hh/2,mix)
        val cx=x+ww/2
        val cy=y+hh/2
        glyph("voice",cx-22,cy,24f,tint)
        center("Dot",cx+17,cy,21f,tint,640,46f)
        touch(x-hitPadding,y-hitPadding,ww+hitPadding*2,hh+hitPadding*2,"Abrir Dot en ChatGPT",Links.dot(c))
    }
    private fun String.cap() = replaceFirstChar { it.titlecase(spanish) }
    private fun dayName(d: LocalDate) = d.dayOfWeek.getDisplayName(TextStyle.FULL,spanish)
    private fun monthName(d: LocalDate) = d.month.getDisplayName(TextStyle.FULL,spanish)
    private fun markerColor(color: Int): Int {
        val opaque = color or 0xff000000.toInt()
        return if (ColorUtils.calculateLuminance(opaque) < .10)
            ColorUtils.blendARGB(opaque, Color.WHITE, .32f) else opaque
    }

    private fun dayCell(
        d: LocalDate, cx: Float, top: Float, cellW: Float, cellH: Float,
        week: Boolean, bands: List<CalendarBand> = emptyList(), lanes: Int = 0,
        events: List<Appointment> = model.events[d].orEmpty()
    ) {
        val active = d == date
        val today = d == model.today
        val small = week || cellH < 51f
        val cy = top + if (week) 38f else cellH * when (lanes) {
            0 -> .46f
            1 -> .405f
            else -> .35f
        }
        val dotsY = if (week) cy + 21f else top + cellH * .905f
        val r = min(if (small) 16.8f else 19.5f,
            if (lanes == 2) cellH * .295f * sy / unit else cellH * .35f * sy / unit)
        if (active) circle(cx,cy,r,accent)
        else if (today) {
            p.style=Paint.Style.STROKE
            p.strokeWidth=unit*1.65f
            circle(cx,cy,r,accent)
            p.style=Paint.Style.FILL
        }
        val color = when { active -> dark; today -> accent; !week && d.month != date.month -> faded; else -> ink }
        center(d.dayOfMonth.toString(),cx,cy,if (small) 20f else 22f,color,if(active) 720 else 520,32f)
        if (style.details) {
            val single = events.filterNot { e -> bands.any { it.appointment == e } }
            val dots = if (week) single.filterNot { it.dotOnly }.take(3) else monthlyDots(single)
            dots.forEachIndexed { index, event ->
                val color = markerColor(event.color)
                circle(cx + (index - (dots.size - 1) * .5f) * 8, dotsY,
                    if (event.dotOnly) 2.3f else 2.65f,
                    if (event.dotOnly) ColorUtils.setAlphaComponent(color, 175) else color)
            }
        }
        val visibleCount = events.count { !it.dotOnly }
        val count = if (model.granted) ", " + visibleCount + (if (visibleCount == 1) " cita" else " citas") else ""
        val daily = bands.count { it.appointment !in model.events[d].orEmpty() }
        val duration = (if (daily > 0) ", guardias consecutivas" else "") + when (bands.size - daily) {
            0 -> ""
            1 -> ", un evento de varios días"
            else -> ", ${bands.size - daily} eventos de varios días"
        }
        val label = (if(today) "Hoy, " else "") + dayName(d)+" "+d.dayOfMonth+" de "+monthName(d)+
            (if (active) ", seleccionado" else "") + count + duration
        select(cx-cellW/2, top, cellW, cellH, label, d)
    }

    private fun band(band: CalendarBand, top: Float, row: Float, cell: Float, lanes: Int) {
        // Extend continuations to the grid edge. Round endpoints mark the actual first and last day.
        val start = 21f + (band.firstColumn + if (band.continuesBefore) .015f else .24f) * cell
        val end = 21f + (band.lastColumn + if (band.continuesAfter) .985f else .76f) * cell
        val y = top + row * (if (lanes == 1) .765f else .69f + .105f * band.lane)
        val color = markerColor(band.appointment.color)
        val thickness = if (lanes == 1) 3.8f else 2.9f
        stroke(start, y, end, y, color, thickness)
        if (!band.continuesBefore) circle(start, y, thickness * .74f, color)
        if (!band.continuesAfter) circle(end, y, thickness * .74f, color)
    }

    private fun today() {
        val label = (if (model.preview) "Ejemplo · " else dayName(date).cap()+", ")+date.dayOfMonth+" "+monthName(date).take(3)+"."
        text(label,25f,35f,25f,ink,680,278f,shrink=true)
        touch(8f,5f,294f,55f,"Abrir calendario, "+label,Agenda.open(c,date))
        glyph("plus",337f,35f,27f,ink)
        touch(306f,5f,61f,55f,"Crear cita",Agenda.create(c,date))
        dot(372f,13f,107f,44f)
        val start = CalendarRange.of(date,false).first
        val cell = (w-30)/7f
        for(i in 0..6) {
            val day=start.plusDays(i.toLong())
            val cx=15f+(i+.5f)*cell
            center("LMXJVSD"[i].toString(),cx,71f,15f,if(date==day) accent else muted,570)
            dayCell(day,cx,60f,cell,68f,week = true)
        }
        stroke(23f,130f,474f,130f)
        agenda(25f,154f,37f,2)
    }
    private fun month() {
        val density = c.resources.displayMetrics.density
        val inner = item.innerMonth ?: isInnerMonth((width / density).roundToInt(), (height / density).roundToInt())
        val month = monthName(date).cap()
        val todayAction = command(WidgetAction.RETURN_TODAY)
        if (inner) {
            text(month,28f,37f,32f,ink,680,158f,shrink=true)
            val week = date.get(java.time.temporal.IsoFields.WEEK_OF_WEEK_BASED_YEAR)
            text("${date.year}  ·  Semana $week",29f,68f,17.5f,muted,495,157f,shrink=true)
            dot(198f,24f,102f,46f,7f)
        } else {
            val mw=text(month,28f,47f,31f,ink,680,181f,shrink=true)
            text(date.year.toString(),38f+mw,48f,26f,muted,430,81f,shrink=true)
        }
        touch(10f,5f,if (inner) 179f else 296f,81f,"$month ${date.year}, volver a hoy",todayAction,true)
        // Keep the tap area larger than the visible pill, clear of Dot and both arrows.
        round(314f,25f,70f,44f,22f,ColorUtils.blendARGB(0xff222122.toInt(),accent,.21f))
        center("Hoy",349f,47f,20f,ColorUtils.blendARGB(accent,Color.WHITE,.23f),650,58f)
        touch(309f,8f,80f,70f,"Volver a hoy",todayAction,true)
        glyph("prev",421f,48f,26f,ink)
        select(390f,8f,56f,66f,"Mes anterior",CalendarRange.shift(date,-1))
        glyph("next",472f,48f,26f,ink)
        select(446f,8f,62f,66f,"Mes siguiente",CalendarRange.shift(date,1))
        val days=CalendarRange.of(date,true)
        val cell=(w-42f)/7f
        val gridHeight = if (inner) 262f else 298f
        val row = gridHeight / days.rows
        for(i in 0..6) center("LMXJVSD"[i].toString(),21+(i+.5f)*cell,99f,16f,muted,500)
        val markers = if (style.details) monthMarkers(model.events) else model.events
        val bands = if (style.details) calendarBands(days.first, days.rows, markers) else emptyList()
        for (week in 0 until days.rows) {
            val segments = bands.filter { it.week == week }
            val lanes = (segments.maxOfOrNull { it.lane } ?: -1) + 1
            val top = 115f + week * row
            for (column in 0..6) {
                val day = days.first.plusDays(week * 7L + column)
                val visible = segments.filter { column in it.firstColumn..it.lastColumn }
                dayCell(day, 21 + (column + .5f) * cell, top, cell, row, false, visible, lanes, markers[day].orEmpty())
            }
            segments.forEach { band(it, top, row, cell, lanes) }
        }
        val divider = 125f + gridHeight
        val heading = divider + 32f
        stroke(24f,divider,w-24,divider)
        val label = if (model.preview) "Agenda de ejemplo" else
            (if(date==model.today) "Hoy, "+dayName(date) else dayName(date).cap())+" "+date.dayOfMonth
        val events = model.dayAppointments()
        text(label,27f,heading,24f,ink,660,291f,shrink=true)
        val count = if (events.size == 1) "1 cita" else "${events.size} citas"
        if (model.granted && !model.error) right(count,425f,heading,17.5f,muted,102f)
        touch(9f,divider+2f,422f,57f,"Abrir calendario, $label",Agenda.open(c,date))
        circle(477f,heading,20f,0x12ffffff)
        glyph("plus",477f,heading,24f)
        touch(438f,divider+2f,69f,57f,"Crear cita",Agenda.create(c,date))
        val top = divider + 60f
        if (!model.granted || model.error || events.isEmpty() || model.preview) {
            // A re-used view must also forget its old rows when access is revoked.
            if (!model.preview) rv.setRemoteAdapter(R.id.day_list,
                RemoteViews.RemoteCollectionItems.Builder().setViewTypeCount(1).build())
            // The picker and the in-app thumbnail are static, not widget hosts.
            agenda(27f,top+20f,40f,if (inner) 4 else 3)
        } else {
            val available = h - top - 15f
            bindDayList(c,rv,model,events,sx,sy,unit,top,available,available / (if (inner) 4 else 3),::markerColor)
        }
    }
    private fun agenda(x: Float,y: Float,step: Float,limit: Int) {
        val events=model.upcoming(limit)
        if (!model.granted || model.error || events.isEmpty()) {
            val label=when {
                !model.granted -> "Permitir acceso al calendario"
                model.error -> "Calendario no disponible"
                date==model.today && item.kind == Kind.MONTH -> "Sin citas para hoy"
                date==model.today -> "Sin más citas para hoy"
                else -> "Sin citas para este día"
            }
            text(label,x,y+5,19f,if (model.granted) muted else accent,510,w-2*x)
            touch(x,y-step/2,w-2*x,step*limit,label,
                if(!model.granted || model.error) Links.settings(c) else Agenda.create(c,date))
            return
        }
        for((i,entry) in events.withIndex()){
            val (eventDay, appointment) = entry
            val cy=y+i*step
            val label = if (item.kind == Kind.MONTH) appointment.allDayRange() ?: appointment.time(c, eventDay)
                else appointment.time(c, eventDay)
            val dayPrefix = when (eventDay) {
                date -> ""
                date.plusDays(1) -> "Mañana · "
                else -> dayName(eventDay).take(3).cap()+" "+eventDay.dayOfMonth+" · "
            }
            val title=dayPrefix + if(!style.titles) "Ocupado" else appointment.title.ifBlank { "Sin título" }
            text(label,x,cy,if(limit==2)19.7f else 19f,0xffd5d4d0.toInt(),480,103f,shrink=true)
            val color = markerColor(appointment.color)
            round(x+112f,cy-10.5f,5f,21f,3f,color)
            text(title,x+129f,cy,if(limit==2)21f else 20.5f,ink,555,w-2*x-129)
            touch(x-9,cy-step/2,w-2*x+18,step,"$label, $title",Agenda.detail(c,appointment))
        }
    }
    private fun clock() {
        rv.setViewVisibility(R.id.clockline, View.VISIBLE)
        rv.setViewLayoutHeight(R.id.clockline,101f*sy,COMPLEX_UNIT_PX)
        rv.setViewLayoutMargin(R.id.clockline,RemoteViews.MARGIN_TOP,4f*sy,COMPLEX_UNIT_PX)
        rv.setTextViewTextSize(R.id.hour,COMPLEX_UNIT_PX,65f*unit*style.scale.coerceAtMost(1.09f))
        rv.setTextViewTextSize(R.id.period,COMPLEX_UNIT_PX,21f*unit*style.scale)
        rv.setViewVisibility(R.id.period,if(DateFormat.is24HourFormat(c)) View.GONE else View.VISIBLE)
        touch(8f, 4f, 291f, 95f, "Abrir reloj", Links.clock(c))
        val label = model.today.format(DateTimeFormatter.ofPattern("EEE, d MMM", spanish)).cap()
        text(label, 23f, 133f, 21f, ink, 610, 142f, shrink = true)
        touch(4f, 103f, 165f, 66f, "Abrir calendario, $label", Agenda.open(c, model.today))
        dot(180f, 110f, 105f, 46f, 10f)
    }
    private fun number(value: Double?, digits: Int = 0): String =
        if (value==null || !value.isFinite()) "—" else String.format(spanish,"%."+digits+"f",value)
    private fun weatherGlyph(value: String?): String {
        val s=value?.lowercase(spanish).orEmpty()
        return when {
            "lluv" in s || "chubasco" in s || "tormenta" in s || "lloviz" in s -> "rain"
            "soleado" in s || "despejado" in s -> "sun"
            else -> "cloud"
        }
    }
    private fun labelFor(key: String, generic: String): String =
        if (model.preview) generic else Connections.read(c)[key].ifBlank { generic }

    private fun linkHouse() {
        val mid=h/2
        glyph("home",w/2,mid-62,46f)
        center(item.kind.title,w/2,mid-10,27f,ink,660,w-32)
        center("Vincula Home Assistant",w/2,mid+28,18f,muted,460,w-24)
        center("Abrir Ámbar",w/2,mid+72,20f,accent,600)
        touch(0f,0f,w,h,"Vincular Home Assistant en Ámbar",Links.settings(c))
    }
    private fun refresh(x: Float,y: Float) {
        glyph("refresh",x,y,22f,muted)
        touch(x-26,y-25,52f,50f,"Actualizar datos de Casa",command("refresh"),true)
    }
    private fun status(y: Float) {
        val data=model.home
        val old=data.stale || data.partial || System.currentTimeMillis()-data.updated > 45*60_000
        if (model.preview) {
            center("Datos de ejemplo", w/2, y, if (h > 600f) 17.5f else 14.5f, muted, 460, w-48)
            return
        }
        val label=if (model.refreshing) "Actualizando…" else freshness(c,data)
        val used=center(label,w/2+6f,y,if (h > 600f) 17.5f else 14.5f,
            if(old) accent else muted,460,w-48)
        circle(w/2-used/2-5f,y,3.55f,if(old) accent else 0xff97cba9.toInt())
        touch(4f,y-13f,w-8,28f,"$label. Ajustes del widget",Links.settings(c,item.id))
    }
    /** Expanded dashboard. The compact tile remains available in shorter launcher cells. */
    private fun dashboard() {
        val data = model.home
        val extra = data.details
        val link = Links.home(c)
        localHeader(expanded = true)
        stroke(29f,140f,w-29,140f)

        fun metric(x: Float, y: Float, caption: String, value: Double?, digits: Int, suffix: String, space: Float) {
            text(caption,x,y,18.3f,muted,505,space,shrink=true)
            val units = when (suffix) { "kWh" -> 43f; "€" -> 24f; else -> 23f }
            val used = text(number(value,digits),x,y+37f,32f,ink,640,space-units,shrink=true)
            if (value != null) text(suffix,x+used+5f,y+41f,17f,muted,550,units-3f,shrink=true)
        }
        val power = number(data.watts)
        metric(30f,171f,"Ahora",data.watts,0,"W",117f)
        metric(162f,171f,"Hoy",data.kwh,1,"kWh",119f)
        metric(295f,171f,"Ayer",extra.yesterday,1,"kWh",119f)
        val rest = extra.displayedRemainder(data.watts)
        val share = extra.plugShare(data.watts)
        val teal = 0xff92d3c3.toInt()
        if (share != null) {
            // The two channel readings can drift apart. Never plot an impossible negative remainder.
            val left = (w-60) * share
            val split = 30f+left
            if (share > 0) round(30f,242f,(left-2f).coerceAtLeast(1f),8f,4f,accent)
            if (share < 1) round(split+2f,242f,(w-32f-split).coerceAtLeast(1f),8f,4f,teal)
        } else stroke(30f,246f,w-30,246f)
        fun watts(value: Double?) = value?.let { number(it)+" W" } ?: "—"
        val plugsLabel = "Enchufes  " + watts(extra.plugs)
        val restLabel = "Resto  " + watts(rest)
        circle(35f,273f,4.4f,accent)
        text(plugsLabel,49f,273f,18f,ink,505,183f,shrink=true)
        circle(263f,273f,4.4f,teal)
        text(restLabel,277f,273f,18f,ink,505,142f,shrink=true)
        touch(11f,141f,w-22,89f,"Electricidad, $power vatios. Hoy ${number(data.kwh,1)} kWh. Ayer ${number(extra.yesterday,1)} kWh",link)
        touch(11f,231f,w-22,68f,"$plugsLabel. $restLabel",link)

        round(19f,303f,w-38,96f,20f,0x0dffffff)
        stroke(223f,322f,223f,380f)
        val month = extra.month?.let { "Mes · ${number(it,1)} kWh" } ?: "Este mes"
        metric(35f,330f,month,extra.invoice,2,"€",173f)
        metric(244f,330f,"Previsión de cierre",extra.projected,2,"€",166f)
        touch(11f,301f,w-22,102f,"$month. Importe estimado ${number(extra.invoice,2)} €. Previsión ${number(extra.projected,2)} €",link)

        fun device(icon: String, name: String, reading: String, y: Float, alert: Boolean = false) {
            glyph(icon,43f,y,25f)
            text(name,70f,y,20.5f,ink,570,102f)
            right(reading,w-30f,y,19f,if (alert) 0xffff9988.toInt() else ink,242f)
            touch(11f,y-24f,w-22,48f,"$name, $reading",link)
        }
        val lastVisit = extra.lastVisit?.let { Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()) }
            ?.takeIf { it.toLocalDate() == model.today }?.format(DateTimeFormatter.ofPattern("HH:mm",spanish))
        val visits = data.visits?.toString() ?: "—"
        device("counter",labelFor("COUNTER_LABEL","Contador"),listOfNotNull(visits,lastVisit?.let { "cambio $it" }).joinToString(" · "),439f)
        val mop = listOfNotNull(data.mop,extra.mopBattery?.let { "$it %" }).joinToString(" · ").ifEmpty { "—" }
        device("mop",labelFor("VACUUM_LABEL","Robot"),mop,491f,data.mop=="Error" || data.mop=="Sin conexión")
        val bell = extra.bellBattery?.let { "$it %" } ?: "Sin lectura"
        device("bell",labelFor("BELL_LABEL","Batería"),bell,543f,(extra.bellBattery ?: 100) <= 20)
        val issues = when (data.issues) {
            null -> "Sin lectura"
            0 -> "Sin incidencias"
            else -> "${data.issues} sin conexión"
        }
        val affected = extra.issueGroups?.takeIf { (data.issues ?: 0) > 0 }
        if (affected != null) {
            glyph("home",43f,595f,25f)
            text(labelFor("ISSUES_LABEL","Avisos")+" · ${data.issues}",70f,595f,20.5f,ink,570,102f,shrink=true)
            right(affected,w-30f,595f,19f,0xffff9988.toInt(),242f)
            touch(11f,571f,w-22,48f,labelFor("ISSUES_LABEL","Avisos")+", $issues. $affected",link)
        } else device("home",labelFor("ISSUES_LABEL","Avisos"),issues,595f,(data.issues ?: 0)>0)
        stroke(29f,623f,w-29,623f)
        status(650f)
    }
    private fun house() {
        if(!model.linked) return linkHouse()
        if (h > 600f) return dashboard()
        val data = model.home
        localHeader(expanded = false)
        stroke(22f,118f,w-22,118f)
        val power=number(data.watts)
        val energy=number(data.kwh,1)
        glyph("bolt",31f,147f,17f)
        text("Ahora",46f,147f,16.5f,muted,480,88f)
        glyph("chart",180f,147f,17f)
        text("Hoy",195f,147f,16.5f,muted,480,89f)
        stroke(154f,137f,154f,201f)
        val pw=text(power,23f,183f,30f,ink,630,99f,shrink=true)
        text("W",27+pw,188f,17f,muted,490,28f)
        val ew=text(energy,173f,183f,30f,ink,630,71f,shrink=true)
        text("kWh",177+ew,188f,17f,muted,490,42f,shrink=true)
        touch(12f,120f,281f,99f,"Electricidad, $power vatios ahora y $energy kilovatios hora hoy",Links.home(c))
        stroke(22f,220f,w-22,220f)
        if(style.details) {
            val visits = data.visits?.toString() ?: "—"
            val mop=data.mop ?: "—"
            val issues = when (data.issues) {
                null -> "Sin lectura"
                0 -> "Sin incidencias"
                else -> "${data.issues} sin conexión"
            }
            fun device(icon: String, name: String, reading: String, y: Float, color: Int = ink) {
                glyph(icon,35f,y,23f)
                text(name,57f,y,18.3f,ink,560,82f)
                right(reading,w-23,y,16.7f,color,148f)
                touch(11f,y-22f,w-22,44f,"$name, $reading",Links.home(c))
            }
            device("counter",labelFor("COUNTER_LABEL","Contador"),visits,252f)
            device("mop",labelFor("VACUUM_LABEL","Robot"),mop,298f)
            device("home",labelFor("ISSUES_LABEL","Avisos"),issues,344f,if ((data.issues ?: 0)>0) accent else muted)
        } else {
            glyph("home",w/2,262f,36f)
            center("Abrir Home Assistant",w/2,306f,20f,ink,580,w-42f)
            if ((data.issues ?: 0)>0) center(labelFor("ISSUES_LABEL","Avisos")+" · ${data.issues} sin conexión",w/2,343f,16f,accent,570,w-42f)
            touch(11f,223f,w-22,147f,"Abrir el panel de Home Assistant",Links.home(c))
        }
        status(386f)
    }
    private val local get() = model.localWeather.let {
        if (it.available && !it.fresh(System.currentTimeMillis()))
            dev.ambar.widgets.weather.LocalWeather(problem = "Previsión caducada") else it
    }
    private val rainLine by lazy { local.outlook?.rain(System.currentTimeMillis()).orEmpty() }
    private val weatherLabel get() = with(local) {
        if (available) listOf("Zona de $place, ${number(degrees)} grados", sky, rainLine, tomorrow)
            .filter { it.isNotBlank() }.joinToString(". ")
        else "Tiempo no disponible. $problem"
    }

    /** Only the weather band changes. All domestic metrics and controls keep their own geometry. */
    private fun localHeader(expanded: Boolean) {
        val data = local
        val link = WeatherActivity.intent(c)
        val sky = if (data.available) data.sky else "Sin previsión"
        val place = if (data.available) data.place else data.problem
        val forecast = if (data.available) rainLine.ifBlank { data.tomorrow } else "Ver tiempo local"
        val temp = if (data.available) "${number(data.degrees)}°" else "—"
        val humidity = data.humidity?.let { " · $it %" }.orEmpty()
        if (expanded) {
            glyph(weatherGlyph(data.sky), 49f, 56f, 49f)
            text(temp, 86f, 57f, 46f, ink, 645, 119f, shrink = true)
            text(place, 205f, 39f, 20.5f, accent, 605, 158f, shrink = true)
            text(sky + humidity, 205f, 71f, 18f, muted, 500, 158f, shrink = true)
            glyph("refresh", 397f, 55f, 26f, muted)
            touch(360f, 13f, 70f, 83f, "Actualizar datos de Casa", command("refresh"), true)
            text(forecast, 30f, 111f, 20f, muted, 490, w - 60, shrink = true)
            touch(8f, 10f, 350f, 83f, weatherLabel, link)
            touch(9f, 94f, w - 18, 45f, "Ver previsión. $forecast", link)
        } else {
            glyph(weatherGlyph(data.sky), 43f, 50f, 46f)
            text(temp, 76f, 50f, 41f, ink, 620, 79f, shrink = true)
            text(place, 154f, 34f, 16.5f, accent, 580, 94f, shrink = true)
            text(sky, 154f, 60f, 16f, ink, 520, 94f, shrink = true)
            refresh(273f, 50f)
            center(forecast, w/2, 94f, 16.7f, muted, 505, w-39)
            touch(8f, 9f, 237f, 68f, weatherLabel, link)
            touch(10f, 78f, w-20, 39f, "Ver previsión. $forecast", link)
        }
    }

    private fun weather() {
        val today = model.today
        val label = (if (model.preview) "Ejemplo · " else dayName(today).cap() + ", ") + today.dayOfMonth + " " + monthName(today).take(3) + "."
        val data = local
        val temp = if (data.available) "${number(data.degrees)}°" else "—"
        val place = if (data.available) data.place else data.problem
        val stateColor = if (data.available) 0xff97d8ad.toInt() else 0xffff7e77.toInt()
        val open = WeatherActivity.intent(c)
        val quick = WeatherActivity.intent(c, refresh = true)
        val action = "Actualizar tiempo local. $weatherLabel"

        if (h < 120f) {
            dot(374f, 28f, 105f, 48f, 10f)
            val hasRain = rainLine.isNotBlank()
            text(label, 158f, if (hasRain) 23f else 35f, 21f, ink, 640, 205f, shrink = true)
            touch(150f, 0f, 210f, 53f, "Abrir calendario, $label", Agenda.open(c, today))
            glyph(weatherGlyph(data.sky), 44f, 51f, 41f)
            text(temp, 73f, 51f, 38f, ink, 620, 73f, shrink = true)
            text(place, 158f, if (hasRain) 51f else 69f, 19f, if (data.available) ink else accent, 510, 146f, shrink = true)
            if (hasRain) text(rainLine, 158f, 78f, 17.5f, accent, 540, 162f, shrink = true)
            touch(0f, 5f, 149f, 94f, weatherLabel, open)
            touch(150f, 54f, 150f, 50f, weatherLabel, open)
            circle(334f, 71f, 5f, stateColor)
            touch(303f, 54f, 57f, 50f, action, quick)
            return
        }

        // Preserve the shallow top-aligned card, date, Dot and transparent wallpaper area.
        text(label, 25f, 39f, 24.5f, ink, 675, 226f, shrink = true)
        touch(4f, 2f, 247f, 70f, "Abrir calendario, $label", Agenda.open(c, today))
        dot(374f, 16f, 105f, 46f, 10f)
        circle(318f, 39f, 5.2f, stateColor)
        touch(254f, 2f, 109f, 70f, action, quick)
        glyph(weatherGlyph(data.sky), 54f, 110f, 56f)
        text(temp, 94f, 108f, 51f, ink, 615, 104f, shrink = true)
        val details = style.details && data.available
        text(place, 207f, if (details) 80f else 95f, 20.5f, accent, 615, 266f, shrink = true)
        val condition = if (details && rainLine.isNotBlank()) "${data.sky} · $rainLine"
            else rainLine.ifBlank { data.sky }
        text(if (data.available) condition else "Ver previsión", 207f, if (details) 108f else 125f,
            20f, ink, 560, 266f, shrink = true)
        if (details) text(data.tomorrow, 207f, 136f, 17.8f, 0xffe6e3df.toInt(), 490, 266f, shrink = true)
        touch(4f, 74f, 198f, 88f, weatherLabel, open)
        touch(204f, 74f, 288f, 88f, weatherLabel, open)
    }
}
