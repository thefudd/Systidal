package com.pulseline.core

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.temporal.ChronoUnit

/** One entry in the bundled blood pressure medication list. */
data class MedInfo(val name: String, val brands: List<String>, val type: String, val combination: Boolean) {
    val label: String get() = if (brands.isEmpty()) name else "$name (${brands.joinToString(", ")})"
}

object MedCatalog {
    /** Parses assets/bp_medications.csv. Lines starting with # are comments. */
    fun parse(csv: String): List<MedInfo> = csv.lineSequence()
        .map { it.trim() }
        .filter { it.isNotEmpty() && !it.startsWith("#") && !it.startsWith("name,") }
        .mapNotNull { line ->
            val f = line.split(',')
            if (f.size < 4 || f[0].isBlank()) null
            else MedInfo(f[0].trim(), f[1].split(';').map { it.trim() }.filter { it.isNotEmpty() }, f[2].trim(), f[3].trim() == "yes")
        }
        .toList()

    /** Types in the list, single medicines first, for picking a type by hand. */
    fun types(list: List<MedInfo>): List<String> =
        list.filter { !it.combination }.map { it.type }.distinct() + "Combination pill" + "Other"

    /**
     * Matches by generic or brand name. Names that start with the query come first, then names
     * containing a word that starts with it, then anything containing it. Single medicines rank
     * ahead of combination pills within each group.
     */
    fun search(list: List<MedInfo>, query: String, limit: Int = 6): List<MedInfo> {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return emptyList()
        fun names(m: MedInfo) = (listOf(m.name) + m.brands).map { it.lowercase() }
        fun rank(m: MedInfo): Int? {
            val n = names(m)
            return when {
                n.any { it.startsWith(q) } -> 0
                n.any { name -> name.split(' ', '/', '-', '(').any { it.startsWith(q) } } -> 1
                n.any { it.contains(q) } -> 2
                else -> null
            }
        }
        return list.mapNotNull { m -> rank(m)?.let { it to m } }
            .sortedWith(compareBy({ it.first }, { it.second.combination }, { it.second.name.length }))
            .take(limit)
            .map { it.second }
    }

    fun find(list: List<MedInfo>, name: String): MedInfo? {
        val n = name.trim().lowercase()
        return list.firstOrNull { m -> m.name.lowercase() == n || m.brands.any { it.lowercase() == n } }
    }
}

enum class Frequency(val label: String) {
    DAILY("Daily"),
    WEEKLY("Weekly"),
    EVERY_N_DAYS("Every few days"),
    MONTHLY("Monthly"),
    AS_NEEDED("As needed"),
}

/**
 * A medication and when to take it. Times are minutes after midnight in local time.
 * [weekdays] uses 1 = Monday … 7 = Sunday. [monthDay] past the end of a short month means
 * that month's last day.
 */
data class Medication(
    val id: String,
    val name: String,
    val type: String = "",
    val dose: String = "",
    val frequency: Frequency = Frequency.DAILY,
    val times: List<Int> = listOf(8 * 60),
    val weekdays: Set<Int> = setOf(1),
    val intervalDays: Int = 2,
    val monthDay: Int = 1,
    val startDate: LocalDate = LocalDate.now(),
    val remind: Boolean = true,
    val notes: String = "",
) {
    val scheduled: Boolean get() = frequency != Frequency.AS_NEEDED && times.isNotEmpty()
}

enum class DoseStatus { TAKEN, SKIPPED }

/**
 * A logged dose. [scheduledAt] is the local time it was due, or null for an as-needed dose.
 * The name and dose are copied in so the history still reads correctly if the medication is
 * later renamed or deleted.
 */
data class DoseLog(
    val medId: String,
    val medName: String,
    val dose: String,
    val scheduledAt: LocalDateTime?,
    val loggedAt: LocalDateTime,
    val status: DoseStatus,
)

