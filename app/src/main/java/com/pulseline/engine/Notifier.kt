package com.pulseline.engine

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.pulseline.MainActivity
import com.pulseline.R

/** Phone notifications for things that need attention. Each is sent once per occasion. */
object Notifier {
    private const val CHANNEL = "reminders"
    private const val ID_CALIBRATION = 1
    private const val ID_BATTERY = 2
    private const val ID_STALE = 3
    private const val ID_FIRMWARE = 4
    private const val ID_UNREADABLE = 5
    private const val LOW_BATTERY = 20
    private const val STALE_AFTER_SEC = 24 * 3600L

    fun allowed(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    private fun ensureChannel(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, "Reminders", NotificationManager.IMPORTANCE_DEFAULT).apply {
                    description = "Calibration reminders, low band battery and sync problems"
                }
            )
        }
    }

    @SuppressLint("MissingPermission")
    private fun post(context: Context, id: Int, title: String, text: String) {
        if (!allowed(context)) return
        ensureChannel(context)
        val open = PendingIntent.getActivity(
            context, id,
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val n = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        try {
            NotificationManagerCompat.from(context).notify(id, n)
        } catch (_: SecurityException) {
        }
    }

    /** The band reported firmware Pulseline wasn't tested on (or it changed). Sent once per new version. */
    fun firmware(context: Context, previous: String?, version: String, status: com.pulseline.core.Firmware.Status) {
        val tested = status == com.pulseline.core.Firmware.Status.TESTED
        val title = if (previous == null) "Band firmware not yet tested" else "Band firmware updated"
        val text = buildString {
            append(if (previous == null) "Your band runs $version." else "Your band went from $previous to $version.")
            if (tested) append(" Pulseline was tested on this version.")
            else append(" Pulseline was tested on ${com.pulseline.core.Firmware.TESTED}, so check that recordings, steps and sleep still look right." +
                " Clearing the band is paused until you confirm in Devices.")
        }
        post(context, ID_FIRMWARE, title, text)
    }

    /** Something stored couldn't be read. Sent once per unreadable file. */
    fun unreadable(context: Context, text: String) = post(context, ID_UNREADABLE, "Some data couldn't be read", text)

    suspend fun check(context: Context, engine: Engine) {
        val store = engine.store
        val now = System.currentTimeMillis() / 1000

        // Calibration due: once per due date, only once a cuff is set up, and not mid-session.
        val advice = engine.calibrationAdvice(now)
        if (store.cuffAddress != null && advice.isDue && advice.readingsDoneThisSession == 0 && store.notifiedCalibrationDueAt != advice.dueAtSec) {
            post(
                context, ID_CALIBRATION, "Time to calibrate",
                "Take ${advice.readingsThisSession} paired readings with the band and cuff, ideally in the ${advice.suggestedSlot.label}.",
            )
            store.notifiedCalibrationDueAt = advice.dueAtSec
            engine.log("Reminder sent: calibration due")
        }

        // Low battery: once when it drops to 20%, again only after it has been charged.
        val battery = engine.band.value?.info?.value?.battery
        if (battery != null) {
            if (battery <= LOW_BATTERY && !store.notifiedLowBattery) {
                post(context, ID_BATTERY, "Band battery low", "$battery% left. Charge the band soon so it keeps recording.")
                store.notifiedLowBattery = true
                engine.log("Reminder sent: band battery $battery%")
            } else if (battery >= 40 && store.notifiedLowBattery) {
                store.notifiedLowBattery = false
            }
        }

        // No sync for a day: once per missed stretch.
        val last = store.lastSyncSec
        if (store.bandAddress != null && last > 0 && now - last > STALE_AFTER_SEC && store.notifiedStaleSince != last) {
            post(
                context, ID_STALE, "Band hasn't synced in a day",
                "Pulseline couldn't reach your band. Keep it near your phone with Bluetooth on, or open Pulseline and tap Sync now.",
            )
            store.notifiedStaleSince = last
            engine.log("Reminder sent: no sync for a day")
        }
    }
}
