package com.cyclestudio.app.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothGattServer
import android.bluetooth.BluetoothGattServerCallback
import android.bluetooth.BluetoothGattService
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.AdvertiseCallback
import android.bluetooth.le.AdvertiseData
import android.bluetooth.le.AdvertiseSettings
import android.content.Context
import android.os.ParcelUuid
import android.util.Log
import com.cyclestudio.app.sensor.TelemetrySnapshot
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID
import java.util.concurrent.CopyOnWriteArraySet
import kotlin.math.roundToInt

data class FtmsState(
    val isBroadcasting: Boolean = false,
    val connectedClients: Int = 0,
    val statusText: String = "BLE Smart-Trainer Cast: OFF"
)

/**
 * Broadcasts Peloton live telemetry over Bluetooth Low Energy using standard:
 *  - Fitness Machine Service (FTMS 0x1826) -> Indoor Bike Data (0x2AD2)
 *  - Cycling Power Service (CPS 0x1818) -> Cycling Power Measurement (0x2A63) with Watts + Crank Cadence
 * Properly chains asynchronous addService() calls, responds to CCCD descriptor reads/writes,
 * and splits the device name into ScanResponse so Apple Watch, MyWhoosh, Zwift & Garmin stay connected.
 */
@SuppressLint("MissingPermission")
class FtmsBroadcaster(private val context: Context) {
    companion object {
        private const val TAG = "FtmsBroadcaster"
        val FTMS_SERVICE_UUID: UUID = UUID.fromString("00001826-0000-1000-8000-00805f9b34fb")
        val FTMS_FEATURE_UUID: UUID = UUID.fromString("00002acc-0000-1000-8000-00805f9b34fb")
        val INDOOR_BIKE_DATA_UUID: UUID = UUID.fromString("00002ad2-0000-1000-8000-00805f9b34fb")

        val CPS_SERVICE_UUID: UUID = UUID.fromString("00001818-0000-1000-8000-00805f9b34fb")
        val CPS_MEASUREMENT_UUID: UUID = UUID.fromString("00002a63-0000-1000-8000-00805f9b34fb")
        val CPS_FEATURE_UUID: UUID = UUID.fromString("00002a65-0000-1000-8000-00805f9b34fb")
        val SENSOR_LOC_UUID: UUID = UUID.fromString("00002a5d-0000-1000-8000-00805f9b34fb")

        val CCCD_UUID: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
    }

    private val _state = MutableStateFlow(FtmsState())
    val state: StateFlow<FtmsState> = _state.asStateFlow()

    private var gattServer: BluetoothGattServer? = null
    private var indoorBikeChar: BluetoothGattCharacteristic? = null
    private var cpsMeasureChar: BluetoothGattCharacteristic? = null
    private var pendingCpsService: BluetoothGattService? = null
    private val connectedDevices = CopyOnWriteArraySet<BluetoothDevice>()
    private val ftmsSubscribed = CopyOnWriteArraySet<BluetoothDevice>()
    private val cpsSubscribed = CopyOnWriteArraySet<BluetoothDevice>()
    private var lastNotifyMs = 0L

    // Cumulative crank counters for Apple Watch CPS Cadence reporting (1/1024s ticks)
    private var crankRevsAccum = 0.0
    private var lastCrankEvent1024 = 0

    private fun manager(): BluetoothManager? =
        context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager

