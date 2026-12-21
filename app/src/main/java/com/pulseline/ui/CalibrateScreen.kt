package com.pulseline.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.MonitorHeart
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.pulseline.ble.GattClient
import com.pulseline.core.BpModel
import com.pulseline.data.PairItem
import com.pulseline.ui.theme.QualityColors
import kotlinx.coroutines.delay
import kotlin.time.Duration.Companion.milliseconds

@Composable
fun CalibrateScreen(vm: MainViewModel, state: UiState, onDevices: () -> Unit) {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { now = System.currentTimeMillis(); delay(500.milliseconds) } }
    var confirmDelete by remember { mutableStateOf<PairItem?>(null) }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        val hilo = rememberHiloInstalled()
        SectionCard(title = "Before you start", icon = Icons.Rounded.Info) {
            val steps = listOfNotNull(
                if (hilo) "Force stop the Hilo app so it doesn't interfere." else null,
                "Sit for 5 minutes, back supported, feet flat, legs uncrossed.",
                "Cuff on your bare upper arm on the other side from the band, at heart level.",
                "Rest the band arm on a table. Keep still and don't talk while measuring.",
            )
            steps.forEachIndexed { i, s ->
                Row(Modifier.padding(vertical = 3.dp)) {
                    Text("${i + 1}.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary, modifier = Modifier.width(22.dp))
                    Text(s, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }

        if (state.bandAddress == null || state.cuffAddress == null) {
            SectionCard(title = "Devices needed") {
                Text(
                    "Choose your " + listOfNotNull(
                        "band".takeIf { state.bandAddress == null },
                        "cuff".takeIf { state.cuffAddress == null },
                    ).joinToString(" and ") + " in Devices to take paired readings.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Spacer(Modifier.height(12.dp))
                Button(onClick = onDevices) { Text("Open Devices") }
            }
        } else {
            SectionCard(title = "Paired reading", icon = Icons.Rounded.MonitorHeart) {
                DeviceLine("Band", state.bandState, state.bandInfo.battery)
                DeviceLine("Cuff", state.cuffState, state.cuffBattery)
                Spacer(Modifier.height(12.dp))
                HorizontalDivider()
                Spacer(Modifier.height(12.dp))
                CalibrationStep(vm, state, now)
            }
        }

        val clean = state.pairs.count { it.usable }
        SectionCard(title = "Schedule", icon = Icons.Rounded.Speed) {
            StatRow(
                Triple("Clean pairs", clean.toString(), null),
                Triple("Days so far", "${state.model?.daysUsed ?: 0} of ${BpModel.MIN_DAYS}", null),
                Triple("Fully calibrated", "${com.pulseline.core.CalibrationPlan.FULL_DAYS} days", null),
            )
            Spacer(Modifier.height(12.dp))
            CalibrationAdviceBlock(state, onCalibrate = {}, showButton = false)
            Spacer(Modifier.height(10.dp))
            Text(
                phaseText(calibrationAdvice(state, now / 1000)) +
                    " Varying the time of day lets the model see your pressure both higher and lower.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        if (state.pairs.isNotEmpty()) {
            SectionCard(title = "Paired readings", icon = Icons.Rounded.History) {
                state.pairs.forEachIndexed { i, p ->
                    if (i > 0) HorizontalDivider(Modifier.padding(vertical = 6.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("${p.pair.reading.systolic}/${p.pair.reading.diastolic} mmHg", style = MaterialTheme.typography.titleMedium)
                            Text(
                                "${Fmt.dayTime(p.pair.timeSec)} · pulse ${p.pair.reading.pulse}" +
                                    (p.best?.analysis?.heartRate?.let { " · band ${Math.round(it)}" } ?: ""),
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (p.usable) Pill("Used", QualityColors.good) else Pill("Not used", QualityColors.poor)
                        IconButton(onClick = { confirmDelete = p }) {
                            Icon(Icons.Rounded.Delete, contentDescription = "Delete reading", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
    }

    confirmDelete?.let { p ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text("Delete this reading?") },
            text = { Text("${p.pair.reading.systolic}/${p.pair.reading.diastolic} from ${Fmt.dayTime(p.pair.timeSec)} will be removed from the model. Its band recording stays in Recordings.") },
            confirmButton = { TextButton(onClick = { vm.deletePair(p.pair.id); confirmDelete = null }) { Text("Delete") } },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun DeviceLine(name: String, s: GattClient.State, battery: Int?) {
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(name, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        if (battery != null && s == GattClient.State.CONNECTED) {
            Text("$battery%  ", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Pill(
            when (s) { GattClient.State.CONNECTED -> "Connected"; GattClient.State.CONNECTING -> "Connecting"; else -> "Connects when needed" },
            if (s == GattClient.State.CONNECTED) QualityColors.good else MaterialTheme.colorScheme.outline,
        )
    }
}

@Composable
private fun CalibrationStep(vm: MainViewModel, state: UiState, now: Long) {
    val idle = state.busy == null
    val cooldown = ((state.cooldownUntilMs - now) / 1000).coerceAtLeast(0)
    when (val cal = state.cal) {
        is CalStep.Idle -> {
            Text(
                "Start with a signal check: the band records for 30 seconds while you sit still. If the signal is clean, take the paired reading. The cuff will inflate.",
                style = MaterialTheme.typography.bodyMedium,
            )
            Spacer(Modifier.height(14.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                FilledTonalButton(onClick = vm::signalCheck, enabled = idle) { Text("Signal check") }
                Button(onClick = vm::measurePaired, enabled = idle && cooldown == 0L) {
                    Text(if (cooldown > 0) "Rest ${cooldown}s" else "Paired reading")
                }
            }
            if (state.busy != null && state.progress != null) {
                Spacer(Modifier.height(10.dp))
                Text(state.progress, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        is CalStep.Checking -> Working(cal.status, state.progress, "Cancel") { vm.cancel() }
        is CalStep.Measuring -> {
            val secs = ((now - cal.startedAtMs) / 1000).coerceAtLeast(0)
            Working("${cal.status} · ${secs}s", state.progress, "Stop") { vm.cancel() }
            Spacer(Modifier.height(8.dp))
            Text(
                "To release the cuff at any time, press the button on the cuff.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        is CalStep.CheckDone -> {
            val a = cal.item?.analysis
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    if (cal.ok) Icons.Rounded.CheckCircle else Icons.Rounded.Warning, contentDescription = null,
                    tint = if (cal.ok) QualityColors.good else QualityColors.fair, modifier = Modifier.size(28.dp),
                )
                Spacer(Modifier.width(10.dp))
                Column {
                    Text(if (cal.ok) "Signal looks good" else "Signal too noisy", style = MaterialTheme.typography.titleMedium)
                    if (a != null) Text("${Fmt.bpm(a.heartRate)} bpm · ${Fmt.quality(a.quality).lowercase()}", style = MaterialTheme.typography.bodySmall)
                }
            }
            val display = rememberDisplay(cal.item?.record?.id)
            if (a != null && display.isNotEmpty()) {
                Spacer(Modifier.height(10.dp))
                WaveformChart(display, Modifier.fillMaxWidth().height(70.dp), from = 1000, to = 1800)
            }
            Spacer(Modifier.height(10.dp))
            Text(
                if (cal.ok) "Ready for the paired reading." else "Keep the band arm still and supported, check the band is snug, then check again.",
                style = MaterialTheme.typography.bodyMedium,
            )
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(onClick = vm::signalCheck, enabled = idle) { Text("Check again") }
                Button(onClick = vm::measurePaired, enabled = idle && cal.ok && cooldown == 0L) {
                    Text(if (cooldown > 0) "Rest ${cooldown}s" else "Paired reading")
                }
            }
        }
        is CalStep.Done -> {
            val r = cal.reading
            if (r != null) {
                Text("${r.systolic}/${r.diastolic}", style = MaterialTheme.typography.displayMedium)
                Text(
                    "mmHg · mean ${r.mean} · pulse ${r.pulse}" + (cal.pair?.best?.analysis?.heartRate?.let { " · band ${Math.round(it)} bpm" } ?: ""),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.height(10.dp))
            Notice(cal.note, Icons.Rounded.Info, if (cal.pair?.usable == true) QualityColors.good else QualityColors.fair)
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(onClick = vm::resetCalibration) { Text("Done") }
                Button(onClick = vm::measurePaired, enabled = idle && cooldown == 0L) {
                    Text(if (cooldown > 0) "Next in ${cooldown}s" else "Another reading")
                }
            }
        }
        is CalStep.Failed -> {
            Notice(cal.message, Icons.Rounded.Warning, QualityColors.fair)
            Spacer(Modifier.height(12.dp))
            OutlinedButton(onClick = vm::resetCalibration, enabled = idle) { Text("Start over") }
        }
    }
    if (state.cal is CalStep.Idle && state.cuffState != GattClient.State.CONNECTED && state.cuffAddress != null) {
        Spacer(Modifier.height(10.dp))
        TextButton(onClick = vm::connectCuffNow, enabled = idle) { Text("Connect to cuff now") }
    }
}

@Composable
private fun Working(status: String, detail: String?, action: String, onAction: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 3.dp)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(status, style = MaterialTheme.typography.titleMedium)
            if (detail != null) Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        TextButton(onClick = onAction) { Text(action) }
    }
}
