package com.cyclestudio.app.service

import android.content.Context
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.SystemClock
import android.view.KeyEvent
import com.cyclestudio.app.ble.FtmsBroadcaster
import com.cyclestudio.app.ble.FtmsState
import com.cyclestudio.app.ble.HeartRateManager
import com.cyclestudio.app.ble.HrState
import com.cyclestudio.app.data.CycleDatabase
import com.cyclestudio.app.data.GpxRoute
import com.cyclestudio.app.data.HrZone
import com.cyclestudio.app.data.PowerZone
import com.cyclestudio.app.data.RideMode
import com.cyclestudio.app.data.RideRecord
import com.cyclestudio.app.data.RiderProfile
import com.cyclestudio.app.data.TelemetrySample
import com.cyclestudio.app.data.Workout
import com.cyclestudio.app.data.WorkoutSegment
import com.cyclestudio.app.export.CloudSyncManager
import com.cyclestudio.app.route.GpxParser
import com.cyclestudio.app.sensor.PelotonSensorClient
import com.cyclestudio.app.sensor.TelemetrySnapshot
import com.cyclestudio.app.workout.BuiltInWorkouts
import com.cyclestudio.app.workout.VoiceCoach
import com.cyclestudio.app.workout.WorkoutParser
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
import java.io.File
import kotlin.math.roundToInt

data class RideSessionState(
    val isRecording: Boolean = false,
    val isPaused: Boolean = false,
    val mode: RideMode = RideMode.FREE_RIDE,
    val title: String = "Just Ride",
    val elapsedSec: Int = 0,
    val totalKj: Float = 0f,
    val distanceMiles: Float = 0f,
    val avgWatts: Float = 0f,
    val maxWatts: Float = 0f,
    val avgCadence: Int = 0,
    val avgResistance: Int = 0,
    val avgHr: Int = 0,
    val maxHr: Int = 0,
    val calories: Int = 0,
    val samples: List<TelemetrySample> = emptyList(),
    // Structured workout state
    val activeWorkout: Workout? = null,
    val currentSegment: WorkoutSegment? = null,
    val nextSegment: WorkoutSegment? = null,
    val nextTargetWatts: Int = 0,
    val segmentRemainingSec: Int = 0,
    val workoutClockSec: Int = 0,
    val intensityBiasPct: Int = 100,
    val inZonePct: Int = 0,
    val voiceCoachEnabled: Boolean = true,
    val targetWatts: Int = 0,
    val targetCadence: Int? = null,
    val activeCue: String = "",
    val ghostDeltaKj: Float? = null,
    val ghostRiderName: String? = null,
    val ghostFamilyMode: Boolean = true,
    val workoutCompleted: Boolean = false,
    // GPX route state
    val activeRoute: GpxRoute? = null,
    val routeDistanceMeters: Float = 0f,
    val currentGradePercent: Float = 0f,
    val currentElevationMeters: Float = 0f,
    val elevationGainedMeters: Float = 0f,
    val recommendedResistance: Int = 35,
    val routeSpeedMph: Float = 0f,
    val routeCompleted: Boolean = false,
    // Accountability & HUD
    val minTargetWatts: Int = 0,
    val accountabilityAlert: Boolean = false,
    val hudActive: Boolean = false,
    // External video / YouTube class tracking + Pedal-to-Start + Auto-Pause
    val workoutId: String? = null,
    val armedForPedalStart: Boolean = false,
    val armedTitle: String = "SmartTube Ride",
    val armedWorkoutId: String? = null,
    val autoPauseEnabled: Boolean = true,
    val autoPausedByZeroRpm: Boolean = false,
    // Opt-in Before workout photo path
    val beforePhotoPath: String = ""
)

object RideSessionManager {
    private const val PREFS_NAME = "cyclestudio_prefs"
    private const val KEY_ACTIVE_USER_ID = "active_user_id"
    private const val KEY_AUTO_PAUSE = "pref_auto_pause"
    private const val KEY_FTMS_ENABLED = "pref_ftms_enabled"
    private const val KEY_FAMILY_GOAL_KJ = "pref_family_weekly_goal_kj"
    private const val KEY_VOICE_COACH = "pref_voice_coach"

    private var initialized = false
    private lateinit var appContext: Context
    fun context(): Context = appContext
    lateinit var db: CycleDatabase
        private set
    lateinit var sensorClient: PelotonSensorClient
        private set
    lateinit var hrManager: HeartRateManager
        private set
    lateinit var ftmsBroadcaster: FtmsBroadcaster
        private set

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var tickJob: Job? = null
    private var toneGen: ToneGenerator? = null
    private var voiceCoach: VoiceCoach? = null

    private val _riders = MutableStateFlow<List<RiderProfile>>(emptyList())
    val riders: StateFlow<List<RiderProfile>> = _riders.asStateFlow()

    private val _activeRider = MutableStateFlow(RiderProfile(id = 1L, name = "Rider 1"))
    val activeRider: StateFlow<RiderProfile> = _activeRider.asStateFlow()

    private val _session = MutableStateFlow(RideSessionState())
    val session: StateFlow<RideSessionState> = _session.asStateFlow()

    private val _workouts = MutableStateFlow<List<Workout>>(BuiltInWorkouts.library)
    val workouts: StateFlow<List<Workout>> = _workouts.asStateFlow()

    private val _routes = MutableStateFlow<List<GpxRoute>>(GpxParser.builtInRoutes)
    val routes: StateFlow<List<GpxRoute>> = _routes.asStateFlow()

    private val _remoteVideoUrl = MutableStateFlow<String?>(null)
    val remoteVideoUrl: StateFlow<String?> = _remoteVideoUrl.asStateFlow()

    private val _syncNotification = MutableStateFlow<String?>(null)
    val syncNotification: StateFlow<String?> = _syncNotification.asStateFlow()

