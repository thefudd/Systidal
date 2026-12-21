package com.pulseline.core

import java.util.UUID

/**
 * What we learned about the band and cuff from Bluetooth captures.
 *
 * Safety rules for this app:
 *  - [CMD_ACK_WAVEFORMS] ("CA FE") and [CMD_ACK_ACTIVITY] (07) make the band delete data. They are
 *    sent only when the user has turned on "Clear band after sync", and only after everything
 *    received is confirmed saved on the phone and nothing new arrived during the sync.
 *  - The clock is set with the same message Hilo sends at the start of every sync.
 *  - We never change the band's settings and never touch the firmware-update service.
 *  - Subscribing to the cuff's measurement channel makes the cuff inflate, so that only ever
 *    happens after the user taps a button.
 */
object Protocol {
    private fun sig(short: Int): UUID =
        UUID.fromString(String.format("%08x-0000-1000-8000-00805f9b34fb", short))

    val CCCD: UUID = sig(0x2902)

    // Standard services
    val BATTERY_LEVEL: UUID = sig(0x2A19)
    val FIRMWARE_REVISION: UUID = sig(0x2A26)

    // Band: on-demand recording triggers. Subscribing starts a ~30 s recording.
    val TRIGGER_CHECK: UUID = UUID.fromString("dd890004-bce5-4d8a-8af8-9b2125d125a5")
    val TRIGGER_PAIRED: UUID = UUID.fromString("dd890005-bce5-4d8a-8af8-9b2125d125a5")

    // Band: data service
    val WAVEFORM: UUID = UUID.fromString("a6b41002-003d-4e65-9208-08f4db958863")
    val PENDING: UUID = UUID.fromString("a6b41003-003d-4e65-9208-08f4db958863")
    val ACTIVITY: UUID = UUID.fromString("a6b41005-003d-4e65-9208-08f4db958863")

    // Band: clock. Hilo writes the current UTC time here at the start of each session.
    val CLOCK: UUID = UUID.fromString("a6b41030-003d-4e65-9208-08f4db958863")

    /**
     * [02, 00, year (2 bytes LE), month, day, hour, minute, second, weekday (Mon=1..Sun=7)], in UTC.
     * Matches all 12 clock writes Hilo made in the captures.
     */
    fun clockMessage(epochSec: Long): ByteArray {
        val t = java.time.Instant.ofEpochSecond(epochSec).atZone(java.time.ZoneOffset.UTC)
        return byteArrayOf(
            0x02, 0x00, (t.year and 0xFF).toByte(), (t.year shr 8).toByte(),
            t.monthValue.toByte(), t.dayOfMonth.toByte(), t.hour.toByte(), t.minute.toByte(),
            t.second.toByte(), t.dayOfWeek.value.toByte(),
        )
    }

    /** Makes the band delete the recordings it has sent. Only sent when clearing is turned on. */
    val CMD_ACK_WAVEFORMS = byteArrayOf(0xCA.toByte(), 0xFE.toByte())

    /** Activity channel commands. */
    val CMD_ACTIVITY_COUNT = byteArrayOf(0x00)
    val CMD_ACTIVITY_SEND = byteArrayOf(0x01)

    /** Makes the band delete the activity it has sent; the band echoes 07. Only sent when clearing is turned on. */
    val CMD_ACK_ACTIVITY = byteArrayOf(0x07)

    /** Status values sent on the trigger channels. */
    const val TRIGGER_STATUS_STARTED = 0x01
    const val TRIGGER_STATUS_DONE = 0x02

    /** Each scheduled recording is sent as this many waveform blocks (frames). */
    const val BLOCKS_PER_RECORDING = 38

    /** The cuff's measurement value lives at this attribute handle (seen in the capture). */
    const val CUFF_MEASUREMENT_HANDLE = 0x20

    fun isStandard(uuid: UUID): Boolean =
        uuid.toString().endsWith("-0000-1000-8000-00805f9b34fb")

    /** Pending count is a big-endian 16-bit number of waveform blocks. */
    fun parsePending(value: ByteArray): Int? =
        if (value.size >= 2) ((value[0].toInt() and 0xFF) shl 8) or (value[1].toInt() and 0xFF) else null

    /** Rough number of scheduled recordings waiting on the band. */
    fun recordingsWaiting(blocks: Int): Int =
        (blocks + BLOCKS_PER_RECORDING - 1) / BLOCKS_PER_RECORDING
}

fun ByteArray.toHex(sep: String = " "): String =
    joinToString(sep) { String.format("%02x", it.toInt() and 0xFF) }
