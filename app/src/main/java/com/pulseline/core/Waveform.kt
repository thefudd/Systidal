package com.pulseline.core

/**
 * One 30-second optical recording from the band.
 *
 * Layout (all big-endian):
 *   bytes 0..3   end time, Unix seconds
 *   bytes 4..9   header (meaning partly unknown; header byte 4, i.e. record byte 8, is 0x00
 *                for on-demand recordings and 0x01 or 0x02 for scheduled ones)
 *   bytes 10..   3000 signed 24-bit samples at 100 Hz, then a short trailer
 */
class WaveformRecord(val raw: ByteArray) {
    val endTimeSec: Long = readU32BE(raw, 0)
    val header: ByteArray = raw.copyOfRange(4, minOf(10, raw.size))
    val sampleCount: Int = if (raw.size >= HEADER + 3 * FULL_SAMPLES) FULL_SAMPLES
        else maxOf(0, (raw.size - HEADER) / 3)
    val isComplete: Boolean = sampleCount == FULL_SAMPLES
    val isOnDemand: Boolean = header.size > 4 && header[4].toInt() == 0x00

    /** Stable id: end time plus header and length, so duplicates from repeat downloads collapse. */
    val id: String = "${endTimeSec}_${header.toHex("")}_${raw.size}"

    fun samples(): DoubleArray {
        val out = DoubleArray(sampleCount)
        for (i in 0 until sampleCount) {
            val o = HEADER + 3 * i
            var v = ((raw[o].toInt() and 0xFF) shl 16) or
                ((raw[o + 1].toInt() and 0xFF) shl 8) or
                (raw[o + 2].toInt() and 0xFF)
            if (v >= 0x800000) v -= 0x1000000
            out[i] = v.toDouble()
        }
        return out
    }

    companion object {
        const val HEADER = 10
        const val FULL_SAMPLES = 3000
        /** Records shorter than this are treated as damaged. */
        const val MIN_VALID_BYTES = HEADER + 3 * FULL_SAMPLES

        fun readU32BE(b: ByteArray, o: Int): Long =
            if (b.size < o + 4) 0L else
                ((b[o].toLong() and 0xFF) shl 24) or ((b[o + 1].toLong() and 0xFF) shl 16) or
                    ((b[o + 2].toLong() and 0xFF) shl 8) or (b[o + 3].toLong() and 0xFF)
    }
}

/**
 * Rebuilds recordings from waveform notifications.
 *
 * Frame layout: byte 0 bit 7 = first frame of a recording; byte 0 bits 0..6 and byte 1 form a
 * 15-bit running sequence number; byte 2 = payload length; payload follows.
 * A sequence gap inside a recording marks it as damaged. Damaged recordings are kept as raw
 * bytes in [damaged] so they can still be exported; they are just not analysed.
 */
class WaveformAssembler {
    private var current: java.io.ByteArrayOutputStream? = null
    private var currentDamaged = false
    private var lastSeq = -1
    private val finished = mutableListOf<WaveformRecord>()
    private val damagedList = mutableListOf<ByteArray>()
    private val orphans = java.io.ByteArrayOutputStream()

    /** Recordings with missing frames or that were cut short, as received. */
    val damaged: List<ByteArray> get() = damagedList.toList()

    /** Frames that arrived without the start of their recording, joined in order. */
    val orphanBytes: ByteArray get() = orphans.toByteArray()
    var framesSeen = 0; private set
    var gaps = 0; private set
    val damagedCount: Int get() = damagedList.size

    fun onFrame(frame: ByteArray) {
        if (frame.size < 3) return
        framesSeen++
        val b0 = frame[0].toInt() and 0xFF
        val seq = ((b0 and 0x7F) shl 8) or (frame[1].toInt() and 0xFF)
        val len = frame[2].toInt() and 0xFF
        val payloadOk = len == frame.size - 3
        val start = (b0 and 0x80) != 0
        val contiguous = lastSeq < 0 || seq == ((lastSeq + 1) and 0x7FFF)
        if (!contiguous) gaps++
        lastSeq = seq

        if (start) {
            closeCurrent()
            current = java.io.ByteArrayOutputStream(9100)
            currentDamaged = !payloadOk
        } else {
            if (current == null) {
                if (payloadOk) orphans.write(frame, 3, len)
                return
            }
            if (!contiguous || !payloadOk) currentDamaged = true
        }
        if (payloadOk) current!!.write(frame, 3, len)
    }

    private fun closeCurrent() {
        val c = current ?: return
        current = null
        val bytes = c.toByteArray()
        if (!currentDamaged && bytes.size >= WaveformRecord.MIN_VALID_BYTES) {
            finished += WaveformRecord(bytes)
        } else if (bytes.isNotEmpty()) {
            damagedList += bytes
        }
    }

    /** Call when the stream has gone quiet. Returns all complete recordings received. */
    fun finish(): List<WaveformRecord> {
        closeCurrent()
        return finished.toList()
    }
}
