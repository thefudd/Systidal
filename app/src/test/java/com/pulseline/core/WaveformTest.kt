package com.pulseline.core

import com.pulseline.TestData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WaveformTest {
    @Test fun syncHasSevenCompleteScheduledRecordings() {
        assertEquals(7 * Protocol.BLOCKS_PER_RECORDING, TestData.waveFrames().size)
        val recs = TestData.recordings()
        assertEquals(7, recs.size)
        assertTrue(recs.all { it.isComplete && !it.isOnDemand })
        assertTrue(recs.all { it.sampleCount == WaveformRecord.FULL_SAMPLES })
    }

    @Test fun missingFrameAndCutOffDownloadAreKeptAsDamaged() {
        val frames = TestData.waveFrames()
        val starts = frames.indices.filter { frames[it][0].toInt() and 0x80 != 0 }
        val dropAt = starts[2] + 5
        val cutAt = starts[5] + 10
        val a = WaveformAssembler()
        frames.forEachIndexed { i, f -> if (i != dropAt && i < cutAt) a.onFrame(f) }
        assertEquals(4, a.finish().size)
        assertEquals(2, a.damaged.size)
    }

    @Test fun downloadStartingMidRecordingKeepsTheOrphanBytes() {
        val a = WaveformAssembler()
        TestData.waveFrames().drop(3).forEach { a.onFrame(it) }
        assertEquals(6, a.finish().size)
        assertTrue(a.orphanBytes.isNotEmpty())
    }

    @Test fun analysisFindsTheHeartRate() {
        TestData.recordings().forEachIndexed { i, r ->
            if (i == TestData.movementRecording) return@forEachIndexed
            val an = Dsp.analyze(r.samples())
            assertEquals(
                "recording $i: ${an.heartRate} bpm, ${an.cleanBeats} beats, variation ${an.beatVariation}, motion ${an.motionFraction}",
                SignalQuality.GOOD, an.quality,
            )
            assertEquals(TestData.heartRates[i].toDouble(), an.heartRate!!, 2.0)
            assertNotNull(an.features)
            assertNotNull(an.rmssdMs)
        }
    }

    @Test fun movementLowersTheQuality() {
        val an = Dsp.analyze(TestData.recordings()[TestData.movementRecording].samples())
        assertTrue("motion ${an.motionFraction}", an.motionFraction > 0.1)
        assertTrue("quality ${an.quality}", an.quality != SignalQuality.GOOD)
    }
}
