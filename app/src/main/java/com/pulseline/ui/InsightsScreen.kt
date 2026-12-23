package com.pulseline.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.DirectionsWalk
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.MonitorHeart
import androidx.compose.material.icons.rounded.IosShare
import androidx.compose.material.icons.rounded.Science
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.pulseline.core.BpModel
import com.pulseline.core.SignalQuality
import com.pulseline.core.TargetResult
import com.pulseline.ui.theme.QualityColors
import java.time.LocalDate

@Composable
fun InsightsScreen(vm: MainViewModel, state: UiState) {

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // Heart rate by day
        val clean = state.recordings.filter { it.analysis.quality != SignalQuality.POOR && it.analysis.heartRate != null }
        val byDay = clean.groupBy { Fmt.date(it.record.endTimeSec) }
        val days = (6 downTo 0).map { LocalDate.now().minusDays(it.toLong()) }
        SectionCard(title = "Heart rate, last 7 days", icon = Icons.Rounded.Favorite) {
            if (byDay.isEmpty()) {
                Text("No clean recordings yet.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                val avgs = days.map { d -> byDay[d]?.mapNotNull { it.analysis.heartRate }?.average()?.toFloat() ?: 0f }
                val top = maxOf(100f, (avgs.maxOrNull() ?: 0f) + 10f)
                BarChart(avgs, top, Modifier.fillMaxWidth().height(110.dp), color = MaterialTheme.colorScheme.tertiary)
                Row(Modifier.fillMaxWidth()) {
                    days.forEachIndexed { i, d ->
                        Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(d.dayOfWeek.name.take(3).lowercase().replaceFirstChar { it.uppercase() }, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(if (avgs[i] > 0f) Math.round(avgs[i]).toString() else "–", style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
                Spacer(Modifier.height(6.dp))
                Text("Daily average of clean 30-second recordings, in bpm.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }

        // Steps by day
        val stepsByDay = state.activity.mapNotNull { e -> e.steps?.let { Fmt.date(e.timeSec) to it } }
            .groupBy({ it.first }, { it.second }).mapValues { it.value.sum() }
        SectionCard(title = "Steps, last 7 days", icon = Icons.AutoMirrored.Rounded.DirectionsWalk) {
            if (stepsByDay.isEmpty()) {
                Text("No step data yet. Sync to fetch it.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                val totals = days.map { (stepsByDay[it] ?: 0).toFloat() }
                BarChart(totals, maxOf(2000f, (totals.maxOrNull() ?: 0f) * 1.15f), Modifier.fillMaxWidth().height(110.dp))
                Row(Modifier.fillMaxWidth()) {
                    days.forEach { d ->
                        Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(d.dayOfWeek.name.take(3).lowercase().replaceFirstChar { it.uppercase() }, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(
                                stepsByDay[d]?.let { if (it >= 1000) "%.1fk".format(it / 1000.0) else it.toString() } ?: "–",
                                style = MaterialTheme.typography.labelMedium,
                            )
                        }
                    }
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    "Counts only cover times the band was on your wrist and its data was synced, so a day can be partial.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        // Sleep by night
        SectionCard(title = "Sleep, last 7 nights", icon = Icons.Rounded.Bedtime) {
            val byDate = state.sleep.associateBy { it.date }
            if (state.sleep.isEmpty()) {
                Text("No nights recorded yet. Wear the band to bed and sync in the morning.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                val hours = days.map { (byDate[it]?.asleepSec ?: 0) / 3600f }
                BarChart(hours, maxOf(9f, (hours.maxOrNull() ?: 0f) + 1f), Modifier.fillMaxWidth().height(110.dp), color = MaterialTheme.colorScheme.secondary)
                Row(Modifier.fillMaxWidth()) {
                    days.forEachIndexed { i, d ->
                        Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(d.dayOfWeek.name.take(3).lowercase().replaceFirstChar { it.uppercase() }, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(if (hours[i] > 0f) "%.1fh".format(hours[i]) else "–", style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
                Spacer(Modifier.height(6.dp))
                Text("Hours asleep, by the morning you woke.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }

        // Resting heart rate and HRV by night
        val recent = state.nights.filter { !it.date.isBefore(LocalDate.now().minusDays(13)) }
        val zone = java.time.ZoneId.systemDefault()
        fun at(d: LocalDate) = d.atStartOfDay(zone).toEpochSecond()
        val from = at(LocalDate.now().minusDays(13)); val to = at(LocalDate.now().plusDays(1))
        SectionCard(title = "Overnight, last 2 weeks", icon = Icons.Rounded.MonitorHeart) {
            val rhrNights = recent.filter { it.restingHeartRate != null }
            val hrvNights = recent.filter { it.hrvMs != null }
            val rhr = rhrNights.map { n -> at(n.date) to n.restingHeartRate!!.toFloat() }
            val hrv = hrvNights.map { n -> at(n.date) to n.hrvMs!!.toFloat() }
            var pickedRhr by remember(rhr) { mutableStateOf<Int?>(null) }
            var pickedHrv by remember(hrv) { mutableStateOf<Int?>(null) }
            fun nightText(n: com.pulseline.core.NightVitals): String {
                val s = state.sleep.firstOrNull { it.date == n.date }
                return "Night ending ${Fmt.day(n.date)}" + (s?.let { " · ${Fmt.duration(it.asleepSec.toLong())} asleep" } ?: "") +
                    " · from ${n.recordingsUsed} clean recordings"
            }
            if (rhr.isEmpty() && hrv.isEmpty()) {
                Text("Needs a night's wear with at least three clean recordings while asleep.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                Text("Resting heart rate", style = MaterialTheme.typography.titleSmall)
                Text(rhrNights.lastOrNull()?.let { "${Math.round(it.restingHeartRate!!)} bpm, ${Fmt.night(it.date)}" } ?: "–", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(6.dp))
                TrendChart(
                    rhr, from, to, Modifier.fillMaxWidth().height(90.dp), color = MaterialTheme.colorScheme.tertiary,
                    selected = pickedRhr, onSelect = { pickedRhr = it },
                )
                pickedRhr?.let { rhrNights.getOrNull(it) }?.let { n ->
                    Spacer(Modifier.height(8.dp))
                    SelectedPoint("${Math.round(n.restingHeartRate!!)} bpm resting", nightText(n), onClose = { pickedRhr = null })
                }
                Spacer(Modifier.height(14.dp))
                Text("HRV (RMSSD)", style = MaterialTheme.typography.titleSmall)
                Text(hrvNights.lastOrNull()?.let { "${Math.round(it.hrvMs!!)} ms, ${Fmt.night(it.date)} · higher usually means more rested" } ?: "–", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(6.dp))
                TrendChart(hrv, from, to, Modifier.fillMaxWidth().height(90.dp), selected = pickedHrv, onSelect = { pickedHrv = it })
                pickedHrv?.let { hrvNights.getOrNull(it) }?.let { n ->
                    Spacer(Modifier.height(8.dp))
                    SelectedPoint("${Math.round(n.hrvMs!!)} ms HRV", nightText(n), onClose = { pickedHrv = null })
                }
                Spacer(Modifier.height(6.dp))
                Text("Each point is one night; tap one for details. Compare against your own trend rather than other people.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }

        // Model test
        val m = state.model
        SectionCard(title = "Blood pressure model", icon = Icons.Rounded.Science, trailing = {
            when {
                m == null || !m.tested -> Pill("Collecting", MaterialTheme.colorScheme.outline)
                m.usable -> Pill("Passing", QualityColors.good)
                else -> Pill("Not passing", QualityColors.fair)
            }
        }) {
            Text(
                "The model learns how your pulse shape changes with your cuff readings. It is tested day by day: " +
                    "each day's readings are predicted from the other days only, because readings taken minutes " +
                    "apart are nearly identical and would make it look better than it is. It must beat guessing " +
                    "your average by at least 10%, and beat 95% of shuffled versions with no real link. Estimates " +
                    "appear only while both numbers pass.",
                style = MaterialTheme.typography.bodyMedium,
            )
            Spacer(Modifier.height(12.dp))
            if (m == null || !m.tested) {
                Text(
                    "${m?.pairsUsed ?: 0} of ${BpModel.MIN_PAIRS} clean readings, on ${m?.daysUsed ?: 0} of ${BpModel.MIN_DAYS} different days.",
                    style = MaterialTheme.typography.titleMedium,
                )
                Text(
                    "Several readings in one sitting count as one day, so spreading them out is what matters.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                Text(
                    "${m.pairsUsed} readings over ${m.daysUsed} days · chance of a fluke ${"%.0f".format(m.chanceOfFluke * 100)}%",
                    style = MaterialTheme.typography.labelLarge,
                )
                Spacer(Modifier.height(8.dp))
                ResultRow(m.systolic)
                HorizontalDivider(Modifier.padding(vertical = 6.dp))
                ResultRow(m.diastolic)
            }
        }

        // Experimental estimates over the last day
        if (m != null && m.usable) {
            val since = System.currentTimeMillis() / 1000 - 24 * 3600
            val est = state.recordings.filter { it.estimate != null && it.record.endTimeSec >= since }
            SectionCard(title = "Estimates, last 24 hours", trailing = { Pill("Experimental", MaterialTheme.colorScheme.tertiary) }) {
                if (est.size < 2) {
                    Text("Not enough estimates in the last day. Pulses too different from your paired readings are left out.", style = MaterialTheme.typography.bodyMedium)
                } else {
                    TrendChart(
                        points = est.map { it.record.endTimeSec to it.estimate!!.first.toFloat() },
                        second = est.map { it.record.endTimeSec to it.estimate!!.second.toFloat() },
                        xStart = since, xEnd = System.currentTimeMillis() / 1000,
                        modifier = Modifier.fillMaxWidth().height(140.dp),
                        charging = state.charging,
                    )
                    Spacer(Modifier.height(6.dp))
                    Text("Upper line systolic, lower line diastolic. Not a medical measurement.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (com.pulseline.core.Charging.secondsWithin(state.charging, since, System.currentTimeMillis() / 1000) > 0) {
                        Spacer(Modifier.height(6.dp))
                        ChargingNote()
                    }
                }
            }
        }

        SectionCard(title = "Export", icon = Icons.Rounded.IosShare) {
            Text(
                "Download saves a zip to your phone's Downloads folder; Share sends it to another app. It holds everything Systidal has saved: recordings with their measurements and raw waveforms, incomplete recordings, every cuff reading, activity, the model test, and a raw capture of every byte exchanged with the band and cuff in the last 14 days.",
                style = MaterialTheme.typography.bodyMedium,
            )
            Spacer(Modifier.height(12.dp))
            ExportButtons(vm, state)
        }

        Notice(
            "Systidal is an experimental tool, not a medical device. Don't use it to diagnose anything, change medication or ignore symptoms. Use a validated cuff and talk to your doctor.",
            Icons.Rounded.Shield,
        )
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun ResultRow(r: TargetResult) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(r.name, style = MaterialTheme.typography.titleMedium)
            Text(
                "Typical error ${"%.1f".format(r.modelError ?: 0.0)} mmHg vs ${"%.1f".format(r.baselineError ?: 0.0)} by guessing the average",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (r.passes) Pill("Pass", QualityColors.good) else Pill("Fail", QualityColors.poor)
    }
}
