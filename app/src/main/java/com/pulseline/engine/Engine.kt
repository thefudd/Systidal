package com.pulseline.engine

import com.pulseline.core.Firmware

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.Context
import com.pulseline.ble.BandClient
import com.pulseline.ble.CuffClient
import com.pulseline.ble.WaveformDownload
import com.pulseline.core.ActivityEntry
import com.pulseline.core.BpModel
import com.pulseline.core.CalibrationPlan
import com.pulseline.core.Dsp
import com.pulseline.core.ModelReport
import com.pulseline.core.NightVitals
import com.pulseline.core.Protocol
import com.pulseline.core.PulseAnalysis
import com.pulseline.core.RecordingPoint
import com.pulseline.core.SignalQuality
import com.pulseline.core.SleepNight
import com.pulseline.core.SyncCheck
import com.pulseline.core.TrainingPair
import com.pulseline.core.Vitals
import com.pulseline.core.RecordInfo
import com.pulseline.data.PairItem
import com.pulseline.data.RecordingItem
import com.pulseline.data.Restore
import com.pulseline.data.Store
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException
import java.io.InputStream
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** Everything the screens and reports show, computed from what is stored. */
data class Snapshot(
    val recordings: List<RecordingItem>,
    val pairs: List<PairItem>,
    val model: ModelReport,
    val activity: List<ActivityEntry>,
    val bpHistory: List<Store.CuffLogEntry>,
    val sleep: List<SleepNight>,
    val nights: List<NightVitals>,
)

data class SyncResult(val ok: Boolean, val message: String, val newRecords: Int = 0)

/**
 * The one place that talks to the devices and the stored data. Shared by the app's screens and
 * the background sync, so they use the same connections and never talk to the band at once:
 * every band or cuff operation runs while holding [deviceLock].
 */
@SuppressLint("MissingPermission")
class Engine private constructor(private val context: Context) {
    /** Set when a stored file couldn't be read, for the screens to show. Declared before [store], which may set it. */
    val storageProblem = MutableStateFlow<String?>(null)

    val store = Store(context) { what ->
        val text = "Some of your $what couldn't be read. A copy was kept and is included in the data download."
        storageProblem.update { if (it == null) text else "$it $text" }
        Notifier.unreadable(context, storageProblem.value ?: text)
    }
    val medications = MedicationManager(context, store)
    val adapter: BluetoothAdapter? = context.getSystemService(BluetoothManager::class.java)?.adapter

    /** Held for the whole of any operation that talks to the band or cuff. */
    val deviceLock = Mutex()

    /** Increases whenever stored data changes, so open screens know to refresh. */
    private val _dataVersion = MutableStateFlow(0L)
    val dataVersion: StateFlow<Long> = _dataVersion
    fun dataChanged() = _dataVersion.update { it + 1 }

    // ---------- log ----------

    private val _log = MutableStateFlow<List<String>>(emptyList())
    val logLines: StateFlow<List<String>> = _log
    private val clock = DateTimeFormatter.ofPattern("HH:mm:ss")

    fun log(line: String) {
        val entry = "${LocalTime.now().format(clock)}  $line"
        _log.update { (it + entry).takeLast(400) }
        store.rawLog.note(line) // the full log is kept on disk and exported
    }

    fun clearLog() { _log.value = emptyList() }

    private fun rawSink(device: String): (String, UUID?, ByteArray?) -> Unit =
        { event, uuid, value -> store.rawLog.record(device, event, uuid, value) }

    // ---------- devices ----------

    private val _band = MutableStateFlow<BandClient?>(null)
    val band: StateFlow<BandClient?> = _band
    private val _cuff = MutableStateFlow<CuffClient?>(null)
    val cuff: StateFlow<CuffClient?> = _cuff

    fun bluetoothOn(): Boolean = adapter?.isEnabled == true

    fun chooseBand(address: String) {
        _band.value?.close(); _band.value = null
        store.bandAddress = address
        log("Band set to $address")
    }

    fun chooseCuff(address: String) {
        _cuff.value?.close(); _cuff.value = null
        store.cuffAddress = address
        store.cuffMeasurementUuid = null
        log("Cuff set to $address")
    }

