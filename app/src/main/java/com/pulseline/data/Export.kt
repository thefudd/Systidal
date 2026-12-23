package com.pulseline.data

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import com.pulseline.core.ActivityEntry
import com.pulseline.core.ModelReport
import com.pulseline.core.PulseFeatures
import com.pulseline.core.toHex
import java.io.File
import java.io.OutputStreamWriter
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Builds a zip of CSV files and opens the system share sheet. */
object Export {
    private val stamp = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(ZoneId.systemDefault())
    private fun t(sec: Long) = stamp.format(Instant.ofEpochSecond(sec))
    private fun n(v: Double?, digits: Int = 3) = v?.let { "%.${digits}f".format(java.util.Locale.US, it) } ?: ""

    private fun exportsDir(context: Context) = File(context.cacheDir, "exports")

    /** Deletes the copy left over from the last download or share. */
    fun clearTemporary(context: Context) { exportsDir(context).listFiles()?.forEach { it.delete() } }

    fun build(
        context: Context,
        store: Store,
        recordings: List<RecordingItem>,
        pairs: List<PairItem>,
        activity: List<ActivityEntry>,
        model: ModelReport?,
        sleep: List<com.pulseline.core.SleepNight> = emptyList(),
        nights: List<com.pulseline.core.NightVitals> = emptyList(),
        /** False for the light weekly backup, which leaves out waveforms.csv and raw_capture/. */
        full: Boolean = true,
    ): File {
        clearTemporary(context)
        val dir = exportsDir(context).apply { mkdirs() }
        val name = "pulseline-" + DateTimeFormatter.ofPattern("yyyy-MM-dd-HHmm")
            .withZone(ZoneId.systemDefault()).format(Instant.now()) + ".zip"
        val file = File(dir, name)
        ZipOutputStream(file.outputStream().buffered()).use { zip ->
            fun entry(name: String, write: (OutputStreamWriter) -> Unit) {
                zip.putNextEntry(ZipEntry(name))
                val w = OutputStreamWriter(zip, Charsets.UTF_8)
                write(w)
                w.flush()
                zip.closeEntry()
            }
            val featureHeader = PulseFeatures.NAMES.joinToString(",")

            entry("recordings.csv") { w ->
                w.write("record_id,end_time_local,end_time_unix,kind,quality,heart_rate_bpm,hrv_rmssd_ms,beat_variation,motion_fraction,$featureHeader,experimental_sys,experimental_dia\n")
                for (r in recordings.sortedBy { it.record.endTimeSec }) {
                    val a = r.analysis
                    val f = a.features?.values?.joinToString(",") { n(it) } ?: PulseFeatures.NAMES.joinToString(",") { "" }
                    w.write(listOf(
                        r.record.id, t(r.record.endTimeSec), r.record.endTimeSec,
                        if (r.record.isOnDemand) "on-demand" else "scheduled", a.quality.name.lowercase(),
                        n(a.heartRate, 1), n(a.rmssdMs, 1), n(a.beatVariation), n(a.motionFraction), f,
                        r.estimate?.first ?: "", r.estimate?.second ?: "",
                    ).joinToString(",") + "\n")
                }
            }
            entry("paired_readings.csv") { w ->
                w.write("time_local,time_unix,systolic,diastolic,mean,cuff_pulse,band_heart_rate,band_quality,used_in_model,record_ids,$featureHeader\n")
                for (p in pairs.sortedBy { it.pair.timeSec }) {
                    val a = p.best?.analysis
                    val f = a?.features?.values?.joinToString(",") { n(it) } ?: PulseFeatures.NAMES.joinToString(",") { "" }
                    w.write(listOf(
                        t(p.pair.timeSec), p.pair.timeSec, p.pair.reading.systolic, p.pair.reading.diastolic,
                        p.pair.reading.mean, p.pair.reading.pulse, n(a?.heartRate, 1),
                        a?.quality?.name?.lowercase() ?: "missing", p.usable, p.pair.recordIds.joinToString(" "), f,
                    ).joinToString(",") + "\n")
                }
            }
            entry("activity_10min.csv") { w ->
                w.write("time_local,time_unix,steps,not_worn_s,asleep_s,moving_s,still_s\n")
                for ((time, group) in activity.groupBy { it.timeSec }.toSortedMap()) {
                    val steps = group.firstNotNullOfOrNull { it.steps }
                    val s = group.firstNotNullOfOrNull { it.summary }
                    if (steps == null && s == null) continue
                    w.write("${t(time)},$time,${steps ?: ""},${s?.notWornSec ?: ""},${s?.asleepSec ?: ""},${s?.movingSec ?: ""},${s?.stillSec ?: ""}\n")
                }
            }
            entry("activity_raw.csv") { w ->
                w.write("type,time_local,time_unix,values_le16\n")
                for (e in activity) w.write("0x%02x,%s,%d,%s\n".format(e.type, t(e.timeSec), e.timeSec, e.words().joinToString(" ")))
            }
            if (full) entry("waveforms.csv") { w ->
                w.write("record_id,sample_index,time_offset_s,raw_value\n")
                // One recording at a time, so a long history never has to fit in memory.
                store.forEachRecord { r ->
                    val s = r.samples()
                    for (i in s.indices) w.write("${r.id},$i,${n(i / 100.0, 2)},${s[i].toLong()}\n")
                }
            }
            entry("cuff_readings.csv") { w ->
                w.write("time_local,time_unix,systolic,diastolic,mean,pulse,flags,raw_hex,paired_with\n")
                for (c in store.loadCuffReadings()) {
                    val r = c.reading
                    w.write(listOf(
                        t(c.timeSec), c.timeSec, r?.systolic ?: "", r?.diastolic ?: "", r?.mean ?: "",
                        r?.pulse ?: "", r?.flags ?: "", c.raw.toHex(""), c.pairId ?: "",
                    ).joinToString(",") + "\n")
                }
            }
            entry("damaged_recordings.csv") { w ->
                w.write("name,bytes,raw_hex\n")
                for ((name, bytes) in store.loadDamaged()) w.write("$name,${bytes.size},${bytes.toHex("")}\n")
            }
            entry("sleep_and_overnight.csv") { w ->
                w.write("night_ending,sleep_start_local,sleep_end_local,asleep_min,awake_min,resting_heart_rate_bpm,hrv_rmssd_ms,clean_recordings_asleep,times_edited,band_start_local,band_end_local\n")
                for (s in sleep) {
                    val v = nights.firstOrNull { it.date == s.date }
                    w.write("${s.date},${t(s.startSec)},${t(s.endSec)},${s.asleepSec / 60},${s.awakeSec / 60},${n(v?.restingHeartRate, 1)},${n(v?.hrvMs, 1)},${v?.recordingsUsed ?: ""},${if (s.edited) "yes" else "no"},${s.bandStartSec?.let { t(it) } ?: ""},${s.bandEndSec?.let { t(it) } ?: ""}\n")
                }
            }
            entry("medications.csv") { w ->
                fun q(v: String) = "\"" + v.replace("\"", "\"\"") + "\""
                w.write("name,type,dose,frequency,schedule,times,weekdays,every_n_days,day_of_month,start_date,reminders,notes\n")
                for (m in store.loadMedications()) {
                    val times = m.times.sorted().joinToString(" ") { "%02d:%02d".format(it / 60, it % 60) }
                    val sched = com.pulseline.core.Schedule.describe(m) { "%02d:%02d".format(it / 60, it % 60) }
                    w.write(listOf(q(m.name), q(m.type), q(m.dose), m.frequency.name.lowercase(), q(sched), times,
                        m.weekdays.sorted().joinToString(" "), m.intervalDays, m.monthDay, m.startDate, m.remind, q(m.notes)).joinToString(",") + "\n")
                }
            }
            entry("medication_log.csv") { w ->
                fun q(v: String) = "\"" + v.replace("\"", "\"\"") + "\""
                w.write("logged_at,status,medication,dose,due_at\n")
                for (d in store.loadDoseLog()) {
                    w.write(listOf(d.loggedAt.withNano(0), d.status.name.lowercase(), q(d.medName), q(d.dose), d.scheduledAt ?: "as needed").joinToString(",") + "\n")
                }
            }
            entry("model.txt") { w -> w.write(modelText(model)) }
            entry("README.txt") { w -> w.write(README) }
            // Exact copies of what was received, before any decoding.
            for (f in store.activityPacketFiles()) {
                zip.putNextEntry(ZipEntry("activity_packets/${f.name}"))
                f.inputStream().use { it.copyTo(zip) }
                zip.closeEntry()
            }
            for (f in store.unreadableFiles()) {
                zip.putNextEntry(ZipEntry("unreadable/${f.name}"))
                f.inputStream().use { it.copyTo(zip) }
                zip.closeEntry()
            }
            if (full) for (f in store.rawLog.files()) {
                zip.putNextEntry(ZipEntry("raw_capture/${f.name}"))
                f.inputStream().use { it.copyTo(zip) }
                zip.closeEntry()
            }
            for (f in store.crashFiles()) {
                zip.putNextEntry(ZipEntry("crashes/${f.name}"))
                f.inputStream().use { it.copyTo(zip) }
                zip.closeEntry()
            }
            Restore.write(zip, store, full)
            if (!full) entry("LIGHT_BACKUP.txt") { w ->
                w.write("This is a light backup: it has every reading, recording measurement, activity, sleep and medication\n" +
                    "record, but not the Bluetooth capture, and waveforms only for recordings paired with a cuff reading.\n")
            }
        }
        return file
    }

