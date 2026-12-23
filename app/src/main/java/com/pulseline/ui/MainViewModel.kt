package com.pulseline.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.pulseline.ble.BandClient
import com.pulseline.ble.BandInfo
import com.pulseline.ble.CuffClient
import com.pulseline.ble.FoundDevice
import com.pulseline.ble.GattClient
import com.pulseline.ble.Scanner
import com.pulseline.core.ActivityEntry
import com.pulseline.core.CuffReading
import com.pulseline.core.Dsp
import com.pulseline.core.Measurement
import com.pulseline.core.ModelReport
import com.pulseline.core.Protocol
import com.pulseline.core.SignalQuality
import com.pulseline.data.PairItem
import com.pulseline.data.RecordingItem
import com.pulseline.data.Export
import com.pulseline.data.SavedPair
import com.pulseline.data.Store
import com.pulseline.engine.BackgroundSync
import com.pulseline.engine.Backup
import com.pulseline.engine.Engine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import kotlin.time.Duration.Companion.milliseconds

sealed interface CalStep {
    data object Idle : CalStep
    data class Checking(val status: String) : CalStep
    data class CheckDone(val item: RecordingItem?, val ok: Boolean) : CalStep
    data class Measuring(val startedAtMs: Long, val status: String) : CalStep
    data class Done(val reading: CuffReading?, val pair: PairItem?, val note: String) : CalStep
    data class Failed(val message: String) : CalStep
}

data class UiState(
    val loaded: Boolean = false,
    val bandAddress: String? = null,
    val cuffAddress: String? = null,
    val bandState: GattClient.State = GattClient.State.DISCONNECTED,
    val cuffState: GattClient.State = GattClient.State.DISCONNECTED,
    val bandInfo: BandInfo = BandInfo(),
    val cuffBattery: Int? = null,
    val cuffReady: Boolean = false,
    val busy: String? = null,
    val progress: String? = null,
    val recordings: List<RecordingItem> = emptyList(),
    val pairs: List<PairItem> = emptyList(),
    val activity: List<ActivityEntry> = emptyList(),
    /** When the band was on its charger, from [activity]. */
    val charging: List<LongRange> = emptyList(),
    val model: ModelReport? = null,
    val lastSync: Long = 0L,
    val lastSyncNew: Int = -1,
    val cal: CalStep = CalStep.Idle,
    val cooldownUntilMs: Long = 0L,
    val message: String? = null,
    val clearAfterSync: Boolean = false,
    /** Every valid cuff reading, newest first. */
    val bpHistory: List<Store.CuffLogEntry> = emptyList(),
    val sleep: List<com.pulseline.core.SleepNight> = emptyList(),
    val nights: List<com.pulseline.core.NightVitals> = emptyList(),
    val backgroundSync: Boolean = true,
    val autoBackup: Boolean = true,
    val lastBackup: Long = 0L,
)

class MainViewModel(app: Application) : AndroidViewModel(app) {
    val engine = Engine.get(app)
    private val store = engine.store
    val scanner: Scanner? = engine.adapter?.let { Scanner(it) }
    val foundDevices: StateFlow<List<FoundDevice>> = scanner?.devices ?: MutableStateFlow(emptyList())
    val scanning: StateFlow<Boolean> = scanner?.scanning ?: MutableStateFlow(false)
    val logLines: StateFlow<List<String>> = engine.logLines

    private val _ui = MutableStateFlow(settingsState(UiState()))
    val ui: StateFlow<UiState> = _ui

    private var job: Job? = null

    // ---------- medications ----------

    val meds get() = engine.medications

    fun saveMedication(m: com.pulseline.core.Medication) = viewModelScope.launch(Dispatchers.IO) { meds.save(m) }

    /** The Today screen's cards in the chosen order. */
    private val _cardOrder = MutableStateFlow(TodayCards.resolve(store.todayCardOrder))
    val cardOrder: StateFlow<List<String>> = _cardOrder
    fun setCardOrder(order: List<String>) {
        _cardOrder.value = order
        store.todayCardOrder = order
    }

