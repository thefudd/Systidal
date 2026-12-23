package com.pulseline.core

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** One night's sleep, from the band's own sleep detection in the 10-minute summaries. */
data class SleepNight(
    /** The local date the night ended on (the morning you woke). */
    val date: LocalDate,
    val startSec: Long,
    val endSec: Long,
    val asleepSec: Int,
    /** True when the user corrected the times; [bandStartSec] and [bandEndSec] are then the band's own, if it found the night. */
    val edited: Boolean = false,
    val bandStartSec: Long? = null,
    val bandEndSec: Long? = null,
) {
    val inBedSec: Long get() = endSec - startSec
    val awakeSec: Long get() = maxOf(0L, inBedSec - asleepSec)
}

/** The user's own bedtime and wake time for the night ending on [date], replacing the band's. */
data class SleepEdit(val date: LocalDate, val startSec: Long, val endSec: Long)

/** Resting heart rate and HRV for one night, from clean recordings taken while asleep. */
data class NightVitals(
    val date: LocalDate,
    val restingHeartRate: Double?,
    val hrvMs: Double?,
    val recordingsUsed: Int,
)

/** A recording reduced to what the night calculations need. */
data class RecordingPoint(val endSec: Long, val heartRate: Double?, val rmssdMs: Double?, val good: Boolean)

object Vitals {
    /** Asleep periods closer than this are the same night (a bathroom trip, a restless spell). */
    private const val MERGE_GAP_SEC = 90 * 60L
    /** Shorter sleep periods (a doze on the couch) are not counted as a night. */
    private const val MIN_NIGHT_ASLEEP_SEC = 60 * 60

    fun sleepNights(entries: List<ActivityEntry>, zone: ZoneId): List<SleepNight> {
        // (window end, seconds asleep), oldest first
        val windows = entries.mapNotNull { e -> e.summary?.takeIf { it.asleepSec > 0 }?.let { e.timeSec to it.asleepSec } }
            .distinctBy { it.first }.sortedBy { it.first }
        val nights = mutableListOf<SleepNight>()
        var group = mutableListOf<Pair<Long, Int>>()
        fun close() {
            if (group.isEmpty()) return
            val asleep = group.sumOf { it.second }
            if (asleep >= MIN_NIGHT_ASLEEP_SEC) {
                // Sleep fills the end of the first window and the start of the last one.
                val start = group.first().first - group.first().second
                val end = group.last().first - 600 + group.last().second
                nights += SleepNight(Instant.ofEpochSecond(end).atZone(zone).toLocalDate(), start, end, asleep)
            }
            group = mutableListOf()
        }
        for (w in windows) {
            val last = group.lastOrNull()
            if (last != null && (w.first - 600) - last.first > MERGE_GAP_SEC) close()
            group += w
        }
        close()
        // If two periods end on the same date, keep the longer one as that night.
        return nights.groupBy { it.date }.values.map { n -> n.maxByOrNull { it.asleepSec }!! }.sortedBy { it.date }
    }

    /**
     * Time asleep between [startSec] and [endSec]: all of it, except the parts of the band's
     * 10-minute summaries where it saw you awake (still or moving) while wearing it. Stretches with
     * no summary, or with the band off, count as asleep.
     */
    fun asleepWithin(entries: List<ActivityEntry>, startSec: Long, endSec: Long): Int {
        if (endSec <= startSec) return 0
        val windows = entries.mapNotNull { e -> e.summary?.let { e.timeSec to it } }.distinctBy { it.first }
        var awake = 0.0
        for ((end, s) in windows) {
            val overlap = minOf(end, endSec) - maxOf(end - 600, startSec)
            if (overlap > 0) awake += overlap / 600.0 * (s.movingSec + s.stillSec)
        }
        return ((endSec - startSec) - awake).toInt().coerceAtLeast(0)
    }

    /** The band's nights with the user's corrections in place. A correction can also add a night the band missed. */
    fun applyEdits(nights: List<SleepNight>, edits: List<SleepEdit>, entries: List<ActivityEntry>): List<SleepNight> {
        if (edits.isEmpty()) return nights
        val byDate = nights.associateBy { it.date }.toMutableMap()
        for (e in edits) {
            val band = byDate[e.date]
            byDate[e.date] = SleepNight(
                e.date, e.startSec, e.endSec, asleepWithin(entries, e.startSec, e.endSec),
                edited = true, bandStartSec = band?.startSec, bandEndSec = band?.endSec,
            )
        }
        return byDate.values.sortedBy { it.date }
    }

    /**
     * Resting heart rate: the average of the three lowest clean heart rates recorded while asleep.
     * HRV: the median RMSSD of clean recordings while asleep. Both need at least 3 recordings.
     */
    fun nightVitals(night: SleepNight, recordings: List<RecordingPoint>): NightVitals {
        val asleep = recordings.filter { it.good && it.endSec in night.startSec..night.endSec }
        val hrs = asleep.mapNotNull { it.heartRate }.sorted()
        val rhr = if (hrs.size >= 3) hrs.take(3).average() else null
        val rm = asleep.mapNotNull { it.rmssdMs }
        val hrv = if (rm.size >= 3) Dsp.median(rm.toDoubleArray()) else null
        return NightVitals(night.date, rhr, hrv, asleep.size)
    }
}
