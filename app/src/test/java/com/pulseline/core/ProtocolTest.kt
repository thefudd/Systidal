package com.pulseline.core

import com.pulseline.TestData
import org.junit.Assert.assertEquals
import org.junit.Test

class ProtocolTest {
    @Test fun pendingBlocksAndRecordings() {
        assertEquals(266, Protocol.parsePending(TestData.hex("010a")))
        assertEquals(7, Protocol.recordingsWaiting(266))
        assertEquals(19, Protocol.recordingsWaiting(722))
    }

    /** Worked out by hand from the message layout: year (low byte first), month, day, time, weekday. */
    @Test fun clockMessages() {
        val expected = mapOf(
            1767225600L to "0200ea07010100000004", // Thu Jan 1, 2026, 00:00:00
            1772323200L to "0200ea07030100000007", // Sun Mar 1, 2026, 00:00:00
            1798761599L to "0200ea070c1f173b3b04", // Thu Dec 31, 2026, 23:59:59
            1835440245L to "0200ec07021d0c1e2d02", // Tue Feb 29, 2028, 12:30:45
        )
        for ((epoch, want) in expected) assertEquals("clock at $epoch", want, Protocol.clockMessage(epoch).toHex(""))
    }
}
