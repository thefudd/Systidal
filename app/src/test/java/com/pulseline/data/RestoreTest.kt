package com.pulseline.data

import android.content.SharedPreferences
import com.pulseline.TestData
import com.pulseline.core.CuffReading
import com.pulseline.core.DoseLog
import com.pulseline.core.DoseStatus
import com.pulseline.core.Dsp
import com.pulseline.core.Medication
import com.pulseline.core.RecordInfo
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.lang.reflect.Proxy
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class RestoreTest {
    @get:Rule val tmp = TemporaryFolder()

    private val prefs = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(SharedPreferences::class.java)) { _, m, _ ->
        error("Unexpected preference use: ${m.name}")
    } as SharedPreferences

    private fun newStore(name: String) = Store(tmp.newFolder(name), prefs)

    private val recs = TestData.recordings().take(4)
    private val cuff = byteArrayOf(80, 120, 93, 60, 0)
    private val due = LocalDateTime.of(2026, 12, 20, 8, 0)
    private val med = Medication("m1", "Example medicine", dose = "1 tablet", startDate = LocalDate.of(2026, 12, 1))

    /** A phone with four recordings, the first of them paired with a cuff reading. */
    private fun oldPhone() = newStore("old").apply {
        saveRecords(recs)
        saveIndex(recs.map { RecordInfo.of(it) to Dsp.analyze(it.samples()) })
        addPair(SavedPair("p1", 100, CuffReading.parse(cuff)!!, listOf(recs[0].id)))
        appendCuffReading(Store.CuffLogEntry(100, cuff, CuffReading.parse(cuff), "p1"))
        saveMedications(listOf(med))
        saveDoseLog(listOf(DoseLog("m1", "Example medicine", "1 tablet", due, due.plusMinutes(5), DoseStatus.TAKEN)))
        mergeActivity(TestData.activity())
    }

    private fun backup(store: Store, full: Boolean): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { Restore.write(it, store, full) }
        return out.toByteArray()
    }

    private fun restore(zip: ByteArray, into: Store): Pair<Int, Store.Restored> {
        val contents = into.readBackup(Restore.read { zip.inputStream() })
        return Restore.copyRecords({ zip.inputStream() }, into) to into.restore(contents)
    }

    private fun assertSameLists(a: Store, b: Store) {
        assertEquals(a.loadPairs(), b.loadPairs())
        assertEquals(a.loadCuffReadings(), b.loadCuffReadings())
        assertEquals(a.loadMedications(), b.loadMedications())
        assertEquals(a.loadDoseLog(), b.loadDoseLog())
        assertEquals(a.loadActivity().toSet(), b.loadActivity().toSet())
        assertTrue(b.loadActivity().isNotEmpty())
    }

    @Test fun `a full backup brings everything back`() {
        val old = oldPhone(); val new = newStore("new")
        val (added, result) = restore(backup(old, full = true), new)
        assertEquals(4, added)
        assertEquals(listOf("m1"), result.medicationIds)
        assertSameLists(old, new)
        for (r in recs) assertArrayEquals(r.raw, new.loadRecord(r.id)!!.raw)
        assertTrue(new.loadArchive().isEmpty())
    }

    @Test fun `a light backup keeps paired recordings whole and the others' measurements`() {
        val old = oldPhone(); val new = newStore("new")
        val (added, _) = restore(backup(old, full = false), new)
        assertEquals(1, added)
        assertEquals(setOf(recs[0].id), new.recordIds())
        assertEquals(recs.drop(1).map { it.id }.toSet(), new.loadArchive().map { it.first.id }.toSet())
        assertSameLists(old, new)
    }

    @Test fun `what is already on the phone is never changed or duplicated`() {
        val old = oldPhone(); val zip = backup(old, full = true); val new = newStore("new")
        val renamed = med.copy(name = "Changed here")
        new.saveMedications(listOf(renamed))
        new.addPair(SavedPair("p2", 200, CuffReading.parse(cuff)!!, emptyList()))
        restore(zip, new)
        val (added, again) = restore(zip, new)
        assertEquals(0, added)
        assertEquals(0, again.pairs + again.cuffReadings + again.doses + again.activity + again.measurements + again.medicationIds.size)
        assertEquals(listOf(renamed), new.loadMedications())
        assertEquals(listOf("p1", "p2"), new.loadPairs().map { it.id })
        assertEquals(1, new.loadDoseLog().size)
    }

    @Test fun `a file that can't be restored says why and changes nothing`() {
        val zip = backup(oldPhone(), full = true); val new = newStore("new")
        fun message(bytes: ByteArray) = assertThrows(IOException::class.java) { restore(bytes, new) }.message!!
        assertTrue("incomplete" in message(zip.copyOf(zip.size / 2)))
        assertTrue("isn't a Pulseline backup" in message(ByteArray(500) { 7 }))
        assertTrue("before version 1.18" in message(zipOf("recordings.csv" to "x")))
        assertTrue("newer version" in message(zipOf("restore/complete.txt" to "2")))
        assertTrue("damaged" in message(zipOf("restore/pairs.json" to "[{", "restore/complete.txt" to "1")))
        assertTrue(new.recordIds().isEmpty() && new.loadPairs().isEmpty() && new.loadMedications().isEmpty())
    }

    private fun zipOf(vararg files: Pair<String, String>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z -> for ((n, t) in files) { z.putNextEntry(ZipEntry(n)); z.write(t.toByteArray()); z.closeEntry() } }
        return out.toByteArray()
    }
}
