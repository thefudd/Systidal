package com.pulseline.engine

import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.pulseline.MainActivity
import com.pulseline.R
import com.pulseline.core.DoseStatus
import com.pulseline.core.Medication
import com.pulseline.core.Schedule
import com.pulseline.data.Store
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/**
 * Medication reminders. Each medication has one alarm set for its next dose; when it goes off
 * the notification is shown and the alarm is set for the dose after. Until the dose is marked
 * taken or skipped it is shown again every hour ([followUp]). Alarms are exact when the
 * phone allows it ("Alarms & reminders" permission), otherwise within 10 minutes. A dose whose
 * alarm never went off, usually because the phone was off, is reported as missed.
 */
object MedReminders {
    private const val CHANNEL = "medications"
    const val ACTION_FIRE = "com.pulseline.action.MED_FIRE"
    const val ACTION_TAKEN = "com.pulseline.action.MED_TAKEN"
    const val ACTION_SKIP = "com.pulseline.action.MED_SKIP"
    const val ACTION_SNOOZE = "com.pulseline.action.MED_SNOOZE"
    const val EXTRA_MED = "med"
    const val EXTRA_DUE = "due"
    const val EXTRA_SNOOZED = "snoozed"
    private const val SNOOZE_MIN = 10L
    private const val WINDOW_MS = 10 * 60_000L
    /** An alarm that is running late, or was lost in a restart, still goes off if it was due this recently. */
    private const val CATCH_UP_MIN = 15L

    private val zone: ZoneId get() = ZoneId.systemDefault()

    fun canExact(context: Context): Boolean =
        context.getSystemService(AlarmManager::class.java)?.canScheduleExactAlarms() == true

    /**
     * Sets each medication's alarm for its next dose. The next dose is the first one after the
     * dose it last reminded about, so a reminder that hasn't gone off yet (two medications due
     * at the same minute, or an alarm running a few minutes late) is never skipped, and none is
     * shown twice. A medication that hasn't reminded yet starts from now. Snoozes are set again too.
     */
    fun scheduleAll(context: Context, store: Store, meds: List<Medication>, now: LocalDateTime = LocalDateTime.now()) {
        val wanted = meds.filter { it.remind && it.scheduled }
        for (id in store.scheduledMedIds - wanted.map { it.id }.toSet()) { cancelAlarm(context, id); store.clearMedSnooze(id) }
        val set = mutableSetOf<String>()
        for (m in wanted) {
            var reminded = store.medRemindedAt(m.id)
            if (reminded == 0L || reminded > epoch(now)) { // new, or the clock was set back
                reminded = epoch(now)
                store.setMedRemindedAt(m.id, reminded)
            }
            val from = maxOf(now.minusMinutes(CATCH_UP_MIN), fromEpoch(reminded))
            val next = Schedule.next(m, from)
            if (next == null) cancelAlarm(context, m.id) else { setAlarm(context, m.id, next, next, false); set += m.id }
            store.medSnooze(m.id)?.let { (due, at) -> setAlarm(context, m.id, fromEpoch(due), fromEpoch(at), true) }
        }
        store.scheduledMedIds = set
    }

    /** Tells the user about doses whose reminder never went off, once each. Call before [scheduleAll]. */
    fun reportMissed(context: Context, store: Store, state: MedState, now: LocalDateTime = LocalDateTime.now()) {
        for (m in state.medications.filter { it.remind && it.scheduled }) {
            val reminded = store.medRemindedAt(m.id)
            if (reminded == 0L) continue
            val missed = Schedule.dueBetween(m, fromEpoch(reminded), now.minusMinutes(CATCH_UP_MIN))
            if (missed.isEmpty()) continue
            store.setMedRemindedAt(m.id, epoch(missed.last()))
            val open = missed.filter { state.entryFor(m.id, it) == null }
            if (open.isNotEmpty()) showMissed(context, m, open)
        }
    }

    fun snooze(context: Context, store: Store, medId: String, due: LocalDateTime) =
        remindAgain(context, store, medId, due, LocalDateTime.now().plusMinutes(SNOOZE_MIN))

    /**
     * After a reminder is shown, reminds again every hour until the dose is marked taken or
     * skipped, the next dose is due, or 12 hours have passed ([Schedule.followUp]). Uses the
     * snooze slot, so it survives a restart and the Snooze button replaces it.
     */
    fun followUp(context: Context, store: Store, med: Medication, due: LocalDateTime, now: LocalDateTime = LocalDateTime.now()) {
        Schedule.followUp(med, due, now)?.let { remindAgain(context, store, med.id, due, it) }
    }

