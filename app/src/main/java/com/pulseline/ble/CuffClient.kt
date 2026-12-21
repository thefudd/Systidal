package com.pulseline.ble

import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGattCharacteristic
import android.content.Context
import com.pulseline.core.CuffReading
import com.pulseline.core.Protocol
import com.pulseline.core.nextOrNull
import com.pulseline.core.toHex
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID
import kotlin.time.Duration.Companion.seconds

/**
 * Talks to the Hilo cuff. Subscribing to its measurement channel makes it inflate and measure;
 * about 30 seconds later it sends [diastolic, systolic, mean, pulse, flags].
 */
class CuffClient(
    context: Context,
    device: BluetoothDevice,
    private val log: (String) -> Unit,
    raw: (String, UUID?, ByteArray?) -> Unit,
) {
    val gatt = GattClient(context, device, log, raw)

    /** Bytes of the last measurement message, exactly as received. */
    var lastRaw: ByteArray? = null
        private set

    var measurementUuid: UUID? = null
        private set

    var battery: Int? = null
        private set

    /** Connects and locates the measurement channel. [knownUuid] comes from a previous session. */
    suspend fun connect(knownUuid: UUID?): Boolean {
        if (!gatt.connect()) return false
        measurementUuid = locate(knownUuid)?.uuid
        battery = gatt.read(Protocol.BATTERY_LEVEL)?.firstOrNull()?.let { it.toInt() and 0xFF }
        if (measurementUuid == null) log("Cuff: measurement channel not found; see the GATT table in Devices")
        else log("Cuff: measurement channel $measurementUuid")
        return true
    }

    fun close() = gatt.close()

    private fun canNotify(c: BluetoothGattCharacteristic) =
        c.properties and (BluetoothGattCharacteristic.PROPERTY_NOTIFY or BluetoothGattCharacteristic.PROPERTY_INDICATE) != 0

    private fun locate(known: UUID?): BluetoothGattCharacteristic? {
        val all = gatt.characteristics()
        if (known != null) all.firstOrNull { it.uuid == known && canNotify(it) }?.let { return it }
        // On Android the instance id is the attribute handle; the capture shows the value at 0x20.
        all.firstOrNull { it.instanceId == Protocol.CUFF_MEASUREMENT_HANDLE && canNotify(it) }?.let { return it }
        val custom = all.filter { canNotify(it) && !Protocol.isStandard(it.uuid) }
        return custom.singleOrNull()
    }

    /** A readable list of the cuff's characteristics, for diagnostics. */
    fun describe(): String = gatt.characteristics().joinToString("\n") {
        "handle 0x%02x  %s  props 0x%02x".format(it.instanceId, it.uuid, it.properties)
    }

    /**
     * Starts inflation and waits for the reading. Returns null on timeout or failure.
     * Unsubscribing does not stop a measurement already under way: the cuff's own button does.
     */
    suspend fun startMeasurement(): Channel<ByteArray>? {
        val uuid = measurementUuid ?: return null
        val ch = gatt.listen(uuid)
        if (!gatt.setNotify(uuid, true)) {
            gatt.stopListening(uuid, ch)
            return null
        }
        log("Cuff: measuring")
        return ch
    }

    suspend fun awaitMeasurement(ch: Channel<ByteArray>): CuffReading? {
        val uuid = measurementUuid ?: return null
        lastRaw = null
        try {
            return withTimeoutOrNull(120.seconds) {
                var reading: CuffReading? = null
                while (reading == null) {
                    val v = ch.nextOrNull() ?: break // the cuff disconnected
                    log("Cuff: ${v.toHex()}")
                    lastRaw = v
                    reading = CuffReading.parse(v)
                }
                reading
            }
        } finally {
            withContext(NonCancellable) {
                gatt.setNotify(uuid, false)
                gatt.stopListening(uuid, ch)
            }
        }
    }
}
