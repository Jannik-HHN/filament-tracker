package de.filamenttracker

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import de.filamenttracker.data.Sample
import de.filamenttracker.data.Swatch
import de.filamenttracker.data.Watch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Shop labels look like "Jade-Weiß (10100) / Filament mit Spule / 1 kg"; the color comes first. */
data class VariantLabel(val color: String, val code: String?, val details: String)

private val COLOR_CODE = Regex("""^(.*?)\s*\(([0-9A-Za-z-]+)\)$""")

fun parseLabel(label: String): VariantLabel {
    val parts = label.split(" / ").map { it.trim() }.filter { it.isNotEmpty() }
    val first = parts.firstOrNull() ?: label
    val match = COLOR_CODE.matchEntire(first)
    val color = match?.groupValues?.get(1)?.takeIf { it.isNotBlank() } ?: first
    return VariantLabel(color, match?.groupValues?.get(2), parts.drop(1).joinToString(" · "))
}

enum class StockState(val label: String) {
    PAUSED("Pausiert"), PENDING("Ausstehend"), ERROR("Fehler"), AVAILABLE("Verfügbar"), SOLD_OUT("Ausverkauft")
}

fun Watch.state(): StockState {
    val latest = latest
    return when {
        !enabled -> StockState.PAUSED
        latest == null -> StockState.PENDING
        latest.error != null -> StockState.ERROR
        latest.available == true -> StockState.AVAILABLE
        else -> StockState.SOLD_OUT
    }
}

@Composable
fun ColorSwatch(swatch: Swatch?, modifier: Modifier = Modifier, size: Dp = 40.dp, dimmed: Boolean = false) {
    val empty = MaterialTheme.colorScheme.surfaceContainerHighest
    val outline = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.18f)
    val placeholder = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
    Canvas(modifier.size(size).alpha(if (dimmed) 0.35f else 1f)) {
        val colors = swatch?.colors?.map { Color(0xFF000000 or it.toLong()) }
        val diagonal = Offset(this.size.width, this.size.height)
        val brush = when {
            colors == null -> SolidColor(empty)
            colors.size == 1 -> SolidColor(colors.single())
            swatch.smooth -> Brush.linearGradient(colors, start = Offset.Zero, end = diagonal)
            else -> Brush.linearGradient(
                *colors.flatMapIndexed { index, color ->
                    listOf(index.toFloat() / colors.size to color, (index + 1f) / colors.size to color)
                }.toTypedArray(), start = Offset.Zero, end = diagonal)
        }
        drawCircle(brush)
        if (colors == null) {
            drawCircle(placeholder, radius = this.size.minDimension / 2 * 0.62f,
                style = Stroke(1.5.dp.toPx()))
        } else {
            // Soft highlight so swatches read as spools rather than flat dots.
            drawCircle(Brush.radialGradient(listOf(Color.White.copy(alpha = 0.28f), Color.Transparent),
                center = Offset(this.size.width * 0.32f, this.size.height * 0.28f),
                radius = this.size.minDimension * 0.55f))
        }
        drawCircle(outline, style = Stroke(1.dp.toPx()))
    }
}

@Composable
fun StatusPill(state: StockState, modifier: Modifier = Modifier, text: String = state.label) {
    val status = LocalTrackerColors.current
    val scheme = MaterialTheme.colorScheme
    val (container, content) = when (state) {
        StockState.AVAILABLE -> status.available to status.onAvailable
        StockState.SOLD_OUT -> status.soldOut to status.onSoldOut
        StockState.ERROR -> scheme.errorContainer to scheme.onErrorContainer
        StockState.PAUSED, StockState.PENDING -> scheme.surfaceContainerHighest to scheme.onSurfaceVariant
    }
    Row(modifier.background(container, RoundedCornerShape(50)).padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(Modifier.size(7.dp).background(content, CircleShape))
        Text(text, style = MaterialTheme.typography.labelMedium, color = content, maxLines = 1)
    }
}

