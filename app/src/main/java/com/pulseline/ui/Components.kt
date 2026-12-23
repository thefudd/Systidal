package com.pulseline.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Close
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.pulseline.core.SignalQuality
import com.pulseline.ui.theme.ChargingColor
import com.pulseline.ui.theme.QualityColors

@Composable
private fun isLight() = MaterialTheme.colorScheme.background.luminance() > 0.5f

/** A soft shadow under cards in light mode. None in dark mode, where shadows don't show; cards get [cardBorder] instead. */
@Composable
fun cardShadow(): Dp = if (isLight()) 3.dp else 0.dp

/** A thin outline around cards in dark mode, so their edges stay crisp. None in light mode. */
@Composable
fun cardBorder(): BorderStroke? = if (isLight()) null else BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)

@Composable
fun cardElevation() = CardDefaults.cardElevation(defaultElevation = cardShadow())

@Composable
fun SectionCard(
    modifier: Modifier = Modifier,
    title: String? = null,
    icon: ImageVector? = null,
    trailing: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        elevation = cardElevation(),
        border = cardBorder(),
    ) {
        Column(Modifier.padding(18.dp)) {
            if (title != null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (icon != null) {
                        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(8.dp))
                    }
                    Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                    trailing?.invoke()
                }
                Spacer(Modifier.height(12.dp))
            }
            content()
        }
    }
}

@Composable
fun Pill(text: String, color: Color, modifier: Modifier = Modifier) {
    Surface(shape = CircleShape, color = color.copy(alpha = 0.14f), modifier = modifier) {
        Text(
            text, color = color, style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp), maxLines = 1,
        )
    }
}

fun qualityColor(q: SignalQuality): Color = when (q) {
    SignalQuality.GOOD -> QualityColors.good
    SignalQuality.FAIR -> QualityColors.fair
    SignalQuality.POOR -> QualityColors.poor
}

@Composable
fun QualityPill(q: SignalQuality) = Pill(Fmt.quality(q), qualityColor(q))

@Composable
fun Stat(label: String, value: String, modifier: Modifier = Modifier, unit: String? = null) {
    Column(modifier) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Row(verticalAlignment = Alignment.Bottom) {
            Text(value, style = MaterialTheme.typography.titleLarge)
            if (unit != null) {
                Spacer(Modifier.width(4.dp))
                Text(unit, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(bottom = 3.dp))
            }
        }
    }
}

@Composable
fun StatRow(vararg stats: Triple<String, String, String?>) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        for ((label, value, unit) in stats) Stat(label, value, Modifier.weight(1f), unit)
    }
}

@Composable
fun Notice(text: String, icon: ImageVector, color: Color = MaterialTheme.colorScheme.secondary) {
    Surface(shape = RoundedCornerShape(14.dp), color = color.copy(alpha = 0.10f), modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.Top) {
            Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(10.dp))
            Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
        }
    }
}