object Schedule {
    /** Whether [med] is due on [date] at all. */
    fun isDoseDay(med: Medication, date: LocalDate): Boolean {
        if (!med.scheduled || date.isBefore(med.startDate)) return false
        return when (med.frequency) {
            Frequency.DAILY -> true
            Frequency.WEEKLY -> date.dayOfWeek.value in med.weekdays
            Frequency.EVERY_N_DAYS -> ChronoUnit.DAYS.between(med.startDate, date) % med.intervalDays.coerceAtLeast(1) == 0L
            Frequency.MONTHLY -> date.dayOfMonth == med.monthDay.coerceIn(1, 31).coerceAtMost(date.lengthOfMonth())
            Frequency.AS_NEEDED -> false
        }
    }

    /** The doses due on [date], in time order. */
    fun dosesOn(med: Medication, date: LocalDate): List<LocalDateTime> =
        if (!isDoseDay(med, date)) emptyList()
        else med.times.distinct().sorted().map { date.atTime(LocalTime.of(it / 60 % 24, it % 60)) }

    /** The first dose strictly after [after], looking up to ~13 months ahead. */
    fun next(med: Medication, after: LocalDateTime): LocalDateTime? {
        if (!med.scheduled) return null
        var d = after.toLocalDate()
        repeat(400) {
            dosesOn(med, d).firstOrNull { it.isAfter(after) }?.let { return it }
            d = d.plusDays(1)
        }
        return null
    }

    /** Doses due after [after], up to and including [until]. Looks back a week at most. */
    fun dueBetween(med: Medication, after: LocalDateTime, until: LocalDateTime): List<LocalDateTime> {
        val from = maxOf(after, until.minusDays(7))
        return generateSequence(from.toLocalDate()) { it.plusDays(1) }
            .takeWhile { !it.isAfter(until.toLocalDate()) }
            .flatMap { dosesOn(med, it) }
            .filter { it.isAfter(from) && !it.isAfter(until) }
            .toList()
    }

    /** Minutes between reminders for a dose that hasn't been marked taken or skipped. */
    const val FOLLOW_UP_MIN = 60L
    /** Reminders for a dose stop this many hours after it was due. */
    const val FOLLOW_UP_HOURS = 12L

    /**
     * When to remind again about the dose due at [due] if it still isn't marked by then: an hour
     * after [now]. Null once that would be at or after the medication's next dose (its own reminder
     * takes over) or more than [FOLLOW_UP_HOURS] after [due].
     */
    fun followUp(med: Medication, due: LocalDateTime, now: LocalDateTime): LocalDateTime? {
        val at = now.plusMinutes(FOLLOW_UP_MIN)
        if (at.isAfter(due.plusHours(FOLLOW_UP_HOURS))) return null
        val next = next(med, due)
        return if (next != null && !at.isBefore(next)) null else at
    }

    /** Whether [a] and [b] remind at the same times, whatever else about them changed. */
    fun sameReminders(a: Medication, b: Medication): Boolean =
        a == b.copy(name = a.name, type = a.type, dose = a.dose, notes = a.notes)

    /** A short description such as "Daily at 8:00 AM and 8:00 PM" (times formatted by [fmt]). */
    fun describe(med: Medication, fmt: (Int) -> String): String {
        val at = med.times.distinct().sorted().map(fmt).let { t ->
            when (t.size) { 0 -> ""; 1 -> t[0]; else -> t.dropLast(1).joinToString(", ") + " and " + t.last() }
        }
        val days = DayOfWeek.entries.filter { it.value in med.weekdays }
        return when (med.frequency) {
            Frequency.DAILY -> "Daily at $at"
            Frequency.WEEKLY -> when {
                days.size == 7 -> "Daily at $at"
                days.map { it.value }.toSet() == setOf(1, 2, 3, 4, 5) -> "Weekdays at $at"
                else -> "Every ${days.joinToString(", ") { it.name.lowercase().replaceFirstChar(Char::uppercase).take(3) }} at $at"
            }
            Frequency.EVERY_N_DAYS -> "Every ${med.intervalDays} days at $at"
            Frequency.MONTHLY -> "Monthly on the ${ordinal(med.monthDay)} at $at"
            Frequency.AS_NEEDED -> "As needed"
        }
    }

    fun ordinal(n: Int): String {
        val suffix = if (n % 100 in 11..13) "th" else when (n % 10) { 1 -> "st"; 2 -> "nd"; 3 -> "rd"; else -> "th" }
        return "$n$suffix"
    }
}