    fun start() {
        if (_state.value.isBroadcasting) return
        val mgr = manager()
        val adapter = mgr?.adapter
        if (adapter == null) {
            _state.value = FtmsState(false, 0, "Bluetooth adapter unavailable")
            return
        }
        if (!adapter.isEnabled) {
            runCatching { adapter.enable() }
            _state.value = FtmsState(false, 0, "Enabling Bluetooth — tap BLE Cast again in 2s...")
            return
        }
        if (adapter.bluetoothLeAdvertiser == null) {
            _state.value = FtmsState(false, 0, "BLE peripheral advertising unsupported on this adapter")
            return
        }

        runCatching { adapter.name = "CycleStudio Bike" }

        val server = mgr.openGattServer(context, gattServerCallback)
        if (server == null) {
            _state.value = FtmsState(false, 0, "Failed to open GATT server")
            return
        }
        gattServer = server

        // 1. Build FTMS Service (0x1826)
        val ftmsService = BluetoothGattService(FTMS_SERVICE_UUID, BluetoothGattService.SERVICE_TYPE_PRIMARY)
        val ftmsFeature = BluetoothGattCharacteristic(
            FTMS_FEATURE_UUID,
            BluetoothGattCharacteristic.PROPERTY_READ,
            BluetoothGattCharacteristic.PERMISSION_READ
        ).apply {
            value = byteArrayOf(0x82.toByte(), 0x40, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00)
        }
        val bikeData = BluetoothGattCharacteristic(
            INDOOR_BIKE_DATA_UUID,
            BluetoothGattCharacteristic.PROPERTY_NOTIFY,
            BluetoothGattCharacteristic.PERMISSION_READ
        ).apply {
            addDescriptor(
                BluetoothGattDescriptor(
                    CCCD_UUID,
                    BluetoothGattDescriptor.PERMISSION_READ or BluetoothGattDescriptor.PERMISSION_WRITE
                ).apply { value = BluetoothGattDescriptor.DISABLE_NOTIFICATION_VALUE }
            )
        }
        indoorBikeChar = bikeData
        ftmsService.addCharacteristic(ftmsFeature)
        ftmsService.addCharacteristic(bikeData)

        // 2. Build Cycling Power Service (0x1818) — queued cleanly after onServiceAdded(FTMS)!
        val cpsService = BluetoothGattService(CPS_SERVICE_UUID, BluetoothGattService.SERVICE_TYPE_PRIMARY)
        val cpsMeasure = BluetoothGattCharacteristic(
            CPS_MEASUREMENT_UUID,
            BluetoothGattCharacteristic.PROPERTY_NOTIFY,
            BluetoothGattCharacteristic.PERMISSION_READ
        ).apply {
            addDescriptor(
                BluetoothGattDescriptor(
                    CCCD_UUID,
                    BluetoothGattDescriptor.PERMISSION_READ or BluetoothGattDescriptor.PERMISSION_WRITE
                ).apply { value = BluetoothGattDescriptor.DISABLE_NOTIFICATION_VALUE }
            )
        }
        val cpsFeature = BluetoothGattCharacteristic(
            CPS_FEATURE_UUID,
            BluetoothGattCharacteristic.PROPERTY_READ,
            BluetoothGattCharacteristic.PERMISSION_READ
        ).apply {
            // Bit 3 = Crank Revolution Data Supported (lets Apple Watch read live RPM!)
            value = byteArrayOf(0x08, 0x00, 0x00, 0x00)
        }
        val sensorLoc = BluetoothGattCharacteristic(
            SENSOR_LOC_UUID,
            BluetoothGattCharacteristic.PROPERTY_READ,
            BluetoothGattCharacteristic.PERMISSION_READ
        ).apply { value = byteArrayOf(0x0D) } // Rear Hub
        cpsMeasureChar = cpsMeasure
        cpsService.addCharacteristic(cpsMeasure)
        cpsService.addCharacteristic(cpsFeature)
        cpsService.addCharacteristic(sensorLoc)
        pendingCpsService = cpsService

        _state.value = FtmsState(false, 0, "Starting BLE FTMS & Power broadcast...")
        server.addService(ftmsService)
    }

