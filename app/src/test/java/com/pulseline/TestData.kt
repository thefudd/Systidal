package com.pulseline

import com.pulseline.core.ActivityEntry
import com.pulseline.core.ActivityParser
import com.pulseline.core.WaveformAssembler
import com.pulseline.core.WaveformRecord
import java.io.ByteArrayOutputStream
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.Random
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Made-up band and cuff messages in the same format as the real devices. Nothing here was measured
 * from a person. Everything is generated the same way each time, so tests know the right answers.
 */
object TestData {
    val zone: ZoneId = ZoneOffset.UTC

    fun hex(s: String) = ByteArray(s.length / 2) { s.substring(2 * it, 2 * it + 2).toInt(16).toByte() }

    // ---------- recordings ----------

    /** The heart rate each made-up recording is generated with. The last one also has movement. */
    val heartRates = listOf(56, 60, 64, 68, 72, 76, 66)
    val movementRecording = heartRates.lastIndex

    private const val FRAME_PAYLOAD = 241
    private val firstRecordingEnd = LocalDateTime.of(2026, 6, 2, 0, 0).toEpochSecond(ZoneOffset.UTC)

    /** One pulse: a main wave and a smaller second one. [phase] runs from 0 to 1 over the beat. */
    private fun pulse(phase: Double): Double {
        fun bump(at: Double, width: Double) = exp(-((phase - at) / width) * ((phase - at) / width))
        return bump(0.22, 0.09) + 0.25 * bump(0.48, 0.13)
    }

    private fun rawRecording(index: Int): ByteArray {
        val random = Random(1000L + index)
        val out = ByteArrayOutputStream()
        val end = firstRecordingEnd + index * 1800L
        for (shift in listOf(24, 16, 8, 0)) out.write((end shr shift).toInt() and 0xFF)
        out.write(byteArrayOf(0x00, 0x14, 0x00, 0x64, 0x01, 0x3f)) // scheduled recording
        var phase = 0.0
        var beatSec = 60.0 / heartRates[index]
        for (i in 0 until WaveformRecord.FULL_SAMPLES) {
            val t = i / 100.0
            phase += 0.01 / beatSec
            if (phase >= 1) {
                phase -= 1
                // Beats lengthen and shorten slightly with breathing.
                beatSec = 60.0 / heartRates[index] * (1 + 0.02 * sin(2 * PI * 0.25 * t) + 0.005 * random.nextGaussian())
            }
            // The sensor reads reflected light, so each pulse is a dip.
            var v = -80_000 - 20_000 * pulse(phase) + 3_000 * sin(2 * PI * 0.05 * t) + 100 * random.nextGaussian()
            if (index == movementRecording && t in 12.0..16.0) v += 150_000 * sin(2 * PI * 1.7 * t)
            val s = v.roundToInt()
            for (shift in listOf(16, 8, 0)) out.write((s shr shift) and 0xFF)
        }
        out.write(ByteArray(8)) // trailer
        return out.toByteArray()
    }

    /** A sync of seven recordings, split into numbered frames. The numbers wrap round partway. */
    private val frames: List<ByteArray> by lazy {
        var seq = 0x7FC0
        heartRates.indices.flatMap { r ->
            rawRecording(r).toList().chunked(FRAME_PAYLOAD).mapIndexed { i, part ->
                val first = if (i == 0) 0x80 else 0
                val head = byteArrayOf((first or (seq shr 8)).toByte(), seq.toByte(), part.size.toByte())
                seq = (seq + 1) and 0x7FFF
                head + part.toByteArray()
            }
        }
    }

    fun waveFrames(): List<ByteArray> = frames

    /** The sync's recordings, assembled as the app does. */
    fun recordings(): List<WaveformRecord> {
        val a = WaveformAssembler()
        waveFrames().forEach { a.onFrame(it) }
        return a.finish()
    }

    // ---------- activity ----------

    /** Three made-up days: June 1 to 3, 2026. */
    val firstDay: LocalDate = LocalDate.of(2026, 6, 1)

    private fun at(day: Int, hour: Int, minute: Int) = LocalDateTime.of(2026, 6, day, hour, minute).toEpochSecond(ZoneOffset.UTC)

    /** Night 1 is broken by 40 minutes awake. The last period is a nap, too short to be a night. */
    private val asleep = listOf(
        at(1, 23, 5) to at(2, 2, 0),
        at(2, 2, 40) to at(2, 5, 23),
        at(2, 22, 30) to at(3, 6, 41),
        at(3, 14, 0) to at(3, 14, 30),
    )
    private val charging = at(3, 18, 0) to at(3, 19, 0)

    private fun overlap(from: Long, to: Long, p: Pair<Long, Long>) = maxOf(0L, minOf(to, p.second) - maxOf(from, p.first)).toInt()

    /** The band's 10-minute entries: a morning walk (100 steps each) and an evening one (250 each). */
    private fun activityStream(): ByteArray {
        val out = ByteArrayOutputStream()
        fun entry(type: Int, time: Long, vararg words: Int) {
            out.write(type)
            out.write(4 + 2 * words.size)
            for (shift in listOf(0, 8, 16, 24)) out.write((time shr shift).toInt() and 0xFF)
            for (w in words) { out.write(w and 0xFF); out.write(w shr 8) }
        }
        var end = at(1, 0, 10)
        while (end <= at(4, 0, 0)) {
            val start = end - 600
            val sleep = asleep.sumOf { overlap(start, end, it) }
            val off = overlap(start, end, charging)
            val hour = LocalDateTime.ofEpochSecond(start, 0, ZoneOffset.UTC).hour
            val steps = when (hour) { 9 -> 100; 17 -> 250; else -> 0 }
            val moving = if (steps > 0) 240 else 0
            entry(ActivityEntry.TYPE_STEPS, end, steps, 0, 0, 0)
            entry(ActivityEntry.TYPE_SUMMARY, end, off, sleep, moving / 2, moving / 4, moving / 4, 600 - off - sleep - moving)
            entry(0x82, end, 0, 0, 0, 0, 0, 0, 0)
            if (hour == 12) out.write(0xFF) // padding
            end += 600
        }
        return out.toByteArray()
    }

    /** Everything sent on the activity channel, with the first three data packets sent twice. */
    fun activityPackets(): List<ByteArray> {
        val data = activityStream().toList().chunked(184).mapIndexed { i, part ->
            byteArrayOf(0x02, i.toByte(), (i shr 8).toByte(), 0) + part.toByteArray()
        }
        val count = byteArrayOf(0x00, data.size.toByte(), (data.size shr 8).toByte(), 0)
        return listOf(count, byteArrayOf(0x01, 0x00)) + data + data.take(3)
    }

    fun activity(): List<ActivityEntry> {
        val packets = activityPackets().filter { ActivityParser.isDataPacket(it) }
        return ActivityParser.parseStream(packets).toSet().toList()
    }
}
