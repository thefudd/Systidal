package com.pulseline.data

import com.pulseline.TestData
import com.pulseline.core.Protocol
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.time.LocalDate

class RawLogAndCrashLogTest {
    private fun tempDir(): File = Files.createTempDirectory("pulseline").toFile()

    @Test fun rawLogWritesEveryEvent() {
        val log = RawLog(tempDir())
        TestData.waveFrames().take(50).forEach { log.record("band", "notify", Protocol.WAVEFORM, it) }
        log.note("hello, \"world\"")
        log.flush()
        assertEquals(52, log.files().flatMap { it.readLines() }.size) // header + 50 + note
    }

    @Test fun rawLogKeepsFourteenDays() {
        val dir = tempDir()
        // Today's real date: a new RawLog already prunes against it, so a fixed date would fail as time passes.
        val today = LocalDate.now()
        for (back in 0..20L) File(dir, "raw-${today.minusDays(back)}.csv").writeText("x\n")
        val log = RawLog(dir)
        log.flush()
        log.prune(today)
        val kept = log.files().map { LocalDate.parse(it.name.removePrefix("raw-").removeSuffix(".csv")) }
        assertEquals(15, kept.size) // today and the 14 days before it
        assertEquals(today.minusDays(14), kept.minOrNull())
    }

    @Test fun crashReportsAreSavedAndCapped() {
        val dir = tempDir()
        val f = CrashLog.write(dir, "1.14", "15 (API 35)", "main", IllegalStateException("boom"))
        val text = f.readText()
        assertTrue(text.contains("Pulseline version: 1.14"))
        assertTrue(text.contains("IllegalStateException: boom"))
        repeat(30) { CrashLog.write(dir, "1.14", "15", "main", RuntimeException("x$it"), nowMs = 1_800_000_000_000L + it * 1000L) }
        assertEquals(CrashLog.KEEP, dir.listFiles()!!.size)
    }
}