    @Synchronized
    fun bandClient(): BandClient? {
        _band.value?.let { return it }
        val address = store.bandAddress ?: return null
        val device = adapter?.getRemoteDevice(address) ?: return null
        return BandClient(context, device, ::log, rawSink("band"), ::saveDownload, ::saveActivity).also { _band.value = it }
    }

    @Synchronized
    fun cuffClient(): CuffClient? {
        _cuff.value?.let { return it }
        val address = store.cuffAddress ?: return null
        val device = adapter?.getRemoteDevice(address) ?: return null
        return CuffClient(context, device, ::log, rawSink("cuff")).also { _cuff.value = it }
    }

    /** Connects to the band if needed. Returns the client, or a message saying what's wrong. */
    suspend fun connectBand(): Pair<BandClient?, String?> {
        val b = bandClient() ?: return null to "Choose your band in Devices first."
        if (!b.gatt.ready) {
            if (!b.connect()) return null to "Couldn't connect to the band. Is it nearby and charged?"
            refreshInfo(b)
        }
        return b to null
    }

    suspend fun connectCuff(): Pair<CuffClient?, String?> {
        val c = cuffClient() ?: return null to "Choose your cuff in Devices first."
        if (!c.gatt.ready) {
            val known = store.cuffMeasurementUuid?.let { runCatching { UUID.fromString(it) }.getOrNull() }
            if (!c.connect(known)) return null to "Couldn't connect to the cuff. Press its button to wake it, then try again."
            c.measurementUuid?.let { store.cuffMeasurementUuid = it.toString() }
        }
        if (c.measurementUuid == null) {
            return null to "Connected to the cuff but couldn't find its measurement channel. Send the cuff's table from Devices > Diagnostics."
        }
        return c to null
    }

    fun disconnectAll() {
        _band.value?.close()
        _cuff.value?.close()
    }

    // ---------- saving what the band sends ----------

    @Volatile private var lastNewRecords = 0
    @Volatile private var lastDownload: WaveformDownload? = null
    @Volatile private var lastDownloadSaved = false
    @Volatile private var lastNewActivity = 0

    /** Saves a waveform download as soon as it ends, whether it finished, failed or was cancelled. */
    private suspend fun saveDownload(d: WaveformDownload) {
        withContext(Dispatchers.IO) {
            try {
                val repaired = store.needingRepair(d.records).map { it.id }
                val added = store.saveRecords(d.records)
                if (repaired.isNotEmpty()) reanalyse(repaired)
                val partial = store.saveDamaged(d.damaged + listOfNotNull(d.orphanBytes.takeIf { it.isNotEmpty() }))
                if (partial > 0) log("Saved $partial damaged or partial recording(s) for export")
                lastNewRecords = added
                lastDownload = d
                lastDownloadSaved = d.records.all { store.isSaved(it) }
            } catch (e: Exception) {
                lastDownloadSaved = false
                log("Saving recordings failed: ${e.message}")
            }
        }
        dataChanged()
    }

    /** Returns true only when the packets are safely on disk. */
    private suspend fun saveActivity(packets: List<ByteArray>, entries: List<ActivityEntry>): Boolean {
        val ok = withContext(Dispatchers.IO) {
            try {
                val saved = store.saveActivityPackets(packets)
                lastNewActivity = store.mergeActivity(entries)
                saved
            } catch (e: Exception) {
                log("Saving activity failed: ${e.message}")
                false
            }
        }
        dataChanged()
        return ok
    }

    // ---------- sync ----------

