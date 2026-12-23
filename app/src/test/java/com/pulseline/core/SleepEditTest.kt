package com.pulseline.core

import com.pulseline.ui.sleepEditFor
import com.pulseline.ui.sleepEditProblem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset

/** Correcting a night's times. Uses made-up 10-minute summaries. */
class SleepEditTest {
    private val zone = ZoneOffset.UTC
    private val night = LocalDate.of(2026, 6, 2)
    private fun at(day: Int, hour: Int, minute: Int) = LocalDateTime.of(2026, 6, day, hour, minute).toEpochSecond(zone)

    /** A 10-minute summary ending at [end]: seconds not worn, asleep, moving, still. */
    private fun summary(end: Long, notWorn: Int = 0, asleep: Int = 0, moving: Int = 0, still: Int = 600 - notWorn - asleep - moving): ActivityEntry {
        val words = listOf(notWorn, asleep, moving, 0, 0, still)
        return ActivityEntry(ActivityEntry.TYPE_SUMMARY, end, ByteArray(12) { (words[it / 2] shr (8 * (it % 2))).toByte() })
    }

    /** Awake from 22:00, asleep 22:30 to 06:00 apart from 02:00 to 02:20, then no data. */
    private val entries = buildList {
        var end = at(1, 22, 10)
        while (end <= at(2, 6, 0)) {
            val start = end - 600
            val awake = start < at(1, 22, 30) || (start >= at(2, 2, 0) && start < at(2, 2, 20))
            add(if (awake) summary(end) else summary(end, asleep = 600))
            end += 600
        }
    }

    @Test fun `time asleep leaves out what the band saw awake, and counts stretches with no data`() {
        val asleep = Vitals.asleepWithin(entries, at(1, 22, 15), at(2, 6, 30))
        // 8 h 15 min, less 15 min before falling asleep and 20 min awake in the night.
        assertEquals(8 * 3600 + 15 * 60 - 35 * 60, asleep)
        assertEquals(0, Vitals.asleepWithin(entries, at(2, 6, 0), at(2, 5, 0)))
    }

    @Test fun `time with the band off counts as asleep`() {
        val off = listOf(summary(at(2, 1, 0), notWorn = 600), summary(at(2, 1, 10), still = 600))
        assertEquals(600, Vitals.asleepWithin(off, at(2, 0, 50), at(2, 1, 10)))
    }

    @Test fun `a correction replaces the band's night and keeps its times for reference`() {
        val band = Vitals.sleepNights(entries, zone).single()
        assertEquals(night, band.date)
        assertEquals(at(1, 22, 30), band.startSec)

        val fixed = Vitals.applyEdits(listOf(band), listOf(SleepEdit(night, at(1, 22, 15), at(2, 6, 30))), entries).single()
        assertTrue(fixed.edited)
        assertEquals(at(1, 22, 15), fixed.startSec)
        assertEquals(at(2, 6, 30), fixed.endSec)
        assertEquals(band.startSec, fixed.bandStartSec)
        assertEquals(band.endSec, fixed.bandEndSec)
        assertEquals(Vitals.asleepWithin(entries, fixed.startSec, fixed.endSec), fixed.asleepSec)
    }

    @Test fun `a correction can add a night the band missed, and leaves other nights alone`() {
        val band = Vitals.sleepNights(entries, zone)
        val other = SleepEdit(night.plusDays(5), at(6, 23, 0), at(7, 7, 0))
        val all = Vitals.applyEdits(band, listOf(other), entries)
        assertEquals(listOf(night, night.plusDays(5)), all.map { it.date })
        assertEquals(band.single(), all.first())
        assertNull(all.last().bandStartSec)
        assertEquals(8 * 3600, all.last().asleepSec)
    }

    @Test fun `overnight heart rate uses the corrected times`() {
        val band = Vitals.sleepNights(entries, zone).single()
        val fixed = Vitals.applyEdits(listOf(band), listOf(SleepEdit(night, at(1, 22, 30), at(2, 6, 30))), entries).single()
        val points = listOf(52.0, 50.0, 51.0, 48.0).mapIndexed { i, hr -> RecordingPoint(at(2, 6, 5 + 5 * i), hr, null, good = true) }
        assertEquals(0, Vitals.nightVitals(band, points).recordingsUsed) // the band's night ended at 6:00
        val v = Vitals.nightVitals(fixed, points)
        assertEquals(4, v.recordingsUsed)
        assertEquals((48.0 + 50.0 + 51.0) / 3, v.restingHeartRate!!, 0.001)
    }

    @Test fun `bedtimes from noon on are the evening before`() {
        val late = sleepEditFor(night, 23 * 60 + 30, 7 * 60, zone)
        assertEquals(at(1, 23, 30), late.startSec)
        assertEquals(at(2, 7, 0), late.endSec)
        assertEquals(at(2, 0, 30), sleepEditFor(night, 30, 7 * 60, zone).startSec)
        assertNull(sleepEditProblem(late))
    }

    @Test fun `impossible times are refused`() {
        assertNotNull(sleepEditProblem(sleepEditFor(night, 3 * 60, 2 * 60, zone)))
        assertNotNull(sleepEditProblem(sleepEditFor(night, 6 * 60 + 30, 7 * 60, zone)))
        assertNotNull(sleepEditProblem(sleepEditFor(night, 13 * 60, 8 * 60, zone)))
    }
}
