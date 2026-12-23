package com.pulseline.data

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import com.pulseline.core.ActivityEntry
import com.pulseline.core.CuffReading
import com.pulseline.core.DoseLog
import com.pulseline.core.DoseStatus
import com.pulseline.core.Frequency
import com.pulseline.core.Medication
import com.pulseline.core.PulseAnalysis
import com.pulseline.core.RecordIndex
import com.pulseline.core.RecordInfo
import com.pulseline.core.SleepEdit
import java.time.LocalDate
import java.time.LocalDateTime
import com.pulseline.core.WaveformRecord
import com.pulseline.core.toHex
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption

/** A cuff reading saved with the ids of the band recordings taken at the same time. */
data class SavedPair(
    val id: String,
    val timeSec: Long,
    val reading: CuffReading,
    val recordIds: List<String>,
)

/**
 * Everything is stored as plain files in the app's private folder. A file that can't be read is
 * never overwritten: a copy is kept beside it and [onUnreadable] is told what it held.
 */
class Store(
    private val root: File,
    private val prefs: SharedPreferences,
    private val onUnreadable: (String) -> Unit = {},
) {
    constructor(context: Context, onUnreadable: (String) -> Unit = {}) : this(
        File(context.filesDir, "data"),
        context.getSharedPreferences("pulseline", Context.MODE_PRIVATE),
        onUnreadable,
    )

    private val recordsDir = File(root, "records").apply { mkdirs() }
    private val pairsFile = File(root, "pairs.json")
    private val activityFile = File(root, "activity.json")
    private val activityRawDir = File(root, "activity_raw").apply { mkdirs() }
    private val damagedDir = File(root, "damaged").apply { mkdirs() }
    private val cuffFile = File(root, "cuff_readings.json")
    private val medsFile = File(root, "medications.json")
    private val doseLogFile = File(root, "dose_log.json")
    private val sleepEditsFile = File(root, "sleep_edits.json")
    val rawLog = RawLog(File(root, "raw"))

    var bandAddress: String?
        get() = prefs.getString("band", null)
        set(v) = prefs.edit { putString("band", v) }

    var cuffAddress: String?
        get() = prefs.getString("cuff", null)
        set(v) = prefs.edit { putString("cuff", v) }

    var cuffMeasurementUuid: String?
        get() = prefs.getString("cuffUuid", null)
        set(v) = prefs.edit { putString("cuffUuid", v) }

    /** When on, the band is told to delete data after it is confirmed saved here. Off by default. */
    var clearAfterSync: Boolean
        get() = prefs.getBoolean("clearAfterSync", false)
        set(v) = prefs.edit { putBoolean("clearAfterSync", v) }

    /** Background sync every few hours. On by default. */
    var backgroundSync: Boolean
        get() = prefs.getBoolean("backgroundSync", true)
        set(v) = prefs.edit { putBoolean("backgroundSync", v) }

    /** Weekly automatic copy of all data to Downloads/Pulseline. On by default. */
    var autoBackup: Boolean
        get() = prefs.getBoolean("autoBackup", true)
        set(v) = prefs.edit { putBoolean("autoBackup", v) }

    /** "system", "light" or "dark" (see Appearance). */
    var appearance: String
        get() = prefs.getString("appearance", "system") ?: "system"
        set(v) = prefs.edit { putString("appearance", v) }

    var lastBackupSec: Long
        get() = prefs.getLong("lastBackup", 0L)
        set(v) = prefs.edit { putLong("lastBackup", v) }

    /** Bookkeeping so each reminder is sent once rather than every few hours. */
    var notifiedCalibrationDueAt: Long
        get() = prefs.getLong("notifiedCalDue", 0L)
        set(v) = prefs.edit { putLong("notifiedCalDue", v) }

    var notifiedLowBattery: Boolean
        get() = prefs.getBoolean("notifiedLowBattery", false)
        set(v) = prefs.edit { putBoolean("notifiedLowBattery", v) }

    var notifiedStaleSince: Long
        get() = prefs.getLong("notifiedStale", 0L)
        set(v) = prefs.edit { putLong("notifiedStale", v) }

    var askedNotifications: Boolean
        get() = prefs.getBoolean("askedNotifications", false)
        set(v) = prefs.edit { putBoolean("askedNotifications", v) }

    var lastSyncSec: Long
        get() = prefs.getLong("lastSync", 0L)
        set(v) = prefs.edit { putLong("lastSync", v) }

    /** New recordings the last sync brought in (-1 before the first sync that counted them). */
    var lastSyncNewRecordings: Int
        get() = prefs.getInt("lastSyncNew", -1)
        set(v) = prefs.edit { putInt("lastSyncNew", v) }

    /** The order of the Today screen's cards, by key. Empty means the default order. */
    var todayCardOrder: List<String>
        get() = (prefs.getString("todayOrder", "") ?: "").split(',').filter { it.isNotBlank() }
        set(v) = prefs.edit { putString("todayOrder", v.joinToString(",")) }

    // ---------- recordings ----------

    /**
     * Saves new recordings; returns how many were new. If the stored copy of a recording doesn't
     * match what the band sent, it is set aside with the damaged ones and replaced.
     */
    fun saveRecords(records: List<WaveformRecord>): Int {
        var added = 0
        for (r in records) {
            if (isSaved(r)) continue
            val f = File(recordsDir, "${r.id}.bin")
            if (f.exists()) saveDamaged(listOf(f.readBytes())) else added++
            writeAtomically(f, r.raw)
        }
        return added
    }

    /** True only when the file on the phone holds exactly the bytes the band sent. */
    fun isSaved(r: WaveformRecord): Boolean = holds(File(recordsDir, "${r.id}.bin"), r.raw)

    /** Recordings whose stored copy doesn't match what the band sent. [saveRecords] will replace those copies. */
    fun needingRepair(records: List<WaveformRecord>): List<WaveformRecord> =
        records.filter { File(recordsDir, "${it.id}.bin").exists() && !isSaved(it) }

    /** Ids of every stored recording, from the file names alone (no file is read). */
    fun recordIds(): Set<String> =
        recordsDir.list().orEmpty().filter { it.endsWith(".bin") }.map { it.removeSuffix(".bin") }.toSet()

    fun hasRecord(id: String): Boolean = File(recordsDir, "$id.bin").exists()

    /** One complete recording, or null if it is missing or incomplete. */
    fun loadRecord(id: String): WaveformRecord? =
        File(recordsDir, "$id.bin").takeIf { it.exists() }
            ?.let { f -> runCatching { WaveformRecord(f.readBytes()) }.getOrNull() }
            ?.takeIf { it.isComplete }

    /** Visits every complete recording in time order, one at a time, so they are never all in memory. */
    fun forEachRecord(action: (WaveformRecord) -> Unit) {
        recordIds().sortedBy { it.substringBefore('_').toLongOrNull() ?: 0L }.forEach { id -> loadRecord(id)?.let(action) }
    }

    // ---------- recording index ----------

    private val indexFile = File(root, "record_index.tsv")

    /** The saved analyses, or null if there are none or they need rebuilding. */
    fun loadIndex(): List<Pair<RecordInfo, PulseAnalysis>>? =
        indexFile.takeIf { it.exists() }?.let { runCatching { RecordIndex.decode(it.readText()) }.getOrNull() }

    fun saveIndex(entries: Collection<Pair<RecordInfo, PulseAnalysis>>) =
        writeAtomically(indexFile, RecordIndex.encode(entries).toByteArray())

    /**
     * Measurements restored from a light backup, for recordings whose waveforms weren't in it.
     * Unlike the index these can't be worked out again, so they are kept in their own file.
     */
    private val archiveFile = File(root, "record_archive.tsv")

    fun loadArchive(): List<Pair<RecordInfo, PulseAnalysis>> =
        archiveFile.takeIf { it.exists() }?.let { runCatching { RecordIndex.decode(it.readText(), allowOlder = true) }.getOrNull() } ?: emptyList()

    // ---------- backup and restore ----------

    /** The files a backup needs so it can be restored, apart from the recordings. */
    fun backupFiles(): List<File> =
        listOf(pairsFile, cuffFile, medsFile, doseLogFile, activityFile, indexFile, sleepEditsFile).filter { it.exists() }

    /** Recordings to back up: all of them, or only those paired with a cuff reading, which the model needs. */
    fun backupRecords(all: Boolean): Sequence<File> {
        val ids = recordIds()
        val wanted = if (all) ids else loadPairs().flatMap { it.recordIds }.filter { it in ids }.toSet()
        return wanted.asSequence().sorted().map { File(recordsDir, "$it.bin") }.filter { it.exists() }
    }

    /** True when there is nothing worth backing up. */
    fun isEmpty(): Boolean = recordIds().isEmpty() && !archiveFile.exists() &&
        listOf(pairsFile, cuffFile, medsFile, doseLogFile, activityFile, sleepEditsFile).none { it.exists() }

    /** A backup's contents, decoded in full before anything on the phone is touched. */
    class BackupContents(
        val pairs: List<SavedPair>,
        val cuffReadings: List<CuffLogEntry>,
        val medications: List<Medication>,
        val doses: List<DoseLog>,
        val activity: List<ActivityEntry>,
        val measurements: List<Pair<RecordInfo, PulseAnalysis>>,
        val sleepEdits: List<SleepEdit> = emptyList(),
    )

    /** How many of each were added by [restore]. */
    class Restored(
        val pairs: Int, val cuffReadings: Int, val medicationIds: List<String>, val doses: Int, val activity: Int, val measurements: Int,
        val sleepEdits: Int = 0,
    )

    fun readBackup(files: Map<String, ByteArray>): BackupContents {
        fun <T> list(f: File, parse: (JSONObject) -> T): List<T> {
            val arr = JSONArray(String(files[f.name] ?: return emptyList()))
            return (0 until arr.length()).map { parse(arr.getJSONObject(it)) }
        }
        return try {
            BackupContents(
                list(pairsFile, ::parsePair), list(cuffFile, ::parseCuff), list(medsFile, ::parseMedication),
                list(doseLogFile, ::parseDose), list(activityFile, ::parseActivity),
                files[indexFile.name]?.let { RecordIndex.decode(String(it), allowOlder = true) }.orEmpty(),
                list(sleepEditsFile, ::parseSleepEdit),
            )
        } catch (e: Exception) {
            throw IOException("this backup is damaged.", e)
        }
    }

    fun addMissingRecord(r: WaveformRecord): Boolean =
        r.isComplete && !hasRecord(r.id) && saveRecords(listOf(r)) == 1

    /**
     * Adds what the phone doesn't have yet. Nothing already here is changed. Restore the recordings
     * first, so only the ones without a waveform go into the archive.
     */
    @Synchronized
    fun restore(b: BackupContents): Restored {
        fun <T, K> missing(have: List<T>, from: List<T>, key: (T) -> K): List<T> {
            val seen = have.mapTo(HashSet(), key)
            return from.filter { seen.add(key(it)) }
        }
        val pairs = loadPairs()
        val newPairs = missing(pairs, b.pairs) { it.id }
        if (newPairs.isNotEmpty()) savePairs((pairs + newPairs).sortedBy { it.timeSec })

        val cuff = loadCuffReadings()
        val newCuff = missing(cuff, b.cuffReadings) { it.timeSec to it.raw.toHex("") }
        if (newCuff.isNotEmpty()) saveCuffReadings((cuff + newCuff).sortedBy { it.timeSec })

        val meds = loadMedications()
        val newMeds = missing(meds, b.medications) { it.id }
        if (newMeds.isNotEmpty()) saveMedications(meds + newMeds)

        val doses = loadDoseLog()
        val newDoses = missing(doses, b.doses) { it.medId to (it.scheduledAt ?: it.loggedAt) }
        if (newDoses.isNotEmpty()) saveDoseLog((doses + newDoses).sortedBy { it.loggedAt })

        val newActivity = mergeActivity(b.activity)

        val archive = loadArchive()
        val stored = recordIds()
        val newMeasurements = missing(archive, b.measurements) { it.first.id }.filter { it.first.id !in stored }
        if (newMeasurements.isNotEmpty()) writeAtomically(archiveFile, RecordIndex.encode(archive + newMeasurements).toByteArray())

        val edits = loadSleepEdits()
        val newEdits = missing(edits, b.sleepEdits) { it.date }
        if (newEdits.isNotEmpty()) saveSleepEdits(edits + newEdits)

        return Restored(newPairs.size, newCuff.size, newMeds.map { it.id }, newDoses.size, newActivity, newMeasurements.size, newEdits.size)
    }

    // ---------- crash reports ----------

    val crashDir = File(root, "crashes").apply { mkdirs() }

    fun crashFiles(): List<File> = (crashDir.listFiles() ?: emptyArray()).sortedBy { it.name }

    /**
     * Saves recordings that arrived with missing pieces, or bytes that arrived without the start
     * of their recording. Duplicates (same bytes) are stored once. Returns how many were new.
     */
    fun saveDamaged(chunks: List<ByteArray>): Int {
        var added = 0
        for (b in chunks) {
            if (b.isEmpty()) continue
            val name = "${WaveformRecord.readU32BE(b, 0)}_${b.size}_${Integer.toHexString(b.contentHashCode())}.bin"
            val f = File(damagedDir, name)
            if (!f.exists()) { writeAtomically(f, b); added++ }
        }
        return added
    }

    fun loadDamaged(): List<Pair<String, ByteArray>> =
        (damagedDir.listFiles { f -> f.name.endsWith(".bin") } ?: emptyArray())
            .sortedBy { it.name }
            .map { it.name.removeSuffix(".bin") to it.readBytes() }

    // ---------- cuff readings ----------

    /** Every reading the cuff sends is kept here, whether or not it becomes a pair. */
    data class CuffLogEntry(val timeSec: Long, val raw: ByteArray, val reading: CuffReading?, val pairId: String?) {
        // [reading] is decoded from [raw], so comparing the bytes covers it.
        override fun equals(other: Any?): Boolean =
            other is CuffLogEntry && timeSec == other.timeSec && raw.contentEquals(other.raw) && pairId == other.pairId

        override fun hashCode(): Int = 31 * (31 * timeSec.hashCode() + raw.contentHashCode()) + pairId.hashCode()
    }

    @Synchronized
    fun appendCuffReading(e: CuffLogEntry) = saveCuffReadings(loadCuffReadings() + e)

    /** Notes which pair a reading became part of, once that pair has been saved. */
    @Synchronized
    fun linkCuffReading(timeSec: Long, pairId: String) =
        saveCuffReadings(loadCuffReadings().map { if (it.timeSec == timeSec && it.pairId == null) it.copy(pairId = pairId) else it })

    private fun saveCuffReadings(entries: List<CuffLogEntry>) {
        val arr = JSONArray()
        for (e in entries) arr.put(
            JSONObject().put("time", e.timeSec).put("raw", e.raw.toHex(""))
                .put("pair", e.pairId ?: "")
        )
        writeAtomically(cuffFile, arr.toString().toByteArray())
    }

    @Synchronized
    fun loadCuffReadings(): List<CuffLogEntry> = loadList(cuffFile, "cuff readings", ::parseCuff)

    private fun parseCuff(o: JSONObject): CuffLogEntry {
        val raw = hex(o.getString("raw"))
        return CuffLogEntry(o.getLong("time"), raw, CuffReading.parse(raw), o.getString("pair").ifEmpty { null })
    }

    // ---------- pairs ----------

    @Synchronized
    fun loadPairs(): List<SavedPair> = loadList(pairsFile, "paired readings", ::parsePair)

    private fun parsePair(o: JSONObject): SavedPair {
        val ids = o.getJSONArray("records")
        return SavedPair(
            id = o.getString("id"),
            timeSec = o.getLong("time"),
            reading = CuffReading(
                systolic = o.getInt("sys"), diastolic = o.getInt("dia"),
                mean = o.getInt("mean"), pulse = o.getInt("pulse"), flags = o.optInt("flags", 0),
            ),
            recordIds = (0 until ids.length()).map { ids.getString(it) },
        )
    }

    @Synchronized
    fun addPair(pair: SavedPair) = savePairs(loadPairs() + pair)

    @Synchronized
    fun deletePair(id: String) = savePairs(loadPairs().filter { it.id != id })

    private fun savePairs(pairs: List<SavedPair>) {
        val arr = JSONArray()
        for (p in pairs) arr.put(
            JSONObject()
                .put("id", p.id).put("time", p.timeSec)
                .put("sys", p.reading.systolic).put("dia", p.reading.diastolic)
                .put("mean", p.reading.mean).put("pulse", p.reading.pulse).put("flags", p.reading.flags)
                .put("records", JSONArray(p.recordIds))
        )
        writeAtomically(pairsFile, arr.toString().toByteArray())
    }

    // ---------- band firmware ----------

    /** Every firmware version the band has reported, oldest first, with when it was first seen. */
    var firmwareHistory: List<Pair<Long, String>>
        get() = (prefs.getString("fwHistory", "") ?: "").lines().mapNotNull { l ->
            val i = l.indexOf('|'); if (i <= 0) null else l.substring(0, i).toLongOrNull()?.let { it to l.substring(i + 1) }
        }
        set(v) = prefs.edit { putString("fwHistory", v.joinToString("\n") { "${it.first}|${it.second}" }) }

    var firmwareCheckedSec: Long
        get() = prefs.getLong("fwChecked", 0L)
        set(v) = prefs.edit { putLong("fwChecked", v) }

    /** A firmware version other than the tested one that the user has said reads correctly. */
    var firmwareApproved: String?
        get() = prefs.getString("fwApproved", null)
        set(v) = prefs.edit { putString("fwApproved", v) }

    // ---------- medications ----------

    /** Medications whose reminder alarms are currently set, so removed ones can be cancelled. */
    var scheduledMedIds: Set<String>
        get() = prefs.getStringSet("scheduledMeds", emptySet())?.toSet() ?: emptySet()
        set(v) = prefs.edit { putStringSet("scheduledMeds", v) }

    /** The due time (epoch seconds) of the last dose each medication's alarm went off for, or 0. */
    fun medRemindedAt(id: String): Long = prefs.getLong("medFired_$id", 0L)
    fun setMedRemindedAt(id: String, sec: Long) = prefs.edit { putLong("medFired_$id", sec) }

    /** A snoozed reminder as (dose due, time to remind again), in epoch seconds, so a restart doesn't lose it. */
    fun medSnooze(id: String): Pair<Long, Long>? = prefs.getString("medSnooze_$id", null)?.split('|')
        ?.let { p -> p.getOrNull(0)?.toLongOrNull()?.let { due -> p.getOrNull(1)?.toLongOrNull()?.let { due to it } } }
    fun setMedSnooze(id: String, due: Long, at: Long) = prefs.edit { putString("medSnooze_$id", "$due|$at") }
    fun clearMedSnooze(id: String) = prefs.edit { remove("medSnooze_$id") }

    @Synchronized
    fun loadMedications(): List<Medication> = loadList(medsFile, "medications and reminders", ::parseMedication)

    private fun parseMedication(o: JSONObject): Medication {
        val times = o.getJSONArray("times")
        val days = o.getJSONArray("weekdays")
        return Medication(
            id = o.getString("id"),
            name = o.getString("name"),
            type = o.optString("type", ""),
            dose = o.optString("dose", ""),
            frequency = runCatching { Frequency.valueOf(o.getString("frequency")) }.getOrDefault(Frequency.DAILY),
            times = (0 until times.length()).map { times.getInt(it) },
            weekdays = (0 until days.length()).map { days.getInt(it) }.toSet(),
            intervalDays = o.optInt("intervalDays", 2),
            monthDay = o.optInt("monthDay", 1),
            startDate = LocalDate.parse(o.getString("startDate")),
            remind = o.optBoolean("remind", true),
            notes = o.optString("notes", ""),
        )
    }

    @Synchronized
    fun saveMedications(meds: List<Medication>) {
        val arr = JSONArray()
        for (m in meds) arr.put(
            JSONObject()
                .put("id", m.id).put("name", m.name).put("type", m.type).put("dose", m.dose)
                .put("frequency", m.frequency.name)
                .put("times", JSONArray(m.times)).put("weekdays", JSONArray(m.weekdays.sorted()))
                .put("intervalDays", m.intervalDays).put("monthDay", m.monthDay)
                .put("startDate", m.startDate.toString()).put("remind", m.remind).put("notes", m.notes)
        )
        writeAtomically(medsFile, arr.toString().toByteArray())
    }

    @Synchronized
    fun loadDoseLog(): List<DoseLog> = loadList(doseLogFile, "dose history", ::parseDose)

    private fun parseDose(o: JSONObject): DoseLog {
        return DoseLog(
            medId = o.getString("med"),
            medName = o.optString("name", ""),
            dose = o.optString("dose", ""),
            scheduledAt = o.optString("due", "").takeIf { it.isNotEmpty() }?.let { LocalDateTime.parse(it) },
            loggedAt = LocalDateTime.parse(o.getString("at")),
            status = runCatching { DoseStatus.valueOf(o.getString("status")) }.getOrDefault(DoseStatus.TAKEN),
        )
    }

    @Synchronized
    fun saveDoseLog(log: List<DoseLog>) {
        val arr = JSONArray()
        for (d in log) arr.put(
            JSONObject()
                .put("med", d.medId).put("name", d.medName).put("dose", d.dose)
                .put("due", d.scheduledAt?.toString() ?: "")
                .put("at", d.loggedAt.toString()).put("status", d.status.name)
        )
        writeAtomically(doseLogFile, arr.toString().toByteArray())
    }

    // ---------- sleep corrections ----------

    @Synchronized
    fun loadSleepEdits(): List<SleepEdit> = loadList(sleepEditsFile, "sleep corrections", ::parseSleepEdit)

    private fun parseSleepEdit(o: JSONObject) =
        SleepEdit(LocalDate.parse(o.getString("night")), o.getLong("start"), o.getLong("end"))

    @Synchronized
    fun saveSleepEdits(edits: List<SleepEdit>) {
        val arr = JSONArray()
        for (e in edits.sortedBy { it.date }) arr.put(JSONObject().put("night", e.date.toString()).put("start", e.startSec).put("end", e.endSec))
        writeAtomically(sleepEditsFile, arr.toString().toByteArray())
    }

    /** Saves [edit], replacing any earlier correction of the same night. */
    @Synchronized
    fun setSleepEdit(edit: SleepEdit) = saveSleepEdits(loadSleepEdits().filter { it.date != edit.date } + edit)

    /** Goes back to the band's times for the night ending on [date]. */
    @Synchronized
    fun clearSleepEdit(date: LocalDate) = saveSleepEdits(loadSleepEdits().filter { it.date != date })

    // ---------- activity ----------

    /** Keeps the activity packets exactly as received, one file per download. Returns true once on disk. */
    fun saveActivityPackets(packets: List<ByteArray>): Boolean {
        if (packets.isEmpty()) return true
        val f = File(activityRawDir, "${System.currentTimeMillis()}.txt")
        val bytes = packets.joinToString("\n") { it.toHex("") }.toByteArray()
        writeAtomically(f, bytes)
        return holds(f, bytes)
    }

    fun activityPacketFiles(): List<File> =
        (activityRawDir.listFiles() ?: emptyArray()).filter { it.name.endsWith(".txt") }.sortedBy { it.name }

    @Synchronized
    fun loadActivity(): List<ActivityEntry> = loadList(activityFile, "activity and sleep", ::parseActivity)

    private fun parseActivity(o: JSONObject) = ActivityEntry(o.getInt("t"), o.getLong("s"), hex(o.getString("p")))

    /** Merges with what is stored, dropping duplicates. Returns how many were new. */
    @Synchronized
    fun mergeActivity(new: List<ActivityEntry>): Int {
        val existing = loadActivity()
        val keys = existing.map { it.key }.toHashSet()
        val added = new.filter { keys.add(it.key) }
        if (added.isEmpty()) return 0
        val all = (existing + added).sortedBy { it.timeSec }
        val arr = JSONArray()
        for (e in all) arr.put(JSONObject().put("t", e.type).put("s", e.timeSec).put("p", e.payload.toHex("")))
        writeAtomically(activityFile, arr.toString().toByteArray())
        return added.size
    }

    /** Bytes used by everything Pulseline has stored. */
    fun storageBytes(): Long = root.walkTopDown().filter { it.isFile }.sumOf { it.length() }

    @Synchronized
    fun deleteAll() {
        rawLog.deleteAll()
        unreadableFiles().forEach { it.delete() }
        recordsDir.listFiles()?.forEach { it.delete() }
        damagedDir.listFiles()?.forEach { it.delete() }
        activityRawDir.listFiles()?.forEach { it.delete() }
        pairsFile.delete()
        activityFile.delete()
        cuffFile.delete()
        medsFile.delete()
        doseLogFile.delete()
        sleepEditsFile.delete()
        indexFile.delete()
        archiveFile.delete()
        crashFiles().forEach { it.delete() }
        prefs.edit { remove("lastSync") }
    }

    // ---------- reading and writing files ----------

    /** Copies kept of files that couldn't be read, or that had entries that couldn't be read. */
    fun unreadableFiles(): List<File> =
        (root.listFiles { f -> UNREADABLE in f.name } ?: emptyArray()).sortedBy { it.name }

    /**
     * Reads a JSON list. If the file can't be read it is moved aside, and if only some entries
     * can't be, the rest are returned and a copy is kept. Either way the next save loses nothing.
     */
    private fun <T> loadList(f: File, what: String, parse: (JSONObject) -> T): List<T> {
        if (!f.exists()) return emptyList()
        val arr = try {
            JSONArray(f.readText())
        } catch (_: Exception) {
            setAside(f, what, move = true)
            return emptyList()
        }
        val out = ArrayList<T>(arr.length())
        var bad = 0
        for (i in 0 until arr.length()) {
            try { out += parse(arr.getJSONObject(i)) } catch (_: Exception) { bad++ }
        }
        if (bad > 0) setAside(f, what, move = false)
        return out
    }

    /** Named by content, so reading the same bad file again doesn't pile up copies or alerts. */
    private fun setAside(f: File, what: String, move: Boolean) {
        val tag = try { Integer.toHexString(f.readBytes().contentHashCode()) } catch (_: IOException) { "${System.currentTimeMillis()}" }
        val copy = File(root, f.name + UNREADABLE + tag)
        val isNew = !copy.exists()
        if (move) Files.move(f.toPath(), copy.toPath(), StandardCopyOption.REPLACE_EXISTING)
        else if (isNew) writeAtomically(copy, f.readBytes())
        if (isNew) onUnreadable(what)
    }

    private fun holds(f: File, bytes: ByteArray): Boolean =
        f.length() == bytes.size.toLong() && try { f.readBytes().contentEquals(bytes) } catch (_: IOException) { false }

    /**
     * Replaces [f] in one step, and returns only once the bytes are on the storage chip rather than
     * in memory, because the band may be told to delete its copy straight afterwards.
     */
    private fun writeAtomically(f: File, bytes: ByteArray) {
        val tmp = File(f.parentFile, f.name + ".tmp")
        try {
            FileOutputStream(tmp).use { it.write(bytes); it.fd.sync() }
            Files.move(tmp.toPath(), f.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } catch (e: IOException) {
            tmp.delete()
            throw e
        }
        // Makes the rename itself survive a power cut. Not every system allows it.
        try { FileChannel.open(f.parentFile!!.toPath(), StandardOpenOption.READ).use { it.force(true) } } catch (_: IOException) {}
    }

    private fun hex(s: String) = ByteArray(s.length / 2) { s.substring(2 * it, 2 * it + 2).toInt(16).toByte() }

    private companion object {
        const val UNREADABLE = ".unreadable-"
    }
}
