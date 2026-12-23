package com.pulseline.engine

import org.junit.Assert.assertEquals
import org.junit.Test

class BackupTest {
    @Test fun `old Pulseline backups are pruned by date alongside new Systidal ones`() {
        val found = listOf(
            1L to "pulseline-auto-2026-12-09.zip",
            2L to "pulseline-auto-2026-12-16.zip",
            3L to "systidal-auto-2026-12-23.zip",
        )
        assertEquals(listOf(1L), Backup.toPrune(found)) // keeps the two newest, whatever their prefix
        assertEquals(emptyList<Long>(), Backup.toPrune(found.drop(1)))
        assertEquals(listOf(2L, 1L), Backup.toPrune(found + (4L to "systidal-auto-2026-12-30.zip")))
    }
}
