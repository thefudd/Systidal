package com.pulseline.core

import com.pulseline.TestData
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.util.Random

class BpModelTest {
    private val z = TestData.zone
    private val start = LocalDate.of(2026, 12, 1).atTime(8, 0).atZone(z).toEpochSecond()

    /** Pressure varies day to day and the pulse shape follows it. */
    private fun learnable(rnd: Random, days: Int = 8) = (0 until days).flatMap { d ->
        val dayBp = rnd.nextGaussian() * 8
        (0 until 3).map { k ->
            val f = DoubleArray(9) { rnd.nextGaussian() }; f[2] = dayBp / 8 + 0.2 * rnd.nextGaussian()
            TrainingPair(start + d * 86400L + k * 120, f, (125 + dayBp + rnd.nextGaussian()).toInt(), (80 + dayBp * 0.6 + rnd.nextGaussian()).toInt())
        }
    }

    @Test fun realRelationshipPasses() = assertTrue(BpModel.evaluate(learnable(Random(7)), z).usable)

    @Test fun `estimates appear for familiar pulses only`() {
        val pairs = learnable(Random(7))
        val m = BpModel.evaluate(pairs, z)
        for (p in pairs) {
            val (sys, dia) = m.estimate(p.features)!!
            assertTrue(sys in 90..170 && dia < sys)
        }
        assertNull(m.estimate(DoubleArray(9) { 0.0 }.also { it[4] = 50.0 })) // a shape never seen in training
        assertNull(m.estimate(DoubleArray(9) { 0.0 }.also { it[2] = -30.0 })) // would give an impossible pressure
        assertNull(m.estimate(DoubleArray(9) { Double.NaN }))
    }

    @Test fun `an estimate far outside the cuff readings is not allowed`() {
        val limits = EstimateLimits(learnable(Random(7)).map { TrainingPair(it.timeSec, it.features, 120, 80) })
        val normal = DoubleArray(9)
        assertTrue(limits.allow(normal, 130, 85))
        assertFalse(limits.allow(normal, 136, 85))
        assertFalse(limits.allow(normal, 130, 64))
    }

    @Test fun noRelationshipFails() {
        val rnd = Random(7)
        val noise = (0 until 8).flatMap { d -> (0 until 3).map { k -> TrainingPair(start + d * 86400L + k * 120, DoubleArray(9) { rnd.nextGaussian() }, 125 + rnd.nextInt(9), 80 + rnd.nextInt(7)) } }
        assertFalse(BpModel.evaluate(noise, z).usable)
    }

    /** Each session has its own shape matching its pressure, but that says nothing about other days. */
    @Test fun sessionOnlyPatternFails() {
        val rnd = Random(7)
        val trap = (0 until 8).flatMap { d ->
            val bp = rnd.nextGaussian() * 8; val shape = DoubleArray(9) { rnd.nextGaussian() }
            (0 until 4).map { k -> TrainingPair(start + d * 86400L + k * 120, DoubleArray(9) { shape[it] + 0.05 * rnd.nextGaussian() }, (125 + bp).toInt(), (80 + bp * 0.6).toInt()) }
        }
        assertFalse(BpModel.evaluate(trap, z).usable)
    }

    @Test fun fewerThanSevenDaysIsNotTested() {
        val six = BpModel.evaluate(learnable(Random(7)).filter { it.timeSec < start + 6 * 86400L }, z)
        assertFalse(six.tested)
        assertFalse(six.usable)
    }

    @Test fun fewerThanTwelvePairsIsNotTested() = assertFalse(BpModel.evaluate(learnable(Random(7)).take(11), z).tested)
}
