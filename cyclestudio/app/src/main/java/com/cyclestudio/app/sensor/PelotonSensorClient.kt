package com.cyclestudio.app.sensor

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Binder
import android.os.IBinder
import android.os.Parcel
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

enum class ConnectionStatus {
    CONNECTING,
    CONNECTED,
    SIMULATOR,
    ERROR
}

data class TelemetrySnapshot(
    val status: ConnectionStatus = ConnectionStatus.CONNECTING,
    val statusMessage: String = "Binding to AffernetService...",
    val cadenceRpm: Int = 0,
    val resistance: Int = 0,
    val preciseResistance: Float = 0f,
    val rawAdValue: Int = 0,
    val v1Resistance: Float = Float.NaN,
    val watts: Float = 0f,
    val speedMph: Float = 0f,
    val totalKj: Float = 0f,
    val elapsedSec: Long = 0L,
    val packetCount: Long = 0L,
    val packetsPerSec: Float = 0f,
    val fwVersion: String = "",
    val lastRawSummary: String = "Waiting for packets..."
)

class PelotonSensorClient(private val context: Context) {
    companion object {
        private const val TAG = "PelotonSensorClient"
        private const val SERVICE_PACKAGE = "com.onepeloton.affernetservice"
        private const val SERVICE_ACTION_V1 = "com.onepeloton.affernetservice.IV1Interface"
        private const val CALLBACK_DESCRIPTOR = "com.onepeloton.affernetservice.IV1Callback"
        private const val TX_REGISTER_CALLBACK = 1
        private const val TX_UNREGISTER_CALLBACK = 2
        private const val CLIENT_NAME = "CycleStudio"
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow(TelemetrySnapshot())
    val state: StateFlow<TelemetrySnapshot> = _state.asStateFlow()

    private var serviceBinder: IBinder? = null
    private var isBound = false
    private var isRegistered = false
    private var simulatorJob: Job? = null

    private val resistanceWindow = ArrayDeque<Int>(3)
    private var filteredPreciseRes = Float.NaN
    private var prevFilteredRes = Float.NaN
    private var smoothResVel = 0f
    private var lastPacketTimeNs = 0L
    private var packetCounter = 0L
    private var totalJoules = 0.0
    private var rideStartMs = 0L
    private var rateWindowStartMs = System.currentTimeMillis()
    private var rateWindowPackets = 0
    private var currentHz = 0f

    private val callbackBinder = object : Binder() {
        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            return when (code) {
                1 -> { // onSensorDataChange
                    try {
                        data.enforceInterface(CALLBACK_DESCRIPTOR)
                        val hasData = data.readInt()
                        if (hasData != 0) {
                            val bikeData = BikeData.CREATOR.createFromParcel(data)
                            handleBikeData(bikeData)
                        }
                        reply?.writeNoException()
                        true
                    } catch (e: Exception) {
                        Log.e(TAG, "Error handling sensor packet", e)
                        _state.value = _state.value.copy(
                            lastRawSummary = "Parse error: ${e.message}"
                        )
                        true
                    }
                }
                2 -> { // onSensorError
                    try {
                        data.enforceInterface(CALLBACK_DESCRIPTOR)
                        val errorCode = data.readLong()
                        Log.w(TAG, "Peloton sensor error: $errorCode")
                        _state.value = _state.value.copy(
                            lastRawSummary = "Sensor error code: $errorCode"
                        )
                        reply?.writeNoException()
                    } catch (_: Exception) {
                    }
                    true
                }
                3 -> { // onCalibrationStatus
                    try {
                        data.enforceInterface(CALLBACK_DESCRIPTOR)
                        data.readInt()
                        data.readInt()
                        data.readLong()
                        reply?.writeNoException()
                    } catch (_: Exception) {
                    }
                    true
                }
                else -> super.onTransact(code, data, reply, flags)
            }
        }
    }

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            if (service == null) {
                _state.value = _state.value.copy(
                    status = ConnectionStatus.ERROR,
                    statusMessage = "Null binder from AffernetService"
                )
                return
            }
            serviceBinder = service
            registerCallback(service)
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            isRegistered = false
            serviceBinder = null
            if (simulatorJob == null) {
                _state.value = _state.value.copy(
                    status = ConnectionStatus.CONNECTING,
                    statusMessage = "AffernetService disconnected — reconnecting..."
                )
            }
        }

        override fun onBindingDied(name: ComponentName?) {
            isRegistered = false
            serviceBinder = null
            if (simulatorJob == null) {
                _state.value = _state.value.copy(
                    status = ConnectionStatus.ERROR,
                    statusMessage = "AffernetService binding died"
                )
            }
        }
    }

    fun start() {
        stopSimulator()
        bindToPeloton()
    }

    fun stop() {
        stopSimulator()
        unbindFromPeloton()
    }

    fun resetRideStats() {
        totalJoules = 0.0
        rideStartMs = 0L
        _state.value = _state.value.copy(totalKj = 0f, elapsedSec = 0L)
    }

    fun setSimulatorEnabled(enabled: Boolean) {
        if (enabled) {
            unbindFromPeloton()
            startSimulator()
        } else {
            stopSimulator()
            bindToPeloton()
        }
    }

    private fun bindToPeloton() {
        if (isBound) return
        _state.value = _state.value.copy(
            status = ConnectionStatus.CONNECTING,
            statusMessage = "Binding to com.onepeloton.affernetservice (IV1Interface)..."
        )
        try {
            val intent = Intent(SERVICE_ACTION_V1).apply {
                setPackage(SERVICE_PACKAGE)
            }
            val ok = context.bindService(intent, connection, Context.BIND_AUTO_CREATE)
            isBound = ok
            if (!ok) {
                _state.value = _state.value.copy(
                    status = ConnectionStatus.ERROR,
                    statusMessage = "bindService() returned false — AffernetService not found"
                )
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to bind AffernetService", e)
            _state.value = _state.value.copy(
                status = ConnectionStatus.ERROR,
                statusMessage = "Bind failed: ${e.javaClass.simpleName}: ${e.message}"
            )
        }
    }

    private fun unbindFromPeloton() {
        val binder = serviceBinder
        if (binder != null && isRegistered) {
            unregisterCallback(binder)
        }
        if (isBound) {
            try {
                context.unbindService(connection)
            } catch (_: Exception) {
            }
            isBound = false
        }
        serviceBinder = null
        isRegistered = false
    }

    private fun registerCallback(binder: IBinder) {
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        try {
            data.writeInterfaceToken(SERVICE_ACTION_V1)
            data.writeStrongBinder(callbackBinder)
            data.writeString(CLIENT_NAME)
            val ok = binder.transact(TX_REGISTER_CALLBACK, data, reply, 0)
            if (ok) {
                reply.readException()
                isRegistered = true
                _state.value = _state.value.copy(
                    status = ConnectionStatus.CONNECTED,
                    statusMessage = "Connected to Peloton AffernetService — spin pedals or turn knob"
                )
            } else {
                _state.value = _state.value.copy(
                    status = ConnectionStatus.ERROR,
                    statusMessage = "registerCallback transact() returned false"
                )
            }
        } catch (e: Exception) {
            Log.e(TAG, "registerCallback failed", e)
            _state.value = _state.value.copy(
                status = ConnectionStatus.ERROR,
                statusMessage = "registerCallback error: ${e.javaClass.simpleName}: ${e.message}"
            )
        } finally {
            data.recycle()
            reply.recycle()
        }
    }

    private fun unregisterCallback(binder: IBinder) {
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        try {
            data.writeInterfaceToken(SERVICE_ACTION_V1)
            data.writeStrongBinder(callbackBinder)
            data.writeString(CLIENT_NAME)
            binder.transact(TX_UNREGISTER_CALLBACK, data, reply, 0)
            reply.readException()
        } catch (_: Exception) {
        } finally {
            data.recycle()
            reply.recycle()
        }
    }

    private fun handleBikeData(bikeData: BikeData) {
        val nowMs = System.currentTimeMillis()
        val nowNs = System.nanoTime()

        packetCounter++
        rateWindowPackets++
        val elapsedRateMs = nowMs - rateWindowStartMs
        if (elapsedRateMs >= 1000L) {
            currentHz = rateWindowPackets * 1000f / elapsedRateMs
            rateWindowPackets = 0
            rateWindowStartMs = nowMs
        }

        // Symmetric median-of-3 spike filter for resistance (kills single-frame Hall sensor spikes in 33 ms)
        if (resistanceWindow.size >= 3) resistanceWindow.removeFirst()
        resistanceWindow.addLast(bikeData.currentResistance)
        val filteredResistance = if (resistanceWindow.size == 3) {
            val a = resistanceWindow[0]
            val b = resistanceWindow[1]
            val c = resistanceWindow[2]
            maxOf(minOf(a, b), minOf(maxOf(a, b), c))
        } else {
            bikeData.currentResistance
        }
        // Only use v1Resistance when it actively tracks currentResistance (within 1.5 pts);
        // on Original Bike models where v1Resistance stays 0.0f, use median-filtered currentResistance.
        val v1Valid = !bikeData.v1Resistance.isNaN() &&
            bikeData.v1Resistance in 0f..100f &&
            kotlin.math.abs(bikeData.v1Resistance - bikeData.currentResistance.toFloat()) <= 1.5f &&
            (bikeData.v1Resistance > 0f || bikeData.currentResistance == 0)
        val rawResF = if (v1Valid) bikeData.v1Resistance else filteredResistance.toFloat()

        // Adaptive One-Euro style filter on the 30 Hz stream:
        // - Holds rock-steady when knob sits on a +/-1 integer boundary (zero tremor!)
        // - Opens up immediately when rider twists quickly (crisp, fluid fractional curve!)
        val dtSensor = if (lastPacketTimeNs > 0L) {
            ((nowNs - lastPacketTimeNs) / 1_000_000_000f).coerceIn(0.01f, 0.25f)
        } else 0.033f
        val preciseRes = if (filteredPreciseRes.isNaN()) {
            filteredPreciseRes = rawResF
            prevFilteredRes = rawResF
            smoothResVel = 0f
            rawResF
        } else {
            val instVel = (rawResF - prevFilteredRes) / dtSensor
            prevFilteredRes = rawResF
            smoothResVel += (instVel - smoothResVel) * 0.35f
            val speed = kotlin.math.abs(smoothResVel)
            // Alpha smoothly adapts from 0.16 (dead calm, suppresses +/-1 flicker) up to 0.72 (fast twist!)
            val alpha = (0.16f + (speed / 28f) * 0.56f).coerceIn(0.16f, 0.72f)
            filteredPreciseRes += (rawResF - filteredPreciseRes) * alpha
            filteredPreciseRes
        }

        val watts = bikeData.watts.coerceAtLeast(0f)
        val rpm = bikeData.rpm.toInt().coerceAtLeast(0)

        if (lastPacketTimeNs > 0L && watts > 0f) {
            val dtSec = ((nowNs - lastPacketTimeNs) / 1_000_000_000.0).coerceIn(0.0, 2.0)
            totalJoules += watts * dtSec
        }
        lastPacketTimeNs = nowNs

        if (rpm > 0 && rideStartMs == 0L) {
            rideStartMs = nowMs
        }
        val elapsedSec = if (rideStartMs > 0L) (nowMs - rideStartMs) / 1000L else 0L

        val v1ResStr = if (bikeData.v1Resistance.isNaN()) "n/a" else String.format("%.1f", bikeData.v1Resistance)
        val warnStr = bikeData.parseWarning?.let { " | warn=$it" } ?: ""
        val rawSummary = "pkt#$packetCounter (${String.format("%.1f", currentHz)} Hz) | rpm=${bikeData.rpm} | pwr=${bikeData.powerCentiWatts} cW | res=${bikeData.currentResistance} (v1=$v1ResStr) | ad=${bikeData.adValue} | fw=${bikeData.fwVersion}$warnStr"

        _state.value = TelemetrySnapshot(
            status = ConnectionStatus.CONNECTED,
            statusMessage = "Connected to Peloton AffernetService",
            cadenceRpm = rpm,
            resistance = filteredResistance,
            preciseResistance = preciseRes,
            rawAdValue = bikeData.adValue,
            v1Resistance = bikeData.v1Resistance,
            watts = watts,
            speedMph = calculateSpeedMph(watts),
            totalKj = (totalJoules / 1000.0).toFloat(),
            elapsedSec = elapsedSec,
            packetCount = packetCounter,
            packetsPerSec = currentHz,
            fwVersion = bikeData.fwVersion ?: "",
            lastRawSummary = rawSummary
        )
    }

    private fun startSimulator() {
        stopSimulator()
        rideStartMs = System.currentTimeMillis()
        lastPacketTimeNs = System.nanoTime()
        simulatorJob = scope.launch {
            var t = 0.0
            while (isActive) {
                t += 0.25
                val rpm = (82 + 12 * sin(t * 0.45)).roundToInt()
                val resF = (44.0 + 8.0 * sin(t * 0.2)).toFloat()
                val res = resF.roundToInt()
                val watts = ((rpm * res) / 21.5f + 10f * sin(t * 0.3).toFloat()).coerceAtLeast(0f)
                packetCounter++
                totalJoules += watts * 0.25
                val elapsed = (System.currentTimeMillis() - rideStartMs) / 1000L
                _state.value = TelemetrySnapshot(
                    status = ConnectionStatus.SIMULATOR,
                    statusMessage = "Simulator mode active (tap LIVE BIKE to switch back)",
                    cadenceRpm = rpm,
                    resistance = res,
                    preciseResistance = resF,
                    rawAdValue = (resF * 30f).roundToInt(),
                    v1Resistance = resF,
                    watts = watts,
                    speedMph = calculateSpeedMph(watts),
                    totalKj = (totalJoules / 1000.0).toFloat(),
                    elapsedSec = elapsed,
                    packetCount = packetCounter,
                    packetsPerSec = 4.0f,
                    fwVersion = "SIM",
                    lastRawSummary = "SIMULATOR | pkt#$packetCounter | rpm=$rpm | watts=${watts.roundToInt()}W | res=$res"
                )
                delay(250)
            }
        }
    }

    private fun stopSimulator() {
        simulatorJob?.cancel()
        simulatorJob = null
    }

    private fun calculateSpeedMph(powerWatts: Float): Float {
        if (powerWatts < 0.1f) return 0f
        val r = sqrt(powerWatts.toDouble())
        val mph = if (powerWatts < 26f) {
            0.057 - 0.172 * r + 0.759 * r.pow(2) - 0.079 * r.pow(3)
        } else {
            -1.635 + 2.325 * r - 0.064 * r.pow(2) + 0.001 * r.pow(3)
        }
        return mph.toFloat().coerceAtLeast(0f)
    }
}
