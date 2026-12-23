@file:OptIn(ExperimentalMaterial3Api::class)

package com.pulseline.ui

import android.Manifest
import android.content.Intent
import android.os.Build
import android.provider.Settings
import android.text.format.DateFormat
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Alarm
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Medication
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pulseline.core.DoseLog
import com.pulseline.core.DoseStatus
import com.pulseline.core.Frequency
import com.pulseline.core.MedCatalog
import com.pulseline.core.Medication
import com.pulseline.core.Schedule
import com.pulseline.engine.MedReminders
import com.pulseline.engine.MedState
import com.pulseline.engine.Notifier
import kotlinx.coroutines.delay
import java.time.LocalDate
import java.time.LocalDateTime
import kotlin.time.Duration.Companion.seconds

private const val MISSED_AFTER_MIN = 120L

/** One scheduled dose today, with its log entry if it has been taken or skipped. */
private data class TodayDose(val med: Medication, val due: LocalDateTime, val entry: DoseLog?)

private fun todayDoses(s: MedState, today: LocalDate): List<TodayDose> =
    s.medications.flatMap { m -> Schedule.dosesOn(m, today).map { TodayDose(m, it, s.entryFor(m.id, it)) } }
        .sortedWith(compareBy({ it.due }, { it.med.name }))

private fun medLine(m: Medication) = listOf(m.dose, m.type).filter { it.isNotBlank() }.joinToString(" · ")

// ---------------------------------------------------------------- Today card

@Composable
fun TodayMedsCard(vm: MainViewModel, onManage: () -> Unit, onAdd: () -> Unit) {
    val s by vm.meds.state.collectAsStateWithLifecycle()
    val nowSec = rememberNowSec()
    val now = MedReminders.fromEpoch(nowSec)
    val today = now.toLocalDate()

    SectionCard(
        title = "Medications", icon = Icons.Rounded.Medication,
        trailing = { if (s.medications.isNotEmpty()) TextButton(onClick = onManage) { Text("Manage") } },
    ) {
        if (s.medications.isEmpty()) {
            Text(
                "Get reminders for your blood pressure medicines and keep a record of each dose.",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(10.dp))
            FilledTonalButton(onClick = onAdd) {
                Icon(Icons.Rounded.Add, contentDescription = null)
                Text("  Add medication")
            }
            return@SectionCard
        }
        val doses = todayDoses(s, today)
        val asNeeded = s.medications.filter { it.frequency == Frequency.AS_NEEDED }
        if (doses.isEmpty() && asNeeded.isEmpty()) {
            Text("No doses scheduled today.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        doses.forEachIndexed { i, d ->
            if (i > 0) HorizontalDivider(Modifier.padding(vertical = 6.dp))
            DoseRow(d, now, vm)
        }
        for (m in asNeeded) {
            if (doses.isNotEmpty() || m != asNeeded.first()) HorizontalDivider(Modifier.padding(vertical = 6.dp))
            val taken = s.log.filter { it.medId == m.id && it.scheduledAt == null && it.loggedAt.toLocalDate() == today }
            Row {
                Text("As needed", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(76.dp).padding(top = 2.dp))
                Column(Modifier.weight(1f)) {
                    Text(m.name, style = MaterialTheme.typography.bodyLarge)
                    val sub = listOf(m.dose, if (taken.isEmpty()) "" else "${taken.size}× today, last at ${Fmt.minutes(taken.last().loggedAt.hour * 60 + taken.last().loggedAt.minute)}")
                        .filter { it.isNotBlank() }.joinToString(" · ")
                    if (sub.isNotEmpty()) Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        FilledTonalButton(onClick = { vm.logDose(m, null, DoseStatus.TAKEN) }) { Text("Log a dose") }
                        if (taken.isNotEmpty()) TextButton(onClick = { vm.undoDose(m.id, null) }) { Text("Undo") }
                    }
                }
            }
        }
    }
}

