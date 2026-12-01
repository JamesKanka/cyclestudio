package com.cyclestudio.app.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.cyclestudio.app.MainActivity
import com.cyclestudio.app.ble.HrState
import com.cyclestudio.app.data.RideMode
import com.cyclestudio.app.data.RiderProfile
import com.cyclestudio.app.sensor.ConnectionStatus
import com.cyclestudio.app.sensor.TelemetrySnapshot
import com.cyclestudio.app.ui.AppIcon
import com.cyclestudio.app.ui.PowerTargetGaugeView
import com.cyclestudio.app.ui.QuickControlsPanel
import com.cyclestudio.app.ui.UiKit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Provides CycleStudio's external-app chrome over SmartTube and other full-screen apps:
 *  1) A sleek CycleStudio-styled Top Chrome Bar with real Android Back navigation,
 *     1-tap return to CycleStudio, Rider / Sensor / HR pills, live Pause/Resume/Finish
 *     ride controls, live clock, and 1-tap collapse into a tiny corner pill.
 *  2) A draggable bottom Floating Telemetry Pill (Watts, Zone, Cadence, Resistance, HR, Time/kJ).
 *
 * Automatically hides while CycleStudio itself is in the foreground so there is never
 * double header chrome, and reappears the instant an external app like SmartTube opens.
 */
class FloatingHudService : Service() {

    companion object {
        private const val CHANNEL_ID = "cyclestudio_hud_channel"
        private const val NOTIF_ID = 1042
        const val ACTION_STOP = "com.cyclestudio.app.STOP_HUD"

        fun start(context: Context) {
            val intent = Intent(context, FloatingHudService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, FloatingHudService::class.java))
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var windowManager: WindowManager? = null

    // Window 1: Top Chrome Bar (full-width expanded OR compact top-right mini-bar)
    private var topChromeContainer: FrameLayout? = null
    private var topChromeParams: WindowManager.LayoutParams? = null
    private lateinit var topExpandedBar: LinearLayout
    private lateinit var topCollapsedBar: LinearLayout
    private var isTopCollapsed = false

    // Top Chrome Bar dynamic widgets (matching MainActivity's header bar)
    private lateinit var chromeRiderAvatarHolder: FrameLayout
    private lateinit var chromeRiderNameTv: TextView
    private lateinit var chromeSensorPill: TextView
    private lateinit var chromeHrPill: TextView
    private lateinit var chromeRideTitleTv: TextView
    private lateinit var chromeBeforeBtn: TextView
    private lateinit var chromeRideActionBtn: TextView
    private lateinit var chromeFinishBtn: TextView
    private lateinit var chromeMetricsToggleBtn: TextView
    private lateinit var chromeClockTv: TextView

    // Window 2: Draggable Bottom Telemetry Pill
    private var bottomPillView: LinearLayout? = null
    private var showBottomMetricsPill = true
    private var isBottomPillCompact = false

    // Window 3: Optional Quick Brightness & Volume Popover
    private var quickControlsOverlay: View? = null

    private lateinit var pillRiderBadge: TextView
    private lateinit var pillWattsTv: TextView
    private lateinit var pillZoneBadge: TextView
    private lateinit var pillCadenceTv: TextView
    private lateinit var pillResistanceTv: TextView
    private lateinit var pillHrTv: TextView
    private lateinit var pillTimeKjTv: TextView
    private lateinit var pillGhostPrTv: TextView
    private lateinit var pillWorkoutRow: LinearLayout
    private lateinit var pillWkTimerTv: TextView
    private lateinit var pillWkLabelTv: TextView
    private lateinit var pillWkTargetTv: TextView
    private lateinit var pillWkNudgeTv: TextView
    private lateinit var pillWkNextTv: TextView
    private lateinit var pillExpandedGroup: LinearLayout
    private lateinit var pillCompactBtn: TextView

    // Render caches to keep CPU near zero over video playback
    private var lastChromeAvatarKey = ""
    private var lastChromeKey = ""
    private var lastPillKey = ""
    private var lastPillUpdateMs = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        RideSessionManager.init(applicationContext)
        createNotificationChannel()
        startForeground(NOTIF_ID, buildNotification())
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }

        val cur = RideSessionManager.session.value
        if (!cur.isRecording && !cur.armedForPedalStart) {
            RideSessionManager.armRideForPedalStart("SmartTube Ride")
        }

