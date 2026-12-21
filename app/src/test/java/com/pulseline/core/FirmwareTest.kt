package com.pulseline.core

import com.pulseline.core.Firmware.Status
import org.junit.Assert.assertEquals
import org.junit.Test

class FirmwareTest {
    @Test fun status() {
        assertEquals(Status.TESTED, Firmware.status("G1-3.0.0-g634d2e05"))
        assertEquals(Status.SAME_RELEASE, Firmware.status("G1-3.0.0-gabc1234"))
        assertEquals(Status.NEWER, Firmware.status("G1-3.1.0-g1"))
        assertEquals(Status.NEWER, Firmware.status("G1-3.0.1"))
        assertEquals(Status.OLDER, Firmware.status("G1-2.9.9-g1"))
        assertEquals(Status.UNKNOWN, Firmware.status("garbage"))
        assertEquals(Status.UNKNOWN, Firmware.status(null))
    }
}
