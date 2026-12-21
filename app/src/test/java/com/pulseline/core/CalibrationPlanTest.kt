package com.pulseline.core

import com.pulseline.core.CalibrationPlan.Phase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

class CalibrationPlanTest {
    private val z = ZoneId.of("America/New_York")
    private fun t(d: Int, h: Int, m: Int = 0) = LocalDateTime.of(2026, 12, d, h, m).atZone(z).toEpochSecond()
    private val today = listOf(t(20, 9, 10), t(20, 9, 14), t(20, 9, 20)) + (0 until 9).map { t(20, 17, 47) + it * 240L }

    @Test fun afterAFullDayTheNextSessionIsTomorrowAt7() {
        val a = CalibrationPlan.advise(today, false, t(20, 20, 50), z)
        assertEquals(Phase.BUILDING, a.phase)
        assertEquals(t(21, 7), a.dueAtSec)
        assertFalse(a.isDue)
        assertTrue(CalibrationPlan.advise(today, false, t(21, 7, 5), z).isDue)
    }

    @Test fun sessionStaysOpenUntilTwoReadings() {
        val one = today + t(21, 8, 0)
        val a = CalibrationPlan.advise(one, false, t(21, 8, 3), z)
        assertTrue(a.isDue); assertEquals(1, a.readingsDoneThisSession)
        val b = CalibrationPlan.advise(one + t(21, 8, 3), false, t(21, 8, 5), z)
        assertFalse(b.isDue); assertEquals(t(22, 7), b.dueAtSec)
    }

    @Test fun lateSessionNeverMakesAMidnightReminder() =
        assertEquals(t(21, 7), CalibrationPlan.advise(listOf(t(20, 23, 30), t(20, 23, 33)), false, t(20, 23, 40), z).dueAtSec)

    @Test fun phasesAndIntervals() {
        val week = (20..26).flatMap { listOf(t(it, 8), t(it, 8, 3)) }
        CalibrationPlan.advise(week, true, t(26, 9), z).let { assertEquals(Phase.CONFIRMING, it.phase); assertEquals(t(29, 7), it.dueAtSec) }
        CalibrationPlan.advise(week, false, t(26, 9), z).let { assertEquals(Phase.BUILDING, it.phase); assertEquals(t(27, 7), it.dueAtSec) }
        val twoWeeks = (1..14).flatMap { listOf(t(it, 8), t(it, 8, 3)) }
        CalibrationPlan.advise(twoWeeks, true, t(14, 9), z).let {
            assertEquals(Phase.MAINTAINING, it.phase)
            assertEquals(LocalDate.of(2027, 1, 11).atTime(7, 0).atZone(z).toEpochSecond(), it.dueAtSec)
        }
        CalibrationPlan.advise(twoWeeks, false, t(14, 9), z).let { assertEquals(Phase.RECHECKING, it.phase); assertEquals(t(17, 7), it.dueAtSec) }
    }

    @Test fun noReadingsIsDueNow() = assertTrue(CalibrationPlan.advise(emptyList(), false, t(20, 9), z).isDue)
}
