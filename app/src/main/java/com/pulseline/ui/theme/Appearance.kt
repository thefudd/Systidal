package com.pulseline.ui.theme

import android.app.UiModeManager
import android.content.Context

/**
 * Light, dark, or following the phone. Android applies the choice to the whole app (colours,
 * status bar icons and the launch screen) and remembers it across restarts.
 */
object Appearance {
    const val SYSTEM = "system"
    const val LIGHT = "light"
    const val DARK = "dark"
    val ALL = listOf(SYSTEM, LIGHT, DARK)

    /** An unknown saved value means following the phone. */
    fun resolve(saved: String?): String = if (saved in ALL) saved!! else SYSTEM

    fun label(mode: String): String = when (mode) { LIGHT -> "Light"; DARK -> "Dark"; else -> "Phone" }

    fun nightMode(mode: String): Int = when (mode) {
        LIGHT -> UiModeManager.MODE_NIGHT_NO
        DARK -> UiModeManager.MODE_NIGHT_YES
        else -> UiModeManager.MODE_NIGHT_AUTO
    }

    fun apply(context: Context, mode: String) {
        context.getSystemService(UiModeManager::class.java)?.setApplicationNightMode(nightMode(resolve(mode)))
    }
}