    /** Light, dark, or following the phone. */
    private val _appearance = MutableStateFlow(com.pulseline.ui.theme.Appearance.resolve(store.appearance))
    val appearance: StateFlow<String> = _appearance
    fun setAppearance(mode: String) {
        _appearance.value = mode
        store.appearance = mode
        com.pulseline.ui.theme.Appearance.apply(getApplication(), mode)
        log("Appearance set to ${com.pulseline.ui.theme.Appearance.label(mode).lowercase()}")
    }

    fun saveSleepEdit(e: com.pulseline.core.SleepEdit) = viewModelScope.launch(Dispatchers.IO) { store.setSleepEdit(e); engine.dataChanged() }
    fun clearSleepEdit(date: java.time.LocalDate) = viewModelScope.launch(Dispatchers.IO) { store.clearSleepEdit(date); engine.dataChanged() }
    fun deleteMedication(id: String) = viewModelScope.launch(Dispatchers.IO) { meds.delete(id) }
    fun logDose(m: com.pulseline.core.Medication, due: java.time.LocalDateTime?, status: com.pulseline.core.DoseStatus) =
        viewModelScope.launch(Dispatchers.IO) { meds.log(m, due, status) }
    fun undoDose(medId: String, due: java.time.LocalDateTime?) = viewModelScope.launch(Dispatchers.IO) { meds.undo(medId, due) }

    init {
        // Medication alarms are set again each time the app opens, in case the phone dropped them.
        viewModelScope.launch(Dispatchers.IO) { meds.reload(); meds.reschedule() }

        // Follow whichever band and cuff are chosen, and refresh when stored data changes
        // (including after a background sync).
        viewModelScope.launch {
            engine.band.collectLatest { b ->
                if (b == null) {
                    _ui.update { it.copy(bandState = GattClient.State.DISCONNECTED, bandInfo = BandInfo()) }
                } else coroutineScope {
                    launch { b.gatt.state.collect { s -> _ui.update { it.copy(bandState = s) } } }
                    launch { b.info.collect { i -> _ui.update { it.copy(bandInfo = i) } } }
                }
            }
        }
        viewModelScope.launch {
            engine.cuff.collectLatest { c ->
                if (c == null) {
                    _ui.update { it.copy(cuffState = GattClient.State.DISCONNECTED, cuffReady = false, cuffBattery = null) }
                } else c.gatt.state.collect { s ->
                    _ui.update { it.copy(cuffState = s, cuffReady = s == GattClient.State.CONNECTED && c.measurementUuid != null, cuffBattery = c.battery) }
                }
            }
        }
        viewModelScope.launch {
            engine.storageProblem.collect { text ->
                if (text != null) { say(text); engine.storageProblem.value = null }
            }
        }
        viewModelScope.launch {
            engine.dataVersion.collectLatest {
                delay(300.milliseconds) // let a burst of saves settle before re-analysing
                recompute()
            }
        }
    }

    private fun settingsState(s: UiState) = s.copy(
        bandAddress = store.bandAddress, cuffAddress = store.cuffAddress, lastSync = store.lastSyncSec, lastSyncNew = store.lastSyncNewRecordings,
        clearAfterSync = store.clearAfterSync, backgroundSync = store.backgroundSync,
        autoBackup = store.autoBackup, lastBackup = store.lastBackupSec,
    )

    private fun refreshSettings() = _ui.update { settingsState(it) }

    fun log(line: String) = engine.log(line)

    fun bluetoothOn(): Boolean = engine.bluetoothOn()

    fun dismissMessage() = _ui.update { it.copy(message = null) }

    fun showMessage(msg: String) = say(msg)

    private fun say(msg: String) {
        log(msg)
        _ui.update { it.copy(message = msg) }
    }

    // ---------- settings ----------

    /** The user has checked that readings look right on this firmware, so clearing can resume. */
    fun approveFirmware(version: String) {
        store.firmwareApproved = version
        refreshSettings()
        log("Firmware $version marked as checked; clearing the band can resume")
        say("Thanks. Clearing the band will resume on the next sync.")
    }

    fun setClearAfterSync(on: Boolean) {
        store.clearAfterSync = on
        refreshSettings()
        log("Clear band after sync turned ${if (on) "on" else "off"}")
    }

    fun setBackgroundSync(on: Boolean) {
        store.backgroundSync = on
        BackgroundSync.schedule(getApplication())
        refreshSettings()
        log("Background sync turned ${if (on) "on" else "off"}")
    }

