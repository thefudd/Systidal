package com.pulseline.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.content.Context
import android.os.Build
import com.pulseline.core.NotificationChannels
import com.pulseline.core.OpKey
import com.pulseline.core.OpKind
import com.pulseline.core.OpResult
import com.pulseline.core.Protocol
import com.pulseline.core.ReplyMatcher
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * Coroutine wrapper around BluetoothGatt. Android allows only one GATT operation at a time per
 * connection, so every read and write goes through a single lock and waits for its callback.
 * Permissions are checked by the caller before anything here runs.
 */
@SuppressLint("MissingPermission")
class GattClient(
    private val context: Context,
    val device: BluetoothDevice,
    private val log: (String) -> Unit,
    /** Receives every byte exchanged, before decoding: (event, characteristic, value). */
    private val raw: (String, UUID?, ByteArray?) -> Unit = { _, _, _ -> },
) {
    enum class State { DISCONNECTED, CONNECTING, CONNECTED }

    private val _state = MutableStateFlow(State.DISCONNECTED)
    val state: StateFlow<State> = _state

    /** One connection attempt. Its callbacks count only while it is the current one. */
    private inner class Session : BluetoothGattCallback() {
        val connected = CompletableDeferred<Boolean>()

        private val isCurrent get() = session === this

        private fun reply(key: OpKey, result: OpResult) {
            if (isCurrent) replies.reply(key, result)
        }

        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            if (!isCurrent) {
                release(g)
                return
            }
            raw(if (newState == BluetoothProfile.STATE_CONNECTED) "connected" else "disconnected", null, byteArrayOf(status.toByte()))
            if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                connected.complete(true)
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                log("${device.address}: disconnected (status $status)")
                end(this)
                g.close()
            }
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) =
            reply(OpKey(OpKind.DISCOVER), OpResult(status))

        override fun onMtuChanged(g: BluetoothGatt, mtu: Int, status: Int) {
            log("${device.address}: MTU $mtu")
            reply(OpKey(OpKind.MTU), OpResult(status))
        }

        override fun onCharacteristicRead(
            g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray, status: Int,
        ) = reply(OpKey(OpKind.READ, c.uuid), OpResult(status, value))

        @Deprecated("Used below Android 13")
        override fun onCharacteristicRead(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                @Suppress("DEPRECATION")
                reply(OpKey(OpKind.READ, c.uuid), OpResult(status, c.value))
            }
        }

        override fun onCharacteristicWrite(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) =
            reply(OpKey(OpKind.WRITE, c.uuid), OpResult(status))

        override fun onDescriptorWrite(g: BluetoothGatt, d: BluetoothGattDescriptor, status: Int) =
            reply(OpKey(OpKind.SUBSCRIBE, d.characteristic.uuid), OpResult(status))

        override fun onCharacteristicChanged(
            g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray,
        ) {
            if (isCurrent) dispatch(c.uuid, value)
        }

        @Deprecated("Used below Android 13")
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                @Suppress("DEPRECATION")
                val v = c.value ?: return
                if (isCurrent) dispatch(c.uuid, v.copyOf())
            }
        }
    }

    @Volatile private var gatt: BluetoothGatt? = null
    @Volatile private var session: Session? = null
    private val opLock = Mutex()
    private val replies = ReplyMatcher()
    private val channels = NotificationChannels()

    /** Called for every notification, after channel listeners. */
    @Volatile var onNotification: ((UUID, ByteArray) -> Unit)? = null

    /** Connected, and not left waiting for a reply that never came. If false, call [connect]. */
    val ready: Boolean get() = _state.value == State.CONNECTED && gatt != null && !replies.stuck

    private fun dispatch(uuid: UUID, value: ByteArray) {
        raw("notify", uuid, value)
        channels.dispatch(uuid, value)
        onNotification?.invoke(uuid, value)
    }

    suspend fun connect(): Boolean {
        if (ready) return true
        if (gatt != null) {
            if (replies.stuck) log("${device.address}: a request went unanswered, reconnecting")
            close()
        }
        val s = Session()
        session = s // before connecting: the first callback can come before connectGatt returns
        _state.value = State.CONNECTING
        var done = false
        try {
            log("${device.address}: connecting")
            @Suppress("DEPRECATION") // its replacement only exists on Android 17 and later
            val g = device.connectGatt(context, false, s, BluetoothDevice.TRANSPORT_LE) ?: return false
            val current = synchronized(this) { (session === s).also { if (it) gatt = g } }
            if (!current) { // closed or lost meanwhile
                release(g)
                return false
            }
            val connected = withTimeoutOrNull(25.seconds) { s.connected.await() } ?: false
            if (!connected) {
                log("${device.address}: could not connect")
                return false
            }
            delay(400.milliseconds) // bonded devices often refresh the link right after connecting
            op(OpKey(OpKind.MTU)) { it.requestMtu(247) }
            val discovered = op(OpKey(OpKind.DISCOVER), 15.seconds) { it.discoverServices() }
            if (!discovered.ok) {
                log("${device.address}: service discovery failed (${discovered.status})")
                return false
            }
            done = synchronized(this) { (session === s).also { if (it) _state.value = State.CONNECTED } }
            if (done) log("${device.address}: connected, ${characteristics().size} characteristics")
            return done
        } finally {
            // Also reached when cancelled, so an abandoned attempt can't linger.
            if (!done) end(s)?.let { release(it) }
        }
    }

    fun close() {
        session?.let { s -> end(s)?.let { release(it) } }
    }

    /**
     * Marks [s] as over and stops everything waiting on it. Returns the connection to release, or
     * null if [s] was no longer the current one. The state changes first, so code whose wait ends
     * can see that the connection is gone.
     */
    private fun end(s: Session): BluetoothGatt? {
        val g = synchronized(this) {
            if (session !== s) return null
            session = null
            _state.value = State.DISCONNECTED
            gatt.also { gatt = null }
        }
        s.connected.complete(false)
        replies.reset()
        channels.closeAll()
        return g
    }

    private fun release(g: BluetoothGatt) {
        try { g.disconnect() } catch (_: SecurityException) {}
        try { g.close() } catch (_: SecurityException) {}
    }

    private suspend fun op(key: OpKey, timeout: Duration = 10.seconds, start: (BluetoothGatt) -> Boolean): OpResult =
        opLock.withLock {
            val g = gatt ?: return@withLock OpResult(OpResult.DISCONNECTED)
            replies.request(key, timeout) { try { start(g) } catch (_: SecurityException) { false } }
        }

    fun characteristics(): List<BluetoothGattCharacteristic> =
        gatt?.services?.flatMap { it.characteristics } ?: emptyList()

    fun find(uuid: UUID): BluetoothGattCharacteristic? = characteristics().firstOrNull { it.uuid == uuid }

    suspend fun read(uuid: UUID): ByteArray? {
        val c = find(uuid) ?: return null
        return read(c)
    }

    suspend fun read(c: BluetoothGattCharacteristic): ByteArray? {
        @Suppress("DEPRECATION")
        val r = op(OpKey(OpKind.READ, c.uuid)) { it.readCharacteristic(c) }
        raw(if (r.ok) "read" else "read-failed", c.uuid, r.value)
        return if (r.ok) r.value else null
    }

    suspend fun write(uuid: UUID, value: ByteArray): Boolean {
        val c = find(uuid) ?: return false
        val r = op(OpKey(OpKind.WRITE, uuid)) { g ->
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                g.writeCharacteristic(c, value, BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT) ==
                    BluetoothStatusCodes.SUCCESS
            } else {
                @Suppress("DEPRECATION")
                c.writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
                @Suppress("DEPRECATION")
                c.value = value
                @Suppress("DEPRECATION")
                g.writeCharacteristic(c)
            }
        }
        raw(if (r.ok) "write" else "write-failed", uuid, value)
        return r.ok
    }

    suspend fun setNotify(uuid: UUID, enable: Boolean): Boolean {
        val c = find(uuid) ?: return false
        return setNotify(c, enable)
    }

    suspend fun setNotify(c: BluetoothGattCharacteristic, enable: Boolean): Boolean {
        val g = gatt ?: return false
        try { g.setCharacteristicNotification(c, enable) } catch (_: SecurityException) { return false }
        val d = c.getDescriptor(Protocol.CCCD) ?: return false
        val value = when {
            !enable -> BluetoothGattDescriptor.DISABLE_NOTIFICATION_VALUE
            c.properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY != 0 ->
                BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
            else -> BluetoothGattDescriptor.ENABLE_INDICATION_VALUE
        }
        val r = op(OpKey(OpKind.SUBSCRIBE, c.uuid)) { gg ->
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                gg.writeDescriptor(d, value) == BluetoothStatusCodes.SUCCESS
            } else {
                @Suppress("DEPRECATION")
                d.value = value
                @Suppress("DEPRECATION")
                gg.writeDescriptor(d)
            }
        }
        raw((if (enable) "subscribe" else "unsubscribe") + (if (r.ok) "" else "-failed"), c.uuid, value)
        return r.ok
    }

    /** Register before enabling notifications so nothing is missed. Closes when the connection ends. */
    fun listen(uuid: UUID): Channel<ByteArray> = channels.listen(uuid)

    fun stopListening(uuid: UUID, ch: Channel<ByteArray>) = channels.stop(uuid, ch)
}
