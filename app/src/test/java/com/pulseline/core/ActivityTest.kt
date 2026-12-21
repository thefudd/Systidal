package com.pulseline.core

import com.pulseline.TestData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalTime

class ActivityTest {
    private fun day(sec: Long) = Instant.ofEpochSecond(sec).atZone(TestData.zone).toLocalDate()
    private val secondDay = TestData.firstDay.plusDays(1)

    /** Six 10-minute entries of 100 steps, and six of 250. */
    @Test fun stepsAddUpOverAFullDay() {
        val steps = TestData.activity().filter { it.steps != null && day(it.timeSec) == secondDay }
        assertEquals(144, steps.size)
        assertEquals(2100, steps.sumOf { it.steps!! })
    }

    @Test fun summariesCoverTenMinutes() {
        val sums = TestData.activity().mapNotNull { it.summary }
        assertEquals(3 * 144, sums.size)
        assertTrue(sums.all { it.notWornSec + it.asleepSec + it.movingSec + it.stillSec == 600 })
        assertEquals(6, sums.count { !it.worn })
    }

    @Test fun sleepNights() {
        val nights = Vitals.sleepNights(TestData.activity(), TestData.zone)
        assertEquals(listOf(secondDay, secondDay.plusDays(1)), nights.map { it.date })
        val (first, second) = nights
        fun t(sec: Long) = Instant.ofEpochSecond(sec).atZone(TestData.zone).toLocalTime()
        assertEquals(LocalTime.of(23, 5), t(first.startSec))
        assertEquals(LocalTime.of(5, 23), t(first.endSec))
        assertEquals(40 * 60L, first.awakeSec)
        assertEquals(LocalTime.of(22, 30), t(second.startSec))
        assertEquals(LocalTime.of(6, 41), t(second.endSec))
        assertEquals(0L, second.awakeSec)
    }

    /** Bytes are diastolic, systolic, mean, pulse, flags. */
    @Test fun cuffReadings() {
        val r = CuffReading.parse(TestData.hex("50785d3c00"))!!
        assertEquals(CuffReading(systolic = 120, diastolic = 80, mean = 93, pulse = 60, flags = 0), r)
        assertTrue(r.isPlausible)
        assertFalse(CuffReading.parse(TestData.hex("50785d3c01"))!!.isPlausible)
    }
}
