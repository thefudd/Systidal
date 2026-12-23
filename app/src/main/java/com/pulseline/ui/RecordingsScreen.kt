package com.pulseline.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.MonitorHeart
import androidx.compose.material.icons.rounded.Timeline
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.pulseline.core.PulseFeatures
import com.pulseline.data.RecordingItem
import com.pulseline.data.hidesEstimateOf
import com.pulseline.ui.theme.Mono

private fun kindLabel(item: RecordingItem): String = when {
    item.pairId != null -> "Paired with cuff"
    item.record.isOnDemand -> "Signal check"
    else -> "Scheduled"
}

@Composable
fun RecordingsScreen(state: UiState, onOpen: (String) -> Unit) {
    if (state.recordings.isEmpty()) {
        EmptyState(
            Icons.Rounded.Timeline, "No recordings yet",
            if (state.loaded) "Sync from the Today tab to download the band's recordings." else "Loading…",
        )
        return
    }
    val groups = remember(state.recordings) { state.recordings.groupBy { Fmt.date(it.record.endTimeSec) } }
    LazyColumn(
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        groups.forEach { (day, dayItems) ->
            item(key = "h_$day") {
                Row(Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(Fmt.day(day), style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                    val hrs = dayItems.filter { it.analysis.quality != com.pulseline.core.SignalQuality.POOR }.mapNotNull { it.analysis.heartRate }
                    if (hrs.isNotEmpty()) {
                        Text(
                            "${dayItems.size} recordings · avg ${Math.round(hrs.average())} bpm",
                            style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            items(dayItems, key = { it.record.id }) { item -> RecordingRow(item) { onOpen(item.record.id) } }
        }
    }
}

@Composable
private fun RecordingRow(item: RecordingItem, onClick: () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        elevation = cardElevation(),
        border = cardBorder(),
    ) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(Fmt.time(item.record.endTimeSec), style = MaterialTheme.typography.titleMedium)
                Text(kindLabel(item), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Column(horizontalAlignment = Alignment.End) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Favorite, contentDescription = null, tint = MaterialTheme.colorScheme.tertiary, modifier = Modifier.padding(end = 4.dp))
                    Text(
                        if (item.analysis.quality == com.pulseline.core.SignalQuality.POOR) "–" else "${Fmt.bpm(item.analysis.heartRate)} bpm",
                        style = MaterialTheme.typography.titleMedium,
                    )
                }
                Spacer(Modifier.height(4.dp))
                QualityPill(item.analysis.quality)
            }
            Spacer(Modifier.width(4.dp))
            Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
fun RecordingDetail(item: RecordingItem, state: UiState) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val a = item.analysis
    val pair = item.pairId?.let { id -> state.pairs.firstOrNull { it.pair.id == id } }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Column {
            Text(Fmt.dayTime(item.record.endTimeSec), style = MaterialTheme.typography.headlineSmall)
            Text("${kindLabel(item)} · 30-second optical recording", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }

        SectionCard(title = "Pulse waveform", icon = Icons.Rounded.MonitorHeart, trailing = { QualityPill(a.quality) }) {
            Text("Full 30 seconds", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(6.dp))
            val display = rememberDisplay(item.record.id)
            if (remember(item.record.id) { com.pulseline.engine.Engine.get(context).isArchived(item.record.id) }) {
                Text(
                    "This recording came from a light backup, which keeps its measurements but not its waveform.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                return@SectionCard
            }
            WaveformChart(display, Modifier.fillMaxWidth().height(110.dp))
            Spacer(Modifier.height(14.dp))
            Text("Close-up, 5 seconds", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(6.dp))
            WaveformChart(display, Modifier.fillMaxWidth().height(110.dp), from = 1250, to = 1750)
            Spacer(Modifier.height(8.dp))
            Text(
                "Filtered so each heartbeat points up. Large spikes from movement are cut off at the edges.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        SectionCard(title = "Measurements") {
            StatRow(
                Triple("Heart rate", Fmt.bpm(a.heartRate), "bpm"),
                Triple("Clean beats", a.cleanBeats.toString(), null),
            )
            Spacer(Modifier.height(12.dp))
            StatRow(
                Triple("Beat variation", a.beatVariation?.let { "%.0f".format(it * 100) } ?: "–", "%"),
                Triple("Movement", "%.0f".format(a.motionFraction * 100), "%"),
            )
            if (item.estimate != null) {
                Spacer(Modifier.height(12.dp))
                StatRow(Triple("Experimental BP", "${item.estimate.first}/${item.estimate.second}", "mmHg"))
            }
            if (state.model.hidesEstimateOf(item)) {
                Spacer(Modifier.height(12.dp))
                Text(
                    "No blood pressure estimate: this pulse is too different from your paired readings.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (a.quality == com.pulseline.core.SignalQuality.POOR) {
                Spacer(Modifier.height(12.dp))
                Text(
                    "This recording was too irregular or had too much movement to analyse reliably.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        if (pair != null) {
            SectionCard(title = "Cuff reading taken with this recording") {
                val r = pair.pair.reading
                StatRow(
                    Triple("Blood pressure", "${r.systolic}/${r.diastolic}", "mmHg"),
                    Triple("Mean", r.mean.toString(), "mmHg"),
                    Triple("Cuff pulse", r.pulse.toString(), "bpm"),
                )
            }
        }

        val f = a.features
        if (f != null) {
            SectionCard(title = "Pulse shape", icon = Icons.Rounded.Tune) {
                val labels = listOf(
                    "Heart rate (bpm)", "Rise time (ms)", "Rise, share of beat", "Half-rise, share of beat",
                    "Width at 25%", "Width at 50%", "Width at 75%", "Area after rise", "Steepest point, share of beat",
                )
                PulseFeatures.NAMES.indices.forEach { i ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                        Text(labels.getOrElse(i) { PulseFeatures.NAMES[i] }, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                        Text(
                            if (i <= 1) "%.0f".format(f.values[i]) else "%.2f".format(f.values[i]),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    "Averaged over the cleanest beats (match ${"%.0f".format((a.templateMatch ?: 0.0) * 100)}%).",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        SectionCard(title = "Technical") {
            Text("Record ${item.record.id}", style = Mono)
            Text("Header ${item.record.headerHex}", style = Mono)
            Text("${item.record.sampleCount} samples at 100 Hz, ${item.record.sizeBytes} bytes", style = Mono)
        }
        Spacer(Modifier.height(8.dp))
    }
}
