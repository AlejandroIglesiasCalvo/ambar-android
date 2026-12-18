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
import dev.ambar.widgets.home.HomeSnapshot
import dev.ambar.widgets.home.HomeClient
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
        Kind.TODAY to (313f to 166f), Kind.MONTH to (371f to 451f), Kind.CLOCK to (211f to 137f),
        Kind.HOME to (211f to 294f), Kind.WEATHER to (313f to 166f)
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
        val (rw, rh) = when (kind) {
            Kind.TODAY, Kind.WEATHER -> 497f to 228f
            Kind.MONTH -> 518f to 624f
            Kind.CLOCK -> 307f to 188f
            Kind.HOME -> 307f to 415f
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
    private val sy = height / h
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
        p.shader = LinearGradient(0f,0f,width*.7f,height*.82f,
            Color.argb(alpha, 49, 48, 47), Color.argb(alpha, 27, 29, 31), Shader.TileMode.CLAMP)
        canvas.drawRoundRect(0f,0f,width.toFloat(),height.toFloat(),37*unit,37*unit,p)
        p.shader = null
        p.color = 0x25ffffff
        p.style = Paint.Style.STROKE
        p.strokeWidth = unit
        canvas.drawRoundRect(1f, 1f, width-1f, height-1f, 37*unit, 37*unit, p)
        p.style = Paint.Style.FILL
        rv.removeAllViews(R.id.targets)
        rv.setViewVisibility(R.id.clockline, View.GONE)
        when (item.kind) {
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
        canvas.drawText(visible, x*sx, y*sy-(p.ascent()+p.descent())*.5f, p)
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
            "arrow" -> { path(6,18,18,6,18,16);path(8,6,18,6) }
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
            "cat" -> {
                val face=Path().apply { moveTo(3f,3f);lineTo(9f,6f);quadTo(12f,5f,15f,6f)
                    lineTo(21f,3f);lineTo(21f,13f);cubicTo(21f,24f,3f,24f,3f,13f);close() }
                canvas.drawPath(face,p);path(8,12,8,13);path(16,12,16,13);path(11,16,13,16)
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
            .apply { if (date!=null) putExtra("day",date.toEpochDay()) }
    private fun select(x: Float,y: Float,ww: Float,hh: Float,label: String,day: LocalDate) =
        touch(x,y,ww,hh,label,command("select",day),true)
    private fun dot(x: Float,y: Float,ww: Float,hh: Float,compact: Boolean) {
        val mix=ColorUtils.blendARGB(0xff222122.toInt(),accent,.21f)
        val tint=ColorUtils.blendARGB(accent,Color.WHITE,.23f)
        round(x,y,ww,hh,hh/2,mix)
        val cx=x+ww/2
        val cy=y+hh/2
        if(compact) {
            glyph("voice",cx-22,cy,24f,tint)
            center(if (BuildConfig.DOT_URL.isBlank()) "GPT" else "Dot",cx+17,cy,21f,tint,640,46f)
        } else {
            glyph("voice",cx-73,cy,28f,tint)
            center(if (BuildConfig.DOT_URL.isBlank()) "ChatGPT" else "Abrir Dot",cx,cy,22f,tint,620,113f)
            glyph("arrow",cx+75,cy,23f,tint)
        }
        touch(x,y,ww,hh,if (BuildConfig.DOT_URL.isBlank()) "Abrir ChatGPT" else "Abrir Dot en ChatGPT",Links.dot(c))
    }
    private fun String.cap() = replaceFirstChar { it.titlecase(spanish) }
    private fun dayName(d: LocalDate) = d.dayOfWeek.getDisplayName(TextStyle.FULL,spanish)
    private fun monthName(d: LocalDate) = d.month.getDisplayName(TextStyle.FULL,spanish)
    private fun dayCell(d: LocalDate,cx: Float,cy: Float,cellW: Float,cellH: Float,small: Boolean,week: Boolean) {
        val active = d == date
        val today = d == model.today
        val events = model.events[d].orEmpty()
        val r = if (small || week) 16.8f else 19.5f
        if(active) circle(cx,cy,r,accent)
        else if(today) {
            p.style=Paint.Style.STROKE
            p.strokeWidth=unit*1.65f
            circle(cx,cy,r,accent)
            p.style=Paint.Style.FILL
        }
        val color = when { active -> dark; today -> accent; !week && d.month != date.month -> faded; else -> ink }
        center(d.dayOfMonth.toString(),cx,cy,if (small||week) 20f else 22f,color,if(active) 720 else 520,32f)
        if(style.details) {
            val count=min(events.size,3)
            for(i in 0 until count) {
                val shade=events[i].color or 0xff000000.toInt()
                val visible=if (ColorUtils.calculateLuminance(shade) < .10) ColorUtils.blendARGB(shade,Color.WHITE,.32f) else shade
                circle(cx+(i-(count-1)*.5f)*8,cy+(if (week) 21f else if (small) 21f else 24f),2.65f,visible)
            }
        }
        val label = (if(today) "Hoy, " else "") + dayName(d)+" "+d.dayOfMonth+" de "+monthName(d)+
            (if (active) ", seleccionado" else "") + if(model.granted) ", "+events.size+(if (events.size==1) " cita" else " citas") else ""
        select(cx-cellW/2, if(week) 60f else cy-cellH/2, cellW, cellH, label, d)
    }

    private fun today() {
        val label=dayName(date).cap()+", "+date.dayOfMonth+" "+monthName(date).take(3)+"."
        text(label,25f,35f,25f,ink,680,278f,shrink=true)
        touch(8f,5f,294f,55f,"Abrir calendario, "+label,Agenda.open(c,date))
        glyph("plus",337f,35f,27f,ink)
        touch(306f,5f,61f,55f,"Crear cita",Agenda.create(c,date))
        dot(372f,13f,107f,44f,true)
        val start = CalendarRange.of(date,false).first
        val cell = (w-30)/7f
        for(i in 0..6) {
            val day=start.plusDays(i.toLong())
            val cx=15f+(i+.5f)*cell
            center("LMXJVSD"[i].toString(),cx,71f,15f,if(date==day) accent else muted,570)
            dayCell(day,cx,98f,cell,68f,true,true)
        }
        stroke(23f,130f,474f,130f)
        agenda(25f,154f,37f,2)
    }
    private fun month() {
        val mw=text(monthName(date).cap(),28f,47f,31f,ink,680,210f,shrink=true)
        text(date.year.toString(),38f+mw,48f,26f,muted,430,105f)
        select(10f,8f,355f,66f,"Volver a hoy",model.today)
        glyph("prev",421f,48f,26f,ink)
        select(390f,8f,56f,66f,"Mes anterior",CalendarRange.shift(date,-1))
        glyph("next",472f,48f,26f,ink)
        select(446f,8f,62f,66f,"Mes siguiente",CalendarRange.shift(date,1))
        val days=CalendarRange.of(date,true)
        val cell=(w-42f)/7f
        val row=298f/days.rows
        for(i in 0..6) center("LMXJVSD"[i].toString(),21+(i+.5f)*cell,98f,16f,muted,500)
        for(i in 0 until days.rows*7){
            val day=days.first.plusDays(i.toLong())
            dayCell(day,21+(i%7+.5f)*cell,115+(i/7+.5f)*row,cell,row,days.rows==6,false)
        }
        stroke(24f,423f,w-24,423f)
        val label=(if(date==model.today) "Hoy, "+dayName(date) else dayName(date).cap())+" "+date.dayOfMonth
        text(label,27f,456f,24f,ink,660,390f,shrink=true)
        touch(9f,425f,410f,59f,"Abrir calendario, "+label,Agenda.open(c,date))
        circle(477f,456f,20f,0x12ffffff)
        glyph("plus",477f,456f,24f)
        touch(438f,425f,69f,59f,"Crear cita",Agenda.create(c,date))
        agenda(27f,501f,40f,3)
    }
    private fun agenda(x: Float,y: Float,step: Float,limit: Int) {
        val events=model.upcoming(limit)
        if (!model.granted || model.error || events.isEmpty()) {
            val label=when {
                !model.granted -> "Permitir acceso al calendario"
                model.error -> "Calendario no disponible"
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
            val label=appointment.time(c,eventDay)
            val dayPrefix = when (eventDay) {
                date -> ""
                date.plusDays(1) -> "Mañana · "
                else -> dayName(eventDay).take(3).cap()+" "+eventDay.dayOfMonth+" · "
            }
            val title=dayPrefix + if(!style.titles) "Ocupado" else appointment.title.ifBlank { "Sin título" }
            text(label,x,cy,if(limit==2)19.7f else 19f,0xffd5d4d0.toInt(),480,103f,shrink=true)
            val color = appointment.color or 0xff000000.toInt()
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
        touch(12f,4f,283f,99f,"Abrir reloj",Links.clock(c))
        dot(21f,107f,265f,58f,false)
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
    private fun linkHouse() {
        val compact=item.kind==Kind.WEATHER
        val mid=h/2
        glyph(if(compact) "cloud" else "home",w/2,mid-62,if(compact) 38f else 46f)
        center(item.kind.title,w/2,mid-10,27f,ink,660,w-32)
        val hint = if (HomeClient.configured) "Vincula Home Assistant" else "Sin servidor configurado"
        center(hint,w/2,mid+28,18f,muted,460,w-24)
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
        val label=freshness(c,data)
        val used=center(label,w/2+6f,y,if(item.kind==Kind.HOME) 14.5f else 16f,
            if(old) accent else muted,460,w-48)
        circle(w/2-used/2-5f,y,3.55f,if(old) accent else 0xff97cba9.toInt())
        touch(4f,y-13f,w-8,28f,"$label. Ajustes del widget",Links.settings(c,item.id))
    }
    private fun house() {
        if(!model.linked) return linkHouse()
        val data=model.home
        glyph("home",36f,42f,26f)
        text("Mi casa",60f,42f,26f,ink,680,155f)
        refresh(270f,42f)
        touch(7f,9f,229f,60f,"Panel de casa",Links.home())
        glyph(weatherGlyph(data.weather),45f,104f,41f)
        val degrees=number(data.temperature)
        val used=text(degrees,75f,105f,40f,ink,575,85f,shrink=true)
        text("°C",78f+used,111f,23f,ink,470,40f)
        right("Exterior",284f,103f,18f,muted,78f)
        touch(12f,69f,281f,75f,"Exterior, $degrees grados",Links.home())
        stroke(23f,146f,284f,146f)
        glyph("bolt",31f,174f,16f)
        text("Ahora",45f,174f,16.5f,muted,480,88f)
        glyph("chart",180f,174f,16f)
        text("Hoy",194f,174f,16.5f,muted,480,89f)
        stroke(154f,166f,154f,222f)
        val power=number(data.watts)
        val energy=number(data.kwh,1)
        val pw=text(power,23f,205f,28f,ink,630,99f,shrink=true)
        text("W",27+pw,210f,17f,muted,490,28f)
        val ew=text(energy,173f,205f,28f,ink,630,71f,shrink=true)
        text("kWh",177+ew,210f,17f,muted,490,42f,shrink=true)
        touch(12f,147f,281f,93f,"Electricidad, $power vatios ahora y $energy kilovatios hora hoy",Links.home())
        stroke(23f,241f,284f,241f)
        if(style.details) {
            val counterLabel = BuildConfig.COUNTER_LABEL.ifBlank { "Contador" }
            val vacuumLabel = BuildConfig.VACUUM_LABEL.ifBlank { "Robot" }
            val visits = data.visits?.toString() ?: "—"
            val mop=data.mop ?: "—"
            glyph("cat",36f,276f,25f)
            text(counterLabel,58f,276f,19f,ink,560,99f)
            right(visits,284f,276f,17.5f,ink,130f)
            glyph("mop",36f,326f,25f)
            text(vacuumLabel,58f,326f,19f,ink,560,88f)
            right(mop,284f,326f,17.5f,ink,151f)
            touch(11f,244f,285f,54f,"$counterLabel, $visits",Links.home())
            touch(11f,298f,285f,50f,"$vacuumLabel, $mop",Links.home())
        } else {
            center(data.weather ?: "Tiempo exterior",153.5f,277f,21f,ink,565,266f)
            center(data.forecast ?: "Ver el panel de casa",153.5f,316f,17f,muted,460,267f)
            touch(8f,247f,291f,95f,"Abrir el panel de casa",Links.home())
        }
        if((data.issues ?: 0)>0) {
            val issue = BuildConfig.ISSUES_LABEL.ifBlank { "Avisos" } + " · " + data.issues
            center(issue,w/2,362f,16f,accent,570,w-42f)
            touch(8f,349f,w-16f,26f,issue,Links.home())
            status(390f)
        } else status(376f)
    }
    private fun weather() {
        if(!model.linked) return linkHouse()
        val data=model.home
        glyph(weatherGlyph(data.weather),76f,75f,70f)
        val temp=number(data.temperature)+"°"
        text(temp,133f,73f,55f,ink,610,142f,shrink=true)
        text("Exterior",282f,53f,17f,muted,490,124f)
        text(data.weather ?: "Sin lectura",282f,89f,23f,ink,600,190f,shrink=true)
        refresh(w-40,39f)
        stroke(26f,128f,471f,128f)
        val next=if(style.details) data.forecast ?: "Previsión no disponible" else "Ver el panel de casa"
        center(next,w/2,158f,20.5f,ink,520,w-58)
        touch(6f,12f,w-78,108f,"Exterior, $temp. "+data.weather.orEmpty(),Links.home())
        touch(6f,130f,w-12,54f,next,Links.home())
        status(199f)
    }
}