@Composable
private fun DoseRow(d: TodayDose, now: LocalDateTime, vm: MainViewModel) {
    val e = d.entry
    val missed = e == null && now.isAfter(d.due.plusMinutes(MISSED_AFTER_MIN))
    Row {
        Column(Modifier.width(76.dp).padding(top = 2.dp)) {
            Text(Fmt.minutes(d.due.hour * 60 + d.due.minute), style = MaterialTheme.typography.titleSmall)
            if (missed) Text("Missed", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
        }
        Column(Modifier.weight(1f)) {
            Text(d.med.name, style = MaterialTheme.typography.bodyLarge)
            val status = when (e?.status) {
                DoseStatus.TAKEN -> "Taken at ${Fmt.minutes(e.loggedAt.hour * 60 + e.loggedAt.minute)}"
                DoseStatus.SKIPPED -> "Skipped"
                null -> ""
            }
            val sub = listOf(d.med.dose, status).filter { it.isNotBlank() }.joinToString(" · ")
            if (sub.isNotEmpty()) Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (e == null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    FilledTonalButton(onClick = { vm.logDose(d.med, d.due, DoseStatus.TAKEN) }) { Text("Taken") }
                    TextButton(onClick = { vm.logDose(d.med, d.due, DoseStatus.SKIPPED) }) { Text("Skip") }
                }
            }
        }
        if (e != null) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                if (e.status == DoseStatus.TAKEN) Icon(Icons.Rounded.CheckCircle, contentDescription = "Taken", tint = MaterialTheme.colorScheme.primary)
                TextButton(onClick = { vm.undoDose(d.med.id, d.due) }) { Text("Undo") }
            }
        }
    }
}

// ---------------------------------------------------------------- list

