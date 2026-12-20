package dev.ambar.widgets.studio

import android.appwidget.AppWidgetManager
import android.util.SizeF
import android.view.View
import android.widget.FrameLayout
import android.widget.RemoteViews
import android.widget.TextView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import dev.ambar.widgets.CardData
import dev.ambar.widgets.Instance
import dev.ambar.widgets.Kind
import dev.ambar.widgets.LockTasks
import dev.ambar.widgets.isLock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

@Composable
internal fun rememberWidgetSizes(target: Instance?): List<SizeF> {
    val context = LocalContext.current
    return remember(context, target?.id) {
        if (target == null) emptyList() else runCatching {
            val options = AppWidgetManager.getInstance(context).getAppWidgetOptions(target.id)
            LockTasks.sizes(target.kind, options)
        }.getOrDefault(emptyList())
    }
}

@Composable
internal fun EditorPreview(draft: EditorDraft, target: Instance?, sizes: List<SizeF>,
                           limit: Dp, onReset: () -> Unit) {
    val size = draft.format
    val current = draft.current
    val actual = when (draft.previewFormat) {
        DraftSize.BASE -> sizes.firstOrNull()
        DraftSize.COMPACT -> sizes.firstOrNull { it.width < 380f }
        DraftSize.WIDE -> sizes.lastOrNull { it.width >= 380f }
    }
    val width = actual?.width ?: if (draft.previewFormat == DraftSize.WIDE) 470f else 313f
    val suggested = StudioLayout.recommendedHeight(current, width)
    val height = actual?.height ?: suggested.coerceIn(if (width < 380f) 166f else 210f, 690f)
    val clipped = StudioLayout.cells(current, width, height).any {
        it.height < 18f || (it.block.part == Part.ACTION && (it.height < 48f || it.width < 48f))
    }
    val formatNote = when {
        size == DraftSize.BASE && draft.design.compact != null && draft.design.wide != null ->
            "Ambos tamaños tienen diseño propio."
        size == DraftSize.BASE && draft.design.compact != null -> "Auto se aplica al formato amplio."
        size == DraftSize.BASE && draft.design.wide != null -> "Auto se aplica al formato compacto."
        size == DraftSize.BASE -> "Auto se adapta a ambos tamaños."
        draft.custom -> "Diseño propio"
        else -> "Sigue a Auto hasta que lo modifiques."
    }
    Column(Modifier.fillMaxWidth()) {
        EditorChoice(DraftSize.entries.map { it.label }, size.ordinal) { draft.select(DraftSize.entries[it]) }
        Row(Modifier.fillMaxWidth().heightIn(min = 40.dp).padding(horizontal = 3.dp),
            verticalAlignment = Alignment.CenterVertically) {
            EditorNote(formatNote, Modifier.weight(1f))
            if (draft.custom) TextButton(onClick = onReset) { Text("Volver a Auto") }
        }
        val colors = when {
            target?.style?.darkInk == true -> listOf(Color(0xffc7d7e8), Color(0xff9fa9ae))
            target?.kind?.isLock == true -> listOf(Color(0xff185773), Color(0xff0a3546))
            else -> listOf(Color(0xff897154), Color(0xff3b4d54))
        }
        BoxWithConstraints(Modifier.fillMaxWidth().height(limit)
            .clip(RoundedCornerShape(22.dp)).background(Brush.linearGradient(colors))
            .padding(9.dp), contentAlignment = Alignment.Center) {
            if (current.blocks.isEmpty()) {
                Text("Añade tu primer bloque", color = if (target?.style?.darkInk == true)
                    Color(0xff132c36) else Color(0xfffffaf4), style = MaterialTheme.typography.titleMedium)
            } else {
                // Render at host dimensions. Shrinking the input width would select the wrong variant.
                val zoom = minOf(maxWidth.value / width, maxHeight.value / height, 1.15f)
                val design = draft.design.copy(base = current, compact = null, wide = null)
                DrawPreview(design, target, width, height, zoom)
            }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Datos de ejemplo", style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f),
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("${width.roundToInt()} × ${height.roundToInt()} dp",
                color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelSmall)
        }
        if (clipped) {
            Text("Amplía el widget o quita bloques para que quepan los controles.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(bottom = 8.dp))
        }
    }
}

@Composable
private fun DrawPreview(design: Design, target: Instance?, width: Float, height: Float, zoom: Float) {
    val context = LocalContext.current
    val sample = remember(target) {
        CardData.sample(Kind.TODAY).let { model ->
            if (target == null) model else model.copy(instance = target.copy(id = -1))
        }
    }
    var result by remember(context, width, height) { mutableStateOf<Result<RemoteViews>?>(null) }
    LaunchedEffect(context, design.base, sample, width, height) {
        // Coalesce slider movement. Only the last requested drawing reaches the host.
        if (result != null) delay(45)
        result = withContext(Dispatchers.Default) {
            runCatching { StudioDrawing.render(context, design, sample, width, height) }
        }
    }
    val view = result?.getOrNull()
    when {
        result == null -> CircularProgressIndicator(modifier = Modifier.size(24.dp))
        view == null -> Text("No se pudo dibujar la vista previa.", color = Color(0xfffffaf4))
        else -> AndroidView(
            factory = { c -> FrameLayout(c).apply { importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS } },
            modifier = Modifier.semantics {
                contentDescription = "Vista previa. " + design.base.blocks.joinToString { it.part.label }
            }.wrapContentSize(unbounded = true)
                .requiredSize(width.dp, height.dp)
                .graphicsLayer { scaleX = zoom; scaleY = zoom },
            update = { root ->
                if (root.tag !== view) {
                    root.removeAllViews()
                    val child = runCatching { view.apply(root.context, root) }.getOrElse {
                        TextView(root.context).apply { text = "Vista previa no disponible" }
                    }
                    root.addView(child)
                    root.tag = view
                }
            }
        )
    }
}