    /**
     * Downloads everything from the band, sets its clock and, if turned on, clears it.
     * The caller must hold [deviceLock].
     */
    suspend fun syncLocked(progress: (String) -> Unit = {}): SyncResult {
        progress("Connecting to band…")
        val (b, err) = connectBand()
        if (b == null) {
            log(err ?: "Couldn't connect to the band")
            return SyncResult(false, err ?: "Couldn't connect to the band.")
        }
        b.setClock()
        refreshInfo(b)
        // Read afresh: refreshInfo falls back to the last known count if the band has gone.
        val expected = b.readPending()
        val pending = expected ?: 0
        val clear = store.clearAfterSync && firmwareTrusted(b.info.value.firmware).also { ok ->
            if (!ok && store.clearAfterSync) log("Band not cleared: firmware ${b.info.value.firmware} hasn't been checked with Pulseline yet")
        }
        var newRecords = 0
        var recordingsCleared = false
        var blocksSeen = 0
        var recordingsSaved = true
        if (pending > 0) {
            progress("Downloading ${Protocol.recordingsWaiting(pending)} recordings…")
            lastNewRecords = 0
            lastDownload = null
            lastDownloadSaved = false
            b.downloadWaveforms { frames -> progress("Downloading… ${minOf(100, frames * 100 / maxOf(1, pending))}%") }
            newRecords = lastNewRecords // saved by saveDownload as the download ended
            val d = lastDownload
            blocksSeen = d?.framesSeen ?: 0
            recordingsSaved = d != null && lastDownloadSaved
            if (clear) {
                when {
                    d == null || !lastDownloadSaved -> log("Recordings not cleared: not all were saved")
                    !d.clean -> log("Recordings not cleared: the download had gaps or damaged pieces")
                    d.framesSeen < pending -> log("Recordings not cleared: received ${d.framesSeen} of $pending blocks")
                    else -> {
                        progress("Clearing the band…")
                        recordingsCleared = b.clearWaveforms(pending)
                    }
                }
            }
        }
        progress("Reading activity…")
        lastNewActivity = 0
        val activity = b.downloadActivity(clear) // saved by saveActivity before any clearing
        val newActivity = lastNewActivity
        refreshInfo(b)

        // An incomplete sync doesn't count as one, so the "no sync for a day" alert still works.
        val problem = SyncCheck.problem(expected, blocksSeen, recordingsSaved, activity.complete)
        if (problem != null) {
            val message = "Sync incomplete: $problem." +
                (if (newRecords > 0) " Saved $newRecords new recording${if (newRecords == 1) "" else "s"}." else "") +
                " Keep the band near your phone and sync again."
            log("$message ($blocksSeen of ${expected ?: "?"} blocks, ${activity.packets} activity packets)")
            dataChanged()
            return SyncResult(false, message, newRecords)
        }
        store.lastSyncSec = System.currentTimeMillis() / 1000
        store.lastSyncNewRecordings = newRecords

        val base = when {
            newRecords > 0 -> "Saved $newRecords new recording${if (newRecords == 1) "" else "s"}."
            pending == 0 && newActivity == 0 -> "Up to date. The band had nothing new."
            else -> "Up to date."
        }
        val recordingsDone = pending == 0 || recordingsCleared
        val clearNote = when {
            !clear -> ""
            pending == 0 && activity.packets == 0 -> "" // nothing was there to clear
            recordingsDone && activity.bandEmpty -> " Band cleared."
            recordingsDone || activity.bandEmpty -> " Band partly cleared; the rest will be cleared next sync."
            else -> " Band not cleared this time; it will try again next sync."
        }
        val message = base + clearNote
        log("Sync: $message")
        dataChanged()
        return SyncResult(true, message, newRecords)
    }

    // ---------- analysis ----------

    /**
     * Every recording's analysis, kept in memory and saved to an index file, so a refresh reads
     * only recordings that are new since last time. Samples are loaded only to draw one recording.
     */
    private val index = ConcurrentHashMap<String, Pair<RecordInfo, PulseAnalysis>>()
    @Volatile private var indexLoaded = false
    /** Measurements that came from a light backup, without their waveforms. */
    @Volatile private var archive: Map<String, Pair<RecordInfo, PulseAnalysis>> = emptyMap()

    /** True if only this recording's measurements are on the phone, not its waveform. */
    fun isArchived(id: String): Boolean = id in archive && !store.hasRecord(id)
    private val indexLock = Mutex()
    /** Recordings that couldn't be analysed (incomplete files), so they aren't retried on every refresh. */
    private val unreadable = ConcurrentHashMap.newKeySet<String>()