    private val _cycleStudioForeground = MutableStateFlow(true)
    val cycleStudioForeground: StateFlow<Boolean> = _cycleStudioForeground.asStateFlow()

    val telemetry: StateFlow<TelemetrySnapshot> get() = sensorClient.state
    val hrState: StateFlow<HrState> get() = hrManager.state
    val ftmsState: StateFlow<FtmsState> get() = ftmsBroadcaster.state

    // Internal accumulators
    private var startedAtMs = 0L
    private var totalJoules = 0.0
    private var distanceMeters = 0.0
    private var sumWatts = 0.0
    private var sumCadence = 0L
    private var sumResistance = 0L
    private var sumHr = 0L
    private var hrSampleCount = 0
    private var maxHrRecorded = 0
    private var sampleCount = 0
    private var maxWatts = 0f
    private val recordedSamples = mutableListOf<TelemetrySample>()
    private var ghostRide: RideRecord? = null
    private var ghostName: String? = null
    private var lastElevationMeters = 0f
    private var elevationGainMeters = 0f
    private var lowWattStreakSec = 0
    private var zeroCadenceStreakSec = 0
    private var pausedIdleSec = 0
    private var lastSegmentIndex = -1
    private var workoutElapsedOffsetSec = 0
    private var inZoneSeconds = 0
    private var totalTargetSeconds = 0

    fun workoutsDir(): File = File(appContext.getExternalFilesDir(null) ?: appContext.filesDir, "workouts").apply { mkdirs() }
    fun routesDir(): File = File(appContext.getExternalFilesDir(null) ?: appContext.filesDir, "routes").apply { mkdirs() }
    fun exportsDir(): File = File(appContext.getExternalFilesDir(null) ?: appContext.filesDir, "exports").apply { mkdirs() }
    fun photosDir(): File = File(appContext.getExternalFilesDir(null) ?: appContext.filesDir, "photos").apply { mkdirs() }

    fun setBeforePhoto(path: String) {
        _session.value = _session.value.copy(beforePhotoPath = path)
    }

    fun updateRiderPhoto(userId: Long, photoPath: String) {
        db.updateUserPhoto(userId, photoPath)
        reloadRiders()
    }

    @Synchronized
    fun init(context: Context) {
        if (initialized) return
        appContext = context.applicationContext
        db = CycleDatabase(appContext)
        sensorClient = PelotonSensorClient(appContext)
        hrManager = HeartRateManager(appContext)
        ftmsBroadcaster = FtmsBroadcaster(appContext)
        sensorClient.start()
        runCatching {
            toneGen = ToneGenerator(AudioManager.STREAM_MUSIC, 65)
        }
        reloadRiders()
        reloadLibraries()
        val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val autoPausePref = prefs.getBoolean(KEY_AUTO_PAUSE, true)
        val voicePref = prefs.getBoolean(KEY_VOICE_COACH, true)
        voiceCoach = VoiceCoach(appContext).apply { enabled = voicePref }
        _session.value = _session.value.copy(
            autoPauseEnabled = autoPausePref,
            voiceCoachEnabled = voicePref
        )

        // Remember each rider's paired BLE HR monitor for silent auto-reconnect
        hrManager.onDeviceConnected = { addr, name ->
            val uid = _activeRider.value.id
            appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
                .putString("hr_mac_u$uid", addr)
                .putString("hr_name_u$uid", name)
                .apply()
        }

        // Restore persisted BLE FTMS Smart-Trainer Cast + try rider's last HR strap + initial Cloud Scoreboard sync
        val shouldAutoFtms = prefs.getBoolean(KEY_FTMS_ENABLED, false)
        scope.launch {
            delay(1200L)
            if (shouldAutoFtms) {
                ftmsBroadcaster.start()
            }
            tryAutoReconnectHrForRider(_activeRider.value.id)
            delay(1500L)
            com.cyclestudio.app.export.CloudScoreboardSync.syncNowAsync()
        }

        // Forward live Peloton telemetry to BLE FTMS smart-trainer broadcaster + handle Pedal-to-Start
        scope.launch {
            sensorClient.state.collect { snap ->
                ftmsBroadcaster.pushTelemetry(snap)
                val cur = _session.value
                if (!cur.isRecording && cur.armedForPedalStart && snap.cadenceRpm >= 15) {
                    startFreeRide(
                        title = cur.armedTitle.ifBlank { "SmartTube Ride" },
                        mode = RideMode.HUD_OVERLAY,
                        workoutId = cur.armedWorkoutId
                    )
                }
            }
        }
        initialized = true
    }

    fun reloadRiders() {
        val list = db.getAllUsers()
        _riders.value = list
        val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val savedId = prefs.getLong(KEY_ACTIVE_USER_ID, -1L)
        val chosen = list.firstOrNull { it.id == savedId } ?: list.firstOrNull()
        if (chosen != null) {
            _activeRider.value = chosen
            prefs.edit().putLong(KEY_ACTIVE_USER_ID, chosen.id).apply()
        }
    }

    fun selectRider(userId: Long) {
        val found = _riders.value.firstOrNull { it.id == userId } ?: db.getUserById(userId) ?: return
        if (found.id != _activeRider.value.id && _session.value.isRecording) {
            // Save the previous rider's active session cleanly before switching profiles
            finishAndSaveRide()
        }
        _activeRider.value = found
        appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putLong(KEY_ACTIVE_USER_ID, found.id).apply()
        tryAutoReconnectHrForRider(found.id)
    }

