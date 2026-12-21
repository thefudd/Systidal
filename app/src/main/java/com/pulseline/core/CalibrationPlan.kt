package com.pulseline.core

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * When to take the next paired readings.
 *
 * The model needs readings on [BpModel.MIN_DAYS] different days, and days matter far more than
 * readings per session, so the plan front-loads them:
 *
 * - Building (model not passing, fewer than [FULL_DAYS] days): 2 readings a day. With no days
 *   missed the model can first be tested after a week.
 * - Confirming (passing, fewer than [FULL_DAYS] days): 2 readings every [CONFIRM_INTERVAL_DAYS]
 *   days, to firm it up. Fully calibrated after about two weeks.
 * - Maintaining (passing, [FULL_DAYS]+ days): 2 readings about every [MAINTAIN_INTERVAL_DAYS]
 *   days, like Hilo's monthly recalibration.
 * - Rechecking (not passing after [FULL_DAYS]+ days, or stopped passing): 2 readings every
 *   [RECHECK_INTERVAL_DAYS] days at varied times until it passes.
 *
 * Sessions fall due at [DUE_HOUR] on their day, never overnight.
 */
object CalibrationPlan {
    const val FULL_DAYS = 14
    const val CONFIRM_INTERVAL_DAYS = 3
    const val MAINTAIN_INTERVAL_DAYS = 28
    const val RECHECK_INTERVAL_DAYS = 3
    const val READINGS_PER_SESSION = 2
    private const val DUE_HOUR = 7
    /** Readings less than this far apart count as one session. */
    private const val SESSION_GAP_SEC = 2 * 3600L

    enum class Phase { BUILDING, CONFIRMING, MAINTAINING, RECHECKING }
    enum class Slot(val label: String) { MORNING("morning"), AFTERNOON("afternoon"), EVENING("evening") }

    data class Advice(
        val phase: Phase,
        val cleanPairs: Int,
        val daysWithReadings: Int,
        val lastSessionSec: Long?,
        val dueAtSec: Long,
        val isDue: Boolean,
        val readingsThisSession: Int,
        val readingsDoneThisSession: Int,
        val suggestedSlot: Slot,
    )

    fun slotOf(sec: Long, zone: ZoneId): Slot {
        val h = Instant.ofEpochSecond(sec).atZone(zone).hour
        return when {
            h < 12 -> Slot.MORNING
            h < 18 -> Slot.AFTERNOON
            else -> Slot.EVENING
        }
    }

    private fun dateOf(sec: Long, zone: ZoneId): LocalDate = Instant.ofEpochSecond(sec).atZone(zone).toLocalDate()

    fun advise(cleanPairTimes: List<Long>, modelUsable: Boolean, nowSec: Long, zone: ZoneId): Advice {
        val times = cleanPairTimes.sorted()
        val n = times.size
        val days = times.map { dateOf(it, zone) }.distinct().size
        val phase = when {
            modelUsable && days >= FULL_DAYS -> Phase.MAINTAINING
            modelUsable -> Phase.CONFIRMING
            days >= FULL_DAYS -> Phase.RECHECKING
            else -> Phase.BUILDING
        }
        val intervalDays = when (phase) {
            Phase.BUILDING -> 1
            Phase.CONFIRMING -> CONFIRM_INTERVAL_DAYS
            Phase.MAINTAINING -> MAINTAIN_INTERVAL_DAYS
            Phase.RECHECKING -> RECHECK_INTERVAL_DAYS
        }

        // The latest session is the run of readings ending with the newest one.
        var sessionStart: Long? = times.lastOrNull()
        var doneInSession = if (times.isEmpty()) 0 else 1
        for (i in times.size - 2 downTo 0) {
            if (times[i + 1] - times[i] > SESSION_GAP_SEC) break
            sessionStart = times[i]
            doneInSession++
        }
        val last = times.lastOrNull()
        // A session still within its 2-hour window and short of its readings is still open.
        val sessionOpen = last != null && nowSec - last <= SESSION_GAP_SEC && doneInSession < READINGS_PER_SESSION
        val dueAt = when {
            last == null -> nowSec
            sessionOpen -> nowSec
            else -> dateOf(sessionStart!!, zone).plusDays(intervalDays.toLong()).atTime(DUE_HOUR, 0).atZone(zone).toEpochSecond()
        }

        val counts = Slot.entries.associateWith { s -> times.count { slotOf(it, zone) == s } }
        // Least-covered slot; ties go to morning first so the advice is steady.
        val min = counts.values.minOrNull() ?: 0
        val slot = Slot.entries.first { counts[it] == min }

        return Advice(
            phase = phase,
            cleanPairs = n,
            daysWithReadings = days,
            lastSessionSec = sessionStart,
            dueAtSec = dueAt,
            isDue = nowSec >= dueAt,
            readingsThisSession = READINGS_PER_SESSION,
            readingsDoneThisSession = if (sessionOpen) doneInSession else 0,
            suggestedSlot = slot,
        )
    }
}
