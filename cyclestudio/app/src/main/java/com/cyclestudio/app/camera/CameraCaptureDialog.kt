package com.cyclestudio.app.camera

import android.Manifest
import android.annotation.SuppressLint
import android.app.Dialog
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.graphics.Typeface
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.view.Gravity
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import com.cyclestudio.app.ui.UiKit

/**
 * Lightweight, strictly opt-in Camera2 capture modal for Peloton PLTN-RB1VQ (Device 0, Orientation 0).
 * Features a full-screen 21.5" Studio Ring Light + Peak-White Screen Flash at 100% display brightness
 * so selfies, Before/After Sweat Check cards, and Arcade Victory Mugshots look crisp even in dim rooms.
 * Automatically restores original brightness and releases camera hardware immediately upon dismissal.
 */
object CameraCaptureDialog {

    private const val FLASH_SETTLE_MS = 320L

    fun show(
        context: Context,
        title: String,
        subtitle: String,
        onPhotoConfirmed: (Bitmap) -> Unit
    ) {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            Toast.makeText(context, "Camera permission is required — grant it in Android Settings.", Toast.LENGTH_LONG).show()
            return
        }

        val mainHandler = Handler(Looper.getMainLooper())
        val bgThread = HandlerThread("CycleStudioCamera").apply { start() }
        val bgHandler = Handler(bgThread.looper)

        var cameraDevice: CameraDevice? = null
        var captureSession: CameraCaptureSession? = null
        var capturedBitmap: Bitmap? = null
        var countdownRunnable: Runnable? = null
        var flashRunnable: Runnable? = null
        var isClosed = false
        var flashEnabled = true
        var isReviewMode = false
        var dialog: Dialog? = null

        fun setWindowBrightness(maxBright: Boolean) {
            val win = dialog?.window ?: return
            val lp = win.attributes
            lp.screenBrightness = if (maxBright) 1.0f else WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
            win.attributes = lp
        }

        fun releaseCamera() {
            isClosed = true
            countdownRunnable?.let { mainHandler.removeCallbacks(it) }
            flashRunnable?.let { mainHandler.removeCallbacks(it) }
            setWindowBrightness(false)
            runCatching { captureSession?.close() }
            runCatching { cameraDevice?.close() }
            captureSession = null
            cameraDevice = null
            runCatching { bgThread.quitSafely() }
        }