    fun setFtmsEnabled(enabled: Boolean) {
        appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_FTMS_ENABLED, enabled).apply()
        if (enabled) ftmsBroadcaster.start() else ftmsBroadcaster.stop()
    }

    fun getFamilyWeeklyGoalKj(): Int =
        appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getInt(KEY_FAMILY_GOAL_KJ, 1000).coerceIn(100, 20000)

    fun setFamilyWeeklyGoalKj(goalKj: Int) {
        appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putInt(KEY_FAMILY_GOAL_KJ, goalKj.coerceIn(100, 20000)).apply()
        com.cyclestudio.app.export.CloudScoreboardSync.syncNowAsync()
    }

    fun tryAutoReconnectHrForRider(userId: Long) {
        val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val mac = prefs.getString("hr_mac_u$userId", null) ?: return
        val name = prefs.getString("hr_name_u$userId", null)
        if (!hrManager.state.value.isConnected) {
            hrManager.tryAutoReconnect(mac, name)
        }
    }

    fun addRider(
        name: String,
        color: String,
        ftpWatts: Int,
        weightKg: Float,
        maxHr: Int = 185,
        intervalsId: String = "",
        intervalsKey: String = "",
        stravaToken: String = ""
    ): RiderProfile {
        val created = db.createUser(name, color, ftpWatts, weightKg, maxHr, intervalsId, intervalsKey, stravaToken)
        reloadRiders()
        selectRider(created.id)
        return created
    }

    fun updateRider(profile: RiderProfile) {
        db.updateUser(profile)
        reloadRiders()
        if (_activeRider.value.id == profile.id) {
            _activeRider.value = profile
        }
    }

    fun deleteRider(userId: Long): Boolean {
        if (_riders.value.size <= 1) return false
        db.deleteUser(userId)
        reloadRiders()
        return true
    }

    fun reloadLibraries() {
        val customW = WorkoutParser.loadCustomWorkouts(workoutsDir())
        _workouts.value = customW + BuiltInWorkouts.library

        val customR = GpxParser.loadCustomRoutes(routesDir())
        _routes.value = customR + GpxParser.builtInRoutes
    }

    fun pushRemoteVideoUrl(url: String) { _remoteVideoUrl.value = url }
    fun clearRemoteVideoUrl() { _remoteVideoUrl.value = null }
    fun clearSyncNotification() { _syncNotification.value = null }
    fun notifyAutoSaved(ride: RideRecord) {
        _syncNotification.value = "Auto-saved \"${ride.title}\" (${ride.totalKj.roundToInt()} kJ)!"
    }
    fun setHudActive(active: Boolean) { _session.value = _session.value.copy(hudActive = active) }
    fun setCycleStudioForeground(inForeground: Boolean) { _cycleStudioForeground.value = inForeground }

    fun setGhostFamilyMode(familyMode: Boolean) {
        _session.value = _session.value.copy(ghostFamilyMode = familyMode)
    }

    fun setMinTargetWatts(watts: Int) {
        lowWattStreakSec = 0
        _session.value = _session.value.copy(
            minTargetWatts = watts.coerceAtLeast(0),
            accountabilityAlert = false
        )
    }

    fun setAutoPauseEnabled(enabled: Boolean) {
        zeroCadenceStreakSec = 0
        appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_AUTO_PAUSE, enabled).apply()
        _session.value = _session.value.copy(
            autoPauseEnabled = enabled,
            autoPausedByZeroRpm = if (!enabled) false else _session.value.autoPausedByZeroRpm
        )
    }

    fun renameSavedRide(rideId: Long, newTitle: String): RideRecord? {
        val clean = newTitle.trim().take(90)
        if (clean.isEmpty()) return null
        db.updateRideTitle(rideId, clean)
        return db.getRideById(rideId)
    }

    /** Formats noisy YouTube video titles into crisp, Strava/History-ready workout names. */
    fun formatVideoRideTitle(rawTitle: String, channel: String? = null): String {
        var t = rawTitle
            .replace(Regex("#\\S+"), "")
            .replace(Regex("[\\uD83C-\\uDBFF\\uDC00-\\uDFFF]+"), "")
            .replace(Regex("[\\u2600-\\u27BF\\uFE0F]"), "")
            .replace(Regex("\\s*[|•]+\\s*"), " • ")
            .replace(Regex("\\s+"), " ")
            .trim()
            .trim('-', '|', '•', ' ')

        if (t.isBlank()) t = "SmartTube Ride"

        val shortChan = channel
            ?.replace(Regex("\\s+(Cycling|Fitness|Official|Channel|TV)$", RegexOption.IGNORE_CASE), "")
            ?.trim()
            ?.takeIf { it.length in 2..26 }

        if (shortChan != null && !t.contains(shortChan, ignoreCase = true)) {
            val maxBase = (64 - shortChan.length - 3).coerceAtLeast(24)
            val base = if (t.length > maxBase) t.take(maxBase).trimEnd() + "…" else t
            return "$base — $shortChan"
        }
        return if (t.length > 68) t.take(66).trimEnd() + "…" else t
    }

    fun extractYoutubeWorkoutId(url: String?): String? {
        if (url.isNullOrBlank()) return null
        val patterns = listOf(
            Regex("[?&]v=([A-Za-z0-9_-]{11})"),
            Regex("youtu\\.be/([A-Za-z0-9_-]{11})"),
            Regex("youtube\\.com/shorts/([A-Za-z0-9_-]{11})"),
            Regex("youtube\\.com/live/([A-Za-z0-9_-]{11})")
        )
        for (p in patterns) {
            val id = p.find(url)?.groupValues?.getOrNull(1)
            if (!id.isNullOrBlank()) return "yt:$id"
        }
        return null
    }

    private fun isGenericRideTitle(title: String): Boolean {
        val lower = title.trim().lowercase()
        return lower.isEmpty() ||
            lower == "just ride" ||
            lower == "smarttube ride" ||
            lower == "floating hud ride" ||
            lower == "5-min guided warm-up" ||
            lower == "spin classes" ||
            lower == "4k scenic rides" ||
            lower == "youtube"
    }

    /**
     * Arms a SmartTube / external ride in Pedal-to-Start mode so the timer doesn't run while
     * browsing videos. If a ride is already recording, upgrades its title & loads any repeat-class PR!
     */
    fun armRideForPedalStart(
        title: String,
        workoutId: String? = null,
        channel: String? = null
    ) {
        val cleanTitle = formatVideoRideTitle(title, channel)
        val cur = _session.value
        if (cur.isRecording) {
            if (cur.activeWorkout != null || cur.activeRoute != null) return
            val updatedTitle = if (isGenericRideTitle(cur.title) || !isGenericRideTitle(cleanTitle)) cleanTitle else cur.title
            attachWorkoutIdAndGhost(workoutId)
            _session.value = _session.value.copy(
                title = updatedTitle,
                workoutId = workoutId ?: cur.workoutId,
                ghostRiderName = ghostName
            )
            return
        }
        _session.value = cur.copy(
            armedForPedalStart = true,
            armedTitle = cleanTitle,
            armedWorkoutId = workoutId
        )
    }

    fun disarmPedalStart() {
        val cur = _session.value
        if (cur.armedForPedalStart) {
            _session.value = cur.copy(armedForPedalStart = false)
        }
    }

    /** Called by CycleNavAccessibilityService when a user selects a video inside SmartTube directly. */
    fun onExternalVideoTitleDetected(rawTitle: String) {
        val clean = formatVideoRideTitle(rawTitle)
        if (isGenericRideTitle(clean)) return
        val cur = _session.value
        if (cur.isRecording) {
            if (cur.activeWorkout != null || cur.activeRoute != null) return
            // Don't overwrite a richer Favorite title that already has "— Instructor" unless it's a new video
            val alreadyMatches = cur.title.startsWith(clean.take(20), ignoreCase = true)
            if (!alreadyMatches && (isGenericRideTitle(cur.title) || cur.mode == RideMode.HUD_OVERLAY)) {
                _session.value = cur.copy(title = clean)
            }
        } else if (cur.armedForPedalStart) {
            val alreadyMatches = cur.armedTitle.startsWith(clean.take(20), ignoreCase = true)
            if (!alreadyMatches) {
                _session.value = cur.copy(armedTitle = clean)
            }
        }
    }

    private fun attachWorkoutIdAndGhost(workoutId: String?) {
        if (workoutId.isNullOrBlank()) return
        val prev = _session.value
        val ghostLookup = db.getBestGhostRide(
            userId = if (prev.ghostFamilyMode) null else _activeRider.value.id,
            workoutId = workoutId
        )
        ghostRide = ghostLookup?.first
        ghostName = ghostLookup?.second?.name
    }

    /** Sends standard Android media Play/Pause key events to sync SmartTube video with workout pause. */
    fun dispatchExternalMediaPlayPause(pause: Boolean) {
        runCatching {
            val am = appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
            val keyCode = if (pause) KeyEvent.KEYCODE_MEDIA_PAUSE else KeyEvent.KEYCODE_MEDIA_PLAY
            val now = SystemClock.uptimeMillis()
            am.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0))
            am.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, keyCode, 0))
        }
    }

    fun startFreeRide(
        title: String = "Just Ride",
        mode: RideMode = RideMode.FREE_RIDE,
        workoutId: String? = null
    ) {
        resetAccumulators()
        startedAtMs = System.currentTimeMillis()
        val prev = _session.value
        if (!workoutId.isNullOrBlank()) {
            val ghostLookup = db.getBestGhostRide(
                userId = if (prev.ghostFamilyMode) null else _activeRider.value.id,
                workoutId = workoutId
            )
            ghostRide = ghostLookup?.first
            ghostName = ghostLookup?.second?.name
        }
        _session.value = RideSessionState(
            isRecording = true,
            isPaused = false,
            mode = mode,
            title = title,
            workoutId = workoutId,
            ghostRiderName = ghostName,
            ghostFamilyMode = prev.ghostFamilyMode,
            minTargetWatts = prev.minTargetWatts,
            hudActive = prev.hudActive,
            autoPauseEnabled = prev.autoPauseEnabled,
            armedForPedalStart = false,
            beforePhotoPath = prev.beforePhotoPath
        )
        startTicker()
    }

    fun setVoiceCoachEnabled(enabled: Boolean) {
        appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_VOICE_COACH, enabled).apply()
        voiceCoach?.enabled = enabled
        if (!enabled) voiceCoach?.stop()
        _session.value = _session.value.copy(voiceCoachEnabled = enabled)
    }

    fun adjustIntensityBias(deltaPct: Int) {
        val cur = _session.value
        val wk = cur.activeWorkout ?: return
        val nextBias = (cur.intensityBiasPct + deltaPct).coerceIn(70, 130)
        val ftp = _activeRider.value.ftpWatts
        val biasMul = nextBias / 100f
        val curClock = cur.elapsedSec + workoutElapsedOffsetSec
        var segTargetW = cur.targetWatts
        var nextTargetW = cur.nextTargetWatts
        var cursor = 0
        for (i in wk.segments.indices) {
            val s = wk.segments[i]
            if (curClock < cursor + s.durationSec) {
                val offset = (curClock - cursor).coerceAtLeast(0)
                segTargetW = (s.ftpRatioAt(offset) * ftp * biasMul).roundToInt()
                val nxt = wk.segments.getOrNull(i + 1)
                nextTargetW = nxt?.let { (it.startFtpRatio * ftp * biasMul).roundToInt() } ?: 0
                break
            }
            cursor += s.durationSec
        }
        _session.value = cur.copy(
            intensityBiasPct = nextBias,
            targetWatts = segTargetW,
            nextTargetWatts = nextTargetW
        )
    }

    fun skipCurrentInterval() {
        val cur = _session.value
        val wk = cur.activeWorkout ?: return
        if (!cur.isRecording || cur.workoutCompleted) return
        val curClock = cur.elapsedSec + workoutElapsedOffsetSec
        var cursor = 0
        for (i in wk.segments.indices) {
            val s = wk.segments[i]
            if (curClock < cursor + s.durationSec) {
                val jumpTo = cursor + s.durationSec
                workoutElapsedOffsetSec = jumpTo - cur.elapsedSec
                val nextSeg = wk.segments.getOrNull(i + 1)
                val afterSeg = wk.segments.getOrNull(i + 2)
                val ftp = _activeRider.value.ftpWatts
                val biasMul = cur.intensityBiasPct / 100f
                if (nextSeg != null) {
                    val newTarget = (nextSeg.startFtpRatio * ftp * biasMul).roundToInt()
                    val afterTarget = afterSeg?.let { (it.startFtpRatio * ftp * biasMul).roundToInt() } ?: 0
                    lastSegmentIndex = i + 1
                    beep(high = true)
                    announceSegment(nextSeg, newTarget)
                    _session.value = cur.copy(
                        currentSegment = nextSeg,
                        nextSegment = afterSeg,
                        nextTargetWatts = afterTarget,
                        segmentRemainingSec = nextSeg.durationSec,
                        workoutClockSec = jumpTo,
                        targetWatts = newTarget,
                        targetCadence = nextSeg.targetCadence,
                        activeCue = nextSeg.cues.firstOrNull()?.message ?: nextSeg.label
                    )
                } else {
                    beep(high = true)
                    voiceCoach?.speak("Workout complete! Great job. Tap finish and save.")
                    _session.value = cur.copy(
                        workoutCompleted = true,
                        segmentRemainingSec = 0,
                        workoutClockSec = wk.totalDurationSec,
                        nextSegment = null,
                        nextTargetWatts = 0,
                        activeCue = "Workout Complete! Tap FINISH & SAVE to log your ride."
                    )
                }
                return
            }
            cursor += s.durationSec
        }
    }

    private fun announceSegment(seg: WorkoutSegment, targetW: Int) {
        val cadPart = seg.targetCadence?.let { " at $it R P M" } ?: ""
        voiceCoach?.speak("${seg.label}. Target $targetW watts$cadPart.")
    }

    fun startWorkout(workout: Workout) {
        resetAccumulators()
        startedAtMs = System.currentTimeMillis()
        val prev = _session.value
        val ghostLookup = db.getBestGhostRide(
            userId = if (prev.ghostFamilyMode) null else _activeRider.value.id,
            workoutId = workout.id
        )
        ghostRide = ghostLookup?.first
        ghostName = ghostLookup?.second?.name

        val firstSeg = workout.segments.firstOrNull()
        val secondSeg = workout.segments.getOrNull(1)
        val ftp = _activeRider.value.ftpWatts
        val firstTarget = ((firstSeg?.startFtpRatio ?: 0.6f) * ftp).roundToInt()
        val secondTarget = secondSeg?.let { (it.startFtpRatio * ftp).roundToInt() } ?: 0
        lastSegmentIndex = 0
        _session.value = RideSessionState(
            isRecording = true,
            isPaused = false,
            mode = RideMode.WORKOUT,
            title = workout.name,
            activeWorkout = workout,
            currentSegment = firstSeg,
            nextSegment = secondSeg,
            nextTargetWatts = secondTarget,
            segmentRemainingSec = firstSeg?.durationSec ?: 0,
            workoutClockSec = 0,
            intensityBiasPct = 100,
            inZonePct = 0,
            voiceCoachEnabled = prev.voiceCoachEnabled,
            targetWatts = firstTarget,
            targetCadence = firstSeg?.targetCadence,
            activeCue = firstSeg?.cues?.firstOrNull()?.message ?: firstSeg?.label.orEmpty(),
            ghostRiderName = ghostName,
            ghostFamilyMode = prev.ghostFamilyMode,
            minTargetWatts = prev.minTargetWatts,
            hudActive = prev.hudActive,
            autoPauseEnabled = prev.autoPauseEnabled,
            beforePhotoPath = prev.beforePhotoPath
        )
        beep(high = true)
        if (firstSeg != null) {
            voiceCoach?.speak("Starting ${workout.name}. ${firstSeg.label}, target $firstTarget watts.")
        }
        startTicker()
    }

    fun startRoute(route: GpxRoute) {
        resetAccumulators()
        startedAtMs = System.currentTimeMillis()
        val prev = _session.value
        val ghostLookup = db.getBestGhostRide(
            userId = if (prev.ghostFamilyMode) null else _activeRider.value.id,
            workoutId = route.id
        )
        ghostRide = ghostLookup?.first
        ghostName = ghostLookup?.second?.name

        val startPt = route.points.firstOrNull()
        lastElevationMeters = startPt?.elevationMeters ?: 0f
        elevationGainMeters = 0f
        val startGrade = startPt?.gradePercent ?: 0f
        _session.value = RideSessionState(
            isRecording = true,
            isPaused = false,
            mode = RideMode.GPX_ROUTE,
            title = route.name,
            activeRoute = route,
            routeDistanceMeters = 0f,
            currentGradePercent = startGrade,
            currentElevationMeters = lastElevationMeters,
            elevationGainedMeters = 0f,
            recommendedResistance = GpxParser.recommendedPelotonResistance(startGrade),
            ghostRiderName = ghostName,
            ghostFamilyMode = prev.ghostFamilyMode,
            minTargetWatts = prev.minTargetWatts,
            hudActive = prev.hudActive,
            autoPauseEnabled = prev.autoPauseEnabled,
            beforePhotoPath = prev.beforePhotoPath
        )
        beep(high = true)
        startTicker()
    }

    fun togglePause(syncExternalMedia: Boolean = false) {
        val cur = _session.value
        if (!cur.isRecording) return
        val nextPaused = !cur.isPaused
        zeroCadenceStreakSec = 0
        _session.value = cur.copy(
            isPaused = nextPaused,
            autoPausedByZeroRpm = false
        )
        if (syncExternalMedia) {
            dispatchExternalMediaPlayPause(pause = nextPaused)
        }
    }

    fun finishAndSaveRide(): RideRecord? {
        val cur = _session.value
        tickJob?.cancel()
        tickJob = null

        val rider = _activeRider.value
        val saved: RideRecord? = if (cur.isRecording && cur.elapsedSec >= 5) {
            val workoutOrRouteId = cur.activeWorkout?.id ?: cur.activeRoute?.id ?: cur.workoutId
            val record = RideRecord(
                userId = rider.id,
                title = cur.title,
                mode = cur.mode,
                workoutId = workoutOrRouteId,
                startedAt = if (startedAtMs > 0L) startedAtMs else System.currentTimeMillis(),
                durationSec = cur.elapsedSec,
                totalKj = cur.totalKj,
                avgWatts = cur.avgWatts,
                maxWatts = cur.maxWatts,
                avgCadence = cur.avgCadence,
                avgResistance = cur.avgResistance,
                avgHr = cur.avgHr,
                maxHr = cur.maxHr,
                distanceMiles = cur.distanceMiles,
                calories = cur.calories,
                beforePhotoPath = cur.beforePhotoPath,
                samples = recordedSamples.toList()
            )
            val newId = db.saveRide(record)
            var finalRecord = record.copy(id = newId)
            if (cur.beforePhotoPath.isNotBlank()) {
                val cardPath = com.cyclestudio.app.camera.PhotoCardGenerator.generateWorkoutCard(
                    cur.beforePhotoPath, "", finalRecord, rider, photosDir()
                )
                db.updateRidePhotos(newId, cur.beforePhotoPath, "", cardPath)
                finalRecord = finalRecord.copy(cardPhotoPath = cardPath)
            }

            // Automatic FTP detection & profile update from 5m / 10m / 20m peak efforts (and full recalibration on 20m FTP Test)
            evaluateAutoFtpUpdate(finalRecord, rider)

            // Trigger automatic cloud sync if configured on this rider's profile
            if (rider.hasCloudSync) {
                scope.launch {
                    val msgs = CloudSyncManager.syncRideIfConfigured(finalRecord, rider)
                    if (msgs.isNotEmpty()) {
                        _syncNotification.value = "${rider.name}: " + msgs.joinToString(" • ")
                    }
                }
            }
            // Push updated Family Scoreboard snapshot to configured remote scoreboard (if enabled)
            com.cyclestudio.app.export.CloudScoreboardSync.syncNowAsync()
            finalRecord
        } else {
            null
        }

        _session.value = RideSessionState(
            ghostFamilyMode = cur.ghostFamilyMode,
            minTargetWatts = cur.minTargetWatts,
            hudActive = cur.hudActive,
            autoPauseEnabled = cur.autoPauseEnabled,
            voiceCoachEnabled = cur.voiceCoachEnabled
        )
        resetAccumulators()
        return saved
    }

    private fun bestRollingAvgWatts(samples: List<TelemetrySample>, windowSec: Int): Float {
        if (samples.size < windowSec || windowSec <= 0) return 0f
        var sum = 0.0
        for (i in 0 until windowSec) sum += samples[i].watts
        var best = sum
        for (i in windowSec until samples.size) {
            sum += samples[i].watts - samples[i - windowSec].watts
            if (sum > best) best = sum
        }
        return (best / windowSec).toFloat()
    }

    private fun evaluateAutoFtpUpdate(record: RideRecord, rider: RiderProfile) {
        val samples = record.samples
        if (samples.size < 240) return // Require at least ~4 continuous minutes so short sprints never skew FTP

        val isDedicated20m = record.workoutId == "builtin_ftp_test"
        val isDedicated5m = record.workoutId == "builtin_quick_ftp_5m"
        var bestEstimatedFtp = 0
        var sourceLabel = ""

        if (isDedicated5m && samples.size >= 240) {
            // 5m Quick FTP Finder: measure the 4-minute effort block (skip 60s warm-up if present)
            val effortSamples = if (samples.size >= 280) samples.drop(55) else samples
            val avgEffort = effortSamples.map { it.watts }.average().toFloat()
            bestEstimatedFtp = (avgEffort * 0.82f).roundToInt()
            sourceLabel = "5m FTP Finder"
        } else {
            if (samples.size >= 1140) {
                val w20 = bestRollingAvgWatts(samples, minOf(1200, samples.size))
                val est = (w20 * 0.95f).roundToInt()
                if (est > bestEstimatedFtp) {
                    bestEstimatedFtp = est
                    sourceLabel = "20m peak"
                }
            }
            if (samples.size >= 580 && !isDedicated20m) {
                val w10 = bestRollingAvgWatts(samples, minOf(600, samples.size))
                val est = (w10 * 0.88f).roundToInt()
                if (est > bestEstimatedFtp) {
                    bestEstimatedFtp = est
                    sourceLabel = "10m peak"
                }
            }
            if (samples.size >= 290 && !isDedicated20m) {
                val w5 = bestRollingAvgWatts(samples, minOf(300, samples.size))
                val est = (w5 * 0.82f).roundToInt()
                if (est > bestEstimatedFtp) {
                    bestEstimatedFtp = est
                    sourceLabel = "5m peak"
                }
            }
        }

        if (bestEstimatedFtp < 35) return
        val clampedFtp = bestEstimatedFtp.coerceIn(40, 500)
        val delta = clampedFtp - rider.ftpWatts

        // Check if this is the rider's very first 5+ min calibration ride (allows auto-setting UP or DOWN from starter estimates!)
        val priorLongRides = db.getRidesForUser(rider.id).count { it.durationSec >= 240 && it.id != record.id }
        val allowDownwardCalibration = isDedicated5m ||
            (isDedicated20m && samples.size >= 1080) ||
            (priorLongRides == 0 && record.avgWatts >= 35f)

        val shouldUpdate = if (allowDownwardCalibration) {
            kotlin.math.abs(delta) >= 2
        } else {
            delta >= 3
        }

        if (shouldUpdate) {
            updateRider(rider.copy(ftpWatts = clampedFtp))
            val sign = if (delta >= 0) "+" else ""
            _syncNotification.value = "FTP CALIBRATED FOR ${rider.name.uppercase()}: ${rider.ftpWatts}W -> ${clampedFtp}W ($sign${delta}W from $sourceLabel)"
        }
    }

    fun discardRide() {
        val cur = _session.value
        tickJob?.cancel()
        tickJob = null
        _session.value = RideSessionState(
            ghostFamilyMode = cur.ghostFamilyMode,
            minTargetWatts = cur.minTargetWatts,
            hudActive = cur.hudActive,
            autoPauseEnabled = cur.autoPauseEnabled,
            voiceCoachEnabled = cur.voiceCoachEnabled
        )
        resetAccumulators()
    }

    private fun resetAccumulators() {
        startedAtMs = 0L
        totalJoules = 0.0
        distanceMeters = 0.0
        sumWatts = 0.0
        sumCadence = 0L
        sumResistance = 0L
        sumHr = 0L
        hrSampleCount = 0
        maxHrRecorded = 0
        sampleCount = 0
        maxWatts = 0f
        recordedSamples.clear()
        ghostRide = null
        ghostName = null
        lastElevationMeters = 0f
        elevationGainMeters = 0f
        lowWattStreakSec = 0
        zeroCadenceStreakSec = 0
        pausedIdleSec = 0
        lastSegmentIndex = -1
        workoutElapsedOffsetSec = 0
        inZoneSeconds = 0
        totalTargetSeconds = 0
    }

    private fun startTicker() {
        tickJob?.cancel()
        tickJob = scope.launch {
            while (isActive) {
                delay(1000L)
                tickOneSecond()
            }
        }
    }

    private fun tickOneSecond() {
        val cur = _session.value
        if (!cur.isRecording) return

        val snap = sensorClient.state.value
        val cadence = snap.cadenceRpm.coerceAtLeast(0)

        // Auto-resume when rider starts pedaling again after an Auto-Pause,
        // OR auto-save after 5 minutes idle if >5 min of riding has been recorded!
        if (cur.isPaused) {
            if (cur.autoPauseEnabled && cur.autoPausedByZeroRpm && cadence >= 12) {
                zeroCadenceStreakSec = 0
                pausedIdleSec = 0
                _session.value = cur.copy(isPaused = false, autoPausedByZeroRpm = false)
                if (!_cycleStudioForeground.value && cur.hudActive) {
                    dispatchExternalMediaPlayPause(pause = false)
                }
                return
            }
            pausedIdleSec++
            if (pausedIdleSec >= 300 && cur.elapsedSec > 300) {
                val saved = finishAndSaveRide()
                if (saved != null) notifyAutoSaved(saved)
            }
            return
        }
        pausedIdleSec = 0

        // Auto-pause if cadence stays at 0 RPM for 5 consecutive seconds (after initial 8s ramp-up)
        if (cur.autoPauseEnabled && cur.elapsedSec >= 8) {
            if (cadence <= 2) {
                zeroCadenceStreakSec++
                if (zeroCadenceStreakSec >= 5) {
                    zeroCadenceStreakSec = 0
                    _session.value = cur.copy(isPaused = true, autoPausedByZeroRpm = true)
                    if (!_cycleStudioForeground.value && cur.hudActive) {
                        dispatchExternalMediaPlayPause(pause = true)
                    }
                    return
                }
            } else {
                zeroCadenceStreakSec = 0
            }
        } else {
            zeroCadenceStreakSec = 0
        }

        val hr = hrManager.state.value.bpm
        val rider = _activeRider.value
        val watts = snap.watts.coerceAtLeast(0f)
        val resistance = snap.resistance.coerceIn(0, 100)

        val newElapsed = cur.elapsedSec + 1
        totalJoules += watts.toDouble()
        val totalKj = (totalJoules / 1000.0).toFloat()

        var routeDist = cur.routeDistanceMeters
        var curGrade = cur.currentGradePercent
        var curEle = cur.currentElevationMeters
        var recRes = cur.recommendedResistance
        var routeCompleted = cur.routeCompleted
        val speedMph: Float

        val route = cur.activeRoute
        if (route != null) {
            val ptBefore = route.pointAtDistance(routeDist)
            val mps = GpxParser.solveSpeedMps(watts, rider.weightKg, ptBefore.gradePercent)
            speedMph = mps * 2.23694f
            routeDist = (routeDist + mps).coerceAtMost(route.totalDistanceMeters)
            distanceMeters = routeDist.toDouble()
            val ptNow = route.pointAtDistance(routeDist)
            curGrade = ptNow.gradePercent
            curEle = ptNow.elevationMeters
            val deltaEle = curEle - lastElevationMeters
            if (deltaEle > 0f) elevationGainMeters += deltaEle
            lastElevationMeters = curEle
            recRes = GpxParser.recommendedPelotonResistance(curGrade)
            if (!routeCompleted && routeDist >= route.totalDistanceMeters - 1f) {
                routeCompleted = true
                beep(high = true)
            }
        } else {
            // If a rider is actively spinning (e.g. kids at very low resistance where watts ~= 0),
            // apply a realistic gentle cadence speed floor so pedaling always earns miles!
            val cadenceFloorMph = if (cadence >= 20) (cadence / 90f) * 9.5f else 0f
            speedMph = maxOf(snap.speedMph, cadenceFloorMph)
            distanceMeters += (speedMph * 0.44704)
        }

        val distMiles = (distanceMeters / 1609.344).toFloat()

        sampleCount++
        sumWatts += watts
        sumCadence += cadence
        sumResistance += resistance
        if (watts > maxWatts) maxWatts = watts
        if (hr in 30..240) {
            sumHr += hr
            hrSampleCount++
            if (hr > maxHrRecorded) maxHrRecorded = hr
        }

        val avgWatts = (sumWatts / sampleCount).toFloat()
        val avgCad = (sumCadence / sampleCount).toInt()
        val avgRes = (sumResistance / sampleCount).toInt()
        val avgHr = if (hrSampleCount > 0) (sumHr / hrSampleCount).toInt() else 0
        val calories = (totalKj * 1.04f).roundToInt()

        recordedSamples.add(
            TelemetrySample(
                elapsedSec = newElapsed,
                watts = watts,
                cadence = cadence,
                resistance = resistance,
                speedMph = speedMph,
                distanceMiles = distMiles,
                heartRateBpm = hr
            )
        )

        var curSeg: WorkoutSegment? = cur.currentSegment
        var nextSeg: WorkoutSegment? = cur.nextSegment
        var nextTargetW = cur.nextTargetWatts
        var segRem = cur.segmentRemainingSec
        var targetW = cur.targetWatts
        var targetCad = cur.targetCadence
        var cue = cur.activeCue
        var workoutDone = cur.workoutCompleted
        var ghostDelta: Float? = null
        val workoutClock = newElapsed + workoutElapsedOffsetSec
        val biasMul = cur.intensityBiasPct / 100f

        val workout = cur.activeWorkout
        if (workout != null) {
            if (workoutClock >= workout.totalDurationSec) {
                if (!workoutDone) {
                    workoutDone = true
                    beep(high = true)
                    voiceCoach?.speak("Workout complete! Great work. Tap finish and save.")
                }
                segRem = 0
                nextSeg = null
                nextTargetW = 0
                cue = "Workout Complete! Tap FINISH & SAVE to log your ride."
            } else {
                var segIdx = 0
                var cursor = 0
                for (i in workout.segments.indices) {
                    val s = workout.segments[i]
                    if (workoutClock < cursor + s.durationSec) {
                        segIdx = i
                        curSeg = s
                        nextSeg = workout.segments.getOrNull(i + 1)
                        val offset = (workoutClock - cursor).coerceAtLeast(0)
                        segRem = (s.durationSec - offset).coerceAtLeast(0)
                        targetW = (s.ftpRatioAt(offset) * rider.ftpWatts * biasMul).roundToInt()
                        nextTargetW = nextSeg?.let { (it.startFtpRatio * rider.ftpWatts * biasMul).roundToInt() } ?: 0
                        targetCad = s.targetCadence
                        val activeCueObj = s.cues.lastOrNull { it.offsetSec <= offset }
                        cue = activeCueObj?.message ?: s.label
                        break
                    }
                    cursor += s.durationSec
                }
                if (targetW > 0) {
                    totalTargetSeconds++
                    val tol = maxOf(10f, targetW * 0.08f)
                    if (kotlin.math.abs(watts - targetW) <= tol) {
                        inZoneSeconds++
                    }
                }
                if (segIdx != lastSegmentIndex && lastSegmentIndex != -1) {
                    beep(high = true)
                    curSeg?.let { announceSegment(it, targetW) }
                } else if (segRem == 10 && nextSeg != null) {
                    voiceCoach?.speak("10 seconds until ${nextSeg.label}, $nextTargetW watts.")
                } else if (segRem in 1..3) {
                    beep(high = false)
                }
                lastSegmentIndex = segIdx
            }
        }
        val inZonePct = if (totalTargetSeconds > 0) ((inZoneSeconds * 100f) / totalTargetSeconds).roundToInt().coerceIn(0, 100) else 0

        val ghost = ghostRide
        if (ghost != null && ghost.samples.isNotEmpty()) {
            var ghostJoules = 0.0
            for (s in ghost.samples) {
                if (s.elapsedSec <= newElapsed) ghostJoules += s.watts else break
            }
            ghostDelta = totalKj - (ghostJoules / 1000.0).toFloat()
        }

        val minTarget = cur.minTargetWatts
        val alert = if (minTarget > 0) {
            if (watts < minTarget) {
                lowWattStreakSec++
                lowWattStreakSec >= 5
            } else {
                lowWattStreakSec = 0
                false
            }
        } else {
            lowWattStreakSec = 0
            false
        }

        _session.value = cur.copy(
            elapsedSec = newElapsed,
            totalKj = totalKj,
            distanceMiles = distMiles,
            avgWatts = avgWatts,
            maxWatts = maxWatts,
            avgCadence = avgCad,
            avgResistance = avgRes,
            avgHr = avgHr,
            maxHr = maxHrRecorded,
            calories = calories,
            samples = recordedSamples.toList(),
            currentSegment = curSeg,
            nextSegment = nextSeg,
            nextTargetWatts = nextTargetW,
            segmentRemainingSec = segRem,
            workoutClockSec = workoutClock,
            inZonePct = inZonePct,
            targetWatts = targetW,
            targetCadence = targetCad,
            activeCue = cue,
            ghostDeltaKj = ghostDelta,
            ghostRiderName = ghostName,
            workoutCompleted = workoutDone,
            routeDistanceMeters = routeDist,
            currentGradePercent = curGrade,
            currentElevationMeters = curEle,
            elevationGainedMeters = elevationGainMeters,
            recommendedResistance = recRes,
            routeSpeedMph = speedMph,
            routeCompleted = routeCompleted,
            accountabilityAlert = alert
        )
    }

    private fun beep(high: Boolean) {
        runCatching {
            toneGen?.startTone(
                if (high) ToneGenerator.TONE_PROP_BEEP2 else ToneGenerator.TONE_PROP_BEEP,
                if (high) 180 else 90
            )
        }
    }

    fun currentZone(watts: Float): PowerZone = PowerZone.forWatts(watts, _activeRider.value.ftpWatts)
    fun currentHrZone(bpm: Int): HrZone = HrZone.forBpm(bpm, _activeRider.value.maxHr)
}
