package com.pulseline.engine

import android.content.Context
import com.pulseline.core.DoseLog
import com.pulseline.core.DoseStatus
import com.pulseline.core.MedCatalog
import com.pulseline.core.MedInfo
import com.pulseline.core.Medication
import com.pulseline.core.Schedule
import com.pulseline.data.Store
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.time.LocalDateTime
import java.util.UUID

data class MedState(val medications: List<Medication> = emptyList(), val log: List<DoseLog> = emptyList()) {
    /** The log entry for a scheduled dose, if it has been taken or skipped. */
    fun entryFor(medId: String, scheduledAt: LocalDateTime): DoseLog? =
        log.lastOrNull { it.medId == medId && it.scheduledAt == scheduledAt }
}

/**
 * The user's medications and dose log. Every change is saved straight away and the reminder
 * alarms are set again, so the screens, the notification buttons and the alarms always agree.
 */
class MedicationManager(private val context: Context, private val store: Store) {
    /** The bundled blood pressure medication list (assets/bp_medications.csv). */
    val catalog: List<MedInfo> by lazy {
        runCatching { context.assets.open("bp_medications.csv").bufferedReader().use { MedCatalog.parse(it.readText()) } }
            .getOrDefault(emptyList())
    }

    private val _state = MutableStateFlow(MedState(store.loadMedications(), store.loadDoseLog()))
    val state: StateFlow<MedState> = _state

    fun find(id: String): Medication? = _state.value.medications.firstOrNull { it.id == id }

    @Synchronized
    fun reload() {
        _state.value = MedState(store.loadMedications(), store.loadDoseLog())
    }

    fun newId(): String = UUID.randomUUID().toString()

    @Synchronized
    fun save(med: Medication) {
        val list = _state.value.medications
        // With a new schedule, doses it would have had before now weren't missed.
        val old = list.firstOrNull { it.id == med.id }
        if (old == null || !Schedule.sameReminders(old, med)) store.setMedRemindedAt(med.id, MedReminders.epoch(LocalDateTime.now()))
        val updated = if (list.any { it.id == med.id }) list.map { if (it.id == med.id) med else it } else list + med
        store.saveMedications(updated)
        _state.value = _state.value.copy(medications = updated)
        reschedule()
    }

    /** Removes the medication and its reminders. Its logged doses stay in the history. */
    @Synchronized
    fun delete(id: String) {
        val updated = _state.value.medications.filter { it.id != id }
        store.saveMedications(updated)
        _state.value = _state.value.copy(medications = updated)
        MedReminders.cancelAll(context, id)
        reschedule()
    }

    /** Records a dose as taken or skipped, replacing any earlier entry for the same scheduled dose. */
    @Synchronized
    fun log(med: Medication, scheduledAt: LocalDateTime?, status: DoseStatus, at: LocalDateTime = LocalDateTime.now()) {
        val kept = if (scheduledAt == null) _state.value.log
        else _state.value.log.filterNot { it.medId == med.id && it.scheduledAt == scheduledAt }
        val updated = (kept + DoseLog(med.id, med.name, med.dose, scheduledAt, at, status)).sortedBy { it.loggedAt }
        store.saveDoseLog(updated)
        _state.value = _state.value.copy(log = updated)
        if (scheduledAt != null) {
            MedReminders.cancelNotification(context, med.id)
            MedReminders.cancelMissed(context, med.id, scheduledAt)
            if (store.medSnooze(med.id)?.first == MedReminders.epoch(scheduledAt)) store.clearMedSnooze(med.id)
        }    }

    /** Takes back a logged scheduled dose, or the most recent as-needed dose when [scheduledAt] is null. */
    @Synchronized
    fun undo(medId: String, scheduledAt: LocalDateTime?) {
        val log = _state.value.log
        val target = if (scheduledAt != null) log.lastOrNull { it.medId == medId && it.scheduledAt == scheduledAt }
        else log.lastOrNull { it.medId == medId && it.scheduledAt == null }
        if (target == null) return
        val updated = log - target
        store.saveDoseLog(updated)
        _state.value = _state.value.copy(log = updated)
    }

    /**
     * Reports doses whose reminder never went off, then sets the next alarm for every medication
     * and cancels any that are no longer wanted.
     */
    @Synchronized
    fun reschedule() {
        MedReminders.reportMissed(context, store, _state.value)
        MedReminders.scheduleAll(context, store, _state.value.medications)
    }

    /** Runs [merge], which adds restored medications to the store and returns their ids. Their reminders start from now. */
    @Synchronized
    fun restore(merge: () -> List<String>) {
        val now = MedReminders.epoch(LocalDateTime.now())
        merge().forEach { store.setMedRemindedAt(it, now) }
        reload()
        reschedule()
    }

    /** Called after everything has been deleted. */
    fun cleared() {
        reload()
        reschedule()
    }
}
