package com.pulseline

import android.app.Application
import android.os.Build
import com.pulseline.data.CrashLog
import java.io.File

class PulselineApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        // Same folder as Store.crashDir; set up before anything else so early crashes are caught too.
        CrashLog.install(File(File(filesDir, "data"), "crashes"), BuildConfig.VERSION_NAME, "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
    }
}
