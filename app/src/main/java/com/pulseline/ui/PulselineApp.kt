@file:OptIn(ExperimentalMaterial3Api::class)

package com.pulseline.ui

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.BluetoothDisabled
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.Insights
import androidx.compose.material.icons.rounded.MonitorHeart
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Timeline
import androidx.compose.material.icons.rounded.Today
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.delay
import kotlin.time.Duration.Companion.seconds

private enum class Tab(val label: String, val icon: ImageVector) {
    TODAY("Today", Icons.Rounded.Today),
    RECORDINGS("Recordings", Icons.Rounded.Timeline),
    CALIBRATE("Calibrate", Icons.Rounded.MonitorHeart),
    INSIGHTS("Insights", Icons.Rounded.Insights),
}

private val PERMISSIONS = arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)

@Composable
fun PulselineApp(vm: MainViewModel = viewModel(), openRequest: String? = null, onOpenHandled: () -> Unit = {}) {
    val context = LocalContext.current
    fun hasPermissions() = PERMISSIONS.all { ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED }
    var granted by remember { mutableStateOf(hasPermissions()) }
    // Set when Android refused without offering to ask again, which means only its settings can allow it.
    var needsSettings by rememberSaveable { mutableStateOf(false) }
    val activity = LocalActivity.current
    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        granted = hasPermissions()
        needsSettings = !granted && activity != null && PERMISSIONS.none { activity.shouldShowRequestPermissionRationale(it) }
    }
    // Check again on returning, in case it was allowed in Android's settings.
    LifecycleResumeEffect(Unit) {
        granted = hasPermissions()
        onPauseOrDispose { }
    }
    if (!granted) {
        PermissionScreen(needsSettings, onGrant = { permLauncher.launch(PERMISSIONS) }, onSettings = {
            context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, "package:${context.packageName}".toUri()))
        })
        return
    }

    // Ask once for notifications (reminders); the app works without them.
    val notifyLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    LaunchedEffect(Unit) {
        val store = vm.engine.store
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU &&
            !com.pulseline.engine.Notifier.allowed(context) && !store.askedNotifications
        ) {
            store.askedNotifications = true
            notifyLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    var btOn by remember { mutableStateOf(vm.bluetoothOn()) }
    LaunchedEffect(Unit) { while (true) { btOn = vm.bluetoothOn(); delay(2.seconds) } }
    val enableBt = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { btOn = vm.bluetoothOn() }

    val state by vm.ui.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableStateOf(Tab.TODAY) }
    var showDevices by rememberSaveable { mutableStateOf(false) }
    var openRecording by rememberSaveable { mutableStateOf<String?>(null) }
    var showMeds by rememberSaveable { mutableStateOf(false) }
    var showSleep by rememberSaveable { mutableStateOf(false) }
    // The night (its date) whose times are being corrected, if any.
    var editSleep by rememberSaveable { mutableStateOf<String?>(null) }
    val cardOrder by vm.cardOrder.collectAsStateWithLifecycle()
    // Which medication is being edited: null for none, "" for a new one, otherwise its id.
    var editMed by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(openRequest) {
        if (openRequest == com.pulseline.MainActivity.OPEN_MEDICATIONS) {
            showDevices = false; openRecording = null; editMed = null; showMeds = true
            onOpenHandled()
        }
    }
    val snackbar = remember { SnackbarHostState() }

    LaunchedEffect(state.message) {
        val m = state.message ?: return@LaunchedEffect
        snackbar.showSnackbar(m)
        vm.dismissMessage()
    }

    // Keep the screen on while talking to the devices, so a measurement isn't cut short.
    val view = LocalView.current
    val busy = state.busy != null
    DisposableEffect(busy) {
        view.keepScreenOn = busy
        onDispose { view.keepScreenOn = false }
    }

    val inner = showDevices || openRecording != null || showMeds || editMed != null || showSleep
    fun back() {
        when {
            editMed != null -> editMed = null
            openRecording != null -> openRecording = null
            showSleep -> { showSleep = false; editSleep = null }
            showMeds -> showMeds = false
            else -> showDevices = false
        }
    }
    BackHandler(enabled = inner) { back() }

    val nowSec = rememberNowSec()
    val calibrationDue = state.loaded && calibrationAdvice(state, nowSec).isDue

    val recording = openRecording?.let { id -> state.recordings.firstOrNull { it.record.id == id } }
    val title = when {
        editMed != null -> if (editMed == "") "Add medication" else "Edit medication"
        showMeds -> "Medications"
        showSleep -> "Sleep"
        showDevices -> "Devices"
        recording != null -> "Recording"
        else -> if (tab == Tab.TODAY) "Pulseline" else tab.label
    }

    Scaffold(
        topBar = {
            Column {
                TopAppBar(
                    title = {
                        if (title == "Pulseline") {
                            Row(verticalAlignment = Alignment.Bottom) {
                                Text(title)
                                Text(
                                    "  ${com.pulseline.BuildConfig.VERSION_NAME}",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(bottom = 3.dp),
                                )
                            }
                        } else Text(title)
                    },
                    navigationIcon = {
                        if (inner) {
                            IconButton(onClick = { back() }) {
                                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                            }
                        }
                    },
                    actions = {
                        if (!inner) {
                            IconButton(onClick = { showDevices = true }) { Icon(Icons.Rounded.Settings, contentDescription = "Devices and settings") }
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
                )
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        },
        bottomBar = {
            if (!inner) {
                NavigationBar {
                    Tab.entries.forEach { t ->
                        NavigationBarItem(
                            selected = tab == t,
                            onClick = { tab = t },
                            icon = {
                                if (t == Tab.CALIBRATE && calibrationDue) {
                                    BadgedBox(badge = { Badge() }) { Icon(t.icon, contentDescription = "Calibration due") }
                                } else {
                                    Icon(t.icon, contentDescription = null)
                                }
                            },
                            label = { Text(t.label) },
                        )
                    }
                }
            }
        },
        snackbarHost = { SnackbarHost(snackbar) },
        containerColor = MaterialTheme.colorScheme.background,
    ) { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
            Column(Modifier.fillMaxSize()) {
                if (!btOn) {
                    Box(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                        Notice("Bluetooth is off.", Icons.Rounded.BluetoothDisabled, MaterialTheme.colorScheme.error)
                    }
                    TextButton(
                        onClick = { enableBt.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)) },
                        modifier = Modifier.padding(horizontal = 16.dp),
                    ) { Text("Turn on Bluetooth") }
                }
                Box(Modifier.weight(1f)) {
                    when {
                        editMed != null -> MedicationEditor(vm, editMed?.ifEmpty { null }, onDone = { editMed = null; showMeds = true })
                        showMeds -> MedicationsScreen(vm, onEdit = { editMed = it ?: "" })
                        showSleep -> SleepScreen(
                            state,
                            editing = editSleep?.let { java.time.LocalDate.parse(it) },
                            onEdit = { editSleep = it?.toString() },
                            onSave = vm::saveSleepEdit,
                            onReset = vm::clearSleepEdit,
                        )
                        showDevices -> DevicesScreen(vm, state)
                        recording != null -> RecordingDetail(recording, state)
                        else -> when (tab) {
                            Tab.TODAY -> TodayScreen(
                                state = state,
                                onSync = vm::sync,
                                onOpen = { openRecording = it },
                                onCalibrate = { tab = Tab.CALIBRATE },
                                onDevices = { showDevices = true },
                                order = cardOrder,
                                onOrder = vm::setCardOrder,
                                onSleep = { showSleep = true },
                                onEditSleep = { editSleep = it.toString(); showSleep = true },
                                medications = { TodayMedsCard(vm, onManage = { showMeds = true }, onAdd = { editMed = "" }) },
                            )
                            Tab.RECORDINGS -> RecordingsScreen(state) { openRecording = it }
                            Tab.CALIBRATE -> CalibrateScreen(vm, state, onDevices = { showDevices = true })
                            Tab.INSIGHTS -> InsightsScreen(vm, state)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PermissionScreen(needsSettings: Boolean, onGrant: () -> Unit, onSettings: () -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(Icons.Rounded.Favorite, contentDescription = null, tint = MaterialTheme.colorScheme.tertiary, modifier = Modifier.padding(8.dp))
        Text("Pulseline", style = MaterialTheme.typography.headlineSmall)
        Spacer(Modifier.height(8.dp))
        Text(
            "Pulseline needs permission to find and connect to your band and cuff over Bluetooth. " +
                "It doesn't use your location.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(24.dp))
        Button(onClick = onGrant) {
            Icon(Icons.Rounded.Bluetooth, contentDescription = null)
            Text("  Allow Bluetooth")
        }
        if (needsSettings) {
            Spacer(Modifier.height(24.dp))
            Text(
                "If nothing happens when you tap it, Android has stopped asking. Open settings, then tap " +
                    "Permissions > Nearby devices > Allow.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            OutlinedButton(onClick = onSettings) { Text("Open settings") }
        }
    }
}
