package com.pulseline.ble

import android.bluetooth.BluetoothDevice
import android.content.Context
import com.pulseline.core.ActivityEntry
import com.pulseline.core.ActivityParser
import com.pulseline.core.Protocol
import com.pulseline.core.WaveformAssembler
import com.pulseline.core.WaveformRecord
import com.pulseline.core.nextOrNull
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

data class BandInfo(
    val battery: Int? = null,
    val firmware: String? = null,
    val pendingBlocks: Int? = null,
)

/**
 * Talks to the band. Every write it makes is one Hilo makes too:
 *  - subscribing to channels (which is how the band is asked to send data or start a recording),
 *  - 00 and 01 to the activity channel to ask for the activity log,
 *  - the current time to the clock channel,
 *  - "CA FE" and 07 to delete data, only when the caller asks and only after it is saved.
 */
class ActivityResult(
    val entries: List<ActivityEntry>,
    val packets: Int,
    val bandEmpty: Boolean,
    /** True when every packet the band announced arrived and was saved (or it had none). */
    val complete: Boolean,
)

/** Everything one waveform download produced, including what couldn't be decoded. */
class WaveformDownload(
    val records: List<WaveformRecord>,
    val damaged: List<ByteArray>,
    val orphanBytes: ByteArray,
    val framesSeen: Int,
    val gaps: Int,
) {
    /** True when every frame arrived in order and every recording came through whole. */
    val clean: Boolean get() = gaps == 0 && damaged.isEmpty() && orphanBytes.isEmpty()
}

