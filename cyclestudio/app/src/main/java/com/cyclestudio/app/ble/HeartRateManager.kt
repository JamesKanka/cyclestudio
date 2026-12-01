package com.cyclestudio.app.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.ParcelUuid
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.UUID

data class DiscoveredHrDevice(
    val name: String,
    val address: String,
    val rssi: Int,
    val hasHrUuid: Boolean,
    val device: BluetoothDevice
)

data class HrState(
    val isScanning: Boolean = false,
    val isConnected: Boolean = false,
    val connectedName: String? = null,
    val bpm: Int = 0,
    val statusText: String = "No HR monitor connected",
    val discovered: List<DiscoveredHrDevice> = emptyList()
)

@SuppressLint("MissingPermission")
class HeartRateManager(private val context: Context) {
    companion object {
        private const val TAG = "HeartRateManager"
        val HR_SERVICE_UUID: UUID = UUID.fromString("0000180d-0000-1000-8000-00805f9b34fb")
        val HR_MEASUREMENT_UUID: UUID = UUID.fromString("00002a37-0000-1000-8000-00805f9b34fb")
        val CCCD_UUID: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow(HrState())
    val state: StateFlow<HrState> = _state.asStateFlow()

    private var gatt: BluetoothGatt? = null
    private var scanStopJob: Job? = null
    private var discoverJob: Job? = null
    private var retryJob: Job? = null
    private var pendingDevice: BluetoothDevice? = null
    private var retryCount = 0
    private var refreshedOnce = false
    private var manualDisconnect = false
    private var silentAutoConnect = false
    private val foundMap = linkedMapOf<String, DiscoveredHrDevice>()

    var onDeviceConnected: ((address: String, name: String) -> Unit)? = null

    private fun adapter(): BluetoothAdapter? {
        val mgr = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        return mgr?.adapter
    }

    fun startScan(includeAllNamed: Boolean = false) {
        val bt = adapter()
        if (bt == null) {
            _state.value = _state.value.copy(statusText = "Bluetooth hardware unavailable")
            return
        }
        if (!bt.isEnabled) {
            runCatching { bt.enable() }
            _state.value = _state.value.copy(statusText = "Enabling Bluetooth — tap Scan again in 2s...")
            return
        }
        val scanner = bt.bluetoothLeScanner
        if (scanner == null) {
            _state.value = _state.value.copy(statusText = "BLE scanner unavailable (turn Bluetooth ON)")
            return
        }

        stopScan()
        foundMap.clear()
        _state.value = _state.value.copy(
            isScanning = true,
            statusText = if (includeAllNamed) {
                "Scanning ALL nearby BLE devices..."
            } else {
                "Scanning for Bluetooth Heart Rate monitors..."
            },
            discovered = emptyList()
        )

        val filters = if (includeAllNamed) {
            emptyList()
        } else {
            listOf(ScanFilter.Builder().setServiceUuid(ParcelUuid(HR_SERVICE_UUID)).build())
        }
        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .build()

        runCatching {
            if (filters.isEmpty()) scanner.startScan(null, settings, scanCallback)
            else scanner.startScan(filters, settings, scanCallback)
        }.onFailure {
            Log.e(TAG, "Scan failed", it)
            _state.value = _state.value.copy(isScanning = false, statusText = "Scan error: ${it.message}")
            return
        }

        scanStopJob = scope.launch {
            delay(12_000L)
            stopScan()
        }
    }

    fun stopScan() {
        scanStopJob?.cancel()
        scanStopJob = null
        runCatching { adapter()?.bluetoothLeScanner?.stopScan(scanCallback) }
        if (_state.value.isScanning) {
            val count = foundMap.size
            _state.value = _state.value.copy(
                isScanning = false,
                statusText = if (_state.value.isConnected) {
                    "Connected to ${_state.value.connectedName}"
                } else if (count > 0) {
                    "Found $count BLE device(s) — tap one to connect"
                } else {
                    "No HR monitors found — try 'Scan All BLE' or start HeartCast on Watch + iPhone"
                }
            )
        }
    }

    fun connect(device: BluetoothDevice) {
        stopScan()
        manualDisconnect = false
        silentAutoConnect = false
        pendingDevice = device
        retryCount = 0
        refreshedOnce = false
        connectInternal(device, isRetry = false)
    }

    /** Quietly attempts to reconnect a rider's previously paired BLE HR monitor in the background. */
    fun tryAutoReconnect(address: String, savedName: String? = null) {
        if (address.isBlank() || _state.value.isConnected) return
        val bt = adapter() ?: return
        if (!bt.isEnabled) return
        val dev = runCatching { bt.getRemoteDevice(address) }.getOrNull() ?: return
        manualDisconnect = false
        silentAutoConnect = true
        pendingDevice = dev
        retryCount = 2 // Single gentle attempt — never nag if strap isn't being worn
        refreshedOnce = false
        runCatching {
            gatt?.disconnect()
            gatt?.close()
        }
        gatt = null
        val label = savedName?.takeIf { it.isNotBlank() } ?: dev.name ?: address
        _state.value = _state.value.copy(
            connectedName = label,
            statusText = "Auto-reconnecting to $label..."
        )
        gatt = runCatching {
            dev.connectGatt(context, false, gattCallback, BluetoothDevice.TRANSPORT_LE)
        }.getOrNull()
    }

    private fun connectInternal(device: BluetoothDevice, isRetry: Boolean) {
        discoverJob?.cancel()
        retryJob?.cancel()
        runCatching {
            gatt?.disconnect()
            gatt?.close()
        }
        gatt = null

        val devName = device.name?.takeIf { it.isNotBlank() } ?: device.address
        _state.value = _state.value.copy(
            statusText = if (isRetry) "Retrying connection to $devName..." else "Connecting to $devName...",
            connectedName = devName
        )
        gatt = runCatching {
            device.connectGatt(context, false, gattCallback, BluetoothDevice.TRANSPORT_LE)
        }.getOrNull()
    }

    fun disconnect() {
        manualDisconnect = true
        pendingDevice = null
        discoverJob?.cancel()
        retryJob?.cancel()
        runCatching {
            gatt?.disconnect()
            gatt?.close()
        }
        gatt = null
        _state.value = _state.value.copy(
            isConnected = false,
            connectedName = null,
            bpm = 0,
            statusText = "HR monitor disconnected"
        )
    }

    private fun refreshGattCache(g: BluetoothGatt) {
        runCatching {
            val m = g.javaClass.getMethod("refresh")
            m.invoke(g)
        }
    }

    private val scanCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            val dev = result.device ?: return
            val uuids = result.scanRecord?.serviceUuids.orEmpty()
            val hasHr = uuids.any { it.uuid == HR_SERVICE_UUID }
            val rawName = result.scanRecord?.deviceName ?: dev.name
            if (!hasHr && rawName.isNullOrBlank()) return
            val name = rawName?.takeIf { it.isNotBlank() } ?: "HR Monitor (${dev.address.takeLast(5)})"
            foundMap[dev.address] = DiscoveredHrDevice(name, dev.address, result.rssi, hasHr, dev)
            _state.value = _state.value.copy(
                discovered = foundMap.values.sortedWith(
                    compareByDescending<DiscoveredHrDevice> { it.hasHrUuid }.thenByDescending { it.rssi }
                )
            )
        }

