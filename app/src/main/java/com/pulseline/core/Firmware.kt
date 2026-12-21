package com.pulseline.core

/**
 * The band's firmware version, as reported in Device Information (0x2A26), e.g. "G1-3.0.0-g634d2e05".
 * Every part of Pulseline's band protocol was worked out and checked on [TESTED].
 */
object Firmware {
    const val TESTED = "G1-3.0.0-g634d2e05"

    enum class Status(val label: String) {
        TESTED("Tested with Pulseline"),
        SAME_RELEASE("Same release, different build"),
        NEWER("Newer than tested"),
        OLDER("Older than tested"),
        UNKNOWN("Not recognised"),
    }

    data class Version(val major: Int, val minor: Int, val patch: Int, val build: String) : Comparable<Version> {
        override fun compareTo(other: Version) = compareValuesBy(this, other, { it.major }, { it.minor }, { it.patch })
        override fun toString() = "$major.$minor.$patch"
    }

    private val pattern = Regex("""^[A-Za-z0-9]+-(\d+)\.(\d+)\.(\d+)(?:-(\S+))?$""")

    fun parse(v: String?): Version? {
        val m = pattern.find(v?.trim() ?: return null) ?: return null
        val (a, b, c) = m.destructured
        return Version(a.toInt(), b.toInt(), c.toInt(), m.groupValues[4])
    }

    fun status(v: String?): Status {
        if (v?.trim() == TESTED) return Status.TESTED
        val mine = parse(v) ?: return Status.UNKNOWN
        val tested = parse(TESTED)!!
        return when {
            mine.compareTo(tested) == 0 -> Status.SAME_RELEASE
            mine > tested -> Status.NEWER
            else -> Status.OLDER
        }
    }
}
