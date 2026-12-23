package com.pulseline.core

import org.junit.Assert.assertEquals
import org.junit.Test

class ChargingTest {
    private val t0 = 1_800_000_000L
    private fun event(type: Int, sec: Long) = ActivityEntry(type, sec, ByteArray(0))
    private fun summary(sec: Long) = ActivityEntry(ActivityEntry.TYPE_SUMMARY, sec, ByteArray(12))

    @Test fun parsesChargerEventsFromTheStream() {
        fun le(v: Long) = byteArrayOf(v.toByte(), (v shr 8).toByte(), (v shr 16).toByte(), (v shr 24).toByte())
        val bytes = byteArrayOf(0x40) + le(t0) + byteArrayOf(0xFF.toByte()) + byteArrayOf(0x41) + le(t0 + 689)
        val entries = ActivityParser.parse(bytes)
        assertEquals(listOf(t0..t0 + 689), Charging.periods(entries, t0 + 10_000))
    }

    @Test fun pairsStartsWithEnds() {
        val entries = listOf(
            summary(t0 - 600),
            event(Charging.TYPE_START, t0), event(Charging.TYPE_END, t0 + 1_800),
            event(0x4B, t0 + 3_000), event(0x4A, t0 + 20_000), // sleep, not charging
            event(Charging.TYPE_START, t0 + 30_000), event(Charging.TYPE_END, t0 + 33_600),
        )
        assertEquals(listOf(t0..t0 + 1_800, t0 + 30_000..t0 + 33_600), Charging.periods(entries.shuffled(), t0 + 40_000))
    }

    @Test fun endWithoutStartIsSkipped() {
        val entries = listOf(event(Charging.TYPE_END, t0), event(Charging.TYPE_START, t0 + 100), event(Charging.TYPE_END, t0 + 200))
        assertEquals(listOf(t0 + 100..t0 + 200), Charging.periods(entries, t0 + 1_000))
    }

    @Test fun repeatedStartKeepsTheFirst() {
        val entries = listOf(event(Charging.TYPE_START, t0), event(Charging.TYPE_START, t0 + 100), event(Charging.TYPE_END, t0 + 200))
        assertEquals(listOf(t0..t0 + 200), Charging.periods(entries, t0 + 1_000))
    }

    @Test fun stillChargingRunsUntilNowWithACap() {
        val entries = listOf(event(Charging.TYPE_START, t0))
        assertEquals(listOf(t0..t0 + 900), Charging.periods(entries, t0 + 900))
        assertEquals(listOf(t0..t0 + Charging.MAX_OPEN_SEC), Charging.periods(entries, t0 + 2 * Charging.MAX_OPEN_SEC))
    }

    @Test fun secondsWithinClipsToTheWindow() {
        val periods = listOf(t0..t0 + 1_000, t0 + 5_000..t0 + 6_000)
        assertEquals(500L, Charging.secondsWithin(periods, t0 + 500, t0 + 3_600))
        assertEquals(1_500L, Charging.secondsWithin(periods, t0 + 500, t0 + 7_000))
        assertEquals(0L, Charging.secondsWithin(periods, t0 + 2_000, t0 + 4_000))
    }
}