        if (topChromeContainer == null && (Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(this))) {
            attachOverlays()
        }
        RideSessionManager.setHudActive(true)
        return START_STICKY
    }

    override fun onDestroy() {
        super.onDestroy()
        RideSessionManager.setHudActive(false)
        scope.cancel()
        topChromeContainer?.let { runCatching { windowManager?.removeView(it) } }
        bottomPillView?.let { runCatching { windowManager?.removeView(it) } }
        dismissQuickControls()
        topChromeContainer = null
        bottomPillView = null
    }

    private fun overlayWindowType(): Int {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }
    }

    private fun attachOverlays() {
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        attachTopChromeBar()
        attachBottomTelemetryPill()
        applyVisibilityForForeground(RideSessionManager.cycleStudioForeground.value)
        startStateObservers()
    }

    // ==================== WINDOW 1: TOP CHROME BAR ====================
    private fun attachTopChromeBar() {
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayWindowType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 0
            y = 0
        }
        topChromeParams = params

        val container = FrameLayout(this)

        // --- Expanded Full-Width CycleStudio Header Bar ---
        topExpandedBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(18, 9, 18, 10)
            background = topBarBackground()
            elevation = 16f
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT
            )
        }

        // 1) Real Back Button (sends Android GLOBAL_ACTION_BACK into SmartTube)
        val backBtn = makeIconPill(
            icon = AppIcon.BACK,
            iconColor = "#FFFFFF",
            label = "Back",
            fillHex = "#1E293B",
            strokeHex = "#475569",
            textColor = "#FFFFFF"
        ) { triggerExternalBack() }

        // 2) Return to CycleStudio Hub button
        val hubBtn = makeIconPill(
            icon = AppIcon.HOME,
            iconColor = "#7DD3FC",
            label = "CycleStudio",
            fillHex = "#0C2538",
            strokeHex = "#38BDF8",
            textColor = "#7DD3FC"
        ) { openCycleStudio() }.apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { leftMargin = 8 }
        }

        // 3) Rider Pill (Avatar + Name)
        val riderPill = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(7, 5, 16, 5)
            background = UiKit.pillDrawable(UiKit.BG_CARD, "#334155")
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { leftMargin = 10 }
            setOnClickListener { openCycleStudio(MainActivity.ACTION_OPEN_RIDER) }
        }
        chromeRiderAvatarHolder = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(34, 34).apply { rightMargin = 9 }
        }
        chromeRiderNameTv = TextView(this).apply {
            text = "Rider 1"
            textSize = 14.5f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(Color.WHITE)
        }
        riderPill.addView(chromeRiderAvatarHolder)
        riderPill.addView(chromeRiderNameTv)

        // 4) Live Peloton Sensor Status Pill
        chromeSensorPill = TextView(this).apply {
            text = "PELOTON LIVE • 30 Hz"
            textSize = 12f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(Color.parseColor("#6EE7B7"))
            setPadding(14, 8, 14, 8)
            background = UiKit.pillDrawable("#0B291E", "#10B981")
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { leftMargin = 8 }
        }

        // 5) Heart Rate Pill
        chromeHrPill = TextView(this).apply {
            text = "HR: PAIR"
            textSize = 12f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(Color.parseColor("#FDA4AF"))
            setPadding(14, 8, 14, 8)
            background = UiKit.pillDrawable("#241118", "#9F1239")
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { leftMargin = 8 }
            setOnClickListener { openCycleStudio(MainActivity.ACTION_OPEN_HR) }
        }

        chromeRideTitleTv = TextView(this).apply {
            text = ""
            textSize = 13.5f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(Color.parseColor("#CBD5E1"))
            gravity = Gravity.CENTER
            isSingleLine = true
            ellipsize = TextUtils.TruncateAt.END
            setPadding(16, 0, 16, 0)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        // 6) Before Pic button
        chromeBeforeBtn = makeChromeAction("BEFORE PIC", "#1E293B", "#334155", "#CBD5E1") {
            openCycleStudio(MainActivity.ACTION_OPEN_BEFORE_PIC)
        }

        // 7) Live PEDAL TO START / START RIDE / PAUSE / RESUME button (syncs with SmartTube video!)
        chromeRideActionBtn = makeChromeAction("PEDAL TO START", "#059669", "#10B981", "#FFFFFF", marginLeft = 8) {
            val sess = RideSessionManager.session.value
            if (!sess.isRecording) {
                val startTitle = if (sess.armedForPedalStart) sess.armedTitle else "SmartTube Ride"
                val startWkId = if (sess.armedForPedalStart) sess.armedWorkoutId else null
                RideSessionManager.startFreeRide(startTitle, RideMode.HUD_OVERLAY, startWkId)
            } else {
                RideSessionManager.togglePause(syncExternalMedia = true)
            }
        }

        // 8) FINISH & SAVE button (saves ride + opens Post-Ride Graph / Sweat Check in CycleStudio)
        chromeFinishBtn = makeChromeAction("FINISH & SAVE", "#0284C7", "#38BDF8", "#FFFFFF", marginLeft = 8) {
            val saved = RideSessionManager.finishAndSaveRide()
            if (saved != null) {
                Toast.makeText(
                    this,
                    "Saved \"${saved.title}\" (${saved.totalKj.roundToInt()} kJ)!",
                    Toast.LENGTH_LONG
                ).show()
                openCycleStudio(MainActivity.ACTION_OPEN_SAVED_RIDE, saved.id)
            } else {
                Toast.makeText(this, "Ride too short (<5s) — discarded.", Toast.LENGTH_SHORT).show()
            }
        }

        // 9) HUD: ON / OFF toggle (toggles the bottom floating metrics pill without trapping you)
        chromeMetricsToggleBtn = makeChromeAction("HUD: ON", "#0B291E", "#10B981", "#FFFFFF", marginLeft = 8) {
            showBottomMetricsPill = !showBottomMetricsPill
            applyVisibilityForForeground(RideSessionManager.cycleStudioForeground.value)
            updateMetricsToggleStyle()
        }

        // 9.5) Quick Display & Audio Controls button (Volume / Mute / Brightness)
        val quickCtrlBtn = LinearLayout(this).apply {
            gravity = Gravity.CENTER
            setPadding(11, 8, 11, 8)
            background = UiKit.pillDrawable("#1E293B", "#334155")
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { leftMargin = 8 }
            addView(UiKit.makeIconView(this@FloatingHudService, AppIcon.VOLUME, 19, "#CBD5E1"))
            setOnClickListener { toggleQuickControlsPopover() }
        }

        // 10) Live Clock
        chromeClockTv = TextView(this).apply {
            text = ""
            textSize = 14.5f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            fontFeatureSettings = "tnum"
            setTextColor(Color.parseColor("#94A3B8"))
            setPadding(10, 0, 8, 0)
        }

        // 11) Collapse Bar toggle (shrinks full top bar into a discreet top-right mini-pill)
        val collapseChromeBtn = LinearLayout(this).apply {
            gravity = Gravity.CENTER
            setPadding(11, 9, 11, 9)
            background = UiKit.pillDrawable("#1E293B", "#334155")
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { leftMargin = 4 }
            addView(UiKit.makeIconView(this@FloatingHudService, AppIcon.CHEVRON_UP, 20, "#CBD5E1"))
            setOnClickListener {
                dismissQuickControls()
                setTopChromeCollapsed(true)
            }
        }

        topExpandedBar.addView(backBtn)
        topExpandedBar.addView(hubBtn)
        topExpandedBar.addView(riderPill)
        topExpandedBar.addView(chromeSensorPill)
        topExpandedBar.addView(chromeHrPill)
        topExpandedBar.addView(chromeRideTitleTv)
        topExpandedBar.addView(chromeBeforeBtn)
        topExpandedBar.addView(chromeRideActionBtn)
        topExpandedBar.addView(chromeFinishBtn)
        topExpandedBar.addView(chromeMetricsToggleBtn)
        topExpandedBar.addView(quickCtrlBtn)
        topExpandedBar.addView(chromeClockTv)
        topExpandedBar.addView(collapseChromeBtn)

        // --- Collapsed Compact Corner Pill (keeps Back + CycleStudio + Expand reachable) ---
        topCollapsedBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(10, 7, 10, 7)
            background = UiKit.pillDrawable("#DC0B1018", "#334155")
            elevation = 16f
            visibility = View.GONE
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT
            )
        }
        topCollapsedBar.addView(
            makeIconPill(AppIcon.BACK, "#FFFFFF", "Back", "#1E293B", "#475569", "#FFFFFF", compact = true) {
                triggerExternalBack()
            }
        )
        topCollapsedBar.addView(
            makeIconPill(AppIcon.HOME, "#7DD3FC", "Hub", "#0C2538", "#38BDF8", "#7DD3FC", compact = true) {
                openCycleStudio()
            }.apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { leftMargin = 6 }
            }
        )
        topCollapsedBar.addView(
            LinearLayout(this).apply {
                gravity = Gravity.CENTER
                setPadding(10, 7, 10, 7)
                background = UiKit.pillDrawable("#1E293B", "#475569")
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { leftMargin = 6 }
                addView(UiKit.makeIconView(this@FloatingHudService, AppIcon.CHEVRON_DOWN, 18, "#E2E8F0"))
                setOnClickListener { setTopChromeCollapsed(false) }
            }
        )

        container.addView(topExpandedBar)
        container.addView(topCollapsedBar)

        topChromeContainer = container
        windowManager?.addView(container, params)
    }

    private fun setTopChromeCollapsed(collapsed: Boolean) {
        isTopCollapsed = collapsed
        val container = topChromeContainer ?: return
        val params = topChromeParams ?: return
        if (collapsed) {
            topExpandedBar.visibility = View.GONE
            topCollapsedBar.visibility = View.VISIBLE
            params.width = WindowManager.LayoutParams.WRAP_CONTENT
            params.gravity = Gravity.TOP or Gravity.END
            params.x = 16
            params.y = 10
        } else {
            topCollapsedBar.visibility = View.GONE
            topExpandedBar.visibility = View.VISIBLE
            params.width = WindowManager.LayoutParams.MATCH_PARENT
            params.gravity = Gravity.TOP or Gravity.START
            params.x = 0
            params.y = 0
        }
        runCatching { windowManager?.updateViewLayout(container, params) }
    }

    private fun triggerExternalBack() {
        if (!CycleNavAccessibilityService.performBack()) {
            Toast.makeText(
                this,
                "Back navigation not enabled — returning to CycleStudio",
                Toast.LENGTH_SHORT
            ).show()
            openCycleStudio()
        }
    }

    private fun openCycleStudio(action: String? = null, savedRideId: Long = -1L) {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            if (action != null) putExtra(MainActivity.EXTRA_HUD_ACTION, action)
            if (savedRideId > 0L) putExtra(MainActivity.EXTRA_SAVED_RIDE_ID, savedRideId)
        }
        startActivity(openIntent)
    }

    private fun updateMetricsToggleStyle() {
        if (showBottomMetricsPill) {
            chromeMetricsToggleBtn.text = "HUD: ON"
            chromeMetricsToggleBtn.background = UiKit.pillDrawable("#0B291E", "#10B981")
            chromeMetricsToggleBtn.setTextColor(Color.WHITE)
        } else {
            chromeMetricsToggleBtn.text = "HUD: OFF"
            chromeMetricsToggleBtn.background = UiKit.pillDrawable("#1E293B", "#475569")
            chromeMetricsToggleBtn.setTextColor(Color.parseColor("#CBD5E1"))
        }
    }

    // ==================== WINDOW 2: DRAGGABLE BOTTOM TELEMETRY PILL ====================
    private fun attachBottomTelemetryPill() {
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayWindowType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            y = 26
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(22, 11, 18, 11)
            background = hudBackground("#DC0B1018", "#334155")
            elevation = 16f
        }

        // Structured Workout Coaching Row (auto-shown only when riding a structured workout over SmartTube!)
        pillWorkoutRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = 7 }
        }
        pillWkTimerTv = makeHudMetric("00:00", "#FACC15", 16.5f)
        pillWkLabelTv = makeHudMetric("Interval", "#FFFFFF", 14.5f)
        pillWkTargetTv = makeHudMetric("TGT 0 W", "#22C55E", 15f)
        pillWkNudgeTv = TextView(this).apply {
            text = "LOCKED IN"
            textSize = 12.5f
            typeface = Typeface.create("sans-serif-black", Typeface.BOLD)
            setTextColor(Color.parseColor("#6EE7B7"))
            setPadding(11, 3, 11, 3)
            background = hudBackground("#0B291E", "#10B981")
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { leftMargin = 6; rightMargin = 8 }
        }
        pillWkNextTv = makeHudMetric("", "#94A3B8", 13.5f)
        val pillWkSkipBtn = makeHudAction("Skip ›") {
            RideSessionManager.skipCurrentInterval()
        }
        pillWorkoutRow.addView(pillWkTimerTv)
        pillWorkoutRow.addView(pillWkLabelTv)
        pillWorkoutRow.addView(pillWkTargetTv)
        pillWorkoutRow.addView(pillWkNudgeTv)
        pillWorkoutRow.addView(pillWkNextTv)
        pillWorkoutRow.addView(pillWkSkipBtn)

        val metricsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        pillRiderBadge = TextView(this).apply {
            text = "J"
            textSize = 13.5f
            typeface = Typeface.create("sans-serif-black", Typeface.BOLD)
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            background = circleDrawable("#38BDF8")
            layoutParams = LinearLayout.LayoutParams(38, 38).apply { rightMargin = 12 }
        }

        pillWattsTv = makeHudMetric("0 W", "#38BDF8", 22f)
        pillZoneBadge = TextView(this).apply {
            text = "Z1"
            textSize = 12.5f
            typeface = Typeface.create("sans-serif-black", Typeface.BOLD)
            setTextColor(Color.WHITE)
            setPadding(11, 4, 11, 4)
            background = hudBackground("#475569", "#64748B")
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { leftMargin = 6; rightMargin = 12 }
        }

        pillExpandedGroup = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        pillCadenceTv = makeHudMetric("CAD 0", "#A78BFA", 18f)
        pillResistanceTv = makeHudMetric("RES 0", "#FB923C", 18f)
        pillHrTv = makeHudMetric("", "#F43F5E", 18f).apply { visibility = View.GONE }
        pillTimeKjTv = makeHudMetric("PEDAL TO START", "#6EE7B7", 16f)
        pillGhostPrTv = TextView(this).apply {
            text = ""
            textSize = 13f
            typeface = Typeface.create("sans-serif-black", Typeface.BOLD)
            setTextColor(Color.parseColor("#6EE7B7"))
            setPadding(12, 4, 12, 4)
            background = hudBackground("#0B291E", "#10B981")
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { leftMargin = 8 }
        }

        pillExpandedGroup.addView(pillCadenceTv)
        pillExpandedGroup.addView(pillResistanceTv)
        pillExpandedGroup.addView(pillHrTv)
        pillExpandedGroup.addView(pillTimeKjTv)
        pillExpandedGroup.addView(pillGhostPrTv)

        pillCompactBtn = makeHudAction("–") {
            isBottomPillCompact = !isBottomPillCompact
            pillExpandedGroup.visibility = if (isBottomPillCompact) View.GONE else View.VISIBLE
            pillCompactBtn.text = if (isBottomPillCompact) "+" else "–"
        }

        metricsRow.addView(pillRiderBadge)
        metricsRow.addView(pillWattsTv)
        metricsRow.addView(pillZoneBadge)
        metricsRow.addView(pillExpandedGroup)
        metricsRow.addView(pillCompactBtn)

        root.addView(pillWorkoutRow)
        root.addView(metricsRow)

        var initialX = 0
        var initialY = 0
        var touchX = 0f
        var touchY = 0f
        root.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = params.x
                    initialY = params.y
                    touchX = event.rawX
                    touchY = event.rawY
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    params.x = initialX + (event.rawX - touchX).roundToInt()
                    params.y = initialY - (event.rawY - touchY).roundToInt()
                    runCatching { windowManager?.updateViewLayout(root, params) }
                    true
                }
                else -> false
            }
        }

        bottomPillView = root
        windowManager?.addView(root, params)
    }

    private fun toggleQuickControlsPopover() {
        if (quickControlsOverlay != null) {
            dismissQuickControls()
            return
        }
        val panel = QuickControlsPanel.buildView(this) { dismissQuickControls() }
        panel.setOnTouchListener { _, event ->
            if (event.action == MotionEvent.ACTION_OUTSIDE) {
                dismissQuickControls()
                true
            } else {
                false
            }
        }
        val params = WindowManager.LayoutParams(
            500,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayWindowType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.END
            x = 18
            y = 72
        }
        quickControlsOverlay = panel
        runCatching { windowManager?.addView(panel, params) }
    }

    private fun dismissQuickControls() {
        quickControlsOverlay?.let { runCatching { windowManager?.removeView(it) } }
        quickControlsOverlay = null
    }

    private fun applyVisibilityForForeground(inCycleStudio: Boolean) {
        val externalVisible = !inCycleStudio
        if (inCycleStudio) dismissQuickControls()
        topChromeContainer?.visibility = if (externalVisible) View.VISIBLE else View.GONE
        bottomPillView?.visibility = if (externalVisible && showBottomMetricsPill) View.VISIBLE else View.GONE
    }

    // ==================== REACTIVE OBSERVERS ====================
    private fun startStateObservers() {
        // 1) Auto-hide while CycleStudio is foreground; auto-show over SmartTube / external apps
        scope.launch {
            RideSessionManager.cycleStudioForeground.collect { inCycleStudio ->
                applyVisibilityForForeground(inCycleStudio)
            }
        }

        // 2) Live Header Clock
        scope.launch {
            val fmt = SimpleDateFormat("h:mm a", Locale.US)
            while (isActive) {
                chromeClockTv.text = fmt.format(Date())
                delay(15_000L)
            }
        }

        // 3) Live Telemetry + Session + Rider + HR updates (cached & throttled for smooth video)
        scope.launch {
            combine(
                RideSessionManager.telemetry,
                RideSessionManager.session,
                RideSessionManager.activeRider,
                RideSessionManager.hrState
            ) { snap, sess, rider, hr ->
                arrayOf(snap, sess, rider, hr)
            }.collect { arr ->
                val snap = arr[0] as TelemetrySnapshot
                val sess = arr[1] as RideSessionState
                val rider = arr[2] as RiderProfile
                val hr = arr[3] as HrState

                // Top Chrome Bar updates only when chrome state actually changes
                val avatarKey = "${rider.id}|${rider.photoPath}|${rider.avatarColor}|${rider.initials}"
                if (avatarKey != lastChromeAvatarKey) {
                    lastChromeAvatarKey = avatarKey
                    chromeRiderAvatarHolder.removeAllViews()
                    chromeRiderAvatarHolder.addView(UiKit.makeAvatarView(this@FloatingHudService, rider, 34, 13f))
                    pillRiderBadge.text = rider.initials
                    pillRiderBadge.background = circleDrawable(rider.avatarColor)
                }

                val hzDisplay = if (snap.packetsPerSec >= 15f) 30 else snap.packetsPerSec.roundToInt()
                val displayTitle = when {
                    sess.isRecording && sess.activeWorkout != null -> "${sess.title} • ${sess.intensityBiasPct}% • ${sess.inZonePct}% In-Zone"
                    sess.isRecording -> sess.title
                    sess.armedForPedalStart -> "Ready: ${sess.armedTitle}"
                    else -> ""
                }
                val chromeKey = "${rider.name}|$displayTitle|${sess.beforePhotoPath.isNotBlank()}|${snap.status}|$hzDisplay|${hr.isConnected}|${hr.bpm}|${sess.isRecording}|${sess.isPaused}|${sess.armedForPedalStart}|${sess.autoPausedByZeroRpm}"
                if (chromeKey != lastChromeKey) {
                    lastChromeKey = chromeKey
                    chromeRiderNameTv.text = rider.name
                    chromeRideTitleTv.text = displayTitle
                    chromeRideTitleTv.setTextColor(
                        Color.parseColor(if (sess.isRecording) "#E2E8F0" else "#94A3B8")
                    )

                    if (sess.beforePhotoPath.isNotBlank()) {
                        chromeBeforeBtn.text = "BEFORE OK"
                        chromeBeforeBtn.background = UiKit.pillDrawable("#0B291E", "#10B981")
                        chromeBeforeBtn.setTextColor(Color.parseColor("#6EE7B7"))
                    } else {
                        chromeBeforeBtn.text = "BEFORE PIC"
                        chromeBeforeBtn.background = UiKit.pillDrawable("#1E293B", "#334155")
                        chromeBeforeBtn.setTextColor(Color.parseColor("#CBD5E1"))
                    }

                    when (snap.status) {
                        ConnectionStatus.CONNECTED -> {
                            chromeSensorPill.text = "PELOTON LIVE • $hzDisplay Hz"
                            chromeSensorPill.setTextColor(Color.parseColor("#6EE7B7"))
                            chromeSensorPill.background = UiKit.pillDrawable("#0B291E", "#10B981")
                        }
                        ConnectionStatus.SIMULATOR -> {
                            chromeSensorPill.text = "DEMO SIMULATOR"
                            chromeSensorPill.setTextColor(Color.parseColor("#7DD3FC"))
                            chromeSensorPill.background = UiKit.pillDrawable("#0C2538", "#0EA5E9")
                        }
                        ConnectionStatus.CONNECTING -> {
                            chromeSensorPill.text = "CONNECTING..."
                            chromeSensorPill.setTextColor(Color.parseColor("#FDE68A"))
                            chromeSensorPill.background = UiKit.pillDrawable("#2A2210", "#F59E0B")
                        }
                        ConnectionStatus.ERROR -> {
                            chromeSensorPill.text = "SENSOR ERROR"
                            chromeSensorPill.setTextColor(Color.parseColor("#FCA5A5"))
                            chromeSensorPill.background = UiKit.pillDrawable("#2D1215", "#EF4444")
                        }
                    }

                    if (hr.isConnected && hr.bpm > 0) {
                        val hrz = RideSessionManager.currentHrZone(hr.bpm)
                        chromeHrPill.text = "HR ${hr.bpm} • ${hrz.shortName}"
                        chromeHrPill.setTextColor(Color.WHITE)
                        chromeHrPill.background = UiKit.pillDrawable(hrz.colorHex, hrz.colorHex)
                    } else {
                        chromeHrPill.text = "HR: PAIR"
                        chromeHrPill.setTextColor(Color.parseColor("#FDA4AF"))
                        chromeHrPill.background = UiKit.pillDrawable("#241118", "#9F1239")
                    }

                    if (!sess.isRecording) {
                        chromeRideActionBtn.text = if (sess.armedForPedalStart) "PEDAL TO START" else "START RIDE"
                        chromeRideActionBtn.background = UiKit.pillDrawable("#059669", "#10B981")
                        chromeFinishBtn.visibility = View.GONE
                    } else {
                        chromeRideActionBtn.text = when {
                            sess.isPaused && sess.autoPausedByZeroRpm -> "AUTO-PAUSED"
                            sess.isPaused -> "RESUME"
                            else -> "PAUSE"
                        }
                        chromeRideActionBtn.background = if (sess.isPaused) {
                            UiKit.pillDrawable("#D97706", "#F59E0B")
                        } else {
                            UiKit.pillDrawable("#1E293B", "#475569")
                        }
                        chromeFinishBtn.visibility = View.VISIBLE
                    }
                }

                // Bottom Telemetry Pill updates throttled to 4 Hz when visible
                if (bottomPillView?.visibility != View.VISIBLE) return@collect
                val now = System.currentTimeMillis()
                if (now - lastPillUpdateMs < 250L) return@collect
                lastPillUpdateMs = now

                val w = snap.watts.roundToInt()
                val zone = RideSessionManager.currentZone(snap.watts)
                val kjInt = sess.totalKj.roundToInt()
                val ghostInt = sess.ghostDeltaKj?.roundToInt()
                val hasWk = sess.activeWorkout != null && sess.isRecording
                val pillKey = "$w|${zone.shortName}|${snap.cadenceRpm}|${snap.resistance}|${hr.bpm}|${sess.isRecording}|${sess.armedForPedalStart}|${sess.isPaused}|${sess.elapsedSec}|$kjInt|$ghostInt|${sess.accountabilityAlert}|$hasWk|${sess.segmentRemainingSec}|${sess.targetWatts}|${sess.currentSegment?.label}|${sess.nextSegment?.label}|${sess.nextTargetWatts}"
                if (pillKey == lastPillKey) return@collect
                lastPillKey = pillKey

                // Update Structured Workout HUD strip if riding a workout over SmartTube
                if (hasWk) {
                    pillWorkoutRow.visibility = View.VISIBLE
                    pillWkTimerTv.text = UiKit.formatDuration(sess.segmentRemainingSec)
                    pillWkLabelTv.text = sess.currentSegment?.label ?: "Workout"
                    pillWkTargetTv.text = "TGT ${sess.targetWatts} W"
                    val (nudgeText, nudgeHex, inZone) = PowerTargetGaugeView.computeCoaching(w, sess.targetWatts)
                    pillWkNudgeTv.text = nudgeText
                    pillWkNudgeTv.setTextColor(Color.parseColor(nudgeHex))
                    pillWkNudgeTv.background = if (inZone) {
                        hudBackground("#0B291E", "#10B981")
                    } else {
                        hudBackground("#1E293B", nudgeHex)
                    }
                    val nxt = sess.nextSegment
                    if (nxt != null) {
                        val warn = sess.segmentRemainingSec in 1..10
                        pillWkNextTv.text = "NEXT: ${nxt.label} (${sess.nextTargetWatts}W)"
                        pillWkNextTv.setTextColor(Color.parseColor(if (warn) "#FDE68A" else "#94A3B8"))
                    } else {
                        pillWkNextTv.text = "FINAL BLOCK"
                        pillWkNextTv.setTextColor(Color.parseColor("#6EE7B7"))
                    }
                } else {
                    pillWorkoutRow.visibility = View.GONE
                }

                pillWattsTv.text = "$w W"
                pillWattsTv.setTextColor(Color.parseColor(if (w >= 15) zone.colorHex else "#38BDF8"))
                pillZoneBadge.text = zone.shortName
                pillZoneBadge.background = hudBackground(zone.colorHex, zone.colorHex)
                pillCadenceTv.text = "CAD ${snap.cadenceRpm}"
                pillResistanceTv.text = "RES ${snap.resistance}"
                if (hr.bpm > 0) {
                    pillHrTv.visibility = View.VISIBLE
                    pillHrTv.text = "HR ${hr.bpm}"
                } else {
                    pillHrTv.visibility = View.GONE
                }
                if (!sess.isRecording && sess.armedForPedalStart) {
                    pillTimeKjTv.text = "PEDAL TO START"
                    pillTimeKjTv.setTextColor(Color.parseColor("#6EE7B7"))
                } else {
                    val m = sess.elapsedSec / 60
                    val s = sess.elapsedSec % 60
                    val pauseTag = if (sess.isPaused) "  PAUSED" else ""
                    pillTimeKjTv.text = String.format("%02d:%02d  •  %d kJ%s", m, s, kjInt, pauseTag)
                    pillTimeKjTv.setTextColor(Color.parseColor(if (sess.isPaused) "#FDE68A" else "#CBD5E1"))
                }

                if (sess.isRecording && ghostInt != null) {
                    val sign = if (ghostInt >= 0) "+" else ""
                    pillGhostPrTv.text = "PR $sign$ghostInt kJ"
                    if (ghostInt >= 0) {
                        pillGhostPrTv.setTextColor(Color.parseColor("#6EE7B7"))
                        pillGhostPrTv.background = hudBackground("#0B291E", "#10B981")
                    } else {
                        pillGhostPrTv.setTextColor(Color.parseColor("#FDE68A"))
                        pillGhostPrTv.background = hudBackground("#3B1318", "#F59E0B")
                    }
                    pillGhostPrTv.visibility = View.VISIBLE
                } else {
                    pillGhostPrTv.visibility = View.GONE
                }

                val pillRadius = if (hasWk) 26f else 999f
                bottomPillView?.background = when {
                    sess.accountabilityAlert -> hudBackground("#E8291407", "#F59E0B", strokeWidth = 3, radius = pillRadius)
                    w >= 15 -> hudBackground("#DC0B1018", zone.colorHex, strokeWidth = 3, radius = pillRadius)
                    else -> hudBackground("#DC0B1018", "#334155", strokeWidth = 2, radius = pillRadius)
                }
            }
        }
    }

    // ==================== STYLING HELPERS ====================
    private fun topBarBackground(): LayerDrawable {
        val border = GradientDrawable().apply { setColor(Color.parseColor("#1E293B")) }
        val fill = GradientDrawable().apply { setColor(Color.parseColor("#F0080B10")) }
        return LayerDrawable(arrayOf(border, fill)).apply {
            setLayerInset(1, 0, 0, 0, 2)
        }
    }

    private fun makeIconPill(
        icon: AppIcon,
        iconColor: String,
        label: String,
        fillHex: String,
        strokeHex: String,
        textColor: String,
        compact: Boolean = false,
        onClick: () -> Unit
    ): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(if (compact) 12 else 14, if (compact) 6 else 8, if (compact) 14 else 16, if (compact) 6 else 8)
            background = UiKit.pillDrawable(fillHex, strokeHex)
            addView(
                UiKit.makeIconView(this@FloatingHudService, icon, if (compact) 18 else 20, iconColor).apply {
                    layoutParams = LinearLayout.LayoutParams(if (compact) 18 else 20, if (compact) 18 else 20).apply { rightMargin = 6 }
                }
            )
            addView(
                TextView(this@FloatingHudService).apply {
                    text = label
                    textSize = if (compact) 12.5f else 13.5f
                    typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                    setTextColor(Color.parseColor(textColor))
                }
            )
            setOnClickListener { onClick() }
        }
    }

    private fun makeChromeAction(
        label: String,
        fillHex: String,
        strokeHex: String,
        textColorHex: String,
        marginLeft: Int = 0,
        onClick: () -> Unit
    ): TextView {
        return TextView(this).apply {
            text = label
            textSize = 12.5f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(Color.parseColor(textColorHex))
            setPadding(15, 8, 15, 8)
            background = UiKit.pillDrawable(fillHex, strokeHex)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { leftMargin = marginLeft }
            setOnClickListener { onClick() }
        }
    }

    private fun makeHudMetric(text: String, colorHex: String, sizeSp: Float): TextView {
        return TextView(this).apply {
            this.text = text
            textSize = sizeSp
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(Color.parseColor(colorHex))
            isSingleLine = true
            setPadding(9, 0, 9, 0)
        }
    }

    private fun makeHudAction(label: String, onClick: () -> Unit): TextView {
        return TextView(this).apply {
            text = label
            textSize = 13.5f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(Color.WHITE)
            isSingleLine = true
            setPadding(14, 6, 14, 6)
            background = hudBackground("#1E293B", "#475569")
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { leftMargin = 8 }
            setOnClickListener { onClick() }
        }
    }

    private fun hudBackground(fillHex: String, strokeHex: String, strokeWidth: Int = 2, radius: Float = 999f): GradientDrawable {
        return GradientDrawable().apply {
            cornerRadius = radius
            setColor(Color.parseColor(fillHex))
            setStroke(strokeWidth, Color.parseColor(strokeHex))
        }
    }

    private fun circleDrawable(fillHex: String): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(Color.parseColor(fillHex))
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(CHANNEL_ID, "CycleStudio Floating HUD", NotificationManager.IMPORTANCE_LOW)
            val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(ch)
        }
    }

    private fun buildNotification(): Notification {
        val openIntent = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stopIntent = PendingIntent.getService(
            this, 1, Intent(this, FloatingHudService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        return builder
            .setContentTitle("CycleStudio Chrome & HUD Active")
            .setContentText("Live Peloton telemetry & Back bar over external apps")
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentIntent(openIntent)
            .addAction(
                Notification.Action.Builder(null, "Stop HUD", stopIntent).build()
            )
            .build()
    }
}