    private fun remindAgain(context: Context, store: Store, medId: String, due: LocalDateTime, at: LocalDateTime) {
        store.setMedSnooze(medId, epoch(due), epoch(at))
        setAlarm(context, medId, due, at, true)
    }

    private fun millis(t: LocalDateTime) = t.atZone(zone).toInstant().toEpochMilli()
    fun epoch(t: LocalDateTime) = t.atZone(zone).toEpochSecond()
    fun fromEpoch(sec: Long): LocalDateTime = LocalDateTime.ofInstant(Instant.ofEpochSecond(sec), zone)

    /** Alarm intents: one slot for the next dose and one for a snooze, per medication. */
    private fun alarmIntent(context: Context, medId: String, due: LocalDateTime?, snoozed: Boolean, flags: Int): PendingIntent? {
        val i = Intent(context, MedAlarmReceiver::class.java).setAction(ACTION_FIRE)
            .putExtra(EXTRA_MED, medId).putExtra(EXTRA_SNOOZED, snoozed)
        if (due != null) i.putExtra(EXTRA_DUE, epoch(due))
        return PendingIntent.getBroadcast(context, code(medId, if (snoozed) 1 else 0), i, flags or PendingIntent.FLAG_IMMUTABLE)
    }

    /** Request codes: 0 next dose, 1 snooze alarm, 2 Taken, 3 Snooze, 4 Skip, 5 and 6 Taken and Skip for a missed dose. */
    private fun code(medId: String, slot: Int) = (medId.hashCode() and 0x00FFFFFF) * 8 + slot

    @SuppressLint("MissingPermission")
    private fun setAlarm(context: Context, medId: String, due: LocalDateTime, fireAt: LocalDateTime, snoozed: Boolean) {
        val am = context.getSystemService(AlarmManager::class.java) ?: return
        val pi = alarmIntent(context, medId, due, snoozed, PendingIntent.FLAG_UPDATE_CURRENT) ?: return
        val at = millis(fireAt)
        try {
            if (am.canScheduleExactAlarms()) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
            else am.setWindow(AlarmManager.RTC_WAKEUP, at, WINDOW_MS, pi)
        } catch (_: SecurityException) {
            am.setWindow(AlarmManager.RTC_WAKEUP, at, WINDOW_MS, pi)
        }
    }

    private fun cancelAlarm(context: Context, medId: String) {
        val am = context.getSystemService(AlarmManager::class.java) ?: return
        for (snoozed in listOf(false, true)) {
            alarmIntent(context, medId, null, snoozed, PendingIntent.FLAG_NO_CREATE)?.let { am.cancel(it); it.cancel() }
        }
    }

    // ---------- notifications ----------

    private fun notificationId(medId: String) = 10_000 + (medId.hashCode() and 0x00FFFFFF)

    fun cancelNotification(context: Context, medId: String) =
        NotificationManagerCompat.from(context).cancel(notificationId(medId))

    private fun missedTag(due: LocalDateTime) = "missed-${epoch(due)}"

    fun cancelMissed(context: Context, medId: String, due: LocalDateTime) =
        NotificationManagerCompat.from(context).cancel(missedTag(due), notificationId(medId))

    /** Removes everything showing for a medication, including missed doses. */
    fun cancelAll(context: Context, medId: String) {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        nm.activeNotifications.filter { it.id == notificationId(medId) }.forEach { nm.cancel(it.tag, it.id) }
    }

