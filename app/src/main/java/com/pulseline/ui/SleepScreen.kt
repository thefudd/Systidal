package com.pulseline.ui

import android.text.format.DateFormat
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.pulseline.core.ActivityEntry
import com.pulseline.core.SleepEdit
import com.pulseline.core.SleepNight
import com.pulseline.core.Vitals
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** Every night's sleep, newest first. Tapping a night corrects its times. */
@Composable
fun SleepScreen(
    state: UiState,
    editing: LocalDate?,
    onEdit: (LocalDate?) -> Unit,
    onSave: (SleepEdit) -> Unit,
    onReset: (LocalDate) -> Unit,
) {
    val nights = state.sleep.sortedByDescending { it.date }
    if (nights.isEmpty()) {
        EmptyState(Icons.Rounded.Bedtime, "No nights yet", "Wear the band overnight and sync in the morning. Each night appears here, and you can correct its times.")
        return
    }
    LazyColumn(
        Modifier.fillMaxSize().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            Text(
                "Times come from the band's own sleep detection. Tap a night to correct when you went to sleep and woke up.",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(vertical = 8.dp),
            )
        }
        items(nights, key = { it.date.toString() }) { n ->
            val v = state.nights.firstOrNull { it.date == n.date }
            Card(
                modifier = Modifier.fillMaxWidth().clickable { onEdit(n.date) },
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                elevation = cardElevation(),
                border = cardBorder(),
            ) {
                Column(Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Night ending ${Fmt.day(n.date)}", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                        if (n.edited) Pill("Edited", MaterialTheme.colorScheme.tertiary)
                        Icon(Icons.Rounded.Edit, contentDescription = "Edit times", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 8.dp))
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "${Fmt.time(n.startSec)} – ${Fmt.time(n.endSec)} · ${Fmt.duration(n.asleepSec.toLong())} asleep",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    val extras = listOfNotNull(
                        v?.restingHeartRate?.let { "Resting ${Math.round(it)} bpm" },
                        v?.hrvMs?.let { "HRV ${Math.round(it)} ms" },
                        if (n.edited && n.bandStartSec != null && n.bandEndSec != null) "Band: ${Fmt.time(n.bandStartSec)} – ${Fmt.time(n.bandEndSec)}" else null,
                    )
                    if (extras.isNotEmpty()) {
                        Text(extras.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
        item { Spacer(Modifier.height(8.dp)) }
    }

    editing?.let { date -> nights.firstOrNull { it.date == date } }?.let { night ->
        SleepEditDialog(
            night, state.activity,
            onDismiss = { onEdit(null) },
            onSave = { onSave(it); onEdit(null) },
            onReset = if (night.edited) ({ onReset(night.date); onEdit(null) }) else null,
        )
    }
}

/**
 * The bedtime and wake time for the night ending on [date], from times of day. A bedtime from
 * noon onwards is taken as the evening before; anything earlier is after midnight.
 */
fun sleepEditFor(date: LocalDate, bedMinutes: Int, wakeMinutes: Int, zone: ZoneId = ZoneId.systemDefault()): SleepEdit {
    val bedDay = if (bedMinutes >= 12 * 60) date.minusDays(1) else date
    val start = bedDay.atStartOfDay(zone).plusMinutes(bedMinutes.toLong()).toEpochSecond()
    val end = date.atStartOfDay(zone).plusMinutes(wakeMinutes.toLong()).toEpochSecond()
    return SleepEdit(date, start, end)
}

/** Why the times can't be saved, or null if they can. */
fun sleepEditProblem(e: SleepEdit): String? = when {
    e.endSec <= e.startSec -> "Wake time must be after bedtime."
    e.endSec - e.startSec < 3600 -> "A night needs to be at least an hour long."
    e.endSec - e.startSec > 16 * 3600 -> "A night can't be longer than 16 hours."
    else -> null
}

@Composable
private fun SleepEditDialog(
    night: SleepNight,
    activity: List<ActivityEntry>,
    onDismiss: () -> Unit,
    onSave: (SleepEdit) -> Unit,
    onReset: (() -> Unit)?,
) {
    val context = LocalContext.current
    val zone = ZoneId.systemDefault()
    fun minutesOf(sec: Long) = Instant.ofEpochSecond(sec).atZone(zone).let { it.hour * 60 + it.minute }
    var bed by rememberSaveable(night.date) { mutableIntStateOf(minutesOf(night.startSec)) }
    var wake by rememberSaveable(night.date) { mutableIntStateOf(minutesOf(night.endSec)) }
    var picking by rememberSaveable { mutableStateOf<String?>(null) }

    val edit = sleepEditFor(night.date, bed, wake, zone)
    val problem = sleepEditProblem(edit)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Night ending ${Fmt.day(night.date)}") },
        text = {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Went to sleep", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                    OutlinedButton(onClick = { picking = "bed" }) { Text(Fmt.minutes(bed)) }
                }
                Text(
                    Fmt.day(Instant.ofEpochSecond(edit.startSec).atZone(zone).toLocalDate()),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Woke up", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                    OutlinedButton(onClick = { picking = "wake" }) { Text(Fmt.minutes(wake)) }
                }
                Text(Fmt.day(night.date), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(16.dp))
                if (problem != null) {
                    Text(problem, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
                } else {
                    val asleep = Vitals.asleepWithin(activity, edit.startSec, edit.endSec)
                    Text("About ${Fmt.duration(asleep.toLong())} asleep", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Everything between these times, except stretches the band saw you awake while wearing it.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                val bandStart = if (night.edited) night.bandStartSec else night.startSec
                val bandEnd = if (night.edited) night.bandEndSec else night.endSec
                if (bandStart != null && bandEnd != null) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "The band's times: ${Fmt.time(bandStart)} – ${Fmt.time(bandEnd)}",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (onReset != null) {
                    TextButton(onClick = onReset) { Text(if (night.bandStartSec != null) "Use the band's times" else "Remove this night") }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onSave(edit) }, enabled = problem == null) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )

    when (picking) {
        "bed" -> TimeDialog(bed, DateFormat.is24HourFormat(context), onDismiss = { picking = null }, onPick = { bed = it; picking = null })
        "wake" -> TimeDialog(wake, DateFormat.is24HourFormat(context), onDismiss = { picking = null }, onPick = { wake = it; picking = null })
    }
}