@Composable
fun MedicationsScreen(vm: MainViewModel, onEdit: (String?) -> Unit) {
    val context = LocalContext.current
    val s by vm.meds.state.collectAsStateWithLifecycle()
    var notifyOk by remember { mutableStateOf(Notifier.allowed(context)) }
    var exactOk by remember { mutableStateOf(MedReminders.canExact(context)) }
    // Settings can change while the user is away in the system screens.
    LaunchedEffect(Unit) {
        while (true) {
            val e = MedReminders.canExact(context)
            if (e != exactOk) { exactOk = e; vm.meds.reschedule() }
            notifyOk = Notifier.allowed(context)
            delay(2.seconds)
        }
    }
    val reminding = s.medications.any { it.remind && it.scheduled }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        if (reminding && !notifyOk) {
            SectionCard {
                Notice("Notifications are off, so reminders can't appear.", Icons.Rounded.Warning, MaterialTheme.colorScheme.error)
                TextButton(onClick = {
                    context.startActivity(
                        Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                }) { Text("Turn on notifications") }
            }
        }
        if (reminding && !exactOk) {
            SectionCard {
                Notice(
                    "Reminders may arrive up to 10 minutes late. Allow \"Alarms & reminders\" for Pulseline to get them on time.",
                    Icons.Rounded.Alarm,
                )
                TextButton(onClick = {
                    context.startActivity(
                        Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, "package:${context.packageName}".toUri())
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                }) { Text("Allow on-time reminders") }
            }
        }

        Button(onClick = { onEdit(null) }, modifier = Modifier.fillMaxWidth()) {
            Icon(Icons.Rounded.Add, contentDescription = null)
            Text("  Add medication")
        }

        if (s.medications.isEmpty()) {
            EmptyState(
                Icons.Rounded.Medication, "No medications yet",
                "Add a medication to get reminders at the times you choose: daily, on certain days, every few days or monthly.",
            )
        }

        val now = LocalDateTime.now()
        for (m in s.medications.sortedBy { it.name.lowercase() }) {
            SectionCard(Modifier.clickable { onEdit(m.id) }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(m.name, style = MaterialTheme.typography.titleMedium)
                        val line = medLine(m)
                        if (line.isNotEmpty()) Text(line, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (m.remind && m.scheduled) Icon(Icons.Rounded.NotificationsActive, contentDescription = "Reminders on", tint = MaterialTheme.colorScheme.primary)
                }
                Spacer(Modifier.height(6.dp))
                Text(Schedule.describe(m, Fmt::minutes), style = MaterialTheme.typography.bodyMedium)
                val next = Schedule.next(m, now)
                Text(
                    when {
                        !m.scheduled -> "Log doses from the Today screen when you take it."
                        !m.remind -> "Reminders off"
                        next == null -> "No upcoming doses"
                        else -> "Next reminder: ${Fmt.dayTime(next)}"
                    },
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (m.notes.isNotBlank()) Text(m.notes, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }

        val recent = s.log.filter { it.loggedAt.isAfter(now.minusDays(14)) }.sortedByDescending { it.loggedAt }.take(40)
        if (recent.isNotEmpty()) {
            SectionCard(title = "Doses, last 2 weeks") {
                recent.forEachIndexed { i, d ->
                    if (i > 0) HorizontalDivider(Modifier.padding(vertical = 6.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(listOf(d.medName, d.dose).filter { it.isNotBlank() }.joinToString(" · "), style = MaterialTheme.typography.bodyMedium)
                            Text(
                                (if (d.status == DoseStatus.TAKEN) "Taken ${Fmt.dayTime(d.loggedAt)}" else "Skipped") +
                                    (d.scheduledAt?.let { " · due ${Fmt.dayTime(it)}" } ?: " · as needed"),
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }

        Text(
            "Pulseline only reminds you and keeps a record. It doesn't check doses, interactions or whether a medicine is right for you. " +
                "Take medicines as your prescriber directed, and ask your pharmacist what to do if you miss a dose.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 8.dp),
        )
    }
}

// ---------------------------------------------------------------- editor

@Composable
fun MedicationEditor(vm: MainViewModel, medId: String?, onDone: () -> Unit) {
    val context = LocalContext.current
    val catalog = remember { vm.meds.catalog }
    val original = remember(medId) { medId?.let { vm.meds.find(it) } }
    val fresh = remember { Medication(id = vm.meds.newId(), name = "", startDate = LocalDate.now()) }
    val start = original ?: fresh

    // Saved with the screen, so edits survive Android closing it in the background.
    var name by rememberSaveable { mutableStateOf(start.name) }
    var type by rememberSaveable { mutableStateOf(start.type) }
    var dose by rememberSaveable { mutableStateOf(start.dose) }
    var frequency by rememberSaveable { mutableStateOf(start.frequency) }
    var times by rememberSaveable { mutableStateOf(start.times.ifEmpty { listOf(8 * 60) }) }
    var weekdays by rememberSaveable { mutableStateOf(start.weekdays) }
    var interval by rememberSaveable { mutableIntStateOf(start.intervalDays.coerceIn(2, 30)) }
    var monthDay by rememberSaveable { mutableIntStateOf(start.monthDay.coerceIn(1, 31)) }
    var startDate by rememberSaveable { mutableStateOf(start.startDate) }
    var remind by rememberSaveable { mutableStateOf(start.remind) }
    var notes by rememberSaveable { mutableStateOf(start.notes) }
    var picked by rememberSaveable { mutableStateOf(original != null) }
    var typeMenu by remember { mutableStateOf(false) }
    var editingTime by rememberSaveable { mutableStateOf<Int?>(null) } // index in times, or -1 to add
    var confirmDelete by rememberSaveable { mutableStateOf(false) }

    val notifyLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }

    fun build() = start.copy(
        name = name.trim(), type = type.trim(), dose = dose.trim(), frequency = frequency,
        times = times.distinct().sorted(), weekdays = weekdays, intervalDays = interval, monthDay = monthDay,
        startDate = startDate, remind = remind, notes = notes.trim(),
    )
    val problem = when {
        name.isBlank() -> "Enter the medication's name."
        frequency != Frequency.AS_NEEDED && times.isEmpty() -> "Add at least one time."
        frequency == Frequency.WEEKLY && weekdays.isEmpty() -> "Choose at least one day."
        else -> null
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        SectionCard(title = "Medication", icon = Icons.Rounded.Medication) {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it; picked = false },
                label = { Text("Name") },
                placeholder = { Text("Generic or brand name") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            val matches = if (picked) emptyList() else MedCatalog.search(catalog, name)
            if (matches.isNotEmpty()) {
                Spacer(Modifier.height(6.dp))
                Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceContainerHighest, modifier = Modifier.fillMaxWidth()) {
                    Column {
                        matches.forEach { m ->
                            Column(
                                Modifier.fillMaxWidth().clickable { name = m.name; type = m.type; picked = true }
                                    .padding(horizontal = 14.dp, vertical = 8.dp)
                            ) {
                                Text(m.name, style = MaterialTheme.typography.bodyLarge)
                                Text(
                                    listOf(m.brands.joinToString(", "), m.type).filter { it.isNotBlank() }.joinToString(" · "),
                                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
            MedCatalog.find(catalog, name)?.takeIf { it.brands.isNotEmpty() && picked }?.let {
                Spacer(Modifier.height(4.dp))
                Text("Also sold as ${it.brands.joinToString(", ")}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }

            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Type", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(type.ifBlank { "Not set" }, style = MaterialTheme.typography.bodyLarge)
                }
                Box {
                    TextButton(onClick = { typeMenu = true }) { Text("Change") }
                    DropdownMenu(expanded = typeMenu, onDismissRequest = { typeMenu = false }) {
                        MedCatalog.types(catalog).forEach { t ->
                            DropdownMenuItem(text = { Text(t) }, onClick = { type = t; typeMenu = false })
                        }
                    }
                }
            }

            Spacer(Modifier.height(10.dp))
            OutlinedTextField(
                value = dose,
                onValueChange = { dose = it },
                label = { Text("Dose (optional)") },
                placeholder = { Text("e.g. 10 mg, 1 tablet") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }

        SectionCard(title = "When", icon = Icons.Rounded.Alarm) {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Frequency.entries.forEach { f ->
                    FilterChip(selected = frequency == f, onClick = {
                        frequency = f
                        if (f == Frequency.EVERY_N_DAYS && original?.frequency != Frequency.EVERY_N_DAYS) startDate = LocalDate.now()
                    }, label = { Text(f.label) })
                }
            }

            when (frequency) {
                Frequency.WEEKLY -> {
                    Spacer(Modifier.height(12.dp))
                    Text("On", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("M", "T", "W", "T", "F", "S", "S").forEachIndexed { i, letter ->
                            val day = i + 1
                            val on = day in weekdays
                            Surface(
                                shape = CircleShape,
                                color = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHighest,
                                modifier = Modifier.weight(1f).aspectRatio(1f).clickable { weekdays = if (on) weekdays - day else weekdays + day },
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Text(
                                        letter, style = MaterialTheme.typography.titleSmall,
                                        color = if (on) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                }
                Frequency.EVERY_N_DAYS -> {
                    Spacer(Modifier.height(12.dp))
                    Stepper("Every", "$interval days", onMinus = { if (interval > 2) interval-- }, onPlus = { if (interval < 30) interval++ })
                    Spacer(Modifier.height(6.dp))
                    Text("First dose", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    val today = LocalDate.now()
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (startDate.isBefore(today)) FilterChip(selected = true, onClick = {}, label = { Text("Started ${Fmt.day(startDate)}") })
                        FilterChip(selected = startDate == today, onClick = { startDate = today }, label = { Text("Today") })
                        FilterChip(selected = startDate == today.plusDays(1), onClick = { startDate = today.plusDays(1) }, label = { Text("Tomorrow") })
                    }
                }
                Frequency.MONTHLY -> {
                    Spacer(Modifier.height(12.dp))
                    Stepper("On the", Schedule.ordinal(monthDay), onMinus = { if (monthDay > 1) monthDay-- }, onPlus = { if (monthDay < 31) monthDay++ })
                    if (monthDay > 28) Text(
                        "In shorter months, the reminder comes on the last day.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                else -> {}
            }

            if (frequency != Frequency.AS_NEEDED) {
                Spacer(Modifier.height(12.dp))
                Text("At", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                times.sorted().forEach { t ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            Fmt.minutes(t), style = MaterialTheme.typography.titleLarge,
                            modifier = Modifier.weight(1f).clickable { editingTime = times.indexOf(t) }.padding(vertical = 6.dp),
                        )
                        if (times.size > 1) IconButton(onClick = { times = times - t }) { Icon(Icons.Rounded.Close, contentDescription = "Remove time") }
                    }
                }
                TextButton(onClick = { editingTime = -1 }) {
                    Icon(Icons.Rounded.Add, contentDescription = null)
                    Text("  Add a time")
                }
                HorizontalDivider(Modifier.padding(vertical = 6.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Remind me", style = MaterialTheme.typography.bodyLarge)
                        val next = if (problem == null) Schedule.next(build(), LocalDateTime.now()) else null
                        Text(
                            if (next != null) "Next: ${Fmt.dayTime(next)}" else "A notification at each time",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(checked = remind, onCheckedChange = { remind = it })
                }
            } else {
                Spacer(Modifier.height(10.dp))
                Text(
                    "No reminders. Log each dose from the Today screen when you take it.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        SectionCard {
            OutlinedTextField(
                value = notes,
                onValueChange = { notes = it },
                label = { Text("Notes (optional)") },
                placeholder = { Text("e.g. take with food") },
                modifier = Modifier.fillMaxWidth(),
            )
        }

        if (problem != null && name.isNotEmpty()) {
            Text(problem, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }
        Button(
            onClick = {
                val m = build()
                vm.saveMedication(m)
                if (m.remind && m.scheduled && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !Notifier.allowed(context)) {
                    notifyLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
                onDone()
            },
            enabled = problem == null,
            modifier = Modifier.fillMaxWidth(),
        ) { Text(if (original == null) "Save medication" else "Save changes") }
        if (original != null) {
            OutlinedButton(onClick = { confirmDelete = true }, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Rounded.Delete, contentDescription = null)
                Text("  Delete medication")
            }
        }
        Spacer(Modifier.height(24.dp))
    }

    editingTime?.let { index ->
        val current = times.getOrNull(index) ?: (times.maxOrNull()?.let { (it + 12 * 60) % (24 * 60) } ?: 8 * 60)
        TimeDialog(
            initial = current,
            is24 = DateFormat.is24HourFormat(context),
            onDismiss = { editingTime = null },
            onPick = { m ->
                times = if (index in times.indices) times.toMutableList().also { it[index] = m } else times + m
                editingTime = null
            },
        )
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete ${original?.name}?") },
            text = { Text("Its reminders stop. Doses you've already logged stay in your history and data download.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    original?.let { vm.deleteMedication(it.id) }
                    onDone()
                }) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun Stepper(label: String, value: String, onMinus: () -> Unit, onPlus: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        IconButton(onClick = onMinus) { Icon(Icons.Rounded.Remove, contentDescription = "Less") }
        Text(value, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center, modifier = Modifier.width(84.dp))
        IconButton(onClick = onPlus) { Icon(Icons.Rounded.Add, contentDescription = "More") }
    }
}

@Composable
internal fun TimeDialog(initial: Int, is24: Boolean, onDismiss: () -> Unit, onPick: (Int) -> Unit) {
    val state = rememberTimePickerState(initialHour = initial / 60, initialMinute = initial % 60, is24Hour = is24)
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = { onPick(state.hour * 60 + state.minute) }) { Text("OK") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
        text = { TimePicker(state = state) },
    )
}
