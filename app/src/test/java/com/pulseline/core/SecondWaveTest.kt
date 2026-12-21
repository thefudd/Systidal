package com.pulseline.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sin

/** A pulse's smaller second wave mustn't be counted as a heartbeat. Uses made-up pulses. */
class SecondWaveTest {
    /**
     * 30 seconds of pulses at [bpm]: a main wave, then one [size] times as tall [delay] seconds
     * later. [heights] scales each beat in turn.
     */
    private fun signal(bpm: Int, size: Double, delay: Double, heights: (Int) -> Double = { 1.0 }): DoubleArray {
        val random = Random(1)
        fun bump(t: Double, at: Double, width: Double) = exp(-((t - at) / width) * ((t - at) / width))
        var phase = 0.0
        var beat = 60.0 / bpm
        var count = 0
        return DoubleArray(WaveformRecord.FULL_SAMPLES) { i ->
            val t = i / 100.0
            phase += 0.01 / beat
            if (phase >= 1) {
                phase -= 1
                count++
                beat = 60.0 / bpm * (1 + 0.02 * sin(2 * PI * 0.25 * t) + 0.005 * random.nextGaussian())
            }
            val pulse = heights(count) * (bump(phase * beat, 0.18, 0.08) + size * bump(phase * beat, 0.18 + delay, 0.10))
            -80_000 - 20_000 * pulse + 3_000 * sin(2 * PI * 0.05 * t) + 100 * random.nextGaussian()
        }
    }

    /** Second waves over about two thirds of the main one's height can still be mistaken for beats. */
    @Test fun `slow and normal heart rates aren't doubled`() {
        val wrong = mutableListOf<String>()
        for (bpm in 44..100 step 4) for (size in listOf(0.1, 0.2, 0.3, 0.4, 0.5, 0.6)) for (delay in listOf(0.30, 0.35, 0.40)) {
            val a = Dsp.analyze(signal(bpm, size, delay))
            val hr = a.heartRate
            if (hr == null || abs(hr - bpm) > 3 || a.quality == SignalQuality.POOR) wrong += "$bpm bpm, size $size, delay $delay: ${a.quality} $hr"
        }
        assertTrue("${wrong.size} wrong:\n" + wrong.joinToString("\n"), wrong.isEmpty())
    }

    @Test fun `fast heart rates aren't halved`() {
        for (bpm in 104..164 step 6) {
            val a = Dsp.analyze(signal(bpm, 0.0, 0.3))
            assertEquals(bpm.toDouble(), a.heartRate!!, 5.0)
        }
    }

    @Test fun `beats that vary in height with breathing are all counted`() {
        for (bpm in listOf(60, 76, 90)) {
            val a = Dsp.analyze(signal(bpm, 0.2, 0.3) { 1 + 0.3 * sin(2 * PI * it / 5.0) })
            assertEquals(bpm.toDouble(), a.heartRate!!, 3.0)
        }
    }
}