    private fun ensureChannel(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, "Medication reminders", NotificationManager.IMPORTANCE_HIGH).apply {
                    description = "Reminders to take your medications"
                }
            )
        }
    }

    private fun action(context: Context, action: String, med: Medication, due: LocalDateTime, slot: Int): PendingIntent =
        PendingIntent.getBroadcast(
            context, code(med.id, slot),
            Intent(context, MedAlarmReceiver::class.java).setAction(action).putExtra(EXTRA_MED, med.id).putExtra(EXTRA_DUE, epoch(due)),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

    /** The time a dose was due, with the day unless it is today. */
    private fun dueText(due: LocalDateTime): String {
        val time = DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).format(due)
        val today = LocalDate.now()
        return when (due.toLocalDate()) {
            today -> time
            today.minusDays(1) -> "yesterday at $time"
            else -> DateTimeFormatter.ofPattern("EEE MMM d").format(due) + " at $time"
        }
    }

    fun show(context: Context, med: Medication, due: LocalDateTime, snoozed: Boolean) = post(
        context, med, tag = null,
        title = if (snoozed) "Reminder: ${med.name}" else "Time for ${med.name}",
        text = listOf(med.dose, "due ${dueText(due)}", med.notes).filter { it.isNotBlank() }.joinToString(" · ") +
            if (LocalDateTime.now().isBefore(due.plusMinutes(Schedule.FOLLOW_UP_MIN))) ""
            else ". Not marked yet. If you're not sure about taking it late, follow its leaflet or ask your pharmacist.",
        "Taken" to action(context, ACTION_TAKEN, med, due, 2),
        "Snooze $SNOOZE_MIN min" to action(context, ACTION_SNOOZE, med, due, 3),
        "Skip" to action(context, ACTION_SKIP, med, due, 4),
    )

    /** One notification for the latest of the [missed] doses, saying how many there were before it. */
    private fun showMissed(context: Context, med: Medication, missed: List<LocalDateTime>) {
        val due = missed.last()
        val earlier = missed.size - 1
        val more = if (earlier > 0) " $earlier earlier dose${if (earlier == 1) " was" else "s were"} missed too." else ""
        post(
            context, med, tag = missedTag(due),
            title = "Missed reminder: ${med.name}",
            text = "It was due ${dueText(due)}, but your phone may have been off.$more If you didn't take it, follow its leaflet or " +
                "ask your pharmacist before taking a late or extra dose.",
            "Taken" to action(context, ACTION_TAKEN, med, due, 5),
            "Skipped" to action(context, ACTION_SKIP, med, due, 6),
        )
    }

    @SuppressLint("MissingPermission")
    private fun post(context: Context, med: Medication, tag: String?, title: String, text: String, vararg actions: Pair<String, PendingIntent>) {
        if (!Notifier.allowed(context)) return
        ensureChannel(context)
        val open = PendingIntent.getActivity(
            context, notificationId(med.id),
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                .putExtra(MainActivity.EXTRA_OPEN, MainActivity.OPEN_MEDICATIONS),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val n = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setContentIntent(open)
            .setAutoCancel(true)
        for ((label, intent) in actions) n.addAction(0, label, intent)
        try {
            NotificationManagerCompat.from(context).notify(tag, notificationId(med.id), n.build())
        } catch (_: SecurityException) {
        }
    }
}

/** Receives the reminder alarms and the notification buttons. Not exported: only Pulseline can send to it. */
class MedAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val meds = Engine.get(context).medications
        meds.reload() // the app may not have been running
        val medId = intent.getStringExtra(MedReminders.EXTRA_MED) ?: return
        val dueSec = intent.getLongExtra(MedReminders.EXTRA_DUE, 0L)
        val med = meds.find(medId)
        if (med == null) { MedReminders.cancelAll(context, medId); meds.reschedule(); return }
        val due = if (dueSec > 0) MedReminders.fromEpoch(dueSec) else LocalDateTime.now()
        when (intent.action) {
            MedReminders.ACTION_FIRE -> {
                val snoozed = intent.getBooleanExtra(MedReminders.EXTRA_SNOOZED, false)
                if (snoozed) Engine.get(context).store.clearMedSnooze(med.id)
                if (med.remind && meds.state.value.entryFor(med.id, due) == null) {
                    MedReminders.show(context, med, due, snoozed)
                    MedReminders.followUp(context, Engine.get(context).store, med, due)
                }
                // Remember this dose was reminded about, then set the alarm for the one after it.
                if (!snoozed) {
                    val store = Engine.get(context).store
                    if (dueSec > store.medRemindedAt(med.id)) store.setMedRemindedAt(med.id, dueSec)
                    meds.reschedule()
                }
            }
            MedReminders.ACTION_TAKEN -> meds.log(med, due, DoseStatus.TAKEN)
            MedReminders.ACTION_SKIP -> meds.log(med, due, DoseStatus.SKIPPED)
            MedReminders.ACTION_SNOOZE -> {
                MedReminders.cancelNotification(context, med.id)
                MedReminders.snooze(context, Engine.get(context).store, med.id, due)
            }
        }
    }
}

/** Sets the reminders again after a restart, an app update, or a clock or time zone change. */
class MedRescheduleReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED, Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED, AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED -> {
                val meds = Engine.get(context).medications
                meds.reload()
                meds.reschedule()
            }
        }
    }
}