    private const val README = """Pulseline export

recordings.csv          one row per complete 30-second recording, with measurements
waveforms.csv           the raw samples of every complete recording (100 per second)
damaged_recordings.csv  recordings that arrived incomplete, as raw bytes
paired_readings.csv     cuff readings matched with a band recording
cuff_readings.csv       every message the cuff sent, including errors and unpaired ones
activity_10min.csv      decoded 10-minute summaries: steps, and seconds not worn, asleep, moving, still
sleep_and_overnight.csv each night's sleep, resting heart rate and HRV, and whether you corrected its times
activity_raw.csv        every decoded activity entry
activity_packets/       activity data exactly as received, one file per download
raw_capture/            every byte exchanged with the band and cuff in the last 14 days, with
                        timestamps: notifications, reads, writes, subscriptions and connection
                        events, plus the app's own log lines (device "app")
crashes/                details of any app crashes (only if there were some)
medications.csv         your medications and their reminder schedules
medication_log.csv      every dose marked taken or skipped (due_at is when it was scheduled)
model.txt               the blood pressure model test
restore/                Pulseline's own files, used by Devices > Your data > Restore from a backup
unreadable/             only if a stored file couldn't be read: the original, unchanged

Times are in the phone's time zone; time_unix is seconds since 1970 UTC.
"""

