package com.pulseline.data

import android.content.SharedPreferences
import com.pulseline.TestData
import com.pulseline.core.CuffReading
import com.pulseline.core.Dsp
import com.pulseline.core.RecordIndex
import com.pulseline.core.RecordInfo
import com.pulseline.core.WaveformRecord
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.lang.reflect.Proxy

class StoreTest {
    @get:Rule val tmp = TemporaryFolder()
    private val problems = mutableListOf<String>()
    private lateinit var root: File
    private lateinit var store: Store

    @Before fun setUp() {
        root = tmp.newFolder("data")
        val editor = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(SharedPreferences.Editor::class.java)) { self, m, _ ->
            if (m.name == "apply") null else self
        }
        val prefs = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(SharedPreferences::class.java)) { _, m, _ ->
            if (m.name == "edit") editor else error("Unexpected preference use: ${m.name}")
        } as SharedPreferences
        store = Store(root, prefs) { problems += it }
    }

    private fun pair(id: String) = SavedPair(id, 1_800_000_000, CuffReading(120, 80, 93, 60, 0), listOf("r1", "r2"))
    private fun record(fill: Int = 1) = WaveformRecord(ByteArray(WaveformRecord.MIN_VALID_BYTES) { if (it < 10) 0 else fill.toByte() })

    @Test fun `pairs survive a round trip`() {
        store.addPair(pair("a")); store.addPair(pair("b")); store.deletePair("a")
        assertEquals(listOf(pair("b")), store.loadPairs())
        assertTrue(problems.isEmpty())
    }

    @Test fun `an unreadable file is kept, not overwritten`() {
        val broken = "[{\"id\":\"old\",\"time\":17"
        File(root, "pairs.json").writeText(broken)
        assertTrue(store.loadPairs().isEmpty())
        store.addPair(pair("new"))
        assertEquals(listOf(broken), store.unreadableFiles().map { it.readText() })
        assertEquals(listOf("new"), store.loadPairs().map { it.id })
        assertEquals(listOf("paired readings"), problems)
    }

    @Test fun `one bad entry doesn't lose the good ones, and is reported once`() {
        store.addPair(pair("good"))
        val f = File(root, "pairs.json")
        val mixed = f.readText().dropLast(1) + ",{\"id\":\"bad\"}]"
        f.writeText(mixed)
        repeat(3) { assertEquals(listOf("good"), store.loadPairs().map { it.id }) }
        store.addPair(pair("next"))
        assertEquals(listOf("good", "next"), store.loadPairs().map { it.id })
        assertEquals(listOf(mixed), store.unreadableFiles().map { it.readText() })
        assertEquals(1, problems.size)
    }

    @Test fun `a truncated recording is not counted as saved, and is repaired`() {
        val r = record()
        assertEquals(1, store.saveRecords(listOf(r)))
        assertTrue(store.isSaved(r))
        val f = File(root, "records/${r.id}.bin")
        f.writeBytes(r.raw.copyOf(100))
        assertFalse(store.isSaved(r))
        assertEquals(0, store.saveRecords(listOf(r)))
        assertTrue(store.isSaved(r))
        assertArrayEquals(r.raw, f.readBytes())
        assertEquals(1, store.loadDamaged().size)
    }

    @Test fun `a recording with the right size but wrong bytes is not counted as saved`() {
        val r = record()
        store.saveRecords(listOf(r))
        File(root, "records/${r.id}.bin").writeBytes(ByteArray(r.raw.size))
        assertFalse(store.isSaved(r))
        assertEquals(listOf(r), store.needingRepair(listOf(r)))
        store.saveRecords(listOf(r))
        assertTrue(store.needingRepair(listOf(r)).isEmpty())
    }

    @Test fun `recordings are visited in time order and incomplete ones skipped`() {
        val recs = TestData.recordings()
        store.saveRecords(recs.reversed())
        File(root, "records/1_00_3.bin").writeBytes(ByteArray(3))
        val seen = mutableListOf<String>()
        store.forEachRecord { seen += it.id }
        assertEquals(recs.sortedBy { it.endTimeSec }.map { it.id }, seen)
        assertEquals(null, store.loadRecord("1_00_3"))
    }

    @Test fun `delete all removes the index, crash reports and unreadable copies`() {
        val r = TestData.recordings().first()
        store.saveRecords(listOf(r))
        store.saveIndex(listOf(RecordInfo.of(r) to Dsp.analyze(r.samples())))
        assertEquals(r.id, store.loadIndex()!!.single().first.id)
        CrashLog.write(store.crashDir, "1.15", "15", "main", RuntimeException("x"))
        File(root, "pairs.json").writeText("broken")
        store.loadPairs()
        store.deleteAll()
        assertEquals(emptyList<File>(), root.walkTopDown().filter { it.isFile }.toList())
    }

    /** Measurements restored without their waveforms can't be worked out again, so an update mustn't lose them. */
    @Test fun `measurements restored before an update are kept, and more can be added`() {
        val (first, second) = TestData.recordings().take(2).map { RecordInfo.of(it) to Dsp.analyze(it.samples()) }
        fun version1(e: Pair<RecordInfo, com.pulseline.core.PulseAnalysis>) =
            RecordIndex.encode(listOf(e)).replaceFirst(" v${RecordIndex.VERSION}", " v1")
        File(root, "record_archive.tsv").writeText(version1(first))
        File(root, "record_index.tsv").writeText(version1(first))
        assertEquals(null, store.loadIndex())
        assertEquals(listOf(first.first.id), store.loadArchive().map { it.first.id })
        store.restore(store.readBackup(mapOf("record_index.tsv" to version1(second).toByteArray())))
        assertEquals(setOf(first.first.id, second.first.id), store.loadArchive().map { it.first.id }.toSet())
    }

    @Test fun `sleep corrections replace earlier ones, can be undone, and restore only adds missing nights`() {
        val d1 = java.time.LocalDate.of(2026, 6, 2); val d2 = d1.plusDays(1)
        store.setSleepEdit(com.pulseline.core.SleepEdit(d1, 100, 200))
        store.setSleepEdit(com.pulseline.core.SleepEdit(d1, 150, 250))
        assertEquals(listOf(com.pulseline.core.SleepEdit(d1, 150, 250)), store.loadSleepEdits())

        val backup = store.readBackup(store.backupFiles().associate { it.name to it.readBytes() })
        store.clearSleepEdit(d1)
        store.setSleepEdit(com.pulseline.core.SleepEdit(d2, 300, 400))
        assertEquals(1, store.restore(backup).sleepEdits)
        assertEquals(listOf(d1, d2), store.loadSleepEdits().map { it.date })
        assertEquals(0, store.restore(backup).sleepEdits)
        assertTrue(problems.isEmpty())
    }

    @Test fun `a cuff reading is stored alone, then linked to its pair`() {
        val raw = byteArrayOf(80, 120, 93, 60, 0)
        store.appendCuffReading(Store.CuffLogEntry(5, raw, CuffReading.parse(raw), null))
        assertEquals(null, store.loadCuffReadings().single().pairId)
        store.linkCuffReading(5, "pair_1")
        val e = store.loadCuffReadings().single()
        assertEquals("pair_1", e.pairId)
        assertEquals(120, e.reading!!.systolic)
    }
}
