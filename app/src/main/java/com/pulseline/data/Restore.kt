package com.pulseline.data

import com.pulseline.core.WaveformRecord
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipException
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * The part of a backup zip that Pulseline can read back: its own files, in the restore/ folder.
 * The CSV files beside it are for people and other programs.
 */
object Restore {
    private const val DIR = "restore/"
    private const val RECORDS = DIR + "records/"
    /** Written last, so a backup that was cut short is recognised. Holds [VERSION]. */
    private const val MARKER = DIR + "complete.txt"
    private const val VERSION = 1
    private const val MAX_FILE = 200L * 1024 * 1024
    private const val MAX_RECORD = 64L * 1024

    /** Adds the restore/ folder to [zip]. A light backup holds only the recordings paired with cuff readings. */
    fun write(zip: ZipOutputStream, store: Store, full: Boolean) {
        fun add(name: String, bytes: ByteArray) {
            zip.putNextEntry(ZipEntry(name))
            zip.write(bytes)
            zip.closeEntry()
        }
        for (f in store.backupFiles()) add(DIR + f.name, f.readBytes())
        for (f in store.backupRecords(full)) add(RECORDS + f.name, f.readBytes())
        add(MARKER, "$VERSION".toByteArray())
    }

    /**
     * Reads the whole zip and returns the files in restore/ by name, leaving out the recordings.
     * Throws an [IOException] with a message for the user if it can't be restored.
     */
    fun read(open: () -> InputStream): Map<String, ByteArray> {
        val files = HashMap<String, ByteArray>()
        var version: Int? = null
        var isExport = false
        eachEntry(open) { name, zip ->
            when {
                name == "recordings.csv" -> isExport = true
                name == MARKER -> version = String(readUpTo(zip, 16)).trim().toIntOrNull()
                name.startsWith(DIR) && !name.startsWith(RECORDS) -> files[name.removePrefix(DIR)] = readUpTo(zip, MAX_FILE)
            }
        }
        val v = version
        return when {
            v != null && v > VERSION -> throw IOException("this backup is from a newer version of Pulseline. Update the app first.")
            v != null -> files
            files.isNotEmpty() -> throw IOException("this backup is incomplete.")
            isExport -> throw IOException("this backup was made before version 1.18, so it can't be restored.")
            else -> throw IOException("this isn't a Pulseline backup.")
        }
    }

    /** Adds the zip's recordings that aren't on the phone yet. Returns how many were added. */
    fun copyRecords(open: () -> InputStream, store: Store, onProgress: (Int) -> Unit = {}): Int {
        var seen = 0
        var added = 0
        eachEntry(open) { name, zip ->
            if (name.startsWith(RECORDS)) {
                val bytes = readUpTo(zip, MAX_RECORD)
                // Named from its contents, never from the zip's file name.
                if (bytes.size >= WaveformRecord.MIN_VALID_BYTES && store.addMissingRecord(WaveformRecord(bytes))) added++
                onProgress(++seen)
            }
        }
        return added
    }

    private fun eachEntry(open: () -> InputStream, action: (String, ZipInputStream) -> Unit) {
        try {
            ZipInputStream(open().buffered()).use { zip ->
                while (true) {
                    val e = zip.nextEntry ?: break
                    if (!e.isDirectory) action(e.name, zip)
                    zip.closeEntry()
                }
            }
        } catch (_: EOFException) {
            throw IOException("this backup is incomplete.")
        } catch (_: ZipException) {
            throw IOException("this backup is damaged.")
        }
    }

    private fun readUpTo(input: InputStream, limit: Long): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(16 * 1024)
        while (true) {
            val n = input.read(buffer)
            if (n < 0) return out.toByteArray()
            if (out.size() + n > limit) throw IOException("this backup has a file that is too large.")
            out.write(buffer, 0, n)
        }
    }
}