    suspend fun indexed(): Map<String, Pair<RecordInfo, PulseAnalysis>> = indexLock.withLock {
        withContext(Dispatchers.IO) {
            if (!indexLoaded) {
                store.loadIndex()?.forEach { index[it.first.id] = it }
                archive = store.loadArchive().associateBy { it.first.id }
                indexLoaded = true
            }
            val ids = store.recordIds()
            var changed = false
            for (id in ids) {
                if (index.containsKey(id) || unreadable.contains(id)) continue
                val r = store.loadRecord(id)
                if (r == null) { unreadable += id; continue }
                index[id] = RecordInfo.of(r) to Dsp.analyze(r.samples()).withoutDisplay()
                changed = true
            }
            for ((id, entry) in archive) if (index.putIfAbsent(id, entry) == null) changed = true
            for (gone in index.keys - ids - archive.keys) { index.remove(gone); changed = true }
            // The index only saves time, so a full phone mustn't stop the screens from loading.
            if (changed) try { store.saveIndex(index.values) } catch (e: IOException) { log("Saving the recording index failed: ${e.message}") }
            HashMap(index)
        }
    }

    /** Drops what was worked out from stored copies that have since been replaced, so it is redone. */
    private suspend fun reanalyse(ids: List<String>) = indexLock.withLock {
        for (id in ids) { index.remove(id); unreadable.remove(id) }
        synchronized(displayCache) { ids.forEach { displayCache.remove(it) } }
        modelCache = null // its key has recording ids, which stay the same
        log("Repaired ${ids.size} damaged stored recording(s)")
    }

