package com.cyclestudio.app.camera

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.ImageFormat
import android.graphics.Rect
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import androidx.core.content.ContextCompat
import java.util.concurrent.CopyOnWriteArraySet
import kotlin.math.abs

/**
 * Shared, reusable, privacy-first Arcade Motion Service for Peloton PLTN-RB1VQ.
 *
 * Any CycleStudio Arcade game (Paper Route, Neon Highway, Power Breaker, Grand Prix, etc.)
 * can register a [MotionListener] to receive:
 *  - [MotionListener.onLeanUpdate]: smoothed lean in [-1f (left) .. +1f (right)] + lock status
 *  - [MotionListener.onThrowGesture]: optional crisp hand-wave / toss gesture trigger
 *
 * Guarantees:
 *  - NEVER captures, stores, displays, or transmits any image or video.
 *  - Uses hardware face detection (ISP) + transient 160x120 Y-plane diff buffer only.
 *  - Automatically opens camera when first listener attaches and closes immediately when last leaves.
 */
object ArcadeMotionService {
    interface MotionListener {
        fun onLeanUpdate(leanNormalized: Float, trackingLocked: Boolean)
        fun onThrowGesture() {}
    }

    private val listeners = CopyOnWriteArraySet<MotionListener>()
    private var tracker: LeanSteeringTracker? = null

    @Volatile
    var airThrowEnabled: Boolean = true
        set(value) {
            field = value
            tracker?.airThrowEnabled = value
        }

    fun isRunning(): Boolean = tracker?.isRunning() == true

    fun start(context: Context, listener: MotionListener, enableAirThrow: Boolean = true): Boolean {
        airThrowEnabled = enableAirThrow
        listeners.add(listener)
        val existing = tracker
        if (existing != null && existing.isRunning()) {
            existing.airThrowEnabled = enableAirThrow
            return true
        }
        val t = LeanSteeringTracker(
            context = context.applicationContext,
            onLeanUpdate = { lean, locked ->
                for (l in listeners) l.onLeanUpdate(lean, locked)
            },
            onThrowGesture = {
                for (l in listeners) l.onThrowGesture()
            }
        ).apply {
            airThrowEnabled = enableAirThrow
        }
        val ok = t.start()
        if (ok) {
            tracker = t
        } else {
            listeners.remove(listener)
        }
        return ok
    }

    fun stop(listener: MotionListener) {
        listeners.remove(listener)
        if (listeners.isEmpty()) {
            tracker?.stop()
            tracker = null
        }
    }

    fun stopAll() {
        listeners.clear()
        tracker?.stop()
        tracker = null
    }

    fun recenter() {
        tracker?.recenter()
    }
}

/**
 * Privacy-first, zero-capture Camera2 Lean-to-Steer & Air-Throw tracker for Peloton PLTN-RB1VQ.
 *
 * - NEVER captures, stores, displays, or transmits any image or video.
 * - Uses the Peloton MediaTek ISP's hardware face detection (STATISTICS_FACE_DETECT_MODE)
 *   for near-0% CPU head-position tracking, with a lightweight transient luminance-centroid
 *   fallback if a face temporarily tilts out of angle.
 * - Optional Air-Throw detector monitors transient outer-flank / overhead arm motion bursts
 *   (excluding the central head/torso band so normal pedaling & leaning do not misfire).
 * - Emits only a single smoothed scalar lean value in [-1f (rider's left) .. +1f (rider's right)]
 *   and discrete throw gesture events.
 */
