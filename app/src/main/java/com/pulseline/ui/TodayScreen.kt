package com.pulseline.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.DirectionsWalk
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.MonitorHeart
import androidx.compose.material.icons.rounded.Science
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.Watch
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.material3.TextButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material.icons.rounded.History
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import com.pulseline.ble.GattClient
import com.pulseline.core.BpModel
import com.pulseline.core.Charging
import com.pulseline.core.SignalQuality
import com.pulseline.data.hidesEstimateOf

@Composable
fun TodayScreen(
    state: UiState,
    onSync: () -> Unit,
    onOpen: (String) -> Unit,
    onCalibrate: () -> Unit,
    onDevices: () -> Unit,
    order: List<String> = TodayCards.DEFAULT,
    onOrder: (List<String>) -> Unit = {},
    onSleep: () -> Unit = {},
    onEditSleep: (java.time.LocalDate) -> Unit = {},
    medications: @Composable () -> Unit = {},
) {
    val usable = state.recordings.filter { it.analysis.quality != SignalQuality.POOR && it.analysis.heartRate != null }
    val latest = usable.firstOrNull()

    var arranging by rememberSaveable { mutableStateOf(false) }
    BackHandler(enabled = arranging) { arranging = false }
    if (arranging) {
        ArrangeCards(order, onOrder, onDone = { arranging = false })
        return
    }
    val haptics = LocalHapticFeedback.current

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // A long press anywhere on a card opens Arrange cards.
        for (card in order) Box(Modifier.fillMaxWidth().onLongPress {
            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
            arranging = true
        }) {
            when (card) {
                TodayCards.BAND -> SectionCard(title = "Band", icon = Icons.Rounded.Watch, trailing = {
                    val s = state.bandState
                    Pill(
                        when (s) { GattClient.State.CONNECTED -> "Connected"; GattClient.State.CONNECTING -> "Connecting"; else -> "Not connected" },
                        if (s == GattClient.State.CONNECTED) com.pulseline.ui.theme.QualityColors.good else MaterialTheme.colorScheme.outline,
                    )
                }) {
                    if (state.bandAddress == null) {
                        Text("No band chosen yet.", style = MaterialTheme.typography.bodyMedium)
                        Spacer(Modifier.height(12.dp))
                        Button(onClick = onDevices) { Text("Choose band") }
                    } else {
                        StatRow(
                            Triple("Battery", state.bandInfo.battery?.toString() ?: "–", "%"),
                            Triple("Brought in", state.lastSyncNew.takeIf { it >= 0 }?.toString() ?: "–", "rec."),
                            Triple("Last sync", Fmt.ago(state.lastSync), null),
                        )
                        Spacer(Modifier.height(14.dp))
                        Button(onClick = onSync, enabled = state.busy == null, modifier = Modifier.fillMaxWidth()) {
                            Icon(Icons.Rounded.Sync, contentDescription = null)
                            Spacer(Modifier.width(8.dp))
                            Text(if (state.busy == "Syncing") (state.progress ?: "Syncing…") else "Sync now")
                        }
                        Spacer(Modifier.height(10.dp))
                        val hilo = rememberHiloInstalled()
                        Notice(
                            when {
                                state.clearAfterSync -> "Clearing is on: the band deletes data after each sync once it's saved here."
                                hilo -> "Close the Hilo app first. Systidal leaves all data on the band, so Hilo still gets it."
                                else -> "Clearing is off, so data stays on the band and it will fill up. Turn on clearing in Devices."
                            },
                            Icons.Rounded.Info,
                        )
                    }
                }

                TodayCards.BP_ESTIMATE -> SectionCard(title = "Blood pressure estimate", icon = Icons.Rounded.Science, trailing = { Pill("Experimental", MaterialTheme.colorScheme.tertiary) }) {
                    val model = state.model
                    val latestEstimate = state.recordings.firstOrNull { it.estimate != null }
                    if (model != null && model.usable && latestEstimate != null) {
                        val (sys, dia) = latestEstimate.estimate!!
                        Row(verticalAlignment = Alignment.Bottom) {
                            Text("$sys/$dia", style = MaterialTheme.typography.headlineSmall)
                            Spacer(Modifier.width(6.dp))
                            Text("mmHg · ${Fmt.dayTime(latestEstimate.record.endTimeSec)}", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "Estimated from your pulse shape. Not a medical measurement: use your cuff for anything that matters.",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (state.recordings.any { it.record.endTimeSec > latestEstimate.record.endTimeSec && model.hidesEstimateOf(it) }) {
                            Spacer(Modifier.height(4.dp))
                            Text(
                                "Newer recordings have no estimate because their pulse is too different from your paired readings.",
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Spacer(Modifier.height(12.dp))
                        CalibrationAdviceBlock(state, onCalibrate)
                    } else if (model != null && model.usable) {
                        Text(
                            "No estimate to show: your recordings so far are too noisy, or too different from your paired readings, to estimate reliably.",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Spacer(Modifier.height(12.dp))
                        CalibrationAdviceBlock(state, onCalibrate)
                    } else {
                        val clean = state.pairs.count { it.usable }
                        val days = state.model?.daysUsed ?: 0
                        val text = when {
                            clean < BpModel.MIN_PAIRS || days < BpModel.MIN_DAYS ->
                                "Estimates unlock once the model passes its test, which needs at least ${BpModel.MIN_PAIRS} clean readings " +
                                    "over ${BpModel.MIN_DAYS} different days. You have $clean over $days day${if (days == 1) "" else "s"}."
                            else -> "With $clean readings over $days days, the model doesn't yet predict new days better than your average, so estimates stay hidden. More days at different times can help."
                        }
                        Text(text, style = MaterialTheme.typography.bodyMedium)
                        Spacer(Modifier.height(10.dp))
                        LinearProgressIndicator(
                            progress = { minOf(clean.toFloat() / BpModel.MIN_PAIRS, days.toFloat() / BpModel.MIN_DAYS).coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Spacer(Modifier.height(12.dp))
                        CalibrationAdviceBlock(state, onCalibrate)
                    }
                }
                TodayCards.BP_HISTORY -> SectionCard(title = "Blood pressure history", icon = Icons.Rounded.History) {
                    val history = state.bpHistory
                    if (history.isEmpty()) {
                        Text(
                            "No cuff readings yet. Readings you take on the Calibrate tab appear here.",
                            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else {
                        val latest = history.first().reading!!
                        Row(verticalAlignment = Alignment.Bottom) {
                            Text("${latest.systolic}/${latest.diastolic}", style = MaterialTheme.typography.headlineSmall)
                            Spacer(Modifier.width(6.dp))
                            Text(
                                "mmHg · latest, ${Fmt.dayTime(history.first().timeSec)}",
                                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (history.size >= 2) {
                            val nowSec = System.currentTimeMillis() / 1000
                            val from = minOf(history.last().timeSec, nowSec - 7 * 86_400L)
                            var picked by remember(history) { mutableStateOf<Int?>(null) }
                            Spacer(Modifier.height(12.dp))
                            TrendChart(
                                points = history.map { it.timeSec to it.reading!!.systolic.toFloat() },
                                second = history.map { it.timeSec to it.reading!!.diastolic.toFloat() },
                                xStart = from - 3600, xEnd = nowSec + 3600,
                                modifier = Modifier.fillMaxWidth().height(130.dp),
                                selected = picked,
                                onSelect = { picked = it },
                            )
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(Fmt.day(Fmt.date(from)), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text("Tap a point for the reading", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text("Now", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            picked?.let { i -> history.getOrNull(i) }?.let { e ->
                                val r = e.reading!!
                                // Readings taken minutes apart sit on top of each other, so list the whole session too.
                                val session = history.filter { kotlin.math.abs(it.timeSec - e.timeSec) <= 2 * 3600 }
                                Spacer(Modifier.height(8.dp))
                                SelectedPoint(
                                    title = "${r.systolic}/${r.diastolic} mmHg",
                                    detail = "${Fmt.dayTime(e.timeSec)} · mean ${r.mean} · pulse ${r.pulse}" +
                                        if (session.size > 1) "\n${session.size} readings that session: " +
                                            session.sortedBy { it.timeSec }.joinToString(", ") { "${it.reading!!.systolic}/${it.reading.diastolic}" } else "",
                                    onClose = { picked = null },
                                )
                            }
                        }
                        Spacer(Modifier.height(12.dp))
                        var showAll by remember { mutableStateOf(false) }
                        val shown = if (showAll) history else history.take(5)
                        shown.forEachIndexed { i, e ->
                            val r = e.reading!!
                            if (i > 0) HorizontalDivider(Modifier.padding(vertical = 6.dp))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(Fmt.dayTime(e.timeSec), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                                Text("${r.systolic}/${r.diastolic}", style = MaterialTheme.typography.titleMedium)
                                Spacer(Modifier.width(10.dp))
                                Text("♥ ${r.pulse}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        if (history.size > 5) {
                            TextButton(onClick = { showAll = !showAll }) {
                                Text(if (showAll) "Show fewer" else "Show all ${history.size} readings")
                            }
                        }
                    }
                }

                TodayCards.ACTIVITY -> {
                val start = Fmt.startOfToday()
                val todayEntries = state.activity.filter { it.timeSec >= start }
                val stepEntries = todayEntries.mapNotNull { e -> e.steps?.let { e.timeSec to it } }
                val summaries = todayEntries.mapNotNull { e -> e.summary?.let { e.timeSec to it } }
                SectionCard(title = "Activity today", icon = Icons.AutoMirrored.Rounded.DirectionsWalk) {
                    if (stepEntries.isEmpty() && summaries.isEmpty()) {
                        Text("No activity data for today yet. Sync to fetch it.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    } else {
                        val steps = stepEntries.sumOf { it.second }
                        Row(verticalAlignment = Alignment.Bottom) {
                            Text("%,d".format(steps), style = MaterialTheme.typography.displayMedium)
                            Spacer(Modifier.width(6.dp))
                            Text("steps", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(bottom = 10.dp))
                        }
                        Text(
                            "As of ${Fmt.time((stepEntries.maxOfOrNull { it.first } ?: summaries.maxOf { it.first }))}, the band's last 10-minute summary",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(12.dp))
                        val byHour = FloatArray(24)
                        for ((t, n) in stepEntries) byHour[((t - start) / 3600).toInt().coerceIn(0, 23)] += n.toFloat()
                        val chargedHours = (0 until 24).filter { h -> Charging.secondsWithin(state.charging, start + h * 3600L, start + (h + 1) * 3600L) > 0 }.toSet()
                        BarChart(byHour.toList(), maxValue = maxOf(250f, byHour.max()), modifier = Modifier.fillMaxWidth().height(80.dp), charging = chargedHours)
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            for (label in listOf("12 am", "6 am", "12 pm", "6 pm", "")) {
                                Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        val chargedSec = Charging.secondsWithin(state.charging, start, System.currentTimeMillis() / 1000)
                        if (summaries.isNotEmpty()) {
                            Spacer(Modifier.height(12.dp))
                            val stats = listOfNotNull(
                                Triple("Moving", (summaries.sumOf { it.second.movingSec } / 60).toString(), "min"),
                                Triple("Band worn", "%.1f".format(summaries.sumOf { 600 - it.second.notWornSec } / 3600.0), "h"),
                                if (chargedSec > 0) Triple("Charging", ((chargedSec + 30) / 60).toString(), "min") else null,
                            )
                            StatRow(*stats.toTypedArray())
                        }
                        if (chargedHours.isNotEmpty()) {
                            Spacer(Modifier.height(8.dp))
                            ChargingNote()
                        }
                    }
                }

                }
                TodayCards.SLEEP -> {
                val lastNight = state.sleep.lastOrNull()?.takeIf { !it.date.isBefore(java.time.LocalDate.now().minusDays(1)) }
                SectionCard(title = "Sleep", icon = Icons.Rounded.Bedtime) {
                    if (lastNight == null) {
                        Text(
                            "Wear the band overnight and sync in the morning to see last night's sleep, resting heart rate and HRV.",
                            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (state.sleep.isNotEmpty()) TextButton(onClick = onSleep) { Text("All nights") }
                    } else {
                        val v = state.nights.firstOrNull { it.date == lastNight.date }
                        Row(verticalAlignment = Alignment.Bottom) {
                            Text(Fmt.duration(lastNight.asleepSec.toLong()), style = MaterialTheme.typography.displayMedium)
                            Spacer(Modifier.width(6.dp))
                            Text(if (lastNight.date == java.time.LocalDate.now()) "asleep" else "asleep, ${Fmt.night(lastNight.date)}", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(bottom = 10.dp))
                        }
                        Text(
                            "${Fmt.time(lastNight.startSec)} – ${Fmt.time(lastNight.endSec)} · awake ${Fmt.duration(lastNight.awakeSec)} in between",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(12.dp))
                        StatRow(
                            Triple("Resting heart rate", v?.restingHeartRate?.let { Math.round(it).toString() } ?: "–", "bpm"),
                            Triple("HRV", v?.hrvMs?.let { Math.round(it).toString() } ?: "–", "ms"),
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            (if (lastNight.edited) "You corrected this night's times; time asleep leaves out stretches the band saw you awake. "
                            else "Sleep is the band's own detection. ") +
                                "Resting heart rate and HRV come from clean recordings taken while you slept; HRV is a rough estimate.",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Row {
                            TextButton(onClick = { onEditSleep(lastNight.date) }) { Text("Edit times") }
                            TextButton(onClick = onSleep) { Text("All nights") }
                        }
                    }
                }
                }

                TodayCards.PULSE -> Card(
                    modifier = Modifier.fillMaxWidth().clickable(enabled = latest != null) { latest?.let { onOpen(it.record.id) } },
                    shape = RoundedCornerShape(24.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                    elevation = cardElevation(),
                    border = cardBorder(),
                ) {
                    Column(Modifier.padding(20.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.Favorite, contentDescription = null, tint = MaterialTheme.colorScheme.tertiary)
                            Spacer(Modifier.width(8.dp))
                            Text("Latest pulse", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onPrimaryContainer)
                        }
                        if (latest == null) {
                            Spacer(Modifier.height(8.dp))
                            Text(
                                if (state.bandAddress == null) "Choose your band in Devices, then sync." else "Sync to download your recordings.",
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                            )
                        } else {
                            Row(verticalAlignment = Alignment.Bottom) {
                                Text(Fmt.bpm(latest.analysis.heartRate), style = MaterialTheme.typography.displayMedium, color = MaterialTheme.colorScheme.onPrimaryContainer)
                                Spacer(Modifier.width(6.dp))
                                Text("bpm", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onPrimaryContainer, modifier = Modifier.padding(bottom = 10.dp))
                            }
                            Text(
                                "${Fmt.dayTime(latest.record.endTimeSec)} · ${Fmt.quality(latest.analysis.quality).lowercase()}",
                                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onPrimaryContainer,
                            )
                            Spacer(Modifier.height(12.dp))
                            WaveformChart(rememberDisplay(latest.record.id), Modifier.fillMaxWidth().height(72.dp), from = 1000, to = 1800)
                        }
                    }
                }

                TodayCards.HEART_RATE -> {
                val since = System.currentTimeMillis() / 1000 - 24 * 3600
                val hr24Items = usable.filter { it.record.endTimeSec >= since }
                val hr24 = hr24Items.map { it.record.endTimeSec to it.analysis.heartRate!!.toFloat() }
                SectionCard(title = "Heart rate, last 24 hours", icon = Icons.Rounded.MonitorHeart) {
                    if (hr24.size < 2) {
                        Text("Not enough clean recordings in the last day yet.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    } else {
                        val values = hr24.map { it.second }
                        StatRow(
                            Triple("Average", Math.round(values.average()).toString(), "bpm"),
                            Triple("Lowest", Math.round(values.min()).toString(), "bpm"),
                            Triple("Highest", Math.round(values.max()).toString(), "bpm"),
                        )
                        Spacer(Modifier.height(12.dp))
                        var picked by remember(hr24) { mutableStateOf<Int?>(null) }
                        TrendChart(
                            hr24, since, System.currentTimeMillis() / 1000, Modifier.fillMaxWidth().height(120.dp),
                            selected = picked, onSelect = { picked = it }, charging = state.charging,
                        )
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("24 h ago", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text("Tap a point for the reading", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text("Now", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (Charging.secondsWithin(state.charging, since, System.currentTimeMillis() / 1000) > 0) {
                            Spacer(Modifier.height(8.dp))
                            ChargingNote()
                        }
                        picked?.let { i -> hr24Items.getOrNull(i) }?.let { item ->
                            Spacer(Modifier.height(8.dp))
                            SelectedPoint(
                                title = "${Fmt.bpm(item.analysis.heartRate)} bpm",
                                detail = "${Fmt.dayTime(item.record.endTimeSec)} · ${Fmt.quality(item.analysis.quality).lowercase()}" +
                                    (item.analysis.rmssdMs?.let { " · HRV ${Math.round(it)} ms" } ?: ""),
                                onClose = { picked = null },
                                action = { TextButton(onClick = { onOpen(item.record.id) }) { Text("View") } },
                            )
                        }
                    }
                }

                }
                TodayCards.MEDICATIONS -> medications()
            }
        }

        Spacer(Modifier.height(8.dp))
    }
}
