package com.pulseline.core

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MeasurementTest {
    private val start = 1_800_000_000L
    private val end = start + 60

    /** [kind] is record byte 8: 0 for on-demand. [variant] tells the two simultaneous recordings apart. */
    private fun record(endSec: Long, kind: Int = 0, variant: Int = 0): WaveformRecord {
        val b = ByteArray(WaveformRecord.MIN_VALID_BYTES)
        for (i in 0..3) b[i] = (endSec shr (24 - 8 * i)).toByte()
        b[4] = variant.toByte(); b[8] = kind.toByte()
        return WaveformRecord(b)
    }

    private fun pick(vararg r: WaveformRecord, saved: Set<String> = emptySet()) =
        Measurement.recordingsFrom(r.toList(), saved, start, end).map { it.id }

    @Test fun `picks both recordings of this measurement and ignores older ones`() {
        val a = record(start + 30); val b = record(start + 31, variant = 1)
        assertEquals(listOf(a.id, b.id), pick(record(start - 3600), a, b))
    }

    @Test fun `an old recording is never used when this one is missing`() =
        assertTrue(pick(record(start - 3600), record(start - 90)).isEmpty())

    @Test fun `a recording saved before the measurement is never used`() {
        val check = record(start - 10)
        assertTrue(pick(check, saved = setOf(check.id)).isEmpty())
    }

    @Test fun `scheduled recordings are never used`() = assertTrue(pick(record(start + 30, kind = 1)).isEmpty())

    @Test fun `small clock differences are allowed`() {
        val fast = record(end + 20)
        assertEquals(listOf(fast.id), pick(fast))
    }

    @Test fun `a cuff message is saved even if the measurement is stopped`() = runBlocking {
        val waiting = CompletableDeferred<Unit>()
        var saved: ByteArray? = null
        val job = launch {
            Measurement.savingOnExit({ byteArrayOf(1, 2) }, { yield(); saved = it }) { waiting.complete(Unit); awaitCancellation() }
        }
        waiting.await()
        job.cancelAndJoin()
        assertArrayEquals(byteArrayOf(1, 2), saved)
    }

    @Test fun `nothing is saved when nothing arrived`() = runBlocking {
        var saves = 0
        assertEquals(7, Measurement.savingOnExit({ null }, { saves++ }) { 7 })
        assertEquals(0, saves)
    }
}

class SyncCheckTest {
    @Test fun `complete syncs have no problem`() {
        assertNull(SyncCheck.problem(76, 76, true, true))
        assertNull(SyncCheck.problem(0, 0, true, true))
    }

    @Test fun `every kind of incomplete sync is reported`() {
        assertNotNull(SyncCheck.problem(null, 0, true, true))
        assertNotNull(SyncCheck.problem(76, 40, true, true))
        assertNotNull(SyncCheck.problem(76, 76, false, true))
        assertNotNull(SyncCheck.problem(76, 76, true, false))
    }
}
