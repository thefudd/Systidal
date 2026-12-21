package com.pulseline.data

import com.pulseline.core.toHex
import java.io.File
import java.io.FileWriter
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Append-only record of every byte exchanged with the band and cuff: notifications, reads,
 * writes and connection events. Lines are written as they happen, before any decoding, so
 * nothing read from a device is lost even if decoding fails or the app is closed mid-transfer.
 * One CSV file per day; files are never rewritten. Days older than [keepDays] are deleted: the
 * decoded data is kept for good, and this capture is only needed for checking recent transfers.
 */
class RawLog(private val dir: File, private val keepDays: Int = KEEP_DAYS) {
    companion object {
        const val KEEP_DAYS = 14
    }

    private val executor = Executors.newSingleThreadExecutor { r -> Thread(r, "pulseline-rawlog").apply { isDaemon = true } }
    private val dayFmt = DateTimeFormatter.ofPattern("yyyy-MM-dd").withZone(ZoneId.systemDefault())
    private val stampFmt = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS").withZone(ZoneId.systemDefault())

    init {
        dir.mkdirs()
        executor.execute { prune() }
    }

    /** Deletes daily files older than [keepDays] days before [today]. Returns how many were deleted. */
    fun prune(today: java.time.LocalDate = java.time.LocalDate.now()): Int {
        val cutoff = today.minusDays(keepDays.toLong())
        var n = 0
        for (f in files()) {
            val day = runCatching { java.time.LocalDate.parse(f.name.removePrefix("raw-").removeSuffix(".csv")) }.getOrNull() ?: continue
            if (day.isBefore(cutoff) && f.delete()) n++
        }
        return n
    }

    /** [event] is e.g. notify, read, write, subscribe, connected, disconnected, note. */
    fun record(device: String, event: String, uuid: UUID?, value: ByteArray?, text: String? = null) {
        val now = System.currentTimeMillis()
        val bytes = value?.copyOf()
        executor.execute {
            try {
                val instant = Instant.ofEpochMilli(now)
                val f = File(dir, "raw-${dayFmt.format(instant)}.csv")
                val isNew = !f.exists()
                if (isNew) prune()
                FileWriter(f, true).use { w ->
                    if (isNew) w.write("time_ms,time_local,device,event,uuid,hex,text\n")
                    w.write(
                        "$now,${stampFmt.format(instant)},$device,$event,${uuid ?: ""}," +
                            "${bytes?.toHex("") ?: ""},${text?.let { csv(it) } ?: ""}\n"
                    )
                }
            } catch (_: Exception) {
                // Storage full or similar: nothing sensible to do from a background thread.
            }
        }
    }

    fun note(text: String) = record("app", "note", null, null, text)

    /** Waits until everything queued so far is on disk. */
    fun flush() {
        val done = java.util.concurrent.CountDownLatch(1)
        executor.execute { done.countDown() }
        done.await(10, TimeUnit.SECONDS)
    }

    fun files(): List<File> = (dir.listFiles { f -> f.name.startsWith("raw-") } ?: emptyArray()).sortedBy { it.name }

    fun deleteAll() {
        flush()
        files().forEach { it.delete() }
    }

    private fun csv(s: String): String = "\"" + s.replace("\"", "\"\"").replace("\n", " ") + "\""
}
