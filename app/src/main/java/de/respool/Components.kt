package de.respool

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import kotlin.math.abs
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
import androidx.compose.material3.TextButton
import androidx.compose.runtime.saveable.rememberSaveable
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
import de.respool.data.Sample
import de.respool.data.Swatch
import de.respool.data.Watch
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
        !enabled || !adminEnabled -> StockState.PAUSED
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
    val status = LocalReSpoolColors.current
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

// Check continuity on the original samples before skipping the interior of a plateau.
internal fun chartRuns(samples: List<Sample>, maxGap: Long): List<List<Sample>> {
    fun connected(a: Sample, b: Sample): Boolean {
        if (a.quantity == null || b.quantity == null) return false
        return if (a.slot != null || b.slot != null)
            a.slot?.plus(de.respool.data.INTERVAL_MS) == b.slot
        else b.time - a.time <= maxGap
    }

    val runs = mutableListOf<MutableList<Sample>>()
    var continues = false
    samples.forEachIndexed { index, sample ->
        if (sample.quantity == null) return@forEachIndexed
        if (!continues) runs.add(mutableListOf())
        val next = samples.getOrNull(index + 1)
        val connectedNext = next != null && connected(sample, next)
        if (!continues || !connectedNext || samples[index - 1].quantity != sample.quantity ||
            next?.quantity != sample.quantity) {
            runs.last().add(sample)
        }
        continues = connectedNext
    }
    return runs
}

// The store returns samples in time order. Slice without copying the history on each drag event.
internal fun historyWindow(samples: List<Sample>, start: Long, end: Long): List<Sample> {
    fun lowerBound(time: Long): Int {
        var low = 0
        var high = samples.size
        while (low < high) {
            val mid = (low + high) ushr 1
            if (samples[mid].time < time) low = mid + 1 else high = mid
        }
        return low
    }
    return samples.subList(lowerBound(start), lowerBound(end + 1))
}

@Composable
fun HistoryChart(samples: List<Sample>, hours: Int, intervalMinutes: Int) {
    val duration = hours * 3_600_000L
    val now = System.currentTimeMillis()
    val oldest = maxOf(samples.firstOrNull()?.time ?: now, now - 30 * 24 * 3_600_000L)
    val earliestEnd = minOf(now, oldest + duration)
    var pinnedEnd by rememberSaveable(hours) { mutableStateOf<Long?>(null) }
    val end = pinnedEnd?.coerceIn(earliestEnd, now) ?: now
    val canPan = earliestEnd < now
    val visible = historyWindow(samples, end - duration, end)
    val scheme = MaterialTheme.colorScheme
    if (visible.isEmpty() && !canPan) {
        Text("Noch keine Messungen in diesem Zeitraum", style = MaterialTheme.typography.bodySmall,
            color = scheme.onSurfaceVariant)
    } else {
        HistoryPlot(visible, hours, intervalMinutes, end, canPan) { target ->
            pinnedEnd = if (target >= now) null else target.coerceAtLeast(earliestEnd)
        }
    }
    val availability = remember(samples) {
        if (samples.isEmpty() || samples.last().available == true) null
        else samples.lastOrNull { it.available == true }?.let {
            "Zuletzt verfügbar am ${formatTime(it.time)} Uhr"
        } ?: "Keine Verfügbarkeit im Verlauf erfasst"
    }
    if (availability != null || end < now) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically) {
            if (availability != null) {
                Text(availability, Modifier.weight(1f), style = MaterialTheme.typography.labelSmall,
                    color = scheme.onSurfaceVariant)
            }
            if (end < now) TextButton(onClick = { pinnedEnd = null }) { Text("Jetzt") }
        }
    }
}

