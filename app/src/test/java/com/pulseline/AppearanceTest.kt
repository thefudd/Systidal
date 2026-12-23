package com.pulseline

import android.app.UiModeManager
import com.pulseline.ui.theme.Appearance
import org.junit.Assert.assertEquals
import org.junit.Test

class AppearanceTest {
    @Test fun `saved choices map to Android's night modes, and anything unknown follows the phone`() {
        assertEquals(Appearance.LIGHT, Appearance.resolve("light"))
        assertEquals(Appearance.SYSTEM, Appearance.resolve(null))
        assertEquals(Appearance.SYSTEM, Appearance.resolve("sepia"))
        assertEquals(UiModeManager.MODE_NIGHT_NO, Appearance.nightMode(Appearance.LIGHT))
        assertEquals(UiModeManager.MODE_NIGHT_YES, Appearance.nightMode(Appearance.DARK))
        assertEquals(UiModeManager.MODE_NIGHT_AUTO, Appearance.nightMode(Appearance.SYSTEM))
        assertEquals(listOf("Phone", "Light", "Dark"), Appearance.ALL.map(Appearance::label))
    }
}