class BandClient(
    context: Context,
    device: BluetoothDevice,
    private val log: (String) -> Unit,
    raw: (String, UUID?, ByteArray?) -> Unit,
    /** Called with whatever was received, even if the download is cancelled or fails. */
    private val onWaveforms: suspend (WaveformDownload) -> Unit,
    /**
     * Called with every activity packet received and what could be decoded from them.
     * Returns true only once the packets are safely on disk.
     */
    private val onActivity: suspend (List<ByteArray>, List<ActivityEntry>) -> Boolean,
) {
    val gatt = GattClient(context, device, log, raw)

    private val _info = MutableStateFlow(BandInfo())
    val info: StateFlow<BandInfo> = _info

    init {
        gatt.onNotification = { uuid, value ->
            when (uuid) {
                Protocol.PENDING -> Protocol.parsePending(value)?.let { p -> _info.value = _info.value.copy(pendingBlocks = p) }
                Protocol.BATTERY_LEVEL -> if (value.isNotEmpty()) _info.value = _info.value.copy(battery = value[0].toInt() and 0xFF)
            }
        }
    }

    suspend fun connect(): Boolean = gatt.connect()

    fun close() = gatt.close()

    suspend fun refreshInfo(): BandInfo {
        val battery = gatt.read(Protocol.BATTERY_LEVEL)?.firstOrNull()?.let { it.toInt() and 0xFF }
        val firmware = gatt.read(Protocol.FIRMWARE_REVISION)?.let { String(it, Charsets.US_ASCII).trim() }
        val pending = gatt.read(Protocol.PENDING)?.let { Protocol.parsePending(it) }
        val info = BandInfo(battery ?: _info.value.battery, firmware ?: _info.value.firmware, pending ?: _info.value.pendingBlocks)
        _info.value = info
        return info
    }

    /** How many waveform blocks the band is holding right now, or null if it couldn't be read. */
    suspend fun readPending(): Int? = gatt.read(Protocol.PENDING)?.let { Protocol.parsePending(it) }

    /**
     * Subscribing to the waveform channel makes the band stream every recording it is holding.
     * Recordings stay on the band afterwards because we do not send "CA FE".
     */
    suspend fun downloadWaveforms(
        firstFrameTimeout: Duration = 6.seconds,
        onFrames: (Int) -> Unit = {},
    ): List<WaveformRecord> {
        val ch = gatt.listen(Protocol.WAVEFORM)
        val asm = WaveformAssembler()
        try {
            if (!gatt.setNotify(Protocol.WAVEFORM, true)) {
                log("Band: could not subscribe to waveforms")
                return emptyList()
            }
            withTimeoutOrNull(240.seconds) {
                var first = true
                while (true) {
                    val frame = withTimeoutOrNull(if (first) firstFrameTimeout else 2_500.milliseconds) { ch.nextOrNull() } ?: break
                    first = false
                    asm.onFrame(frame)
                    onFrames(asm.framesSeen)
                }
            }
        } finally {
            withContext(NonCancellable) {
                gatt.setNotify(Protocol.WAVEFORM, false)
                gatt.stopListening(Protocol.WAVEFORM, ch)
                // Drain anything that arrived after the last receive, then save it all.
                while (true) asm.onFrame(ch.tryReceive().getOrNull() ?: break)
                val records = asm.finish()
                log("Band: ${asm.framesSeen} frames, ${records.size} recordings, ${asm.gaps} gaps, ${asm.damagedCount} damaged")
                onWaveforms(WaveformDownload(records, asm.damaged, asm.orphanBytes, asm.framesSeen, asm.gaps))
            }
        }
        return asm.finish()
    }

    /**
     * Asks for the activity log and saves it. When [clear] is true and every packet the band
     * announced arrived in order and is saved, sends 07 so the band deletes it.
     * [ActivityResult.bandEmpty] is true when the band holds no activity afterwards: either it had
     * none, or it confirmed the delete.
     */
    suspend fun downloadActivity(clear: Boolean = false): ActivityResult {
        val uuid = Protocol.ACTIVITY
        val ch = gatt.listen(uuid)
        val packets = mutableListOf<ByteArray>()
        var saved = false
        var cleared = false
        var expected = 0
        fun ordered() = packets.sortedBy { ActivityParser.packetSeq(it) }
        try {
            if (!gatt.setNotify(uuid, true)) return ActivityResult(emptyList(), 0, false, false)
            if (!gatt.write(uuid, Protocol.CMD_ACTIVITY_COUNT)) return ActivityResult(emptyList(), 0, false, false)
            var count: Int? = null
            withTimeoutOrNull(6.seconds) {
                while (count == null) count = ActivityParser.parseCountReply(ch.nextOrNull() ?: break)
            }
            expected = count ?: return ActivityResult(emptyList(), 0, false, false)
            log("Band: $expected activity packets waiting")
            if (expected == 0) return ActivityResult(emptyList(), 0, true, true)
            if (!gatt.write(uuid, Protocol.CMD_ACTIVITY_SEND)) return ActivityResult(emptyList(), 0, false, false)
            withTimeoutOrNull(120.seconds) {
                while (packets.size < expected) {
                    val v = withTimeoutOrNull(4.seconds) { ch.nextOrNull() } ?: break
                    if (ActivityParser.isDataPacket(v)) packets += v
                }
            }
            val entries = ActivityParser.parseStream(ordered())
            saved = onActivity(packets.toList(), entries)
            val complete = ordered().map { ActivityParser.packetSeq(it) } == (1..expected).toList()
            if (clear) {
                if (!complete || !saved) {
                    log("Band: activity not cleared (complete=$complete, saved=$saved); will retry next sync")
                } else if (gatt.write(uuid, Protocol.CMD_ACK_ACTIVITY)) {
                    // The band confirms by echoing 07.
                    cleared = withTimeoutOrNull(4.seconds) {
                        var v = ch.nextOrNull()
                        while (v != null && !(v.size == 1 && v[0].toInt() == 0x07)) v = ch.nextOrNull()
                        v != null
                    } ?: false
                    log("Band: activity ${if (cleared) "cleared" else "clear not confirmed"}")
                }
            }
            return ActivityResult(entries, packets.size, cleared, saved && packets.size >= expected)
        } finally {
            withContext(NonCancellable) {
                gatt.setNotify(uuid, false)
                gatt.stopListening(uuid, ch)
                while (true) {
                    val v = ch.tryReceive().getOrNull() ?: break
                    if (ActivityParser.isDataPacket(v)) packets += v
                }
                // If anything went wrong before saving, still keep what arrived.
                if (!saved && packets.isNotEmpty()) {
                    val kept = onActivity(packets.toList(), ActivityParser.parseStream(ordered()))
                    log("Band: ${packets.size} of $expected activity packets ${if (kept) "saved" else "could not be saved"} after an interruption")
                }
            }
        }
    }

    /** Sets the band's clock to the phone's time, as Hilo does at the start of each sync. */
    suspend fun setClock(): Boolean {
        val ok = gatt.write(Protocol.CLOCK, Protocol.clockMessage(System.currentTimeMillis() / 1000))
        log(if (ok) "Band: clock set" else "Band: clock could not be set")
        return ok
    }

    /**
     * Deletes the recordings the band has sent, only if its waiting count is still
     * [expectedPending]: a different count means a recording finished during the sync, and it
     * would be deleted without having been downloaded.
     */
    suspend fun clearWaveforms(expectedPending: Int): Boolean {
        val now = gatt.read(Protocol.PENDING)?.let { Protocol.parsePending(it) }
        if (now != expectedPending) {
            log("Band: recordings not cleared, waiting count changed ($expectedPending -> $now); will retry next sync")
            return false
        }
        if (!gatt.write(Protocol.WAVEFORM, Protocol.CMD_ACK_WAVEFORMS)) {
            log("Band: clear command failed")
            return false
        }
        delay(800.milliseconds) // the band updates its count about half a second later
        val after = gatt.read(Protocol.PENDING)?.let { Protocol.parsePending(it) }
        after?.let { a -> _info.value = _info.value.copy(pendingBlocks = a) }
        log("Band: recordings cleared, waiting count $expectedPending -> $after")
        return true
    }

    /**
     * Starts an on-demand recording. Subscribing to [trigger] starts it; the band reports
     * 01 (recording), sometimes 04 or 05 (likely a movement or contact warning), then 02 (done).
     * Returns the channel to pass to [awaitRecording], or null if the band refused.
     */
    suspend fun startRecording(trigger: UUID): kotlinx.coroutines.channels.Channel<ByteArray>? {
        val ch = gatt.listen(trigger)
        if (!gatt.setNotify(trigger, true)) {
            gatt.stopListening(trigger, ch)
            return null
        }
        return ch
    }

    /** Abandons a recording started with [startRecording]. */
    suspend fun cancelRecording(trigger: UUID, ch: kotlinx.coroutines.channels.Channel<ByteArray>) {
        withContext(NonCancellable) {
            gatt.setNotify(trigger, false)
            gatt.stopListening(trigger, ch)
        }
    }

    /** Waits for "done", then downloads the recording(s). Always unsubscribes the trigger. */
    suspend fun awaitRecording(
        trigger: UUID,
        ch: kotlinx.coroutines.channels.Channel<ByteArray>,
        onStatus: (Int) -> Unit,
    ): List<WaveformRecord>? {
        try {
            val done = withTimeoutOrNull(70.seconds) {
                var finished = false
                while (!finished) {
                    val v = ch.nextOrNull() ?: break // the band disconnected
                    if (v.isEmpty()) continue
                    val s = v[0].toInt() and 0xFF
                    onStatus(s)
                    finished = s == Protocol.TRIGGER_STATUS_DONE
                }
                finished
            } ?: false
            if (!done) {
                log("Band: recording did not finish")
                return null
            }
            return downloadWaveforms(firstFrameTimeout = 5.seconds)
        } finally {
            withContext(NonCancellable) {
                gatt.setNotify(trigger, false)
                gatt.stopListening(trigger, ch)
            }
        }
    }
}