        // Full-screen wrapper so the 21.5" screen acts as a huge softbox ring light + flash
        val outerStack = FrameLayout(context).apply {
            setBackgroundColor(Color.parseColor("#FFFDF7"))
        }

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(48, 28, 48, 28)
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }

        val headerTv = TextView(context).apply {
            text = title.uppercase()
            textSize = 24f
            typeface = Typeface.create("sans-serif-black", Typeface.BOLD)
            setTextColor(Color.parseColor("#0F172A"))
            gravity = Gravity.CENTER
        }
        val subTv = TextView(context).apply {
            text = "$subtitle  •  Make sure the camera slider at the top of the screen is open!"
            textSize = 14f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(Color.parseColor("#334155"))
            gravity = Gravity.CENTER
            setPadding(0, 4, 0, 0)
        }
        root.addView(headerTv)
        root.addView(subTv)

        val previewFrame = FrameLayout(context).apply {
            background = UiKit.cardDrawable("#000000", "#CBD5E1", 20f, 3)
            layoutParams = LinearLayout.LayoutParams(860, 484).apply {
                topMargin = 18
                bottomMargin = 20
                gravity = Gravity.CENTER_HORIZONTAL
            }
        }

        val textureView = TextureView(context).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
            // Mirror horizontally so it feels like a natural selfie mirror
            scaleX = -1f
        }

        val reviewImage = ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            visibility = View.GONE
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }

        val countdownTv = TextView(context).apply {
            text = ""
            textSize = 128f
            typeface = Typeface.create("sans-serif-black", Typeface.BOLD)
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setShadowLayer(18f, 0f, 0f, Color.BLACK)
            visibility = View.GONE
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }

        val statusTv = TextView(context).apply {
            text = "Opening camera..."
            textSize = 15f
            setTextColor(Color.parseColor("#CBD5E1"))
            gravity = Gravity.CENTER
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }

        previewFrame.addView(textureView)
        previewFrame.addView(reviewImage)
        previewFrame.addView(countdownTv)
        previewFrame.addView(statusTv)
        root.addView(previewFrame)

        // Full-screen pure white flash burst layer (covers entire 1920x1080 display during snap)
        val flashOverlay = View(context).apply {
            setBackgroundColor(Color.WHITE)
            visibility = View.GONE
            elevation = 32f
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }

        lateinit var flashToggleBtn: Button
        lateinit var snapCountdownBtn: Button
        lateinit var instantSnapBtn: Button
        lateinit var retakeBtn: Button
        lateinit var useBtn: Button

        fun applyLightingTheme() {
            val lightOn = flashEnabled && !isReviewMode
            if (lightOn) {
                outerStack.setBackgroundColor(Color.parseColor("#FFFDF7"))
                headerTv.setTextColor(Color.parseColor("#0F172A"))
                subTv.setTextColor(Color.parseColor("#334155"))
                previewFrame.background = UiKit.cardDrawable("#000000", "#CBD5E1", 20f, 3)
            } else {
                outerStack.setBackgroundColor(Color.parseColor(UiKit.BG_ROOT))
                headerTv.setTextColor(Color.WHITE)
                subTv.setTextColor(Color.parseColor(UiKit.TEXT_MUTED))
                previewFrame.background = UiKit.cardDrawable("#000000", "#334155", 20f, 2)
            }
            flashToggleBtn.text = if (flashEnabled) "Screen Light: ON" else "Screen Light: OFF"
            flashToggleBtn.background = if (flashEnabled) {
                UiKit.pillDrawable("#D97706", "#F59E0B")
            } else {
                UiKit.pillDrawable("#1E293B", "#475569")
            }
            setWindowBrightness(lightOn)
        }

        fun grabMirroredFrame() {
            if (isClosed) return
            val raw = textureView.bitmap
            flashOverlay.visibility = View.GONE
            if (raw == null) {
                snapCountdownBtn.isEnabled = true
                instantSnapBtn.isEnabled = true
                return
            }
            // Apply horizontal mirror so saved photo matches the mirrored preview
            val m = Matrix().apply { preScale(-1f, 1f) }
            val mirrored = Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, m, false)
            raw.recycle()
            capturedBitmap = mirrored
            isReviewMode = true
            reviewImage.setImageBitmap(mirrored)
            reviewImage.visibility = View.VISIBLE
            countdownTv.visibility = View.GONE
            snapCountdownBtn.visibility = View.GONE
            instantSnapBtn.visibility = View.GONE
            flashToggleBtn.visibility = View.GONE
            retakeBtn.visibility = View.VISIBLE
            useBtn.visibility = View.VISIBLE
            applyLightingTheme()
        }

        fun triggerCaptureWithFlash() {
            if (isClosed) return
            snapCountdownBtn.isEnabled = false
            instantSnapBtn.isEnabled = false
            countdownTv.visibility = View.GONE
            if (flashEnabled) {
                // Blast entire 21.5" screen pure white at 100% brightness so camera AE captures a bright face
                setWindowBrightness(true)
                flashOverlay.visibility = View.VISIBLE
                val r = Runnable { grabMirroredFrame() }
                flashRunnable = r
                mainHandler.postDelayed(r, FLASH_SETTLE_MS)
            } else {
                grabMirroredFrame()
            }
        }

        fun startCountdown() {
            snapCountdownBtn.isEnabled = false
            instantSnapBtn.isEnabled = false
            countdownTv.visibility = View.VISIBLE
            var count = 3
            val tick = object : Runnable {
                override fun run() {
                    if (isClosed) return
                    if (count > 0) {
                        countdownTv.text = count.toString()
                        count--
                        mainHandler.postDelayed(this, 850L)
                    } else {
                        triggerCaptureWithFlash()
                    }
                }
            }
            countdownRunnable = tick
            tick.run()
        }

        val btnRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }

        flashToggleBtn = UiKit.makeButton(context, "Screen Light: ON", "#D97706", "#F59E0B", "#FFFFFF", 14f, 22, 13) {
            flashEnabled = !flashEnabled
            applyLightingTheme()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { rightMargin = 12 }
        }

        snapCountdownBtn = UiKit.makeButton(context, "Snap (3-2-1)", "#0EA5E9", "#38BDF8", padH = 28, padV = 13) {
            startCountdown()
        }
        instantSnapBtn = UiKit.makeButton(context, "Instant Snap", "#1E293B", "#475569", padH = 22, padV = 13) {
            triggerCaptureWithFlash()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { leftMargin = 12 }
        }
        retakeBtn = UiKit.makeButton(context, "Retake", "#1E293B", "#475569", padH = 24, padV = 13) {
            capturedBitmap = null
            isReviewMode = false
            reviewImage.visibility = View.GONE
            retakeBtn.visibility = View.GONE
            useBtn.visibility = View.GONE
            flashToggleBtn.visibility = View.VISIBLE
            snapCountdownBtn.visibility = View.VISIBLE
            instantSnapBtn.visibility = View.VISIBLE
            snapCountdownBtn.isEnabled = true
            instantSnapBtn.isEnabled = true
            applyLightingTheme()
        }.apply { visibility = View.GONE }

        useBtn = UiKit.makeButton(context, "Use Photo", "#059669", "#10B981", padH = 28, padV = 13) {
            val bmp = capturedBitmap
            releaseCamera()
            dialog?.dismiss()
            if (bmp != null) onPhotoConfirmed(bmp)
        }.apply {
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { leftMargin = 12 }
        }

        val cancelBtn = UiKit.makeButton(context, "Cancel", "#1E293B", "#334155", padH = 20, padV = 13) {
            releaseCamera()
            dialog?.dismiss()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { leftMargin = 12 }
        }

        btnRow.addView(flashToggleBtn)
        btnRow.addView(snapCountdownBtn)
        btnRow.addView(instantSnapBtn)
        btnRow.addView(retakeBtn)
        btnRow.addView(useBtn)
        btnRow.addView(cancelBtn)
        root.addView(btnRow)

        outerStack.addView(root)
        outerStack.addView(flashOverlay)

        @SuppressLint("MissingPermission")
        fun openCamera(surfaceTexture: SurfaceTexture) {
            val camMgr = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
            val camId = camMgr.cameraIdList.firstOrNull()
            if (camId == null) {
                mainHandler.post { statusTv.text = "No camera found on this device" }
                return
            }
            surfaceTexture.setDefaultBufferSize(1280, 720)
            val previewSurface = Surface(surfaceTexture)

            camMgr.openCamera(camId, object : CameraDevice.StateCallback() {
                override fun onOpened(camera: CameraDevice) {
                    if (isClosed) {
                        camera.close()
                        return
                    }
                    cameraDevice = camera
                    runCatching {
                        val reqBuilder = camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                            addTarget(previewSurface)
                            set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
                            set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON)
                        }
                        @Suppress("DEPRECATION")
                        camera.createCaptureSession(
                            listOf(previewSurface),
                            object : CameraCaptureSession.StateCallback() {
                                override fun onConfigured(session: CameraCaptureSession) {
                                    if (isClosed) return
                                    captureSession = session
                                    runCatching {
                                        session.setRepeatingRequest(reqBuilder.build(), null, bgHandler)
                                        mainHandler.post { statusTv.visibility = View.GONE }
                                    }
                                }

                                override fun onConfigureFailed(session: CameraCaptureSession) {
                                    mainHandler.post { statusTv.text = "Camera preview configuration failed" }
                                }
                            },
                            bgHandler
                        )
                    }.onFailure {
                        mainHandler.post { statusTv.text = "Camera error: ${it.message}" }
                    }
                }

                override fun onDisconnected(camera: CameraDevice) {
                    camera.close()
                }

                override fun onError(camera: CameraDevice, error: Int) {
                    camera.close()
                    mainHandler.post { statusTv.text = "Camera error ($error)" }
                }
            }, bgHandler)
        }

        textureView.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
                openCamera(surface)
            }
            override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) = Unit
            override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean = true
            override fun onSurfaceTextureUpdated(surface: SurfaceTexture) = Unit
        }

        dialog = Dialog(context, android.R.style.Theme_Black_NoTitleBar_Fullscreen).apply {
            setContentView(outerStack)
            setOnDismissListener { releaseCamera() }
        }
        dialog?.show()
        dialog?.window?.apply {
            setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT)
            setBackgroundDrawableResource(android.R.color.transparent)
        }
        applyLightingTheme()
    }
}
