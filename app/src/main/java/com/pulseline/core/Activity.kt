package com.pulseline.core

/**
 * Activity and event log from the band's a6b41005 channel.
 *
 * Exchange: write 00 -> band replies [00, count(3 bytes LE)]; write 01 -> band replies [01, 00]
 * then `count` data packets [02, seq(3 bytes LE), payload...]. Payloads join into one stream of
 * entries. Hilo then writes 07 to delete them; this app never does.
 *
 * Entry encoding (from captures):
 *   type with bit 7 set: [type, len, time(u32 LE), len-4 bytes]
 *   type 0x4X:           [type, time(u32 LE)]
 *   0xFF:                padding
 */
data class ActivityEntry(
    val type: Int,
    val timeSec: Long,
    val payload: ByteArray,
) {
    /** 16-bit little-endian values after the timestamp. */
    fun words(): List<Int> = (0 until payload.size / 2).map {
        (payload[2 * it].toInt() and 0xFF) or ((payload[2 * it + 1].toInt() and 0xFF) shl 8)
    }

    /**
     * Type 0x80 is a 10-minute summary whose 6 values always add up to 600 seconds. The entry's
     * time is the end of its 10 minutes. From the captures:
     *  - value 1: time not worn (600 while charging),
     *  - value 2: time asleep, as detected by the band (only ever non-zero at night),
     *  - values 3 to 5: time moving at increasing intensity,
     *  - value 6: time awake and still.
     */
    val summary: Summary?
        get() {
            if (type != TYPE_SUMMARY) return null
            val w = words()
            if (w.size != 6 || w.sum() != 600) return null
            return Summary(notWornSec = w[0], asleepSec = w[1], movingSec = w[2] + w[3] + w[4], stillSec = w[5])
        }

    data class Summary(val notWornSec: Int, val asleepSec: Int, val movingSec: Int, val stillSec: Int) {
        val worn: Boolean get() = notWornSec < 300
    }

    /**
     * Type 0x81 is also written every 10 minutes. Its first value is zero whenever the band
     * recorded no movement and reaches a few hundred while walking, so it is treated as the
     * number of steps in that 10 minutes. Confirmed: daily totals match Hilo's step count.
     */
    val steps: Int?
        get() = if (type == TYPE_STEPS) words().takeIf { it.size == 4 }?.get(0) else null

    val key: String get() = "$type:$timeSec:${payload.toHex("")}"

    override fun equals(other: Any?): Boolean = other is ActivityEntry && other.key == key
    override fun hashCode(): Int = key.hashCode()

    companion object {
        const val TYPE_SUMMARY = 0x80
        const val TYPE_STEPS = 0x81
    }
}

object ActivityParser {
    /** Times outside this window mean we lost alignment in the stream. */
    private const val MIN_TIME = 1_577_836_800L // 2020-01-01
    private const val MAX_TIME = 2_208_988_800L // 2040-01-01

    fun parseCountReply(v: ByteArray): Int? =
        if (v.size >= 4 && v[0].toInt() == 0x00) u24(v, 1) else null

    fun isDataPacket(v: ByteArray): Boolean = v.size >= 4 && v[0].toInt() == 0x02

    fun packetSeq(v: ByteArray): Int = u24(v, 1)

    fun parseStream(packetsInOrder: List<ByteArray>): List<ActivityEntry> {
        val out = java.io.ByteArrayOutputStream()
        for (p in packetsInOrder) if (isDataPacket(p)) out.write(p, 4, p.size - 4)
        return parse(out.toByteArray())
    }

    fun parse(b: ByteArray): List<ActivityEntry> {
        val entries = mutableListOf<ActivityEntry>()
        var i = 0
        while (i < b.size) {
            val t = b[i].toInt() and 0xFF
            val e = tryEntry(b, i)
            if (e != null) {
                entries += e.first
                i = e.second
            } else if (t == 0xFF) {
                i++
            } else {
                // Lost alignment: move forward one byte until an entry parses cleanly.
                i++
            }
        }
        return entries
    }

    private fun tryEntry(b: ByteArray, i: Int): Pair<ActivityEntry, Int>? {
        val t = b[i].toInt() and 0xFF
        if (t == 0xFF) return null
        if (t and 0x80 != 0) {
            if (i + 2 > b.size) return null
            val len = b[i + 1].toInt() and 0xFF
            if (len < 4 || i + 2 + len > b.size) return null
            val time = u32LE(b, i + 2)
            if (time !in MIN_TIME..MAX_TIME) return null
            return ActivityEntry(t, time, b.copyOfRange(i + 6, i + 2 + len)) to (i + 2 + len)
        }
        if (t and 0xF0 == 0x40) {
            if (i + 5 > b.size) return null
            val time = u32LE(b, i + 1)
            if (time !in MIN_TIME..MAX_TIME) return null
            return ActivityEntry(t, time, ByteArray(0)) to (i + 5)
        }
        return null
    }

    private fun u24(b: ByteArray, o: Int): Int =
        (b[o].toInt() and 0xFF) or ((b[o + 1].toInt() and 0xFF) shl 8) or ((b[o + 2].toInt() and 0xFF) shl 16)

    private fun u32LE(b: ByteArray, o: Int): Long =
        (b[o].toLong() and 0xFF) or ((b[o + 1].toLong() and 0xFF) shl 8) or
            ((b[o + 2].toLong() and 0xFF) shl 16) or ((b[o + 3].toLong() and 0xFF) shl 24)
}

/** A reading from the Hilo cuff: [diastolic, systolic, mean, pulse, flags]. */
data class CuffReading(
    val systolic: Int,
    val diastolic: Int,
    val mean: Int,
    val pulse: Int,
    val flags: Int,
) {
    val isPlausible: Boolean
        get() = flags == 0 && systolic in 60..260 && diastolic in 30..160 &&
            diastolic < systolic && pulse in 30..220

    companion object {
        fun parse(v: ByteArray): CuffReading? {
            if (v.size < 5) return null
            fun u(i: Int) = v[i].toInt() and 0xFF
            return CuffReading(systolic = u(1), diastolic = u(0), mean = u(2), pulse = u(3), flags = u(4))
        }
    }
}