@Composable
private fun HistoryPlot(
    visible: List<Sample>, hours: Int, intervalMinutes: Int, end: Long, canPan: Boolean,
    onPan: (Long) -> Unit,
) {
    val maxGap = 2L * intervalMinutes * 60 * 1000
    val start = end - hours * 3_600_000L
    val scheme = MaterialTheme.colorScheme
    val currentPan by rememberUpdatedState(onPan)
    var selected by remember(hours, canPan) { mutableStateOf<Sample?>(null) }
    // The gesture handler outlives recompositions; read the latest window through state, not captured values.
    val currentVisible by rememberUpdatedState(visible)
    val currentRange by rememberUpdatedState(start to end)
    val marker = selected?.takeIf { it.time in start..end }
    val max = (visible.mapNotNull { it.quantity }.maxOrNull() ?: 1).coerceAtLeast(1)
    val runs = remember(visible, maxGap) { chartRuns(visible, maxGap) }
    val failures = remember(visible) { visible.filter { it.available == null && it.quantity == null } }
    val line = scheme.primary
    val soldOut = LocalReSpoolColors.current.onSoldOut
    val failed = scheme.error
    val grid = scheme.outlineVariant
    val guide = scheme.onSurfaceVariant
    val ring = LocalReSpoolColors.current.card
    val axis = MaterialTheme.typography.labelSmall
    val inset = 6.dp
    Row(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(top = READOUT_HEIGHT, end = 6.dp).height(CHART_HEIGHT),
            verticalArrangement = Arrangement.SpaceBetween) {
            Text("$max", style = axis, color = scheme.onSurfaceVariant)
            Text("0", style = axis, color = scheme.onSurfaceVariant)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            val hint = when {
                visible.isEmpty() -> "Keine Messungen · Weiterwischen"
                canPan -> "Wischen für Verlauf · Tippen für Wert"
                else -> "Tippen oder wischen zum Ablesen"
            }
            Readout(hint, marker?.let { describe(it) }, marker?.let {
                with(LocalDensity.current) { inset.toPx() } to (it.time - start).toFloat() / (end - start)
            })
            Canvas(Modifier.fillMaxWidth().height(CHART_HEIGHT)
                .semantics {
                    contentDescription = "Mengenverlauf: ${visible.size} Messungen, " +
                        "${visible.count { it.available == true }} verfügbar, " +
                        "${visible.count { it.available == false }} ausverkauft, " +
                        "${visible.count { it.available == null }} fehlgeschlagen. Höchste Shop-Menge $max."
                }
                .pointerInput(hours, canPan) {
                    val padding = inset.toPx()
                    fun pick(x: Float) {
                        val (from, to) = currentRange
                        val fraction = ((x - padding) / (size.width - 2 * padding)).coerceIn(0f, 1f)
                        selected = nearest(currentVisible, from + (fraction * (to - from)).toLong())
                    }
                    awaitEachGesture {
                        // Consumed so a tap on the chart reads a value instead of collapsing the card.
                        val down = awaitFirstDown(requireUnconsumed = false).also { it.consume() }
                        pick(down.position.x)
                        val (from, to) = currentRange
                        val width = (size.width - 2 * padding).coerceAtLeast(1f)
                        var dragging = false
                        var pan = false
                        while (true) {
                            val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) break
                            val delta = change.position - down.position
                            if (!dragging && delta.getDistance() > viewConfiguration.touchSlop) {
                                // Mostly vertical: hand the gesture to the list so it can scroll.
                                if (abs(delta.y) > abs(delta.x)) {
                                    selected = null
                                    break
                                }
                                dragging = true
                                pan = canPan && change.uptimeMillis - down.uptimeMillis < viewConfiguration.longPressTimeoutMillis
                                if (pan) selected = null
                            }
                            if (dragging) {
                                change.consume()
                                if (pan) currentPan(to - (delta.x / width * (to - from)).toLong())
                                else pick(change.position.x)
                            }
                        }
                    }
                }) {
                val padding = inset.toPx()
                val chartHeight = size.height - 2 * padding
                val baseline = size.height - padding
                fun x(time: Long) =
                    padding + ((time - start).toDouble() / (end - start) * (size.width - 2 * padding)).toFloat()
                fun y(quantity: Int) = baseline - quantity.toFloat() / max * chartHeight
                for (fraction in listOf(0f, 0.5f, 1f)) {
                    val gridY = padding + fraction * chartHeight
                    drawLine(grid, Offset(padding, gridY), Offset(size.width - padding, gridY), 1.dp.toPx(),
                        pathEffect = if (fraction == 1f) null
                            else PathEffect.dashPathEffect(floatArrayOf(6f, 6f)))
                }
                val fill = Brush.verticalGradient(listOf(line.copy(alpha = 0.28f), line.copy(alpha = 0.02f)),
                    startY = padding, endY = baseline)
                runs.forEach { run ->
                    val stroke = Path()
                    run.forEachIndexed { index, sample ->
                        val time = sample.time
                        val quantity = requireNotNull(sample.quantity)
                        if (index == 0) stroke.moveTo(x(time), y(quantity))
                        else {
                            stroke.lineTo(x(time), y(requireNotNull(run[index - 1].quantity)))
                            stroke.lineTo(x(time), y(quantity))
                        }
                    }
                    if (run.size > 1) {
                        val area = Path().apply {
                            addPath(stroke)
                            lineTo(x(run.last().time), baseline)
                            lineTo(x(run.first().time), baseline)
                            close()
                        }
                        drawPath(area, fill)
                        drawPath(stroke, line, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                    }
                }
                fun color(sample: Sample) = when {
                    sample.available == null -> failed
                    sample.quantity == 0 -> soldOut
                    else -> line
                }
                fun point(sample: Sample) = Offset(x(sample.time), sample.quantity?.let(::y) ?: baseline)
                val dot = if (visible.size > 60) 1.6.dp.toPx() else 2.8.dp.toPx()
                runs.forEach { run ->
                    run.forEach { sample -> drawCircle(color(sample), dot, point(sample)) }
                }
                failures.forEach { drawCircle(failed, dot, point(it)) }
                marker?.let { sample ->
                    val position = point(sample)
                    drawLine(guide.copy(alpha = 0.6f), Offset(position.x, 0f), Offset(position.x, size.height),
                        1.dp.toPx())
                    drawCircle(ring, 6.dp.toPx(), position)
                    drawCircle(color(sample), 4.5.dp.toPx(), position)
                }
            }
            Row(Modifier.fillMaxWidth()) {
                Text(formatTime(start), Modifier.weight(1f), style = axis, color = scheme.onSurfaceVariant)
                Text(formatTime(end), Modifier.weight(1f), style = axis, color = scheme.onSurfaceVariant,
                    textAlign = TextAlign.End)
            }
        }
    }
}