@Composable
fun EmptyState(icon: ImageVector, title: String, body: String, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth().padding(vertical = 32.dp, horizontal = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(56.dp), contentAlignment = Alignment.Center) {
            Surface(shape = CircleShape, color = MaterialTheme.colorScheme.primaryContainer, modifier = Modifier.size(56.dp)) {}
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onPrimaryContainer)
        }
        Spacer(Modifier.height(12.dp))
        Text(title, style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(4.dp))
        Text(body, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

// ---------- charts ----------

private fun robustRange(v: FloatArray, from: Int, to: Int): Pair<Float, Float> {
    if (to <= from) return 0f to 1f
    val s = v.copyOfRange(from, to).sortedArray()
    val lo = s[(s.size * 0.01).toInt().coerceIn(0, s.size - 1)]
    val hi = s[(s.size * 0.99).toInt().coerceIn(0, s.size - 1)]
    val pad = (hi - lo) * 0.12f
    return if (hi > lo) (lo - pad) to (hi + pad) else (lo - 1f) to (hi + 1f)
}

/** Draws a pulse waveform; extreme motion spikes are clipped so normal beats stay readable. */
@Composable
fun WaveformChart(
    signal: FloatArray,
    modifier: Modifier = Modifier,
    from: Int = 0,
    to: Int = signal.size,
    color: Color = MaterialTheme.colorScheme.tertiary,
) {
    val grid = MaterialTheme.colorScheme.outlineVariant
    val end = to.coerceAtMost(signal.size)
    val start = from.coerceIn(0, end)
    val (lo, hi) = robustRange(signal, start, end)
    Canvas(modifier) {
        val w = size.width; val h = size.height
        for (k in 1..3) {
            val x = w * k / 3f
            drawLine(grid, Offset(x, 0f), Offset(x, h), strokeWidth = 1f)
        }
        val count = end - start
        if (count < 2) return@Canvas
        val stride = maxOf(1, count / (w.toInt() * 2).coerceAtLeast(1))
        val path = Path()
        var first = true
        var i = start
        while (i < end) {
            val x = (i - start) / (count - 1).toFloat() * w
            val v = signal[i].coerceIn(lo, hi)
            val y = h - (v - lo) / (hi - lo) * h
            if (first) { path.moveTo(x, y); first = false } else path.lineTo(x, y)
            i += stride
        }
        drawPath(path, color, style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

/**
 * A line chart of values over time, with an optional second series at the same times.
 * With [onSelect], tapping near a point selects it (by its index in [points]); tapping away
 * clears the selection. The selected point is marked with a line and a ring. Time in [charging]
 * (start..end seconds) is shaded blue with a charging symbol.
 */
@Composable
fun TrendChart(
    points: List<Pair<Long, Float>>,
    xStart: Long,
    xEnd: Long,
    modifier: Modifier = Modifier,
    yMin: Float? = null,
    yMax: Float? = null,
    color: Color = MaterialTheme.colorScheme.primary,
    second: List<Pair<Long, Float>> = emptyList(),
    secondColor: Color = MaterialTheme.colorScheme.tertiary,
    selected: Int? = null,
    onSelect: ((Int?) -> Unit)? = null,
    charging: List<LongRange> = emptyList(),
) {
    val grid = MaterialTheme.colorScheme.outlineVariant
    val bolt = androidx.compose.ui.graphics.vector.rememberVectorPainter(Icons.Rounded.Bolt)
    val ring = MaterialTheme.colorScheme.surfaceContainerLow
    val marker = MaterialTheme.colorScheme.onSurfaceVariant
    val all = points.map { it.second } + second.map { it.second }
    val lo = yMin ?: ((all.minOrNull() ?: 0f) - 5f)
    val hi = yMax ?: ((all.maxOrNull() ?: 1f) + 5f)
    val span = (xEnd - xStart).coerceAtLeast(1L).toFloat()
    val tapModifier = if (onSelect == null) Modifier else Modifier.pointerInput(points, xStart, xEnd) {
        detectTapGestures { tap ->
            val w = size.width.toFloat()
            val reach = 28.dp.toPx()
            val nearest = points.indices.minByOrNull { kotlin.math.abs((points[it].first - xStart) / span * w - tap.x) }
            val hit = nearest?.takeIf { kotlin.math.abs((points[it].first - xStart) / span * w - tap.x) <= reach }
            onSelect(hit)
        }
    }
    Canvas(modifier.then(tapModifier)) {
        val w = size.width; val h = size.height
        for (k in 0..3) {
            val y = h * k / 3f
            drawLine(grid, Offset(0f, y), Offset(w, y), strokeWidth = 1f)
        }
        fun px(t: Long) = (t - xStart) / span * w
        fun py(v: Float) = h - ((v.coerceIn(lo, hi) - lo) / (hi - lo).coerceAtLeast(0.001f)) * h
        for (c in charging) {
            val x0 = px(maxOf(c.first, xStart)); val x1 = px(minOf(c.last, xEnd))
            if (x1 <= x0) continue
            // Short charges still get a visible strip.
            val minW = 4.dp.toPx(); val mid = (x0 + x1) / 2; val half = maxOf(x1 - x0, minW) / 2
            drawRect(ChargingColor.copy(alpha = 0.18f), topLeft = Offset(mid - half, 0f), size = androidx.compose.ui.geometry.Size(half * 2, h))
            val s = 14.dp.toPx()
            drawBolt(bolt, Offset(mid, s / 2 + 2.dp.toPx()), s)
        }
        val sel = selected?.takeIf { it in points.indices }
        if (sel != null) {
            val x = px(points[sel].first)
            drawLine(marker.copy(alpha = 0.5f), Offset(x, 0f), Offset(x, h), strokeWidth = 1.5.dp.toPx())
        }
        for ((series, c) in listOf(points to color, second to secondColor)) {
            if (series.isEmpty()) continue
            val sorted = series.sortedBy { it.first }
            val path = Path()
            sorted.forEachIndexed { idx, (t, v) ->
                if (idx == 0) path.moveTo(px(t), py(v)) else path.lineTo(px(t), py(v))
            }
            if (sorted.size > 1) drawPath(path, c.copy(alpha = 0.55f), style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
            for ((t, v) in sorted) drawCircle(c, radius = 3.5.dp.toPx(), center = Offset(px(t), py(v)))
            if (sel != null && sel in series.indices) {
                val center = Offset(px(series[sel].first), py(series[sel].second))
                drawCircle(c, radius = 7.dp.toPx(), center = center)
                drawCircle(ring, radius = 3.5.dp.toPx(), center = center)
            }
        }
    }
}

/** Explains the blue marks on a chart. */
@Composable
fun ChargingNote() {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Rounded.Bolt, contentDescription = null, tint = ChargingColor, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(4.dp))
        Text("Blue: the band was charging, so it recorded nothing then.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Draws the charging symbol centred on [center], [size] pixels square. */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawBolt(
    bolt: androidx.compose.ui.graphics.painter.Painter, center: Offset, size: Float,
) {
    translate(center.x - size / 2, center.y - size / 2) {
        with(bolt) { draw(androidx.compose.ui.geometry.Size(size, size), colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(ChargingColor)) }
    }
}

/** Whether the Hilo app is on this phone. Checked each time a screen opens, so installing or removing it is noticed. */
@Composable
fun rememberHiloInstalled(): Boolean {
    val context = androidx.compose.ui.platform.LocalContext.current
    return androidx.compose.runtime.remember { com.pulseline.engine.Hilo.installed(context) }
}

/** The display waveform of one recording, loaded from its file in the background (empty until ready). */
@Composable
fun rememberDisplay(recordId: String?): FloatArray {
    val context = androidx.compose.ui.platform.LocalContext.current
    val state = androidx.compose.runtime.produceState(FloatArray(0), recordId) {
        value = if (recordId == null) FloatArray(0)
        else kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { com.pulseline.engine.Engine.get(context).display(recordId) }
    }
    return state.value
}

/** The panel under a chart showing the tapped reading. */
@Composable
fun SelectedPoint(title: String, detail: String, onClose: () -> Unit, action: (@Composable () -> Unit)? = null) {
    Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surfaceContainerHighest, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(start = 14.dp, top = 8.dp, bottom = 8.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            action?.invoke()
            androidx.compose.material3.IconButton(onClick = onClose) {
                Icon(androidx.compose.material.icons.Icons.Rounded.Close, contentDescription = "Close")
            }
        }
    }
}

/**
 * Vertical bars, e.g. minutes moving per hour. Bars whose index is in [charging] get a blue track
 * and a charging symbol, for time the band spent on its charger.
 */
@Composable
fun BarChart(
    values: List<Float>,
    maxValue: Float,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.primary,
    charging: Set<Int> = emptySet(),
) {
    val track = MaterialTheme.colorScheme.surfaceContainerHighest
    val bolt = androidx.compose.ui.graphics.vector.rememberVectorPainter(Icons.Rounded.Bolt)
    Canvas(modifier) {
        if (values.isEmpty()) return@Canvas
        val slot = size.width / values.size
        val barW = slot * 0.62f
        val r = androidx.compose.ui.geometry.CornerRadius(barW / 2, barW / 2)
        values.forEachIndexed { i, v ->
            val x = i * slot + (slot - barW) / 2
            val charged = i in charging
            drawRoundRect(if (charged) ChargingColor.copy(alpha = 0.3f) else track, topLeft = Offset(x, 0f), size = androidx.compose.ui.geometry.Size(barW, size.height), cornerRadius = r)
            if (charged) drawBolt(bolt, Offset(x + barW / 2, minOf(slot, 14.dp.toPx()) / 2 + 2.dp.toPx()), minOf(slot, 14.dp.toPx()))
            val bh = (v / maxValue.coerceAtLeast(0.001f)).coerceIn(0f, 1f) * size.height
            if (bh > 0f) drawRoundRect(color, topLeft = Offset(x, size.height - bh), size = androidx.compose.ui.geometry.Size(barW, bh), cornerRadius = r)
        }
    }
}