    fun setAutoBackup(on: Boolean) {
        store.autoBackup = on
        BackgroundSync.schedule(getApplication())
        refreshSettings()
        log("Weekly backup turned ${if (on) "on" else "off"}")
    }

    // ---------- devices ----------

    fun chooseBand(address: String) {
        engine.chooseBand(address)
        refreshSettings()
    }

    fun chooseCuff(address: String) {
        engine.chooseCuff(address)
        refreshSettings()
    }

    private suspend fun ensureBand(): BandClient? {
        _ui.update { it.copy(progress = "Connecting to band…") }
        val (b, err) = engine.connectBand()
        if (b == null) say(err ?: "Couldn't connect to the band.")
        return b
    }

    private suspend fun ensureCuff(): CuffClient? {
        _ui.update { it.copy(progress = "Connecting to cuff… press its button if it is asleep") }
        val (c, err) = engine.connectCuff()
        if (c == null) say(err ?: "Couldn't connect to the cuff.")
        else _ui.update { it.copy(cuffBattery = c.battery, cuffReady = true) }
        return c
    }

    fun connectCuffNow() = launchJob("Connecting to cuff") { ensureCuff() }

    fun cuffTable(): String = engine.cuff.value?.describe() ?: "Connect to the cuff first."

    fun disconnectAll() {
        job?.cancel()
        engine.disconnectAll()
    }

    // ---------- jobs ----------

    /** Runs one device operation at a time, waiting if the background sync is using the band. */
    private fun launchJob(label: String, block: suspend () -> Unit) {
        if (job?.isActive == true) return
        job = viewModelScope.launch {
            _ui.update { it.copy(busy = label, progress = null) }
            try {
                if (engine.deviceLock.isLocked) _ui.update { it.copy(progress = "Waiting for the background sync to finish…") }
                engine.deviceLock.withLock { block() }
            } catch (e: CancellationException) {
                log("$label cancelled")
                throw e
            } catch (e: Exception) {
                say("$label failed: ${e.message ?: e.javaClass.simpleName}")
            } finally {
                _ui.update {
                    val stuck = it.cal is CalStep.Checking || it.cal is CalStep.Measuring
                    it.copy(
                        busy = null, progress = null,
                        cal = if (stuck) CalStep.Failed("Interrupted. If the cuff is still inflating, press its button to release it.") else it.cal,
                    )
                }
            }
        }
    }

    fun cancel() {
        job?.cancel()
        if (_ui.value.cal is CalStep.Measuring) {
            _ui.update { it.copy(cal = CalStep.Failed("Stopped. If the cuff is still inflating, press its button to release it.")) }
        } else if (_ui.value.cal is CalStep.Checking) {
            _ui.update { it.copy(cal = CalStep.Idle) }
        }
    }

    fun sync() = launchJob("Syncing") {
        val result = engine.syncLocked { p -> _ui.update { it.copy(progress = p) } }
        refreshSettings()
        _ui.update { it.copy(progress = "Analysing…") }
        recompute()
        say(result.message)
    }

    fun signalCheck() = launchJob("Signal check") {
        val b = ensureBand() ?: return@launchJob
        _ui.update { it.copy(cal = CalStep.Checking("Starting… keep your band arm still")) }
        val savedBefore = withContext(Dispatchers.IO) { store.recordIds() }
        val startSec = nowSec()
        val ch = b.startRecording(Protocol.TRIGGER_CHECK)
            ?: run { _ui.update { it.copy(cal = CalStep.Failed("The band didn't start a recording.")) }; return@launchJob }
        val recs = b.awaitRecording(Protocol.TRIGGER_CHECK, ch) { s -> _ui.update { it.copy(cal = CalStep.Checking(statusText(s))) } }
        if (recs.isNullOrEmpty() && b.gatt.state.value == GattClient.State.DISCONNECTED) {
            _ui.update { it.copy(cal = CalStep.Failed("The band disconnected during the check. Keep it near your phone and try again.")) }
            return@launchJob
        }
        if (recs.isNullOrEmpty()) {
            _ui.update { it.copy(cal = CalStep.Failed("No recording came back from the band. Try again.")) }
            return@launchJob
        }
        recompute() // the recordings were saved as the download ended
        val mine = Measurement.recordingsFrom(recs, savedBefore, startSec, nowSec())
        if (mine.isEmpty()) {
            _ui.update { it.copy(cal = CalStep.Failed("This check's recording didn't arrive whole. Try again. If it keeps happening, sync once to set the band's clock.")) }
            return@launchJob
        }
        val best = bestOf(mine.map { it.id })
        val ok = best != null && best.analysis.quality != SignalQuality.POOR
        _ui.update { it.copy(cal = CalStep.CheckDone(best, ok)) }
    }

