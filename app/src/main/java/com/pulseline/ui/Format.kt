package com.pulseline.ui

import com.pulseline.core.SignalQuality
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

object Fmt {
    private val zone: ZoneId get() = ZoneId.systemDefault()
    private val time = DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT)
    private val dayFmt = DateTimeFormatter.ofPattern("EEE, MMM d")

    fun time(sec: Long): String = time.format(Instant.ofEpochSecond(sec).atZone(zone))

    fun date(sec: Long): LocalDate = Instant.ofEpochSecond(sec).atZone(zone).toLocalDate()

    fun day(d: LocalDate): String {
        val today = LocalDate.now(zone)
        return when (d) {
            today -> "Today"
            today.minusDays(1) -> "Yesterday"
            else -> dayFmt.format(d)
        }
    }

    /** Which night a sleep date (the morning you woke) means: "last night", or "night ending Thu, Dec 17". */
    fun night(woke: LocalDate, today: LocalDate = LocalDate.now(zone)): String = when (woke) {
        today -> "last night"
        today.minusDays(1) -> "night ending yesterday"
        else -> "night ending ${dayFmt.format(woke)}"
    }

    fun dayTime(sec: Long): String {
        val d = date(sec)
        return if (d == LocalDate.now(zone)) time(sec) else "${day(d)}, ${time(sec)}"
    }

    fun dayTime(t: LocalDateTime): String = dayTime(t.atZone(zone).toEpochSecond())

    /** A time of day given as minutes after midnight, in the phone's 12 or 24 hour style. */
    fun minutes(m: Int): String = time.format(LocalTime.of(m / 60 % 24, m % 60))

    fun ago(sec: Long): String {
        if (sec <= 0) return "Never"
        val m = (System.currentTimeMillis() / 1000 - sec) / 60
        return when {
            m < 1 -> "Just now"
            m < 60 -> "$m min ago"
            m < 24 * 60 -> "${m / 60} h ago"
            else -> dayTime(sec)
        }
    }

    fun startOfToday(): Long = LocalDate.now(zone).atStartOfDay(zone).toEpochSecond()

    fun quality(q: SignalQuality): String = when (q) {
        SignalQuality.GOOD -> "Good signal"
        SignalQuality.FAIR -> "Fair signal"
        SignalQuality.POOR -> "Poor signal"
    }

    /** "6 h 3 min", or "41 min" under an hour. */
    fun duration(sec: Long): String {
        val m = (sec + 30) / 60
        return if (m < 60) "$m min" else "${m / 60} h ${m % 60} min"
    }

    fun bpm(v: Double?): String = v?.let { Math.round(it).toString() } ?: "–"
}