class LeanSteeringTracker(
    private val context: Context,
    private val onLeanUpdate: (leanNormalized: Float, trackingLocked: Boolean) -> Unit,
    private val onThrowGesture: (() -> Unit)? = null
) {
    companion object {
        private const val TAG = "LeanSteeringTracker"
        private const val GRID_W = 40
        private const val GRID_H = 30
        private const val THROW_COOLDOWN_MS = 620L
    }

    private var bgThread: HandlerThread? = null
    private var bgHandler: Handler? = null
    private var cameraDevice: CameraDevice? = null
    private var captureSession: CameraCaptureSession? = null
    private var imageReader: ImageReader? = null

    @Volatile
    private var active = false

    @Volatile
    var airThrowEnabled: Boolean = true

    private var sensorActiveRect: Rect = Rect(0, 0, 1920, 1080)
    private var hwFaceMode: Int = CaptureRequest.STATISTICS_FACE_DETECT_MODE_OFF

    // Calibration & smoothing state
    @Volatile
    private var neutralCenterX = 0.5f
    @Volatile
    private var needsCalibration = true
    private var calibSum = 0f
    private var calibCount = 0
    private var smoothedLean = 0f
    private var lastHwFaceMs = 0L
    private var prevLumaCentroidX = 0.5f
    private var startedAtMs = 0L

    // Transient 40x30 Y-only downsampled buffers for zero-capture arm-throw gesture detection
    private var prevGrid: ByteArray? = null
    private val curGrid = ByteArray(GRID_W * GRID_H)
    private var outerBaseline = 2.0f
    private var gestureFrames = 0
    private var lastThrowMs = 0L

    // Live normalized face+shoulder exclusion zone (updated by HW face detector so fast leans never false-trigger Air-Throw!)
    @Volatile private var faceCenterNormX = 0.5f
    @Volatile private var faceCenterNormY = 0.42f
    @Volatile private var faceHalfNormW = 0.16f
    @Volatile private var faceHalfNormH = 0.24f

    fun isRunning(): Boolean = active

    fun recenter() {
        needsCalibration = true
        calibSum = 0f
        calibCount = 0
        smoothedLean = 0f
    }

    @SuppressLint("MissingPermission")
    fun start(): Boolean {
        if (active) return true
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            return false
        }
        val camMgr = context.getSystemService(Context.CAMERA_SERVICE) as? CameraManager ?: return false
        val camId = camMgr.cameraIdList.firstOrNull() ?: return false

        val chars = runCatching { camMgr.getCameraCharacteristics(camId) }.getOrNull() ?: return false
        sensorActiveRect = chars.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE) ?: Rect(0, 0, 1920, 1080)
        val availModes = chars.get(CameraCharacteristics.STATISTICS_INFO_AVAILABLE_FACE_DETECT_MODES) ?: intArrayOf()
        hwFaceMode = when {
            CaptureRequest.STATISTICS_FACE_DETECT_MODE_SIMPLE in availModes -> CaptureRequest.STATISTICS_FACE_DETECT_MODE_SIMPLE
            CaptureRequest.STATISTICS_FACE_DETECT_MODE_FULL in availModes -> CaptureRequest.STATISTICS_FACE_DETECT_MODE_FULL
            else -> CaptureRequest.STATISTICS_FACE_DETECT_MODE_OFF
        }

        active = true
        startedAtMs = System.currentTimeMillis()
        prevGrid = null
        outerBaseline = 2.5f
        gestureFrames = 0
        lastThrowMs = 0L
        recenter()

        val thread = HandlerThread("CycleLeanTracker").apply { start() }
        bgThread = thread
        val handler = Handler(thread.looper)
        bgHandler = handler

        // Tiny transient 160x120 YUV buffer — discarded immediately after reading scalar stats; never saved or displayed
        val reader = ImageReader.newInstance(160, 120, ImageFormat.YUV_420_888, 2)
        reader.setOnImageAvailableListener({ r ->
            val img = runCatching { r.acquireLatestImage() }.getOrNull() ?: return@setOnImageAvailableListener
            try {
                if (!active) return@setOnImageAvailableListener
                val now = System.currentTimeMillis()

                // 1. Optional Air-Throw arm/hand motion burst detection (transient luminance deltas only)
                if (airThrowEnabled && onThrowGesture != null) {
                    detectAirThrowGesture(img, now)
                }

                // 2. Lightweight Y-plane silhouette fallback only if hardware face detection hasn't seen a face in 600ms
                if (now - lastHwFaceMs > 600L) {
                    val cx = computeUpperBodyCentroidX(img)
                    if (cx != null) {
                        prevLumaCentroidX = prevLumaCentroidX * 0.72f + cx * 0.28f
                        processHorizontalPosition(prevLumaCentroidX, locked = false)
                    }
                }
            } finally {
                runCatching { img.close() }
            }
        }, handler)
        imageReader = reader

        runCatching {
            camMgr.openCamera(camId, object : CameraDevice.StateCallback() {
                override fun onOpened(camera: CameraDevice) {
                    if (!active) {
                        camera.close()
                        return
                    }
                    cameraDevice = camera
                    runCatching {
                        val surface = reader.surface
                        val req = camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                            addTarget(surface)
                            set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON)
                            if (hwFaceMode != CaptureRequest.STATISTICS_FACE_DETECT_MODE_OFF) {
                                set(CaptureRequest.STATISTICS_FACE_DETECT_MODE, hwFaceMode)
                            }
                        }
                        @Suppress("DEPRECATION")
                        camera.createCaptureSession(
                            listOf(surface),
                            object : CameraCaptureSession.StateCallback() {
                                override fun onConfigured(session: CameraCaptureSession) {
                                    if (!active) {
                                        runCatching { session.close() }
                                        return
                                    }
                                    captureSession = session
                                    runCatching {
                                        session.setRepeatingRequest(req.build(), captureCallback, handler)
                                        Log.i(TAG, "LeanSteeringTracker started (hwFaceMode=$hwFaceMode)")
                                    }
                                }

                                override fun onConfigureFailed(session: CameraCaptureSession) {
                                    Log.w(TAG, "LeanSteeringTracker session configure failed")
                                }
                            },
                            handler
                        )
                    }.onFailure {
                        Log.w(TAG, "LeanSteeringTracker request error: ${it.message}")
                    }
                }

                override fun onDisconnected(camera: CameraDevice) {
                    runCatching { camera.close() }
                }

                override fun onError(camera: CameraDevice, error: Int) {
                    runCatching { camera.close() }
                    Log.w(TAG, "LeanSteeringTracker camera error=$error")
                }
            }, handler)
        }.onFailure {
            stop()
            return false
        }
        return true
    }

    private val captureCallback = object : CameraCaptureSession.CaptureCallback() {
        override fun onCaptureCompleted(
            session: CameraCaptureSession,
            request: CaptureRequest,
            result: TotalCaptureResult
        ) {
            if (!active) return
            val faces = result.get(CaptureResult.STATISTICS_FACES)
            if (faces != null && faces.isNotEmpty()) {
                // Pick largest/closest rider face in frame
                val best = faces.maxByOrNull { f ->
                    val b = f.bounds
                    b.width().toLong() * b.height().toLong()
                } ?: return
                val aw = sensorActiveRect.width().coerceAtLeast(1).toFloat()
                val ah = sensorActiveRect.height().coerceAtLeast(1).toFloat()
                // On Peloton PLTN-RB1VQ front camera, raw sensor X already aligns left->right with rider's lean!
                val alignedX = ((best.bounds.centerX() - sensorActiveRect.left) / aw).coerceIn(0f, 1f)
                val alignedY = ((best.bounds.centerY() - sensorActiveRect.top) / ah).coerceIn(0f, 1f)
                faceCenterNormX = alignedX
                faceCenterNormY = alignedY
                faceHalfNormW = ((best.bounds.width() / aw) * 0.95f).coerceIn(0.11f, 0.26f)
                faceHalfNormH = ((best.bounds.height() / ah) * 1.15f).coerceIn(0.14f, 0.34f)
                lastHwFaceMs = System.currentTimeMillis()
                processHorizontalPosition(alignedX, locked = true)
            }
        }
    }

    /**
     * Ultra-fast (<0.25 ms) transient Air-Throw gesture detector on the 160x120 Y plane.
     * Detects a sharp hand/arm toss or wave in the outer flanks / upper edge while ignoring
     * normal seated pedaling bob and smooth side-to-side head leans.
     */
    private fun detectAirThrowGesture(image: android.media.Image, nowMs: Long) {
        val plane = image.planes.firstOrNull() ?: return
        val buf = plane.buffer
        val rowStride = plane.rowStride
        val w = image.width
        val h = image.height
        if (w < GRID_W || h < GRID_H) return

        val stepX = (w / GRID_W).coerceAtLeast(1)
        val stepY = (h / GRID_H).coerceAtLeast(1)
        var idx = 0
        for (gy in 0 until GRID_H) {
            val rowOff = (gy * stepY) * rowStride
            for (gx in 0 until GRID_W) {
                curGrid[idx++] = buf.get(rowOff + gx * stepX)
            }
        }

        val prev = prevGrid
        if (prev == null) {
            prevGrid = curGrid.copyOf()
            return
        }

        var outerSum = 0
        var outerCount = 0
        var outerActiveCells = 0
        var coreSum = 0
        var coreCount = 0

        // Dynamic head + torso exclusion box tracks the rider's actual live face position so fast side-leans never misfire!
        val exclMinGx = ((faceCenterNormX - faceHalfNormW - 0.06f) * GRID_W).toInt().coerceIn(4, GRID_W - 10)
        val exclMaxGx = ((faceCenterNormX + faceHalfNormW + 0.06f) * GRID_W).toInt().coerceIn(exclMinGx + 6, GRID_W - 4)
        val exclMinGy = ((faceCenterNormY - faceHalfNormH * 0.7f) * GRID_H).toInt().coerceIn(3, GRID_H - 8)
        val exclMaxGy = GRID_H - 1

        for (gy in 0 until GRID_H) {
            val rowBase = gy * GRID_W
            for (gx in 0 until GRID_W) {
                val i = rowBase + gx
                val diff = abs((curGrid[i].toInt() and 0xFF) - (prev[i].toInt() and 0xFF))
                val isCore = gx in exclMinGx..exclMaxGx && gy in exclMinGy..exclMaxGy
                if (isCore) {
                    if (diff > 18) coreSum += (diff - 16)
                    coreCount++
                } else {
                    if (diff > 20) {
                        outerSum += (diff - 16)
                        outerActiveCells++
                    }
                    outerCount++
                }
                prev[i] = curGrid[i]
            }
        }

        gestureFrames++
        if (outerCount <= 0 || coreCount <= 0) return

        val outerEnergy = outerSum.toFloat() / outerCount.toFloat()
        val coreEnergy = coreSum.toFloat() / coreCount.toFloat()

        // Wait 1s after camera open so auto-exposure settles before arming air-throw
        if (gestureFrames < 18 || nowMs - startedAtMs < 1100L) {
            outerBaseline = outerBaseline * 0.85f + outerEnergy * 0.15f
            return
        }

        // Sharp outer-zone arm/hand motion burst (toss hand out to side or wave above shoulder)
        val burstThreshold = maxOf(outerBaseline * 2.35f + 2.5f, 5.6f)
        val triggered = outerEnergy > burstThreshold &&
            outerActiveCells >= 22 &&
            outerEnergy > coreEnergy * 1.12f + 1.2f &&
            (nowMs - lastThrowMs >= THROW_COOLDOWN_MS)

        // Update baseline more slowly during a burst so rapid bursts don't raise baseline immediately
        val alpha = if (triggered) 0.03f else 0.12f
        outerBaseline = (outerBaseline * (1f - alpha) + outerEnergy * alpha).coerceIn(0.6f, 12f)

        if (triggered) {
            lastThrowMs = nowMs
            onThrowGesture?.invoke()
        }
    }

    /** Ultra-fast (<0.4 ms) transient upper-body horizontal edge-energy centroid on the 160x120 Y plane. */
    private fun computeUpperBodyCentroidX(image: android.media.Image): Float? {
        val plane = image.planes.firstOrNull() ?: return null
        val buf = plane.buffer
        val rowStride = plane.rowStride
        val w = image.width
        val h = image.height
        if (w < 40 || h < 40) return null

        val xStart = (w * 0.14f).toInt()
        val xEnd = (w * 0.86f).toInt()
        val yStart = (h * 0.12f).toInt()
        val yEnd = (h * 0.72f).toInt()

        var weightedX = 0.0
        var totalWeight = 0.0

        var y = yStart
        while (y < yEnd) {
            val rowOff = y * rowStride
            var x = xStart + 2
            while (x < xEnd - 2) {
                val p1 = buf.get(rowOff + x - 2).toInt() and 0xFF
                val p2 = buf.get(rowOff + x + 2).toInt() and 0xFF
                val grad = abs(p2 - p1)
                if (grad > 14) {
                    val weight = (grad - 12).toDouble()
                    weightedX += x * weight
                    totalWeight += weight
                }
                x += 3
            }
            y += 3
        }
        if (totalWeight < 200.0) return null
        return ((weightedX / totalWeight) / w.toDouble()).toFloat().coerceIn(0f, 1f)
    }

    private fun processHorizontalPosition(alignedX: Float, locked: Boolean) {
        if (needsCalibration) {
            calibSum += alignedX
            calibCount++
            if (calibCount >= 12) {
                neutralCenterX = (calibSum / calibCount).coerceIn(0.28f, 0.72f)
                needsCalibration = false
            }
            onLeanUpdate(0f, locked)
            return
        }

        // Gentle center drift adaptation only when sitting nearly neutral so posture shifts stay comfortable
        val rawOffset = alignedX - neutralCenterX
        if (abs(rawOffset) < 0.045f) {
            neutralCenterX = neutralCenterX * 0.996f + alignedX * 0.004f
        }

        // Deadzone (±0.04) ignores natural pedaling sway; full lean at ±0.21 of frame width
        val deadzone = 0.04f
        val effective = when {
            rawOffset > deadzone -> (rawOffset - deadzone) / 0.17f
            rawOffset < -deadzone -> (rawOffset + deadzone) / 0.17f
            else -> 0f
        }.coerceIn(-1f, 1f)

        smoothedLean = smoothedLean * 0.72f + effective * 0.28f
        onLeanUpdate(smoothedLean, locked)
    }

    fun stop() {
        active = false
        smoothedLean = 0f
        prevGrid = null
        runCatching { captureSession?.close() }
        runCatching { cameraDevice?.close() }
        runCatching { imageReader?.close() }
        captureSession = null
        cameraDevice = null
        imageReader = null
        runCatching { bgThread?.quitSafely() }
        bgThread = null
        bgHandler = null
    }
}
