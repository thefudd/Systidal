package com.pulseline.core

import com.pulseline.TestData
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RecordIndexTest {
    @Test fun roundTripKeepsEveryValue() {
        val entries = TestData.recordings().map { RecordInfo.of(it) to Dsp.analyze(it.samples()) }
        val back = RecordIndex.decode(RecordIndex.encode(entries))!!.associateBy { it.first.id }
        assertEquals(entries.size, back.size)
        for ((info, a) in entries) {
            val (i2, b) = back.getValue(info.id)
            assertEquals(info, i2)
            assertEquals(a.heartRate, b.heartRate)
            assertEquals(a.cleanBeats, b.cleanBeats)
            assertEquals(a.beatVariation, b.beatVariation)
            assertEquals(a.motionFraction, b.motionFraction, 0.0)
            assertEquals(a.quality, b.quality)
            assertEquals(a.templateMatch, b.templateMatch)
            assertEquals(a.rmssdMs, b.rmssdMs)
            if (a.features == null) assertNull(b.features) else assertArrayEquals(a.features.values, b.features!!.values, 0.0)
            assertEquals(0, b.display.size)
        }
    }

    @Test fun otherVersionIsRebuilt() = assertNull(RecordIndex.decode("#pulseline-index v0\n"))

    @Test fun olderMeasurementsAreReadOnlyWhenAskedFor() {
        val now = RecordIndex.encode(TestData.recordings().take(2).map { RecordInfo.of(it) to Dsp.analyze(it.samples()) })
        val old = now.replaceFirst(" v${RecordIndex.VERSION}", " v1")
        assertNull(RecordIndex.decode(old))
        assertEquals(2, RecordIndex.decode(old, allowOlder = true)!!.size)
        val newer = now.replaceFirst(" v${RecordIndex.VERSION}", " v${RecordIndex.VERSION + 1}")
        assertNull(RecordIndex.decode(newer, allowOlder = true))
        assertNull(RecordIndex.decode("", allowOlder = true))
    }

    @Test fun damagedLinesAreSkipped() {
        val good = RecordIndex.encode(TestData.recordings().take(2).map { RecordInfo.of(it) to Dsp.analyze(it.samples()) })
        assertEquals(2, RecordIndex.decode(good + "not\ta\tvalid\tline\n")!!.size)
    }
}