private val CHART_HEIGHT = 120.dp
private val READOUT_HEIGHT = 30.dp

/** Bubble centered above the selected point and clamped to the chart; a hint while nothing is selected. */
@Composable
private fun Readout(hint: String, text: String?, position: Pair<Float, Float>?) {
    val scheme = MaterialTheme.colorScheme
    Layout(content = {
        if (text == null) {
            Text(hint, style = MaterialTheme.typography.labelSmall,
                color = scheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        } else {
            Text(text, Modifier.background(scheme.inverseSurface, RoundedCornerShape(8.dp))
                .padding(horizontal = 8.dp, vertical = 4.dp),
                style = MaterialTheme.typography.labelMedium, color = scheme.inverseOnSurface, maxLines = 1)
        }
    }, modifier = Modifier.fillMaxWidth().height(READOUT_HEIGHT)) { measurables, constraints ->
        val placeable = measurables.single().measure(constraints.copy(minWidth = 0, minHeight = 0))
        layout(constraints.maxWidth, constraints.maxHeight) {
            val y = (constraints.maxHeight - placeable.height) / 2
            if (position == null) placeable.place((constraints.maxWidth - placeable.width) / 2, y)
            else {
                val (padding, fraction) = position
                val center = padding + fraction * (constraints.maxWidth - 2 * padding)
                val x = (center - placeable.width / 2f).toInt()
                    .coerceIn(0, (constraints.maxWidth - placeable.width).coerceAtLeast(0))
                placeable.place(x, y)
            }
        }
    }
}

private fun describe(sample: Sample): String = when {
    sample.available == null -> "Fehler"
    sample.available == false -> "Ausverkauft"
    sample.quantity != null -> "${sample.quantity} Stk."
    else -> "Verfügbar"
} + " · " + formatTime(sample.time)

/** [samples] are sorted by time. */
internal fun nearest(samples: List<Sample>, time: Long): Sample? {
    if (samples.isEmpty()) return null
    val index = samples.binarySearch { it.time.compareTo(time) }
    if (index >= 0) return samples[index]
    val after = -index - 1
    return listOfNotNull(samples.getOrNull(after - 1), samples.getOrNull(after)).minBy { abs(it.time - time) }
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