@Composable
fun HistoryChart(samples: List<Sample>, days: Int, intervalMinutes: Int) {
    val maxGap = 2L * intervalMinutes * 60 * 1000
    val end = System.currentTimeMillis()
    val start = end - days * 24L * 60 * 60 * 1000
    val visible = samples.filter { it.time in start..end }
    val scheme = MaterialTheme.colorScheme
    if (visible.isEmpty()) {
        Box(Modifier.fillMaxWidth().height(96.dp)
            .background(scheme.surfaceContainer, RoundedCornerShape(12.dp)), contentAlignment = Alignment.Center) {
            Text("Noch keine Messungen in diesem Zeitraum", style = MaterialTheme.typography.bodySmall,
                color = scheme.onSurfaceVariant)
        }
        return
    }
    val max = (visible.mapNotNull { it.quantity }.maxOrNull() ?: 1).coerceAtLeast(1)
    val line = scheme.primary
    val soldOut = LocalTrackerColors.current.onSoldOut
    val failed = scheme.error
    val grid = scheme.outlineVariant
    val axis = MaterialTheme.typography.labelSmall
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(Modifier.fillMaxWidth().height(120.dp)) {
            Column(Modifier.fillMaxHeight().padding(end = 6.dp), verticalArrangement = Arrangement.SpaceBetween) {
                Text("$max", style = axis, color = scheme.onSurfaceVariant)
                Text("0", style = axis, color = scheme.onSurfaceVariant)
            }
            Canvas(Modifier.weight(1f).fillMaxHeight().semantics {
                contentDescription = "Mengenverlauf: ${visible.size} Messungen, " +
                    "${visible.count { it.available == true }} verfügbar, " +
                    "${visible.count { it.available == false }} ausverkauft, " +
                    "${visible.count { it.available == null }} fehlgeschlagen. Höchste Shop-Menge $max."
            }) {
                val inset = 6.dp.toPx()
                val chartHeight = size.height - 2 * inset
                val baseline = size.height - inset
                fun x(time: Long) = inset + ((time - start).toDouble() / (end - start) * (size.width - 2 * inset)).toFloat()
                fun y(quantity: Int) = baseline - quantity.toFloat() / max * chartHeight
                for (fraction in listOf(0f, 0.5f, 1f)) {
                    val gridY = inset + fraction * chartHeight
                    drawLine(grid, Offset(inset, gridY), Offset(size.width - inset, gridY), 1.dp.toPx(),
                        pathEffect = if (fraction == 1f) null
                            else PathEffect.dashPathEffect(floatArrayOf(6f, 6f)))
                }
                // Connected runs only: no interpolation across failures, pauses or long Android delays.
                val runs = mutableListOf<MutableList<Pair<Long, Int>>>()
                visible.forEachIndexed { index, sample ->
                    val quantity = sample.quantity ?: return@forEachIndexed
                    val previous = visible.getOrNull(index - 1)
                    if (previous?.quantity == null || sample.time - previous.time > maxGap) runs.add(mutableListOf())
                    runs.last() += sample.time to quantity
                }
                val fill = Brush.verticalGradient(listOf(line.copy(alpha = 0.28f), line.copy(alpha = 0.02f)),
                    startY = inset, endY = baseline)
                runs.forEach { run ->
                    val stroke = Path()
                    run.forEachIndexed { index, (time, quantity) ->
                        if (index == 0) stroke.moveTo(x(time), y(quantity))
                        else {
                            stroke.lineTo(x(time), y(run[index - 1].second))
                            stroke.lineTo(x(time), y(quantity))
                        }
                    }
                    if (run.size > 1) {
                        val area = Path().apply {
                            addPath(stroke)
                            lineTo(x(run.last().first), baseline)
                            lineTo(x(run.first().first), baseline)
                            close()
                        }
                        drawPath(area, fill)
                        drawPath(stroke, line, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                    }
                }
                val dot = if (visible.size > 60) 1.6.dp.toPx() else 2.8.dp.toPx()
                visible.forEach { sample ->
                    when {
                        sample.available == null -> drawCircle(failed, dot, Offset(x(sample.time), baseline))
                        sample.quantity == 0 -> drawCircle(soldOut, dot, Offset(x(sample.time), baseline))
                        sample.quantity != null -> drawCircle(line, dot, Offset(x(sample.time), y(sample.quantity)))
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(start = 18.dp)) {
            Text(formatTime(start), Modifier.weight(1f), style = axis, color = scheme.onSurfaceVariant)
            Text(formatTime(end), Modifier.weight(1f), style = axis, color = scheme.onSurfaceVariant,
                textAlign = TextAlign.End)
        }
    }
}

fun formatTime(time: Long): String = DateTimeFormatter.ofPattern("dd.MM. HH:mm", Locale.GERMAN)
    .withZone(ZoneId.systemDefault()).format(Instant.ofEpochMilli(time))

fun relativeTime(time: Long, now: Long = System.currentTimeMillis()): String {
    val minutes = (now - time) / 60_000
    return when {
        minutes < 1 -> "gerade eben"
        minutes < 60 -> "vor $minutes Min"
        minutes < 24 * 60 -> "vor ${minutes / 60} Std"
        else -> formatTime(time)
    }
}