    private fun startBleAdvertising() {
        val advertiser = manager()?.adapter?.bluetoothLeAdvertiser ?: return
        val settings = AdvertiseSettings.Builder()
            .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY)
            .setConnectable(true)
            .setTimeout(0)
            .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_HIGH)
            .build()

        // Keep primary packet strictly under 31 bytes (UUIDs only); put device name in ScanResponse!
        val advData = AdvertiseData.Builder()
            .setIncludeDeviceName(false)
            .addServiceUuid(ParcelUuid(FTMS_SERVICE_UUID))
            .addServiceUuid(ParcelUuid(CPS_SERVICE_UUID))
            .build()
        val scanResponse = AdvertiseData.Builder()
            .setIncludeDeviceName(true)
            .build()

        runCatching {
            advertiser.startAdvertising(settings, advData, scanResponse, advertiseCallback)
        }.onFailure {
            Log.e(TAG, "Failed to start advertising", it)
            _state.value = FtmsState(false, 0, "BLE advertise error: ${it.message}")
        }
    }

    fun stop() {
        runCatching { manager()?.adapter?.bluetoothLeAdvertiser?.stopAdvertising(advertiseCallback) }
        runCatching { gattServer?.close() }
        gattServer = null
        pendingCpsService = null
        connectedDevices.clear()
        ftmsSubscribed.clear()
        cpsSubscribed.clear()
        _state.value = FtmsState(false, 0, "BLE Smart-Trainer Cast: OFF")
    }

    fun pushTelemetry(snap: TelemetrySnapshot) {
        if (!_state.value.isBroadcasting || connectedDevices.isEmpty()) return
        val now = System.currentTimeMillis()
        val dtMs = now - lastNotifyMs
        if (dtMs < 400L) return
        val dtSec = (dtMs.coerceIn(100L, 2000L)) / 1000.0
        lastNotifyMs = now

        val server = gattServer ?: return

        val flags = 0x0064
        val speedKphX100 = (snap.speedMph * 1.60934f * 100f).roundToInt().coerceIn(0, 65535)
        val cadenceX2 = (snap.cadenceRpm * 2).coerceIn(0, 65535)
        val resistance = snap.resistance.coerceIn(0, 100)
        val watts = snap.watts.roundToInt().coerceIn(0, 32767)

        val ftmsPayload = byteArrayOf(
            (flags and 0xFF).toByte(),
            ((flags ushr 8) and 0xFF).toByte(),
            (speedKphX100 and 0xFF).toByte(),
            ((speedKphX100 ushr 8) and 0xFF).toByte(),
            (cadenceX2 and 0xFF).toByte(),
            ((cadenceX2 ushr 8) and 0xFF).toByte(),
            (resistance and 0xFF).toByte(),
            ((resistance ushr 8) and 0xFF).toByte(),
            (watts and 0xFF).toByte(),
            ((watts ushr 8) and 0xFF).toByte()
        )

        // Update cumulative crank revolutions for CPS (0x2A63) -> Apple Watch Power + Cadence!
        val prevIntRevs = crankRevsAccum.toInt()
        if (snap.cadenceRpm > 0) {
            crankRevsAccum += (snap.cadenceRpm / 60.0) * dtSec
            if (crankRevsAccum.toInt() > prevIntRevs) {
                lastCrankEvent1024 = ((now * 1024L) / 1000L).toInt() and 0xFFFF
            }
        }
        val crankRevs16 = crankRevsAccum.toInt() and 0xFFFF
        val cpsFlags = 0x0020 // Bit 5 = Crank Revolution Data Present
        val cpsPayload = byteArrayOf(
            (cpsFlags and 0xFF).toByte(),
            ((cpsFlags ushr 8) and 0xFF).toByte(),
            (watts and 0xFF).toByte(),
            ((watts ushr 8) and 0xFF).toByte(),
            (crankRevs16 and 0xFF).toByte(),
            ((crankRevs16 ushr 8) and 0xFF).toByte(),
            (lastCrankEvent1024 and 0xFF).toByte(),
            ((lastCrankEvent1024 ushr 8) and 0xFF).toByte()
        )

        val ibChar = indoorBikeChar
        val cpChar = cpsMeasureChar
        val ftmsTargets = if (ftmsSubscribed.isNotEmpty()) ftmsSubscribed else connectedDevices
        val cpsTargets = if (cpsSubscribed.isNotEmpty()) cpsSubscribed else connectedDevices

        if (ibChar != null) {
            ibChar.value = ftmsPayload
            for (dev in ftmsTargets) {
                runCatching { server.notifyCharacteristicChanged(dev, ibChar, false) }
            }
        }
        if (cpChar != null) {
            cpChar.value = cpsPayload
            for (dev in cpsTargets) {
                runCatching { server.notifyCharacteristicChanged(dev, cpChar, false) }
            }
        }
    }

    private val advertiseCallback = object : AdvertiseCallback() {
        override fun onStartSuccess(settingsInEffect: AdvertiseSettings?) {
            _state.value = FtmsState(
                isBroadcasting = true,
                connectedClients = connectedDevices.size,
                statusText = "Broadcasting \"CycleStudio Bike\" (pair in Apple Watch Settings or Zwift/MyWhoosh)"
            )
        }

        override fun onStartFailure(errorCode: Int) {
            Log.e(TAG, "BLE advertise failed: $errorCode")
            _state.value = FtmsState(false, 0, "BLE Broadcast failed (code $errorCode)")
        }
    }

    private val gattServerCallback = object : BluetoothGattServerCallback() {
        override fun onServiceAdded(status: Int, service: BluetoothGattService) {
            Log.i(TAG, "onServiceAdded uuid=${service.uuid} status=$status")
            if (service.uuid == FTMS_SERVICE_UUID) {
                val cps = pendingCpsService
                pendingCpsService = null
                if (cps != null) {
                    gattServer?.addService(cps)
                } else {
                    startBleAdvertising()
                }
            } else if (service.uuid == CPS_SERVICE_UUID) {
                startBleAdvertising()
            }
        }

        override fun onConnectionStateChange(device: BluetoothDevice, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                connectedDevices.add(device)
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                connectedDevices.remove(device)
                ftmsSubscribed.remove(device)
                cpsSubscribed.remove(device)
            }
            _state.value = _state.value.copy(
                connectedClients = connectedDevices.size,
                statusText = if (connectedDevices.isEmpty()) {
                    "Broadcasting \"CycleStudio Bike\" (pair in Apple Watch Settings or Zwift/MyWhoosh)"
                } else {
                    "BLE Cast Active • ${connectedDevices.size} device(s) connected"
                }
            )
        }

        override fun onCharacteristicReadRequest(
            device: BluetoothDevice,
            requestId: Int,
            offset: Int,
            characteristic: BluetoothGattCharacteristic
        ) {
            gattServer?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, 0, characteristic.value)
        }

        override fun onDescriptorReadRequest(
            device: BluetoothDevice,
            requestId: Int,
            offset: Int,
            descriptor: BluetoothGattDescriptor
        ) {
            val valBytes = descriptor.value ?: BluetoothGattDescriptor.DISABLE_NOTIFICATION_VALUE
            gattServer?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, 0, valBytes)
        }

        override fun onDescriptorWriteRequest(
            device: BluetoothDevice,
            requestId: Int,
            descriptor: BluetoothGattDescriptor,
            preparedWrite: Boolean,
            responseNeeded: Boolean,
            offset: Int,
            value: ByteArray
        ) {
            descriptor.value = value
            val enabled = value.contentEquals(BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
            when (descriptor.characteristic?.uuid) {
                INDOOR_BIKE_DATA_UUID -> if (enabled) ftmsSubscribed.add(device) else ftmsSubscribed.remove(device)
                CPS_MEASUREMENT_UUID -> if (enabled) cpsSubscribed.add(device) else cpsSubscribed.remove(device)
            }
            if (responseNeeded) {
                gattServer?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, 0, value)
            }
        }
    }
}