    private val displayCache = object : LinkedHashMap<String, FloatArray>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, FloatArray>?) = size > 12
    }

    /** The filtered waveform for drawing one recording; loaded from its file when first shown. */
    fun display(id: String): FloatArray {
        synchronized(displayCache) { displayCache[id]?.let { return it } }
        val d = store.loadRecord(id)?.let { Dsp.analyze(it.samples()).display } ?: FloatArray(0)
        synchronized(displayCache) { displayCache[id] = d }
        return d
    }

    fun forgetAnalyses() {
        index.clear()
        archive = emptyMap()
        indexLoaded = false
        unreadable.clear()
        synchronized(displayCache) { displayCache.clear() }
        modelCache = null
    }

    private fun pairItems(pairs: List<com.pulseline.data.SavedPair>, find: (String) -> Pair<RecordInfo, PulseAnalysis>?): List<PairItem> =
        pairs.map { p ->
            val members = p.recordIds.mapNotNull(find)
            val bi = Dsp.best(members.map { it.second })
            val best = bi?.let { RecordingItem(members[it].first, members[it].second, null, p.id) }
            val usable = best != null && best.analysis.features != null &&
                best.analysis.quality != SignalQuality.POOR && p.reading.isPlausible
            PairItem(p, best, usable)
        }.sortedByDescending { it.pair.timeSec }

    /** The model test is the slowest step (199 shuffles), so it reruns only when the paired readings change. */
    @Volatile private var modelCache: Pair<String, ModelReport>? = null

    private fun modelFor(items: List<PairItem>): ModelReport {
        val used = items.filter { it.usable }
        val key = ZoneId.systemDefault().id + "|" + used.joinToString(";") { "${it.pair.id}:${it.best?.record?.id}" }
        modelCache?.let { (k, m) -> if (k == key) return m }
        val m = BpModel.evaluate(
            used.map { TrainingPair(it.pair.timeSec, it.best!!.analysis.features!!.values, it.pair.reading.systolic, it.pair.reading.diastolic) }
        )
        modelCache = key to m
        return m
    }

    /** Everything the screens show, built from the index (no waveforms are read). */
    suspend fun snapshot(): Snapshot {
        val analysed = indexed()
        val pairs = withContext(Dispatchers.IO) { store.loadPairs() }
        val activity = withContext(Dispatchers.IO) { store.loadActivity().sortedBy { it.timeSec } }
        val sleepEdits = withContext(Dispatchers.IO) { store.loadSleepEdits() }
        val bpHistory = withContext(Dispatchers.IO) {
            store.loadCuffReadings().filter { it.reading?.isPlausible == true }.sortedByDescending { it.timeSec }
        }
        return withContext(Dispatchers.Default) {
            val pairOf = HashMap<String, String>()
            pairs.forEach { p -> p.recordIds.forEach { pairOf[it] = p.id } }
            val items = pairItems(pairs) { analysed[it] }
            val model = modelFor(items)
            val recItems = analysed.values.map { (r, a) ->
                val est = if (a.quality != SignalQuality.POOR) a.features?.let { model.estimate(it.values) } else null
                RecordingItem(r, a, est, pairOf[r.id])
            }.sortedByDescending { it.record.endTimeSec }

            val zone = ZoneId.systemDefault()
            val sleep = Vitals.applyEdits(Vitals.sleepNights(activity, zone), sleepEdits, activity)
            val points = recItems.map {
                RecordingPoint(it.record.endTimeSec, it.analysis.heartRate, it.analysis.rmssdMs, it.analysis.quality == SignalQuality.GOOD)
            }
            val nights = sleep.map { Vitals.nightVitals(it, points) }
            Snapshot(recItems, items, model, activity, bpHistory, sleep, nights)
        }
    }

    /** Calibration advice for the background job; cheap now that analyses come from the index. */
    suspend fun calibrationAdvice(nowSec: Long): CalibrationPlan.Advice {
        val analysed = indexed()
        val pairs = withContext(Dispatchers.IO) { store.loadPairs() }
        return withContext(Dispatchers.Default) {
            val items = pairItems(pairs) { analysed[it] }
            CalibrationPlan.advise(items.filter { it.usable }.map { it.pair.timeSec }, modelFor(items).usable, nowSec, ZoneId.systemDefault())
        }
    }

    // ---------- restore ----------

    /** Adds a backup's data to what is on the phone and returns a message saying what was added. */
    suspend fun restore(open: () -> InputStream, progress: (String) -> Unit = {}): String {
        withContext(Dispatchers.IO) {
            progress("Checking the backup…")
            val contents = store.readBackup(Restore.read(open))
            val job = currentCoroutineContext()
            val recordings = Restore.copyRecords(open, store) { n ->
                job.ensureActive()
                progress("Restoring recordings… $n")
            }
            var added: Store.Restored? = null
            medications.restore { store.restore(contents).also { added = it }.medicationIds }
            indexLock.withLock { forgetAnalyses() }
            val a = added!!
            fun count(n: Int, one: String, many: String) = if (n == 0) null else "$n ${if (n == 1) one else many}"
            listOfNotNull(
                count(recordings + a.measurements, "recording", "recordings"),
                count(a.cuffReadings, "cuff reading", "cuff readings"),
                count(a.pairs, "paired reading", "paired readings"),
                count(a.medicationIds.size, "medication", "medications"),
                count(a.doses, "logged dose", "logged doses"),
                count(a.activity, "activity entry", "activity entries"),
            )
        }.let { parts ->
            val text = if (parts.isEmpty()) "Nothing to restore: everything in this backup is already here."
            else "Restored " + parts.joinToString(", ") + "."
            log(text)
            dataChanged()
            return text
        }
    }

    // ---------- firmware ----------

    private suspend fun refreshInfo(b: BandClient) = b.refreshInfo().also { noteFirmware(it.firmware) }

    /** Clearing the band is only automatic on firmware Pulseline was tested on, or that the user has checked. */
    fun firmwareTrusted(version: String?): Boolean =
        version != null && (Firmware.status(version) == Firmware.Status.TESTED || store.firmwareApproved == version)

    /** Records the version the band reports, and alerts the user when it changes. */
    private fun noteFirmware(version: String?) {
        val v = version?.trim()?.takeIf { it.isNotEmpty() } ?: return
        val now = System.currentTimeMillis() / 1000
        store.firmwareCheckedSec = now
        val history = store.firmwareHistory
        val previous = history.lastOrNull()?.second
        if (previous == v) return
        store.firmwareHistory = history + (now to v)
        val status = Firmware.status(v)
        if (previous == null) {
            log("Band firmware $v (${status.label.lowercase()})")
            if (status != Firmware.Status.TESTED) Notifier.firmware(context, null, v, status)
        } else {
            log("Band firmware changed: $previous → $v (${status.label.lowercase()})")
            Notifier.firmware(context, previous, v, status)
        }
        dataChanged()
    }

    companion object {
        /** Safe to keep: [get] only ever passes the application context, which lives as long as the app. */
        @SuppressLint("StaticFieldLeak")
        @Volatile private var instance: Engine? = null

        fun get(context: Context): Engine =
            instance ?: synchronized(this) { instance ?: Engine(context.applicationContext).also { instance = it } }
    }
}