    fun measurePaired() = launchJob("Paired reading") {
        val now = System.currentTimeMillis()
        if (now < _ui.value.cooldownUntilMs) {
            say("Wait for the countdown: readings need a minute's rest between them.")
            return@launchJob
        }
        val b = ensureBand() ?: return@launchJob
        val c = ensureCuff() ?: return@launchJob
        _ui.update { it.copy(cal = CalStep.Measuring(System.currentTimeMillis(), "Starting…")) }
        val savedBefore = withContext(Dispatchers.IO) { store.recordIds() }
        val startSec = nowSec()

        val bandCh = b.startRecording(Protocol.TRIGGER_PAIRED)
            ?: run { _ui.update { it.copy(cal = CalStep.Failed("The band didn't start a recording.")) }; return@launchJob }
        val cuffCh = c.startMeasurement()
        if (cuffCh == null) {
            b.cancelRecording(Protocol.TRIGGER_PAIRED, bandCh)
            _ui.update { it.copy(cal = CalStep.Failed("The cuff didn't start. Check it's on your other arm and awake.")) }
            return@launchJob
        }
        _ui.update { it.copy(cal = CalStep.Measuring(System.currentTimeMillis(), "Measuring — stay still and quiet")) }

        // The cuff's message is saved the moment its wait ends, without waiting for the band, so
        // stopping early or losing the band can't lose it.
        var cuffTimeSec = 0L
        var bandDone = false
        val (reading, recs) = coroutineScope {
            val r = async {
                Measurement.savingOnExit(received = { c.lastRaw }, save = { raw ->
                    cuffTimeSec = nowSec()
                    withContext(Dispatchers.IO) {
                        store.appendCuffReading(Store.CuffLogEntry(cuffTimeSec, raw, CuffReading.parse(raw), null))
                    }
                    engine.dataChanged()
                }) { c.awaitMeasurement(cuffCh) }
            }
            val w = async {
                b.awaitRecording(Protocol.TRIGGER_PAIRED, bandCh) { s ->
                    if (s == Protocol.TRIGGER_STATUS_DONE) {
                        bandDone = true
                        _ui.update { st -> (st.cal as? CalStep.Measuring)?.let { st.copy(cal = it.copy(status = "Band done, waiting for cuff…")) } ?: st }
                    }
                }
            }
            val cuffReading = r.await()
            // Without a cuff reading there's nothing to pair, so don't sit through the band's
            // recording. If it has finished, let the download end; it's worth keeping.
            if (cuffReading == null && !bandDone) {
                w.cancelAndJoin()
                null to null
            } else {
                cuffReading to w.await()
            }
        }
        val bandLost = b.gatt.state.value == GattClient.State.DISCONNECTED
        val cuffLost = c.gatt.state.value == GattClient.State.DISCONNECTED
        _ui.update { it.copy(cooldownUntilMs = System.currentTimeMillis() + 60_000) }

        if (reading == null) {
            val why = if (cuffLost) "The cuff disconnected before sending a reading. If it's still inflating, press its button to release it."
                else "No reading came from the cuff. Make sure it's snug and try again."
            _ui.update { it.copy(cal = CalStep.Failed(why)) }
            recompute()
            return@launchJob
        }
        if (!reading.isPlausible) {
            recompute()
            _ui.update { it.copy(cal = CalStep.Done(reading, null, "The cuff reported an error or an unusual value. It's saved for export but not used for the model.")) }
            return@launchJob
        }
        val pair = SavedPair(
            id = "pair_" + (now / 1000),
            timeSec = cuffTimeSec,
            reading = reading,
            recordIds = Measurement.recordingsFrom(recs.orEmpty(), savedBefore, startSec, nowSec()).map { it.id },
        )
        withContext(Dispatchers.IO) {
            store.addPair(pair)
            store.linkCuffReading(cuffTimeSec, pair.id)
        }
        recompute()
        val item = _ui.value.pairs.firstOrNull { it.pair.id == pair.id }
        val note = when {
            pair.recordIds.isEmpty() && bandLost -> "Saved, but the band disconnected before its recording arrived, so this reading can't be used for the model. Keep the band near your phone."
            pair.recordIds.isEmpty() -> "Saved, but this measurement's band recording didn't arrive whole, so it can't be used for the model. If it keeps happening, sync once to set the band's clock."
            item?.usable == true -> "Saved. The band signal was clean enough to use."
            else -> "Saved, but the band signal was too noisy to use. Keep the band arm still and supported."
        }
        _ui.update { it.copy(cal = CalStep.Done(reading, item, note)) }
    }

