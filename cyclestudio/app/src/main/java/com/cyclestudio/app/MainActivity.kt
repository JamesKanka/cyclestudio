package com.cyclestudio.app

import android.app.AlertDialog
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.cyclestudio.app.ble.FtmsState
import com.cyclestudio.app.ble.HrState
import com.cyclestudio.app.data.HrZone
import com.cyclestudio.app.data.PowerZone
import com.cyclestudio.app.data.RideMode
import com.cyclestudio.app.data.RideRecord
import com.cyclestudio.app.data.RiderProfile
import com.cyclestudio.app.export.FitExporter
import com.cyclestudio.app.music.RadioState
import com.cyclestudio.app.music.WorkoutRadioPlayer
import com.cyclestudio.app.sensor.ConnectionStatus
import com.cyclestudio.app.sensor.TelemetrySnapshot
import com.cyclestudio.app.server.CompanionWebServer
import com.cyclestudio.app.service.FloatingHudService
import com.cyclestudio.app.service.RideSessionManager
import com.cyclestudio.app.service.RideSessionState
import com.cyclestudio.app.ui.AppIcon
import com.cyclestudio.app.ui.ArcadePane
import com.cyclestudio.app.ui.BleHrDialog
import com.cyclestudio.app.ui.CompanionQrDialog
import com.cyclestudio.app.ui.FamilyLeaderboardPane
import com.cyclestudio.app.ui.GpxElevationView
import com.cyclestudio.app.ui.MusicPane
import com.cyclestudio.app.ui.PostRideGraphView
import com.cyclestudio.app.ui.PowerSparklineView
import com.cyclestudio.app.ui.PowerTargetGaugeView
import com.cyclestudio.app.ui.ProfileDialogs
import com.cyclestudio.app.ui.QuickControlsPanel
import com.cyclestudio.app.ui.ScreensaverOverlayView
import com.cyclestudio.app.ui.UiKit
import com.cyclestudio.app.ui.VectorIconDrawable
import com.cyclestudio.app.ui.VideoRidePane
import com.cyclestudio.app.ui.WelcomeOverlayView
import com.cyclestudio.app.ui.WorkoutProfileView
import com.cyclestudio.app.workout.BuiltInWorkouts
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

class MainActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_HUD_ACTION = "cyclestudio_hud_action"
        const val EXTRA_SAVED_RIDE_ID = "cyclestudio_saved_ride_id"
        const val ACTION_OPEN_HR = "open_hr"
        const val ACTION_OPEN_RIDER = "open_rider"
        const val ACTION_OPEN_BEFORE_PIC = "open_before_pic"
        const val ACTION_OPEN_SAVED_RIDE = "open_saved_ride"
    }

    private enum class Tab(val label: String, val icon: AppIcon) {
        JUST_RIDE("Just Ride", AppIcon.RIDE),
        WORKOUTS("Workouts", AppIcon.WORKOUTS),
        ROUTES("Routes", AppIcon.ROUTES),
        ARCADE("Arcade", AppIcon.ARCADE),
        VIDEO("Videos", AppIcon.VIDEO),
        MUSIC("Music", AppIcon.MUSIC),
        FAMILY("Family", AppIcon.FAMILY),
        APPS("Apps & HUD", AppIcon.APPS),
        HISTORY("History", AppIcon.HISTORY)
    }

    private var activeTab = Tab.JUST_RIDE
    private var isDemoMode = false
    private var lastSparklineMs = 0L
    private var autoHudOnAppLaunch = true
    private var showHiddenSystemApps = false
    private var selectedWorkoutCategory = "All"
    private var selectedWorkoutDuration = "All"
    private val wkCatButtons = mutableMapOf<String, Button>()
    private val wkDurButtons = mutableMapOf<String, Button>()

    // Full-screen Welcome Overlay & Ambient Screensaver (3m idle -> screensaver, 15m idle -> standby)
    private lateinit var welcomeOverlay: WelcomeOverlayView
    private lateinit var screensaverOverlay: ScreensaverOverlayView
    private var lastUserActivityMs = System.currentTimeMillis()
    private var screensaverEnabled = true
    private var screensaverActive = false
    private var standbyTriggered = false
    private var activityResumed = false
    private val screensaverIdleMs = 3L * 60L * 1000L
    private val standbyIdleMs = 15L * 60L * 1000L

    // Header widgets
    private lateinit var riderPillLayout: LinearLayout
    private lateinit var riderAvatarHolder: FrameLayout
    private var lastHeaderAvatarKey: String = ""
    private var lastHeaderChromeKey: String = ""
    private var lastJrZoneKey: String = ""
    private var justRidePedalStartSinceMs: Long = 0L
    private lateinit var riderNameTv: TextView
    private lateinit var hrPillTv: TextView
    private lateinit var sensorStatusPill: TextView
    private lateinit var clockTv: TextView
    private lateinit var beforePhotoBtn: Button
    private lateinit var rideActionBtn: Button
    private lateinit var finishRideBtn: Button
    private lateinit var floatHudBtn: Button

    // Sidebar + mini music player + content
    private data class NavRowRef(val container: LinearLayout, val accentBar: View, val iconDrawable: VectorIconDrawable, val label: TextView)
    private val navRows = mutableMapOf<Tab, NavRowRef>()
    private val tabViews = mutableMapOf<Tab, View>()
    private lateinit var contentFrame: FrameLayout
    private lateinit var miniMusicTitleTv: TextView
    private lateinit var miniMusicPlayBtn: Button

    // Music pane
    private lateinit var musicPane: MusicPane

    // Tab 1: Just Ride
    private lateinit var jrCadenceTv: TextView
    private lateinit var jrResistanceTv: TextView
    private lateinit var jrOutputTv: TextView
    private lateinit var jrZoneBadge: TextView
    private lateinit var jrWkgTv: TextView
    private lateinit var jrSpeedTv: TextView
    private lateinit var jrDistTv: TextView
    private lateinit var jrKjTv: TextView
    private lateinit var jrHrTv: TextView
    private lateinit var jrTimeTv: TextView
    private lateinit var jrSparkline: PowerSparklineView

    // Tab 2: Workouts
    private lateinit var workoutBrowseView: LinearLayout
    private lateinit var workoutListContainer: LinearLayout
    private lateinit var workoutActiveView: LinearLayout
    private lateinit var wkGhostModeBtn: Button
    private lateinit var wkTitleTv: TextView
    private lateinit var wkCueTv: TextView
    private lateinit var wkUpNextTv: TextView
    private lateinit var wkInZonePillTv: TextView
    private lateinit var wkBiasTv: TextView
    private lateinit var wkVoiceBtn: Button
    private lateinit var wkPowerGauge: PowerTargetGaugeView
    private lateinit var wkSegTimerTv: TextView
    private lateinit var wkTargetWattsTv: TextView
    private lateinit var wkActualWattsTv: TextView
    private lateinit var wkTargetCadTv: TextView
    private lateinit var wkActualCadTv: TextView
    private lateinit var wkResistanceTv: TextView
    private lateinit var wkGhostTv: TextView
    private lateinit var wkProfileView: WorkoutProfileView

    // Tab 3: Routes (GPX)
    private lateinit var routeBrowseView: LinearLayout
    private lateinit var routeListContainer: LinearLayout
    private lateinit var routeActiveView: LinearLayout
    private lateinit var rtTitleTv: TextView
    private lateinit var rtGradeTv: TextView
    private lateinit var rtRecResTv: TextView
    private lateinit var rtCurResTv: TextView
    private lateinit var rtWattsTv: TextView
    private lateinit var rtSpeedTv: TextView
    private lateinit var rtDistRemTv: TextView
    private lateinit var rtEleGainTv: TextView
    private lateinit var rtElevationView: GpxElevationView

    // Tab 4: Arcade
    private lateinit var arcadePane: ArcadePane

    // Tab 5: Video
    private lateinit var videoPane: VideoRidePane

    // Tab 6: Family Leaderboard
    private lateinit var familyPane: FamilyLeaderboardPane

    // Tab 7: Apps & HUD
    private lateinit var companionQrImg: ImageView
    private lateinit var companionUrlTv: TextView
    private var lastCompanionQrUrl = ""
    private lateinit var accountabilityStatusTv: TextView
    private lateinit var ftmsStatusTv: TextView
    private lateinit var ftmsToggleBtn: Button
    private lateinit var appsGridContainer: LinearLayout
    private lateinit var updatePillBtn: Button
    private lateinit var otaStatusTv: TextView
    private lateinit var otaActionBtn: Button

    // Tab 8: History
    private lateinit var histHeaderTv: TextView
    private lateinit var histStatsContainer: LinearLayout
    private lateinit var histZonesContainer: LinearLayout
    private lateinit var histRidesContainer: LinearLayout

    private val importFileLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) handleImportedFile(uri)
    }

    // Sleep wheel sensor LED cleanly when screen turns OFF, and reconnect + show Welcome picker on wake!
    private val screenWakeReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    videoPane.onWorkoutPausedChanged(true)
                    val sess = RideSessionManager.session.value
                    val cadence = RideSessionManager.telemetry.value.cadenceRpm
                    // Safety net: if rider steps off after >5 min of riding and screen sleeps, auto-save so no ride is ever lost!
                    if (sess.isRecording && sess.elapsedSec > 300 && (sess.isPaused || cadence <= 2)) {
                        val saved = RideSessionManager.finishAndSaveRide()
                        if (saved != null) {
                            RideSessionManager.notifyAutoSaved(saved)
                        }
                    }
                    if (!RideSessionManager.session.value.isRecording || RideSessionManager.session.value.isPaused) {
                        RideSessionManager.sensorClient.stop()
                    }
                }
                Intent.ACTION_SCREEN_ON -> {
                    restoreSystemScreenTimeout()
                    wakeFromScreensaver(resetIdle = true)
                    if (RideSessionManager.telemetry.value.status != ConnectionStatus.SIMULATOR) {
                        RideSessionManager.sensorClient.start()
                    }
                    refreshHistoryTab()
                    familyPane.refresh()
                    if (!RideSessionManager.session.value.isRecording) {
                        showWelcomePicker()
                    }
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        // Must configure edge-to-edge BEFORE setContentView so WindowManager grants full 1920x1080 (not 1920x1008)!
        enableImmersiveMode()

        RideSessionManager.init(applicationContext)
        CompanionWebServer.start()
        screensaverEnabled = getSharedPreferences("cyclestudio_prefs", Context.MODE_PRIVATE)
            .getBoolean("screensaver_enabled", true)
        lastUserActivityMs = System.currentTimeMillis()
        restoreSystemScreenTimeout()

        setContentView(buildRootUi())
        enableImmersiveMode()
        selectTab(Tab.JUST_RIDE)

        // Show 5-person Welcome screen on fresh launch if no ride is active
        if (!RideSessionManager.session.value.isRecording) {
            showWelcomePicker()
        }

        registerReceiver(
            screenWakeReceiver,
            IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_SCREEN_OFF)
            }
        )

        // Live header clock + Ambient Screensaver (3m) & Hardware Standby (15m) idle watcher
        lifecycleScope.launch {
            val fmt = SimpleDateFormat("h:mm a", Locale.US)
            while (isActive) {
                clockTv.text = fmt.format(Date())
                checkIdleScreensaverAndStandby()
                delay(10_000L)
            }
        }

        // Music radio state listener for Music tab + Sidebar mini-player
        lifecycleScope.launch {
            WorkoutRadioPlayer.state.collect { st: RadioState ->
                musicPane.renderRadioState(st)
                miniMusicTitleTv.text = st.currentStation?.name ?: "Workout Radio"
                miniMusicPlayBtn.text = if (st.isPlaying) "Pause" else "Play"
            }
        }

        lifecycleScope.launch {
            combine(
                RideSessionManager.telemetry,
                RideSessionManager.session,
                RideSessionManager.activeRider,
                RideSessionManager.hrState,
                RideSessionManager.ftmsState
            ) { snap, sess, rider, hr, ftms ->
                arrayOf(snap, sess, rider, hr, ftms)
            }.collect { arr ->
                renderAll(
                    arr[0] as TelemetrySnapshot,
                    arr[1] as RideSessionState,
                    arr[2] as RiderProfile,
                    arr[3] as HrState,
                    arr[4] as FtmsState
                )
            }
        }

        lifecycleScope.launch {
            RideSessionManager.workouts.collect { refreshWorkoutList() }
        }

        lifecycleScope.launch {
            RideSessionManager.routes.collect { refreshRouteList() }
        }

        lifecycleScope.launch {
            RideSessionManager.remoteVideoUrl.collect { url ->
                if (!url.isNullOrBlank()) {
                    RideSessionManager.clearRemoteVideoUrl()
                    welcomeOverlay.visibility = View.GONE
                    selectTab(Tab.VIDEO)
                    videoPane.loadUrl(url)
                    Toast.makeText(this@MainActivity, "Loaded video from Companion Portal", Toast.LENGTH_SHORT).show()
                }
            }
        }

        lifecycleScope.launch {
            RideSessionManager.syncNotification.collect { msg ->
                if (!msg.isNullOrBlank()) {
                    RideSessionManager.clearSyncNotification()
                    Toast.makeText(this@MainActivity, msg, Toast.LENGTH_LONG).show()
                }
            }
        }

        handleHudDeepLinkIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        activityResumed = true
        restoreSystemScreenTimeout()
        wakeFromScreensaver(resetIdle = true)
        RideSessionManager.setCycleStudioForeground(true)
        videoPane.refreshHubFavoritesShelf()
        if (activeTab == Tab.ARCADE) arcadePane.onHostResumed()
        com.cyclestudio.app.export.CloudScoreboardSync.syncIfDue()
        checkOtaUpdates(force = false)
    }

    override fun onPause() {
        super.onPause()
        activityResumed = false
        arcadePane.onHostPaused()
        RideSessionManager.setCycleStudioForeground(false)
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (ev.action == MotionEvent.ACTION_DOWN) {
            if (screensaverActive) {
                wakeFromScreensaver(resetIdle = true)
                return true // Consume the waking tap so it doesn't click anything underneath
            }
            lastUserActivityMs = System.currentTimeMillis()
        }
        return super.dispatchTouchEvent(ev)
    }

    private fun checkIdleScreensaverAndStandby() {
        if (!screensaverEnabled || !activityResumed) return
        val sess = RideSessionManager.session.value
        val snap = RideSessionManager.telemetry.value
        val busy = snap.cadenceRpm >= 5 ||
            (sess.isRecording && !sess.isPaused) ||
            (::arcadePane.isInitialized && arcadePane.isGameRunning())
        if (busy) {
            lastUserActivityMs = System.currentTimeMillis()
            if (screensaverActive) wakeFromScreensaver(resetIdle = false)
            return
        }

        val idleMs = System.currentTimeMillis() - lastUserActivityMs
        if (idleMs >= standbyIdleMs) {
            if (!standbyTriggered) enterHardwareStandby()
        } else if (idleMs >= screensaverIdleMs) {
            val minsLeft = ((standbyIdleMs - idleMs + 59_999L) / 60_000L).toInt().coerceAtLeast(1)
            if (!screensaverActive) {
                enterScreensaver(minsLeft)
            } else if (::screensaverOverlay.isInitialized) {
                screensaverOverlay.refresh(minsLeft)
            }
        }
    }

    private fun enterScreensaver(minsUntilStandby: Int) {
        if (!::screensaverOverlay.isInitialized) return
        screensaverActive = true
        standbyTriggered = false
        screensaverOverlay.setBlackout(false)
        screensaverOverlay.refresh(minsUntilStandby)
        screensaverOverlay.alpha = 0f
        screensaverOverlay.visibility = View.VISIBLE
        screensaverOverlay.animate().cancel()
        screensaverOverlay.animate().alpha(1f).setDuration(550L).start()

        // Calm dimmed ambient glow while waiting for 15-minute hardware standby
        window.attributes = window.attributes.apply {
            screenBrightness = 0.14f
        }
        // Stop wheel sensor polling so the Peloton flywheel LED stops blinking immediately during screensaver!
        if (!RideSessionManager.session.value.isRecording || RideSessionManager.session.value.isPaused) {
            RideSessionManager.sensorClient.stop()
        }
    }

    private fun startScreensaverManually() {
        // Jump idle clock straight to 3m so screensaver appears now and still enters standby 12 min later
        lastUserActivityMs = System.currentTimeMillis() - screensaverIdleMs
        enterScreensaver(((standbyIdleMs - screensaverIdleMs) / 60_000L).toInt().coerceAtLeast(1))
    }

    private fun enterHardwareStandby() {
        standbyTriggered = true
        screensaverActive = true
        if (::screensaverOverlay.isInitialized) {
            screensaverOverlay.visibility = View.VISIBLE
            screensaverOverlay.alpha = 1f
            screensaverOverlay.setBlackout(true)
        }
        window.attributes = window.attributes.apply {
            screenBrightness = 0.01f
        }
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        // Temporarily set Android's screen_off_timeout to 15s (saving original) so hardware backlight powers OFF right on time
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.System.canWrite(this)) {
            runCatching {
                val prefs = getSharedPreferences("cyclestudio_prefs", Context.MODE_PRIVATE)
                if (!prefs.contains("saved_system_screen_timeout")) {
                    val orig = Settings.System.getInt(contentResolver, Settings.System.SCREEN_OFF_TIMEOUT, 1_800_000)
                    if (orig > 30_000) {
                        prefs.edit().putInt("saved_system_screen_timeout", orig).apply()
                    }
                }
                Settings.System.putInt(contentResolver, Settings.System.SCREEN_OFF_TIMEOUT, 15_000)
            }
        }
    }

    private fun wakeFromScreensaver(resetIdle: Boolean) {
        if (resetIdle) lastUserActivityMs = System.currentTimeMillis()
        if (!screensaverActive && !standbyTriggered) return
        screensaverActive = false
        standbyTriggered = false
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.attributes = window.attributes.apply {
            screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
        }
        restoreSystemScreenTimeout()
        // Immediately reconnect 30 Hz Peloton flywheel sensor on wake from screensaver
        if (RideSessionManager.telemetry.value.status != ConnectionStatus.SIMULATOR) {
            RideSessionManager.sensorClient.start()
        }
        if (::screensaverOverlay.isInitialized && screensaverOverlay.visibility == View.VISIBLE) {
            screensaverOverlay.animate().cancel()
            screensaverOverlay.animate().alpha(0f).setDuration(180L).withEndAction {
                screensaverOverlay.visibility = View.GONE
                screensaverOverlay.setBlackout(false)
            }.start()
        }
    }

    private fun restoreSystemScreenTimeout() {
        val prefs = getSharedPreferences("cyclestudio_prefs", Context.MODE_PRIVATE)
        if (!prefs.contains("saved_system_screen_timeout")) return
        val orig = prefs.getInt("saved_system_screen_timeout", 1_800_000)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.System.canWrite(this)) {
            runCatching {
                Settings.System.putInt(contentResolver, Settings.System.SCREEN_OFF_TIMEOUT, orig)
                prefs.edit().remove("saved_system_screen_timeout").apply()
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleHudDeepLinkIntent(intent)
    }

    private fun handleHudDeepLinkIntent(intent: Intent?) {
        val action = intent?.getStringExtra(EXTRA_HUD_ACTION) ?: return
        intent.removeExtra(EXTRA_HUD_ACTION)
        welcomeOverlay.visibility = View.GONE
        when (action) {
            ACTION_OPEN_HR -> BleHrDialog.show(this, lifecycleScope)
            ACTION_OPEN_RIDER -> showWelcomePicker()
            ACTION_OPEN_BEFORE_PIC -> openBeforePhotoCapture()
            ACTION_OPEN_SAVED_RIDE -> {
                val rideId = intent.getLongExtra(EXTRA_SAVED_RIDE_ID, -1L)
                refreshHistoryTab()
                familyPane.refresh()
                val saved = if (rideId > 0L) RideSessionManager.db.getRideById(rideId) else null
                if (saved != null) {
                    showRideDetailDialog(saved)
                }
            }
        }
    }

    private fun openBeforePhotoCapture() {
        val rider = RideSessionManager.activeRider.value
        com.cyclestudio.app.camera.CameraCaptureDialog.show(
            context = this,
            title = "Before-Ride Photo",
            subtitle = "${rider.name} — ready to ride! Will stitch with your After photo on Finish."
        ) { bmp ->
            val path = com.cyclestudio.app.camera.PhotoCardGenerator.saveRawRidePhoto(bmp, "before_u${rider.id}", RideSessionManager.photosDir())
            RideSessionManager.setBeforePhoto(path)
            Toast.makeText(this, "Before photo saved! Snap an After photo when you finish.", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) enableImmersiveMode()
    }

    /** Hides the Peloton bottom system navigation bar cleanly in sticky immersive mode. */
    private fun enableImmersiveMode() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.setDecorFitsSystemWindows(false)
            findViewById<View>(android.R.id.content)?.setOnApplyWindowInsetsListener { v, _ ->
                v.setPadding(0, 0, 0, 0)
                WindowInsets.CONSUMED
            }
            window.insetsController?.let { controller ->
                controller.hide(WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars())
                controller.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = (
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
                    View.SYSTEM_UI_FLAG_FULLSCREEN or
                    View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                    View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                    View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or
                    View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                )
        }
    }

    private fun checkOtaUpdates(force: Boolean) {
        com.cyclestudio.app.update.AppUpdater.checkForUpdate(this, force = force) { info, msg ->
            if (::otaStatusTv.isInitialized) {
                otaStatusTv.text = if (info != null && info.notes.isNotBlank()) {
                    "Update available: v${info.versionName} — ${info.notes}"
                } else {
                    msg
                }
            }
            if (::otaActionBtn.isInitialized) {
                if (info != null) {
                    otaActionBtn.text = "Install v${info.versionName}"
                    otaActionBtn.background = UiKit.pillDrawable("#059669", "#34D399")
                    otaActionBtn.setTextColor(Color.WHITE)
                } else {
                    otaActionBtn.text = "Check for Updates"
                    otaActionBtn.background = UiKit.pillDrawable("#0C2538", "#38BDF8")
                    otaActionBtn.setTextColor(Color.parseColor("#7DD3FC"))
                }
            }
            if (::updatePillBtn.isInitialized) {
                if (info != null) {
                    updatePillBtn.text = "UPDATE v${info.versionName}"
                    updatePillBtn.visibility = View.VISIBLE
                } else {
                    updatePillBtn.visibility = View.GONE
                }
            }
            if (force && info == null) {
                Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun showOtaInstallDialog(info: com.cyclestudio.app.update.UpdateInfo) {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor(UiKit.BG_ROOT))
            setPadding(30, 24, 30, 22)
        }
        box.addView(UiKit.makeLabel(this, "CYCLESTUDIO v${info.versionName} AVAILABLE", 21f, "#34D399", bold = true))
        box.addView(UiKit.makeLabel(this, "Current: v${BuildConfig.VERSION_NAME}  →  New: v${info.versionName}", 13.5f, "#94A3B8").apply {
            setPadding(0, 4, 0, 10)
        })
        if (info.notes.isNotBlank()) {
            box.addView(UiKit.makeLabel(this, info.notes, 14.5f, "#E2E8F0").apply {
                background = UiKit.cardDrawable(UiKit.BG_CARD, UiKit.BORDER_SUBTLE, 12f)
                setPadding(16, 12, 16, 12)
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = 14 }
            })
        }
        val statusTv = UiKit.makeLabel(this, "All rides, profiles, and high scores are preserved.", 13f, "#7DD3FC")
        box.addView(statusTv)
        val progBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progress = 0
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 20).apply { topMargin = 10 }
        }
        box.addView(progBar)

        var dlg: AlertDialog? = null
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = 18 }
        }
        val cancelBtn = UiKit.makeButton(this, "Later", "#1E293B", "#334155") { dlg?.dismiss() }
        lateinit var installBtn: Button
        installBtn = UiKit.makeButton(this, "Download & Install", "#059669", "#34D399") {
            installBtn.isEnabled = false
            installBtn.text = "Downloading..."
            progBar.visibility = View.VISIBLE
            com.cyclestudio.app.update.AppUpdater.downloadAndInstall(
                activity = this,
                info = info,
                onProgress = { pct, st ->
                    progBar.progress = pct
                    statusTv.text = st
                },
                onFinished = { ok, msg ->
                    statusTv.text = msg
                    if (ok) {
                        dlg?.dismiss()
                    } else {
                        installBtn.isEnabled = true
                        installBtn.text = "Retry Download"
                    }
                    Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
                }
            )
        }.apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { leftMargin = 12 }
        }
        row.addView(cancelBtn)
        row.addView(installBtn)
        box.addView(row)
        dlg = AlertDialog.Builder(this).setView(box).create()
        dlg.show()
    }

    override fun onDestroy() {
        super.onDestroy()
        restoreSystemScreenTimeout()
        runCatching { unregisterReceiver(screenWakeReceiver) }
    }

    private fun showWelcomePicker() {
        welcomeOverlay.refresh()
        welcomeOverlay.visibility = View.VISIBLE
    }

    private fun buildRootUi(): View {
        val rootStack = FrameLayout(this).apply {
            setBackgroundColor(Color.parseColor(UiKit.BG_ROOT))
        }

        val shell = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }

        // Left Navigation Sidebar (clean vector icons + active accent rail + mini music player)
        val sidebar = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor(UiKit.BG_SIDEBAR))
            setPadding(14, 22, 14, 16)
            layoutParams = LinearLayout.LayoutParams(236, LinearLayout.LayoutParams.MATCH_PARENT)
        }

        val logo = TextView(this).apply {
            text = "CYCLESTUDIO"
            textSize = 16.5f
            isSingleLine = true
            typeface = Typeface.create("sans-serif-black", Typeface.BOLD)
            setTextColor(Color.WHITE)
            letterSpacing = 0.10f
            setPadding(12, 4, 8, 22)
            // Hidden developer shortcut: long-press logo to toggle sensor simulator
            setOnLongClickListener {
                isDemoMode = !isDemoMode
                RideSessionManager.sensorClient.setSimulatorEnabled(isDemoMode)
                Toast.makeText(
                    this@MainActivity,
                    if (isDemoMode) "Simulator enabled (long-press logo again for Live Bike)" else "Switched back to Live Peloton Sensors",
                    Toast.LENGTH_SHORT
                ).show()
                true
            }
        }
        sidebar.addView(logo)

        for (tab in Tab.entries) {
            val item = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(10, 12, 12, 12)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = 4 }
                setOnClickListener { selectTab(tab) }
            }
            val accentBar = View(this).apply {
                background = UiKit.pillDrawable("#38BDF8")
                visibility = View.INVISIBLE
                layoutParams = LinearLayout.LayoutParams(4, 24).apply { rightMargin = 12 }
            }
            val iconDrawable = VectorIconDrawable(tab.icon, Color.parseColor("#64748B"), 26)
            val iconImg = ImageView(this).apply {
                setImageDrawable(iconDrawable)
                scaleType = ImageView.ScaleType.FIT_CENTER
                layoutParams = LinearLayout.LayoutParams(26, 26).apply { rightMargin = 14 }
            }
            val labelTv = TextView(this).apply {
                text = tab.label
                textSize = 15f
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                setTextColor(Color.parseColor("#94A3B8"))
            }
            item.addView(accentBar)
            item.addView(iconImg)
            item.addView(labelTv)
            navRows[tab] = NavRowRef(item, accentBar, iconDrawable, labelTv)
            sidebar.addView(item)
        }

        sidebar.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(1, 0, 1f) })

        // Compact persistent Mini-Music Controller in sidebar footer
        val miniMusic = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = UiKit.cardDrawable("#111722", "#1E293B", 16f)
            setPadding(14, 12, 14, 12)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = 10 }
        }
        val mmHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setOnClickListener { selectTab(Tab.MUSIC) }
        }
        mmHeader.addView(UiKit.makeIconView(this, AppIcon.MUSIC, 18, "#38BDF8").apply {
            layoutParams = LinearLayout.LayoutParams(18, 18).apply { rightMargin = 8 }
        })
        miniMusicTitleTv = UiKit.makeLabel(this, "Workout Radio", 12.5f, "#E2E8F0", bold = true).apply {
            isSingleLine = true
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        mmHeader.addView(miniMusicTitleTv)
        miniMusic.addView(mmHeader)

        val mmBtns = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = 8 }
        }
        miniMusicPlayBtn = UiKit.makeButton(this, "Play", "#1E293B", "#334155", "#FFFFFF", 12f, 12, 6) {
            WorkoutRadioPlayer.togglePlayPause()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = 6 }
        }
        val mmNextBtn = UiKit.makeButton(this, "Next", "#1E293B", "#334155", "#CBD5E1", 12f, 12, 6) {
            WorkoutRadioPlayer.nextStation()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        mmBtns.addView(miniMusicPlayBtn)
        mmBtns.addView(mmNextBtn)
        miniMusic.addView(mmBtns)
        sidebar.addView(miniMusic)

        val portalQrBtn = UiKit.makeButton(this, "Phone QR", "#101824", "#243044", "#7DD3FC", 12f, 12, 7) {
            CompanionQrDialog.show(this)
        }.apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = 2 }
        }
        sidebar.addView(portalQrBtn)

        // Right Main Column
        val mainCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 16, 24, 16)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f)
        }

        mainCol.addView(buildTopHeader())

        contentFrame = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        }

        tabViews[Tab.JUST_RIDE] = buildJustRideTab()
        tabViews[Tab.WORKOUTS] = buildWorkoutsTab()
        tabViews[Tab.ROUTES] = buildRoutesTab()
        arcadePane = ArcadePane(this)
        tabViews[Tab.ARCADE] = arcadePane
        videoPane = VideoRidePane(this).apply {
            onLaunchExternalApp = { pkg, deepLinkUrl, rideTitle, rideChannel ->
                launchExternalWithHud(pkg, deepLinkUrl, rideTitle, rideChannel)
            }
        }
        tabViews[Tab.VIDEO] = videoPane
        com.cyclestudio.app.data.FavoriteVideoStore.prewarmAllThumbnailsAsync(this) {
            videoPane.refreshHubFavoritesShelf()
        }
        musicPane = MusicPane(this)
        tabViews[Tab.MUSIC] = musicPane
        familyPane = FamilyLeaderboardPane(this) {
            refreshHistoryTab()
            familyPane.refresh()
        }
        tabViews[Tab.FAMILY] = familyPane
        tabViews[Tab.APPS] = buildAppsTab()
        tabViews[Tab.HISTORY] = buildHistoryTab()

        for ((_, v) in tabViews) {
            v.visibility = View.GONE
            contentFrame.addView(v)
        }

        mainCol.addView(contentFrame)
        shell.addView(sidebar)
        shell.addView(mainCol)

        // Full-Screen Welcome Picker Overlay (Netflix-style)
        welcomeOverlay = WelcomeOverlayView(
            context = this,
            onRiderSelected = {
                refreshHistoryTab()
                familyPane.refresh()
                refreshWorkoutList()
                videoPane.refreshHubFavoritesShelf()
            },
            onManageProfiles = {
                ProfileDialogs.showRiderSwitcher(this) {
                    welcomeOverlay.refresh()
                    refreshHistoryTab()
                    familyPane.refresh()
                }
            }
        ).apply {
            visibility = View.GONE
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }

        screensaverOverlay = ScreensaverOverlayView(this).apply {
            visibility = View.GONE
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }

        rootStack.addView(shell)
        rootStack.addView(welcomeOverlay)
        rootStack.addView(screensaverOverlay)
        return rootStack
    }

    private fun buildTopHeader(): View {
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = 14 }
        }

        // Rider Profile Pill -> opens 5-person Welcome picker
        riderPillLayout = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(8, 6, 18, 6)
            background = UiKit.pillDrawable(UiKit.BG_CARD, "#334155")
            setOnClickListener { showWelcomePicker() }
        }
        riderAvatarHolder = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(38, 38).apply { rightMargin = 10 }
        }
        riderNameTv = TextView(this).apply {
            text = "Rider 1"
            textSize = 15f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(Color.WHITE)
        }
        riderPillLayout.addView(riderAvatarHolder)
        riderPillLayout.addView(riderNameTv)

        // Live Peloton sensor pill
        sensorStatusPill = TextView(this).apply {
            text = "CONNECTING..."
            textSize = 12.5f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(Color.parseColor("#FDE68A"))
            setPadding(16, 9, 16, 9)
            background = UiKit.pillDrawable("#2A2210", "#F59E0B")
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { leftMargin = 10 }
        }

        // Bluetooth Heart Rate pill
        hrPillTv = TextView(this).apply {
            text = "HR: PAIR"
            textSize = 12.5f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(Color.parseColor("#FDA4AF"))
            setPadding(16, 9, 16, 9)
            background = UiKit.pillDrawable("#241118", "#9F1239")
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { leftMargin = 10 }
            setOnClickListener { BleHrDialog.show(this@MainActivity, lifecycleScope) }
        }

        updatePillBtn = UiKit.makeButton(this, "UPDATE", "#059669", "#34D399", "#FFFFFF", 12.5f, 14, 9) {
            val info = com.cyclestudio.app.update.AppUpdater.latestAvailable
            if (info != null) showOtaInstallDialog(info)
        }.apply {
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { leftMargin = 10 }
        }

        val spacer = View(this).apply { layoutParams = LinearLayout.LayoutParams(0, 1, 1f) }

        beforePhotoBtn = UiKit.makeButton(this, "BEFORE PIC", "#1E293B", "#334155", "#CBD5E1", 13f, 15, 10) {
            openBeforePhotoCapture()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { rightMargin = 8 }
        }

        rideActionBtn = UiKit.makeButton(this, "START RIDE", "#059669", "#10B981", padH = 20, padV = 10) {
            val sess = RideSessionManager.session.value
            if (!sess.isRecording) {
                RideSessionManager.startFreeRide("Just Ride", RideMode.FREE_RIDE)
            } else {
                RideSessionManager.togglePause()
                videoPane.onWorkoutPausedChanged(RideSessionManager.session.value.isPaused)
            }
        }

        finishRideBtn = UiKit.makeButton(this, "FINISH & SAVE", "#0284C7", "#38BDF8", padH = 18, padV = 10) {
            videoPane.onWorkoutPausedChanged(true)
            val saved = RideSessionManager.finishAndSaveRide()
            if (saved != null) {
                Toast.makeText(
                    this,
                    "Saved \"${saved.title}\" (${saved.totalKj.roundToInt()} kJ) to ${RideSessionManager.activeRider.value.name}'s history!",
                    Toast.LENGTH_LONG
                ).show()
                refreshHistoryTab()
                familyPane.refresh()
                showRideDetailDialog(saved)
            } else {
                Toast.makeText(this, "Ride too short (<5s) — discarded.", Toast.LENGTH_SHORT).show()
            }
        }.apply {
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { leftMargin = 8 }
        }

        floatHudBtn = UiKit.makeButton(this, "Float HUD", "#1E293B", "#334155", "#CBD5E1", 13f, 16, 10) {
            toggleFloatingHud()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { leftMargin = 8 }
        }

        val quickCtrlBtn = LinearLayout(this).apply {
            gravity = Gravity.CENTER
            setPadding(12, 9, 12, 9)
            background = UiKit.pillDrawable("#1E293B", "#334155")
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { leftMargin = 8 }
            addView(UiKit.makeIconView(this@MainActivity, AppIcon.VOLUME, 20, "#CBD5E1"))
            setOnClickListener {
                QuickControlsPanel.showDialog(this@MainActivity) {
                    startScreensaverManually()
                }
            }
        }

        clockTv = TextView(this).apply {
            text = ""
            textSize = 15f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            fontFeatureSettings = "tnum"
            setTextColor(Color.parseColor("#94A3B8"))
            setPadding(12, 0, 4, 0)
        }

        bar.addView(riderPillLayout)
        bar.addView(sensorStatusPill)
        bar.addView(hrPillTv)
        bar.addView(updatePillBtn)
        bar.addView(spacer)
        bar.addView(beforePhotoBtn)
        bar.addView(rideActionBtn)
        bar.addView(finishRideBtn)
        bar.addView(floatHudBtn)
        bar.addView(quickCtrlBtn)
        bar.addView(clockTv)
        return bar
    }

    // ==================== TAB 1: JUST RIDE ====================
    private fun buildJustRideTab(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
        }

        val heroRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1.25f).apply { bottomMargin = 16 }
        }

        val (cadCard, cadTv) = UiKit.makeHeroCard(this, "CADENCE", "RPM", "#A78BFA")
        val (resCard, resTv) = UiKit.makeHeroCard(this, "RESISTANCE", "0–100", "#FB923C")
        val (outCard, outTv) = UiKit.makeHeroCard(this, "OUTPUT", "WATTS", "#38BDF8")

        val zoneRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = 8 }
        }
        jrZoneBadge = TextView(this).apply {
            text = "Z1 • RECOVERY"
            textSize = 13f
            typeface = Typeface.create("sans-serif-black", Typeface.BOLD)
            setTextColor(Color.WHITE)
            setPadding(16, 6, 16, 6)
            background = UiKit.pillDrawable("#64748B")
        }
        jrWkgTv = UiKit.makeLabel(this, "0.00 W/kg", 14f, UiKit.TEXT_MUTED, bold = true).apply { setPadding(14, 0, 0, 0) }
        zoneRow.addView(jrZoneBadge)
        zoneRow.addView(jrWkgTv)
        outCard.addView(zoneRow)

        jrCadenceTv = cadTv
        jrResistanceTv = resTv
        jrOutputTv = outTv

        heroRow.addView(cadCard)
        heroRow.addView(resCard)
        heroRow.addView(outCard)
        root.addView(heroRow)

        val strip = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = UiKit.cardDrawable(UiKit.BG_CARD, UiKit.BORDER_SUBTLE, 18f)
            setPadding(24, 16, 24, 16)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = 16 }
        }
        fun addStripStat(title: String, initial: String, color: String = "#FFFFFF"): TextView {
            val box = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            box.addView(UiKit.makeLabel(this, title, 12f, UiKit.TEXT_DIM, bold = true).apply { gravity = Gravity.CENTER })
            val tv = TextView(this).apply {
                text = initial
                textSize = 24f
                gravity = Gravity.CENTER
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                setTextColor(Color.parseColor(color))
            }
            box.addView(tv)
            strip.addView(box)
            return tv
        }
        jrSpeedTv = addStripStat("SPEED", "0.0 mph")
        jrDistTv = addStripStat("DISTANCE", "0.00 mi")
        jrKjTv = addStripStat("TOTAL OUTPUT", "0 kJ")
        jrHrTv = addStripStat("HEART RATE", "— bpm", "#F43F5E")
        jrTimeTv = addStripStat("ELAPSED", "00:00")
        root.addView(strip)

        val graphCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = UiKit.cardDrawable(UiKit.BG_CARD, UiKit.BORDER_SUBTLE, 18f)
            setPadding(20, 14, 20, 14)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1.0f)
        }
        graphCard.addView(UiKit.makeLabel(this, "LIVE TELEMETRY  •  BLUE = WATTS   PURPLE = CADENCE", 12.5f, UiKit.TEXT_MUTED, bold = true))
        jrSparkline = PowerSparklineView(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        graphCard.addView(jrSparkline)
        root.addView(graphCard)
        return root
    }

    // ==================== TAB 2: WORKOUTS (.ZWO / .MRC) ====================
    private fun buildWorkoutsTab(): View {
        val frame = FrameLayout(this).apply {
            layoutParams = FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
        }

        workoutBrowseView = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
        }

        val topActions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = 12 }
        }
        topActions.addView(UiKit.makeLabel(this, "OPEN-SOURCE WORKOUT LIBRARY (.ZWO / .MRC)", 17.5f, "#FFFFFF", bold = true))
        topActions.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(0, 1, 1f) })

        wkGhostModeBtn = UiKit.makeButton(this, "Ghost: Family PR", "#1E293B", "#FACC15", "#FDE68A", 13f, 16, 10) {
            val next = !RideSessionManager.session.value.ghostFamilyMode
            RideSessionManager.setGhostFamilyMode(next)
            wkGhostModeBtn.text = if (next) "Ghost: Family PR" else "Ghost: My PR"
        }
        topActions.addView(wkGhostModeBtn)

        topActions.addView(UiKit.makeButton(this, "Quick Generator", "#4C1D95", "#8B5CF6", padH = 18, padV = 10) {
            showQuickWorkoutGeneratorDialog()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { leftMargin = 8 }
        })
        topActions.addView(UiKit.makeButton(this, "+ Import .ZWO / .MRC", "#0EA5E9", "#38BDF8", padH = 18, padV = 10) {
            importFileLauncher.launch(arrayOf("*/*"))
        }.apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { leftMargin = 8 }
        })
        workoutBrowseView.addView(topActions)

        val catRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = 10 }
        }
        val categories = listOf("All", "Endurance", "Sweet Spot", "HIIT", "VO2 Max", "Climb", "Test", "Recovery", "Custom")
        for (cat in categories) {
            val btn = UiKit.makeButton(this, cat, UiKit.BG_CARD, "#334155", "#CBD5E1", 12.5f, 14, 7) {
                selectedWorkoutCategory = cat
                refreshWorkoutList()
            }.apply {
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { rightMargin = 6 }
            }
            wkCatButtons[cat] = btn
            catRow.addView(btn)
        }
        catRow.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(0, 1, 1f) })
        val durations = listOf("All" to "Any Length", "SHORT" to "≤20m", "MED" to "30m", "LONG" to "45m+")
        for ((key, label) in durations) {
            val btn = UiKit.makeButton(this, label, UiKit.BG_CARD, "#334155", "#94A3B8", 12f, 12, 7) {
                selectedWorkoutDuration = key
                refreshWorkoutList()
            }.apply {
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { leftMargin = 6 }
            }
            wkDurButtons[key] = btn
            catRow.addView(btn)
        }
        workoutBrowseView.addView(catRow)

        workoutListContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        workoutBrowseView.addView(ScrollView(this).apply {
            addView(workoutListContainer)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
        })

        // Active Workout Player
        workoutActiveView = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            layoutParams = FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
        }

        val wkTop = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = 10 }
        }
        wkTitleTv = UiKit.makeLabel(this, "Workout", 19.5f, "#FFFFFF", bold = true)
        wkInZonePillTv = TextView(this).apply {
            text = "IN-ZONE —"
            textSize = 12.5f
            typeface = Typeface.create("sans-serif-black", Typeface.BOLD)
            setTextColor(Color.parseColor("#6EE7B7"))
            setPadding(12, 5, 12, 5)
            background = UiKit.pillDrawable("#0B291E", "#10B981")
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { leftMargin = 10 }
        }
        wkGhostTv = TextView(this).apply {
            text = ""
            textSize = 12.5f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(Color.parseColor("#6EE7B7"))
            setPadding(12, 5, 12, 5)
            background = UiKit.pillDrawable("#0B291E", "#10B981")
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { leftMargin = 8 }
        }
        wkTop.addView(wkTitleTv)
        wkTop.addView(wkInZonePillTv)
        wkTop.addView(wkGhostTv)
        wkTop.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(0, 1, 1f) })

        // Live Intensity Bias (-5% / 100% / +5%)
        val biasWrap = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = UiKit.pillDrawable(UiKit.BG_CARD, "#334155")
            setPadding(4, 3, 4, 3)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { rightMargin = 8 }
        }
        biasWrap.addView(UiKit.makeButton(this, "-5%", "#1E293B", "#475569", "#FFFFFF", 12f, 11, 5) {
            RideSessionManager.adjustIntensityBias(-5)
        })
        wkBiasTv = TextView(this).apply {
            text = "100%"
            textSize = 13f
            typeface = Typeface.create("sans-serif-black", Typeface.BOLD)
            setTextColor(Color.parseColor("#FDE68A"))
            setPadding(10, 0, 10, 0)
        }
        biasWrap.addView(wkBiasTv)
        biasWrap.addView(UiKit.makeButton(this, "+5%", "#1E293B", "#475569", "#FFFFFF", 12f, 11, 5) {
            RideSessionManager.adjustIntensityBias(+5)
        })
        wkTop.addView(biasWrap)

        wkTop.addView(UiKit.makeButton(this, "Skip ›", "#1E293B", "#475569", "#CBD5E1", 12.5f, 14, 7) {
            RideSessionManager.skipCurrentInterval()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { rightMargin = 8 }
        })

        wkVoiceBtn = UiKit.makeButton(this, "Voice: ON", "#0B291E", "#10B981", "#6EE7B7", 12.5f, 14, 7) {
            RideSessionManager.setVoiceCoachEnabled(!RideSessionManager.session.value.voiceCoachEnabled)
        }.apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { rightMargin = 8 }
        }
        wkTop.addView(wkVoiceBtn)

        wkTop.addView(UiKit.makeButton(this, "Watch SmartTube", "#DC2626", "#F87171", "#FFFFFF", 12.5f, 14, 7) {
            ensureOverlayAndStartHud()
            launchExternalWithHud("org.smarttube.stable", null)
        }.apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { rightMargin = 8 }
        })

        wkTop.addView(UiKit.makeButton(this, "Switch", "#1E293B", "#334155", "#CBD5E1", 12.5f, 14, 7) {
            RideSessionManager.discardRide()
        })
        workoutActiveView.addView(wkTop)

        // Active Cue + UP NEXT Preview Row
        val cueRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = 10 }
        }
        wkCueTv = TextView(this).apply {
            text = "Ready to ride!"
            textSize = 17f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(Color.parseColor("#E0F2FE"))
            gravity = Gravity.CENTER_VERTICAL
            setPadding(20, 11, 20, 11)
            background = UiKit.cardDrawable("#0C2538", "#0EA5E9", 14f)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1.35f).apply { rightMargin = 10 }
        }
        wkUpNextTv = TextView(this).apply {
            text = "UP NEXT: —"
            textSize = 14.5f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(Color.parseColor("#CBD5E1"))
            gravity = Gravity.CENTER_VERTICAL
            setPadding(18, 11, 18, 11)
            background = UiKit.cardDrawable(UiKit.BG_CARD, "#334155", 14f)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f)
        }
        cueRow.addView(wkCueTv)
        cueRow.addView(wkUpNextTv)
        workoutActiveView.addView(cueRow)

        val wkMetricsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 0.90f).apply { bottomMargin = 10 }
        }
        val (segCard, segTv) = UiKit.makeHeroCard(this, "INTERVAL LEFT", "MM:SS", "#FACC15", 60f)
        val (tgtCard, tgtTv) = UiKit.makeHeroCard(this, "TARGET POWER", "WATTS", "#22C55E", 60f)
        val (actCard, actTv) = UiKit.makeHeroCard(this, "ACTUAL POWER", "WATTS", "#38BDF8", 60f)
        val (cadCard, cadTv) = UiKit.makeHeroCard(this, "CADENCE", "RPM", "#A78BFA", 60f)
        wkTargetCadTv = UiKit.makeLabel(this, "Target: —", 13.5f, "#C4B5FD", bold = true).apply { gravity = Gravity.CENTER }
        cadCard.addView(wkTargetCadTv)
        val (resCard, resTv) = UiKit.makeHeroCard(this, "RESISTANCE", "0–100", "#FB923C", 60f)

        wkSegTimerTv = segTv
        wkTargetWattsTv = tgtTv
        wkActualWattsTv = actTv
        wkActualCadTv = cadTv
        wkResistanceTv = resTv

        wkMetricsRow.addView(segCard)
        wkMetricsRow.addView(tgtCard)
        wkMetricsRow.addView(actCard)
        wkMetricsRow.addView(cadCard)
        wkMetricsRow.addView(resCard)
        workoutActiveView.addView(wkMetricsRow)

        // Live Target Power Gauge + Resistance Coaching Nudge
        wkPowerGauge = PowerTargetGaugeView(this).apply {
            background = UiKit.cardDrawable(UiKit.BG_CARD, UiKit.BORDER_SUBTLE, 14f)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 66).apply { bottomMargin = 10 }
        }
        workoutActiveView.addView(wkPowerGauge)

        val chartCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = UiKit.cardDrawable(UiKit.BG_CARD, UiKit.BORDER_SUBTLE, 18f)
            setPadding(18, 10, 18, 10)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1.0f)
        }
        chartCard.addView(UiKit.makeLabel(this, "WORKOUT PROFILE  •  COLORED = POWER ZONES   WHITE LINE = YOUR OUTPUT", 12.5f, UiKit.TEXT_MUTED, bold = true))
        wkProfileView = WorkoutProfileView(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        chartCard.addView(wkProfileView)
        workoutActiveView.addView(chartCard)

        frame.addView(workoutBrowseView)
        frame.addView(workoutActiveView)
        return frame
    }

    private fun refreshWorkoutList() {
        wkCatButtons.forEach { (cat, b) ->
            val sel = cat == selectedWorkoutCategory
            b.background = if (sel) UiKit.pillDrawable("#0EA5E9", "#38BDF8") else UiKit.pillDrawable(UiKit.BG_CARD, "#334155")
            b.setTextColor(Color.parseColor(if (sel) "#FFFFFF" else "#CBD5E1"))
        }
        wkDurButtons.forEach { (key, b) ->
            val sel = key == selectedWorkoutDuration
            b.background = if (sel) UiKit.pillDrawable("#0B291E", "#10B981") else UiKit.pillDrawable(UiKit.BG_CARD, "#334155")
            b.setTextColor(Color.parseColor(if (sel) "#6EE7B7" else "#94A3B8"))
        }

        workoutListContainer.removeAllViews()
        val ftp = RideSessionManager.activeRider.value.ftpWatts
        val filtered = RideSessionManager.workouts.value.filter { wk ->
            val catOk = selectedWorkoutCategory == "All" ||
                (selectedWorkoutCategory == "Custom" && wk.isCustomImport) ||
                wk.category.equals(selectedWorkoutCategory, ignoreCase = true)
            val mins = wk.totalDurationSec / 60
            val durOk = when (selectedWorkoutDuration) {
                "SHORT" -> mins <= 20
                "MED" -> mins in 21..39
                "LONG" -> mins >= 40
                else -> true
            }
            catOk && durOk
        }

        if (filtered.isEmpty()) {
            workoutListContainer.addView(
                UiKit.makeLabel(
                    this,
                    "No workouts match this filter.\nTry 'Any Length', tap Quick Generator, or scan Phone QR to upload .zwo/.mrc files!",
                    16f,
                    UiKit.TEXT_MUTED
                ).apply { setPadding(24, 36, 24, 36) }
            )
            return
        }

        for (wk in filtered) {
            val tss = BuiltInWorkouts.estimateTss(wk)
            val estIf = BuiltInWorkouts.estimateIntensityFactor(wk)
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(22, 14, 22, 14)
                background = UiKit.cardDrawable(UiKit.BG_CARD, UiKit.BORDER_SUBTLE, 18f)
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = 12 }
                setOnClickListener { RideSessionManager.startWorkout(wk) }
            }

            val miniPreview = WorkoutProfileView(this).apply {
                layoutParams = LinearLayout.LayoutParams(260, 84).apply { rightMargin = 22 }
                update(wk, ftp, 0, emptyList())
            }

            val info = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            val titleRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            titleRow.addView(UiKit.makeLabel(this, wk.name, 19f, "#FFFFFF", bold = true))
            val tag = TextView(this).apply {
                text = "${wk.category.uppercase()} • ${wk.totalDurationSec / 60}m"
                textSize = 12f
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                setTextColor(Color.parseColor("#7DD3FC"))
                setPadding(12, 4, 12, 4)
                background = UiKit.pillDrawable("#0C2538", "#0284C7")
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { leftMargin = 12 }
            }
            val tssTag = TextView(this).apply {
                text = String.format("TSS %d • IF %.2f", tss, estIf)
                textSize = 11.5f
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                setTextColor(Color.parseColor("#FDE68A"))
                setPadding(11, 4, 11, 4)
                background = UiKit.pillDrawable("#2A2210", "#D97706")
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { leftMargin = 8 }
            }
            titleRow.addView(tag)
            titleRow.addView(tssTag)
            info.addView(titleRow)
            info.addView(UiKit.makeLabel(this, wk.description.ifBlank { wk.author }, 14f, UiKit.TEXT_MUTED))

            val startBtn = UiKit.makeButton(this, "Ride", "#059669", "#10B981", padH = 26, padV = 12) {
                RideSessionManager.startWorkout(wk)
            }

            card.addView(miniPreview)
            card.addView(info)
            card.addView(startBtn)
            workoutListContainer.addView(card)
        }
    }

    private fun showQuickWorkoutGeneratorDialog() {
        var chosenMin = 30
        var chosenStyle = "Sweet Spot"

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor(UiKit.BG_ROOT))
            setPadding(32, 28, 32, 24)
        }
        root.addView(UiKit.makeLabel(this, "QUICK WORKOUT GENERATOR", 22f, "#FFFFFF", bold = true))
        root.addView(UiKit.makeLabel(this, "Instantly builds a structured ride scaled to ${RideSessionManager.activeRider.value.name}'s FTP (${RideSessionManager.activeRider.value.ftpWatts}W).", 14f))

        root.addView(UiKit.makeLabel(this, "\nDURATION", 13f, UiKit.TEXT_MUTED, bold = true))
        val durRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val durBtns = mutableListOf<Pair<Int, Button>>()
        fun refreshDur() {
            durBtns.forEach { (m, b) ->
                b.background = if (m == chosenMin) UiKit.pillDrawable("#0EA5E9", "#38BDF8") else UiKit.pillDrawable(UiKit.BG_CARD, "#334155")
            }
        }
        for (m in listOf(15, 20, 30, 45, 60)) {
            val b = UiKit.makeButton(this, "${m} min", UiKit.BG_CARD, "#334155", padH = 20, padV = 10) {
                chosenMin = m; refreshDur()
            }.apply {
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { rightMargin = 10; topMargin = 8 }
            }
            durBtns.add(m to b)
            durRow.addView(b)
        }
        refreshDur()
        root.addView(durRow)

        root.addView(UiKit.makeLabel(this, "\nTRAINING STYLE", 13f, UiKit.TEXT_MUTED, bold = true))
        val styleRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val styleBtns = mutableListOf<Pair<String, Button>>()
        fun refreshStyle() {
            styleBtns.forEach { (s, b) ->
                b.background = if (s == chosenStyle) UiKit.pillDrawable("#7C3AED", "#A78BFA") else UiKit.pillDrawable(UiKit.BG_CARD, "#334155")
            }
        }
        for (s in listOf("Endurance", "Sweet Spot", "HIIT", "Climb")) {
            val b = UiKit.makeButton(this, s, UiKit.BG_CARD, "#334155", padH = 20, padV = 10) {
                chosenStyle = s; refreshStyle()
            }.apply {
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { rightMargin = 10; topMargin = 8; bottomMargin = 22 }
            }
            styleBtns.add(s to b)
            styleRow.addView(b)
        }
        refreshStyle()
        root.addView(styleRow)

        var dialog: AlertDialog? = null
        val footer = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.END }
        footer.addView(UiKit.makeButton(this, "Cancel", "#1E293B", "#334155") { dialog?.dismiss() })
        footer.addView(UiKit.makeButton(this, "Generate & Start ▶", "#059669", "#10B981") {
            val wk = BuiltInWorkouts.generateQuickWorkout(chosenMin, chosenStyle)
            dialog?.dismiss()
            RideSessionManager.startWorkout(wk)
        }.apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { leftMargin = 12 }
        })
        root.addView(footer)

        dialog = AlertDialog.Builder(this).setView(root).create()
        dialog.show()
    }

    // ==================== TAB 3: GPX ROUTES ====================
    private fun buildRoutesTab(): View {
        val frame = FrameLayout(this).apply {
            layoutParams = FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
        }

        routeBrowseView = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
        }
        val topRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = 14 }
        }
        topRow.addView(UiKit.makeLabel(this, "GPX REAL-WORLD CLIMBS & ROUTES", 18f, "#FFFFFF", bold = true))
        topRow.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(0, 1, 1f) })
        topRow.addView(UiKit.makeButton(this, "+ Import .GPX Route", "#0EA5E9", "#38BDF8", padH = 20, padV = 10) {
            importFileLauncher.launch(arrayOf("*/*"))
        })
        routeBrowseView.addView(topRow)

        routeListContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        routeBrowseView.addView(ScrollView(this).apply {
            addView(routeListContainer)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
        })

        routeActiveView = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            layoutParams = FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
        }

        val rtTop = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = 12 }
        }
        rtTitleTv = UiKit.makeLabel(this, "GPX Climb", 22f, "#FFFFFF", bold = true)
        rtTop.addView(rtTitleTv)
        rtTop.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(0, 1, 1f) })
        rtTop.addView(UiKit.makeButton(this, "Switch Route", "#1E293B", "#334155", padH = 18, padV = 8) {
            RideSessionManager.discardRide()
        })
        routeActiveView.addView(rtTop)

        val rtMetrics = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 0.95f).apply { bottomMargin = 14 }
        }
        val (gradeCard, gradeTv) = UiKit.makeHeroCard(this, "ROAD GRADE", "PERCENT", "#F97316", 68f)
        val (recCard, recTv) = UiKit.makeHeroCard(this, "DIAL RESISTANCE", "RECOMMENDED", "#22C55E", 68f)
        val (curResCard, curResTv) = UiKit.makeHeroCard(this, "YOUR RESISTANCE", "0–100", "#FB923C", 68f)
        val (wCard, wTv) = UiKit.makeHeroCard(this, "OUTPUT", "WATTS", "#38BDF8", 68f)
        rtGradeTv = gradeTv
        rtRecResTv = recTv
        rtCurResTv = curResTv
        rtWattsTv = wTv
        rtMetrics.addView(gradeCard)
        rtMetrics.addView(recCard)
        rtMetrics.addView(curResCard)
        rtMetrics.addView(wCard)
        routeActiveView.addView(rtMetrics)

        val rtStrip = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = UiKit.cardDrawable(UiKit.BG_CARD, UiKit.BORDER_SUBTLE, 16f)
            setPadding(24, 14, 24, 14)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = 14 }
        }
        fun addRtStat(label: String, initVal: String): TextView {
            val box = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            box.addView(UiKit.makeLabel(this, "$label  ", 13f, UiKit.TEXT_DIM, bold = true))
            val tv = UiKit.makeLabel(this, initVal, 22f, "#FFFFFF", bold = true)
            box.addView(tv)
            rtStrip.addView(box)
            return tv
        }
        rtSpeedTv = addRtStat("CLIMB SPEED", "0.0 mph")
        rtDistRemTv = addRtStat("REMAINING", "0.0 mi")
        rtEleGainTv = addRtStat("CLIMBED", "0 ft")
        routeActiveView.addView(rtStrip)

        val eleCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = UiKit.cardDrawable(UiKit.BG_CARD, UiKit.BORDER_SUBTLE, 18f)
            setPadding(18, 12, 18, 12)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1.2f)
        }
        eleCard.addView(UiKit.makeLabel(this, "ELEVATION PROFILE  •  GREEN <3.5%   YELLOW <6.5%   ORANGE <9%   RED 9%+", 12.5f, UiKit.TEXT_MUTED, bold = true))
        rtElevationView = GpxElevationView(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        eleCard.addView(rtElevationView)
        routeActiveView.addView(eleCard)

        frame.addView(routeBrowseView)
        frame.addView(routeActiveView)
        return frame
    }

    private fun refreshRouteList() {
        routeListContainer.removeAllViews()
        for (rt in RideSessionManager.routes.value) {
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(22, 14, 22, 14)
                background = UiKit.cardDrawable(UiKit.BG_CARD, UiKit.BORDER_SUBTLE, 18f)
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = 12 }
                setOnClickListener { RideSessionManager.startRoute(rt) }
            }

            val miniEle = GpxElevationView(this).apply {
                layoutParams = LinearLayout.LayoutParams(260, 84).apply { rightMargin = 22 }
                update(rt, 0f)
            }

            val info = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            info.addView(UiKit.makeLabel(this, "${rt.name}  —  ${rt.region}", 19f, "#FFFFFF", bold = true))
            info.addView(UiKit.makeLabel(this, "${String.format("%.1f mi", rt.totalDistanceMiles)}  •  +${rt.totalElevationGainFeet} ft elevation gain  •  ${rt.description}", 14f, UiKit.TEXT_MUTED))

            val goBtn = UiKit.makeButton(this, "Climb", "#EA580C", "#FB923C", padH = 26, padV = 12) {
                RideSessionManager.startRoute(rt)
            }

            card.addView(miniEle)
            card.addView(info)
            card.addView(goBtn)
            routeListContainer.addView(card)
        }
    }

    // ==================== TAB 7: APPS, BLE FTMS & FLOATING HUD ====================
    private fun buildAppsTab(): View {
        val scroll = ScrollView(this).apply {
            layoutParams = FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 0, 8, 24)
        }

        val topRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = 16 }
        }

        // Floating HUD & Accountability Card
        val hudCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = UiKit.cardDrawable(UiKit.BG_CARD, UiKit.BORDER_SUBTLE, 18f)
            setPadding(22, 18, 22, 18)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = 8 }
        }
        hudCard.addView(UiKit.makeLabel(this, "FLOATING HUD & ACCOUNTABILITY", 16f, "#FFFFFF", bold = true))
        hudCard.addView(UiKit.makeLabel(this, "Float live watts/cadence/HR over Netflix, YouTube, or Plex while recording.", 13f))

        accountabilityStatusTv = UiKit.makeLabel(this, "Min Output Target: OFF", 13.5f, "#FACC15", bold = true).apply { setPadding(0, 10, 0, 6) }
        hudCard.addView(accountabilityStatusTv)

        val targetRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for (w in listOf(0, 80, 100, 120, 150)) {
            targetRow.addView(UiKit.makeButton(this, if (w == 0) "Off" else "${w}W", "#1E293B", "#334155", padH = 14, padV = 7) {
                RideSessionManager.setMinTargetWatts(w)
                accountabilityStatusTv.text = if (w == 0) "Min Output Target: OFF" else "Min Output Target: ${w}W (alerts after 5s below)"
            }.apply {
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { rightMargin = 6 }
            })
        }
        hudCard.addView(targetRow)

        val hudActionRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = 12 }
        }
        hudActionRow.addView(UiKit.makeButton(this, "Toggle HUD", "#0EA5E9", "#38BDF8", padH = 18, padV = 10) { toggleFloatingHud() })
        hudActionRow.addView(UiKit.makeButton(this, "Home Launcher Settings", "#1E293B", "#475569", padH = 16, padV = 10) {
            runCatching { startActivity(Intent(Settings.ACTION_HOME_SETTINGS)) }
                .onFailure { startActivity(Intent(Settings.ACTION_SETTINGS)) }
        }.apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { leftMargin = 8 }
        })
        hudCard.addView(hudActionRow)

        // BLE Smart-Trainer FTMS Broadcast Card
        val ftmsCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = UiKit.cardDrawable(UiKit.BG_CARD, UiKit.BORDER_SUBTLE, 18f)
            setPadding(22, 18, 22, 18)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { leftMargin = 8; rightMargin = 8 }
        }
        ftmsCard.addView(UiKit.makeLabel(this, "BLUETOOTH SMART-TRAINER CAST", 16f, "#FFFFFF", bold = true))
        ftmsCard.addView(UiKit.makeLabel(this, "Broadcast live Peloton watts & cadence over BLE FTMS to pair with Apple Watch, MyWhoosh, Zwift, or Garmin.", 12.5f))
        ftmsStatusTv = UiKit.makeLabel(this, "BLE Smart-Trainer Cast: OFF", 13f, "#7DD3FC", bold = true).apply { setPadding(0, 8, 0, 8) }
        ftmsCard.addView(ftmsStatusTv)
        ftmsToggleBtn = UiKit.makeButton(this, "Enable BLE FTMS Cast", "#7C3AED", "#A78BFA", padH = 18, padV = 9) {
            val next = !RideSessionManager.ftmsState.value.isBroadcasting
            RideSessionManager.setFtmsEnabled(next)
        }
        ftmsCard.addView(ftmsToggleBtn)
        ftmsCard.addView(
            UiKit.makeLabel(
                this,
                "Pairing Guide:\n• Apple Watch (Watts+RPM): Watch Settings -> Bluetooth -> Health Devices -> CycleStudio Bike.\n• Heart Rate (HeartCast): Start HeartCast on Watch + iPhone -> tap HR: PAIR at top.\n• Do NOT pair in iPhone Settings -> Bluetooth (it will connect then disconnect).",
                11.5f,
                "#CBD5E1"
            ).apply {
                background = UiKit.cardDrawable("#0B1220", "#243044", 10f)
                setPadding(12, 8, 12, 8)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = 10 }
            }
        )

        // Wi-Fi Companion Web Portal Card (inline scannable QR code + click to reveal address!)
        val portalCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = UiKit.cardDrawable(UiKit.BG_CARD, UiKit.BORDER_SUBTLE, 18f)
            setPadding(22, 18, 22, 18)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { leftMargin = 8 }
        }
        portalCard.addView(UiKit.makeLabel(this, "PHONE COMPANION PORTAL", 16f, "#FFFFFF", bold = true))

        val portalBody = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = 10 }
        }
        val inlineQrBox = LinearLayout(this).apply {
            background = UiKit.cardDrawable("#FFFFFF", "#38BDF8", 12f, 2)
            setPadding(6, 6, 6, 6)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                rightMargin = 14
            }
            setOnClickListener { CompanionQrDialog.show(this@MainActivity) }
        }
        val initialUrl = CompanionWebServer.getUrl()
        lastCompanionQrUrl = initialUrl
        companionQrImg = ImageView(this).apply {
            setImageBitmap(CompanionQrDialog.generateQrBitmap(initialUrl, 136))
            layoutParams = LinearLayout.LayoutParams(124, 124)
        }
        inlineQrBox.addView(companionQrImg)

        val portalRight = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        portalRight.addView(UiKit.makeLabel(this, "Scan to send YouTube links, upload workouts, configure Strava, or download .fit & photos.", 12.5f))
        companionUrlTv = TextView(this).apply {
            text = initialUrl
            textSize = 13.5f
            typeface = Typeface.MONOSPACE
            setTextColor(Color.parseColor("#6EE7B7"))
            setPadding(10, 6, 10, 6)
            background = UiKit.cardDrawable("#0B291E", "#10B981", 10f)
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = 8 }
        }
        portalRight.addView(companionUrlTv)

        val portalBtns = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = 8 }
        }
        lateinit var showAddrBtn: Button
        showAddrBtn = UiKit.makeButton(this, "Show Address", "#1E293B", "#475569", "#7DD3FC", 12f, 12, 6) {
            val showing = companionUrlTv.visibility == View.VISIBLE
            companionUrlTv.visibility = if (showing) View.GONE else View.VISIBLE
            showAddrBtn.text = if (showing) "Show Address" else "Hide Address"
        }.apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { rightMargin = 8 }
        }
        portalBtns.addView(showAddrBtn)
        portalBtns.addView(UiKit.makeButton(this, "Enlarge QR", "#0C2538", "#38BDF8", "#FFFFFF", 12f, 12, 6) {
            CompanionQrDialog.show(this)
        })
        portalRight.addView(portalBtns)

        portalBody.addView(inlineQrBox)
        portalBody.addView(portalRight)
        portalCard.addView(portalBody)

        topRow.addView(hudCard)
        topRow.addView(ftmsCard)
        topRow.addView(portalCard)
        root.addView(topRow)

        // Dedicated Accounts & Sign-In Strip (persists cookies across restarts!)
        val accountsCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = UiKit.cardDrawable(UiKit.BG_CARD, UiKit.BORDER_SUBTLE, 18f)
            setPadding(22, 16, 22, 16)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = 18 }
        }
        val acctHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = 10 }
        }
        acctHeader.addView(UiKit.makeLabel(this, "ACCOUNTS & SIGN IN", 15.5f, "#FFFFFF", bold = true))
        acctHeader.addView(UiKit.makeLabel(this, "  •  Sign in once (stays logged in across restarts — unlocks YouTube Premium, subscriptions & playlists)", 12.5f, UiKit.TEXT_MUTED))
        accountsCard.addView(acctHeader)

        val acctBtnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val signInLinks = listOf(
            Triple("SmartTube (YouTube)", "#DC2626", "#F87171") to {
                launchExternalWithHud("org.smarttube.stable", null)
            },
            Triple("Plex", "#92400E", "#F59E0B") to {
                selectTab(Tab.VIDEO)
                videoPane.loadUrl("https://app.plex.tv/desktop")
            },
            Triple("Twitch", "#5B21B6", "#A78BFA") to {
                selectTab(Tab.VIDEO)
                videoPane.loadUrl("https://m.twitch.tv/login")
            },
            Triple("Spotify", "#166534", "#22C55E") to {
                selectTab(Tab.MUSIC)
                musicPane.openStreamingService("https://open.spotify.com")
            },
            Triple("Apple Music", "#9F1239", "#FB7185") to {
                selectTab(Tab.MUSIC)
                musicPane.openStreamingService("https://music.apple.com")
            },
            Triple("YouTube Music", "#7F1D1D", "#EF4444") to {
                selectTab(Tab.MUSIC)
                musicPane.openStreamingService("https://music.youtube.com")
            },
            Triple("Tubi", "#7C2D12", "#FB923C") to {
                selectTab(Tab.VIDEO)
                videoPane.loadUrl("https://tubitv.com/login")
            }
        )
        for ((meta, action) in signInLinks) {
            val (label, bgHex, borderHex) = meta
            acctBtnRow.addView(UiKit.makeButton(this, label, bgHex, borderHex, "#FFFFFF", 13f, 16, 9) {
                action()
            }.apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { rightMargin = 10 }
            })
        }
        val acctScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(acctBtnRow)
        }
        accountsCard.addView(acctScroll)
        root.addView(accountsCard)

        // Built-in 1-Tap Software Updates Card (works with signed releases — preserves all rides & profiles!)
        val otaCard = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = UiKit.cardDrawable(UiKit.BG_CARD, UiKit.BORDER_SUBTLE, 18f)
            setPadding(22, 14, 22, 14)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = 18 }
        }
        val otaTextCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        otaTextCol.addView(UiKit.makeLabel(this, "CYCLESTUDIO SOFTWARE UPDATES  •  v${BuildConfig.VERSION_NAME}", 15f, "#FFFFFF", bold = true))
        otaStatusTv = UiKit.makeLabel(this, "Installed v${BuildConfig.VERSION_NAME} (code ${BuildConfig.VERSION_CODE}) — tap Check for Updates to get the latest release.", 12.5f, "#94A3B8")
        otaTextCol.addView(otaStatusTv)
        otaActionBtn = UiKit.makeButton(this, "Check for Updates", "#0C2538", "#38BDF8", "#7DD3FC", 13f, 18, 9) {
            val avail = com.cyclestudio.app.update.AppUpdater.latestAvailable
            if (avail != null) {
                showOtaInstallDialog(avail)
            } else {
                otaStatusTv.text = "Checking for updates..."
                checkOtaUpdates(force = true)
            }
        }
        otaCard.addView(otaTextCol)
        val ssToggleBtn = UiKit.makeButton(
            this,
            if (screensaverEnabled) "Standby: 15m" else "Standby: OFF",
            if (screensaverEnabled) "#0B291E" else "#1E293B",
            if (screensaverEnabled) "#10B981" else "#475569",
            if (screensaverEnabled) "#6EE7B7" else "#94A3B8",
            12.5f,
            14,
            9
        ) {}.apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { rightMargin = 8 }
        }
        ssToggleBtn.setOnClickListener {
            screensaverEnabled = !screensaverEnabled
            getSharedPreferences("cyclestudio_prefs", Context.MODE_PRIVATE).edit()
                .putBoolean("screensaver_enabled", screensaverEnabled)
                .apply()
            ssToggleBtn.text = if (screensaverEnabled) "Standby: 15m" else "Standby: OFF"
            ssToggleBtn.background = UiKit.pillDrawable(
                if (screensaverEnabled) "#0B291E" else "#1E293B",
                if (screensaverEnabled) "#10B981" else "#475569"
            )
            ssToggleBtn.setTextColor(Color.parseColor(if (screensaverEnabled) "#6EE7B7" else "#94A3B8"))
            if (!screensaverEnabled) wakeFromScreensaver(resetIdle = true)
        }
        val ssPreviewBtn = UiKit.makeButton(this, "Screensaver", "#1E293B", "#475569", "#CBD5E1", 12.5f, 14, 9) {
            startScreensaverManually()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { rightMargin = 8 }
        }
        otaCard.addView(ssToggleBtn)
        otaCard.addView(ssPreviewBtn)
        otaCard.addView(otaActionBtn)
        root.addView(otaCard)

        val appsHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = 12 }
        }
        appsHeader.addView(UiKit.makeLabel(this, "APPS & WEB STREAMING (AUTO-FLOATS HUD)", 16.5f, "#FFFFFF", bold = true))
        appsHeader.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(0, 1, 1f) })

        val showSysBtn = UiKit.makeButton(this, "System Apps: Hidden", "#1E293B", "#334155", "#94A3B8", 13f, 16, 8) {}
        showSysBtn.setOnClickListener {
            showHiddenSystemApps = !showHiddenSystemApps
            showSysBtn.text = if (showHiddenSystemApps) "System Apps: Shown" else "System Apps: Hidden"
            populateAppsGrid()
        }
        appsHeader.addView(showSysBtn)

        val autoHudBtn = UiKit.makeButton(this, "Auto-HUD: ON", "#0B291E", "#10B981", "#6EE7B7", 13f, 18, 8) {}.apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { leftMargin = 10 }
        }
        autoHudBtn.setOnClickListener {
            autoHudOnAppLaunch = !autoHudOnAppLaunch
            autoHudBtn.text = if (autoHudOnAppLaunch) "Auto-HUD: ON" else "Auto-HUD: OFF"
            autoHudBtn.background = if (autoHudOnAppLaunch) UiKit.pillDrawable("#0B291E", "#10B981") else UiKit.pillDrawable("#1E293B", "#334155")
        }
        appsHeader.addView(autoHudBtn)

        val autoPauseInit = RideSessionManager.session.value.autoPauseEnabled
        val autoPauseBtn = UiKit.makeButton(
            this,
            if (autoPauseInit) "Auto-Pause: ON" else "Auto-Pause: OFF",
            if (autoPauseInit) "#0B291E" else "#1E293B",
            if (autoPauseInit) "#10B981" else "#334155",
            if (autoPauseInit) "#6EE7B7" else "#94A3B8",
            13f,
            18,
            8
        ) {}.apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { leftMargin = 10 }
        }
        autoPauseBtn.setOnClickListener {
            val next = !RideSessionManager.session.value.autoPauseEnabled
            RideSessionManager.setAutoPauseEnabled(next)
            autoPauseBtn.text = if (next) "Auto-Pause: ON" else "Auto-Pause: OFF"
            autoPauseBtn.background = if (next) UiKit.pillDrawable("#0B291E", "#10B981") else UiKit.pillDrawable("#1E293B", "#334155")
            autoPauseBtn.setTextColor(Color.parseColor(if (next) "#6EE7B7" else "#94A3B8"))
        }
        appsHeader.addView(autoPauseBtn)
        root.addView(appsHeader)

        appsGridContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        populateAppsGrid()
        root.addView(appsGridContainer)

        scroll.addView(root)
        return scroll
    }

    private fun populateAppsGrid() {
        appsGridContainer.removeAllViews()

        // Built-in working Web Video apps (run cleanly in Chromium 127 inside CycleStudio with live HUD)
        data class AppTile(val title: String, val subtitle: String, val accentHex: String, val onClick: () -> Unit)
        val tiles = mutableListOf(
            AppTile("SmartTube (YouTube)", "Fast native YouTube • Signed-in & ad-free", "#EF4444") {
                launchExternalWithHud("org.smarttube.stable", null)
            },
            AppTile("YouTube Web", "Built-in cinema player & Speed Sync", "#F87171") {
                selectTab(Tab.VIDEO)
                videoPane.loadUrl("https://www.youtube.com")
            },
            AppTile("Plex Web", "Stream your home media", "#F59E0B") {
                selectTab(Tab.VIDEO)
                videoPane.loadUrl("https://app.plex.tv/desktop")
            },
            AppTile("Twitch", "Live streams & gaming", "#A78BFA") {
                selectTab(Tab.VIDEO)
                videoPane.loadUrl("https://m.twitch.tv")
            }
        )

        val hiddenPackages = setOf(
            packageName,
            "org.smarttube.stable",             // Already featured as top tile above
            "com.netflix.mediaclient",          // Peloton-gated Netflix bundle
            "com.onepeloton.odyssey",
            "com.onepeloton.factory",
            "com.onepeloton.fwupdateservice",
            "com.onepeloton.weasel",
            "com.onepeloton.tts",
            "com.onepeloton.boomerang",
            "com.peloton.factory",
            "com.android.webview",
            "com.android.camera2",
            "com.dsi.ant.antplusdemo"
        )

        val pm = packageManager
        val launcherIntent = Intent(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_LAUNCHER) }
        val resolved = pm.queryIntentActivities(launcherIntent, PackageManager.MATCH_ALL)
            .filter {
                val p = it.activityInfo.packageName
                p != packageName && (showHiddenSystemApps || (p !in hiddenPackages && !p.startsWith("com.onepeloton.")))
            }
            .distinctBy { it.activityInfo.packageName }
            .sortedWith(compareBy<android.content.pm.ResolveInfo> {
                when (it.activityInfo.packageName) {
                    "com.peloton.activity" -> 1
                    "com.android.settings" -> 2
                    else -> 0 // Sideloaded user apps appear first
                }
            }.thenBy { it.loadLabel(pm).toString().lowercase() })

        for (info in resolved) {
            val pkg = info.activityInfo.packageName
            val label = when (pkg) {
                "com.peloton.activity" -> "Peloton (Just Ride)"
                "com.android.settings" -> "Android Settings"
                "com.netflix.mediaclient" -> "Netflix (Peloton Gated)"
                else -> info.loadLabel(pm).toString().ifBlank { pkg.substringAfterLast(".") }
            }
            val sub = when (pkg) {
                "com.peloton.activity" -> "Stock Peloton app"
                "com.android.settings" -> "Wi-Fi, Bluetooth & System"
                else -> pkg.substringAfterLast(".")
            }
            tiles.add(AppTile(label, sub, UiKit.BORDER_SUBTLE) {
                if (autoHudOnAppLaunch && pkg != "com.android.settings") {
                    ensureOverlayAndStartHud()
                }
                val launch = pm.getLaunchIntentForPackage(pkg)
                if (launch != null) startActivity(launch)
                else Toast.makeText(this@MainActivity, "Cannot launch $label", Toast.LENGTH_SHORT).show()
            })
        }

        val cols = 4
        var row: LinearLayout? = null
        tiles.forEachIndexed { idx, tile ->
            if (idx % cols == 0) {
                row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = 12 }
                }
                appsGridContainer.addView(row)
            }
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(18, 22, 18, 22)
                background = UiKit.cardDrawable(UiKit.BG_CARD, tile.accentHex, 18f)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { leftMargin = 6; rightMargin = 6 }
                setOnClickListener { tile.onClick() }
            }
            card.addView(UiKit.makeLabel(this, tile.title, 16.5f, "#FFFFFF", bold = true).apply { gravity = Gravity.CENTER })
            card.addView(UiKit.makeLabel(this, tile.subtitle, 12.5f, UiKit.TEXT_MUTED).apply { gravity = Gravity.CENTER })
            row?.addView(card)
        }
        val rem = tiles.size % cols
        if (rem != 0) repeat(cols - rem) { row?.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(0, 1, 1f) }) }
    }

    // ==================== TAB 8: HISTORY & MULTI-USER STATS ====================
    private fun buildHistoryTab(): View {
        val scroll = ScrollView(this).apply {
            layoutParams = FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 0, 8, 24)
        }

        val headerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = 14 }
        }
        histHeaderTv = UiKit.makeLabel(this, "RIDER STATS & HISTORY", 19f, "#FFFFFF", bold = true)
        headerRow.addView(histHeaderTv)
        headerRow.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(0, 1, 1f) })
        headerRow.addView(UiKit.makeButton(this, "Connect Strava / Apple Health", "#9A3412", "#FC4C02", "#FFFFFF", 13.5f, 18, 10) {
            showSyncConnectGuide()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { rightMargin = 10 }
        })
        headerRow.addView(UiKit.makeButton(this, "Switch Rider", "#0EA5E9", "#38BDF8", padH = 18, padV = 10) { showWelcomePicker() })
        headerRow.addView(UiKit.makeButton(this, "Edit FTP / Auto-Sync", "#1E293B", "#475569", padH = 18, padV = 10) {
            ProfileDialogs.showEditRiderDialog(this, RideSessionManager.activeRider.value) { refreshHistoryTab() }
        }.apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { leftMargin = 10 }
        })
        root.addView(headerRow)

        histStatsContainer = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = 14 }
        }
        root.addView(histStatsContainer)

        histZonesContainer = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = UiKit.cardDrawable(UiKit.BG_CARD, UiKit.BORDER_SUBTLE, 16f)
            setPadding(16, 12, 16, 12)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = 18 }
        }
        root.addView(histZonesContainer)

        root.addView(UiKit.makeLabel(this, "SAVED RIDES (TAP FOR GRAPH & .FIT EXPORT)", 14f, UiKit.TEXT_MUTED, bold = true).apply { setPadding(0, 0, 0, 10) })
        histRidesContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(histRidesContainer)

        scroll.addView(root)
        return scroll
    }

    private fun refreshHistoryTab() {
        val rider = RideSessionManager.activeRider.value
        val stats = RideSessionManager.db.getStatsForUser(rider.id)
        val rides = RideSessionManager.db.getRidesForUser(rider.id, includeSamples = false)

        val syncStr = if (rider.hasCloudSync) "  •  AUTO-SYNC ON" else ""
        histHeaderTv.text = "${rider.name.uppercase()}  •  FTP ${rider.ftpWatts}W (${rider.weightLbs} lbs)$syncStr"

        histStatsContainer.removeAllViews()
        fun addStatCard(label: String, value: String, accent: String) {
            val c = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                background = UiKit.cardDrawable(UiKit.BG_CARD, UiKit.BORDER_SUBTLE, 16f)
                setPadding(16, 16, 16, 16)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { leftMargin = 5; rightMargin = 5 }
            }
            c.addView(UiKit.makeLabel(this, label, 12f, accent, bold = true).apply { gravity = Gravity.CENTER })
            c.addView(TextView(this).apply {
                text = value
                textSize = 28f
                gravity = Gravity.CENTER
                typeface = Typeface.create("sans-serif-black", Typeface.BOLD)
                setTextColor(Color.WHITE)
            })
            histStatsContainer.addView(c)
        }
        addStatCard("RIDES", stats.totalRides.toString(), "#38BDF8")
        addStatCard("STREAK", "${stats.currentStreakDays} d", "#10B981")
        addStatCard("TOTAL OUTPUT", "${stats.totalKj.roundToInt()} kJ", "#FB923C")
        addStatCard("TOTAL MILES", String.format("%.1f mi", stats.totalMiles), "#A78BFA")
        addStatCard("PEAK WATTS", "${stats.peakWatts.roundToInt()} W", "#F43F5E")
        addStatCard("BEST RIDE", "${stats.bestRideKj.roundToInt()} kJ", "#FACC15")

        histZonesContainer.removeAllViews()
        for (z in PowerZone.entries) {
            val lo = (z.minFtpRatio * rider.ftpWatts).roundToInt()
            val hi = if (z == PowerZone.Z7) "+" else "–${(z.maxFtpRatio * rider.ftpWatts).roundToInt()}W"
            val cell = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(8, 8, 8, 8)
                background = UiKit.cardDrawable("#0D121A", z.colorHex, 12f)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { leftMargin = 4; rightMargin = 4 }
            }
            cell.addView(UiKit.makeLabel(this, z.shortName, 14f, z.colorHex, bold = true).apply { gravity = Gravity.CENTER })
            cell.addView(UiKit.makeLabel(this, "$lo$hi", 12.5f, "#FFFFFF", bold = true).apply { gravity = Gravity.CENTER })
            histZonesContainer.addView(cell)
        }

        histRidesContainer.removeAllViews()
        if (rides.isEmpty()) {
            histRidesContainer.addView(
                UiKit.makeLabel(this, "No rides saved for ${rider.name} yet. Tap START RIDE (or start a Workout, Route, or Arcade game) and tap FINISH & SAVE!", 15f, UiKit.TEXT_MUTED)
                    .apply { setPadding(16, 24, 16, 24) }
            )
            return
        }

        val df = SimpleDateFormat("EEE, MMM d  •  h:mm a", Locale.US)
        for (r in rides) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(22, 16, 22, 16)
                background = UiKit.cardDrawable(UiKit.BG_CARD, UiKit.BORDER_SUBTLE, 16f)
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = 10 }
                setOnClickListener { showRideDetailDialog(RideSessionManager.db.getRideById(r.id) ?: r) }
            }

            val left = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.3f)
            }
            left.addView(UiKit.makeLabel(this, r.title, 18f, "#FFFFFF", bold = true))
            val photoBadge = if (r.cardPhotoPath.isNotBlank()) "  •  PHOTO CARD" else ""
            left.addView(UiKit.makeLabel(this, "${df.format(Date(r.startedAt))}  •  ${r.mode.label}$photoBadge", 13f, UiKit.TEXT_MUTED))

            val hrStr = if (r.avgHr > 0) "   •   HR ${r.avgHr}" else ""
            val metrics = UiKit.makeLabel(
                this,
                "${UiKit.formatDuration(r.durationSec)}   •   ${r.totalKj.roundToInt()} kJ   •   Avg ${r.avgWatts.roundToInt()}W$hrStr   •   ${String.format("%.1f mi", r.distanceMiles)}",
                14.5f,
                "#E2E8F0",
                bold = true
            )

            val fitBtn = UiKit.makeButton(this, "Export .FIT", "#0284C7", "#38BDF8", padH = 18, padV = 9) {
                exportRideFit(RideSessionManager.db.getRideById(r.id) ?: r)
            }.apply {
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { leftMargin = 14 }
            }

            row.addView(left)
            row.addView(metrics)
            row.addView(fitBtn)
            histRidesContainer.addView(row)
        }
    }

    private fun showRideDetailDialog(ride: RideRecord) {
        val rider = RideSessionManager.db.getUserById(ride.userId) ?: RideSessionManager.activeRider.value
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor(UiKit.BG_ROOT))
            setPadding(32, 26, 32, 22)
        }
        val hrText = if (ride.avgHr > 0) "  •  Avg HR ${ride.avgHr} (Max ${ride.maxHr})" else ""
        var dialog: AlertDialog? = null
        val titleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        }
        val titleTv = UiKit.makeLabel(this, ride.title.uppercase(), 21f, "#FFFFFF", bold = true).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        titleRow.addView(titleTv)
        titleRow.addView(UiKit.makeButton(this, "Rename", "#1E293B", "#475569", "#7DD3FC", 13f, 16, 8) {
            showRenameRideDialog(ride) { updated ->
                dialog?.dismiss()
                refreshHistoryTab()
                familyPane.refresh()
                showRideDetailDialog(updated)
            }
        }.apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { leftMargin = 12 }
        })
        root.addView(titleRow)
        root.addView(
            UiKit.makeLabel(
                this,
                "${rider.name}  •  ${UiKit.formatDuration(ride.durationSec)}  •  ${ride.totalKj.roundToInt()} kJ  •  Avg ${ride.avgWatts.roundToInt()}W (Peak ${ride.maxWatts.roundToInt()}W)$hrText  •  ${String.format("%.2f mi", ride.distanceMiles)}  •  ${ride.calories} kcal",
                14f,
                UiKit.TEXT_MUTED
            )
        )

        // PR & Milestone Badges (Peloton-style post-ride celebration)
        val priorRides = RideSessionManager.db.getRidesForUser(rider.id).filter { it.id != ride.id }
        val riderStats = RideSessionManager.db.getStatsForUser(rider.id)
        val badges = mutableListOf<Triple<String, String, String>>() // label, fill, stroke
        if (priorRides.isNotEmpty()) {
            val prevBestKj = priorRides.maxOf { it.totalKj }
            if (ride.totalKj > prevBestKj + 0.5f) {
                badges.add(Triple("NEW ALL-TIME OUTPUT PR (+${(ride.totalKj - prevBestKj).roundToInt()} kJ)", "#422006", "#FACC15"))
            }
            val prevBestPeak = priorRides.maxOf { it.maxWatts }
            if (ride.maxWatts > prevBestPeak + 1f) {
                badges.add(Triple("NEW PEAK POWER PR (${ride.maxWatts.roundToInt()} W)", "#0C2538", "#38BDF8"))
            }
            if (!ride.workoutId.isNullOrBlank()) {
                val sameClassPrior = priorRides.filter { it.workoutId == ride.workoutId }
                if (sameClassPrior.isNotEmpty()) {
                    val prevClassBest = sameClassPrior.maxOf { it.totalKj }
                    if (ride.totalKj > prevClassBest + 0.5f) {
                        badges.add(Triple("NEW CLASS PR (+${(ride.totalKj - prevClassBest).roundToInt()} kJ)", "#0B291E", "#10B981"))
                    }
                }
            }
        }
        if (riderStats.currentStreakDays >= 2) {
            badges.add(Triple("${riderStats.currentStreakDays}-DAY STREAK", "#2E1065", "#A78BFA"))
        }
        if (badges.isNotEmpty()) {
            val badgeRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = 10 }
            }
            for ((label, fill, stroke) in badges) {
                badgeRow.addView(TextView(this).apply {
                    text = label
                    textSize = 11.5f
                    typeface = Typeface.create("sans-serif-black", Typeface.BOLD)
                    setTextColor(Color.WHITE)
                    setPadding(14, 6, 14, 6)
                    background = UiKit.pillDrawable(fill, stroke)
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { rightMargin = 8 }
                })
            }
            root.addView(badgeRow)
        }

        val mediaRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 250).apply { topMargin = 12; bottomMargin = 12 }
        }

        val graph = PostRideGraphView(this).apply {
            setSamples(ride.samples)
            background = UiKit.cardDrawable(UiKit.BG_CARD, UiKit.BORDER_SUBTLE, 16f)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f)
        }
        mediaRow.addView(graph)

        val cardFile = ride.cardPhotoPath.takeIf { it.isNotBlank() }?.let { File(it) }
        if (cardFile != null && cardFile.exists()) {
            val bmp = runCatching { android.graphics.BitmapFactory.decodeFile(cardFile.absolutePath) }.getOrNull()
            if (bmp != null) {
                val cardImg = android.widget.ImageView(this).apply {
                    setImageBitmap(bmp)
                    scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
                    background = UiKit.cardDrawable("#000000", "#38BDF8", 16f)
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1.15f).apply { leftMargin = 14 }
                }
                mediaRow.addView(cardImg)
            }
        }
        root.addView(mediaRow)

        // Power Time-in-Zone (Z1–Z7) stacked horizontal color bar + breakdown legend
        if (ride.samples.isNotEmpty()) {
            val zoneCounts = IntArray(PowerZone.values().size)
            for (s in ride.samples) {
                val z = PowerZone.forWatts(s.watts, rider.ftpWatts)
                zoneCounts[z.ordinal]++
            }
            val totalSamples = ride.samples.size.coerceAtLeast(1)
            val zoneBox = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = UiKit.cardDrawable(UiKit.BG_CARD, UiKit.BORDER_SUBTLE, 14f)
                setPadding(16, 12, 16, 12)
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = 14 }
            }
            val zTitleRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = 8 }
            }
            zTitleRow.addView(UiKit.makeLabel(this, "TIME IN POWER ZONES (FTP ${rider.ftpWatts} W)", 11.5f, UiKit.TEXT_MUTED, bold = true).apply {
                letterSpacing = 0.08f
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            })
            if (ride.avgHr > 0) {
                val avgHrz = HrZone.forBpm(ride.avgHr, rider.maxHr)
                zTitleRow.addView(UiKit.makeLabel(this, "Avg HR ${ride.avgHr} bpm (${avgHrz.shortName} • ${avgHrz.label})", 12f, avgHrz.colorHex, bold = true))
            }
            zoneBox.addView(zTitleRow)

            val barRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 16).apply { bottomMargin = 8 }
            }
            val legendRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            PowerZone.values().forEachIndexed { idx, z ->
                val cnt = zoneCounts[idx]
                if (cnt > 0) {
                    val pct = (cnt * 100f / totalSamples).roundToInt()
                    barRow.addView(View(this).apply {
                        setBackgroundColor(Color.parseColor(z.colorHex))
                        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, cnt.toFloat()).apply { rightMargin = 2 }
                    })
                    if (pct >= 2) {
                        legendRow.addView(TextView(this).apply {
                            text = "${z.shortName} $pct%"
                            textSize = 12f
                            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                            setTextColor(Color.parseColor(z.colorHex))
                            setPadding(0, 0, 14, 0)
                        })
                    }
                }
            }
            zoneBox.addView(barRow)
            zoneBox.addView(legendRow)
            root.addView(zoneBox)
        }

        val footer = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.END }
        footer.addView(UiKit.makeButton(this, "Delete", "#3B1318", "#EF4444", "#FCA5A5") {
            RideSessionManager.db.deleteRide(ride.id)
            dialog?.dismiss()
            refreshHistoryTab()
            familyPane.refresh()
        })
        footer.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(0, 1, 1f) })

        footer.addView(UiKit.makeButton(this, "+10m Stretch", "#0F766E", "#2DD4BF", "#FFFFFF", 13.5f, 16, 10) {
            dialog?.dismiss()
            val stretchFav = com.cyclestudio.app.data.FavoriteVideoStore.loadAll(this)
                .firstOrNull { it.title.contains("Stretch", ignoreCase = true) || it.title.contains("Cool", ignoreCase = true) }
            val stretchUrl = stretchFav?.url ?: "https://www.youtube.com/watch?v=ONg93VZl0Ko"
            val stretchTitle = stretchFav?.title ?: "10 minute Indoor Cycling POST-WORKOUT Stretch & Recovery"
            val stretchChannel = stretchFav?.channel ?: "Kaleigh Cohen Cycling"
            launchExternalWithHud("org.smarttube.stable", stretchUrl, stretchTitle, stretchChannel)
        }.apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { rightMargin = 8 }
        })

        val afterBtnLabel = if (ride.afterPhotoPath.isNotBlank()) "Retake After Photo" else if (ride.beforePhotoPath.isNotBlank()) "Snap After Photo" else "Snap Photo"
        footer.addView(UiKit.makeButton(this, afterBtnLabel, "#059669", "#10B981") {
            com.cyclestudio.app.camera.CameraCaptureDialog.show(
                context = this,
                title = "Post-Ride Sweat Check!",
                subtitle = "${rider.name} — ${ride.totalKj.roundToInt()} kJ • ${UiKit.formatDuration(ride.durationSec)}"
            ) { bmp ->
                val afterPath = com.cyclestudio.app.camera.PhotoCardGenerator.saveRawRidePhoto(bmp, "after_u${rider.id}_r${ride.id}", RideSessionManager.photosDir())
                val cardPath = com.cyclestudio.app.camera.PhotoCardGenerator.generateWorkoutCard(
                    ride.beforePhotoPath, afterPath, ride, rider, RideSessionManager.photosDir()
                )
                RideSessionManager.db.updateRidePhotos(ride.id, ride.beforePhotoPath, afterPath, cardPath)
                dialog?.dismiss()
                refreshHistoryTab()
                Toast.makeText(this, "Saved Sweat Check Card! Tap Phone QR to download.", Toast.LENGTH_LONG).show()
                showRideDetailDialog(ride.copy(afterPhotoPath = afterPath, cardPhotoPath = cardPath))
            }
        })

        footer.addView(UiKit.makeButton(this, "Phone QR", "#1E293B", "#475569", "#7DD3FC") {
            CompanionQrDialog.show(this, "DOWNLOAD PHOTO CARD & .FIT", "Scan with your phone camera (on home Wi-Fi) to download this ride's Sweat Check card or .FIT file.")
        }.apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { leftMargin = 8 }
        })

        footer.addView(UiKit.makeButton(this, "Export .FIT", "#0284C7", "#38BDF8") { exportRideFit(ride) }.apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { leftMargin = 8 }
        })
        footer.addView(UiKit.makeButton(this, "Close", "#1E293B", "#334155") { dialog?.dismiss() }.apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { leftMargin = 8 }
        })
        root.addView(footer)

        dialog = AlertDialog.Builder(this).setView(root).create()
        dialog.show()
    }

    private fun showSyncConnectGuide() {
        val rider = RideSessionManager.activeRider.value
        val status = when {
            rider.hasStravaConnected -> "Strava is CONNECTED for ${rider.name} — finished rides upload automatically!"
            rider.hasCloudSync -> "Intervals.icu is CONNECTED for ${rider.name} — finished rides upload automatically!"
            else -> "Not connected yet for ${rider.name}."
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor(UiKit.BG_ROOT))
            setPadding(34, 28, 34, 24)
        }
        root.addView(UiKit.makeLabel(this, "CONNECT STRAVA & APPLE HEALTH", 22f, "#FFFFFF", bold = true))
        root.addView(UiKit.makeLabel(this, status, 15f, if (rider.hasCloudSync) "#6EE7B7" else "#FDE68A", bold = true).apply { setPadding(0, 8, 0, 16) })

        val stravaBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = UiKit.cardDrawable(UiKit.BG_CARD, "#FC4C02", 16f)
            setPadding(20, 16, 20, 16)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = 14 }
        }
        stravaBox.addView(UiKit.makeLabel(this, "1. STRAVA AUTO-SYNC (PER RIDER)", 15f, "#FB923C", bold = true))
        stravaBox.addView(UiKit.makeLabel(
            this,
            "Scan the Phone QR code on your phone or laptop -> Section 3 -> select ${rider.name} -> enter your Strava API Client ID & Secret (from strava.com/settings/api) and click Authorize Strava. Tokens auto-refresh forever.",
            14f,
            "#E2E8F0"
        ).apply { setPadding(0, 6, 0, 0) })
        root.addView(stravaBox)

        val appleBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = UiKit.cardDrawable(UiKit.BG_CARD, "#38BDF8", 16f)
            setPadding(20, 16, 20, 16)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = 18 }
        }
        appleBox.addView(UiKit.makeLabel(this, "2. APPLE HEALTH & APPLE FITNESS RINGS", 15f, "#38BDF8", bold = true))
        appleBox.addView(UiKit.makeLabel(
            this,
            "• Automatic (Recommended): Connect Strava above, then on your iPhone open Strava -> Settings -> Connect to Health (Apple Health). Every CycleStudio ride automatically syncs into Apple Health & closes your Activity Rings!\n" +
                "• Direct without Strava: Scan Phone QR on your iPhone and tap .fit (opens in HealthFit / RunGap), OR turn on BLE FTMS Cast in Apps & HUD to pair your Apple Watch live.",
            14f,
            "#E2E8F0"
        ).apply { setPadding(0, 6, 0, 0) })
        root.addView(appleBox)

        var dialog: AlertDialog? = null
        val closeRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.END }
        closeRow.addView(UiKit.makeButton(this, "Open Phone QR", "#1E293B", "#475569", "#7DD3FC") {
            CompanionQrDialog.show(this, "CONNECT STRAVA & APPLE HEALTH", "Scan with your phone camera (on home Wi-Fi) to open CycleStudio Companion.")
        }.apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { rightMargin = 10 }
        })
        closeRow.addView(UiKit.makeButton(this, "Got It", "#0EA5E9", "#38BDF8") { dialog?.dismiss() })
        root.addView(closeRow)

        dialog = AlertDialog.Builder(this).setView(root).create()
        dialog.show()
    }

    private fun exportRideFit(ride: RideRecord) {
        val rider = RideSessionManager.db.getUserById(ride.userId) ?: RideSessionManager.activeRider.value
        val file = FitExporter.exportToFile(ride, rider.name, RideSessionManager.exportsDir())
        Toast.makeText(this, "Exported ${file.name}! Tap Phone QR in sidebar to download.", Toast.LENGTH_LONG).show()
    }

    // ==================== NAVIGATION & RENDERING ====================
    private fun selectTab(tab: Tab) {
        if (activeTab == Tab.ARCADE && tab != Tab.ARCADE) {
            arcadePane.onHostPaused()
        }
        activeTab = tab
        for ((t, view) in tabViews) view.visibility = if (t == tab) View.VISIBLE else View.GONE
        for ((t, ref) in navRows) {
            val active = (t == tab)
            ref.container.background = if (active) UiKit.cardDrawable("#142235", "#243B55", 14f, 1) else UiKit.cardDrawable(UiKit.BG_SIDEBAR, UiKit.BG_SIDEBAR, 14f, 0)
            ref.accentBar.visibility = if (active) View.VISIBLE else View.INVISIBLE
            ref.iconDrawable.setTintColor(Color.parseColor(if (active) "#38BDF8" else "#64748B"))
            ref.label.setTextColor(Color.parseColor(if (active) "#FFFFFF" else "#94A3B8"))
        }
        when (tab) {
            Tab.WORKOUTS -> refreshWorkoutList()
            Tab.ROUTES -> refreshRouteList()
            Tab.ARCADE -> {
                arcadePane.refreshHighScores()
                arcadePane.onHostResumed()
            }
            Tab.VIDEO -> videoPane.ensureLoaded()
            Tab.FAMILY -> familyPane.refresh()
            Tab.APPS -> {
                val curUrl = CompanionWebServer.getUrl()
                companionUrlTv.text = curUrl
                if (curUrl != lastCompanionQrUrl) {
                    lastCompanionQrUrl = curUrl
                    companionQrImg.setImageBitmap(CompanionQrDialog.generateQrBitmap(curUrl, 136))
                }
            }
            Tab.HISTORY -> refreshHistoryTab()
            else -> Unit
        }
    }

    private fun showRenameRideDialog(ride: RideRecord, onRenamed: (RideRecord) -> Unit) {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor(UiKit.BG_ROOT))
            setPadding(30, 24, 30, 20)
        }
        root.addView(UiKit.makeLabel(this, "RENAME WORKOUT", 19f, "#FFFFFF", bold = true))
        root.addView(UiKit.makeLabel(this, "Updates History, .FIT exports, and future summaries.", 13.5f, UiKit.TEXT_MUTED).apply { setPadding(0, 4, 0, 14) })

        val input = android.widget.EditText(this).apply {
            setText(ride.title)
            setSelection(ride.title.length)
            setTextColor(Color.WHITE)
            setHintTextColor(Color.parseColor("#64748B"))
            hint = "Enter workout title..."
            textSize = 16f
            setSingleLine(true)
            setPadding(20, 14, 20, 14)
            background = UiKit.cardDrawable(UiKit.BG_CARD, "#38BDF8", 14f)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = 16 }
        }
        root.addView(input)

        var renameDialog: AlertDialog? = null
        val btnRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.END }
        btnRow.addView(UiKit.makeButton(this, "Cancel", "#1E293B", "#334155") { renameDialog?.dismiss() })
        btnRow.addView(UiKit.makeButton(this, "Save Title", "#059669", "#10B981") {
            val updated = RideSessionManager.renameSavedRide(ride.id, input.text.toString())
            if (updated != null) {
                renameDialog?.dismiss()
                Toast.makeText(this, "Renamed to \"${updated.title}\"", Toast.LENGTH_SHORT).show()
                onRenamed(updated)
            } else {
                Toast.makeText(this, "Title cannot be empty", Toast.LENGTH_SHORT).show()
            }
        }.apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { leftMargin = 10 }
        })
        root.addView(btnRow)

        renameDialog = AlertDialog.Builder(this).setView(root).create()
        renameDialog.show()
    }

    private fun toggleFloatingHud() {
        if (RideSessionManager.session.value.hudActive) FloatingHudService.stop(this) else ensureOverlayAndStartHud()
    }

    private fun launchExternalWithHud(
        pkg: String,
        deepLinkUrl: String?,
        rideTitle: String? = null,
        rideChannel: String? = null
    ) {
        val workoutId = RideSessionManager.extractYoutubeWorkoutId(deepLinkUrl)
        val label = rideTitle?.takeIf { it.isNotBlank() }
            ?: if (pkg == "org.smarttube.stable") "SmartTube Ride" else "External App Ride"
        RideSessionManager.armRideForPedalStart(title = label, workoutId = workoutId, channel = rideChannel)

        if (autoHudOnAppLaunch) {
            ensureOverlayAndStartHud()
        }
        val intent = if (!deepLinkUrl.isNullOrBlank()) {
            Intent(Intent.ACTION_VIEW, Uri.parse(deepLinkUrl)).apply {
                setPackage(pkg)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        } else {
            packageManager.getLaunchIntentForPackage(pkg)?.apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
        if (intent != null) {
            runCatching { startActivity(intent) }
                .onFailure { Toast.makeText(this, "Could not launch $pkg: ${it.message}", Toast.LENGTH_SHORT).show() }
        } else {
            Toast.makeText(this, "App not installed ($pkg)", Toast.LENGTH_SHORT).show()
        }
    }

    private fun ensureOverlayAndStartHud() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "Enable 'Display over other apps' for CycleStudio", Toast.LENGTH_LONG).show()
            runCatching { startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))) }
            return
        }
        FloatingHudService.start(this)
    }

    private fun handleImportedFile(uri: Uri) {
        runCatching {
            val fileName = uri.lastPathSegment?.substringAfterLast("/") ?: "imported.zwo"
            val ext = fileName.substringAfterLast(".", "").lowercase()
            val bytes = contentResolver.openInputStream(uri)?.readBytes() ?: return
            val dir = if (ext == "gpx") RideSessionManager.routesDir() else RideSessionManager.workoutsDir()
            val safeName = if (ext in listOf("zwo", "mrc", "erg", "gpx")) fileName else "$fileName.zwo"
            File(dir, safeName).writeBytes(bytes)
            RideSessionManager.reloadLibraries()
            Toast.makeText(this, "Imported $safeName!", Toast.LENGTH_SHORT).show()
        }.onFailure {
            Toast.makeText(this, "Import failed: ${it.message}", Toast.LENGTH_LONG).show()
        }
    }

    private fun renderAll(
        snap: TelemetrySnapshot,
        sess: RideSessionState,
        rider: RiderProfile,
        hr: HrState,
        ftms: FtmsState
    ) {
        if (snap.cadenceRpm >= 5 || (sess.isRecording && !sess.isPaused)) {
            lastUserActivityMs = System.currentTimeMillis()
            if (screensaverActive) wakeFromScreensaver(resetIdle = false)
        }
        val avatarKey = "${rider.id}|${rider.photoPath}|${rider.avatarColor}|${rider.initials}"
        if (avatarKey != lastHeaderAvatarKey) {
            lastHeaderAvatarKey = avatarKey
            riderAvatarHolder.removeAllViews()
            riderAvatarHolder.addView(UiKit.makeAvatarView(this, rider, 38, 14f))
        }
        val hzDisplay = if (snap.packetsPerSec >= 15f) 30 else snap.packetsPerSec.roundToInt()
        val chromeKey = "${rider.name}|${sess.beforePhotoPath.isNotBlank()}|${snap.status}|$hzDisplay|${hr.isConnected}|${hr.bpm}|${sess.isRecording}|${sess.isPaused}|${sess.autoPausedByZeroRpm}|${sess.hudActive}|${ftms.isBroadcasting}|${ftms.statusText}"
        if (chromeKey != lastHeaderChromeKey) {
            lastHeaderChromeKey = chromeKey
            riderNameTv.text = rider.name

            if (sess.beforePhotoPath.isNotBlank()) {
                beforePhotoBtn.text = "BEFORE OK"
                beforePhotoBtn.background = UiKit.pillDrawable("#0B291E", "#10B981")
                beforePhotoBtn.setTextColor(Color.parseColor("#6EE7B7"))
            } else {
                beforePhotoBtn.text = "BEFORE PIC"
                beforePhotoBtn.background = UiKit.pillDrawable("#1E293B", "#334155")
                beforePhotoBtn.setTextColor(Color.parseColor("#CBD5E1"))
            }

            when (snap.status) {
                ConnectionStatus.CONNECTED -> {
                    sensorStatusPill.text = "PELOTON LIVE • $hzDisplay Hz"
                    sensorStatusPill.setTextColor(Color.parseColor("#6EE7B7"))
                    sensorStatusPill.background = UiKit.pillDrawable("#0B291E", "#10B981")
                }
                ConnectionStatus.SIMULATOR -> {
                    sensorStatusPill.text = "DEMO SIMULATOR"
                    sensorStatusPill.setTextColor(Color.parseColor("#7DD3FC"))
                    sensorStatusPill.background = UiKit.pillDrawable("#0C2538", "#0EA5E9")
                }
                ConnectionStatus.CONNECTING -> {
                    sensorStatusPill.text = "CONNECTING..."
                    sensorStatusPill.setTextColor(Color.parseColor("#FDE68A"))
                    sensorStatusPill.background = UiKit.pillDrawable("#2A2210", "#F59E0B")
                }
                ConnectionStatus.ERROR -> {
                    sensorStatusPill.text = "SENSOR ERROR"
                    sensorStatusPill.setTextColor(Color.parseColor("#FCA5A5"))
                    sensorStatusPill.background = UiKit.pillDrawable("#2D1215", "#EF4444")
                }
            }

            // Heart Rate top pill
            if (hr.isConnected && hr.bpm > 0) {
                val hrz = RideSessionManager.currentHrZone(hr.bpm)
                hrPillTv.text = "HR ${hr.bpm} • ${hrz.shortName}"
                hrPillTv.setTextColor(Color.WHITE)
                hrPillTv.background = UiKit.pillDrawable(hrz.colorHex, hrz.colorHex)
            } else {
                hrPillTv.text = "HR: PAIR"
                hrPillTv.setTextColor(Color.parseColor("#FDA4AF"))
                hrPillTv.background = UiKit.pillDrawable("#241118", "#9F1239")
            }

            if (!sess.isRecording) {
                rideActionBtn.text = "START RIDE"
                rideActionBtn.background = UiKit.pillDrawable("#059669", "#10B981")
                finishRideBtn.visibility = View.GONE
            } else {
                rideActionBtn.text = when {
                    sess.isPaused && sess.autoPausedByZeroRpm -> "AUTO-PAUSED"
                    sess.isPaused -> "RESUME"
                    else -> "PAUSE"
                }
                rideActionBtn.background = if (sess.isPaused) UiKit.pillDrawable("#D97706", "#F59E0B") else UiKit.pillDrawable("#1E293B", "#475569")
                finishRideBtn.visibility = View.VISIBLE
            }

            floatHudBtn.text = if (sess.hudActive) "HUD: ON" else "FLOAT HUD"
            floatHudBtn.background = if (sess.hudActive) UiKit.pillDrawable("#0B291E", "#10B981") else UiKit.pillDrawable("#1E293B", "#475569")

            // BLE FTMS card status
            ftmsStatusTv.text = ftms.statusText
            ftmsToggleBtn.text = if (ftms.isBroadcasting) "Stop BLE FTMS Cast" else "Enable BLE FTMS Cast"
            ftmsToggleBtn.background = if (ftms.isBroadcasting) UiKit.pillDrawable("#0B291E", "#10B981") else UiKit.pillDrawable("#7C3AED", "#A78BFA")
        }

        // Only update the currently visible tab at 30 Hz so Arcade runs at locked 60 FPS with zero background layout churn!
        val wattsInt = snap.watts.roundToInt()

        if (activeTab == Tab.JUST_RIDE) {
            // Pedal-to-Start on Just Ride: hop on and spin >=20 RPM for 2s to start automatically!
            if (!sess.isRecording && !sess.armedForPedalStart && welcomeOverlay.visibility != View.VISIBLE) {
                if (snap.cadenceRpm >= 20) {
                    val nowMs = System.currentTimeMillis()
                    if (justRidePedalStartSinceMs == 0L) {
                        justRidePedalStartSinceMs = nowMs
                    } else if (nowMs - justRidePedalStartSinceMs >= 2000L) {
                        justRidePedalStartSinceMs = 0L
                        RideSessionManager.startFreeRide("Just Ride", RideMode.FREE_RIDE)
                        Toast.makeText(this, "Pedaling detected — Just Ride started!", Toast.LENGTH_SHORT).show()
                    }
                } else {
                    justRidePedalStartSinceMs = 0L
                }
            } else {
                justRidePedalStartSinceMs = 0L
            }

            val zone = RideSessionManager.currentZone(snap.watts)
            val wkg = snap.watts / rider.weightKg.coerceAtLeast(35f)
            jrCadenceTv.text = snap.cadenceRpm.toString()
            jrResistanceTv.text = snap.resistance.toString()
            jrOutputTv.text = wattsInt.toString()
            val zoneKey = "${zone.shortName}|${zone.colorHex}"
            if (zoneKey != lastJrZoneKey) {
                lastJrZoneKey = zoneKey
                jrZoneBadge.text = "${zone.shortName} • ${zone.label.uppercase()}"
                jrZoneBadge.background = UiKit.pillDrawable(zone.colorHex)
            }
            jrWkgTv.text = String.format("%.2f W/kg", wkg)

            val displaySpeed = if (sess.activeRoute != null) sess.routeSpeedMph else snap.speedMph
            jrSpeedTv.text = String.format("%.1f mph", displaySpeed)
            jrDistTv.text = String.format("%.2f mi", sess.distanceMiles)
            jrKjTv.text = String.format("%.0f kJ", sess.totalKj)
            jrHrTv.text = if (hr.bpm > 0) "${hr.bpm} bpm" else "— bpm"
            jrTimeTv.text = UiKit.formatDuration(sess.elapsedSec)

            val now = System.currentTimeMillis()
            if (snap.packetCount > 0 && now - lastSparklineMs >= 450L) {
                lastSparklineMs = now
                jrSparkline.addSample(snap.watts, snap.cadenceRpm)
            }
        }

        // Tab 2: Workouts
        if (activeTab == Tab.WORKOUTS) {
            val activeWk = sess.activeWorkout
            if (activeWk != null && sess.isRecording) {
                workoutBrowseView.visibility = View.GONE
                workoutActiveView.visibility = View.VISIBLE
                wkTitleTv.text = "${activeWk.name}  •  ${UiKit.formatDuration(sess.elapsedSec)} / ${UiKit.formatDuration(activeWk.totalDurationSec)}"
                wkInZonePillTv.text = "IN-ZONE ${sess.inZonePct}%"
                wkBiasTv.text = "${sess.intensityBiasPct}%"
                wkVoiceBtn.text = if (sess.voiceCoachEnabled) "Voice: ON" else "Voice: OFF"
                wkVoiceBtn.background = if (sess.voiceCoachEnabled) UiKit.pillDrawable("#0B291E", "#10B981") else UiKit.pillDrawable("#1E293B", "#334155")
                wkVoiceBtn.setTextColor(Color.parseColor(if (sess.voiceCoachEnabled) "#6EE7B7" else "#94A3B8"))

                wkCueTv.text = sess.activeCue.ifBlank { sess.currentSegment?.label ?: "Hold steady!" }
                val nxt = sess.nextSegment
                if (nxt != null) {
                    val nxtZone = PowerZone.forRatio(nxt.startFtpRatio)
                    val nxtCad = nxt.targetCadence?.let { " @ $it RPM" } ?: ""
                    wkUpNextTv.text = "UP NEXT: ${nxt.label} • ${sess.nextTargetWatts}W (${nxtZone.shortName})$nxtCad"
                    val warning = sess.segmentRemainingSec in 1..10
                    wkUpNextTv.background = if (warning) UiKit.cardDrawable("#2A2210", "#F59E0B", 14f) else UiKit.cardDrawable(UiKit.BG_CARD, "#334155", 14f)
                    wkUpNextTv.setTextColor(Color.parseColor(if (warning) "#FDE68A" else "#CBD5E1"))
                } else {
                    wkUpNextTv.text = "FINAL INTERVAL — FINISH STRONG!"
                    wkUpNextTv.background = UiKit.cardDrawable("#0B291E", "#10B981", 14f)
                    wkUpNextTv.setTextColor(Color.parseColor("#6EE7B7"))
                }

                wkSegTimerTv.text = UiKit.formatDuration(sess.segmentRemainingSec)
                wkTargetWattsTv.text = sess.targetWatts.toString()
                wkActualWattsTv.text = wattsInt.toString()
                wkActualCadTv.text = snap.cadenceRpm.toString()
                wkTargetCadTv.text = sess.targetCadence?.let { "Target: $it RPM" } ?: "Target: Self-selected"
                wkResistanceTv.text = snap.resistance.toString()
                wkPowerGauge.update(wattsInt, sess.targetWatts)

                val delta = sess.ghostDeltaKj
                if (delta != null) {
                    wkGhostTv.visibility = View.VISIBLE
                    val sign = if (delta >= 0f) "+" else ""
                    val who = sess.ghostRiderName ?: "PR"
                    wkGhostTv.text = "GHOST ($who): $sign${delta.roundToInt()} kJ"
                    wkGhostTv.background = if (delta >= 0f) UiKit.pillDrawable("#0B291E", "#10B981") else UiKit.pillDrawable("#3B1318", "#EF4444")
                } else {
                    wkGhostTv.visibility = View.GONE
                }
                wkProfileView.update(activeWk, rider.ftpWatts, sess.workoutClockSec, sess.samples, sess.intensityBiasPct)
            } else {
                workoutBrowseView.visibility = View.VISIBLE
                workoutActiveView.visibility = View.GONE
            }
        }

        // Tab 3: Routes
        if (activeTab == Tab.ROUTES) {
            val activeRt = sess.activeRoute
            if (activeRt != null && sess.isRecording) {
                routeBrowseView.visibility = View.GONE
                routeActiveView.visibility = View.VISIBLE
                rtTitleTv.text = "${activeRt.name}  (${activeRt.region})"
                rtGradeTv.text = String.format("%+.1f%%", sess.currentGradePercent)
                rtRecResTv.text = sess.recommendedResistance.toString()
                rtCurResTv.text = snap.resistance.toString()
                rtWattsTv.text = wattsInt.toString()
                rtSpeedTv.text = String.format("%.1f mph", sess.routeSpeedMph)
                val remMiles = ((activeRt.totalDistanceMeters - sess.routeDistanceMeters).coerceAtLeast(0f)) / 1609.344f
                rtDistRemTv.text = String.format("%.2f mi", remMiles)
                rtEleGainTv.text = "${(sess.elevationGainedMeters * 3.28084f).roundToInt()} ft"
                rtElevationView.update(activeRt, sess.routeDistanceMeters)
            } else {
                routeBrowseView.visibility = View.VISIBLE
                routeActiveView.visibility = View.GONE
            }
        }

        // Tab 4: Arcade
        if (activeTab == Tab.ARCADE) {
            arcadePane.updateTelemetry(snap)
        }

        // Tab 5: Video
        if (activeTab == Tab.VIDEO) {
            videoPane.updateTelemetry(snap, sess)
        }
    }
}
