package com.pulseline.ui

import android.content.ClipData
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.BluetoothSearching
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.DeleteForever
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material.icons.rounded.Watch
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.toClipEntry
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pulseline.ui.theme.Appearance
import com.pulseline.ui.theme.Mono
import com.pulseline.ui.theme.QualityColors
import kotlinx.coroutines.launch

@Composable
fun DevicesScreen(vm: MainViewModel, state: UiState) {
    val scanner = vm.scanner
    val devices by vm.foundDevices.collectAsStateWithLifecycle()
    val scanning by vm.scanning.collectAsStateWithLifecycle()
    val log by vm.logLines.collectAsStateWithLifecycle()
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    var cuffTable by remember { mutableStateOf<String?>(null) }
    var confirmWipe by remember { mutableStateOf(false) }
    val pickBackup = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { file -> file?.let { vm.restore(it) } }

    DisposableEffect(Unit) { onDispose { scanner?.stop() } }

    val hilo = rememberHiloInstalled()
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        SectionCard(title = "Find devices", icon = Icons.AutoMirrored.Rounded.BluetoothSearching, trailing = {
            if (scanning) Pill("Scanning", QualityColors.good)
        }) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                FilledTonalButton(onClick = { scanner?.start() }, enabled = scanner != null && !scanning) { Text("Scan") }
                OutlinedButton(onClick = { scanner?.stop() }, enabled = scanning) { Text("Stop") }
            }
            if (devices.isNotEmpty()) Spacer(Modifier.height(8.dp))
            devices.forEach { d ->
                HorizontalDivider(Modifier.padding(vertical = 6.dp))
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(d.name ?: "Unnamed device", style = MaterialTheme.typography.titleSmall)
                            Text(
                                d.address + (d.rssi?.let { " · $it dBm" } ?: "") + if (d.bonded) " · paired" else "",
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (d.address == state.bandAddress) Pill("Band", MaterialTheme.colorScheme.primary)
                        if (d.address == state.cuffAddress) Pill("Cuff", MaterialTheme.colorScheme.tertiary)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        TextButton(onClick = { vm.chooseBand(d.address) }, enabled = d.address != state.bandAddress && state.busy == null) { Text("Use as band") }
                        TextButton(onClick = { vm.chooseCuff(d.address) }, enabled = d.address != state.cuffAddress && state.busy == null) { Text("Use as cuff") }
                    }
                }
            }
        }

        SectionCard(title = "Your devices", icon = Icons.Rounded.Watch) {
            Assigned("Band", state.bandAddress)
            Spacer(Modifier.height(6.dp))
            Assigned("Cuff", state.cuffAddress)
            Spacer(Modifier.height(10.dp))
            Text(
                "Your band is usually listed as AKTIIA. The cuff may only appear while it's awake, so press its button before scanning.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        FirmwareCard(vm, state)

        SectionCard(title = "In the background", icon = Icons.Rounded.Schedule) {
            SettingRow(
                "Sync automatically",
                "Every ${com.pulseline.engine.BackgroundSync.INTERVAL_HOURS} hours, even with Pulseline closed, while the band is near your phone.",
                state.backgroundSync,
            ) { vm.setBackgroundSync(it) }
            Spacer(Modifier.height(12.dp))
            SettingRow(
                "Weekly backup",
                "Saves a light copy (readings and measurements, not raw waveforms) to Downloads/Pulseline once a week, keeping the latest two. " +
                    (if (state.lastBackup > 0) "Last backup: ${Fmt.dayTime(state.lastBackup)}." else "No backup yet."),
                state.autoBackup,
            ) { vm.setAutoBackup(it) }
            Spacer(Modifier.height(12.dp))
            val context = androidx.compose.ui.platform.LocalContext.current
            val notifyOn = com.pulseline.engine.Notifier.allowed(context)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Notifications", style = MaterialTheme.typography.titleSmall)
                    Text(
                        if (notifyOn) "On: calibration due, band battery low, and no sync for a day."
                        else "Off. Turn them on in Android settings to get reminders.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (!notifyOn) {
                    TextButton(onClick = {
                        context.startActivity(
                            android.content.Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                                .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, context.packageName)
                        )
                    }) { Text("Open settings") }
                }
            }
        }

        SectionCard(title = "Appearance", icon = Icons.Rounded.Palette) {
            val appearance by vm.appearance.collectAsStateWithLifecycle()
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                Appearance.ALL.forEachIndexed { i, mode ->
                    SegmentedButton(
                        selected = appearance == mode,
                        onClick = { if (appearance != mode) vm.setAppearance(mode) },
                        shape = SegmentedButtonDefaults.itemShape(i, Appearance.ALL.size),
                    ) { Text(Appearance.label(mode)) }
                }
            }
            Spacer(Modifier.height(8.dp))
            Text(
                "Phone follows your phone's dark theme setting.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        SectionCard(title = "Band storage", icon = Icons.Rounded.Storage) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Clear band after sync", style = MaterialTheme.typography.titleSmall)
                    Text(
                        if (hilo) "Turn on if you no longer use the Hilo app, so the band doesn't fill up."
                        else "Recommended, since the Hilo app isn't installed. Otherwise the band fills up.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.width(12.dp))
                Switch(checked = state.clearAfterSync, onCheckedChange = { vm.setClearAfterSync(it) }, enabled = state.busy == null)
            }
            Spacer(Modifier.height(10.dp))
            Text(
                if (state.clearAfterSync)
                    "After each sync, the band deletes what it sent, but only once every recording and activity packet " +
                        "is confirmed saved on this phone and nothing new arrived during the sync. Otherwise it waits " +
                        "until the next sync." + if (hilo) " Hilo will not receive data that Pulseline has cleared." else ""
                else
                    if (hilo) "The band keeps everything until Hilo collects it, so each sync downloads it again."
                    else "The band keeps everything, so each sync downloads it again and the band slowly fills up.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                "Each sync also sets the band's clock to your phone's time, as Hilo did.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        SectionCard(title = "Diagnostics", icon = Icons.Rounded.BugReport) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(onClick = { cuffTable = vm.cuffTable() }) { Text("Cuff table") }
                OutlinedButton(onClick = { scope.launch { clipboard.setClipEntry(ClipData.newPlainText("Pulseline log", log.joinToString("\n")).toClipEntry()) } }) { Text("Copy log") }
            }
            cuffTable?.let {
                Spacer(Modifier.height(10.dp))
                Text(it, style = Mono)
            }
            val crashes = remember { vm.engine.store.crashFiles() }
            if (crashes.isNotEmpty()) {
                Spacer(Modifier.height(10.dp))
                Notice(
                    "Pulseline has crashed ${crashes.size} time${if (crashes.size == 1) "" else "s"} (latest ${crashes.last().name.removePrefix("crash-").take(8).let { "${it.substring(0, 4)}-${it.substring(4, 6)}-${it.substring(6, 8)}" }}). " +
                        "The details are included when you download your data.",
                    Icons.Rounded.BugReport, MaterialTheme.colorScheme.error,
                )
            }
            Spacer(Modifier.height(10.dp))
            Text(
                if (log.isEmpty()) "No activity yet." else log.takeLast(60).joinToString("\n"),
                style = Mono, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(10.dp))
            OutlinedButton(onClick = vm::disconnectAll) { Text("Disconnect devices") }
        }

        SectionCard(title = "What Pulseline does and doesn't do", icon = Icons.Rounded.Shield) {
            val lines = listOf(
                "Reads the band's recordings, activity and battery, and starts on-demand recordings.",
                if (state.clearAfterSync) "Clears data from the band only after it is saved on this phone."
                else if (hilo) "Leaves all data on the band, so Hilo still receives everything."
                else "Leaves all data on the band.",
                "Sets the band's clock on each sync, and never changes its settings or firmware.",
                "Only inflates the cuff when you tap Paired reading.",
                "Saves everything it reads on this phone, and uploads nothing.",
                "Is not affiliated with Hilo or Aktiia, and is not a medical device.",
            )
            lines.forEach { Text("•  $it", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(vertical = 2.dp)) }
            Spacer(Modifier.height(8.dp))
            Text("Pulseline version ${com.pulseline.BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }

        SectionCard(title = "Your data", icon = Icons.Rounded.Folder) {
            val bytes = remember(state.recordings.size, state.activity.size, state.pairs.size, log.size) { vm.storageBytes() }
            Text(
                "${state.recordings.size} recordings, ${state.pairs.size} paired readings and ${state.activity.size} activity entries " +
                    "are stored on this phone, using %.1f MB.".format(bytes / 1_048_576.0),
                style = MaterialTheme.typography.bodyMedium,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                "Everything read from the band and cuff is saved as it arrives, including incomplete recordings, " +
                    "and cuff errors, so it can all be exported. The raw Bluetooth capture is kept for 14 days.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(12.dp))
            Text("Download all data", style = MaterialTheme.typography.titleSmall)
            Text(
                "Saves a zip to Downloads/Pulseline, or shares it to another app. Includes every recording, " +
                    "cuff reading, activity entry and the raw capture, with a guide to each file.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            ExportButtons(vm, state)
            Spacer(Modifier.height(16.dp))
            Text("Restore from a backup", style = MaterialTheme.typography.titleSmall)
            Text(
                "Adds what's missing from a download or weekly backup made with version 1.18 or later. Nothing already here is changed. " +
                    "A weekly backup brings back measurements but not most waveforms. You'll need to choose your band and cuff again on a new phone.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            OutlinedButton(
                onClick = { pickBackup.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream")) },
                enabled = state.busy == null,
            ) {
                Icon(Icons.Rounded.Restore, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text(if (state.busy == "Restoring") (state.progress ?: "Restoring") else "Choose a backup")
            }
            Spacer(Modifier.height(16.dp))
            HorizontalDivider()
            Spacer(Modifier.height(12.dp))
            Text("Delete all data", style = MaterialTheme.typography.titleSmall)
            Text(
                "Removes everything Pulseline has stored on this phone. Download it first if you want a copy.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            OutlinedButton(onClick = { confirmWipe = true }, enabled = state.busy == null) {
                Icon(Icons.Rounded.DeleteForever, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text("Delete all Pulseline data")
            }
        }
        Spacer(Modifier.height(8.dp))
    }

    if (confirmWipe) {
        var backups by remember { mutableIntStateOf(0) }
        var alsoBackups by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) { backups = vm.savedBackups() }
        AlertDialog(
            onDismissRequest = { confirmWipe = false },
            title = { Text("Delete all Pulseline data?") },
            text = {
                Column {
                    Text("This permanently removes every recording, paired reading, activity entry and raw capture from this phone. Export first if you want a copy. Nothing on the band${if (hilo) " or in Hilo" else ""} is affected.")
                    Spacer(Modifier.height(12.dp))
                    Text(
                        if (backups == 0) "Any backups in Downloads/Pulseline, and copies you shared, stay where they are."
                        else "Copies you shared or moved, and backups from before Pulseline was last installed, stay where they are.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    if (backups > 0) {
                        Row(
                            Modifier.fillMaxWidth().toggleable(alsoBackups, role = Role.Checkbox) { alsoBackups = it }.padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(checked = alsoBackups, onCheckedChange = null)
                            Spacer(Modifier.width(8.dp))
                            Text("Also delete $backups backup${if (backups == 1) "" else "s"} in Downloads/Pulseline")
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { vm.deleteAll(alsoBackups); confirmWipe = false }) { Text("Delete") } },
            dismissButton = { TextButton(onClick = { confirmWipe = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun Assigned(label: String, address: String?) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.width(56.dp))
        Text(address ?: "Not chosen", style = MaterialTheme.typography.bodyMedium, color = if (address == null) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface)
    }
}

@Composable
private fun SettingRow(title: String, body: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(body, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.width(12.dp))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun FirmwareCard(vm: MainViewModel, state: UiState) {
    val store = vm.engine.store
    val history = remember(state.bandInfo.firmware, state.clearAfterSync) { store.firmwareHistory }
    val version = state.bandInfo.firmware ?: history.lastOrNull()?.second
    val status = com.pulseline.core.Firmware.status(version)
    val approved = version != null && store.firmwareApproved == version
    SectionCard(
        title = "Band firmware", icon = Icons.Rounded.Memory,
        trailing = {
            if (version != null) Pill(
                if (approved) "Checked by you" else status.label,
                if (status == com.pulseline.core.Firmware.Status.TESTED || approved) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.tertiary,
            )
        },
    ) {
        val hilo = rememberHiloInstalled()
        val updateWarning = @Composable {
            Spacer(Modifier.height(10.dp))
            Notice(
                "If you connect the band to the Hilo app, Hilo may update its firmware, and there's no guarantee Pulseline " +
                    "will still work afterwards. " +
                    if (hilo) "To be completely sure the firmware isn't updated, uninstall the Hilo app."
                    else "The Hilo app isn't installed on this phone, so it can't update the band from here.",
                Icons.Rounded.Warning, QualityColors.fair,
            )
        }
        if (version == null) {
            Text("Sync once to read the band's firmware version.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            updateWarning()
            return@SectionCard
        }
        Text(version, style = MaterialTheme.typography.titleMedium)
        val checked = store.firmwareCheckedSec
        Text(
            "Tested with: ${com.pulseline.core.Firmware.TESTED}" + if (checked > 0) "\nLast checked: ${Fmt.ago(checked)}" else "",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (status != com.pulseline.core.Firmware.Status.TESTED && !approved) {
            Spacer(Modifier.height(10.dp))
            Notice(
                "Pulseline wasn't tested on this version. Check that new recordings, heart rate, steps and sleep look right." +
                    if (state.clearAfterSync) " Until you confirm, Pulseline leaves data on the band." else "",
                Icons.Rounded.Memory, MaterialTheme.colorScheme.tertiary,
            )
            Spacer(Modifier.height(6.dp))
            OutlinedButton(onClick = { vm.approveFirmware(version) }) { Text("Readings look right") }
        }
        if (history.size > 1) {
            Spacer(Modifier.height(10.dp))
            Text("History", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            history.reversed().forEach { (sec, v) -> Text("${Fmt.dayTime(sec)}  ·  $v", style = MaterialTheme.typography.bodySmall) }
        }
        Spacer(Modifier.height(10.dp))
        Text(
            "Pulseline checks the version on every sync and tells you when it changes. Updates themselves come only from the Hilo app: " +
                "Pulseline can't look up or install firmware, and never touches the band's update service.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        updateWarning()
    }
}
