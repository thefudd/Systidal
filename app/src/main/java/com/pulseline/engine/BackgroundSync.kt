package com.pulseline.engine

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.pulseline.ble.GattClient
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.TimeUnit
import kotlin.time.Duration.Companion.minutes

/** Runs every few hours, even with the app closed: sync, reminders, and the weekly backup. */
object BackgroundSync {
    private const val WORK_NAME = "pulseline-background"
    const val INTERVAL_HOURS = 3L

    /** Starts or stops the periodic job to match the settings. Safe to call repeatedly. */
    fun schedule(context: Context) {
        val store = Engine.get(context).store
        val wm = WorkManager.getInstance(context)
        if (store.backgroundSync || store.autoBackup) {
            val request = PeriodicWorkRequestBuilder<BackgroundWorker>(INTERVAL_HOURS, TimeUnit.HOURS).build()
            wm.enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.UPDATE, request)
        } else {
            wm.cancelUniqueWork(WORK_NAME)
        }
    }
}

class BackgroundWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val engine = Engine.get(applicationContext)
        val store = engine.store
        engine.log("Background job started")

        var synced = false
        val canUseBluetooth = ContextCompat.checkSelfPermission(applicationContext, Manifest.permission.BLUETOOTH_CONNECT) ==
            PackageManager.PERMISSION_GRANTED
        if (store.backgroundSync && canUseBluetooth && store.bandAddress != null && engine.bluetoothOn()) {
            val wasConnected = engine.band.value?.gatt?.state?.value == GattClient.State.CONNECTED
            // Waits if the app is using the band (for example mid-measurement), up to a limit.
            val result = withTimeoutOrNull(8.minutes) { engine.deviceLock.withLock { engine.syncLocked() } }
            synced = result?.ok == true
            if (result == null) engine.log("Background sync skipped: the band was busy or didn't respond in time")
            // Don't hold the band's connection open in the background unless the app opened it.
            if (!wasConnected && engine.deviceLock.tryLock()) {
                try { engine.band.value?.close() } finally { engine.deviceLock.unlock() }
            }
        }
        try {
            Notifier.check(applicationContext, engine)
        } catch (e: Exception) {
            engine.log("Reminder check failed: ${e.message}")
        }
        if (store.autoBackup) {
            try {
                Backup.runIfDue(applicationContext, engine)
            } catch (e: Exception) {
                engine.log("Weekly backup failed: ${e.message}; will retry next time")
            }
        }
        engine.log("Background job finished${if (synced) "" else " (no sync)"}")
        return Result.success()
    }
}