    fun resetCalibration() = _ui.update { it.copy(cal = CalStep.Idle) }

    private fun statusText(s: Int): String = when (s) {
        0x00 -> "Preparing…"
        Protocol.TRIGGER_STATUS_STARTED -> "Recording — keep your band arm still"
        Protocol.TRIGGER_STATUS_DONE -> "Downloading…"
        0x04, 0x05 -> "Band reported possible movement — stay still"
        else -> "Recording…"
    }

    fun deletePair(id: String) = viewModelScope.launch {
        withContext(Dispatchers.IO) { store.deletePair(id) }
        engine.dataChanged()
    }

    /** How many backups and downloads are in Downloads/Systidal, as far as Android lets Systidal see. */
    suspend fun savedBackups(): Int = withContext(Dispatchers.IO) { runCatching { Backup.saved(getApplication()).size }.getOrDefault(0) }

    fun restore(file: Uri) = launchJob("Restoring") {
        val resolver = getApplication<Application>().contentResolver
        val message = engine.restore({ resolver.openInputStream(file) ?: throw IOException("the file couldn't be opened.") }) { p ->
            _ui.update { it.copy(progress = p) }
        }
        recompute()
        say(message)
    }

    fun deleteAll(alsoBackups: Boolean) = viewModelScope.launch {
        engine.clearLog()
        val leftBehind = withContext(Dispatchers.IO) {
            store.deleteAll()
            meds.cleared()
            Export.clearTemporary(getApplication())
            if (!alsoBackups) 0 else runCatching { Backup.deleteSaved(getApplication()) }.getOrDefault(-1)
        }
        engine.forgetAnalyses()
        refreshSettings()
        recompute()
        say(
            when {
                leftBehind != 0 -> "Systidal's data was deleted, but some backups weren't. Delete them in the Files app, under Downloads/Systidal."
                alsoBackups -> "All Systidal data and backups deleted. Nothing on the band was changed."
                else -> "All Systidal data deleted. Nothing on the band was changed."
            }
        )
    }

    suspend fun buildExport(): File {
        val s = _ui.value
        return withContext(Dispatchers.IO) {
            store.rawLog.flush()
            Export.build(getApplication(), store, s.recordings, s.pairs, s.activity, s.model, s.sleep, s.nights)
        }
    }

    fun storageBytes(): Long = store.storageBytes()

    // ---------- analysis ----------

    private fun nowSec() = System.currentTimeMillis() / 1000

    private fun bestOf(ids: List<String>): RecordingItem? {
        val items = _ui.value.recordings.filter { it.record.id in ids }
        val i = Dsp.best(items.map { it.analysis }) ?: return null
        return items[i]
    }

    private suspend fun recompute() {
        val snap = engine.snapshot()
        _ui.update {
            it.copy(
                loaded = true, recordings = snap.recordings, pairs = snap.pairs, model = snap.model,
                activity = snap.activity, charging = com.pulseline.core.Charging.periods(snap.activity, nowSec()), bpHistory = snap.bpHistory, sleep = snap.sleep, nights = snap.nights,
                lastSync = store.lastSyncSec, lastSyncNew = store.lastSyncNewRecordings, lastBackup = store.lastBackupSec,
            )
        }
    }

    override fun onCleared() {
        scanner?.stop()
    }
}
