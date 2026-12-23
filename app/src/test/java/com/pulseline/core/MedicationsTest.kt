package com.pulseline.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.LocalDate
import java.time.LocalDateTime

class MedicationsTest {
    /** Unit tests run from the app module folder. */
    private val catalog = MedCatalog.parse(File("src/main/assets/bp_medications.csv").readText())

    @Test fun catalog() {
        assertEquals(95, catalog.size)
        assertEquals(catalog.size, catalog.map { it.name.lowercase() }.toSet().size)
        assertEquals("Amlodipine", MedCatalog.search(catalog, "norv").first().name)
        assertEquals("Amlodipine", MedCatalog.search(catalog, "amlo").first().name)
        assertEquals(listOf("Losartan", "Losartan / hydrochlorothiazide"), MedCatalog.search(catalog, "losartan").map { it.name })
        assertEquals("Metoprolol succinate", MedCatalog.search(catalog, "toprol").first().name)
        assertEquals("Losartan", MedCatalog.find(catalog, "cozaar")?.name)
        assertEquals("Other", MedCatalog.types(catalog).last())
    }

    private val start = LocalDate.of(2026, 12, 20)
    private val daily = Medication("a", "X", times = listOf(20 * 60, 8 * 60), startDate = start)
    private fun at(y: Int, mo: Int, d: Int, h: Int) = LocalDateTime.of(y, mo, d, h, 0)

    @Test fun schedules() {
        assertEquals(at(2026, 12, 20, 20), Schedule.next(daily, at(2026, 12, 20, 9)))
        assertEquals(at(2026, 12, 21, 8), Schedule.next(daily, at(2026, 12, 20, 20)))
        assertEquals(at(2026, 12, 20, 8), Schedule.next(daily, at(2026, 12, 1, 0)))
        val weekly = daily.copy(frequency = Frequency.WEEKLY, weekdays = setOf(3), times = listOf(9 * 60))
        assertEquals(at(2026, 12, 23, 9), Schedule.next(weekly, at(2026, 12, 20, 12)))
        val every3 = daily.copy(frequency = Frequency.EVERY_N_DAYS, intervalDays = 3, times = listOf(7 * 60))
        assertEquals(at(2026, 12, 23, 7), Schedule.next(every3, at(2026, 12, 20, 8)))
        assertTrue(Schedule.isDoseDay(every3, start.plusDays(30)))
        val monthly = daily.copy(frequency = Frequency.MONTHLY, monthDay = 31, times = listOf(10 * 60))
        assertEquals(at(2027, 2, 28, 10), Schedule.next(monthly, at(2027, 1, 31, 11)))
        assertEquals(at(2027, 3, 31, 10), Schedule.next(monthly, at(2027, 2, 28, 11)))
        assertNull(Schedule.next(daily.copy(frequency = Frequency.AS_NEEDED), at(2026, 12, 20, 9)))
        assertNull(Schedule.next(weekly.copy(weekdays = emptySet()), at(2026, 12, 20, 9)))
    }

    @Test fun `doses missed while the phone was off are found`() {
        assertEquals(
            listOf(at(2026, 12, 20, 20), at(2026, 12, 21, 8)),
            Schedule.dueBetween(daily, at(2026, 12, 20, 8), at(2026, 12, 21, 8)),
        )
        assertTrue(Schedule.dueBetween(daily, at(2026, 12, 20, 8), at(2026, 12, 20, 19)).isEmpty())
        assertTrue(Schedule.dueBetween(daily, at(2026, 12, 21, 8), at(2026, 12, 20, 8)).isEmpty())
        assertEquals(14, Schedule.dueBetween(daily, at(2026, 12, 20, 0), at(2027, 3, 1, 12)).size) // a week at most
        assertTrue(Schedule.dueBetween(daily.copy(frequency = Frequency.AS_NEEDED), at(2026, 12, 20, 0), at(2026, 12, 22, 0)).isEmpty())
    }

    @Test fun `an unmarked dose is reminded about every hour until the next dose or 12 hours`() {
        val due = at(2026, 12, 20, 8) // next dose 20:00
        assertEquals(at(2026, 12, 20, 9), Schedule.followUp(daily, due, due))
        assertEquals(LocalDateTime.of(2026, 12, 20, 10, 10), Schedule.followUp(daily, due, LocalDateTime.of(2026, 12, 20, 9, 10))) // after a snooze
        assertEquals(at(2026, 12, 20, 19), Schedule.followUp(daily, due, at(2026, 12, 20, 18)))
        assertNull(Schedule.followUp(daily, due, at(2026, 12, 20, 19))) // 20:00 is the next dose
        val once = daily.copy(times = listOf(8 * 60)) // next dose 8:00 tomorrow
        assertEquals(at(2026, 12, 20, 20), Schedule.followUp(once, due, at(2026, 12, 20, 19)))
        assertNull(Schedule.followUp(once, due, LocalDateTime.of(2026, 12, 20, 19, 1))) // over 12 hours late
        val weekly = daily.copy(frequency = Frequency.WEEKLY, weekdays = setOf(7), times = listOf(8 * 60))
        assertNull(Schedule.followUp(weekly, due, at(2026, 12, 20, 20)))
    }

    @Test fun `only schedule changes count as new reminders`() {
        assertTrue(Schedule.sameReminders(daily, daily.copy(name = "Y", dose = "10 mg", notes = "with food")))
        assertFalse(Schedule.sameReminders(daily, daily.copy(times = listOf(7 * 60))))
        assertFalse(Schedule.sameReminders(daily.copy(remind = false), daily))
    }

    @Test fun descriptions() {
        val f: (Int) -> String = { "%d:%02d".format(it / 60, it % 60) }
        assertEquals("Daily at 8:00 and 20:00", Schedule.describe(daily, f))
        assertEquals("Every Mon, Wed, Fri at 9:00", Schedule.describe(daily.copy(frequency = Frequency.WEEKLY, weekdays = setOf(1, 3, 5), times = listOf(540)), f))
        assertEquals("Monthly on the 22nd at 10:00", Schedule.describe(daily.copy(frequency = Frequency.MONTHLY, monthDay = 22, times = listOf(600)), f))
        assertEquals("11th", Schedule.ordinal(11)); assertEquals("23rd", Schedule.ordinal(23))
    }
}
