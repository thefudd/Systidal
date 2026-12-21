package com.pulseline.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

data class FoundDevice(val address: String, val name: String?, val rssi: Int?, val bonded: Boolean)

/** Lists paired devices and nearby Bluetooth LE devices so the user can pick the band and cuff. */
@SuppressLint("MissingPermission")
class Scanner(private val adapter: BluetoothAdapter) {
    private val _devices = MutableStateFlow<List<FoundDevice>>(emptyList())
    val devices: StateFlow<List<FoundDevice>> = _devices
    private val _scanning = MutableStateFlow(false)
    val scanning: StateFlow<Boolean> = _scanning

    private val callback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) = add(result)
        override fun onBatchScanResults(results: MutableList<ScanResult>) = results.forEach { add(it) }
        override fun onScanFailed(errorCode: Int) { _scanning.value = false }
    }

    private fun add(r: ScanResult) {
        val name = r.scanRecord?.deviceName ?: try { r.device.name } catch (_: SecurityException) { null }
        val d = FoundDevice(r.device.address, name, r.rssi, r.device.bondState == BluetoothDevice.BOND_BONDED)
        _devices.value = (_devices.value.filter { it.address != d.address } + d)
            .sortedWith(compareByDescending<FoundDevice> { it.name?.startsWith("AKTIIA", true) == true }
                .thenByDescending { it.rssi ?: -200 })
    }

    fun start() {
        val bonded = try { adapter.bondedDevices.orEmpty() } catch (_: SecurityException) { emptySet() }
        _devices.value = bonded
            .filter { it.type != BluetoothDevice.DEVICE_TYPE_CLASSIC }
            .map { FoundDevice(it.address, it.name, null, true) }
        val scanner = adapter.bluetoothLeScanner ?: return
        val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
        try {
            scanner.startScan(null, settings, callback)
            _scanning.value = true
        } catch (_: SecurityException) {
            _scanning.value = false
        }
    }

    fun stop() {
        try { adapter.bluetoothLeScanner?.stopScan(callback) } catch (_: Exception) {}
        _scanning.value = false
    }
}
