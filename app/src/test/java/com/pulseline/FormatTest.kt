package com.pulseline

import com.pulseline.ui.Fmt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class FormatTest {
    private val today = LocalDate.of(2026, 12, 21)

    @Test fun `only the night that ended today is called last night`() {
        assertEquals("last night", Fmt.night(today, today))
        assertEquals("night ending yesterday", Fmt.night(today.minusDays(1), today))
        val older = Fmt.night(today.minusDays(4), today)
        assertTrue(older, older.startsWith("night ending ") && "17" in older)
    }
}
