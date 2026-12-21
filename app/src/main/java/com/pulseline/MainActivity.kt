package com.pulseline

import android.content.Intent
import android.os.Bundle
import androidx.compose.runtime.mutableStateOf
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.pulseline.engine.BackgroundSync
import com.pulseline.ui.PulselineApp
import com.pulseline.ui.theme.PulselineTheme

class MainActivity : ComponentActivity() {
    /** A screen to open, from a notification tap. */
    private val openRequest = mutableStateOf<String?>(null)

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        openRequest.value = intent.getStringExtra(EXTRA_OPEN)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        BackgroundSync.schedule(this)
        if (savedInstanceState == null) openRequest.value = intent?.getStringExtra(EXTRA_OPEN)
        setContent {
            PulselineTheme {
                PulselineApp(openRequest = openRequest.value, onOpenHandled = { openRequest.value = null })
            }
        }
    }

    companion object {
        const val EXTRA_OPEN = "open"
        const val OPEN_MEDICATIONS = "medications"
    }
}
