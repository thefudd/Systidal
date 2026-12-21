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
) {
    val inBedSec: Long get() = endSec - startSec
    val awakeSec: Long get() = maxOf(0L, inBedSec - asleepSec)
}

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