        override fun onScanFailed(errorCode: Int) {
            _state.value = _state.value.copy(isScanning = false, statusText = "BLE scan failed (code $errorCode)")
        }
    }

    private val gattCallback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            Log.i(TAG, "GATT state change: status=$status newState=$newState")
            if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                retryCount = 0
                silentAutoConnect = false
                val name = gatt.device.name ?: _state.value.connectedName ?: gatt.device.address
                onDeviceConnected?.invoke(gatt.device.address, name)
                _state.value = _state.value.copy(
                    isConnected = true,
                    connectedName = name,
                    statusText = "Connected to $name — negotiating HR stream..."
                )
                // Critical for iOS CoreBluetooth (HeartCast): wait 650ms before discoverServices() so iOS doesn't drop GATT!
                discoverJob?.cancel()
                discoverJob = scope.launch {
                    delay(650L)
                    runCatching { gatt.discoverServices() }
                }
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                discoverJob?.cancel()
                runCatching { gatt.close() }
                this@HeartRateManager.gatt = null

                val target = pendingDevice
                if (!manualDisconnect && target != null && retryCount < 2) {
                    retryCount++
                    _state.value = _state.value.copy(
                        isConnected = false,
                        bpm = 0,
                        statusText = "Connection hiccup (code $status) — retrying ($retryCount/2)..."
                    )
                    retryJob?.cancel()
                    retryJob = scope.launch {
                        delay(850L)
                        if (!manualDisconnect && pendingDevice != null) {
                            connectInternal(target, isRetry = true)
                        }
                    }
                } else {
                    _state.value = _state.value.copy(
                        isConnected = false,
                        connectedName = null,
                        bpm = 0,
                        statusText = if (manualDisconnect) "HR monitor disconnected" else "Disconnected (code $status) — keep HeartCast open on iPhone"
                    )
                }
            }
        }

        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            if (status != BluetoothGatt.GATT_SUCCESS) {
                _state.value = _state.value.copy(statusText = "Service discovery error (code $status)")
                return
            }
            val service = gatt.getService(HR_SERVICE_UUID)
            if (service == null) {
                if (!refreshedOnce) {
                    // Flush stale Android GATT cache (common with iPhone rotating BLE MACs!)
                    refreshedOnce = true
                    refreshGattCache(gatt)
                    discoverJob?.cancel()
                    discoverJob = scope.launch {
                        delay(600L)
                        runCatching { gatt.discoverServices() }
                    }
                    return
                }
                _state.value = _state.value.copy(
                    statusText = "Connected, but no Heart Rate service found (is HeartCast workout started?)"
                )
                return
            }
            val char = service.getCharacteristic(HR_MEASUREMENT_UUID) ?: return
            gatt.setCharacteristicNotification(char, true)
            val cccd = char.getDescriptor(CCCD_UUID)
            if (cccd != null) {
                cccd.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                gatt.writeDescriptor(cccd)
            }
            val name = gatt.device.name ?: _state.value.connectedName ?: gatt.device.address
            _state.value = _state.value.copy(statusText = "Live BPM from $name")
        }

        @Deprecated("Deprecated in Android 13, used on Android 11 Peloton")
        override fun onCharacteristicChanged(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
            if (characteristic.uuid == HR_MEASUREMENT_UUID) {
                val bytes = characteristic.value ?: return
                if (bytes.size >= 2) {
                    val flags = bytes[0].toInt() and 0xFF
                    val is16Bit = (flags and 0x01) != 0
                    val bpm = if (is16Bit && bytes.size >= 3) {
                        (bytes[1].toInt() and 0xFF) or ((bytes[2].toInt() and 0xFF) shl 8)
                    } else {
                        bytes[1].toInt() and 0xFF
                    }
                    if (bpm in 30..240) {
                        _state.value = _state.value.copy(bpm = bpm, isConnected = true)
                    }
                }
            }
        }
    }
}