    fun modelText(m: ModelReport?): String {
        if (m == null) return "No model yet."
        val sb = StringBuilder()
        sb.append("Experimental blood pressure model. Not for medical use.\n")
        sb.append("Paired readings used: ${m.pairsUsed}, over ${m.daysUsed} days. Tested leave-one-day-out.\n")
        if (m.tested) sb.append("Share of no-skill shuffles that did as well: ${n(m.chanceOfFluke * 100, 1)}% (must be 5% or less)\n")
        else sb.append("Not tested yet: needs ${com.pulseline.core.BpModel.MIN_PAIRS} readings over ${com.pulseline.core.BpModel.MIN_DAYS} days.\n")
        for (r in listOf(m.systolic, m.diastolic)) {
            sb.append("${r.name}: model error ${n(r.modelError, 1)} mmHg, average-guess error ${n(r.baselineError, 1)} mmHg, ")
            sb.append(if (r.passes) "passes\n" else "does not pass\n")
        }
        sb.append(if (m.usable) "Estimates are shown.\n" else "Estimates are hidden.\n")
        return sb.toString()
    }

    /**
     * Copies the export into the phone's Downloads/Pulseline folder, where it shows up in the
     * Files app. No storage permission is needed on Android 10 and later.
     * Returns a short description of where it went.
     */
    fun saveToDownloads(context: Context, file: File, displayName: String = file.name): String {
        val values = android.content.ContentValues().apply {
            put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, displayName)
            put(android.provider.MediaStore.MediaColumns.MIME_TYPE, "application/zip")
            put(android.provider.MediaStore.MediaColumns.RELATIVE_PATH, "Download/Pulseline")
            put(android.provider.MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val resolver = context.contentResolver
        val uri = resolver.insert(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: throw java.io.IOException("Couldn't create the file in Downloads")
        try {
            val out = resolver.openOutputStream(uri) ?: throw java.io.IOException("Couldn't write to Downloads")
            out.use { o -> file.inputStream().use { it.copyTo(o) } }
            val done = android.content.ContentValues().apply { put(android.provider.MediaStore.MediaColumns.IS_PENDING, 0) }
            resolver.update(uri, done, null, null)
        } catch (e: Exception) {
            resolver.delete(uri, null, null)
            throw e
        }
        return "Downloads/Pulseline/$displayName"
    }

    fun share(context: Context, file: File) {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "application/zip"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, file.name)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(send, "Export Pulseline data").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}
