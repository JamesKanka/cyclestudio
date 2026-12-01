package com.cyclestudio.app.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.media.AudioManager
import android.media.ToneGenerator
import android.view.MotionEvent
import android.view.View
import com.cyclestudio.app.camera.ArcadeMotionService
import com.cyclestudio.app.music.PaperRouteAudio
import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

data class GpRacerSpec(
    val userId: Long,
    val name: String,
    val initials: String,
    val colorHex: String,
    val photoPath: String,
    val ftpWatts: Int,
    val isPlayer: Boolean,
    val ghostSamples: List<Float>
)

enum class BeatDifficulty(val label: String, val laneMinRes: Int, val laneStepRes: Int) {
    EASY("Easy", 18, 6),      // Lanes: 18, 24, 30, 36, 42, 48+
    NORMAL("Normal", 25, 7),  // Lanes: 25, 32, 39, 46, 53, 60+
    HARD("Hard", 32, 8)       // Lanes: 32, 40, 48, 56, 64, 72+
}

enum class PaperDifficulty(val label: String, val hillMinRes: Int, val dogEscapeRpm: Int, val obstacleDensity: Float) {
    EASY("Easy", 32, 80, 0.72f),
    NORMAL("Normal", 42, 90, 1.00f),
    HARD("Hard", 50, 98, 1.30f)
}

enum class ArcadeGameType(val displayName: String, val subtitle: String, val controlsHint: String) {
    PAPER_ROUTE(
        "Paper Route",
        "Endless retro neighborhood! Lean to steer • Air-Throw or tap to toss • Big Climbs & Effort Gauge!",
        "Controls:\n• Lean Side-to-Side (Camera) or Drag = Steer\n• Air-Throw (Wave/Toss Hand) or Tap = Throw\n• Big Hills = Crank Resistance or Stall/Tip!\n• Dog Chase = Sprint Fast to Escape!"
    ),
    BEAT_RIDER(
        "Beat Rider",
        "Lanebreak-style musical level ride! Match the 6 Resistance lanes, ride neon Streams & charge Cadence Breakers!",
        "Controls:\n• 6 Lanes = Real Resistance Ranges!\n• Ride Glowing Streams & Beat Rings\n• Amber Breaker Zones = Hold Target RPM!\n• Never Game Over — Chase 5 Stars!"
    ),
    GRAND_PRIX(
        "Family Grand Prix",
        "FTP-balanced 2-Min or 5-Min Face-Off Sprint! Race all 5 family avatars head-to-head!",
        "Controls:\n• Pedal (25+ RPM) = Fair %FTP Speed\n• Resistance Knob = Green Aero Gear (+12%)\n• Push 115%+ FTP = Nitro Afterburner!\n• Saves Your Real Ghost PR for Family!"
    ),
    POWER_BREAKER(
        "Power Breaker",
        "Pedal (25+ RPM) to play • Twist Resistance knob to glide paddle • Pedal hard for Fire Ball!",
        "Controls:\n• Keep Pedaling (25+ RPM) or Auto-Pause\n• Resistance Knob = Smooth Paddle\n• Pedal Hard = Flaming Power Ball\n• Drag Screen = Optional Paddle"
    ),
    MONSTER_REEL(
        "Deep-Sea Monster Reel",
        "Steer lure into glowing bait schools to attract fish • Match green Drag Zone & pedal to reel!",
        "Controls:\n• Lure Phase: Steer Knob into Bait Schools\n• Deeper Water = Rarer Monsters!\n• Battle: Pedal (25+ RPM) + Match Green Zone\n• Big Monsters Take Minutes to Land!"
    ),
    NEON_HIGHWAY(
        "Neon Turbo Highway",
        "Pedal (25+ RPM) to race • Twist Resistance knob to steer lanes & grab orbs!",
        "Controls:\n• Keep Pedaling (25+ RPM) or Auto-Pause\n• Resistance Knob = Smooth Steer\n• High Watts = 2x Overdrive\n• Tap Screen = Optional Steer"
    ),
    HILL_DASH(
        "Turbo Hill Dash",
        "Pedal (25+ RPM) to climb synthwave hills & launch off ramps for sky stars!",
        "Controls:\n• Keep Pedaling (25+ RPM) or Auto-Pause\n• Pedal Hard = Climb & Launch\n• High RPM = Nitro Boost\n• Tap Screen = Bunny Hop"
    )
}

/**
 * 60 FPS Canvas Arcade Engine driven directly by live Peloton Cadence, Resistance, and Watts.
 * Features:
 *  1. Power Breaker (Resistance-knob analog paddle brick breaker + Flaming Power Ball + Multi-ball!)
 *  2. Neon Turbo Highway (5-lane synthwave racer)
 *  3. Turbo Hill Dash (power-driven terrain jumper)
 */
class ArcadeGameView(context: Context) : View(context) {

    var onScoreUpdate: ((score: Int, distanceM: Int, combo: Int, lives: Int, gameOver: Boolean) -> Unit)? = null
    var onGameFinished: ((gameName: String, score: Int, distanceM: Int, peakWatts: Int) -> Unit)? = null
    var onFishCaught: ((species: String, rarity: String, weightLbs: Int, points: Int) -> Boolean)? = null
    var onGrandPrixFinished: ((durationSec: Int, totalMeters: Float, avgPctFtp: Float, peakWatts: Int, samples: List<Float>, finishRank: Int) -> Unit)? = null

    private var gameType = ArcadeGameType.POWER_BREAKER
    private var running = false
    private var gameOver = false

    // Live bike inputs
    private var inputCadence = 0
    private var inputResistance = 42
    private var inputPreciseRes = 42f
    private var lastKnobRes = 42f
    private var anchorRes = Float.NaN
    private var knobHalfSpan = 6.0f // Continuous slider: 14.0 (Slow) down to 2.0 (Fast)
    private var inputWatts = 0f
    private var riderFtp = 150

    // Pedal-to-Play Auto-Pause state (with 90-second total pause limit per game!)
    private val minPedalRpm = 25
    private val maxPauseSec = 90f
    private var lowCadenceTimer = 0f
    private var totalPauseSec = 0f
    private var pausedForPedal = false
    private var endedByPauseTimeout = false

    // Shared game state
    private var score = 0
    private var distanceMeters = 0f
    private var peakWatts = 0
    private var combo = 1
    private var lives = 3
    private var level = 1
    private var lastFrameNs = 0L
    private var worldTime = 0f
    private var toneGen: ToneGenerator? = runCatching { ToneGenerator(AudioManager.STREAM_MUSIC, 45) }.getOrNull()

    // ==================== 1. POWER BREAKER STATE ====================
    private var paddleX = 0.5f // normalized 0..1 across playfield
    private var paddleVx = 0f  // critically-damped velocity for buttery 60 FPS glide
    private var useTouchPaddle = false
    private var touchPaddleX = 0.5f
    private var wideTimer = 0f
    private var fireBonusTimer = 0f
    private var fireCharge = 0f // 0..1 filled by pedaling hard
    private var screenShake = 0f

    private data class Brick(
        val col: Int,
        val row: Int,
        var hp: Int,
        val maxHp: Int,
        val colorInt: Int
    )
    private data class Ball(
        var x: Float,
        var y: Float,
        var vx: Float,
        var vy: Float,
        val trail: ArrayDeque<Pair<Float, Float>> = ArrayDeque(12)
    )
    private data class PowerUp(
        var x: Float,
        var y: Float,
        val kind: Int // 0 = MULTI, 1 = WIDE, 2 = FIRE, 3 = +LIFE
    )
    private data class Spark(
        var x: Float,
        var y: Float,
        var vx: Float,
        var vy: Float,
        var life: Float,
        val colorInt: Int
    )

    private val bricks = mutableListOf<Brick>()
    private val balls = mutableListOf<Ball>()
    private val powerUps = mutableListOf<PowerUp>()
    private val sparks = mutableListOf<Spark>()
    private val brickCols = 11
    private val brickRows = 6

    // ==================== 2. NEON HIGHWAY STATE ====================
    private var playerLane = 2f
    private var laneVx = 0f
    private var touchSteerOffset = 0f
    private var invulnTimer = 0f
    private var spawnTimer = 0f
    private data class HighwayItem(var lane: Int, var z: Float, val kind: Int)
    private val highwayItems = mutableListOf<HighwayItem>()

    // ==================== 3. HILL DASH STATE ====================
    private var hillScrollX = 0f
    private var bikeY = 0f
    private var bikeVy = 0f
    private var onGround = true
    private data class SkyStar(var worldX: Float, var worldY: Float, var collected: Boolean = false)
    private val skyStars = mutableListOf<SkyStar>()
    private var nextStarX = 600f

    // ==================== 4. DEEP-SEA MONSTER REEL STATE ====================
    private enum class FishShape {
        SNAPPER, MAHI, BARRACUDA, SWORDFISH, HAMMERHEAD, TUNA, ANGLER, SQUID, MEGALODON, KRAKEN
    }
    private data class FishSpecies(
        val name: String,
        val rarity: String,
        val colorHex: String,
        val minLb: Int,
        val maxLb: Int,
        val basePts: Int,
        val shape: FishShape,
        val agility: Float,
        val zoneSize: Float,
        val fightMeters: Float // Real reeling distance (20m quick -> 260m multi-minute epic boss!)
    )
    private data class Bubble(var x: Float, var y: Float, val r: Float, val speed: Float)
    private data class BaitPlume(
        var x: Float,      // 0..1 across ocean
        var depth: Float,  // 0.08..0.92 depth in water
        val radius: Float,
        val speed: Float,
        val colorInt: Int,
        val bonusCharge: Float
    )

    private val fishCatalog = listOf(
        FishSpecies("Reef Snapper", "COMMON", "#FB7185", 8, 24, 250, FishShape.SNAPPER, 0.55f, 0.31f, 22f),
        FishSpecies("Neon Mahi-Mahi", "COMMON", "#22C55E", 18, 44, 420, FishShape.MAHI, 0.70f, 0.29f, 30f),
        FishSpecies("Silver Barracuda", "UNCOMMON", "#CBD5E1", 32, 74, 750, FishShape.BARRACUDA, 0.88f, 0.27f, 48f),
        FishSpecies("Electric Swordfish", "RARE", "#38BDF8", 85, 185, 1600, FishShape.SWORDFISH, 1.05f, 0.24f, 88f),
        FishSpecies("Hammerhead Shark", "RARE", "#94A3B8", 150, 320, 2200, FishShape.HAMMERHEAD, 1.15f, 0.23f, 108f),
        FishSpecies("Golden Giant Tuna", "EPIC", "#FACC15", 220, 460, 4200, FishShape.TUNA, 1.24f, 0.22f, 145f),
        FishSpecies("Abyssal Anglerfish", "EPIC", "#A78BFA", 280, 560, 5200, FishShape.ANGLER, 1.18f, 0.22f, 165f),
        FishSpecies("Colossal Squid", "EPIC", "#F43F5E", 390, 740, 6800, FishShape.SQUID, 1.32f, 0.21f, 185f),
        FishSpecies("Megalodon", "MYTHIC", "#FB923C", 900, 1550, 15000, FishShape.MEGALODON, 1.46f, 0.20f, 235f),
        FishSpecies("Neon Kraken", "MYTHIC", "#E879F9", 1300, 2250, 22000, FishShape.KRAKEN, 1.56f, 0.19f, 270f)
    )

    private var fishPhase = 0 // 0=LURING (interactive bait chase!), 1=FIGHTING, 2=CAUGHT_BANNER, 3=SNAP_BANNER
    private var fishPhaseTimer = 0f
    private var lureDepth = 0.50f // 0.05 (shallow) .. 0.95 (abyssal trench), actively steered by knob!
    private var biteCharge = 0f   // 0..1 filled by pedaling & steering lure through glowing bait schools
    private var baitSpawnTimer = 0f
    private val baitPlumes = mutableListOf<BaitPlume>()
    private var lurePulsePhase = 0f
    private var activeSpecies: FishSpecies = fishCatalog[0]
    private var activeWeightLb = 16
    private var activeCatchPts = 250
    private var activeIsRecord = false
    private var fishMaxMeters = 25f
    private var fishMetersLeft = 25f
    private var fishDistance = 0.72f // normalized 0..1 visual depth of fish
    private var fishSwimX = 0.52f // horizontal swim position in ocean 0.20..0.72
    private var fishFacingRight = true
    private var sweetSpotY = 0.5f // 0=bottom (loose), 1=top (tight)
    private var sweetSpotTargetY = 0.5f
    private var sweetSpotChangeTimer = 0f
    private var dragPos = 0.5f // rider's live resistance-knob drag marker 0..1
    private var dragVel = 0f
    private var useTouchDrag = false
    private var touchDragPos = 0.5f
    private var lineHealth = 1f // 1.0 = healthy, 0.0 = SNAP!
    private var fishCaughtCount = 0
    private var fishBiggestLb = 0
    private val oceanBubbles = mutableListOf<Bubble>()
    private val oceanPaint = Paint()

    // ==================== 5. FAMILY GRAND PRIX STATE ====================
    private data class GpRacer(
        val userId: Long,
        val name: String,
        val initials: String,
        val colorInt: Int,
        val ftpWatts: Int,
        val isPlayer: Boolean,
        val hasGhost: Boolean,
        val ghostSamples: List<Float>,
        val pacerBias: Float,
        val pacerPhase: Float,
        val avatarBitmap: Bitmap?,
        var meters: Float = 0f,
        var speedMps: Float = 0f,
        var rank: Int = 1
    )

    private var gpDurationSec = 120 // 120 (2-Min Sprint) or 300 (5-Min GP)
    private var gpElapsedSec = 0f
    private var gpSampleAccumSec = 0f
    private var gpPctFtpSum = 0.0
    private var gpPctFtpCount = 0
    private var gpAeroSweetX = 0.5f
    private var gpAeroTargetX = 0.5f
    private var gpAeroTimer = 1.5f
    private var gpAeroLocked = false
    private var gpNitroActive = false
    private var gpCurrentPctFtp = 0f
    private var gpFinishRank = 1
    private var gpPlayerMeters = 0f
    private var gpAvgPctFtp = 0f
    private val gpRacers = mutableListOf<GpRacer>()
    private val gpRecordedSamples = mutableListOf<Float>()
    private val avatarCache = mutableMapOf<String, Bitmap?>()
    private val bmpPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

    // ==================== 6. BEAT RIDER (LANEBREAK-STYLE) STATE ====================
    private data class BeatSegment(
        val lane: Int,            // 0..5 (fixed resistance lanes!)
        val startTimeSec: Float,
        val endTimeSec: Float,
        val kind: Int,            // 0 = STREAM (energy ribbon), 1 = BEAT_RING, 2 = CADENCE_BREAKER (boost zone!)
        val targetMinRpm: Int = 0,
        val phaseLabel: String = "",
        var hit: Boolean = false
    )

    private var brDurationSec = 600 // 300 (5m), 600 (10m), 900 (15m), 1800 (30m)
    private var brDifficulty = BeatDifficulty.NORMAL
    private var brBpm = 122f
    private var brElapsedSec = 0f
    private var brWheelLane = 1f // 0f..5f mapped directly to real Peloton resistance!
    private var brWheelVx = 0f
    private var brOverdriveTimer = 0f
    private var brBreakerCharge = 0f // 0..1 filled by holding target RPM inside Breaker zones
    private var brActiveBreakerMinRpm = 0
    private var brCurrentPhase = "WARM-UP"
    private var brHitTicks = 0
    private var brTotalTicks = 0
    private var brBeatsHit = 0
    private var brBreakersCompleted = 0
    private var brStars = 0
    private var brStreamSparkTimer = 0f
    private var brFeedbackText = ""
    private var brFeedbackTimer = 0f
    private var brFeedbackColor = Color.parseColor("#34D399")
    private val brSegments = mutableListOf<BeatSegment>()

    // ==================== 7. PAPER ROUTE (SUNNY RETRO PAPERBOY) STATE ====================
    private data class PaperHouse(
        val index: Int,
        val worldY: Float, // distance along the street
        var isSubscriber: Boolean,
        val wallColorInt: Int,
        val roofColorInt: Int,
        var delivered: Boolean = false,
        var windowBroken: Boolean = false,
        var missedChecked: Boolean = false,
        var mailboxOpen: Boolean = false
    )
    private data class ThrownPaper(
        var x: Float,
        var y: Float,
        var vx: Float,
        var vy: Float,
        var spin: Float = 0f,
        var life: Float = 1.4f
    )
    private data class RoadHazard(
        var xFrac: Float, // 0.36..0.88 across screen
        var worldY: Float,
        val kind: Int,    // 0=GRATE, 1=TRASH_CAN, 2=LAWNMOWER, 3=CAR, 4=CONE, 5=BUNDLE (+10 papers)
        var vxFrac: Float = 0f,
        var knocked: Boolean = false
    )
    private data class HillZone(
        val startY: Float,
        val endY: Float,
        val targetRes: Int,
        val maxGradePct: Int,
        val name: String,
        var cleared: Boolean = false
    )
    private data class PaperPopup(
        var x: Float,
        var y: Float,
        val text: String,
        val colorInt: Int,
        var life: Float = 0.95f
    )

    private var prDifficulty = PaperDifficulty.NORMAL
    private var prPapers = 12
    private var prScrollY = 0f // continuous endless distance traveled up the neighborhood
    private var prGeneratedHouseY = 0f
    private var prNextHouseIndex = 0
    private var prGeneratedHillY = 0f
    private var prHillCounter = 0
    private var prGeneratedHazardY = 0f
    private var prGeneratedBundleY = 0f
    private var prDeliveredTotal = 0
    private var prStreakToBonus = 0
    private var prBikeX = 0.57f // 0.39 (sidewalk) .. 0.85 (street)
    private var prBikeTargetX = 0.57f
    private var prBikeVx = 0f
    private var prCrashInvuln = 0f
    private var prDogActive = false
    private var prDogDistance = 0f // 0 = biting tire, 1 = escaped!
    private var prDogTriggerY = 3000f
    private var prDownhillBoostTimer = 0f
    private var prFeedbackText = ""
    private var prFeedbackTimer = 0f
    private var prFeedbackColor = Color.parseColor("#16A34A")
    private var prTouchDownX = 0f
    private var prTouchDownY = 0f
    private var prTouchMoved = false
    private var prTouchUsedThrowBtn = false
    private var prTouchAnchorBikeX = 0.57f
    private val prHouses = mutableListOf<PaperHouse>()
    private val prPapersFlying = mutableListOf<ThrownPaper>()
    private val prHazards = mutableListOf<RoadHazard>()
    private val prHills = mutableListOf<HillZone>()
    private val prPopups = mutableListOf<PaperPopup>()
    private var prBikeBankDeg = 0f
    private var prSmoothGrade = 0f
    private var prSmoothElev = 0f
    private var prClimbEffort = 1.0f
    private var prBalance = 1.0f // 1.0 = steady, drains to 0.0 if stalling on steep hill -> tip over!
    private var prWobblePhase = 0f
    private var prWobbleWarnCooldown = 0f
    private var prTippedTimer = 0f
    private var prDogBarkCooldown = 0f

    // Paper Route Retro Chiptune Soundtrack + SFX + Shared Zero-Capture ArcadeMotionService (Lean + Air-Throw)
    private val prAudio = PaperRouteAudio()
    private var prMusicEnabled = true
    private var prLeanEnabled = false
    private var prAirThrowEnabled = true
    @Volatile private var prLeanValue = 0f
    @Volatile private var prLeanLocked = false
    @Volatile private var prPendingAirThrow = false
    private var prAirThrowFlashTimer = 0f

    private val prMotionListener = object : ArcadeMotionService.MotionListener {
        override fun onLeanUpdate(leanNormalized: Float, trackingLocked: Boolean) {
            prLeanValue = leanNormalized
            prLeanLocked = trackingLocked
        }

        override fun onThrowGesture() {
            if (running && !gameOver && !pausedForPedal && gameType == ArcadeGameType.PAPER_ROUTE) {
                prPendingAirThrow = true
            }
        }
    }

    // Reusable paints
    private val skyPaint = Paint()
    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = 2.5f }
    private val neonPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 5f
        strokeCap = Paint.Cap.ROUND
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 44f
        textAlign = Paint.Align.CENTER
        isFakeBoldText = true
    }
    private val subTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#CBD5E1")
        textSize = 23f
        textAlign = Paint.Align.CENTER
    }
    private val pillTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 18f
        textAlign = Paint.Align.CENTER
        isFakeBoldText = true
    }
    private val hillPath = Path()
    private val hillFillPath = Path()

    private val frameRunnable = object : Runnable {
        override fun run() {
            if (!running) return
            val now = System.nanoTime()
            val dt = if (lastFrameNs == 0L) 0.016f else ((now - lastFrameNs) / 1_000_000_000f).coerceIn(0.004f, 0.045f)
            lastFrameNs = now
            step(dt)
            invalidate()
            postOnAnimation(this)
        }
    }

    private fun loadCircularAvatar(path: String): Bitmap? {
        if (path.isBlank()) return null
        if (avatarCache.containsKey(path)) return avatarCache[path]
        val bmp = runCatching {
            val f = File(path)
            if (!f.exists()) return@runCatching null
            val raw = BitmapFactory.decodeFile(f.absolutePath) ?: return@runCatching null
            val size = 96
            val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            val c = Canvas(out)
            val p = Paint(Paint.ANTI_ALIAS_FLAG)
            c.drawCircle(size / 2f, size / 2f, size / 2f, p)
            p.xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN)
            val minDim = min(raw.width, raw.height)
            val srcL = (raw.width - minDim) / 2
            val srcT = (raw.height - minDim) / 2
            c.drawBitmap(raw, Rect(srcL, srcT, srcL + minDim, srcT + minDim), Rect(0, 0, size, size), p)
            if (raw != out) raw.recycle()
            out
        }.getOrNull()
        avatarCache[path] = bmp
        return bmp
    }

    fun configurePaperRoute(difficulty: PaperDifficulty) {
        prDifficulty = difficulty
        if (!running && gameType == ArcadeGameType.PAPER_ROUTE) {
            resetEndlessPaperRoute()
            invalidate()
        }
    }

    fun setPaperRouteMusic(enabled: Boolean) {
        prMusicEnabled = enabled
        prAudio.musicEnabled = enabled
    }

    fun setPaperLeanSteering(enabled: Boolean): Boolean {
        prLeanEnabled = enabled
        if (!enabled) {
            stopLeanTracker()
            return true
        }
        if (running && gameType == ArcadeGameType.PAPER_ROUTE) {
            return startLeanTracker()
        }
        return true
    }

    fun setPaperAirThrow(enabled: Boolean) {
        prAirThrowEnabled = enabled
        ArcadeMotionService.airThrowEnabled = enabled
    }

    fun recenterPaperLean() {
        ArcadeMotionService.recenter()
    }

    /** Called when Arcade tab is hidden or MainActivity pauses: immediately release camera & pause chiptune audio. */
    fun onHostPaused() {
        stopLeanTracker()
        prAudio.setPaused(true)
    }

    /** Called when Arcade tab becomes visible again while a Paper Route run is active. */
    fun onHostResumed() {
        if (running && !gameOver && gameType == ArcadeGameType.PAPER_ROUTE) {
            prAudio.setPaused(pausedForPedal)
            if (prLeanEnabled) startLeanTracker()
        }
    }

    private fun startLeanTracker(): Boolean {
        val ok = ArcadeMotionService.start(context, prMotionListener, enableAirThrow = prAirThrowEnabled)
        if (!ok) {
            prLeanEnabled = false
        }
        return ok
    }

    private fun stopLeanTracker() {
        ArcadeMotionService.stop(prMotionListener)
        prLeanValue = 0f
        prLeanLocked = false
        prPendingAirThrow = false
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        stopLeanTracker()
        prAudio.stop()
    }

    fun configureBeatRider(durationSec: Int, difficulty: BeatDifficulty) {
        brDurationSec = durationSec.coerceIn(300, 1800)
        brDifficulty = difficulty
        if (!running && gameType == ArcadeGameType.BEAT_RIDER) {
            buildBeatRiderChart()
            brWheelLane = resistanceToBeatLane(inputPreciseRes)
            invalidate()
        }
    }

    private fun resistanceToBeatLane(res: Float): Float {
        val minR = brDifficulty.laneMinRes.toFloat()
        val step = brDifficulty.laneStepRes.toFloat().coerceAtLeast(4f)
        // Lane 0 centers on minR, Lane 5 centers on minR + 5*step (fixed real resistance lanes!)
        return ((res - minR) / step).coerceIn(0f, 5f)
    }

    fun configureGrandPrix(durationSec: Int, specs: List<GpRacerSpec>) {
        gpDurationSec = if (durationSec >= 240) 300 else 120
        gpRacers.clear()
        val pacerBiases = listOf(0.95f, 0.90f, 0.87f, 0.92f, 0.84f)
        specs.forEachIndexed { idx, s ->
            gpRacers.add(
                GpRacer(
                    userId = s.userId,
                    name = s.name,
                    initials = s.initials,
                    colorInt = runCatching { Color.parseColor(s.colorHex) }.getOrDefault(Color.parseColor("#38BDF8")),
                    ftpWatts = s.ftpWatts.coerceAtLeast(60),
                    isPlayer = s.isPlayer,
                    hasGhost = s.ghostSamples.size >= 10,
                    ghostSamples = s.ghostSamples,
                    pacerBias = pacerBiases[idx % pacerBiases.size],
                    pacerPhase = idx * 1.37f,
                    avatarBitmap = loadCircularAvatar(s.photoPath)
                )
            )
        }
        if (!running && gameType == ArcadeGameType.GRAND_PRIX) {
            invalidate()
        }
    }

    fun previewGame(type: ArcadeGameType) {
        if (running) stopGame(saveScore = false)
        gameType = type
        if (type == ArcadeGameType.POWER_BREAKER && bricks.isEmpty()) {
            buildPowerBreakerLevel(1)
        } else if (type == ArcadeGameType.MONSTER_REEL) {
            fishPhase = 0
            biteCharge = 0f
        }
        invalidate()
    }

    fun setKnobHalfSpan(span: Float) {
        knobHalfSpan = span.coerceIn(2.0f, 14.0f)
        if (!anchorRes.isNaN()) {
            // Keep current knob comfortably within the new span without sudden teleport
            if (inputPreciseRes > anchorRes + knobHalfSpan) anchorRes = inputPreciseRes - knobHalfSpan
            if (inputPreciseRes < anchorRes - knobHalfSpan) anchorRes = inputPreciseRes + knobHalfSpan
        }
        if (!running && gameType == ArcadeGameType.POWER_BREAKER) {
            paddleX = resistanceToNormalized(inputPreciseRes)
            invalidate()
        }
    }

    fun updateBikeInput(cadence: Int, resistance: Int, preciseResistance: Float, watts: Float, ftp: Int) {
        inputCadence = cadence
        val resF = if (!preciseResistance.isNaN() && preciseResistance >= 0f) preciseResistance else resistance.toFloat()
        if (anchorRes.isNaN()) {
            anchorRes = resF
            lastKnobRes = resF
        }
        val movedKnob = abs(resF - lastKnobRes) >= 0.15f
        if (movedKnob) {
            // Even a tiny twist immediately hands control straight to the physical knob
            useTouchPaddle = false
            useTouchDrag = false
            touchSteerOffset = 0f
            lastKnobRes = resF
        }
        inputResistance = resistance
        inputPreciseRes = resF
        inputWatts = watts
        riderFtp = ftp.coerceAtLeast(60)
        if (watts.roundToInt() > peakWatts && running && !gameOver) {
            peakWatts = watts.roundToInt()
        }

        // Zero-deadzone auto-sliding edge anchor: twisting past an edge slides the anchor
        // so reversing direction immediately moves the paddle back!
        val span = knobHalfSpan
        if (resF > anchorRes + span) {
            anchorRes = resF - span
        } else if (resF < anchorRes - span) {
            anchorRes = resF + span
        }

        // Update paddle/drag/wheel live even on the ready screen so the rider feels knob sensitivity immediately!
        if (!running && movedKnob) {
            when (gameType) {
                ArcadeGameType.POWER_BREAKER -> {
                    paddleX = resistanceToNormalized(resF)
                    invalidate()
                }
                ArcadeGameType.MONSTER_REEL -> {
                    dragPos = resistanceToUnit(resF)
                    invalidate()
                }
                ArcadeGameType.BEAT_RIDER -> {
                    brWheelLane = resistanceToBeatLane(resF)
                    invalidate()
                }
                else -> Unit
            }
        }
    }

    fun startGame(type: ArcadeGameType) {
        gameType = type
        running = true
        gameOver = false
        score = 0
        distanceMeters = 0f
        peakWatts = 0
        combo = 1
        lives = 3
        level = 1
        worldTime = 0f
        lastFrameNs = 0L

        // Start paused waiting for pedaling if rider isn't spinning yet; fresh 90s pause budget every game!
        pausedForPedal = inputCadence < minPedalRpm
        lowCadenceTimer = if (pausedForPedal) 1.0f else 0f
        totalPauseSec = 0f
        endedByPauseTimeout = false

        // Power Breaker init — auto-center on current knob position!
        anchorRes = inputPreciseRes
        lastKnobRes = inputPreciseRes
        paddleX = 0.5f
        paddleVx = 0f
        useTouchPaddle = false
        wideTimer = 0f
        fireBonusTimer = 0f
        fireCharge = 0f
        screenShake = 0f
        powerUps.clear()
        sparks.clear()
        buildPowerBreakerLevel(1)
        spawnPrimaryBall()

        // Neon Highway init
        playerLane = 2f
        laneVx = 0f
        touchSteerOffset = 0f
        invulnTimer = 0f
        spawnTimer = 0.5f
        highwayItems.clear()

        // Hill Dash init
        hillScrollX = 0f
        bikeY = 0f
        bikeVy = 0f
        onGround = true
        skyStars.clear()
        nextStarX = 450f

        // Monster Reel init
        fishPhase = 0
        fishPhaseTimer = 0f
        lureDepth = 0.50f
        biteCharge = 0f
        baitSpawnTimer = 0.2f
        baitPlumes.clear()
        lurePulsePhase = 0f
        activeSpecies = fishCatalog[0]
        activeWeightLb = 16
        activeIsRecord = false
        fishMaxMeters = 25f
        fishMetersLeft = 25f
        fishDistance = 0.72f
        fishSwimX = 0.55f
        sweetSpotY = 0.5f
        sweetSpotTargetY = 0.5f
        sweetSpotChangeTimer = 0.8f
        dragPos = 0.5f
        dragVel = 0f
        useTouchDrag = false
        lineHealth = 1f
        fishCaughtCount = 0
        fishBiggestLb = 0
        oceanBubbles.clear()
        repeat(28) {
            oceanBubbles.add(Bubble(Random.nextFloat(), Random.nextFloat(), Random.nextFloat() * 5f + 2f, Random.nextFloat() * 0.08f + 0.04f))
        }
        repeat(4) { i ->
            spawnBaitPlume(startX = 0.72f + i * 0.14f)
        }

        // Family Grand Prix init
        gpElapsedSec = 0f
        gpSampleAccumSec = 0f
        gpPctFtpSum = 0.0
        gpPctFtpCount = 0
        gpAeroSweetX = 0.5f
        gpAeroTargetX = 0.5f
        gpAeroTimer = 1.6f
        gpAeroLocked = false
        gpNitroActive = false
        gpCurrentPctFtp = 0f
        gpFinishRank = 1
        gpPlayerMeters = 0f
        gpAvgPctFtp = 0f
        gpRecordedSamples.clear()
        gpRecordedSamples.add(0f)
        for (r in gpRacers) {
            r.meters = 0f
            r.speedMps = 0f
            r.rank = 1
        }

        // Beat Rider init
        brElapsedSec = 0f
        brWheelLane = resistanceToBeatLane(inputPreciseRes)
        brWheelVx = 0f
        brOverdriveTimer = 0f
        brBreakerCharge = 0f
        brActiveBreakerMinRpm = 0
        brCurrentPhase = "WARM-UP"
        brHitTicks = 0
        brTotalTicks = 0
        brBeatsHit = 0
        brBreakersCompleted = 0
        brStars = 0
        brFeedbackText = ""
        brFeedbackTimer = 0f
        if (type == ArcadeGameType.BEAT_RIDER) {
            buildBeatRiderChart()
        }

        // Paper Route Endless Init
        prFeedbackText = ""
        prFeedbackTimer = 0f
        prAudio.stop()
        stopLeanTracker()
        if (type == ArcadeGameType.PAPER_ROUTE) {
            resetEndlessPaperRoute()
            prAudio.musicEnabled = prMusicEnabled
            prAudio.sfxEnabled = true
            prAudio.tempoMultiplier = 1.0f
            prAudio.start()
            if (prLeanEnabled) startLeanTracker()
        }

        onScoreUpdate?.invoke(0, 0, 1, lives, false)
        removeCallbacks(frameRunnable)
        postOnAnimation(frameRunnable)
    }

    fun stopGame(saveScore: Boolean = true) {
        prAudio.stop()
        stopLeanTracker()
        if (!running) return
        running = false
        pausedForPedal = false
        removeCallbacks(frameRunnable)
        if (saveScore && score > 0) {
            onGameFinished?.invoke(gameType.displayName, score, distanceMeters.roundToInt(), peakWatts)
        }
        invalidate()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!running || gameOver || pausedForPedal) return super.onTouchEvent(event)
        if (gameType == ArcadeGameType.PAPER_ROUTE) {
            val w = width.toFloat().coerceAtLeast(1000f)
            val h = height.toFloat().coerceAtLeast(600f)
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    prTouchDownX = event.x
                    prTouchDownY = event.y
                    prTouchMoved = false
                    prTouchAnchorBikeX = prBikeTargetX
                    // Tap the top LEAN HUD pill anytime to 1-tap Recenter lean steering!
                    if (prLeanEnabled && event.x in 596f..796f && event.y in 12f..66f) {
                        prTouchUsedThrowBtn = true
                        recenterPaperLean()
                        prFeedbackText = "LEAN CENTER RECALIBRATED!"
                        prFeedbackColor = Color.parseColor("#38BDF8")
                        prFeedbackTimer = 1.0f
                        return true
                    }
                    // Big tactile red THROW button in bottom-right fires immediately!
                    if (event.x >= w - 210f && event.y >= h - 140f) {
                        prTouchUsedThrowBtn = true
                        throwNewspaper()
                    } else {
                        prTouchUsedThrowBtn = false
                    }
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (!prTouchUsedThrowBtn) {
                        val dx = event.x - prTouchDownX
                        if (abs(dx) > 18f) {
                            prTouchMoved = true
                            // Smooth relative steering across sidewalk & street (zero snapping!)
                            val deltaFrac = (dx / (w * 0.65f))
                            prBikeTargetX = (prTouchAnchorBikeX + deltaFrac).coerceIn(0.37f, 0.87f)
                        }
                    }
                    return true
                }
                MotionEvent.ACTION_UP -> {
                    // Quick tap anywhere on screen slings a timed newspaper straight left!
                    if (!prTouchMoved && !prTouchUsedThrowBtn) {
                        throwNewspaper()
                    }
                    return true
                }
            }
            return true
        }
        if (event.action == MotionEvent.ACTION_DOWN || event.action == MotionEvent.ACTION_MOVE) {
            val frac = (event.x / width.coerceAtLeast(1)).coerceIn(0.05f, 0.95f)
            when (gameType) {
                ArcadeGameType.PAPER_ROUTE -> return true
                ArcadeGameType.BEAT_RIDER -> {
                    // Beat Rider lanes are real physical resistance ranges — no touch lane teleporting!
                    return false
                }
                ArcadeGameType.GRAND_PRIX -> {
                    useTouchDrag = true
                    touchDragPos = frac
                }
                ArcadeGameType.POWER_BREAKER -> {
                    useTouchPaddle = true
                    touchPaddleX = frac
                }
                ArcadeGameType.MONSTER_REEL -> {
                    // Fishing is strictly Resistance Knob + Pedaling (no touch drag!)
                    return false
                }
                ArcadeGameType.NEON_HIGHWAY -> {
                    touchSteerOffset = (frac * 4f) - resistanceToLane(inputPreciseRes)
                }
                ArcadeGameType.HILL_DASH -> if (onGround) {
                    bikeVy = -460f
                    onGround = false
                }
            }
            return true
        }
        return super.onTouchEvent(event)
    }

    private fun resistanceToUnit(res: Float): Float {
        val center = if (anchorRes.isNaN()) res else anchorRes
        val span = knobHalfSpan.coerceAtLeast(2f)
        return (0.5f + ((res - center) / (span * 2f))).coerceIn(0.04f, 0.96f)
    }

    private fun resistanceToNormalized(res: Float): Float {
        val center = if (anchorRes.isNaN()) res else anchorRes
        val span = knobHalfSpan.coerceAtLeast(2f)
        val norm = 0.5f + ((res - center) / (span * 2f)) * 0.86f
        return norm.coerceIn(0.07f, 0.93f)
    }

    private fun resistanceToLane(res: Float): Float {
        val center = if (anchorRes.isNaN()) res else anchorRes
        val span = knobHalfSpan.coerceAtLeast(2f)
        return (2f + ((res - center) / span) * 2f).coerceIn(0f, 4f)
    }

    private fun buildPowerBreakerLevel(lvl: Int) {
        bricks.clear()
        val palette = intArrayOf(
            Color.parseColor("#F43F5E"),
            Color.parseColor("#FB923C"),
            Color.parseColor("#FACC15"),
            Color.parseColor("#22C55E"),
            Color.parseColor("#38BDF8"),
            Color.parseColor("#A78BFA")
        )
        val pattern = (lvl - 1) % 4
        for (r in 0 until brickRows) {
            for (c in 0 until brickCols) {
                val keep = when (pattern) {
                    0 -> true // Full Neon Wall
                    1 -> abs(c - 5) <= r + 1 // Twin Pyramid / Arch
                    2 -> (r + c) % 2 == 0 || r == 0 || r == brickRows - 1 // Fortress Checker
                    else -> abs(c - 5) + abs(r - 2) <= 5 // Diamond Core
                }
                if (keep) {
                    val armored = (lvl >= 2 && r == 0) || (lvl >= 3 && r == 2 && c % 2 == 0)
                    val hp = if (armored) 2 else 1
                    val col = if (armored) Color.parseColor("#94A3B8") else palette[r % palette.size]
                    bricks.add(Brick(c, r, hp, hp, col))
                }
            }
        }
    }

    private fun spawnPrimaryBall() {
        val w = width.toFloat().coerceAtLeast(1000f)
        val h = height.toFloat().coerceAtLeast(600f)
        val px = paddleX * w
        val py = h - 76f
        val angle = Math.toRadians((-115 + Random.nextInt(50)).toDouble())
        val spd = 480f
        balls.clear()
        balls.add(Ball(px, py - 18f, (cos(angle) * spd).toFloat(), (sin(angle) * spd).toFloat()))
    }

    private fun emitSparks(x: Float, y: Float, colorInt: Int, count: Int = 10) {
        repeat(count) {
            val ang = Random.nextDouble(0.0, Math.PI * 2.0)
            val spd = Random.nextFloat() * 240f + 70f
            sparks.add(Spark(x, y, (cos(ang) * spd).toFloat(), (sin(ang) * spd).toFloat(), 0.45f, colorInt))
        }
    }

    private fun playTone(tone: Int, ms: Int) {
        runCatching { toneGen?.startTone(tone, ms) }
    }

    private fun step(dt: Float) {
        if (gameOver) return

        // Pedal-to-Play Auto-Pause: rider must spin >= 25 RPM or game freezes cleanly!
        if (inputCadence < minPedalRpm) {
            lowCadenceTimer += dt
            if (lowCadenceTimer >= 0.85f) {
                pausedForPedal = true
            }
        } else {
            if (pausedForPedal) {
                playTone(ToneGenerator.TONE_PROP_BEEP, 45)
            }
            pausedForPedal = false
            lowCadenceTimer = 0f
        }

        if (pausedForPedal) {
            if (gameType == ArcadeGameType.PAPER_ROUTE) prAudio.setPaused(true)
            // Enforce 90-second total pause budget per game before forcing an end & save!
            totalPauseSec += dt
            if (totalPauseSec >= maxPauseSec) {
                pausedForPedal = false
                endedByPauseTimeout = true
                gameOver = true
                prAudio.stop()
                stopLeanTracker()
                playTone(ToneGenerator.TONE_PROP_NACK, 220)
                onScoreUpdate?.invoke(score, distanceMeters.roundToInt(), combo, lives, true)
                onGameFinished?.invoke(gameType.displayName, score, distanceMeters.roundToInt(), peakWatts)
                return
            }
            // Freeze ALL game elements (paddle, lure, drag, steering) completely while paused!
            return
        }
        if (gameType == ArcadeGameType.PAPER_ROUTE) prAudio.setPaused(false)

        worldTime += dt

        val overdrive = inputWatts >= riderFtp * 1.05f || inputCadence >= 92
        val speedFactor = (0.35f + (inputCadence / 85f) * 0.95f + (inputWatts / 240f) * 0.55f).coerceIn(0.25f, 2.3f)
        val metersThisFrame = if (inputCadence > 5 || inputWatts > 5f) speedFactor * 14f * dt else 0f
        distanceMeters += metersThisFrame

        when (gameType) {
            ArcadeGameType.PAPER_ROUTE -> stepPaperRoute(dt, overdrive)
            ArcadeGameType.BEAT_RIDER -> stepBeatRider(dt, overdrive)
            ArcadeGameType.GRAND_PRIX -> stepGrandPrix(dt, overdrive)
            ArcadeGameType.POWER_BREAKER -> stepPowerBreaker(dt, overdrive)
            ArcadeGameType.MONSTER_REEL -> stepMonsterReel(dt, overdrive)
            ArcadeGameType.NEON_HIGHWAY -> {
                score += (metersThisFrame * (if (overdrive) 4f else 2f)).roundToInt()
                stepNeonHighway(dt, speedFactor, overdrive)
            }
            ArcadeGameType.HILL_DASH -> {
                score += (metersThisFrame * (if (overdrive) 4f else 2f)).roundToInt()
                stepHillDash(dt, speedFactor, overdrive)
            }
        }

        onScoreUpdate?.invoke(score, distanceMeters.roundToInt(), combo, lives, gameOver)
    }

    private fun smoothDamp(current: Float, target: Float, currentVel: Float, smoothTime: Float, dt: Float): Pair<Float, Float> {
        val st = smoothTime.coerceAtLeast(0.005f)
        val omega = 2f / st
        val x = omega * dt
        val exp = 1f / (1f + x + 0.48f * x * x + 0.235f * x * x * x)
        val change = current - target
        val temp = (currentVel + omega * change) * dt
        val newVel = (currentVel - omega * temp) * exp
        val output = target + (change + temp) * exp
        return output to newVel
    }

    private fun stepPowerBreaker(dt: Float, overdrive: Boolean) {
        val w = width.toFloat().coerceAtLeast(1000f)
        val h = height.toFloat().coerceAtLeast(600f)

        // Critically-damped smooth glide locked to Resistance Knob (or touch drag) — zero stair-stepping or stutter!
        val targetX = if (useTouchPaddle) touchPaddleX else resistanceToNormalized(inputPreciseRes)
        val smoothTime = if (useTouchPaddle) 0.03f else 0.065f
        val (nx, nv) = smoothDamp(paddleX, targetX, paddleVx, smoothTime, dt)
        paddleX = nx.coerceIn(0.07f, 0.93f)
        paddleVx = nv

        if (wideTimer > 0f) wideTimer = max(0f, wideTimer - dt)
        if (fireBonusTimer > 0f) fireBonusTimer = max(0f, fireBonusTimer - dt)
        if (screenShake > 0f) screenShake = max(0f, screenShake - dt * 18f)

        // Pedaling charges the Flaming Power Ball gauge!
        if (overdrive) {
            fireCharge = min(1f, fireCharge + dt * 0.35f)
        } else if (inputCadence >= 65) {
            fireCharge = min(1f, fireCharge + dt * 0.08f)
        } else {
            fireCharge = max(0f, fireCharge - dt * 0.12f)
        }
        val isFireBall = fireCharge >= 0.85f || fireBonusTimer > 0f

        val basePaddleW = w * 0.16f + (if (inputCadence >= 70) w * 0.025f else 0f)
        val paddleW = if (wideTimer > 0f) basePaddleW * 1.45f else basePaddleW
        val paddleH = 22f
        val paddleY = h - 68f
        val paddleLeft = (paddleX * w - paddleW / 2f).coerceIn(10f, w - paddleW - 10f)
        val paddleRight = paddleLeft + paddleW

        // Ball speed scales gently with pedaling (never unfair when coasting!)
        val speedMult = (0.72f + (inputCadence / 100f) * 0.55f + (level - 1) * 0.07f).coerceIn(0.72f, 1.55f)
        val ballRadius = 13f

        // Brick layout bounds
        val marginX = 36f
        val topY = 74f
        val gap = 8f
        val brickW = (w - marginX * 2f - gap * (brickCols - 1)) / brickCols
        val brickH = 38f

        val deadBalls = mutableListOf<Ball>()
        for (ball in balls) {
            if (ball.trail.size >= 10) ball.trail.removeFirst()
            ball.trail.addLast(ball.x to ball.y)

            ball.x += ball.vx * speedMult * dt
            ball.y += ball.vy * speedMult * dt

            // Wall bounces
            if (ball.x - ballRadius < 12f) {
                ball.x = 12f + ballRadius
                ball.vx = abs(ball.vx)
            } else if (ball.x + ballRadius > w - 12f) {
                ball.x = w - 12f - ballRadius
                ball.vx = -abs(ball.vx)
            }
            if (ball.y - ballRadius < 16f) {
                ball.y = 16f + ballRadius
                ball.vy = abs(ball.vy)
            }

            // Paddle collision
            if (ball.vy > 0f &&
                ball.y + ballRadius >= paddleY &&
                ball.y - ballRadius <= paddleY + paddleH + 8f &&
                ball.x + ballRadius >= paddleLeft &&
                ball.x - ballRadius <= paddleRight
            ) {
                val hitOffset = ((ball.x - (paddleLeft + paddleW / 2f)) / (paddleW / 2f)).coerceIn(-0.92f, 0.92f)
                val speed = max(500f, kotlin.math.hypot(ball.vx.toDouble(), ball.vy.toDouble()).toFloat())
                val bounceAngle = Math.toRadians((-90.0 + hitOffset * 62.0))
                ball.vx = (cos(bounceAngle) * speed).toFloat()
                ball.vy = (sin(bounceAngle) * speed).toFloat()
                ball.y = paddleY - ballRadius - 1f
                combo = 1
                playTone(ToneGenerator.TONE_PROP_BEEP, 35)
                emitSparks(ball.x, paddleY, if (isFireBall) Color.parseColor("#FB923C") else Color.parseColor("#38BDF8"), 6)
            }

            // Brick collisions
            val bIter = bricks.iterator()
            while (bIter.hasNext()) {
                val b = bIter.next()
                val bx = marginX + b.col * (brickW + gap)
                val by = topY + b.row * (brickH + gap)
                val closestX = ball.x.coerceIn(bx, bx + brickW)
                val closestY = ball.y.coerceIn(by, by + brickH)
                val dx = ball.x - closestX
                val dy = ball.y - closestY
                if (dx * dx + dy * dy <= ballRadius * ballRadius) {
                    b.hp -= if (isFireBall) 2 else 1
                    if (!isFireBall) {
                        if (abs(dx) > abs(dy)) ball.vx = -ball.vx else ball.vy = -ball.vy
                    }
                    if (b.hp <= 0) {
                        val pts = (if (b.maxHp > 1) 180 else 100) * combo * (if (isFireBall) 2 else 1)
                        score += pts
                        combo = (combo + 1).coerceAtMost(10)
                        screenShake = if (b.maxHp > 1) 7f else 3f
                        emitSparks(bx + brickW / 2f, by + brickH / 2f, b.colorInt, 12)
                        playTone(ToneGenerator.TONE_PROP_ACK, 40)

                        // 22% chance to drop a glowing Power-Up!
                        if (Random.nextFloat() < 0.22f) {
                            val rRoll = Random.nextFloat()
                            val kind = when {
                                rRoll < 0.42f -> 0 // MULTI-BALL
                                rRoll < 0.72f -> 1 // WIDE PADDLE
                                rRoll < 0.92f -> 2 // FIRE BALL
                                else -> 3          // +LIFE
                            }
                            powerUps.add(PowerUp(bx + brickW / 2f, by + brickH / 2f, kind))
                        }
                        bIter.remove()
                    } else {
                        emitSparks(closestX, closestY, Color.WHITE, 6)
                        playTone(ToneGenerator.TONE_PROP_BEEP, 25)
                    }
                    if (!isFireBall) break
                }
            }

            if (ball.y - ballRadius > h + 20f) {
                deadBalls.add(ball)
            }
        }
        balls.removeAll(deadBalls)

        // Update falling power-ups
        val pIter = powerUps.iterator()
        while (pIter.hasNext()) {
            val p = pIter.next()
            p.y += 230f * dt
            if (p.y + 18f >= paddleY && p.y - 18f <= paddleY + paddleH && p.x >= paddleLeft - 14f && p.x <= paddleRight + 14f) {
                when (p.kind) {
                    0 -> { // MULTI-BALL
                        val ref = balls.firstOrNull()
                        if (ref != null && balls.size < 6) {
                            balls.add(Ball(ref.x, ref.y, -ref.vx * 0.9f + 120f, -abs(ref.vy)))
                            balls.add(Ball(ref.x, ref.y, ref.vx * 0.9f - 120f, -abs(ref.vy)))
                        }
                    }
                    1 -> wideTimer = 14f
                    2 -> fireBonusTimer = 9f
                    3 -> lives = (lives + 1).coerceAtMost(5)
                }
                score += 250
                playTone(ToneGenerator.TONE_PROP_BEEP2, 90)
                emitSparks(p.x, paddleY, Color.parseColor("#FACC15"), 14)
                pIter.remove()
            } else if (p.y > h + 30f) {
                pIter.remove()
            }
        }

        // Update sparks
        val sIter = sparks.iterator()
        while (sIter.hasNext()) {
            val sp = sIter.next()
            sp.x += sp.vx * dt
            sp.y += sp.vy * dt
            sp.vy += 380f * dt
            sp.life -= dt
            if (sp.life <= 0f) sIter.remove()
        }

        // Check level cleared!
        if (bricks.isEmpty()) {
            level++
            score += 1000 * level
            playTone(ToneGenerator.TONE_PROP_BEEP2, 180)
            buildPowerBreakerLevel(level)
            spawnPrimaryBall()
            return
        }

        // Check ball lost
        if (balls.isEmpty()) {
            lives--
            combo = 1
            if (lives <= 0) {
                gameOver = true
                onGameFinished?.invoke(gameType.displayName, score, distanceMeters.roundToInt(), peakWatts)
            } else {
                spawnPrimaryBall()
            }
        }
    }

    private fun stepNeonHighway(dt: Float, speedFactor: Float, overdrive: Boolean) {
        val targetLane = (resistanceToLane(inputPreciseRes) + touchSteerOffset).coerceIn(0f, 4f)
        val (nl, nv) = smoothDamp(playerLane, targetLane, laneVx, 0.07f, dt)
        playerLane = nl.coerceIn(0f, 4f)
        laneVx = nv
        if (invulnTimer > 0f) invulnTimer = max(0f, invulnTimer - dt)

        spawnTimer -= dt * speedFactor
        if (spawnTimer <= 0f) {
            spawnTimer = Random.nextFloat() * 0.45f + 0.35f
            val lane = Random.nextInt(5)
            val roll = Random.nextFloat()
            val kind = when {
                roll < 0.48f -> 0
                roll < 0.68f -> 1
                else -> 2
            }
            highwayItems.add(HighwayItem(lane, 0.02f, kind))
        }

        val iter = highwayItems.iterator()
        while (iter.hasNext()) {
            val item = iter.next()
            item.z += dt * (0.42f * speedFactor)
            if (item.z in 0.84f..0.96f && abs(item.lane - playerLane) < 0.58f) {
                when (item.kind) {
                    0 -> { score += 100 * combo * (if (overdrive) 2 else 1); combo = (combo + 1).coerceAtMost(8) }
                    1 -> { score += 250 * combo * (if (overdrive) 2 else 1); combo = (combo + 1).coerceAtMost(8) }
                    2 -> if (invulnTimer <= 0f) {
                        lives--; combo = 1; invulnTimer = 1.6f
                        if (lives <= 0) {
                            gameOver = true
                            onGameFinished?.invoke(gameType.displayName, score, distanceMeters.roundToInt(), peakWatts)
                        }
                    }
                }
                iter.remove()
            } else if (item.z > 1.08f) iter.remove()
        }
    }

    private fun hillHeightAt(wx: Float): Float =
        (sin(wx * 0.0042) * 75.0 + sin(wx * 0.0095) * 40.0 + sin(wx * 0.0018) * 55.0).toFloat()

    private fun stepHillDash(dt: Float, speedFactor: Float, overdrive: Boolean) {
        val pxPerSec = if (inputCadence > 5 || inputWatts > 5f) 240f * speedFactor else 35f
        hillScrollX += pxPerSec * dt

        val bikeWorldX = hillScrollX + 240f
        val groundY = (height * 0.68f) + hillHeightAt(bikeWorldX)
        val nextGroundY = (height * 0.68f) + hillHeightAt(bikeWorldX + 24f)
        if (onGround && (nextGroundY - groundY) > 7f && (inputWatts > riderFtp * 0.85f || inputCadence >= 88)) {
            bikeVy = -(260f + inputWatts * 0.9f).coerceAtMost(560f)
            onGround = false
        }
        if (!onGround) {
            bikeVy += 920f * dt
            bikeY += bikeVy * dt
            if (bikeY >= groundY) { bikeY = groundY; bikeVy = 0f; onGround = true }
        } else bikeY = groundY

        while (nextStarX < hillScrollX + width + 400f) {
            val baseGround = (height * 0.68f) + hillHeightAt(nextStarX)
            val lift = if (Random.nextFloat() < 0.5f) Random.nextFloat() * 140f + 50f else 36f
            skyStars.add(SkyStar(nextStarX, baseGround - lift))
            nextStarX += Random.nextFloat() * 200f + 160f
        }

        val iter = skyStars.iterator()
        while (iter.hasNext()) {
            val st = iter.next()
            if (!st.collected && abs(st.worldX - bikeWorldX) < 55f && abs(st.worldY - (bikeY - 28f)) < 60f) {
                st.collected = true
                score += 150 * combo * (if (overdrive) 2 else 1)
                combo = (combo + 1).coerceAtMost(8)
            }
            if (st.worldX < hillScrollX - 100f || st.collected) iter.remove()
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (h > 0) {
            skyPaint.shader = LinearGradient(
                0f, 0f, 0f, h.toFloat(),
                intArrayOf(Color.parseColor("#070A12"), Color.parseColor("#111728"), Color.parseColor("#080B10")),
                floatArrayOf(0f, 0.55f, 1f),
                Shader.TileMode.CLAMP
            )
            oceanPaint.shader = LinearGradient(
                0f, 0f, 0f, h.toFloat(),
                intArrayOf(
                    Color.parseColor("#0C243C"),
                    Color.parseColor("#0B3B5E"),
                    Color.parseColor("#08233F"),
                    Color.parseColor("#040C1B")
                ),
                floatArrayOf(0f, 0.17f, 0.55f, 1f),
                Shader.TileMode.CLAMP
            )
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        canvas.save()
        if (screenShake > 0.2f) {
            canvas.translate((Random.nextFloat() - 0.5f) * screenShake, (Random.nextFloat() - 0.5f) * screenShake)
        }

        if (skyPaint.shader == null) {
            skyPaint.shader = LinearGradient(
                0f, 0f, 0f, h,
                intArrayOf(Color.parseColor("#070A12"), Color.parseColor("#111728"), Color.parseColor("#080B10")),
                floatArrayOf(0f, 0.55f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, 0f, w, h, skyPaint)

        when (gameType) {
            ArcadeGameType.PAPER_ROUTE -> drawPaperRoute(canvas, w, h)
            ArcadeGameType.BEAT_RIDER -> drawBeatRider(canvas, w, h)
            ArcadeGameType.GRAND_PRIX -> drawGrandPrix(canvas, w, h)
            ArcadeGameType.POWER_BREAKER -> drawPowerBreaker(canvas, w, h)
            ArcadeGameType.MONSTER_REEL -> drawMonsterReel(canvas, w, h)
            ArcadeGameType.NEON_HIGHWAY -> drawNeonHighway(canvas, w, h)
            ArcadeGameType.HILL_DASH -> drawHillDash(canvas, w, h)
        }
        canvas.restore()

        if (!running) {
            neonPaint.color = Color.parseColor("#A8080B10")
            canvas.drawRect(0f, 0f, w, h, neonPaint)
            canvas.drawText(gameType.displayName.uppercase(), w / 2f, h * 0.45f, textPaint)
            canvas.drawText(gameType.subtitle, w / 2f, h * 0.54f, subTextPaint)
            val startPrompt = when (gameType) {
                ArcadeGameType.PAPER_ROUTE -> "Tap START ROUTE above to play!"
                ArcadeGameType.BEAT_RIDER -> "Tap START RIDE above to play!"
                ArcadeGameType.GRAND_PRIX -> "Tap START RACE above to play!"
                else -> "Tap START GAME above to play!"
            }
            canvas.drawText(startPrompt, w / 2f, h * 0.63f, subTextPaint)
        } else if (gameOver) {
            neonPaint.color = Color.parseColor("#D6080B10")
            canvas.drawRect(0f, 0f, w, h, neonPaint)
            if (gameType == ArcadeGameType.PAPER_ROUTE) {
                val title = if (endedByPauseTimeout) "PAUSE LIMIT REACHED  •  SCORE: $score" else "ROUTE COMPLETE  •  SCORE: $score"
                textPaint.color = Color.parseColor("#FACC15")
                canvas.drawText(title, w / 2f, h * 0.40f, textPaint)
                textPaint.color = Color.WHITE
                val routeMi = String.format("%.2f", prScrollY / 2600f)
                canvas.drawText(
                    "Delivered: $prDeliveredTotal   •   Route: $routeMi mi   •   Peak Output: ${peakWatts} W",
                    w / 2f,
                    h * 0.51f,
                    subTextPaint
                )
                subTextPaint.color = Color.parseColor("#34D399")
                canvas.drawText("Saved to Family High Scores & Leaderboard!", w / 2f, h * 0.61f, subTextPaint)
                subTextPaint.color = Color.parseColor("#CBD5E1")
            } else if (gameType == ArcadeGameType.BEAT_RIDER) {
                val accPct = if (brTotalTicks > 0) ((brHitTicks * 100f) / brTotalTicks).roundToInt() else 100
                val starStr = "${brStars} / 5 STARS"
                textPaint.color = Color.parseColor("#FACC15")
                canvas.drawText("LEVEL COMPLETE!  •  $starStr", w / 2f, h * 0.36f, textPaint)
                textPaint.color = Color.WHITE
                canvas.drawText(
                    "SCORE: $score   •   Accuracy: $accPct%   •   Breakers: $brBreakersCompleted",
                    w / 2f,
                    h * 0.48f,
                    subTextPaint
                )
                subTextPaint.color = Color.parseColor("#34D399")
                canvas.drawText("Peak Output: ${peakWatts} W   •   Saved to Family Scoreboard & History!", w / 2f, h * 0.58f, subTextPaint)
                subTextPaint.color = Color.parseColor("#CBD5E1")
            } else if (gameType == ArcadeGameType.GRAND_PRIX) {
                val ord = when (gpFinishRank) { 1 -> "1ST PLACE"; 2 -> "2ND PLACE"; 3 -> "3RD PLACE"; else -> "${gpFinishRank}TH PLACE" }
                textPaint.color = if (gpFinishRank == 1) Color.parseColor("#FACC15") else Color.WHITE
                canvas.drawText("CHECKERED FLAG!  •  $ord", w / 2f, h * 0.34f, textPaint)
                textPaint.color = Color.WHITE
                val durLabel = if (gpDurationSec >= 240) "5-Min GP" else "2-Min Sprint"
                canvas.drawText(
                    "$durLabel   •   ${gpPlayerMeters.roundToInt()} m   •   Avg ${gpAvgPctFtp.roundToInt()}% FTP   •   Score: $score",
                    w / 2f,
                    h * 0.44f,
                    subTextPaint
                )
                val podium = gpRacers.sortedByDescending { it.meters }.take(3)
                podium.forEachIndexed { idx, r ->
                    val medal = when (idx) { 0 -> "#1"; 1 -> "#2"; else -> "#3" }
                    subTextPaint.color = if (idx == 0) Color.parseColor("#FACC15") else Color.parseColor("#CBD5E1")
                    val tag = if (r.isPlayer) " (YOU)" else if (r.hasGhost) " (Ghost)" else " (Pacer)"
                    canvas.drawText("$medal  ${r.name}$tag  —  ${r.meters.roundToInt()} m", w / 2f, h * (0.55f + idx * 0.07f), subTextPaint)
                }
                subTextPaint.color = Color.parseColor("#34D399")
                canvas.drawText("Your Ghost Replay & Score have been saved for the family!", w / 2f, h * 0.80f, subTextPaint)
                subTextPaint.color = Color.parseColor("#CBD5E1")
            } else {
                val headline = if (endedByPauseTimeout) "PAUSE LIMIT REACHED  •  SCORE: $score" else "GAME OVER  •  SCORE: $score"
                canvas.drawText(headline, w / 2f, h * 0.44f, textPaint)
                val summary = if (gameType == ArcadeGameType.MONSTER_REEL) {
                    "Caught: $fishCaughtCount   •   Biggest: ${fishBiggestLb} lb   •   Peak: ${peakWatts} W   •   Saved!"
                } else {
                    "Level $level   •   Peak Output: ${peakWatts} W   •   Saved to Family High Scores!"
                }
                canvas.drawText(summary, w / 2f, h * 0.54f, subTextPaint)
            }
        } else if (pausedForPedal) {
            neonPaint.color = Color.parseColor("#9E080B10")
            canvas.drawRect(0f, 0f, w, h, neonPaint)
            val cardW = 560f
            val cardH = 224f
            val cardL = (w - cardW) / 2f
            val cardT = (h - cardH) / 2f
            val cardRect = RectF(cardL, cardT, cardL + cardW, cardT + cardH)
            val pauseRemSec = (maxPauseSec - totalPauseSec).coerceAtLeast(0f).roundToInt()
            val pauseUrgent = pauseRemSec <= 15
            neonPaint.color = Color.parseColor("#E6111827")
            canvas.drawRoundRect(cardRect, 22f, 22f, neonPaint)
            strokePaint.color = Color.parseColor(if (pauseUrgent) "#EF4444" else "#F59E0B")
            strokePaint.strokeWidth = 3f
            canvas.drawRoundRect(cardRect, 22f, 22f, strokePaint)

            val headline = if (score == 0 && distanceMeters < 5f) "PEDAL TO START" else "PAUSED — KEEP PEDALING"
            textPaint.textSize = 34f
            canvas.drawText(headline, w / 2f, cardT + 62f, textPaint)
            textPaint.textSize = 44f

            subTextPaint.color = Color.parseColor("#CBD5E1")
            canvas.drawText("Spin to $minPedalRpm+ RPM to resume  •  Now: $inputCadence RPM", w / 2f, cardT + 102f, subTextPaint)

            val barL = cardL + 60f
            val barR = cardL + cardW - 60f
            val barT = cardT + 124f
            val barB = cardT + 146f
            neonPaint.color = Color.parseColor("#1E293B")
            canvas.drawRoundRect(RectF(barL, barT, barR, barB), 11f, 11f, neonPaint)
            val rpmFrac = (inputCadence.toFloat() / minPedalRpm.toFloat()).coerceIn(0f, 1f)
            if (rpmFrac > 0.02f) {
                neonPaint.color = if (rpmFrac >= 0.85f) Color.parseColor("#10B981") else Color.parseColor("#F59E0B")
                canvas.drawRoundRect(RectF(barL, barT, barL + (barR - barL) * rpmFrac, barB), 11f, 11f, neonPaint)
            }

            val pMin = pauseRemSec / 60
            val pSec = pauseRemSec % 60
            subTextPaint.textSize = 19f
            subTextPaint.color = Color.parseColor(if (pauseUrgent) "#F87171" else "#94A3B8")
            canvas.drawText(String.format("Pause Limit Left: %d:%02d  (auto-ends at 0:00)", pMin, pSec), w / 2f, cardT + 190f, subTextPaint)
            subTextPaint.textSize = 23f
            subTextPaint.color = Color.parseColor("#CBD5E1")
        }
    }

    private fun drawPowerBreaker(canvas: Canvas, w: Float, h: Float) {
        if (bricks.isEmpty()) buildPowerBreakerLevel(level)

        val marginX = 36f
        val topY = 74f
        val gap = 8f
        val brickW = (w - marginX * 2f - gap * (brickCols - 1)) / brickCols
        val brickH = 38f
        val isFireBall = fireCharge >= 0.85f || fireBonusTimer > 0f

        // Subtle level & power charge HUD inside top of arena
        subTextPaint.textAlign = Paint.Align.LEFT
        subTextPaint.textSize = 20f
        subTextPaint.color = Color.parseColor("#94A3B8")
        canvas.drawText("LEVEL $level", marginX, 46f, subTextPaint)

        val chargeLabel = if (isFireBall) "FLAMING POWER BALL ACTIVE (2x)" else "POWER BALL CHARGE"
        subTextPaint.textAlign = Paint.Align.RIGHT
        subTextPaint.color = if (isFireBall) Color.parseColor("#FB923C") else Color.parseColor("#64748B")
        canvas.drawText(chargeLabel, w - marginX - 170f, 46f, subTextPaint)
        subTextPaint.textAlign = Paint.Align.CENTER
        subTextPaint.textSize = 23f
        subTextPaint.color = Color.parseColor("#CBD5E1")

        // Power charge bar
        val barRect = RectF(w - marginX - 155f, 29f, w - marginX, 48f)
        neonPaint.color = Color.parseColor("#1E293B")
        canvas.drawRoundRect(barRect, 10f, 10f, neonPaint)
        val fillFrac = if (fireBonusTimer > 0f) 1f else fireCharge
        neonPaint.color = if (isFireBall) Color.parseColor("#FB923C") else Color.parseColor("#38BDF8")
        canvas.drawRoundRect(RectF(barRect.left, barRect.top, barRect.left + barRect.width() * fillFrac, barRect.bottom), 10f, 10f, neonPaint)

        // Draw Bricks
        for (b in bricks) {
            val bx = marginX + b.col * (brickW + gap)
            val by = topY + b.row * (brickH + gap)
            val r = RectF(bx, by, bx + brickW, by + brickH)
            neonPaint.color = b.colorInt
            neonPaint.alpha = if (b.maxHp > 1 && b.hp == 1) 145 else 240
            canvas.drawRoundRect(r, 8f, 8f, neonPaint)
            // Top glossy bevel highlight
            neonPaint.color = Color.WHITE
            neonPaint.alpha = 55
            canvas.drawRoundRect(RectF(bx + 4f, by + 3f, bx + brickW - 4f, by + 11f), 4f, 4f, neonPaint)
            neonPaint.alpha = 255
            if (b.hp > 1) {
                strokePaint.color = Color.WHITE
                strokePaint.strokeWidth = 3f
                canvas.drawRoundRect(r, 8f, 8f, strokePaint)
            }
        }

        // Draw falling Power-Ups
        for (p in powerUps) {
            val (lbl, hex) = when (p.kind) {
                0 -> "x3" to "#38BDF8"
                1 -> "WIDE" to "#10B981"
                2 -> "FIRE" to "#FB923C"
                else -> "+1" to "#F43F5E"
            }
            neonPaint.color = Color.parseColor(hex)
            canvas.drawRoundRect(RectF(p.x - 32f, p.y - 16f, p.x + 32f, p.y + 16f), 16f, 16f, neonPaint)
            canvas.drawText(lbl, p.x, p.y + 6f, pillTextPaint)
        }

        // Draw Paddle (with live resistance number inside!)
        val basePaddleW = w * 0.16f + (if (inputCadence >= 70) w * 0.025f else 0f)
        val paddleW = if (wideTimer > 0f) basePaddleW * 1.45f else basePaddleW
        val paddleH = 24f
        val paddleY = h - 68f
        val paddleLeft = (paddleX * w - paddleW / 2f).coerceIn(10f, w - paddleW - 10f)
        val paddleRect = RectF(paddleLeft, paddleY, paddleLeft + paddleW, paddleY + paddleH)

        neonPaint.color = if (isFireBall) Color.parseColor("#55FB923C") else Color.parseColor("#4438BDF8")
        canvas.drawRoundRect(RectF(paddleRect.left - 6f, paddleRect.top - 5f, paddleRect.right + 6f, paddleRect.bottom + 5f), 16f, 16f, neonPaint)
        neonPaint.color = if (wideTimer > 0f) Color.parseColor("#10B981") else if (isFireBall) Color.parseColor("#FB923C") else Color.parseColor("#38BDF8")
        canvas.drawRoundRect(paddleRect, 12f, 12f, neonPaint)
        canvas.drawText("RES $inputResistance", paddleRect.centerX(), paddleRect.centerY() + 6f, pillTextPaint)

        // Draw Balls + glowing trails
        for (ball in balls) {
            ball.trail.forEachIndexed { idx, (tx, ty) ->
                val frac = (idx + 1).toFloat() / ball.trail.size.coerceAtLeast(1)
                neonPaint.color = if (isFireBall) Color.parseColor("#FB923C") else Color.parseColor("#38BDF8")
                neonPaint.alpha = (frac * 140).toInt()
                canvas.drawCircle(tx, ty, 13f * frac, neonPaint)
            }
            neonPaint.alpha = 255
            neonPaint.color = if (isFireBall) Color.parseColor("#FACC15") else Color.WHITE
            canvas.drawCircle(ball.x, ball.y, 13f, neonPaint)
            if (isFireBall) {
                strokePaint.color = Color.parseColor("#EF4444")
                strokePaint.strokeWidth = 4f
                canvas.drawCircle(ball.x, ball.y, 15f, strokePaint)
            }
        }

        // Draw Sparks
        for (sp in sparks) {
            neonPaint.color = sp.colorInt
            neonPaint.alpha = ((sp.life / 0.45f) * 255).toInt().coerceIn(0, 255)
            canvas.drawCircle(sp.x, sp.y, 4.5f, neonPaint)
        }
        neonPaint.alpha = 255
    }

    private fun drawNeonHighway(canvas: Canvas, w: Float, h: Float) {
        val horizonY = h * 0.28f
        val roadTopW = w * 0.16f
        val roadBotW = w * 0.88f
        val cx = w / 2f

        neonPaint.color = Color.parseColor("#44F43F5E")
        canvas.drawCircle(cx, horizonY - 12f, 88f, neonPaint)
        neonPaint.color = Color.parseColor("#99FB923C")
        canvas.drawCircle(cx, horizonY - 12f, 60f, neonPaint)

        val roadPath = Path().apply {
            moveTo(cx - roadTopW / 2f, horizonY)
            lineTo(cx + roadTopW / 2f, horizonY)
            lineTo(cx + roadBotW / 2f, h)
            lineTo(cx - roadBotW / 2f, h)
            close()
        }
        neonPaint.color = Color.parseColor("#11172A")
        canvas.drawPath(roadPath, neonPaint)

        gridPaint.color = Color.parseColor("#3338BDF8")
        val offset = (worldTime * 1.4f) % 1f
        for (i in 0..10) {
            val z = ((i + offset) / 10f).coerceIn(0f, 1f)
            val p = z * z
            val y = horizonY + p * (h - horizonY)
            val halfW = (roadTopW + p * (roadBotW - roadTopW)) / 2f
            canvas.drawLine(cx - halfW, y, cx + halfW, y, gridPaint)
        }

        for (lane in 0..5) {
            val frac = lane / 5f - 0.5f
            gridPaint.color = if (lane == 0 || lane == 5) Color.parseColor("#38BDF8") else Color.parseColor("#44A78BFA")
            canvas.drawLine(cx + frac * roadTopW, horizonY, cx + frac * roadBotW, h, gridPaint)
        }

        for (item in highwayItems.sortedBy { it.z }) {
            val p = item.z * item.z
            val y = horizonY + p * (h - horizonY)
            val roadWAtZ = roadTopW + p * (roadBotW - roadTopW)
            val x = cx + ((item.lane + 0.5f) / 5f - 0.5f) * roadWAtZ
            val size = (10f + p * 38f)
            when (item.kind) {
                0 -> {
                    neonPaint.color = Color.parseColor("#38BDF8")
                    canvas.drawCircle(x, y - size * 0.5f, size * 0.7f, neonPaint)
                    neonPaint.color = Color.WHITE
                    canvas.drawCircle(x, y - size * 0.5f, size * 0.32f, neonPaint)
                }
                1 -> {
                    strokePaint.color = Color.parseColor("#FACC15")
                    strokePaint.strokeWidth = 3f + p * 5f
                    canvas.drawCircle(x, y - size * 0.6f, size * 0.85f, strokePaint)
                }
                2 -> {
                    val bw = roadWAtZ / 5f * 0.78f
                    neonPaint.color = Color.parseColor("#EF4444")
                    canvas.drawRoundRect(x - bw / 2f, y - size * 0.9f, x + bw / 2f, y, 8f, 8f, neonPaint)
                }
            }
        }

        val pp = 0.91f * 0.91f
        val py = horizonY + pp * (h - horizonY)
        val pRoadW = roadTopW + pp * (roadBotW - roadTopW)
        val px = cx + ((playerLane + 0.5f) / 5f - 0.5f) * pRoadW
        val overdrive = inputWatts >= riderFtp * 1.1f
        if (invulnTimer <= 0f || ((worldTime * 14f).toInt() % 2 == 0)) {
            neonPaint.color = if (overdrive) Color.parseColor("#55FACC15") else Color.parseColor("#4438BDF8")
            canvas.drawCircle(px, py - 24f, 54f, neonPaint)
            neonPaint.color = if (overdrive) Color.parseColor("#FACC15") else Color.parseColor("#38BDF8")
            canvas.drawRoundRect(px - 22f, py - 56f, px + 22f, py + 4f, 18f, 18f, neonPaint)
            neonPaint.color = Color.WHITE
            canvas.drawRoundRect(px - 8f, py - 48f, px + 8f, py - 8f, 8f, 8f, neonPaint)
        }
    }

    private fun drawHillDash(canvas: Canvas, w: Float, h: Float) {
        hillPath.reset()
        hillFillPath.reset()
        var started = false
        var x = 0
        while (x <= w.toInt() + 16) {
            val wy = (h * 0.68f) + hillHeightAt(hillScrollX + x)
            if (!started) {
                hillPath.moveTo(x.toFloat(), wy)
                hillFillPath.moveTo(x.toFloat(), h)
                hillFillPath.lineTo(x.toFloat(), wy)
                started = true
            } else {
                hillPath.lineTo(x.toFloat(), wy)
                hillFillPath.lineTo(x.toFloat(), wy)
            }
            x += 16
        }
        hillFillPath.lineTo(w, h)
        hillFillPath.close()

        neonPaint.color = Color.parseColor("#18223A")
        canvas.drawPath(hillFillPath, neonPaint)
        strokePaint.color = Color.parseColor("#10B981")
        strokePaint.strokeWidth = 6f
        canvas.drawPath(hillPath, strokePaint)

        for (st in skyStars) {
            val sx = st.worldX - hillScrollX
            if (sx in -40f..(w + 40f)) {
                neonPaint.color = Color.parseColor("#55FACC15")
                canvas.drawCircle(sx, st.worldY, 26f, neonPaint)
                neonPaint.color = Color.parseColor("#FACC15")
                canvas.drawCircle(sx, st.worldY, 15f, neonPaint)
                neonPaint.color = Color.WHITE
                canvas.drawCircle(sx, st.worldY, 6f, neonPaint)
            }
        }

        val bx = 240f
        val by = if (bikeY == 0f) (h * 0.68f) + hillHeightAt(hillScrollX + bx) else bikeY
        if (inputCadence >= 88) {
            neonPaint.color = Color.parseColor("#F97316")
            canvas.drawCircle(bx - 42f, by - 16f, 18f + (sin(worldTime * 40.0) * 6.0).toFloat(), neonPaint)
        }
        strokePaint.color = Color.parseColor("#38BDF8")
        strokePaint.strokeWidth = 5f
        canvas.drawCircle(bx - 22f, by - 16f, 15f, strokePaint)
        canvas.drawCircle(bx + 22f, by - 16f, 15f, strokePaint)
        strokePaint.color = Color.WHITE
        canvas.drawLine(bx - 22f, by - 16f, bx, by - 36f, strokePaint)
        canvas.drawLine(bx, by - 36f, bx + 22f, by - 16f, strokePaint)
        neonPaint.color = Color.parseColor("#A78BFA")
        canvas.drawCircle(bx, by - 52f, 13f, neonPaint)
    }

    // ==================== 4. DEEP-SEA MONSTER REEL ENGINE ====================
    private fun spawnBaitPlume(startX: Float = 1.05f) {
        val depth = Random.nextFloat() * 0.84f + 0.08f
        val (col, bonus) = when {
            depth >= 0.74f -> Color.parseColor("#E879F9") to 0.25f // Abyssal bioluminescent plume
            depth >= 0.38f -> Color.parseColor("#38BDF8") to 0.22f // Twilight krill school
            else -> Color.parseColor("#34D399") to 0.20f           // Shallow reef minnow school
        }
        baitPlumes.add(
            BaitPlume(
                x = startX,
                depth = depth,
                radius = Random.nextFloat() * 8f + 16f,
                speed = Random.nextFloat() * 0.08f + 0.09f,
                colorInt = col,
                bonusCharge = bonus
            )
        )
    }

    private fun pickDeepSeaSpecies(depthFrac: Float): FishSpecies {
        // Strict depth-gated rarity odds — Rare/Epic/Mythic feel genuinely special!
        val r = Random.nextFloat()
        return when {
            depthFrac < 0.38f -> {
                // SHALLOWS (0-45m): mostly Common/Uncommon, rare glimpse of Swordfish
                when {
                    r < 0.78f -> fishCatalog[Random.nextInt(2)] // Reef Snapper / Neon Mahi-Mahi
                    r < 0.98f -> fishCatalog[2]                 // Silver Barracuda
                    else -> fishCatalog[3]                      // Electric Swordfish (2%)
                }
            }
            depthFrac < 0.74f -> {
                // TWILIGHT REEF (45-95m): Rare territory, rare Epic chance, NO Mythics
                when {
                    r < 0.48f -> fishCatalog[Random.nextInt(2)] // Common
                    r < 0.76f -> fishCatalog[2]                 // Uncommon
                    r < 0.95f -> fishCatalog[3 + Random.nextInt(2)] // Rare (19%)
                    else -> fishCatalog[5 + Random.nextInt(3)]  // Epic (5%)
                }
            }
            else -> {
                // ABYSSAL TRENCH (95-140m): Deep-sea hunting grounds with true Mythic legends!
                when {
                    r < 0.34f -> fishCatalog[Random.nextInt(2)]     // Common (34%)
                    r < 0.66f -> fishCatalog[2]                     // Uncommon (32%)
                    r < 0.88f -> fishCatalog[3 + Random.nextInt(2)] // Rare (22%)
                    r < 0.975f -> fishCatalog[5 + Random.nextInt(3)] // Epic (9.5%)
                    else -> fishCatalog[if (Random.nextFloat() < 0.45f) 9 else 8] // MYTHIC (2.5%!)
                }
            }
        }
    }

    private fun stepMonsterReel(dt: Float, overdrive: Boolean) {
        if (screenShake > 0f) screenShake = max(0f, screenShake - dt * 16f)

        // Smooth drag knob marker using standardized SmoothDamp
        val targetD = if (useTouchDrag) touchDragPos else resistanceToUnit(inputPreciseRes)
        val (nd, nv) = smoothDamp(dragPos, targetD, dragVel, if (useTouchDrag) 0.03f else 0.065f, dt)
        dragPos = nd.coerceIn(0.04f, 0.96f)
        dragVel = nv

        // Animate ocean bubbles & splash sparks
        if (oceanBubbles.isEmpty()) {
            repeat(28) {
                oceanBubbles.add(Bubble(Random.nextFloat(), Random.nextFloat(), Random.nextFloat() * 5f + 2f, Random.nextFloat() * 0.08f + 0.04f))
            }
        }
        for (b in oceanBubbles) {
            b.y -= b.speed * dt
            if (b.y < 0.16f) {
                b.y = 1.02f
                b.x = Random.nextFloat() * 0.76f
            }
        }
        val sIter = sparks.iterator()
        while (sIter.hasNext()) {
            val sp = sIter.next()
            sp.x += sp.vx * dt
            sp.y += sp.vy * dt
            sp.vy += 420f * dt
            sp.life -= dt
            if (sp.life <= 0f) sIter.remove()
        }

        when (fishPhase) {
            0 -> { // INTERACTIVE LURING: steer lure with knob into glowing bait schools while pedaling!
                lureDepth = (1f - dragPos).coerceIn(0.05f, 0.95f)
                lurePulsePhase = (lurePulsePhase + dt * (0.7f + inputCadence / 110f)) % 1f

                // Pedaling pulses your lure to gradually attract nearby fish; steering into bait schools gives big +20-25% bursts!
                val pedalAttract = (0.022f + (inputCadence / 150f) * 0.032f) * (if (overdrive) 1.30f else 1.0f)
                biteCharge = (biteCharge + pedalAttract * dt).coerceAtMost(1f)

                // Spawn & move glowing bait schools across all 3 depth bands
                baitSpawnTimer -= dt
                if (baitSpawnTimer <= 0f && baitPlumes.size < 6) {
                    spawnBaitPlume()
                    baitSpawnTimer = Random.nextFloat() * 0.9f + 0.7f
                }

                val lureXFrac = 0.42f
                val w = width.toFloat().coerceAtLeast(1000f)
                val h = height.toFloat().coerceAtLeast(600f)
                val oceanW = w * 0.77f
                val surfaceY = h * 0.17f

                val pIter = baitPlumes.iterator()
                while (pIter.hasNext()) {
                    val pl = pIter.next()
                    pl.x -= pl.speed * dt
                    val dx = (pl.x - lureXFrac) * oceanW
                    val dy = (pl.depth - lureDepth) * (h - surfaceY - 100f)
                    if (dx * dx + dy * dy <= (pl.radius + 30f) * (pl.radius + 30f)) {
                        // Lure caught a bait school -> big Bite Charge boost + sparkles!
                        biteCharge = (biteCharge + pl.bonusCharge).coerceAtMost(1f)
                        score += 25
                        playTone(ToneGenerator.TONE_PROP_ACK, 40)
                        emitSparks(lureXFrac * oceanW, surfaceY + 36f + lureDepth * (h - surfaceY - 100f), pl.colorInt, 10)
                        pIter.remove()
                    } else if (pl.x < -0.08f) {
                        pIter.remove()
                    }
                }

                // BITE! Hook a species matching the depth zone you steered your lure into!
                if (biteCharge >= 1f) {
                    activeSpecies = pickDeepSeaSpecies(lureDepth)
                    activeWeightLb = Random.nextInt(activeSpecies.minLb, activeSpecies.maxLb + 1)
                    val weightFrac = (activeWeightLb - activeSpecies.minLb).toFloat() / (activeSpecies.maxLb - activeSpecies.minLb).coerceAtLeast(1)
                    val weightMult = 0.85f + weightFrac * 0.45f
                    activeCatchPts = (activeSpecies.basePts * weightMult).roundToInt()
                    fishMaxMeters = (activeSpecies.fightMeters * (0.90f + weightFrac * 0.25f)).coerceAtLeast(18f)
                    fishMetersLeft = fishMaxMeters
                    fishDistance = (fishMetersLeft / fishMaxMeters).coerceIn(0.05f, 0.95f)
                    fishSwimX = 0.62f
                    sweetSpotY = dragPos.coerceIn(0.22f, 0.78f)
                    sweetSpotTargetY = Random.nextFloat() * 0.56f + 0.22f
                    sweetSpotChangeTimer = 1.2f
                    lineHealth = 1.0f
                    biteCharge = 0f
                    fishPhase = 1
                    screenShake = if (activeSpecies.rarity in listOf("EPIC", "MYTHIC")) 12f else 7f
                    playTone(ToneGenerator.TONE_PROP_BEEP2, 130)
                    emitSparks(lureXFrac * oceanW, surfaceY + 36f + lureDepth * (h - surfaceY - 100f), Color.parseColor(activeSpecies.colorHex), 18)
                }
            }
            1 -> { // MULTI-MINUTE MONSTER BATTLE — keep resistance knob inside green sweet-spot while pedaling!
                sweetSpotChangeTimer -= dt
                if (sweetSpotChangeTimer <= 0f) {
                    val halfZ = activeSpecies.zoneSize / 2f
                    sweetSpotTargetY = Random.nextFloat() * (0.88f - activeSpecies.zoneSize) + halfZ + 0.06f
                    sweetSpotChangeTimer = (1.8f / activeSpecies.agility) + Random.nextFloat() * 1.1f
                    fishFacingRight = !fishFacingRight
                }
                val spotSpeed = 0.30f * activeSpecies.agility
                sweetSpotY += (sweetSpotTargetY - sweetSpotY) * min(1f, dt * spotSpeed * 3.4f)
                fishSwimX = (0.46f + sin(worldTime * (1.7f + activeSpecies.agility * 0.85f)).toFloat() * 0.21f).coerceIn(0.20f, 0.72f)

                val halfZ = activeSpecies.zoneSize / 2f
                val inZone = abs(dragPos - sweetSpotY) <= halfZ
                val tooTight = dragPos > sweetSpotY + halfZ
                val cadenceEffort = (inputCadence / 80f).coerceIn(0.35f, 1.80f)
                val turboMult = if (overdrive) 1.40f else 1.0f

                // Real meters-per-second reeling:
                // Common (~25m) takes ~20-25s; Rare (~95m) takes ~1.5 min; Epic (~165m) ~2.5 min; Mythic (~250m) ~3.5-4.5 min!
                when {
                    inZone -> {
                        val reelMetersPerSec = 1.12f * cadenceEffort * turboMult
                        fishMetersLeft = max(0f, fishMetersLeft - reelMetersPerSec * dt)
                        lineHealth = min(1f, lineHealth + dt * 0.34f)
                        if (Random.nextFloat() < dt * 9f) {
                            val w = width.toFloat().coerceAtLeast(1000f)
                            val h = height.toFloat().coerceAtLeast(600f)
                            val fx = fishSwimX * w * 0.77f
                            val fy = h * (0.20f + fishDistance * 0.72f)
                            emitSparks(fx, fy, if (overdrive) Color.parseColor("#FACC15") else Color.parseColor("#34D399"), 2)
                        }
                    }
                    tooTight -> {
                        val overAmt = ((dragPos - (sweetSpotY + halfZ)) / 0.35f).coerceIn(0.25f, 1.5f)
                        fishMetersLeft = max(0f, fishMetersLeft - (0.35f * cadenceEffort) * dt)
                        lineHealth -= (0.24f + 0.20f * overAmt) * dt
                        screenShake = max(screenShake, 3.2f * overAmt)
                    }
                    else -> {
                        // Line slack: monster slowly swims away deeper (never snaps, just costs ground!)
                        val swimAwayMps = 0.45f * activeSpecies.agility
                        fishMetersLeft = min(fishMaxMeters * 1.08f, fishMetersLeft + swimAwayMps * dt)
                        lineHealth = min(1f, lineHealth + dt * 0.20f)
                    }
                }

                fishDistance = (fishMetersLeft / fishMaxMeters).coerceIn(0f, 0.96f)

                // Landed!
                if (fishMetersLeft <= 0.5f) {
                    fishCaughtCount++
                    if (activeWeightLb > fishBiggestLb) fishBiggestLb = activeWeightLb
                    val bonusPts = activeCatchPts * combo
                    score += bonusPts
                    combo = (combo + 1).coerceAtMost(8)
                    level = fishCaughtCount + 1
                    activeIsRecord = onFishCaught?.invoke(activeSpecies.name, activeSpecies.rarity, activeWeightLb, bonusPts) ?: false
                    biteCharge = 0f
                    fishPhase = 2
                    fishPhaseTimer = 2.4f
                    screenShake = 10f
                    playTone(ToneGenerator.TONE_PROP_BEEP2, 200)
                    val w = width.toFloat().coerceAtLeast(1000f)
                    val h = height.toFloat().coerceAtLeast(600f)
                    emitSparks(w * 0.35f, h * 0.20f, Color.parseColor(activeSpecies.colorHex), 24)
                    emitSparks(w * 0.35f, h * 0.20f, Color.parseColor("#FACC15"), 16)
                } else if (lineHealth <= 0f) {
                    lives--
                    combo = 1
                    playTone(ToneGenerator.TONE_PROP_NACK, 200)
                    screenShake = 12f
                    if (lives <= 0) {
                        gameOver = true
                        onGameFinished?.invoke(gameType.displayName, score, distanceMeters.roundToInt(), peakWatts)
                    } else {
                        fishPhase = 3
                        fishPhaseTimer = 1.8f
                    }
                }
            }
            2, 3 -> { // CAUGHT or SNAPPED banner -> cast fresh line back into interactive Luring phase
                biteCharge = 0f
                fishPhaseTimer -= dt
                if (fishPhaseTimer <= 0f) {
                    fishPhase = 0
                    biteCharge = 0f
                    baitPlumes.clear()
                    repeat(4) { i -> spawnBaitPlume(startX = 0.72f + i * 0.14f) }
                    lineHealth = 1f
                }
            }
        }
    }

    private fun drawMonsterReel(canvas: Canvas, w: Float, h: Float) {
        if (oceanPaint.shader == null) {
            oceanPaint.shader = LinearGradient(
                0f, 0f, 0f, h,
                intArrayOf(
                    Color.parseColor("#0C243C"),
                    Color.parseColor("#0B3B5E"),
                    Color.parseColor("#08233F"),
                    Color.parseColor("#040C1B")
                ),
                floatArrayOf(0f, 0.17f, 0.55f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, 0f, w, h, oceanPaint)

        val oceanW = w * 0.77f
        val surfaceY = h * 0.17f
        val waterH = h - surfaceY - 96f

        // Subtle sunlit underwater light shafts
        neonPaint.color = Color.parseColor("#1238BDF8")
        for (i in 0..3) {
            val sx = oceanW * (0.15f + i * 0.23f) + sin(worldTime * 0.5 + i).toFloat() * 24f
            hillPath.reset()
            hillPath.moveTo(sx, surfaceY)
            hillPath.lineTo(sx + 65f, surfaceY)
            hillPath.lineTo(sx + 165f, h)
            hillPath.lineTo(sx + 40f, h)
            hillPath.close()
            canvas.drawPath(hillPath, neonPaint)
        }

        // Depth zone guide lines (visible during Luring so players can choose Shallows vs Twilight vs Abyssal!)
        val twilightY = surfaceY + 36f + 0.38f * waterH
        val abyssY = surfaceY + 36f + 0.74f * waterH
        gridPaint.color = Color.parseColor("#247DD3FC")
        canvas.drawLine(14f, twilightY, oceanW - 14f, twilightY, gridPaint)
        gridPaint.color = Color.parseColor("#28A78BFA")
        canvas.drawLine(14f, abyssY, oceanW - 14f, abyssY, gridPaint)

        subTextPaint.textAlign = Paint.Align.LEFT
        subTextPaint.textSize = 13f
        subTextPaint.color = Color.parseColor("#6634D399")
        canvas.drawText("SHALLOWS  •  COMMON / UNCOMMON", 18f, surfaceY + 54f, subTextPaint)
        subTextPaint.color = Color.parseColor("#6638BDF8")
        canvas.drawText("TWILIGHT REEF  •  RARE / EPIC", 18f, twilightY + 20f, subTextPaint)
        subTextPaint.color = Color.parseColor("#77E879F9")
        canvas.drawText("ABYSSAL TRENCH  •  EPIC / MYTHIC LEGENDS", 18f, abyssY + 20f, subTextPaint)

        // Swaying deep-sea kelp along the seabed
        strokePaint.color = Color.parseColor("#1D4E4F")
        strokePaint.strokeWidth = 7f
        for (k in 0..7) {
            val kx = oceanW * (0.06f + k * 0.125f)
            val kh = 55f + (k % 3) * 28f
            val sway = sin(worldTime * 1.4 + k * 1.1).toFloat() * 14f
            hillPath.reset()
            hillPath.moveTo(kx, h)
            hillPath.quadTo(kx + sway, h - kh * 0.55f, kx + sway * 1.4f, h - kh)
            canvas.drawPath(hillPath, strokePaint)
        }

        // Rising ocean bubbles
        for (b in oceanBubbles) {
            strokePaint.color = Color.parseColor("#447DD3FC")
            strokePaint.strokeWidth = 2f
            canvas.drawCircle(b.x * oceanW, b.y * h, b.r, strokePaint)
        }

        // Animated ocean surface wave line
        strokePaint.color = Color.parseColor("#38BDF8")
        strokePaint.strokeWidth = 4f
        hillPath.reset()
        var wx = 0f
        while (wx <= oceanW) {
            val wy = surfaceY + sin(wx * 0.022 + worldTime * 3.0).toFloat() * 6f
            if (wx == 0f) hillPath.moveTo(wx, wy) else hillPath.lineTo(wx, wy)
            wx += 18f
        }
        canvas.drawPath(hillPath, strokePaint)

        // Fishing Boat bobbing on upper-left surface
        val boatX = oceanW * 0.19f
        val boatY = surfaceY + sin(worldTime * 2.6).toFloat() * 5f
        neonPaint.color = Color.parseColor("#E2E8F0")
        hillPath.reset()
        hillPath.moveTo(boatX - 72f, boatY - 8f)
        hillPath.lineTo(boatX + 76f, boatY - 8f)
        hillPath.lineTo(boatX + 52f, boatY + 20f)
        hillPath.lineTo(boatX - 54f, boatY + 20f)
        hillPath.close()
        canvas.drawPath(hillPath, neonPaint)
        neonPaint.color = Color.parseColor("#0EA5E9")
        canvas.drawRect(boatX - 58f, boatY + 2f, boatX + 60f, boatY + 9f, neonPaint)
        neonPaint.color = Color.parseColor("#1E293B")
        canvas.drawRoundRect(RectF(boatX - 42f, boatY - 38f, boatX + 4f, boatY - 8f), 8f, 8f, neonPaint)
        neonPaint.color = Color.parseColor("#38BDF8")
        canvas.drawRoundRect(RectF(boatX - 32f, boatY - 31f, boatX - 6f, boatY - 16f), 4f, 4f, neonPaint)

        // Flexing Fishing Rod + Taut Neon Line
        val rodBaseX = boatX + 44f
        val rodBaseY = boatY - 10f
        val halfZ = activeSpecies.zoneSize / 2f
        val inZone = fishPhase == 1 && abs(dragPos - sweetSpotY) <= halfZ
        val tooTight = fishPhase == 1 && dragPos > sweetSpotY + halfZ
        val flex = if (fishPhase == 1) (18f + dragPos * 36f) else 8f
        val rodTipX = rodBaseX + 94f
        val rodTipY = rodBaseY - 62f + flex

        strokePaint.color = Color.parseColor("#FACC15")
        strokePaint.strokeWidth = 5f
        hillPath.reset()
        hillPath.moveTo(rodBaseX, rodBaseY)
        hillPath.quadTo(rodBaseX + 55f, rodBaseY - 65f, rodTipX, rodTipY)
        canvas.drawPath(hillPath, strokePaint)

        // Target endpoint (Steerable Lure during Luring, Hooked Monster during Battle)
        val targetX: Float
        val targetY: Float
        if (fishPhase == 1) {
            targetX = fishSwimX * oceanW
            targetY = surfaceY + 36f + fishDistance * waterH
        } else {
            targetX = oceanW * 0.42f
            targetY = surfaceY + 36f + lureDepth * waterH
        }

        // Draw fishing line colored by live tension!
        strokePaint.color = when {
            tooTight -> Color.parseColor("#EF4444")
            inZone -> Color.parseColor("#10B981")
            else -> Color.parseColor("#7DD3FC")
        }
        strokePaint.strokeWidth = if (tooTight) 4.5f else 3f
        val sag = if (fishPhase == 1 && !inZone && !tooTight) 34f else 8f
        hillPath.reset()
        hillPath.moveTo(rodTipX, rodTipY)
        hillPath.quadTo((rodTipX + targetX) / 2f - sag, (rodTipY + targetY) / 2f + sag, targetX, targetY)
        canvas.drawPath(hillPath, strokePaint)

        // ==================== PHASE 0: INTERACTIVE LURING VISUALS ====================
        if (fishPhase == 0) {
            // Draw drifting glowing Bait Schools to steer into!
            for (pl in baitPlumes) {
                val px = pl.x * oceanW
                val py = surfaceY + 36f + pl.depth * waterH
                neonPaint.color = pl.colorInt
                neonPaint.alpha = 50
                canvas.drawCircle(px, py, pl.radius * 1.6f, neonPaint)
                neonPaint.alpha = 220
                // Draw 5 tiny shimmering baitfish dots inside each school!
                for (dot in 0..4) {
                    val ox = cos(worldTime * 3.0 + dot * 1.3).toFloat() * (pl.radius * 0.65f)
                    val oy = sin(worldTime * 4.0 + dot * 1.7).toFloat() * (pl.radius * 0.42f)
                    canvas.drawOval(RectF(px + ox - 5f, py + oy - 2.5f, px + ox + 5f, py + oy + 2.5f), neonPaint)
                }
                neonPaint.alpha = 255
            }

            // Expanding sonar/attract pulse ring from the lure while pedaling!
            val pulseR = 18f + lurePulsePhase * 75f
            strokePaint.color = Color.parseColor("#FACC15")
            strokePaint.strokeWidth = 3f
            strokePaint.alpha = ((1f - lurePulsePhase) * 180).toInt().coerceIn(0, 255)
            canvas.drawCircle(targetX, targetY, pulseR, strokePaint)
            strokePaint.alpha = 255

            // Glowing steerable lure
            neonPaint.color = Color.parseColor("#66FACC15")
            canvas.drawCircle(targetX, targetY, 22f, neonPaint)
            neonPaint.color = Color.parseColor("#FACC15")
            canvas.drawCircle(targetX, targetY, 10f, neonPaint)
            neonPaint.color = Color.WHITE
            canvas.drawCircle(targetX + 3f, targetY - 2f, 3.5f, neonPaint)

            // Approaching predator shadow when Bite Meter >= 70%!
            if (biteCharge >= 0.70f) {
                val approach = ((biteCharge - 0.70f) / 0.30f).coerceIn(0f, 1f)
                val shX = oceanW * (0.96f - approach * 0.48f)
                neonPaint.color = Color.parseColor("#88020617")
                canvas.drawOval(RectF(shX - 55f, targetY - 22f, shX + 55f, targetY + 22f), neonPaint)
                neonPaint.color = Color.parseColor("#FACC15")
                canvas.drawCircle(shX - 30f, targetY - 5f, 5f, neonPaint)
            }

            // Top Lure & Bite HUD
            val depthM = (10f + lureDepth * 130f).roundToInt()
            val zoneTitle = when {
                lureDepth >= 0.74f -> "ABYSSAL TRENCH"
                lureDepth >= 0.38f -> "TWILIGHT REEF"
                else -> "SHALLOWS"
            }
            subTextPaint.textAlign = Paint.Align.LEFT
            subTextPaint.textSize = 21f
            subTextPaint.color = Color.parseColor("#7DD3FC")
            canvas.drawText("LURE AT ${depthM}m ($zoneTitle)  •  Twist knob into glowing bait schools!", 24f, 40f, subTextPaint)

            // Bite Attract progress bar
            val bL = 24f
            val bT = 54f
            val bR = 390f
            val bB = 72f
            neonPaint.color = Color.parseColor("#162032")
            canvas.drawRoundRect(RectF(bL, bT, bR, bB), 9f, 9f, neonPaint)
            if (biteCharge > 0.005f) {
                neonPaint.color = if (biteCharge >= 0.70f) Color.parseColor("#FACC15") else Color.parseColor("#22D3EE")
                canvas.drawRoundRect(RectF(bL, bT, bL + (bR - bL) * biteCharge.coerceIn(0f, 1f), bB), 9f, 9f, neonPaint)
            }
            subTextPaint.textSize = 15f
            subTextPaint.color = Color.WHITE
            canvas.drawText("BITE ATTRACT: ${(biteCharge * 100f).roundToInt()}%", bR + 14f, 69f, subTextPaint)

        } else if (fishPhase == 1) {
            // ==================== PHASE 1: MONSTER BATTLE VISUALS ====================
            drawSeaCreature(canvas, targetX, targetY, activeSpecies, fishFacingRight)

            val rarityColor = when (activeSpecies.rarity) {
                "MYTHIC" -> "#E879F9"
                "EPIC" -> "#FACC15"
                "RARE" -> "#38BDF8"
                "UNCOMMON" -> "#CBD5E1"
                else -> "#6EE7B7"
            }
            subTextPaint.textAlign = Paint.Align.LEFT
            subTextPaint.textSize = 22f
            subTextPaint.color = Color.parseColor(rarityColor)
            val distM = fishMetersLeft.roundToInt().coerceAtLeast(1)
            canvas.drawText("[${activeSpecies.rarity}] ${activeSpecies.name.uppercase()}  •  $activeWeightLb lb  •  ${distM}m LEFT", 24f, 40f, subTextPaint)

            // Reel progress bar right below monster name
            val progFrac = (1f - (fishMetersLeft / fishMaxMeters.coerceAtLeast(1f))).coerceIn(0f, 1f)
            val pL = 24f
            val pT = 52f
            val pR = 360f
            val pB = 68f
            neonPaint.color = Color.parseColor("#162032")
            canvas.drawRoundRect(RectF(pL, pT, pR, pB), 8f, 8f, neonPaint)
            neonPaint.color = Color.parseColor(rarityColor)
            canvas.drawRoundRect(RectF(pL, pT, pL + (pR - pL) * progFrac.coerceAtLeast(0.02f), pB), 8f, 8f, neonPaint)

            val overdrive = inputWatts >= riderFtp * 1.05f || inputCadence >= 92
            subTextPaint.textSize = 17f
            when {
                overdrive && inZone -> {
                    subTextPaint.color = Color.parseColor("#FACC15")
                    canvas.drawText("TURBO WINCH! (${(progFrac * 100f).roundToInt()}%)", pR + 14f, 66f, subTextPaint)
                }
                tooTight -> {
                    subTextPaint.color = Color.parseColor("#F87171")
                    canvas.drawText("TOO TIGHT! EASE KNOB DOWN", pR + 14f, 66f, subTextPaint)
                }
                !inZone -> {
                    subTextPaint.color = Color.parseColor("#93C5FD")
                    canvas.drawText("SLACK! TURN KNOB UP TO GREEN", pR + 14f, 66f, subTextPaint)
                }
                else -> {
                    subTextPaint.color = Color.parseColor("#34D399")
                    canvas.drawText("LOCKED IN! (${(progFrac * 100f).roundToInt()}%)", pR + 14f, 66f, subTextPaint)
                }
            }
        }

        // Draw Water Splash Sparks
        for (sp in sparks) {
            neonPaint.color = sp.colorInt
            neonPaint.alpha = ((sp.life / 0.45f) * 255).toInt().coerceIn(0, 255)
            canvas.drawCircle(sp.x, sp.y, 5f, neonPaint)
        }
        neonPaint.alpha = 255

        // ==================== RIGHT 23%: KNOB DEPTH / DRAG TENSION & LINE PANEL ====================
        val panelL = oceanW + 10f
        val panelR = w - 16f
        val panelRect = RectF(panelL, 16f, panelR, h - 16f)
        neonPaint.color = Color.parseColor("#D80A1220")
        canvas.drawRoundRect(panelRect, 18f, 18f, neonPaint)
        strokePaint.color = Color.parseColor("#1E3A5F")
        strokePaint.strokeWidth = 2.5f
        canvas.drawRoundRect(panelRect, 18f, 18f, strokePaint)

        pillTextPaint.textSize = 15f
        pillTextPaint.color = Color.parseColor("#94A3B8")
        canvas.drawText(if (fishPhase == 0) "LURE DEPTH" else "KNOB DRAG", (panelL + panelR) / 2f, 44f, pillTextPaint)

        val tubeTop = 76f
        val tubeBot = h - 72f
        val tubeH = (tubeBot - tubeTop).coerceAtLeast(120f)
        val tubeW = 62f
        val tubeL = panelL + 26f
        val tubeR = tubeL + tubeW

        neonPaint.color = Color.parseColor("#162032")
        canvas.drawRoundRect(RectF(tubeL, tubeTop, tubeR, tubeBot), 14f, 14f, neonPaint)

        if (fishPhase == 0) {
            // Show the 3 depth zones right inside the knob tube while luring!
            neonPaint.color = Color.parseColor("#3310B981")
            canvas.drawRoundRect(RectF(tubeL + 3f, tubeTop, tubeR - 3f, tubeTop + tubeH * 0.38f), 10f, 10f, neonPaint)
            neonPaint.color = Color.parseColor("#3338BDF8")
            canvas.drawRect(tubeL + 3f, tubeTop + tubeH * 0.38f, tubeR - 3f, tubeTop + tubeH * 0.74f, neonPaint)
            neonPaint.color = Color.parseColor("#44A855F7")
            canvas.drawRoundRect(RectF(tubeL + 3f, tubeTop + tubeH * 0.74f, tubeR - 3f, tubeBot), 10f, 10f, neonPaint)
        } else {
            neonPaint.color = Color.parseColor("#33EF4444")
            canvas.drawRoundRect(RectF(tubeL, tubeTop, tubeR, tubeTop + tubeH * 0.16f), 14f, 14f, neonPaint)

            val zCenterY = tubeBot - sweetSpotY * tubeH
            val zHalfPx = (activeSpecies.zoneSize * tubeH) / 2f
            val zoneRect = RectF(tubeL + 3f, (zCenterY - zHalfPx).coerceAtLeast(tubeTop), tubeR - 3f, (zCenterY + zHalfPx).coerceAtMost(tubeBot))
            neonPaint.color = if (inZone) Color.parseColor("#9910B981") else Color.parseColor("#5522C55E")
            canvas.drawRoundRect(zoneRect, 10f, 10f, neonPaint)
            strokePaint.color = Color.parseColor("#34D399")
            strokePaint.strokeWidth = 3f
            canvas.drawRoundRect(zoneRect, 10f, 10f, strokePaint)
        }

        // Rider's Live Resistance-Knob Marker
        val markerY = tubeBot - dragPos * tubeH
        val markerColor = when {
            fishPhase == 0 -> "#FACC15"
            tooTight -> "#EF4444"
            inZone -> "#34D399"
            else -> "#38BDF8"
        }
        neonPaint.color = Color.parseColor(markerColor)
        canvas.drawRoundRect(RectF(tubeL - 10f, markerY - 12f, tubeR + 10f, markerY + 12f), 12f, 12f, neonPaint)
        pillTextPaint.textSize = 14f
        pillTextPaint.color = Color.parseColor("#080B12")
        canvas.drawText("R$inputResistance", (tubeL + tubeR) / 2f, markerY + 5f, pillTextPaint)

        // Tube labels
        pillTextPaint.textSize = 12f
        pillTextPaint.color = if (fishPhase == 0) Color.parseColor("#34D399") else Color.parseColor("#F87171")
        canvas.drawText(if (fishPhase == 0) "SHALLOW" else "TIGHT", (tubeL + tubeR) / 2f, tubeTop - 10f, pillTextPaint)
        pillTextPaint.color = if (fishPhase == 0) Color.parseColor("#E879F9") else Color.parseColor("#7DD3FC")
        canvas.drawText(if (fishPhase == 0) "ABYSS" else "LOOSE", (tubeL + tubeR) / 2f, tubeBot + 22f, pillTextPaint)

        // Line Integrity Bar (sleek proportions)
        val hpL = tubeR + 30f
        val hpR = (hpL + 38f).coerceAtMost(panelR - 18f)
        neonPaint.color = Color.parseColor("#162032")
        canvas.drawRoundRect(RectF(hpL, tubeTop, hpR, tubeBot), 10f, 10f, neonPaint)
        val hpFillTop = tubeBot - lineHealth.coerceIn(0f, 1f) * tubeH
        neonPaint.color = when {
            lineHealth < 0.35f -> Color.parseColor("#EF4444")
            lineHealth < 0.65f -> Color.parseColor("#F59E0B")
            else -> Color.parseColor("#10B981")
        }
        canvas.drawRoundRect(RectF(hpL + 2f, hpFillTop, hpR - 2f, tubeBot - 2f), 8f, 8f, neonPaint)
        pillTextPaint.textSize = 12f
        pillTextPaint.color = Color.parseColor("#CBD5E1")
        canvas.drawText("LINE", (hpL + hpR) / 2f, tubeTop - 10f, pillTextPaint)
        canvas.drawText("${(lineHealth * 100f).roundToInt()}%", (hpL + hpR) / 2f, tubeBot + 22f, pillTextPaint)

        // Bottom catch counter
        pillTextPaint.textSize = 14f
        pillTextPaint.color = Color.parseColor("#FACC15")
        canvas.drawText("CAUGHT: $fishCaughtCount", (panelL + panelR) / 2f, h - 26f, pillTextPaint)

        // Celebration / Line Snapped Overlay Card
        if (fishPhase == 2) {
            val cW = 560f
            val cH = 200f
            val cL = (oceanW - cW) / 2f
            val cT = (h - cH) / 2f
            neonPaint.color = Color.parseColor("#EE0F172A")
            canvas.drawRoundRect(RectF(cL, cT, cL + cW, cT + cH), 22f, 22f, neonPaint)
            strokePaint.color = Color.parseColor(activeSpecies.colorHex)
            strokePaint.strokeWidth = 4f
            canvas.drawRoundRect(RectF(cL, cT, cL + cW, cT + cH), 22f, 22f, strokePaint)

            textPaint.textSize = 31f
            textPaint.color = Color.parseColor(activeSpecies.colorHex)
            canvas.drawText("LANDED ${activeSpecies.name.uppercase()}!", oceanW / 2f, cT + 64f, textPaint)
            textPaint.textSize = 44f
            textPaint.color = Color.WHITE

            subTextPaint.textAlign = Paint.Align.CENTER
            subTextPaint.textSize = 24f
            subTextPaint.color = Color.WHITE
            canvas.drawText("$activeWeightLb lbs   •   +$activeCatchPts PTS", oceanW / 2f, cT + 110f, subTextPaint)

            if (activeIsRecord) {
                subTextPaint.textSize = 20f
                subTextPaint.color = Color.parseColor("#FACC15")
                canvas.drawText("NEW FAMILY RECORD WEIGHT!", oceanW / 2f, cT + 156f, subTextPaint)
            } else {
                subTextPaint.textSize = 18f
                subTextPaint.color = Color.parseColor("#94A3B8")
                canvas.drawText("Saved to Family Trophy Case • Casting next line...", oceanW / 2f, cT + 156f, subTextPaint)
            }
        } else if (fishPhase == 3) {
            val cW = 460f
            val cH = 140f
            val cL = (oceanW - cW) / 2f
            val cT = (h - cH) / 2f
            neonPaint.color = Color.parseColor("#EB1F0B10")
            canvas.drawRoundRect(RectF(cL, cT, cL + cW, cT + cH), 20f, 20f, neonPaint)
            strokePaint.color = Color.parseColor("#EF4444")
            strokePaint.strokeWidth = 3.5f
            canvas.drawRoundRect(RectF(cL, cT, cL + cW, cT + cH), 20f, 20f, strokePaint)
            textPaint.textSize = 32f
            textPaint.color = Color.parseColor("#FCA5A5")
            canvas.drawText("LINE SNAPPED!", oceanW / 2f, cT + 62f, textPaint)
            textPaint.textSize = 44f
            textPaint.color = Color.WHITE
            subTextPaint.textAlign = Paint.Align.CENTER
            subTextPaint.textSize = 20f
            subTextPaint.color = Color.parseColor("#CBD5E1")
            canvas.drawText("${activeSpecies.name} escaped • Lines left: $lives", oceanW / 2f, cT + 104f, subTextPaint)
        }

        subTextPaint.textAlign = Paint.Align.CENTER
        subTextPaint.textSize = 23f
        subTextPaint.color = Color.parseColor("#CBD5E1")
        pillTextPaint.color = Color.WHITE
        pillTextPaint.textSize = 18f
    }

    // ==================== 10 UNIQUE PROCEDURAL SEA CREATURES ====================
    private fun drawSeaCreature(canvas: Canvas, cx: Float, cy: Float, sp: FishSpecies, facingRight: Boolean) {
        val scale = when (sp.shape) {
            FishShape.KRAKEN -> 1.62f
            FishShape.MEGALODON -> 1.56f
            FishShape.SQUID -> 1.32f
            FishShape.TUNA, FishShape.ANGLER -> 1.22f
            FishShape.HAMMERHEAD, FishShape.SWORDFISH -> 1.15f
            FishShape.BARRACUDA -> 1.05f
            FishShape.MAHI -> 0.98f
            FishShape.SNAPPER -> 0.88f
        }
        val wag = sin(worldTime * 11.0).toFloat() * 11f
        val bodyCol = Color.parseColor(sp.colorHex)

        canvas.save()
        canvas.translate(cx, cy)
        if (!facingRight) canvas.scale(-1f, 1f)
        canvas.scale(scale, scale)

        // Subtle bioluminescent depth aura
        neonPaint.color = bodyCol
        neonPaint.alpha = if (sp.rarity == "MYTHIC") 72 else 44
        canvas.drawCircle(0f, 0f, 68f, neonPaint)
        neonPaint.alpha = 255

        when (sp.shape) {
            FishShape.SNAPPER -> {
                // Tall coral-red diamond reef fish with dark ruby vertical stripes & spiky dorsal crest
                neonPaint.color = Color.parseColor("#BE123C")
                // Spiky dorsal fin
                hillPath.reset()
                hillPath.moveTo(-24f, -20f)
                hillPath.lineTo(-14f, -40f)
                hillPath.lineTo(-4f, -28f)
                hillPath.lineTo(6f, -42f)
                hillPath.lineTo(16f, -26f)
                hillPath.lineTo(24f, -18f)
                hillPath.close()
                canvas.drawPath(hillPath, neonPaint)
                // Fan tail
                hillPath.reset()
                hillPath.moveTo(-34f, 0f)
                hillPath.lineTo(-60f, -24f + wag)
                hillPath.lineTo(-54f, 0f)
                hillPath.lineTo(-60f, 24f + wag)
                hillPath.close()
                canvas.drawPath(hillPath, neonPaint)
                // Tall plump diamond body
                neonPaint.color = Color.parseColor("#FB7185")
                hillPath.reset()
                hillPath.moveTo(-38f, 0f)
                hillPath.quadTo(-4f, -38f, 44f, 0f)
                hillPath.quadTo(-4f, 38f, -38f, 0f)
                hillPath.close()
                canvas.drawPath(hillPath, neonPaint)
                // Vertical dark ruby tiger stripes
                strokePaint.color = Color.parseColor("#9F1239")
                strokePaint.strokeWidth = 5f
                canvas.drawLine(-14f, -24f, -14f, 24f, strokePaint)
                canvas.drawLine(0f, -28f, 0f, 28f, strokePaint)
                canvas.drawLine(14f, -22f, 14f, 22f, strokePaint)
                // Golden eye
                neonPaint.color = Color.parseColor("#FDE047")
                canvas.drawCircle(24f, -6f, 6.5f, neonPaint)
                neonPaint.color = Color.BLACK
                canvas.drawCircle(26f, -6f, 3f, neonPaint)
            }

            FishShape.MAHI -> {
                // Iconic blunt square forehead + full-length turquoise dorsal mane + bright gold belly + deeply forked scissor tail
                neonPaint.color = Color.parseColor("#06B6D4")
                // Full-back neon turquoise dorsal mane!
                hillPath.reset()
                hillPath.moveTo(40f, -28f)
                hillPath.lineTo(24f, -46f)
                hillPath.lineTo(-34f, -34f)
                hillPath.lineTo(-42f, -12f)
                hillPath.close()
                canvas.drawPath(hillPath, neonPaint)
                // Deeply forked scissor tail
                neonPaint.color = Color.parseColor("#FACC15")
                hillPath.reset()
                hillPath.moveTo(-42f, 0f)
                hillPath.lineTo(-74f, -30f + wag)
                hillPath.lineTo(-56f, 0f)
                hillPath.lineTo(-74f, 30f + wag)
                hillPath.close()
                canvas.drawPath(hillPath, neonPaint)
                // Blunt forehead tapered body
                neonPaint.color = Color.parseColor("#22C55E")
                hillPath.reset()
                hillPath.moveTo(48f, -26f)
                hillPath.quadTo(56f, 0f, 44f, 22f)
                hillPath.lineTo(-46f, 8f)
                hillPath.lineTo(-46f, -10f)
                hillPath.close()
                canvas.drawPath(hillPath, neonPaint)
                // Golden lower belly glow
                neonPaint.color = Color.parseColor("#FACC15")
                hillPath.reset()
                hillPath.moveTo(40f, 2f)
                hillPath.lineTo(38f, 19f)
                hillPath.lineTo(-38f, 8f)
                hillPath.close()
                canvas.drawPath(hillPath, neonPaint)
                // Electric blue spots + eye
                neonPaint.color = Color.parseColor("#38BDF8")
                for (i in 0..4) canvas.drawCircle(-20f + i * 13f, -8f + (i % 2) * 5f, 3f, neonPaint)
                neonPaint.color = Color.WHITE
                canvas.drawCircle(36f, -12f, 6f, neonPaint)
                neonPaint.color = Color.BLACK
                canvas.drawCircle(38f, -12f, 3f, neonPaint)
            }

            FishShape.BARRACUDA -> {
                // Long razor-thin silver pike torpedo + projecting needle-tooth jaw + chevron bars
                neonPaint.color = Color.parseColor("#94A3B8")
                // Forked tail
                hillPath.reset()
                hillPath.moveTo(-58f, 0f)
                hillPath.lineTo(-84f, -22f + wag)
                hillPath.lineTo(-70f, 0f)
                hillPath.lineTo(-84f, 22f + wag)
                hillPath.close()
                canvas.drawPath(hillPath, neonPaint)
                // Double rear dorsal fins
                hillPath.reset()
                hillPath.moveTo(-42f, -10f); hillPath.lineTo(-32f, -26f); hillPath.lineTo(-22f, -10f); hillPath.close()
                canvas.drawPath(hillPath, neonPaint)
                hillPath.reset()
                hillPath.moveTo(-12f, -11f); hillPath.lineTo(-2f, -24f); hillPath.lineTo(8f, -11f); hillPath.close()
                canvas.drawPath(hillPath, neonPaint)
                // Razor-thin metallic body
                neonPaint.color = Color.parseColor("#E2E8F0")
                canvas.drawOval(RectF(-64f, -13f, 64f, 13f), neonPaint)
                // Dark steel back + chevron bars
                strokePaint.color = Color.parseColor("#475569")
                strokePaint.strokeWidth = 3f
                for (i in 0..5) {
                    val bx = -40f + i * 14f
                    canvas.drawLine(bx, -11f, bx + 5f, 0f, strokePaint)
                }
                // Projecting underbite jaw + white needle teeth
                strokePaint.color = Color.WHITE
                strokePaint.strokeWidth = 2.5f
                canvas.drawLine(36f, 6f, 68f, 4f, strokePaint)
                for (t in 0..3) {
                    val tx = 42f + t * 6f
                    canvas.drawLine(tx, 1f, tx + 1f, 6f, strokePaint)
                }
                neonPaint.color = Color.parseColor("#FACC15")
                canvas.drawCircle(44f, -4f, 4.5f, neonPaint)
                neonPaint.color = Color.BLACK
                canvas.drawCircle(45f, -4f, 2f, neonPaint)
            }

            FishShape.SWORDFISH -> {
                // Tall cobalt sailfin + crackling electric sword bill + crescent sickle tail!
                // Electric crackling sword bill
                strokePaint.color = Color.parseColor("#E0F2FE")
                strokePaint.strokeWidth = 5.5f
                canvas.drawLine(40f, -2f, 102f, -5f, strokePaint)
                strokePaint.color = Color.parseColor("#38BDF8")
                strokePaint.strokeWidth = 2.5f
                val sparkY = sin(worldTime * 28.0).toFloat() * 7f
                canvas.drawLine(56f, -3f, 74f, -12f + sparkY, strokePaint)
                canvas.drawLine(74f, -12f + sparkY, 92f, -4f, strokePaint)
                // Sweeping arched sailfin
                neonPaint.color = Color.parseColor("#1D4ED8")
                hillPath.reset()
                hillPath.moveTo(-32f, -14f)
                hillPath.quadTo(-6f, -64f, 26f, -14f)
                hillPath.close()
                canvas.drawPath(hillPath, neonPaint)
                // Crescent sickle tail
                neonPaint.color = Color.parseColor("#38BDF8")
                hillPath.reset()
                hillPath.moveTo(-46f, 0f)
                hillPath.quadTo(-62f, -28f, -76f, -36f + wag)
                hillPath.quadTo(-62f, 0f, -76f, 36f + wag)
                hillPath.quadTo(-62f, 28f, -46f, 0f)
                hillPath.close()
                canvas.drawPath(hillPath, neonPaint)
                // Sleek electric-blue body + silver belly
                canvas.drawOval(RectF(-50f, -18f, 46f, 18f), neonPaint)
                neonPaint.color = Color.parseColor("#BAE6FD")
                canvas.drawOval(RectF(-34f, 0f, 34f, 14f), neonPaint)
                neonPaint.color = Color.WHITE
                canvas.drawCircle(28f, -6f, 5.5f, neonPaint)
                neonPaint.color = Color.parseColor("#0EA5E9")
                canvas.drawCircle(29f, -6f, 2.5f, neonPaint)
            }

            FishShape.HAMMERHEAD -> {
                // Iconic wide T-shaped hammer cephalofoil head with stalked eyes + tall shark dorsal + gill slits!
                neonPaint.color = Color.parseColor("#64748B")
                // Asymmetrical shark tail (longer top lobe!)
                hillPath.reset()
                hillPath.moveTo(-48f, 0f)
                hillPath.lineTo(-82f, -34f + wag)
                hillPath.lineTo(-64f, 2f)
                hillPath.lineTo(-74f, 22f + wag)
                hillPath.close()
                canvas.drawPath(hillPath, neonPaint)
                // Tall swept shark dorsal + pectoral fins
                hillPath.reset()
                hillPath.moveTo(-14f, -18f); hillPath.lineTo(4f, -54f); hillPath.lineTo(20f, -16f); hillPath.close()
                canvas.drawPath(hillPath, neonPaint)
                hillPath.reset()
                hillPath.moveTo(4f, 14f); hillPath.lineTo(-10f, 38f); hillPath.lineTo(18f, 14f); hillPath.close()
                canvas.drawPath(hillPath, neonPaint)
                // Sleek gray shark torso
                neonPaint.color = Color.parseColor("#94A3B8")
                canvas.drawOval(RectF(-54f, -20f, 44f, 20f), neonPaint)
                // ICONIC HAMMERHEAD T-BAR (angled 3/4 so both tips & eyes pop!)
                neonPaint.color = Color.parseColor("#CBD5E1")
                canvas.drawRoundRect(RectF(36f, -34f, 56f, 34f), 9f, 9f, neonPaint)
                // Eyes on BOTH hammer tips!
                neonPaint.color = Color.parseColor("#FACC15")
                canvas.drawCircle(48f, -28f, 5f, neonPaint)
                canvas.drawCircle(48f, 28f, 5f, neonPaint)
                neonPaint.color = Color.BLACK
                canvas.drawCircle(49f, -28f, 2.2f, neonPaint)
                canvas.drawCircle(49f, 28f, 2.2f, neonPaint)
                // 3 dark gill slits
                strokePaint.color = Color.parseColor("#334155")
                strokePaint.strokeWidth = 3f
                for (g in 0..2) canvas.drawLine(10f + g * 6f, -7f, 10f + g * 6f, 9f, strokePaint)
            }

            FishShape.TUNA -> {
                // Massive stout metallic-gold bullet torpedo + cobalt back + yellow tail finlets!
                // Sweeping metallic sickle tail
                neonPaint.color = Color.parseColor("#EAB308")
                hillPath.reset()
                hillPath.moveTo(-48f, 0f)
                hillPath.lineTo(-76f, -34f + wag)
                hillPath.lineTo(-60f, 0f)
                hillPath.lineTo(-76f, 34f + wag)
                hillPath.close()
                canvas.drawPath(hillPath, neonPaint)
                // Yellow finlets along top & bottom tail keel!
                neonPaint.color = Color.parseColor("#FDE047")
                for (f in 0..3) {
                    val fx = -46f + f * 9f
                    canvas.drawCircle(fx, -18f - f * 1.5f, 3.5f, neonPaint)
                    canvas.drawCircle(fx, 18f + f * 1.5f, 3.5f, neonPaint)
                }
                // Tall yellow sickle dorsal & anal fins
                hillPath.reset()
                hillPath.moveTo(-8f, -24f); hillPath.lineTo(-20f, -50f); hillPath.lineTo(12f, -24f); hillPath.close()
                canvas.drawPath(hillPath, neonPaint)
                hillPath.reset()
                hillPath.moveTo(-8f, 24f); hillPath.lineTo(-20f, 48f); hillPath.lineTo(12f, 24f); hillPath.close()
                canvas.drawPath(hillPath, neonPaint)
                // Stout golden bullet body
                neonPaint.color = Color.parseColor("#FACC15")
                canvas.drawOval(RectF(-52f, -30f, 54f, 30f), neonPaint)
                // Deep cobalt-blue upper back
                neonPaint.color = Color.parseColor("#1E3A8A")
                canvas.drawOval(RectF(-44f, -28f, 44f, -2f), neonPaint)
                // Shimmering gold lateral stripe
                strokePaint.color = Color.parseColor("#FEF08A")
                strokePaint.strokeWidth = 4f
                canvas.drawLine(-36f, 0f, 36f, 0f, strokePaint)
                neonPaint.color = Color.WHITE
                canvas.drawCircle(34f, -8f, 6.5f, neonPaint)
                neonPaint.color = Color.BLACK
                canvas.drawCircle(36f, -8f, 3f, neonPaint)
            }

            FishShape.ANGLER -> {
                // Bulbous abyssal monster + glowing bioluminescent lantern + HUGE fang-packed jaw!
                // Glowing stalk & dangling lantern bulb
                val bulbY = -20f + sin(worldTime * 6.0).toFloat() * 7f
                strokePaint.color = Color.parseColor("#E2E8F0")
                strokePaint.strokeWidth = 3.5f
                hillPath.reset()
                hillPath.moveTo(10f, -28f)
                hillPath.quadTo(48f, -64f, 64f, bulbY)
                canvas.drawPath(hillPath, strokePaint)
                neonPaint.color = Color.parseColor("#66FEF08A")
                canvas.drawCircle(64f, bulbY, 22f, neonPaint)
                neonPaint.color = Color.parseColor("#FEF08A")
                canvas.drawCircle(64f, bulbY, 9f, neonPaint)
                // Ragged tail
                neonPaint.color = Color.parseColor("#6D28D9")
                hillPath.reset()
                hillPath.moveTo(-36f, 0f)
                hillPath.lineTo(-64f, -24f + wag)
                hillPath.lineTo(-56f, 0f)
                hillPath.lineTo(-64f, 24f + wag)
                hillPath.close()
                canvas.drawPath(hillPath, neonPaint)
                // Round dark-violet bulbous body
                neonPaint.color = Color.parseColor("#7C3AED")
                canvas.drawOval(RectF(-42f, -34f, 42f, 34f), neonPaint)
                // Huge gaping dark underbite mouth
                neonPaint.color = Color.parseColor("#1E1B4B")
                canvas.drawOval(RectF(6f, 0f, 44f, 28f), neonPaint)
                // Long sharp translucent fangs!
                strokePaint.color = Color.WHITE
                strokePaint.strokeWidth = 2.8f
                for (f in 0..4) {
                    val fx = 12f + f * 6.5f
                    canvas.drawLine(fx, 4f, fx + 2f, 15f, strokePaint)
                    canvas.drawLine(fx + 2f, 26f, fx + 4f, 14f, strokePaint)
                }
                // Glowing crimson eye
                neonPaint.color = Color.parseColor("#FB7185")
                canvas.drawCircle(20f, -14f, 7f, neonPaint)
                neonPaint.color = Color.WHITE
                canvas.drawCircle(22f, -14f, 2.5f, neonPaint)
            }

            FishShape.SQUID -> {
                // Crimson Colossal Squid: arrow-finned mantle + 6 wavy arms + 2 extra-long clubbed whip tentacles!
                strokePaint.color = Color.parseColor("#FB7185")
                strokePaint.strokeWidth = 5f
                for (t in -2..2) {
                    val ty = t * 10f
                    hillPath.reset()
                    hillPath.moveTo(-16f, ty)
                    hillPath.quadTo(-48f, ty + wag * (if (t % 2 == 0) 1.1f else -1.1f), -78f, ty + wag * 1.3f)
                    canvas.drawPath(hillPath, strokePaint)
                }
                // 2 extra-long whip tentacles with suction clubs!
                strokePaint.color = Color.parseColor("#F43F5E")
                strokePaint.strokeWidth = 6f
                for (sign in listOf(-1f, 1f)) {
                    val endY = sign * 24f + wag * 1.5f
                    hillPath.reset()
                    hillPath.moveTo(-16f, sign * 12f)
                    hillPath.quadTo(-58f, sign * 30f - wag, -104f, endY)
                    canvas.drawPath(hillPath, strokePaint)
                    neonPaint.color = Color.parseColor("#FDA4AF")
                    canvas.drawCircle(-104f, endY, 7f, neonPaint)
                }
                // Arrowhead mantle + lateral diamond fins
                neonPaint.color = Color.parseColor("#E11D48")
                hillPath.reset()
                hillPath.moveTo(26f, -28f); hillPath.lineTo(66f, 0f); hillPath.lineTo(26f, 28f); hillPath.close()
                canvas.drawPath(hillPath, neonPaint)
                neonPaint.color = Color.parseColor("#F43F5E")
                canvas.drawOval(RectF(-22f, -22f, 56f, 22f), neonPaint)
                // Giant glowing dinner-plate amber eye!
                neonPaint.color = Color.parseColor("#FEF08A")
                canvas.drawCircle(-4f, -6f, 10f, neonPaint)
                neonPaint.color = Color.BLACK
                canvas.drawCircle(-2f, -6f, 4.5f, neonPaint)
            }

            FishShape.MEGALODON -> {
                // COLOSSAL PREHISTORIC APEX PREDATOR: scarred obsidian-bronze titan, 5 glowing gills, jagged open jaws!
                neonPaint.color = Color.parseColor("#7C2D12")
                // Massive towering notched dorsal fin
                hillPath.reset()
                hillPath.moveTo(-16f, -24f)
                hillPath.lineTo(4f, -66f)
                hillPath.lineTo(14f, -44f)
                hillPath.lineTo(18f, -50f)
                hillPath.lineTo(28f, -22f)
                hillPath.close()
                canvas.drawPath(hillPath, neonPaint)
                // Colossal tail
                hillPath.reset()
                hillPath.moveTo(-54f, 0f)
                hillPath.lineTo(-92f, -40f + wag)
                hillPath.lineTo(-70f, 0f)
                hillPath.lineTo(-84f, 30f + wag)
                hillPath.close()
                canvas.drawPath(hillPath, neonPaint)
                // Massive armored body
                neonPaint.color = Color.parseColor("#C2410C")
                canvas.drawOval(RectF(-62f, -30f, 64f, 30f), neonPaint)
                neonPaint.color = Color.parseColor("#FB923C")
                canvas.drawOval(RectF(-44f, 2f, 52f, 26f), neonPaint)
                // Open jagged white-tooth jaws!
                neonPaint.color = Color.parseColor("#450A0A")
                hillPath.reset()
                hillPath.moveTo(22f, 6f); hillPath.lineTo(62f, -2f); hillPath.lineTo(54f, 22f); hillPath.close()
                canvas.drawPath(hillPath, neonPaint)
                strokePaint.color = Color.WHITE
                strokePaint.strokeWidth = 3f
                for (t in 0..4) {
                    val tx = 28f + t * 6.5f
                    canvas.drawLine(tx, 3f, tx + 2f, 11f, strokePaint)
                }
                // 5 glowing battle-scarred gill slits
                strokePaint.color = Color.parseColor("#FDE047")
                strokePaint.strokeWidth = 3f
                for (g in 0..4) canvas.drawLine(0f + g * 5.5f, -10f, -2f + g * 5.5f, 10f, strokePaint)
                // Fiery orange mythic eye
                neonPaint.color = Color.parseColor("#FEF08A")
                canvas.drawCircle(36f, -10f, 7f, neonPaint)
                neonPaint.color = Color.parseColor("#EF4444")
                canvas.drawCircle(38f, -10f, 3.5f, neonPaint)
            }

            FishShape.KRAKEN -> {
                // MYTHIC NEON KRAKEN: Crowned leviathan dome + 3 glowing cyan eyes + 8 coiling neon tentacles with glowing sucker rings!
                val tentacleCols = intArrayOf(Color.parseColor("#E879F9"), Color.parseColor("#C026D3"), Color.parseColor("#22D3EE"))
                for (t in -3..3) {
                    val phase = sin(worldTime * 9.0 + t * 0.9).toFloat() * 14f
                    val baseY = t * 8f
                    strokePaint.color = tentacleCols[abs(t) % tentacleCols.size]
                    strokePaint.strokeWidth = 7f
                    hillPath.reset()
                    hillPath.moveTo(-14f, baseY)
                    hillPath.quadTo(-54f, baseY + phase, -98f, baseY - phase * 1.1f)
                    canvas.drawPath(hillPath, strokePaint)
                    // Glowing cyan sucker ring at tentacle bend!
                    neonPaint.color = Color.parseColor("#67E8F9")
                    canvas.drawCircle(-64f, baseY + phase * 0.4f, 3.5f, neonPaint)
                }
                // Crowned bioluminescent Kraken head dome
                neonPaint.color = Color.parseColor("#A21CAF")
                hillPath.reset()
                hillPath.moveTo(0f, -28f); hillPath.lineTo(18f, -52f); hillPath.lineTo(30f, -26f); hillPath.close()
                canvas.drawPath(hillPath, neonPaint)
                hillPath.reset()
                hillPath.moveTo(0f, 28f); hillPath.lineTo(18f, 52f); hillPath.lineTo(30f, 26f); hillPath.close()
                canvas.drawPath(hillPath, neonPaint)

                neonPaint.color = Color.parseColor("#E879F9")
                canvas.drawOval(RectF(-26f, -32f, 56f, 32f), neonPaint)
                // Three fierce glowing cyan/gold eyes!
                neonPaint.color = Color.parseColor("#22D3EE")
                canvas.drawCircle(6f, -12f, 7.5f, neonPaint)
                canvas.drawCircle(6f, 12f, 7.5f, neonPaint)
                neonPaint.color = Color.parseColor("#FACC15")
                canvas.drawCircle(24f, 0f, 8.5f, neonPaint)
                neonPaint.color = Color.BLACK
                canvas.drawCircle(26f, 0f, 4f, neonPaint)
            }
        }
        canvas.restore()
    }

    // ==================== 5. FAMILY GRAND PRIX ENGINE ====================
    private fun stepGrandPrix(dt: Float, overdrive: Boolean) {
        if (screenShake > 0f) screenShake = max(0f, screenShake - dt * 16f)
        gpElapsedSec += dt

        // Smooth Aero Gear knob control (standardized SmoothDamp!)
        val targetD = if (useTouchDrag) touchDragPos else resistanceToUnit(inputPreciseRes)
        val (nd, nv) = smoothDamp(dragPos, targetD, dragVel, if (useTouchDrag) 0.03f else 0.065f, dt)
        dragPos = nd.coerceIn(0.04f, 0.96f)
        dragVel = nv

        // Move Aero Gear sweet-spot smoothly across the sprint
        gpAeroTimer -= dt
        if (gpAeroTimer <= 0f) {
            gpAeroTargetX = Random.nextFloat() * 0.64f + 0.18f
            gpAeroTimer = Random.nextFloat() * 2.2f + 2.4f
        }
        gpAeroSweetX += (gpAeroTargetX - gpAeroSweetX) * min(1f, dt * 1.4f)
        gpAeroLocked = abs(dragPos - gpAeroSweetX) <= 0.13f

        val pctFtp = ((inputWatts / riderFtp.toFloat()) * 100f).coerceIn(0f, 250f)
        gpCurrentPctFtp = pctFtp
        gpPctFtpSum += pctFtp.toDouble()
        gpPctFtpCount++
        gpNitroActive = pctFtp >= 115f || overdrive

        // FTP-Balanced Fair Speed: 100% FTP = 11.5 m/s so kids & parents race truly head-to-head!
        val ftpFactor = (inputWatts / riderFtp.toFloat()).coerceIn(0.28f, 2.0f)
        val cadenceFloor = (inputCadence / 90f) * 0.55f
        val effort = max(ftpFactor, cadenceFloor)
        val aeroMult = if (gpAeroLocked) 1.12f else 1.0f
        val nitroMult = if (gpNitroActive) 1.08f else 1.0f
        val playerSpeed = 11.5f * effort * aeroMult * nitroMult

        val remSec = (gpDurationSec - gpElapsedSec).coerceAtLeast(0f)
        val finalKick = if (remSec < 22f) 1.10f else 1.0f

        var playerRef: GpRacer? = null
        for (r in gpRacers) {
            if (r.isPlayer) {
                r.speedMps = playerSpeed
                r.meters += playerSpeed * dt
                playerRef = r
            } else if (r.hasGhost && r.ghostSamples.size >= 2) {
                val secF = gpElapsedSec.coerceIn(0f, (r.ghostSamples.size - 1).toFloat())
                val i0 = secF.toInt()
                val i1 = min(i0 + 1, r.ghostSamples.size - 1)
                val frac = secF - i0
                val nextM = r.ghostSamples[i0] + (r.ghostSamples[i1] - r.ghostSamples[i0]) * frac
                r.speedMps = ((nextM - r.meters) / dt.coerceAtLeast(0.005f)).coerceIn(0f, 30f)
                r.meters = nextM
            } else {
                // Realistic FTP-balanced AI Pacer with natural surges & late sprint kick!
                val wave = sin((gpElapsedSec * 0.17f + r.pacerPhase).toDouble()).toFloat() * 0.09f
                val surge = if (sin((gpElapsedSec * 0.08f + r.pacerPhase * 2f).toDouble()) > 0.78) 1.10f else 1.0f
                val pacerEff = (r.pacerBias + wave) * surge * finalKick
                val spd = 11.5f * pacerEff.coerceIn(0.68f, 1.32f)
                r.speedMps = spd
                r.meters += spd * dt
            }
        }

        // Update live rankings & score
        val sorted = gpRacers.sortedByDescending { it.meters }
        sorted.forEachIndexed { idx, racer -> racer.rank = idx + 1 }
        if (playerRef != null) {
            gpPlayerMeters = playerRef.meters
            gpFinishRank = playerRef.rank
            distanceMeters = playerRef.meters
            val rankBonus = when (playerRef.rank) { 1 -> 1.25f; 2 -> 1.12f; 3 -> 1.05f; else -> 1.0f }
            score = (playerRef.meters * 10f * rankBonus).roundToInt()
            combo = when {
                gpNitroActive && gpAeroLocked -> 4
                gpNitroActive -> 3
                gpAeroLocked -> 2
                else -> 1
            }
            if (gpNitroActive && Random.nextFloat() < dt * 16f) {
                val w = width.toFloat().coerceAtLeast(1000f)
                val h = height.toFloat().coerceAtLeast(600f)
                val pIdx = gpRacers.indexOf(playerRef).coerceAtLeast(0)
                val trackTop = 128f
                val trackBot = h - 98f
                val laneH = (trackBot - trackTop) / gpRacers.size.coerceAtLeast(1)
                val py = trackTop + laneH * (pIdx + 0.5f)
                emitSparks(w * 0.50f, py, Color.parseColor("#FB923C"), 2)
            }
        }

        // 1 Hz Ghost Recording
        gpSampleAccumSec += dt
        if (gpSampleAccumSec >= 1.0f) {
            gpSampleAccumSec -= 1.0f
            gpRecordedSamples.add(gpPlayerMeters)
        }

        // Update sparks
        val sIter = sparks.iterator()
        while (sIter.hasNext()) {
            val sp = sIter.next()
            sp.x += sp.vx * dt
            sp.y += sp.vy * dt
            sp.life -= dt
            if (sp.life <= 0f) sIter.remove()
        }

        // Checkered Flag!
        if (gpElapsedSec >= gpDurationSec.toFloat()) {
            gpRecordedSamples.add(gpPlayerMeters)
            gpAvgPctFtp = if (gpPctFtpCount > 0) (gpPctFtpSum / gpPctFtpCount).toFloat() else 0f
            val podiumBonus = when (gpFinishRank) { 1 -> 2500; 2 -> 1500; 3 -> 800; else -> 300 }
            score += podiumBonus
            playTone(ToneGenerator.TONE_PROP_BEEP2, 240)
            val w = width.toFloat().coerceAtLeast(1000f)
            val h = height.toFloat().coerceAtLeast(600f)
            emitSparks(w * 0.5f, h * 0.45f, Color.parseColor("#FACC15"), 28)
            emitSparks(w * 0.5f, h * 0.45f, Color.parseColor("#38BDF8"), 20)
            gameOver = true
            onGrandPrixFinished?.invoke(gpDurationSec, gpPlayerMeters, gpAvgPctFtp, peakWatts, gpRecordedSamples.toList(), gpFinishRank)
            onGameFinished?.invoke(gameType.displayName, score, gpPlayerMeters.roundToInt(), peakWatts)
        }
    }

    private fun drawGrandPrix(canvas: Canvas, w: Float, h: Float) {
        // ==================== TOP BROADCAST HEADER + FULL-RACE MINI-MAP ====================
        val remSec = (gpDurationSec - gpElapsedSec).coerceAtLeast(0f).roundToInt()
        val mm = remSec / 60
        val ss = remSec % 60
        val timeStr = String.format("%02d:%02d", mm, ss)
        val urgent = running && remSec <= 15

        // Countdown timer
        textPaint.textAlign = Paint.Align.LEFT
        textPaint.textSize = 36f
        textPaint.color = if (urgent) Color.parseColor("#F87171") else Color.WHITE
        canvas.drawText(timeStr, 26f, 48f, textPaint)
        textPaint.textAlign = Paint.Align.CENTER
        textPaint.textSize = 44f
        textPaint.color = Color.WHITE

        // Live Position + %FTP + Status pills
        val ord = when (gpFinishRank) { 1 -> "1ST"; 2 -> "2ND"; 3 -> "3RD"; else -> "${gpFinishRank}TH" }
        val rankColor = when (gpFinishRank) { 1 -> "#FACC15"; 2 -> "#E2E8F0"; 3 -> "#FB923C"; else -> "#94A3B8" }
        subTextPaint.textAlign = Paint.Align.LEFT
        subTextPaint.textSize = 22f
        subTextPaint.color = Color.parseColor(rankColor)
        canvas.drawText("$ord / ${gpRacers.size.coerceAtLeast(1)}", 152f, 45f, subTextPaint)

        subTextPaint.color = Color.parseColor("#38BDF8")
        canvas.drawText("${gpCurrentPctFtp.roundToInt()}% FTP", 260f, 45f, subTextPaint)

        if (gpNitroActive) {
            subTextPaint.color = Color.parseColor("#FB923C")
            canvas.drawText("NITRO AFTERBURNER!", 390f, 45f, subTextPaint)
        } else if (gpAeroLocked && running) {
            subTextPaint.color = Color.parseColor("#34D399")
            canvas.drawText("AERO SLIPSTREAM +12%", 390f, 45f, subTextPaint)
        }

        // Right mode + distance readout
        subTextPaint.textAlign = Paint.Align.RIGHT
        subTextPaint.textSize = 20f
        subTextPaint.color = Color.parseColor("#CBD5E1")
        val modeTag = if (gpDurationSec >= 240) "5-MIN GRAND PRIX" else "2-MIN SPRINT"
        canvas.drawText("$modeTag  •  ${gpPlayerMeters.roundToInt()} m", w - 26f, 44f, subTextPaint)

        // Full-Race Mini-Map Progress Bar (START -> CHECKERED FLAG)
        val mapL = 26f
        val mapR = w - 26f
        val mapY = 82f
        val estFinishMeters = gpDurationSec * 12.2f
        neonPaint.color = Color.parseColor("#162032")
        canvas.drawRoundRect(RectF(mapL, mapY - 6f, mapR, mapY + 6f), 6f, 6f, neonPaint)
        val timeFrac = (gpElapsedSec / gpDurationSec.toFloat()).coerceIn(0f, 1f)
        neonPaint.color = Color.parseColor("#3338BDF8")
        canvas.drawRoundRect(RectF(mapL, mapY - 6f, mapL + (mapR - mapL) * timeFrac, mapY + 6f), 6f, 6f, neonPaint)

        // Checkered flag marker at right end of mini-map
        neonPaint.color = Color.WHITE
        canvas.drawRect(mapR - 8f, mapY - 11f, mapR - 2f, mapY + 11f, neonPaint)
        for (r in gpRacers) {
            val frac = (r.meters / estFinishMeters).coerceIn(0f, 1f)
            val dx = mapL + (mapR - mapL) * frac
            neonPaint.color = r.colorInt
            canvas.drawCircle(dx, mapY, if (r.isPlayer) 10f else 7f, neonPaint)
            if (r.isPlayer) {
                strokePaint.color = Color.WHITE
                strokePaint.strokeWidth = 2.5f
                canvas.drawCircle(dx, mapY, 10f, strokePaint)
            }
        }

        // ==================== 5-LANE NEON VELODROME CIRCUIT ====================
        val trackTop = 114f
        val trackBot = h - 92f
        val trackH = (trackBot - trackTop).coerceAtLeast(220f)
        val laneCount = gpRacers.size.coerceAtLeast(1)
        val laneH = trackH / laneCount

        // Dark asphalt track deck
        neonPaint.color = Color.parseColor("#0D1422")
        canvas.drawRoundRect(RectF(16f, trackTop, w - 16f, trackBot), 16f, 16f, neonPaint)

        val playerMeters = gpRacers.firstOrNull { it.isPlayer }?.meters ?: gpPlayerMeters
        val pxPerMeter = (w * 0.42f) / 60f // +/- 60m visible ahead & behind!
        val cameraCenterX = w * 0.50f

        // Scrolling 50m track distance gates
        val firstGate = (((playerMeters - 85f) / 50f).toInt().coerceAtLeast(0)) * 50
        var gm = firstGate
        while (gm <= playerMeters + 100f) {
            val gx = cameraCenterX + (gm - playerMeters) * pxPerMeter
            if (gx in 24f..(w - 24f)) {
                gridPaint.color = if (gm == 0) Color.parseColor("#8834D399") else Color.parseColor("#2438BDF8")
                canvas.drawLine(gx, trackTop + 4f, gx, trackBot - 4f, gridPaint)
                pillTextPaint.textSize = 12f
                pillTextPaint.color = Color.parseColor("#475569")
                canvas.drawText(if (gm == 0) "START" else "${gm}m", gx, trackTop + 18f, pillTextPaint)
            }
            gm += 50
        }

        // Draw Checkered Finish Line approaching in final 12 seconds!
        if (running && remSec <= 12) {
            val projFinishM = playerMeters + (gpDurationSec - gpElapsedSec) * (gpRacers.firstOrNull { it.isPlayer }?.speedMps?.coerceAtLeast(8f) ?: 11.5f)
            val fx = cameraCenterX + (projFinishM - playerMeters) * pxPerMeter
            if (fx in 24f..(w - 24f)) {
                val sq = 16f
                var fy = trackTop
                var rowIdx = 0
                while (fy < trackBot - sq) {
                    neonPaint.color = if (rowIdx % 2 == 0) Color.WHITE else Color.parseColor("#0F172A")
                    canvas.drawRect(fx - sq / 2f, fy, fx + sq / 2f, fy + sq, neonPaint)
                    neonPaint.color = if (rowIdx % 2 == 0) Color.parseColor("#0F172A") else Color.WHITE
                    canvas.drawRect(fx + sq / 2f, fy, fx + sq * 1.5f, fy + sq, neonPaint)
                    fy += sq
                    rowIdx++
                }
            }
        }

        // Draw Lanes + All 5 Family Avatar Racers!
        gpRacers.forEachIndexed { idx, r ->
            val lTop = trackTop + idx * laneH
            val lMid = lTop + laneH / 2f

            // Subtle highlight on active rider's lane
            if (r.isPlayer) {
                neonPaint.color = Color.parseColor("#1838BDF8")
                canvas.drawRect(18f, lTop + 2f, w - 18f, lTop + laneH - 2f, neonPaint)
            }

            // Lane divider line
            if (idx > 0) {
                gridPaint.color = Color.parseColor("#1E293B")
                canvas.drawLine(20f, lTop, w - 20f, lTop, gridPaint)
            }

            // Rushing dashed speed lines inside lane
            val dashShift = (r.meters * 18f) % 120f
            strokePaint.color = Color.parseColor("#1A64748B")
            strokePaint.strokeWidth = 2f
            var dx = w - dashShift
            while (dx > 24f) {
                canvas.drawLine(dx, lMid, dx - 36f, lMid, strokePaint)
                dx -= 120f
            }

            // Racer X position on screen (clamped nicely inside track edges with arrow if off-screen)
            val rawX = if (!running) w * 0.22f else cameraCenterX + (r.meters - playerMeters) * pxPerMeter
            val rx = rawX.coerceIn(76f, w - 82f)
            val avatarR = min(laneH * 0.34f, 34f)

            // Trailing neon aero slipstream ribbon behind racer!
            val trailLen = (48f + r.speedMps * 7.5f).coerceIn(45f, 190f)
            neonPaint.color = if (r.isPlayer && gpNitroActive) Color.parseColor("#88FB923C") else r.colorInt
            neonPaint.alpha = if (r.isPlayer && gpNitroActive) 185 else 90
            hillPath.reset()
            hillPath.moveTo(rx, lMid - avatarR * 0.55f)
            hillPath.lineTo(rx - trailLen, lMid)
            hillPath.lineTo(rx, lMid + avatarR * 0.55f)
            hillPath.close()
            canvas.drawPath(hillPath, neonPaint)
            neonPaint.alpha = 255

            // Glowing halo ring around racer
            neonPaint.color = r.colorInt
            neonPaint.alpha = if (r.isPlayer) 85 else 45
            canvas.drawCircle(rx, lMid, avatarR + 9f, neonPaint)
            neonPaint.alpha = 255

            // Actual circular profile photo OR colored initial avatar!
            val bmp = r.avatarBitmap
            if (bmp != null) {
                canvas.drawBitmap(bmp, null, RectF(rx - avatarR, lMid - avatarR, rx + avatarR, lMid + avatarR), bmpPaint)
            } else {
                neonPaint.color = r.colorInt
                canvas.drawCircle(rx, lMid, avatarR, neonPaint)
                pillTextPaint.textSize = avatarR * 0.85f
                pillTextPaint.color = Color.WHITE
                canvas.drawText(r.initials, rx, lMid + avatarR * 0.30f, pillTextPaint)
            }

            // Crisp border ring (Gold for 1st place, White for Player, Rider color otherwise)
            strokePaint.color = when {
                r.rank == 1 && running -> Color.parseColor("#FACC15")
                r.isPlayer -> Color.WHITE
                else -> r.colorInt
            }
            strokePaint.strokeWidth = if (r.isPlayer) 4.5f else 3f
            canvas.drawCircle(rx, lMid, avatarR, strokePaint)

            // Name + Live Delta / Tag right beside avatar
            val deltaM = (r.meters - playerMeters).roundToInt()
            val labelText = when {
                r.isPlayer -> "${r.name} (YOU)"
                !running -> "${r.name} • ${if (r.hasGhost) "GHOST" else "PACER"}"
                else -> "${r.name} (${if (deltaM >= 0) "+${deltaM}m" else "${deltaM}m"})"
            }
            val labelRight = rx + avatarR + 12f < w - 165f
            subTextPaint.textAlign = if (labelRight) Paint.Align.LEFT else Paint.Align.RIGHT
            subTextPaint.textSize = 16f
            subTextPaint.color = if (r.isPlayer) Color.WHITE else Color.parseColor("#CBD5E1")
            val labelX = if (labelRight) rx + avatarR + 12f else rx - avatarR - 12f
            canvas.drawText(labelText, labelX, lMid + 6f, subTextPaint)

            // Left-margin lane rank pill
            pillTextPaint.textSize = 14f
            pillTextPaint.color = if (r.rank == 1 && running) Color.parseColor("#FACC15") else Color.parseColor("#64748B")
            canvas.drawText("#${r.rank}", 42f, lMid + 5f, pillTextPaint)
        }

        // Draw Nitro/Confetti Sparks
        for (sp in sparks) {
            neonPaint.color = sp.colorInt
            neonPaint.alpha = ((sp.life / 0.45f) * 255).toInt().coerceIn(0, 255)
            canvas.drawCircle(sp.x, sp.y, 5f, neonPaint)
        }
        neonPaint.alpha = 255

        // ==================== BOTTOM: RESISTANCE-KNOB AERO GEAR BAR ====================
        val barTop = h - 72f
        val barBot = h - 22f
        val barL = 190f
        val barR = w - 32f
        val barW = (barR - barL).coerceAtLeast(240f)

        subTextPaint.textAlign = Paint.Align.LEFT
        subTextPaint.textSize = 15f
        subTextPaint.color = if (gpAeroLocked) Color.parseColor("#34D399") else Color.parseColor("#94A3B8")
        canvas.drawText(if (gpAeroLocked) "AERO GEAR LOCKED!" else "AERO GEAR (KNOB)", 24f, barTop + 31f, subTextPaint)

        // Track
        neonPaint.color = Color.parseColor("#162032")
        canvas.drawRoundRect(RectF(barL, barTop + 8f, barR, barBot - 8f), 14f, 14f, neonPaint)

        // Green Aero Slipstream sweet-spot zone
        val zCenter = barL + gpAeroSweetX * barW
        val zHalf = barW * 0.13f
        val zRect = RectF((zCenter - zHalf).coerceAtLeast(barL + 3f), barTop + 10f, (zCenter + zHalf).coerceAtMost(barR - 3f), barBot - 10f)
        neonPaint.color = if (gpAeroLocked) Color.parseColor("#9910B981") else Color.parseColor("#5522C55E")
        canvas.drawRoundRect(zRect, 11f, 11f, neonPaint)
        strokePaint.color = Color.parseColor("#34D399")
        strokePaint.strokeWidth = 3f
        canvas.drawRoundRect(zRect, 11f, 11f, strokePaint)

        // Rider's Live Resistance Knob Marker
        val mX = barL + dragPos * barW
        neonPaint.color = if (gpAeroLocked) Color.parseColor("#34D399") else Color.parseColor("#38BDF8")
        canvas.drawRoundRect(RectF(mX - 28f, barTop + 4f, mX + 28f, barBot - 4f), 14f, 14f, neonPaint)
        pillTextPaint.textSize = 14f
        pillTextPaint.color = Color.parseColor("#080B12")
        canvas.drawText("R$inputResistance", mX, barTop + 30f, pillTextPaint)

        // Reset shared text paints cleanly
        subTextPaint.textAlign = Paint.Align.CENTER
        subTextPaint.textSize = 23f
        subTextPaint.color = Color.parseColor("#CBD5E1")
        pillTextPaint.color = Color.WHITE
        pillTextPaint.textSize = 18f
    }

    // ==================== 6. BEAT RIDER (LANEBREAK-STYLE) ENGINE ====================
    private fun buildBeatRiderChart() {
        brSegments.clear()
        val total = brDurationSec.toFloat()
        var t = 4.0f
        var curLane = 1
        var blockIdx = 0

        // Helper ensuring smooth adjacent-lane steps (never impossible jumps!)
        fun stepToward(target: Int, maxStep: Int = 1): Int {
            val clamped = target.coerceIn(0, 5)
            val diff = (clamped - curLane).coerceIn(-maxStep, maxStep)
            curLane = (curLane + diff).coerceIn(0, 5)
            return curLane
        }

        while (t < total - 4f) {
            val frac = t / total
            when {
                frac < 0.12f -> {
                    // PHASE 1: WARM-UP (Lanes 0-1, long gentle streams & beat rings)
                    val ln = stepToward(if (blockIdx % 2 == 0) 0 else 1, 1)
                    val dur = 8.0f
                    brSegments.add(BeatSegment(ln, t, t + dur, 0, 0, "WARM-UP"))
                    brSegments.add(BeatSegment(ln, t + 3.0f, t + 3.0f, 1, 0, "WARM-UP"))
                    brSegments.add(BeatSegment(ln, t + 6.5f, t + 6.5f, 1, 0, "WARM-UP"))
                    t += dur + 3.2f
                }
                frac >= 0.94f -> {
                    // PHASE 5: COOLDOWN (Drop back smoothly to Lane 0)
                    val ln = stepToward(0, 1)
                    val dur = min(10.0f, total - t - 2f).coerceAtLeast(3f)
                    brSegments.add(BeatSegment(ln, t, t + dur, 0, 0, "COOLDOWN"))
                    t += dur + 3.0f
                }
                frac >= 0.84f -> {
                    // PHASE 4: FINAL SPRINT BREAKER!
                    val ln = stepToward(3, 1)
                    val dur = 12.0f
                    brSegments.add(BeatSegment(ln, t, t + dur, 2, 95, "FINAL SPRINT BREAKER!"))
                    t += dur + 3.2f
                }
                else -> {
                    // MAIN MUSICAL BLOCKS: Verse Streams -> Cadence Breaker Boost -> Heavy Climb Chorus -> Recovery!
                    when (blockIdx % 4) {
                        0 -> {
                            // Rhythm Verse (Lanes 1-2 with beat rings on the tempo)
                            val ln = stepToward(1 + (blockIdx / 4) % 2, 1)
                            val dur = 9.0f
                            brSegments.add(BeatSegment(ln, t, t + dur, 0, 0, "RHYTHM VERSE"))
                            var bt = t + 2.0f
                            while (bt < t + dur - 0.5f) {
                                brSegments.add(BeatSegment(ln, bt, bt, 1, 0, "RHYTHM VERSE"))
                                bt += 2.0f
                            }
                            t += dur + 3.0f
                        }
                        1 -> {
                            // CADENCE BREAKER BOOST ZONE! Hold 88-95 RPM to charge Overdrive!
                            val ln = stepToward(2, 1)
                            val reqRpm = when (brDifficulty) {
                                BeatDifficulty.EASY -> 80
                                BeatDifficulty.NORMAL -> 90
                                BeatDifficulty.HARD -> 98
                            }
                            val dur = 12.0f
                            brSegments.add(BeatSegment(ln, t, t + dur, 2, reqRpm, "CADENCE BREAKER"))
                            t += dur + 3.2f
                        }
                        2 -> {
                            // HEAVY CHORUS CLIMB (step up through Lanes 3 -> 4 -> 5!)
                            val targetClimb = (3 + ((blockIdx / 4) % 3)).coerceAtMost(5)
                            val ln = stepToward(targetClimb, 1)
                            val dur = 10.0f
                            brSegments.add(BeatSegment(ln, t, t + dur, 0, 0, "CHORUS CLIMB"))
                            brSegments.add(BeatSegment(ln, t + 4.5f, t + 4.5f, 1, 0, "CHORUS CLIMB"))
                            brSegments.add(BeatSegment(ln, t + 8.5f, t + 8.5f, 1, 0, "CHORUS CLIMB"))
                            t += dur + 3.4f
                        }
                        else -> {
                            // TEMPO GROOVE & RECOVERY DROP (step smoothly down 1-2 lanes)
                            val ln = stepToward(max(1, curLane - 1), 1)
                            val dur = 8.0f
                            brSegments.add(BeatSegment(ln, t, t + dur, 0, 0, "TEMPO GROOVE"))
                            brSegments.add(BeatSegment(ln, t + 3.5f, t + 3.5f, 1, 0, "TEMPO GROOVE"))
                            t += dur + 3.0f
                        }
                    }
                }
            }
            blockIdx++
        }
    }

    private fun stepBeatRider(dt: Float, @Suppress("UNUSED_PARAMETER") overdrive: Boolean) {
        if (screenShake > 0f) screenShake = max(0f, screenShake - dt * 16f)
        if (brFeedbackTimer > 0f) brFeedbackTimer = max(0f, brFeedbackTimer - dt)
        if (brOverdriveTimer > 0f) brOverdriveTimer = max(0f, brOverdriveTimer - dt)

        brElapsedSec += dt

        // Fixed physical resistance lane tracking with silky SmoothDamp glide!
        val targetLane = resistanceToBeatLane(inputPreciseRes)
        val (nl, nv) = smoothDamp(brWheelLane, targetLane, brWheelVx, 0.08f, dt)
        brWheelLane = nl.coerceIn(0f, 5f)
        brWheelVx = nv

        val boostMult = if (brOverdriveTimer > 0f) 2 else 1
        var insideAnyStream = false
        var insideBreaker: BeatSegment? = null

        val w = width.toFloat().coerceAtLeast(1000f)
        val h = height.toFloat().coerceAtLeast(600f)
        val wheelY = h * 0.82f

        for (seg in brSegments) {
            if (seg.endTimeSec < brElapsedSec - 1.5f) continue
            if (seg.startTimeSec > brElapsedSec + 1.5f) break

            if (brElapsedSec in (seg.startTimeSec - 0.1f)..(seg.endTimeSec + 0.1f)) {
                brCurrentPhase = seg.phaseLabel
            }

            when (seg.kind) {
                1 -> { // BEAT RING crossing wheel!
                    if (!seg.hit && brElapsedSec >= seg.startTimeSec - 0.22f && brElapsedSec <= seg.startTimeSec + 0.22f) {
                        if (abs(brWheelLane - seg.lane) <= 0.62f) {
                            seg.hit = true
                            brBeatsHit++
                            brHitTicks += 12
                            brTotalTicks += 12
                            val pts = 250 * combo * boostMult
                            score += pts
                            combo = (combo + 1).coerceAtMost(8)
                            brFeedbackText = if (boostMult > 1) "BEAT HIT! 2x (+$pts)" else "BEAT HIT! (+$pts)"
                            brFeedbackColor = Color.parseColor("#38BDF8")
                            brFeedbackTimer = 0.85f
                            playTone(ToneGenerator.TONE_PROP_ACK, 40)
                            val wx = laneScreenX(w, brWheelLane, 0.86f)
                            emitSparks(wx, wheelY, Color.parseColor("#38BDF8"), 12)
                        }
                    } else if (!seg.hit && brElapsedSec > seg.startTimeSec + 0.25f) {
                        seg.hit = true
                        brTotalTicks += 12
                        combo = 1
                    }
                }
                0 -> { // SUSTAINED ENERGY STREAM!
                    if (brElapsedSec in seg.startTimeSec..seg.endTimeSec) {
                        brTotalTicks++
                        if (abs(brWheelLane - seg.lane) <= 0.62f) {
                            insideAnyStream = true
                            brHitTicks++
                            score += ((180f * dt) * combo * boostMult).roundToInt().coerceAtLeast(1)
                        }
                    }
                }
                2 -> { // CADENCE BREAKER BOOST ZONE!
                    if (brElapsedSec in seg.startTimeSec..seg.endTimeSec) {
                        insideBreaker = seg
                        brTotalTicks++
                        val inLane = abs(brWheelLane - seg.lane) <= 0.68f
                        val meetsRpm = inputCadence >= seg.targetMinRpm
                        if (inLane && meetsRpm) {
                            insideAnyStream = true
                            brHitTicks++
                            val segDur = (seg.endTimeSec - seg.startTimeSec).coerceAtLeast(4f)
                            brBreakerCharge = min(1f, brBreakerCharge + (dt / (segDur * 0.72f)))
                            score += ((280f * dt) * combo * boostMult).roundToInt().coerceAtLeast(1)
                            if (brBreakerCharge >= 1f && !seg.hit) {
                                seg.hit = true
                                brBreakersCompleted++
                                brOverdriveTimer = 15.0f
                                combo = (combo + 2).coerceAtMost(8)
                                score += 1500
                                screenShake = 9f
                                brFeedbackText = "BREAKER OVERDRIVE! 2x SCORE (15s)"
                                brFeedbackColor = Color.parseColor("#FACC15")
                                brFeedbackTimer = 2.0f
                                playTone(ToneGenerator.TONE_PROP_BEEP2, 180)
                                val wx = laneScreenX(w, brWheelLane, 0.86f)
                                emitSparks(wx, wheelY, Color.parseColor("#FACC15"), 24)
                            }
                        }
                    }
                }
            }
        }

        if (insideBreaker != null) {
            brActiveBreakerMinRpm = insideBreaker.targetMinRpm
        } else {
            brActiveBreakerMinRpm = 0
            brBreakerCharge = max(0f, brBreakerCharge - dt * 0.8f)
        }

        if (insideAnyStream) {
            brStreamSparkTimer += dt
            if (brStreamSparkTimer >= 0.08f) {
                brStreamSparkTimer = 0f
                val wx = laneScreenX(w, brWheelLane, 0.86f)
                emitSparks(wx, wheelY, if (brOverdriveTimer > 0f) Color.parseColor("#FACC15") else Color.parseColor("#A78BFA"), 2)
            }
        }

        // Update 1-5 Star rating smoothly from live accuracy & progress
        val acc = if (brTotalTicks > 20) brHitTicks.toFloat() / brTotalTicks else 1f
        val prog = (brElapsedSec / brDurationSec.toFloat()).coerceIn(0f, 1f)
        val starScore = prog * 5.0f * (0.45f + acc * 0.65f)
        brStars = starScore.toInt().coerceIn(0, 5)

        // Update sparks
        val sIter = sparks.iterator()
        while (sIter.hasNext()) {
            val sp = sIter.next()
            sp.x += sp.vx * dt
            sp.y += sp.vy * dt
            sp.life -= dt
            if (sp.life <= 0f) sIter.remove()
        }

        // Ride Completed!
        if (brElapsedSec >= brDurationSec.toFloat()) {
            val finalAcc = if (brTotalTicks > 0) brHitTicks.toFloat() / brTotalTicks else 1f
            brStars = when {
                finalAcc >= 0.88f -> 5
                finalAcc >= 0.74f -> 4
                finalAcc >= 0.58f -> 3
                finalAcc >= 0.40f -> 2
                else -> 1
            }
            score += brStars * 1000
            playTone(ToneGenerator.TONE_PROP_BEEP2, 240)
            gameOver = true
            onGameFinished?.invoke(gameType.displayName, score, distanceMeters.roundToInt(), peakWatts)
        }
    }

    private fun laneScreenX(w: Float, laneF: Float, zNorm: Float): Float {
        val p = zNorm * zNorm
        val roadTopW = w * 0.22f
        val roadBotW = w * 0.90f
        val roadW = roadTopW + p * (roadBotW - roadTopW)
        return (w / 2f) + ((laneF + 0.5f) / 6f - 0.5f) * roadW
    }

    private fun drawBeatRider(canvas: Canvas, w: Float, h: Float) {
        if (brSegments.isEmpty()) buildBeatRiderChart()

        val horizonY = h * 0.24f
        val wheelZ = 0.88f
        val lookAheadSec = 6.0f
        val cx = w / 2f
        val roadTopW = w * 0.22f
        val roadBotW = w * 0.90f
        val isOverdrive = brOverdriveTimer > 0f

        // Live BPM pulse (0..1 throb on every musical beat!)
        val beatPhase = ((worldTime * (brBpm / 60f)) % 1f)
        val beatPulse = (1f - beatPhase) * (1f - beatPhase)

        // Pulsing Neon Horizon Sun + Glow
        neonPaint.color = if (isOverdrive) Color.parseColor("#55FACC15") else Color.parseColor("#44A78BFA")
        canvas.drawCircle(cx, horizonY - 12f, 82f + beatPulse * 24f, neonPaint)
        neonPaint.color = if (isOverdrive) Color.parseColor("#AAFB923C") else Color.parseColor("#88EC4899")
        canvas.drawCircle(cx, horizonY - 12f, 52f + beatPulse * 12f, neonPaint)

        // Side Equalizer Towers pulsing to the BPM!
        for (side in listOf(-1, 1)) {
            for (bar in 0..6) {
                val bx = if (side < 0) 18f + bar * 16f else w - 28f - bar * 16f
                val wave = abs(sin((worldTime * 4.5 + bar * 0.85).toDouble())).toFloat()
                val bh = 36f + wave * 95f + beatPulse * 48f
                neonPaint.color = if (isOverdrive) Color.parseColor("#FACC15") else if (bar % 2 == 0) Color.parseColor("#38BDF8") else Color.parseColor("#A78BFA")
                neonPaint.alpha = 115
                canvas.drawRoundRect(RectF(bx, h - 55f - bh, bx + 10f, h - 55f), 5f, 5f, neonPaint)
            }
        }
        neonPaint.alpha = 255

        // Perspective 6-Lane Highway Deck
        hillPath.reset()
        hillPath.moveTo(cx - roadTopW / 2f, horizonY)
        hillPath.lineTo(cx + roadTopW / 2f, horizonY)
        hillPath.lineTo(cx + roadBotW / 2f, h)
        hillPath.lineTo(cx - roadBotW / 2f, h)
        hillPath.close()
        neonPaint.color = Color.parseColor("#0D1322")
        canvas.drawPath(hillPath, neonPaint)

        // Scrolling Beat-Grid Crossbars
        gridPaint.color = if (isOverdrive) Color.parseColor("#44FACC15") else Color.parseColor("#2A38BDF8")
        val gridShift = (brElapsedSec * (brBpm / 120f)) % 1f
        for (i in 0..10) {
            val z = ((i + gridShift) / 10f).coerceIn(0f, 1f)
            val p = z * z
            val y = horizonY + p * (h - horizonY)
            val halfW = (roadTopW + p * (roadBotW - roadTopW)) / 2f
            canvas.drawLine(cx - halfW, y, cx + halfW, y, gridPaint)
        }

        // 6 Fixed Resistance Lane Dividers + Glowing Rails
        for (lane in 0..6) {
            val frac = lane / 6f - 0.5f
            gridPaint.color = when {
                (lane == 0 || lane == 6) && isOverdrive -> Color.parseColor("#FACC15")
                lane == 0 || lane == 6 -> Color.parseColor("#38BDF8")
                else -> Color.parseColor("#38A78BFA")
            }
            canvas.drawLine(cx + frac * roadTopW, horizonY, cx + frac * roadBotW, h, gridPaint)
        }

        // Helper mapping segment timestamp to perspective z (0 = horizon, wheelZ = player wheel)
        fun timeToZ(tSec: Float): Float {
            val dtAhead = tSec - brElapsedSec
            return wheelZ * (1f - (dtAhead / lookAheadSec))
        }

        // Draw Upcoming & Active Streams, Cadence Breakers, and Beat Rings!
        for (seg in brSegments) {
            if (seg.endTimeSec < brElapsedSec - 0.6f) continue
            if (seg.startTimeSec > brElapsedSec + lookAheadSec) break

            when (seg.kind) {
                0, 2 -> { // STREAM (0) or CADENCE BREAKER BOOST ZONE (2)
                    val zNear = timeToZ(seg.startTimeSec).coerceIn(0.02f, 1.0f)
                    val zFar = timeToZ(seg.endTimeSec).coerceIn(0.02f, 1.0f)
                    if (zNear > zFar) {
                        val pNear = zNear * zNear
                        val pFar = zFar * zFar
                        val yNear = horizonY + pNear * (h - horizonY)
                        val yFar = horizonY + pFar * (h - horizonY)
                        val rNear = roadTopW + pNear * (roadBotW - roadTopW)
                        val rFar = roadTopW + pFar * (roadBotW - roadTopW)
                        val laneFracL = (seg.lane + 0.14f) / 6f - 0.5f
                        val laneFracR = (seg.lane + 0.86f) / 6f - 0.5f

                        hillPath.reset()
                        hillPath.moveTo(cx + laneFracL * rFar, yFar)
                        hillPath.lineTo(cx + laneFracR * rFar, yFar)
                        hillPath.lineTo(cx + laneFracR * rNear, yNear)
                        hillPath.lineTo(cx + laneFracL * rNear, yNear)
                        hillPath.close()

                        val isBreaker = seg.kind == 2
                        val activeNow = brElapsedSec in seg.startTimeSec..seg.endTimeSec && abs(brWheelLane - seg.lane) <= 0.65f
                        neonPaint.color = when {
                            isBreaker && activeNow -> Color.parseColor("#CCFACC15")
                            isBreaker -> Color.parseColor("#88F59E0B")
                            activeNow -> Color.parseColor("#CC38BDF8")
                            else -> Color.parseColor("#66A78BFA")
                        }
                        canvas.drawPath(hillPath, neonPaint)

                        strokePaint.color = if (isBreaker) Color.parseColor("#FDE047") else Color.parseColor("#7DD3FC")
                        strokePaint.strokeWidth = if (activeNow) 4.5f else 2.5f
                        canvas.drawPath(hillPath, strokePaint)

                        // Floating target RPM label right on approaching Cadence Breaker!
                        if (isBreaker && zNear in 0.25f..0.92f) {
                            val midZ = (zNear + zFar) / 2f
                            val midP = midZ * midZ
                            val midY = horizonY + midP * (h - horizonY)
                            val midX = laneScreenX(w, seg.lane.toFloat(), midZ)
                            pillTextPaint.textSize = 15f
                            pillTextPaint.color = Color.parseColor("#FEF08A")
                            canvas.drawText("HOLD ${seg.targetMinRpm}+ RPM", midX, midY, pillTextPaint)
                        }
                    }
                }
                1 -> { // BEAT RING!
                    val z = timeToZ(seg.startTimeSec)
                    if (z in 0.04f..0.98f) {
                        val p = z * z
                        val y = horizonY + p * (h - horizonY)
                        val rW = roadTopW + p * (roadBotW - roadTopW)
                        val xL = cx + ((seg.lane + 0.10f) / 6f - 0.5f) * rW
                        val xR = cx + ((seg.lane + 0.90f) / 6f - 0.5f) * rW
                        val barH = 8f + p * 16f
                        neonPaint.color = if (seg.hit) Color.parseColor("#4434D399") else Color.parseColor("#38BDF8")
                        canvas.drawRoundRect(RectF(xL, y - barH / 2f, xR, y + barH / 2f), 8f, 8f, neonPaint)
                        neonPaint.color = Color.WHITE
                        canvas.drawRoundRect(RectF(xL + 8f, y - barH * 0.22f, xR - 8f, y + barH * 0.22f), 4f, 4f, neonPaint)
                    }
                }
            }
        }

        // Resistance Lane Numbers right along the Wheel Line (`25 | 32 | 39 | 46 | 53 | 60+`)
        val wheelP = wheelZ * wheelZ
        val wheelY = horizonY + wheelP * (h - horizonY)
        val wheelRoadW = roadTopW + wheelP * (roadBotW - roadTopW)
        strokePaint.color = if (isOverdrive) Color.parseColor("#99FACC15") else Color.parseColor("#5538BDF8")
        strokePaint.strokeWidth = 3f
        canvas.drawLine(cx - wheelRoadW / 2f, wheelY, cx + wheelRoadW / 2f, wheelY, strokePaint)

        for (ln in 0..5) {
            val lx = laneScreenX(w, ln.toFloat(), wheelZ)
            val resNum = brDifficulty.laneMinRes + ln * brDifficulty.laneStepRes
            val lbl = if (ln == 5) "${resNum}+" else "$resNum"
            val isMyLane = abs(brWheelLane - ln) <= 0.5f
            pillTextPaint.textSize = if (isMyLane) 17f else 14f
            pillTextPaint.color = if (isMyLane) Color.WHITE else Color.parseColor("#64748B")
            canvas.drawText(lbl, lx, h - 18f, pillTextPaint)
        }

        // Glowing Neon Player Bike Wheel at Live Physical Resistance Position!
        val playerX = laneScreenX(w, brWheelLane, wheelZ)
        neonPaint.color = if (isOverdrive) Color.parseColor("#55FACC15") else Color.parseColor("#4438BDF8")
        canvas.drawCircle(playerX, wheelY - 12f, 46f + beatPulse * 8f, neonPaint)
        neonPaint.color = if (isOverdrive) Color.parseColor("#FACC15") else Color.parseColor("#38BDF8")
        canvas.drawRoundRect(RectF(playerX - 18f, wheelY - 44f, playerX + 18f, wheelY + 14f), 14f, 14f, neonPaint)
        neonPaint.color = Color.WHITE
        canvas.drawRoundRect(RectF(playerX - 6f, wheelY - 36f, playerX + 6f, wheelY + 6f), 6f, 6f, neonPaint)
        pillTextPaint.textSize = 13f
        pillTextPaint.color = Color.parseColor("#080B12")
        canvas.drawText("R$inputResistance", playerX, wheelY + 32f, pillTextPaint)

        // Cadence Breaker Live Charge Gauge (pops right above player wheel inside Breaker Zones!)
        if (brActiveBreakerMinRpm > 0 && running) {
            val gW = 290f
            val gL = cx - gW / 2f
            val gT = 92f
            neonPaint.color = Color.parseColor("#D81E1B08")
            canvas.drawRoundRect(RectF(gL - 12f, gT - 30f, gL + gW + 12f, gT + 34f), 14f, 14f, neonPaint)
            strokePaint.color = Color.parseColor("#FACC15")
            strokePaint.strokeWidth = 2.5f
            canvas.drawRoundRect(RectF(gL - 12f, gT - 30f, gL + gW + 12f, gT + 34f), 14f, 14f, strokePaint)

            val meetsRpm = inputCadence >= brActiveBreakerMinRpm
            pillTextPaint.textSize = 15f
            pillTextPaint.color = if (meetsRpm) Color.parseColor("#34D399") else Color.parseColor("#FDE047")
            canvas.drawText("BREAKER: HOLD ${brActiveBreakerMinRpm}+ RPM  (Now: $inputCadence)", cx, gT - 8f, pillTextPaint)

            neonPaint.color = Color.parseColor("#1E293B")
            canvas.drawRoundRect(RectF(gL, gT + 4f, gL + gW, gT + 22f), 9f, 9f, neonPaint)
            neonPaint.color = if (meetsRpm) Color.parseColor("#FACC15") else Color.parseColor("#FB923C")
            canvas.drawRoundRect(RectF(gL, gT + 4f, gL + gW * brBreakerCharge.coerceIn(0.02f, 1f), gT + 22f), 9f, 9f, neonPaint)
        }

        // Draw Sparks
        for (sp in sparks) {
            neonPaint.color = sp.colorInt
            neonPaint.alpha = ((sp.life / 0.45f) * 255).toInt().coerceIn(0, 255)
            canvas.drawCircle(sp.x, sp.y, 5f, neonPaint)
        }
        neonPaint.alpha = 255

        // ==================== TOP BROADCAST RIDE HEADER ====================
        val remSec = (brDurationSec - brElapsedSec).coerceAtLeast(0f).roundToInt()
        val mm = remSec / 60
        val ss = remSec % 60
        textPaint.textAlign = Paint.Align.LEFT
        textPaint.textSize = 34f
        textPaint.color = Color.WHITE
        canvas.drawText(String.format("%02d:%02d", mm, ss), 24f, 46f, textPaint)
        textPaint.textAlign = Paint.Align.CENTER
        textPaint.textSize = 44f

        subTextPaint.textAlign = Paint.Align.LEFT
        subTextPaint.textSize = 19f
        subTextPaint.color = if (isOverdrive) Color.parseColor("#FACC15") else Color.parseColor("#38BDF8")
        val phaseTxt = if (isOverdrive) "2x OVERDRIVE! (${brOverdriveTimer.roundToInt()}s)" else brCurrentPhase
        canvas.drawText(phaseTxt, 146f, 43f, subTextPaint)

        val accPct = if (brTotalTicks > 10) ((brHitTicks * 100f) / brTotalTicks).roundToInt() else 100
        subTextPaint.textAlign = Paint.Align.RIGHT
        subTextPaint.textSize = 19f
        subTextPaint.color = Color.parseColor("#FACC15")
        canvas.drawText("${brStars}/5 STARS   •   $accPct% ACC   •   ${brDifficulty.label.uppercase()}", w - 24f, 43f, subTextPaint)

        // Feedback callout popup (BEAT HIT / BREAKER OVERDRIVE!)
        if (brFeedbackTimer > 0f && running) {
            subTextPaint.textAlign = Paint.Align.CENTER
            subTextPaint.textSize = 24f
            subTextPaint.color = brFeedbackColor
            canvas.drawText(brFeedbackText, cx, horizonY + 42f, subTextPaint)
        }

        // Reset shared paints cleanly
        subTextPaint.textAlign = Paint.Align.CENTER
        subTextPaint.textSize = 23f
        subTextPaint.color = Color.parseColor("#CBD5E1")
        pillTextPaint.color = Color.WHITE
        pillTextPaint.textSize = 18f
    }

    // ==================== 7. PAPER ROUTE (ENDLESS RETRO NEIGHBORHOOD) ENGINE ====================
    private fun paperDistrictName(scrollY: Float): String {
        val districts = listOf(
            "OAK LANE",
            "MAPLE RIDGE",
            "CEDAR HILLS",
            "PINE CREST",
            "SUNSET BLVD",
            "WILLOW VALLEY",
            "SUMMIT VIEW",
            "EAGLE PASS"
        )
        val idx = ((scrollY / 2600f).toInt()).coerceAtLeast(0) % districts.size
        return districts[idx]
    }

    private fun paperHillName(hillIndex: Int): String {
        val names = listOf(
            "MAPLE GRADE",
            "CEDAR CLIMB",
            "PINE RIDGE",
            "HEARTBREAK HILL",
            "SUMMIT PASS",
            "EAGLE PEAK",
            "HIGHLAND RISE"
        )
        return names[hillIndex % names.size]
    }

    /** Smooth bell-curve elevation [0..1] for any worldY along Paper Route hills (zero hard edges!). */
    private fun paperHillElevation(worldY: Float): Float {
        var e = 0f
        for (hl in prHills) {
            if (worldY in hl.startY..hl.endY) {
                val u = (worldY - hl.startY) / (hl.endY - hl.startY).coerceAtLeast(1f)
                val bell = (0.5 * (1.0 - cos(2.0 * PI * u))).toFloat()
                if (bell > e) e = bell
            }
        }
        return e
    }

    /** Smooth continuous grade/slope [-1..+1]: +1 steepest uphill, 0 flat/crest, -1 smooth downhill! */
    private fun paperHillSlope(worldY: Float): Float {
        for (hl in prHills) {
            if (worldY in hl.startY..hl.endY) {
                val u = (worldY - hl.startY) / (hl.endY - hl.startY).coerceAtLeast(1f)
                return sin(2.0 * PI * u).toFloat()
            }
        }
        return 0f
    }

    private fun activePaperHill(worldY: Float): HillZone? {
        for (hl in prHills) {
            if (worldY in hl.startY..hl.endY) return hl
        }
        return null
    }

    private fun upcomingPaperHill(worldY: Float, lookahead: Float = 480f): HillZone? {
        for (hl in prHills) {
            if (hl.startY > worldY && hl.startY - worldY <= lookahead) return hl
        }
        return null
    }

    private fun resetEndlessPaperRoute() {
        prHouses.clear()
        prPapersFlying.clear()
        prHazards.clear()
        prHills.clear()
        prPopups.clear()
        prScrollY = 0f
        prGeneratedHouseY = 480f
        prNextHouseIndex = 0
        prGeneratedHillY = 1150f
        prHillCounter = 0
        prGeneratedHazardY = 760f
        prGeneratedBundleY = 1050f
        prDeliveredTotal = 0
        prStreakToBonus = 0
        prBikeX = 0.57f
        prBikeTargetX = 0.57f
        prBikeVx = 0f
        prBikeBankDeg = 0f
        prSmoothGrade = 0f
        prSmoothElev = 0f
        prClimbEffort = 1.0f
        prBalance = 1.0f
        prWobblePhase = 0f
        prWobbleWarnCooldown = 0f
        prTippedTimer = 0f
        prPapers = 14
        prCrashInvuln = 0f
        prDogActive = false
        prDogDistance = 0.48f
        prDogTriggerY = 3200f + Random.nextFloat() * 600f
        prDogBarkCooldown = 0f
        prDownhillBoostTimer = 0f
        prPendingAirThrow = false
        prAirThrowFlashTimer = 0f

        streamPaperRouteAhead()
    }

    /** Seamlessly streams houses, long climbing hills, restock bundles, and sparse hazards forever! */
    private fun streamPaperRouteAhead() {
        val horizonY = prScrollY + 4200f
        val cullBehindY = prScrollY - 700f

        val subColors = listOf(
            Color.parseColor("#38BDF8") to Color.parseColor("#0369A1"), // Sky bungalow
            Color.parseColor("#FDE047") to Color.parseColor("#B45309"), // Sunny craftsman
            Color.parseColor("#FB7185") to Color.parseColor("#9F1239"), // Coral cottage
            Color.parseColor("#34D399") to Color.parseColor("#047857"), // Mint colonial
            Color.parseColor("#C084FC") to Color.parseColor("#6B21A8")  // Lavender Victorian
        )

        // 1. Stream endless suburban houses
        while (prGeneratedHouseY < horizonY) {
            val idx = prNextHouseIndex++
            // ~62% bright subscriber houses (guaranteed at least 2 of every 3 early on)
            val isSub = (idx == 0) || (Random.nextFloat() < 0.62f)
            val (wall, roof) = if (isSub) {
                subColors[idx % subColors.size]
            } else {
                Color.parseColor("#64748B") to Color.parseColor("#334155")
            }
            prHouses.add(PaperHouse(idx, prGeneratedHouseY, isSub, wall, roof))
            prGeneratedHouseY += 445f
        }

        // 2. Stream LONG, progressively harder climbing hills (1650..2650 world units each!)
        while (prGeneratedHillY < horizonY + 1200f) {
            val hIdx = prHillCounter++
            val length = (1650f + (hIdx.coerceAtMost(6) * 140f) + Random.nextFloat() * 340f).coerceAtMost(2750f)
            // Target resistance climbs gradually as the endless ride deepens (+0..+12 above difficulty base)
            val extraRes = (hIdx * 2).coerceAtMost(12) + Random.nextInt(0, 4)
            val targetRes = (prDifficulty.hillMinRes + extraRes).coerceAtMost(72)
            val maxGrade = (6 + (targetRes - prDifficulty.hillMinRes) / 3 + Random.nextInt(0, 3)).coerceIn(6, 12)
            prHills.add(
                HillZone(
                    startY = prGeneratedHillY,
                    endY = prGeneratedHillY + length,
                    targetRes = targetRes,
                    maxGradePct = maxGrade,
                    name = paperHillName(hIdx)
                )
            )
            // Flat / valley delivery stretch between big climbs
            val valleyGap = 1280f + Random.nextFloat() * 440f
            prGeneratedHillY += length + valleyGap
        }

        // 3. Stream sparse, predictable road hazards (cycling-first — minimal side-to-side!)
        val hazardSpacing = (760f / prDifficulty.obstacleDensity).coerceIn(540f, 1080f)
        while (prGeneratedHazardY < horizonY) {
            val roll = Random.nextFloat()
            val kind = when {
                roll < 0.24f -> 0 // Storm grate near left curb
                roll < 0.50f -> 1 // Curb trash can (bonus target for papers!)
                roll < 0.80f -> 3 // Parked retro car neatly along right curb
                else -> 4         // Construction cone
            }
            val xFrac = when (kind) {
                0 -> 0.455f + Random.nextFloat() * 0.025f
                1 -> 0.422f + Random.nextFloat() * 0.022f
                3 -> 0.76f + Random.nextFloat() * 0.06f
                else -> 0.65f + Random.nextFloat() * 0.13f
            }
            prHazards.add(RoadHazard(xFrac, prGeneratedHazardY, kind, 0f))
            prGeneratedHazardY += hazardSpacing + Random.nextFloat() * 240f
        }

        // 4. Stream glowing Newspaper Restock Bundles along the comfortable cruising lane
        while (prGeneratedBundleY < horizonY) {
            prHazards.add(RoadHazard(0.505f, prGeneratedBundleY, 5, 0f))
            prGeneratedBundleY += 1260f
        }
        // Safety net: if rider gets very low on papers and no bundle is within 950 units, drop one ahead
        if (prPapers <= 3) {
            val hasNearBundle = prHazards.any { it.kind == 5 && it.worldY in (prScrollY + 200f)..(prScrollY + 1050f) }
            if (!hasNearBundle) {
                prHazards.add(RoadHazard(0.505f, prScrollY + 620f, 5, 0f))
            }
        }

        // 5. Cull passed world objects cleanly behind the rider so memory stays flat forever
        prHouses.removeAll { it.worldY < cullBehindY }
        prHills.removeAll { it.endY < cullBehindY }
        prHazards.removeAll { it.worldY < cullBehindY }
    }

    private fun throwNewspaper() {
        if (prPapers <= 0) {
            prFeedbackText = "OUT OF PAPERS! GRAB A BUNDLE!"
            prFeedbackColor = Color.parseColor("#EF4444")
            prFeedbackTimer = 1.0f
            prAudio.playSfx(PaperRouteAudio.Sfx.EMPTY_BUZZ)
            return
        }
        prPapers--
        val w = width.toFloat().coerceAtLeast(1000f)
        val h = height.toFloat().coerceAtLeast(600f)
        val bx = prBikeX * w
        val by = h * 0.76f
        prPapersFlying.add(ThrownPaper(bx - 16f, by - 10f, -680f, -92f, 0f, 1.35f))
        prAudio.playSfx(PaperRouteAudio.Sfx.THROW)
    }

    private fun stepPaperRoute(dt: Float, overdrive: Boolean) {
        if (screenShake > 0f) screenShake = max(0f, screenShake - dt * 16f)
        if (prFeedbackTimer > 0f) prFeedbackTimer = max(0f, prFeedbackTimer - dt)
        if (prCrashInvuln > 0f) prCrashInvuln = max(0f, prCrashInvuln - dt)
        if (prDownhillBoostTimer > 0f) prDownhillBoostTimer = max(0f, prDownhillBoostTimer - dt)
        if (prDogBarkCooldown > 0f) prDogBarkCooldown = max(0f, prDogBarkCooldown - dt)
        if (prWobbleWarnCooldown > 0f) prWobbleWarnCooldown = max(0f, prWobbleWarnCooldown - dt)
        if (prTippedTimer > 0f) prTippedTimer = max(0f, prTippedTimer - dt)
        if (prAirThrowFlashTimer > 0f) prAirThrowFlashTimer = max(0f, prAirThrowFlashTimer - dt)

        // Update floating world-space score popups
        val popIter = prPopups.iterator()
        while (popIter.hasNext()) {
            val pop = popIter.next()
            pop.y -= 58f * dt
            pop.life -= dt
            if (pop.life <= 0f) popIter.remove()
        }

        // Handle zero-capture Air-Throw hand gesture on the animation thread!
        if (prPendingAirThrow) {
            prPendingAirThrow = false
            prAirThrowFlashTimer = 0.45f
            throwNewspaper()
        }

        val w = width.toFloat().coerceAtLeast(1000f)
        val h = height.toFloat().coerceAtLeast(600f)

        val sIter = sparks.iterator()
        while (sIter.hasNext()) {
            val sp = sIter.next()
            sp.x += sp.vx * dt
            sp.y += sp.vy * dt
            sp.life -= dt
            if (sp.life <= 0f) sIter.remove()
        }

        // Continuously generate road ahead & cull behind
        streamPaperRouteAhead()

        // Camera Lean-to-Steer (direction fixed!) OR Smooth Touch Steering
        if (prLeanEnabled && ArcadeMotionService.isRunning()) {
            prBikeTargetX = (0.57f + prLeanValue * 0.23f).coerceIn(0.40f, 0.84f)
        } else {
            // Very gentle lane drift back toward comfortable cruising line when not actively dragging
            prBikeTargetX += (0.57f - prBikeTargetX) * (0.14f * dt)
        }
        val prevBikeX = prBikeX
        val (nx, nv) = smoothDamp(prBikeX, prBikeTargetX, prBikeVx, 0.085f, dt)
        prBikeX = nx.coerceIn(0.39f, 0.85f)
        prBikeVx = nv
        val targetBank = ((prBikeX - prevBikeX) / dt.coerceAtLeast(0.008f) * 34f).coerceIn(-16f, 16f)
        prBikeBankDeg = prBikeBankDeg * 0.80f + targetBank * 0.20f

        // Smooth Continuous Hill Physics — heavy slowdown if resistance is too low + stall/tip-over risk!
        val rawSlope = paperHillSlope(prScrollY)
        val rawElev = paperHillElevation(prScrollY)
        prSmoothGrade = prSmoothGrade * 0.86f + rawSlope * 0.14f
        prSmoothElev = prSmoothElev * 0.86f + rawElev * 0.14f

        val curHill = activePaperHill(prScrollY)
        val climbing = curHill != null && rawSlope > 0.08f
        val descending = curHill != null && rawSlope < -0.08f

        var speedMult = (0.52f + (inputCadence / 85f) * 0.72f + (if (overdrive) 0.20f else 0f)).coerceIn(0.38f, 1.80f)

        if (climbing && curHill != null) {
            val targetRes = curHill.targetRes.toFloat().coerceAtLeast(25f)
            val resRatio = (inputPreciseRes / targetRes).coerceIn(0f, 1.38f)
            val cadRatio = (inputCadence / 72f).coerceIn(0f, 1.35f)
            val rawEffort = (resRatio * 0.72f + cadRatio * 0.28f).coerceIn(0f, 1.38f)
            prClimbEffort = prClimbEffort * 0.84f + rawEffort * 0.16f

            if (resRatio >= 0.96f) {
                // Strong climb! Cranking resistance above target gives rewarding surge
                val climbSpeed = (0.86f + (resRatio - 0.96f) * 0.52f).coerceIn(0.84f, 1.24f)
                speedMult *= climbSpeed
            } else {
                // Steep gravity slowdown when resistance isn't cranked up enough!
                val deficit = (1f - resRatio).coerceIn(0f, 1f)
                val gravityDrag = rawSlope * (deficit * 0.78f + deficit * deficit * 0.45f)
                speedMult *= (1f - gravityDrag).coerceIn(0.14f, 0.92f)
            }

            // Stall & Tip-Over / Fall-Off Bike Mechanic:
            // If resistance is too low AND cadence is too slow on a real climb, balance drains & bike wobbles!
            val resTooLow = inputResistance < (curHill.targetRes - 6)
            val cadTooSlow = inputCadence < 58
            val severelyUnderRes = inputResistance < (curHill.targetRes - 15) && inputCadence < 68
            val stalling = rawSlope > 0.20f && prCrashInvuln <= 0f && prTippedTimer <= 0f &&
                ((resTooLow && cadTooSlow) || severelyUnderRes || prClimbEffort < 0.44f)

            if (stalling) {
                val drainRate = when {
                    inputCadence < 42 -> 0.42f
                    resTooLow && cadTooSlow -> 0.31f
                    else -> 0.24f
                }
                prBalance = (prBalance - drainRate * dt).coerceAtLeast(0f)
                prWobblePhase += dt * (9f + (1f - prBalance) * 18f)
                if (prBalance < 0.70f && prWobbleWarnCooldown <= 0f) {
                    prWobbleWarnCooldown = 0.68f
                    prAudio.playSfx(PaperRouteAudio.Sfx.WOBBLE_WARN)
                }
                if (prBalance <= 0f) {
                    prBalance = 1.0f
                    prTippedTimer = 1.15f
                    emitSparks(prBikeX * w, h * 0.76f, Color.parseColor("#EF4444"), 18)
                    triggerPaperCrash("STALLED ON ${curHill.name}! TIPPED OVER!")
                }
            } else {
                prBalance = (prBalance + 0.58f * dt).coerceAtMost(1f)
            }
        } else {
            prClimbEffort = prClimbEffort * 0.88f + 1.0f * 0.12f
            prBalance = (prBalance + 0.80f * dt).coerceAtMost(1f)
            if (descending) {
                speedMult *= (1f + abs(rawSlope) * 0.34f)
            }
        }

        // Briefly pause forward motion while tipped over recovering
        if (prTippedTimer > 0f) {
            speedMult *= 0.22f
        }

        // Cresting a big hill apex triggers celebratory Downhill Boost & Summit Bonus!
        for (hl in prHills) {
            val crestY = (hl.startY + hl.endY) * 0.51f
            if (!hl.cleared && prScrollY >= crestY) {
                hl.cleared = true
                prDownhillBoostTimer = 4.0f
                score += 500
                prFeedbackText = "${hl.name} CRESTED! +500 DOWNHILL RUSH!"
                prFeedbackColor = Color.parseColor("#10B981")
                prFeedbackTimer = 1.8f
                prAudio.playSfx(PaperRouteAudio.Sfx.HILL_CREST)
                prPopups.add(PaperPopup(prBikeX * w, h * 0.68f, "+500 SUMMIT!", Color.parseColor("#4ADE80"), 1.25f))
            }
        }
        if (prDownhillBoostTimer > 0f) speedMult *= 1.26f

        // Dynamic soundtrack tempo tracks climb strain, cruising, downhill rush, and dog sprints!
        prAudio.tempoMultiplier = when {
            prDogActive -> 1.24f
            prDownhillBoostTimer > 0f -> 1.16f
            climbing && prClimbEffort < 0.72f -> 0.84f
            climbing -> 0.95f
            else -> 1.0f
        }

        val scrollSpeedPx = 192f * speedMult
        prScrollY += scrollSpeedPx * dt
        level = ((prScrollY / 2600f).toInt() + 1)

        // Recurring Dog Chase on flat stretches between hills (Cadence Sprint Challenge!)
        if (!prDogActive && rawElev < 0.04f && prScrollY >= prDogTriggerY) {
            prDogActive = true
            prDogDistance = 0.48f
            prDogTriggerY = prScrollY + 4200f + Random.nextFloat() * 1400f
            prDogBarkCooldown = 1.2f
            prFeedbackText = "DOG CHASE! SPRINT ${prDifficulty.dogEscapeRpm}+ RPM!"
            prFeedbackColor = Color.parseColor("#FB923C")
            prFeedbackTimer = 1.8f
            prAudio.playSfx(PaperRouteAudio.Sfx.DOG_BARK)
        }
        if (prDogActive && rawSlope > 0.16f) {
            prDogActive = false
        }
        if (prDogActive) {
            if (prDogBarkCooldown <= 0f) {
                prDogBarkCooldown = 1.35f
                prAudio.playSfx(PaperRouteAudio.Sfx.DOG_BARK)
            }
            val rpmDiff = (inputCadence - prDifficulty.dogEscapeRpm) / 35f
            if (inputCadence >= prDifficulty.dogEscapeRpm) {
                prDogDistance += (0.28f + rpmDiff * 0.14f) * dt
            } else {
                prDogDistance -= (0.085f + abs(rpmDiff).coerceAtMost(0.6f) * 0.08f) * dt
            }
            if (prDogDistance >= 1.0f) {
                prDogActive = false
                score += 350
                combo = (combo + 1).coerceAtMost(8)
                prFeedbackText = "OUTRAN THE DOG! +350"
                prFeedbackColor = Color.parseColor("#4ADE80")
                prFeedbackTimer = 1.6f
                prAudio.playSfx(PaperRouteAudio.Sfx.HILL_CREST)
            } else if (prDogDistance <= 0f) {
                prDogActive = false
                triggerPaperCrash("DOG BIT YOUR TIRE!")
            }
        }

        val bikeScreenY = h * 0.76f
        val bikeScreenX = prBikeX * w

        // Update flying newspapers & check hits on Mailboxes, Porches, Windows, and Trash Cans
        val pIter = prPapersFlying.iterator()
        while (pIter.hasNext()) {
            val p = pIter.next()
            p.x += p.vx * dt
            p.y += p.vy * dt
            p.spin += 780f * dt
            p.life -= dt

            var consumed = false
            for (house in prHouses) {
                val hy = bikeScreenY - (house.worldY - prScrollY)
                if (hy < -180f || hy > h + 180f) continue

                val mailboxX = w * 0.34f
                val mailboxY = hy + 38f
                val porchX = w * 0.24f
                val porchY = hy + 10f
                val winX = w * 0.14f
                val winY = hy - 22f

                // 1. Mailbox Bullseye!
                if (!house.delivered && abs(p.x - mailboxX) < 42f && abs(p.y - mailboxY) < 42f) {
                    house.delivered = true
                    house.mailboxOpen = true
                    if (house.isSubscriber) {
                        val pts = 500 * combo
                        onSubscriberDelivered(500, "MAILBOX BULLSEYE!", Color.parseColor("#10B981"))
                        prAudio.playSfx(PaperRouteAudio.Sfx.MAILBOX_BULLSEYE)
                        emitSparks(mailboxX, mailboxY, Color.parseColor("#FACC15"), 18)
                        prPopups.add(PaperPopup(mailboxX + 18f, mailboxY - 18f, "+$pts BULLSEYE!", Color.parseColor("#FACC15")))
                    } else {
                        prFeedbackText = "NON-SUBSCRIBER MAILBOX"
                        prFeedbackColor = Color.parseColor("#94A3B8")
                        prFeedbackTimer = 0.8f
                        prAudio.playSfx(PaperRouteAudio.Sfx.TRASH_CLANG)
                    }
                    consumed = true
                    break
                }

                // 2. Front Porch Delivery!
                if (!house.delivered && p.x in (porchX - 46f)..(porchX + 52f) && abs(p.y - porchY) < 46f) {
                    house.delivered = true
                    if (house.isSubscriber) {
                        val pts = 250 * combo
                        onSubscriberDelivered(250, "PORCH DELIVERY!", Color.parseColor("#38BDF8"))
                        prAudio.playSfx(PaperRouteAudio.Sfx.PORCH_DELIVERY)
                        emitSparks(porchX, porchY, Color.parseColor("#38BDF8"), 12)
                        prPopups.add(PaperPopup(porchX + 20f, porchY - 18f, "+$pts PORCH!", Color.parseColor("#38BDF8")))
                    }
                    consumed = true
                    break
                }

                // 3. House Window Hit!
                if (!house.windowBroken && p.x < winX + 44f && abs(p.y - winY) < 48f) {
                    house.windowBroken = true
                    screenShake = 6f
                    emitSparks(winX, winY, Color.parseColor("#BAE6FD"), 16)
                    prAudio.playSfx(PaperRouteAudio.Sfx.GLASS_SMASH)
                    if (house.isSubscriber) {
                        combo = 1
                        prFeedbackText = "SMASHED SUBSCRIBER WINDOW! (COMBO RESET)"
                        prFeedbackColor = Color.parseColor("#EF4444")
                        prFeedbackTimer = 1.3f
                    } else {
                        score += 150
                        prFeedbackText = "NON-SUB WINDOW SMASH! +150"
                        prFeedbackColor = Color.parseColor("#F59E0B")
                        prFeedbackTimer = 1.0f
                    }
                    consumed = true
                    break
                }
            }

            if (!consumed) {
                for (hz in prHazards) {
                    if (hz.kind == 1 && !hz.knocked) {
                        val hy = bikeScreenY - (hz.worldY - prScrollY)
                        val hx = hz.xFrac * w
                        if (abs(p.x - hx) < 34f && abs(p.y - hy) < 34f) {
                            hz.knocked = true
                            score += 100
                            prFeedbackText = "TRASH CAN CLANG! +100"
                            prFeedbackColor = Color.parseColor("#F59E0B")
                            prFeedbackTimer = 0.9f
                            prAudio.playSfx(PaperRouteAudio.Sfx.TRASH_CLANG)
                            emitSparks(hx, hy, Color.parseColor("#CBD5E1"), 12)
                            prPopups.add(PaperPopup(hx, hy - 14f, "+100 CLANG!", Color.parseColor("#F59E0B")))
                            consumed = true
                            break
                        }
                    }
                }
            }

            if (consumed || p.life <= 0f || p.x < -30f) pIter.remove()
        }

        // Missed subscriber houses reset combo (never breaks endless flow!)
        for (house in prHouses) {
            val hy = bikeScreenY - (house.worldY - prScrollY)
            if (!house.missedChecked && hy > h + 95f) {
                house.missedChecked = true
                if (house.isSubscriber && !house.delivered) {
                    combo = 1
                }
            }
        }

        // Check obstacle collisions & glowing paper restock bundles
        val hIter = prHazards.iterator()
        while (hIter.hasNext()) {
            val hz = hIter.next()
            val hy = bikeScreenY - (hz.worldY - prScrollY)
            val hx = hz.xFrac * w
            val hitDist = if (hz.kind == 5) 48f else 31f
            if (abs(hy - bikeScreenY) < hitDist && abs(hx - bikeScreenX) < hitDist) {
                if (hz.kind == 5) {
                    prPapers = (prPapers + 10).coerceAtMost(24)
                    score += 100
                    prFeedbackText = "+10 PAPERS RESTOCKED!"
                    prFeedbackColor = Color.parseColor("#38BDF8")
                    prFeedbackTimer = 1.1f
                    prAudio.playSfx(PaperRouteAudio.Sfx.RESTOCK)
                    emitSparks(hx, hy, Color.parseColor("#FACC15"), 14)
                    prPopups.add(PaperPopup(hx, hy - 18f, "+10 PAPERS!", Color.parseColor("#38BDF8")))
                    hIter.remove()
                } else if (!hz.knocked && prCrashInvuln <= 0f) {
                    hz.knocked = true
                    val what = when (hz.kind) {
                        0 -> "HIT STORM GRATE!"
                        1 -> "HIT TRASH CAN!"
                        3 -> "CLIPPED PARKED CAR!"
                        else -> "HIT CONE!"
                    }
                    triggerPaperCrash(what)
                }
            }
        }
    }

    private fun onSubscriberDelivered(basePts: Int, label: String, colorInt: Int) {
        prDeliveredTotal++
        prStreakToBonus++
        val pts = basePts * combo
        score += pts
        combo = (combo + 1).coerceAtMost(8)
        if (prStreakToBonus >= 10) {
            prStreakToBonus = 0
            score += 1000
            if (lives < 3) lives++
            prFeedbackText = "10 DELIVERIES STREAK! +1000 & EXTRA LIFE!"
            prFeedbackColor = Color.parseColor("#FACC15")
            prFeedbackTimer = 1.8f
            prAudio.playSfx(PaperRouteAudio.Sfx.DAY_COMPLETE)
        } else {
            prFeedbackText = "$label +$pts"
            prFeedbackColor = colorInt
            prFeedbackTimer = 1.1f
        }
    }

    private fun triggerPaperCrash(reason: String) {
        lives--
        combo = 1
        prCrashInvuln = 2.4f
        screenShake = 11f
        prFeedbackText = "$reason (-1 LIFE)"
        prFeedbackColor = Color.parseColor("#EF4444")
        prFeedbackTimer = 1.5f
        prAudio.playSfx(PaperRouteAudio.Sfx.CRASH)
        if (lives <= 0) {
            gameOver = true
            prAudio.stop()
            stopLeanTracker()
            onGameFinished?.invoke(gameType.displayName, score, distanceMeters.roundToInt(), peakWatts)
        }
    }

    private fun drawPaperRoute(canvas: Canvas, w: Float, h: Float) {
        if (prHouses.isEmpty()) resetEndlessPaperRoute()

        val bikeScreenY = h * 0.76f
        val lawnRight = w * 0.345f
        val sidewalkRight = w * 0.435f
        val curbRight = w * 0.455f
        val roadRight = w * 0.905f
        val roadMidX = (curbRight + roadRight) / 2f

        // Smooth endless time-of-day cycle (Morning Sun -> Golden Afternoon -> Dusk -> Fresh Dawn!)
        val dayCycle = ((prScrollY / 9500f) % 1f)
        val goldenGlow = sin(PI * ((dayCycle - 0.25f).coerceIn(0f, 0.5f) * 2.0)).toFloat().coerceIn(0f, 1f)
        val twilightShade = sin(PI * ((dayCycle - 0.62f).coerceIn(0f, 0.36f) / 0.36)).toFloat().coerceIn(0f, 1f)

        // ==================== 1. LUSH MOWED LAWNS + CURB + SUNLIT CHARCOAL STREET ====================
        neonPaint.color = Color.parseColor("#22A958")
        canvas.drawRect(0f, 0f, lawnRight, h, neonPaint)
        canvas.drawRect(roadRight, 0f, w, h, neonPaint)

        // Subtle mowed grass stripes
        neonPaint.color = Color.parseColor("#1C934B")
        val stripeStep = 74f
        val stripeOffset = prScrollY % (stripeStep * 2f)
        var sy = -stripeStep * 2f + stripeOffset
        while (sy < h + stripeStep) {
            canvas.drawRect(0f, sy, lawnRight, sy + stripeStep, neonPaint)
            canvas.drawRect(roadRight, sy, w, sy + stripeStep, neonPaint)
            sy += stripeStep * 2f
        }

        // Warm sunlit concrete sidewalk + beveled curb + gutter shadow
        neonPaint.color = Color.parseColor("#E5E7EB")
        canvas.drawRect(lawnRight, 0f, sidewalkRight, h, neonPaint)
        neonPaint.color = Color.parseColor("#D1D5DB")
        canvas.drawRect(lawnRight, 0f, lawnRight + 5f, h, neonPaint)
        neonPaint.color = Color.parseColor("#9CA3AF")
        canvas.drawRect(sidewalkRight, 0f, curbRight, h, neonPaint)

        // Charcoal suburban asphalt road
        neonPaint.color = Color.parseColor("#2E3746")
        canvas.drawRect(curbRight, 0f, roadRight, h, neonPaint)
        neonPaint.color = Color.parseColor("#14FFFFFF")
        canvas.drawRect(curbRight + (roadRight - curbRight) * 0.25f, 0f, curbRight + (roadRight - curbRight) * 0.75f, h, neonPaint)
        neonPaint.color = Color.parseColor("#33000000")
        canvas.drawRect(curbRight, 0f, curbRight + 10f, h, neonPaint)
        canvas.drawRect(roadRight - 8f, 0f, roadRight, h, neonPaint)

        // Crisp bike-lane white edge lines
        neonPaint.color = Color.parseColor("#99F8FAFC")
        canvas.drawRect(curbRight + 12f, 0f, curbRight + 16f, h, neonPaint)
        canvas.drawRect(roadRight - 14f, 0f, roadRight - 10f, h, neonPaint)

        // ==================== 2. SMOOTH SHADING & PERSPECTIVE HILLS (NO YELLOW BLOCK!) ====================
        val bandH = 16f
        var by = 0f
        while (by < h) {
            val wy = prScrollY + (bikeScreenY - by)
            val elev = paperHillElevation(wy)
            val slope = paperHillSlope(wy)
            if (elev > 0.008f || abs(slope) > 0.01f) {
                val shadowW = 10f + elev * 28f
                val shadowAlpha = (elev * 105f).toInt().coerceIn(0, 118)
                neonPaint.color = Color.argb(shadowAlpha, 8, 13, 24)
                canvas.drawRect(curbRight, by, curbRight + shadowW, by + bandH + 1f, neonPaint)
                canvas.drawRect(roadRight - shadowW * 0.65f, by, roadRight, by + bandH + 1f, neonPaint)

                if (slope > 0.01f) {
                    val sunA = (slope * 46f + elev * 26f).toInt().coerceIn(0, 78)
                    neonPaint.color = Color.argb(sunA, 255, 248, 220)
                    canvas.drawRect(0f, by, w, by + bandH + 1f, neonPaint)
                } else if (slope < -0.01f) {
                    val shadeA = (abs(slope) * 72f).toInt().coerceIn(0, 86)
                    neonPaint.color = Color.argb(shadeA, 15, 23, 42)
                    canvas.drawRect(0f, by, w, by + bandH + 1f, neonPaint)
                }

                if (elev > 0.70f) {
                    val crownA = (((elev - 0.70f) / 0.30f) * 58f).toInt().coerceIn(0, 62)
                    neonPaint.color = Color.argb(crownA, 224, 242, 254)
                    canvas.drawRect(curbRight, by, roadRight, by + bandH + 1f, neonPaint)
                }

                val contourInset = elev * 16f
                if (contourInset > 1.5f) {
                    neonPaint.color = Color.argb((elev * 90f).toInt().coerceIn(0, 100), 148, 163, 184)
                    canvas.drawRect(sidewalkRight - contourInset * 0.32f, by, curbRight, by + bandH + 1f, neonPaint)
                    neonPaint.color = Color.argb((elev * 80f).toInt().coerceIn(0, 90), 15, 23, 42)
                    canvas.drawRect(roadRight, by, roadRight + contourInset, by + bandH + 1f, neonPaint)
                }
            }
            by += bandH
        }

        // Perspective-foreshortened sidewalk seams & centerline dashes
        gridPaint.color = Color.parseColor("#CBD5E1")
        gridPaint.strokeWidth = 2.2f
        val slabStep = 64f
        val slabOffset = prScrollY % slabStep
        var sly = -slabStep + slabOffset
        while (sly < h + slabStep) {
            val wy = prScrollY + (bikeScreenY - sly)
            val slope = paperHillSlope(wy)
            val elev = paperHillElevation(wy)
            val shiftedY = sly + slope * 9f - elev * 7f
            canvas.drawLine(lawnRight, shiftedY, sidewalkRight, shiftedY, gridPaint)
            sly += slabStep
        }

        val dashStep = 96f
        val dashOffset = prScrollY % dashStep
        var dy = -dashStep + dashOffset
        while (dy < h + dashStep) {
            val wy = prScrollY + (bikeScreenY - dy)
            val slope = paperHillSlope(wy)
            val elev = paperHillElevation(wy)
            val dashLen = (44f * (1f - slope * 0.36f)).coerceIn(22f, 62f)
            val dashW = (4.2f * (1f + elev * 0.24f))
            neonPaint.color = Color.parseColor("#F5C842")
            canvas.drawRoundRect(RectF(roadMidX - dashW, dy, roadMidX + dashW, dy + dashLen), 3f, 3f, neonPaint)

            // Crisp translucent painted bike-lane uphill chevrons on climb asphalt (foreshortened by grade!)
            if (slope > 0.14f) {
                val chevAlpha = (slope * 92f).toInt().coerceIn(14, 92)
                strokePaint.color = Color.argb(chevAlpha, 226, 232, 240)
                strokePaint.strokeWidth = 3.2f
                val chevX = curbRight + (roadMidX - curbRight) * 0.52f
                val chevH = (16f * (1f - slope * 0.35f)).coerceIn(8f, 16f)
                canvas.drawLine(chevX - 18f, dy + chevH, chevX, dy, strokePaint)
                canvas.drawLine(chevX + 18f, dy + chevH, chevX, dy, strokePaint)
            }
            dy += dashStep
        }

        // Painted checkered SUMMIT line right across the asphalt at the exact apex of each big climb!
        for (hl in prHills) {
            val crestY = (hl.startY + hl.endY) * 0.51f
            val cy = bikeScreenY - (crestY - prScrollY)
            if (cy in -40f..(h + 40f)) {
                val sqSize = 14f
                val cols = ((roadRight - curbRight) / sqSize).toInt().coerceAtLeast(1)
                for (cIdx in 0 until cols) {
                    val sx = curbRight + cIdx * sqSize
                    neonPaint.color = if (cIdx % 2 == 0) Color.parseColor("#CCFFFFFF") else Color.parseColor("#990F172A")
                    canvas.drawRect(sx, cy - sqSize, (sx + sqSize).coerceAtMost(roadRight), cy, neonPaint)
                    neonPaint.color = if (cIdx % 2 == 1) Color.parseColor("#CCFFFFFF") else Color.parseColor("#990F172A")
                    canvas.drawRect(sx, cy, (sx + sqSize).coerceAtMost(roadRight), cy + sqSize, neonPaint)
                }
                pillTextPaint.textSize = 13f
                pillTextPaint.color = Color.parseColor("#E0F2FE")
                canvas.drawText("SUMMIT • ${hl.name}", roadMidX, cy - 20f, pillTextPaint)
            }
        }

        // Retro Neighborhood District Street Sign Posts every 2600 world units along right verge!
        val firstDistIdx = ((prScrollY - 500f) / 2600f).toInt().coerceAtLeast(1)
        val lastDistIdx = ((prScrollY + h + 400f) / 2600f).toInt()
        for (dIdx in firstDistIdx..lastDistIdx) {
            val signWorldY = dIdx * 2600f
            val signY = bikeScreenY - (signWorldY - prScrollY)
            if (signY in -60f..(h + 60f)) {
                val signX = roadRight + 14f
                val signName = paperDistrictName(signWorldY + 10f)
                neonPaint.color = Color.parseColor("#44000000")
                canvas.drawRoundRect(RectF(signX + 4f, signY - 12f, w - 4f, signY + 18f), 6f, 6f, neonPaint)
                neonPaint.color = Color.parseColor("#15803D")
                canvas.drawRoundRect(RectF(signX, signY - 16f, w - 8f, signY + 14f), 6f, 6f, neonPaint)
                strokePaint.color = Color.WHITE
                strokePaint.strokeWidth = 2f
                canvas.drawRoundRect(RectF(signX, signY - 16f, w - 8f, signY + 14f), 6f, 6f, strokePaint)
                pillTextPaint.textSize = 11f
                pillTextPaint.color = Color.WHITE
                canvas.drawText(signName, (signX + w - 8f) / 2f, signY + 3f, pillTextPaint)
            }
        }

        // ==================== 3. LUSH 2.5D RETRO SUBURBAN HOUSES, FENCES & SHADE TREES ====================
        for (house in prHouses) {
            val hy = bikeScreenY - (house.worldY - prScrollY)
            if (hy < -220f || hy > h + 220f) continue
            val elev = paperHillElevation(house.worldY)
            val shadowDx = 12f + elev * 10f
            val shadowDy = 10f + elev * 8f

            val fenceY = hy - 148f
            neonPaint.color = Color.parseColor("#E2E8F0")
            canvas.drawRect(8f, fenceY, lawnRight - 10f, fenceY + 5f, neonPaint)
            var px = 16f
            while (px < lawnRight - 14f) {
                canvas.drawRect(px, fenceY - 7f, px + 5f, fenceY + 9f, neonPaint)
                px += 18f
            }

            neonPaint.color = if (house.isSubscriber) Color.parseColor("#C27838") else Color.parseColor("#475569")
            canvas.drawRoundRect(RectF(w * 0.21f, hy - 7f, lawnRight, hy + 23f), 4f, 4f, neonPaint)
            neonPaint.color = Color.parseColor("#24000000")
            canvas.drawRect(w * 0.21f, hy + 20f, lawnRight, hy + 25f, neonPaint)

            val hL = 16f
            val hR = w * 0.245f
            val hT = hy - 76f
            val hB = hy + 48f
            neonPaint.color = Color.parseColor("#44000000")
            canvas.drawRoundRect(RectF(hL + shadowDx, hT + shadowDy, hR + shadowDx, hB + shadowDy), 12f, 12f, neonPaint)

            neonPaint.color = house.wallColorInt
            canvas.drawRoundRect(RectF(hL, hT, hR, hB), 10f, 10f, neonPaint)
            neonPaint.color = Color.parseColor("#18000000")
            var sidY = hT + 22f
            while (sidY < hB - 8f) {
                canvas.drawRect(hL + 4f, sidY, hR - 4f, sidY + 2f, neonPaint)
                sidY += 16f
            }

            neonPaint.color = Color.parseColor("#28000000")
            canvas.drawRect(hL, hT + 10f, hR, hT + 22f, neonPaint)

            neonPaint.color = Color.parseColor("#9A3412")
            canvas.drawRoundRect(RectF(hL + 22f, hT - 32f, hL + 44f, hT + 4f), 3f, 3f, neonPaint)

            neonPaint.color = house.roofColorInt
            hillPath.reset()
            hillPath.moveTo(hL - 10f, hT + 14f)
            hillPath.lineTo((hL + hR) / 2f, hT - 36f)
            hillPath.lineTo(hR + 12f, hT + 14f)
            hillPath.close()
            canvas.drawPath(hillPath, neonPaint)
            neonPaint.color = Color.parseColor("#26FFFFFF")
            hillPath.reset()
            hillPath.moveTo((hL + hR) / 2f, hT - 36f)
            hillPath.lineTo(hR + 12f, hT + 14f)
            hillPath.lineTo((hL + hR) / 2f, hT + 14f)
            hillPath.close()
            canvas.drawPath(hillPath, neonPaint)

            val winRect = RectF(hL + 24f, hT + 28f, hL + 88f, hT + 76f)
            neonPaint.color = when {
                house.windowBroken -> Color.parseColor("#0F172A")
                house.isSubscriber -> Color.parseColor("#FEF08A")
                else -> Color.parseColor("#1E293B")
            }
            canvas.drawRoundRect(winRect, 6f, 6f, neonPaint)
            strokePaint.color = if (house.windowBroken) Color.parseColor("#94A3B8") else Color.WHITE
            strokePaint.strokeWidth = 3f
            canvas.drawRoundRect(winRect, 6f, 6f, strokePaint)
            if (house.windowBroken) {
                canvas.drawLine(winRect.left, winRect.top, winRect.right, winRect.bottom, strokePaint)
                canvas.drawLine(winRect.right, winRect.top, winRect.left, winRect.bottom, strokePaint)
                canvas.drawLine(winRect.centerX(), winRect.top, winRect.right - 8f, winRect.bottom, strokePaint)
            } else {
                strokePaint.strokeWidth = 2f
                canvas.drawLine(winRect.centerX(), winRect.top, winRect.centerX(), winRect.bottom, strokePaint)
                canvas.drawLine(winRect.left, winRect.centerY(), winRect.right, winRect.centerY(), strokePaint)
            }

            neonPaint.color = if (house.isSubscriber) Color.parseColor("#15803D") else Color.parseColor("#3F4E4F")
            canvas.drawCircle(hR - 8f, hT + 38f, 15f, neonPaint)
            canvas.drawCircle(hR - 4f, hB - 12f, 14f, neonPaint)
            if (house.isSubscriber) {
                neonPaint.color = Color.parseColor("#F472B6")
                canvas.drawCircle(hR - 11f, hT + 35f, 4f, neonPaint)
                neonPaint.color = Color.parseColor("#FACC15")
                canvas.drawCircle(hR - 3f, hT + 42f, 3.5f, neonPaint)
            }

            neonPaint.color = Color.parseColor("#F1F5F9")
            canvas.drawRoundRect(RectF(hR - 14f, hy - 18f, hR + 30f, hy + 30f), 6f, 6f, neonPaint)
            neonPaint.color = if (house.delivered) Color.parseColor("#10B981") else if (house.isSubscriber) Color.parseColor("#FDE047") else Color.parseColor("#64748B")
            canvas.drawRoundRect(RectF(hR - 8f, hy - 10f, hR + 24f, hy + 22f), 5f, 5f, neonPaint)

            val mbX = w * 0.34f
            val mbY = hy + 38f
            neonPaint.color = Color.parseColor("#44000000")
            canvas.drawOval(RectF(mbX - 8f, mbY + 12f, mbX + 20f, mbY + 24f), neonPaint)
            neonPaint.color = Color.parseColor("#78350F")
            canvas.drawRect(mbX - 3.5f, mbY, mbX + 3.5f, mbY + 19f, neonPaint)
            neonPaint.color = when {
                house.mailboxOpen -> Color.parseColor("#10B981")
                house.isSubscriber -> Color.parseColor("#EF4444")
                else -> Color.parseColor("#475569")
            }
            canvas.drawRoundRect(RectF(mbX - 17f, mbY - 14f, mbX + 17f, mbY + 7f), 7f, 7f, neonPaint)
            neonPaint.color = Color.parseColor("#44FFFFFF")
            canvas.drawRoundRect(RectF(mbX - 13f, mbY - 12f, mbX + 13f, mbY - 6f), 3f, 3f, neonPaint)
            if (house.mailboxOpen) {
                neonPaint.color = Color.parseColor("#FACC15")
                canvas.drawRect(mbX + 14f, mbY - 24f, mbX + 18f, mbY - 4f, neonPaint)
                canvas.drawRect(mbX + 14f, mbY - 24f, mbX + 26f, mbY - 17f, neonPaint)
            }
            if (house.isSubscriber && !house.delivered) {
                // Compute sweet-spot throw alignment window: when mailbox is right in front of throw arc, pulse bright emerald!
                val flightSec = ((prBikeX * w - mbX) / 680f).coerceIn(0.15f, 0.70f)
                val targetYNow = bikeScreenY - 10f - 92f * flightSec
                val inSweetSpot = running && abs(mbY - targetYNow) < 46f
                strokePaint.color = if (inSweetSpot) Color.parseColor("#34D399") else Color.parseColor("#FACC15")
                strokePaint.strokeWidth = if (inSweetSpot) 4.5f else 3f
                canvas.drawCircle(mbX, mbY - 3f, (if (inSweetSpot) 27f else 23f) + sin(worldTime * 7.5).toFloat() * 4f, strokePaint)
                if (inSweetSpot) {
                    // Crisp subtle dashed aim guide from satchel to sweet-spot mailbox!
                    strokePaint.color = Color.parseColor("#6634D399")
                    strokePaint.strokeWidth = 2.5f
                    val startAx = prBikeX * w - 22f
                    val startAy = bikeScreenY - 10f
                    for (seg in 0..5) {
                        val t0 = seg / 6f
                        val t1 = (seg + 0.55f) / 6f
                        canvas.drawLine(
                            startAx + (mbX - startAx) * t0,
                            startAy + (mbY - startAy) * t0,
                            startAx + (mbX - startAx) * t1,
                            startAy + (mbY - startAy) * t1,
                            strokePaint
                        )
                    }
                }
            }

            // Classic red fire hydrant near curb every 3rd house!
            if (house.index % 3 == 1) {
                val hydX = sidewalkRight - 8f
                val hydY = hy - 96f
                neonPaint.color = Color.parseColor("#44000000")
                canvas.drawCircle(hydX + 4f, hydY + 4f, 9f, neonPaint)
                neonPaint.color = Color.parseColor("#DC2626")
                canvas.drawCircle(hydX, hydY, 8.5f, neonPaint)
                neonPaint.color = Color.parseColor("#FCA5A5")
                canvas.drawCircle(hydX - 2f, hydY - 2f, 3f, neonPaint)
            }

            // Leafy shade tree on right verge
            val treeX = roadRight + (w - roadRight) * 0.56f
            val treeY = hy - 40f
            val sway = sin(worldTime * 2.2 + house.index).toFloat() * 3f
            neonPaint.color = Color.parseColor("#3B000000")
            canvas.drawCircle(treeX + shadowDx * 0.9f, treeY + shadowDy * 0.9f, 36f, neonPaint)
            neonPaint.color = Color.parseColor("#15803D")
            canvas.drawCircle(treeX + sway, treeY, 34f, neonPaint)
            neonPaint.color = Color.parseColor("#22C55E")
            canvas.drawCircle(treeX - 10f + sway, treeY - 8f, 22f, neonPaint)
            neonPaint.color = Color.parseColor("#4ADE80")
            canvas.drawCircle(treeX - 14f + sway, treeY - 12f, 11f, neonPaint)
        }

        // ==================== 4. ROAD HAZARDS & GLOWING NEWSPAPER BUNDLES ====================
        for (hz in prHazards) {
            val hy = bikeScreenY - (hz.worldY - prScrollY)
            if (hy < -90f || hy > h + 90f) continue
            val hx = hz.xFrac * w
            when (hz.kind) {
                0 -> {
                    neonPaint.color = Color.parseColor("#0F172A")
                    canvas.drawRoundRect(RectF(hx - 20f, hy - 14f, hx + 20f, hy + 14f), 4f, 4f, neonPaint)
                    strokePaint.color = Color.parseColor("#64748B")
                    strokePaint.strokeWidth = 3f
                    for (g in -12..12 step 8) canvas.drawLine(hx + g, hy - 11f, hx + g, hy + 11f, strokePaint)
                }
                1 -> {
                    neonPaint.color = Color.parseColor("#44000000")
                    canvas.drawCircle(hx + 6f, hy + 6f, 18f, neonPaint)
                    neonPaint.color = if (hz.knocked) Color.parseColor("#64748B") else Color.parseColor("#CBD5E1")
                    canvas.drawCircle(hx, hy, if (hz.knocked) 14f else 18f, neonPaint)
                    strokePaint.color = Color.parseColor("#475569")
                    strokePaint.strokeWidth = 3f
                    canvas.drawCircle(hx, hy, 12f, strokePaint)
                    neonPaint.color = Color.parseColor("#F8FAFC")
                    canvas.drawRect(hx - 5f, hy - 2f, hx + 5f, hy + 2f, neonPaint)
                }
                3 -> {
                    // Multi-colored retro parked cars (cobalt, crimson, mint, cream, coral)
                    val carColors = arrayOf(
                        "#0284C7" to "#38BDF8",
                        "#B91C1C" to "#F87171",
                        "#047857" to "#34D399",
                        "#B45309" to "#FBBF24",
                        "#6D28D9" to "#A78BFA"
                    )
                    val (bodyHex, roofHex) = carColors[(hz.worldY.toInt().ushr(4)) % carColors.size]
                    neonPaint.color = Color.parseColor("#4D000000")
                    canvas.drawRoundRect(RectF(hx - 24f, hy - 40f, hx + 36f, hy + 52f), 16f, 16f, neonPaint)
                    neonPaint.color = Color.parseColor(bodyHex)
                    canvas.drawRoundRect(RectF(hx - 28f, hy - 46f, hx + 28f, hy + 46f), 15f, 15f, neonPaint)
                    neonPaint.color = Color.parseColor(roofHex)
                    canvas.drawRoundRect(RectF(hx - 22f, hy - 28f, hx + 22f, hy + 26f), 10f, 10f, neonPaint)
                    neonPaint.color = Color.parseColor("#BAE6FD")
                    canvas.drawRoundRect(RectF(hx - 19f, hy - 22f, hx + 19f, hy - 6f), 6f, 6f, neonPaint)
                    canvas.drawRoundRect(RectF(hx - 17f, hy + 10f, hx + 17f, hy + 22f), 5f, 5f, neonPaint)
                    neonPaint.color = Color.parseColor("#FEF08A")
                    canvas.drawCircle(hx - 16f, hy - 40f, 4.5f, neonPaint)
                    canvas.drawCircle(hx + 16f, hy - 40f, 4.5f, neonPaint)
                    neonPaint.color = Color.parseColor("#EF4444")
                    canvas.drawCircle(hx - 16f, hy + 40f, 4.5f, neonPaint)
                    canvas.drawCircle(hx + 16f, hy + 40f, 4.5f, neonPaint)
                }
                4 -> {
                    neonPaint.color = Color.parseColor("#44000000")
                    canvas.drawOval(RectF(hx - 14f, hy + 8f, hx + 22f, hy + 22f), neonPaint)
                    neonPaint.color = Color.parseColor("#F97316")
                    hillPath.reset()
                    hillPath.moveTo(hx, hy - 20f); hillPath.lineTo(hx - 16f, hy + 16f); hillPath.lineTo(hx + 16f, hy + 16f); hillPath.close()
                    canvas.drawPath(hillPath, neonPaint)
                    neonPaint.color = Color.WHITE
                    canvas.drawRect(hx - 8f, hy - 2f, hx + 8f, hy + 5f, neonPaint)
                }
                5 -> {
                    val pulse = sin(worldTime * 7.0).toFloat() * 4f
                    neonPaint.color = Color.parseColor("#55FACC15")
                    canvas.drawCircle(hx, hy, 30f + pulse, neonPaint)
                    neonPaint.color = Color.parseColor("#F8FAFC")
                    canvas.drawRoundRect(RectF(hx - 19f, hy - 13f, hx + 19f, hy + 13f), 5f, 5f, neonPaint)
                    strokePaint.color = Color.parseColor("#DC2626")
                    strokePaint.strokeWidth = 3f
                    canvas.drawLine(hx, hy - 13f, hx, hy + 13f, strokePaint)
                }
            }
        }

        // ==================== 5. TRUE 3D PARABOLIC FLYING NEWSPAPERS ====================
        for (p in prPapersFlying) {
            val progress = (1f - (p.life / 1.35f)).coerceIn(0f, 1f)
            val arcLift = sin(PI * progress).toFloat() * 42f
            val scale = 1.0f + sin(PI * progress).toFloat() * 0.42f

            neonPaint.color = Color.parseColor("#44000000")
            canvas.drawOval(RectF(p.x - 14f, p.y + 8f, p.x + 14f, p.y + 18f), neonPaint)

            canvas.save()
            canvas.translate(p.x, p.y - arcLift)
            canvas.scale(scale, scale)
            canvas.rotate(p.spin)
            neonPaint.color = Color.WHITE
            canvas.drawRoundRect(RectF(-16f, -6f, 16f, 6f), 4f, 4f, neonPaint)
            neonPaint.color = Color.parseColor("#EF4444")
            canvas.drawRect(-3f, -6f, 3f, 6f, neonPaint)
            canvas.restore()
        }

        // ==================== 6. CHASING NEIGHBORHOOD DOG ====================
        val bikeX = prBikeX * w
        if (prDogActive) {
            val dogY = bikeScreenY + 46f + prDogDistance * 130f
            val dogX = bikeX + sin(worldTime * 13.0).toFloat() * 14f
            val stride = sin(worldTime * 22.0).toFloat() * 8f

            neonPaint.color = Color.parseColor("#44000000")
            canvas.drawOval(RectF(dogX - 18f, dogY - 14f, dogX + 24f, dogY + 28f), neonPaint)
            strokePaint.color = Color.parseColor("#FB923C")
            strokePaint.strokeWidth = 3f
            canvas.drawCircle(dogX, dogY, 28f + sin(worldTime * 10.0).toFloat() * 4f, strokePaint)
            neonPaint.color = Color.parseColor("#78350F")
            canvas.drawCircle(dogX - 12f, dogY - 14f + stride, 5f, neonPaint)
            canvas.drawCircle(dogX + 12f, dogY - 14f - stride, 5f, neonPaint)
            neonPaint.color = Color.parseColor("#B45309")
            canvas.drawOval(RectF(dogX - 18f, dogY - 24f, dogX + 18f, dogY + 24f), neonPaint)
            neonPaint.color = Color.parseColor("#78350F")
            canvas.drawCircle(dogX, dogY - 24f, 14f, neonPaint)
            canvas.drawOval(RectF(dogX - 20f, dogY - 28f, dogX - 10f, dogY - 12f), neonPaint)
            canvas.drawOval(RectF(dogX + 10f, dogY - 28f, dogX + 20f, dogY - 12f), neonPaint)
            strokePaint.color = Color.parseColor("#B45309")
            strokePaint.strokeWidth = 5f
            canvas.drawLine(dogX, dogY + 20f, dogX + sin(worldTime * 24.0).toFloat() * 14f, dogY + 36f, strokePaint)
            pillTextPaint.textSize = 15f
            pillTextPaint.color = Color.parseColor("#FEF08A")
            canvas.drawText("WOOF!", dogX + 48f, dogY - 18f, pillTextPaint)
        }

        // ==================== 7. EXPRESSIVE BANKING / WOBBLING / TIPPING CYCLIST ====================
        if (prCrashInvuln <= 0f || prTippedTimer > 0f || ((worldTime * 14f).toInt() % 2 == 0)) {
            val pedalPhase = sin(worldTime * (inputCadence.coerceAtLeast(28) * 0.22)).toFloat()
            val hillLiftY = prSmoothElev * 11f
            val bikeDrawY = bikeScreenY - hillLiftY

            // Instability wobble when stalling on a steep climb, or dramatic sideways tip-over!
            val wobbleDeg = if (prBalance < 0.78f) {
                sin(prWobblePhase) * ((0.78f - prBalance) / 0.78f) * 26f
            } else 0f
            val tipDeg = if (prTippedTimer > 0f) {
                val t = (prTippedTimer / 1.15f).coerceIn(0f, 1f)
                64f * sin(PI * t).toFloat()
            } else 0f
            val wobbleDx = if (prBalance < 0.78f) sin(prWobblePhase) * ((0.78f - prBalance) * 14f) else 0f

            if (prDownhillBoostTimer > 0f || (prDogActive && inputCadence >= prDifficulty.dogEscapeRpm)) {
                strokePaint.color = Color.parseColor("#66E0F2FE")
                strokePaint.strokeWidth = 3f
                for (i in 0..3) {
                    val sx = bikeX - 42f + i * 28f
                    val sy2 = bikeDrawY + 36f + ((worldTime * 420f + i * 35f) % 64f)
                    canvas.drawLine(sx, sy2, sx, sy2 + 26f, strokePaint)
                }
            }

            neonPaint.color = Color.parseColor("#55000000")
            canvas.drawOval(
                RectF(bikeX + wobbleDx - 22f + hillLiftY * 0.5f, bikeScreenY - 20f + hillLiftY * 0.4f, bikeX + wobbleDx + 30f + hillLiftY * 0.6f, bikeScreenY + 46f + hillLiftY * 0.4f),
                neonPaint
            )

            canvas.save()
            canvas.translate(bikeX + wobbleDx, bikeDrawY)
            canvas.rotate(prBikeBankDeg + wobbleDeg + tipDeg)

            neonPaint.color = Color.parseColor("#0F172A")
            canvas.drawRoundRect(RectF(-8f, -45f, 8f, 45f), 6f, 6f, neonPaint)
            neonPaint.color = Color.parseColor("#EF4444")
            canvas.drawRoundRect(RectF(-4f, -29f, 4f, 27f), 3f, 3f, neonPaint)
            neonPaint.color = Color.parseColor("#F8FAFC")
            canvas.drawCircle(-14f, 8f + pedalPhase * 10f, 6.5f, neonPaint)
            canvas.drawCircle(14f, 8f - pedalPhase * 10f, 6.5f, neonPaint)
            strokePaint.color = Color.parseColor("#E2E8F0")
            strokePaint.strokeWidth = 6f
            canvas.drawLine(-29f, -18f, 29f, -18f, strokePaint)
            neonPaint.color = Color.parseColor("#0F172A")
            canvas.drawRoundRect(RectF(-32f, -22f, -22f, -14f), 3f, 3f, neonPaint)
            canvas.drawRoundRect(RectF(22f, -22f, 32f, -14f), 3f, 3f, neonPaint)
            neonPaint.color = Color.parseColor("#2563EB")
            canvas.drawOval(RectF(-24f, -12f, 24f, 18f), neonPaint)
            strokePaint.color = Color.WHITE
            strokePaint.strokeWidth = 2.5f
            canvas.drawOval(RectF(-24f, -12f, 24f, 18f), strokePaint)
            neonPaint.color = Color.parseColor("#DC2626")
            canvas.drawCircle(0f, -4f, 15f, neonPaint)
            canvas.drawRoundRect(RectF(-10f, -25f, 10f, -12f), 5f, 5f, neonPaint)
            neonPaint.color = Color.parseColor("#FEF3C7")
            canvas.drawRoundRect(RectF(-30f, -4f, -12f, 20f), 5f, 5f, neonPaint)
            strokePaint.color = Color.parseColor("#B45309")
            strokePaint.strokeWidth = 2.5f
            canvas.drawRoundRect(RectF(-30f, -4f, -12f, 20f), 5f, 5f, strokePaint)
            canvas.restore()
        }

        // Gentle drifting cloud shadows gliding diagonally across the sunny neighborhood!
        neonPaint.color = Color.argb(18, 15, 23, 42)
        for (c in 0..1) {
            val cx = ((worldTime * 34f + c * 680f) % (w + 460f)) - 230f
            val cy = ((prScrollY * 0.25f + c * 420f) % (h + 360f)) - 180f
            canvas.drawOval(RectF(cx - 190f, cy - 72f, cx + 190f, cy + 72f), neonPaint)
        }

        // Subtle endless golden-hour / twilight ambient tint over world (keeps HUD crisp above!)
        if (goldenGlow > 0.02f) {
            neonPaint.color = Color.argb((goldenGlow * 30f).toInt().coerceIn(0, 34), 251, 146, 60)
            canvas.drawRect(0f, 0f, w, h, neonPaint)
        } else if (twilightShade > 0.02f) {
            neonPaint.color = Color.argb((twilightShade * 54f).toInt().coerceIn(0, 58), 15, 23, 52)
            canvas.drawRect(0f, 0f, w, h, neonPaint)
        }

        // ==================== 8. SPARKS & FLOATING WORLD SCORE POPUPS ====================
        for (sp in sparks) {
            neonPaint.color = sp.colorInt
            neonPaint.alpha = ((sp.life / 0.45f) * 255).toInt().coerceIn(0, 255)
            canvas.drawCircle(sp.x, sp.y, 5f, neonPaint)
        }
        neonPaint.alpha = 255

        for (pop in prPopups) {
            val alpha = ((pop.life / 0.95f) * 255).toInt().coerceIn(0, 255)
            pillTextPaint.textSize = 18.5f
            pillTextPaint.color = Color.argb(alpha, 15, 23, 42)
            canvas.drawText(pop.text, pop.x + 2f, pop.y + 2f, pillTextPaint)
            pillTextPaint.color = Color.argb(alpha, Color.red(pop.colorInt), Color.green(pop.colorInt), Color.blue(pop.colorInt))
            canvas.drawText(pop.text, pop.x, pop.y, pillTextPaint)
        }

        // ==================== 9. ENDLESS HUD BAR + LEAN/AIR-THROW PILL + STREAK BAR ====================
        neonPaint.color = Color.parseColor("#EB0F172A")
        canvas.drawRoundRect(RectF(16f, 12f, w - 16f, 64f), 14f, 14f, neonPaint)

        val routeMiles = String.format("%.2f mi", prScrollY / 2600f)
        subTextPaint.textAlign = Paint.Align.LEFT
        subTextPaint.textSize = 18.5f
        subTextPaint.color = Color.parseColor("#FACC15")
        canvas.drawText("${paperDistrictName(prScrollY)}  •  $routeMiles", 30f, 45f, subTextPaint)

        subTextPaint.color = Color.parseColor("#38BDF8")
        canvas.drawText("DELIVERED: $prDeliveredTotal", 308f, 45f, subTextPaint)

        subTextPaint.color = if (prPapers <= 2) Color.parseColor("#F87171") else Color.WHITE
        canvas.drawText("PAPERS: $prPapers", 464f, 45f, subTextPaint)

        // Zero-Preview Lean Steering & Air-Throw Pill (shown when Lean Steer is active!)
        if (prLeanEnabled) {
            val lbL = 602f
            val lbR = 790f
            val lbMid = (lbL + lbR) / 2f
            val flash = prAirThrowFlashTimer > 0f
            neonPaint.color = if (flash) Color.parseColor("#0C4A6E") else Color.parseColor("#1E293B")
            canvas.drawRoundRect(RectF(lbL, 22f, lbR, 54f), 16f, 16f, neonPaint)
            strokePaint.color = when {
                flash -> Color.parseColor("#38BDF8")
                prLeanLocked -> Color.parseColor("#10B981")
                else -> Color.parseColor("#F59E0B")
            }
            strokePaint.strokeWidth = 2.5f
            canvas.drawRoundRect(RectF(lbL, 22f, lbR, 54f), 16f, 16f, strokePaint)
            if (flash) {
                pillTextPaint.textSize = 14f
                pillTextPaint.color = Color.parseColor("#7DD3FC")
                canvas.drawText("AIR THROW!", lbMid, 43f, pillTextPaint)
            } else {
                neonPaint.color = Color.parseColor("#475569")
                canvas.drawRect(lbL + 16f, 36f, lbR - 16f, 40f, neonPaint)
                canvas.drawRect(lbMid - 1.5f, 30f, lbMid + 1.5f, 46f, neonPaint)
                val dotX = lbMid + prLeanValue.coerceIn(-1f, 1f) * ((lbR - lbL) * 0.38f)
                neonPaint.color = if (prLeanLocked) Color.parseColor("#34D399") else Color.parseColor("#FBBF24")
                canvas.drawCircle(dotX, 38f, 8.5f, neonPaint)
            }
        }

        // Next 10-Delivery Bonus Progress Bar on right of HUD
        val rpL = w - 234f
        val rpR = w - 30f
        pillTextPaint.textSize = 11.5f
        pillTextPaint.color = Color.parseColor("#94A3B8")
        canvas.drawText("BONUS $prStreakToBonus/10", (rpL + rpR) / 2f, 28f, pillTextPaint)
        neonPaint.color = Color.parseColor("#1E293B")
        canvas.drawRoundRect(RectF(rpL, 35f, rpR, 50f), 7f, 7f, neonPaint)
        neonPaint.color = Color.parseColor("#22C55E")
        val streakFrac = (prStreakToBonus / 10f).coerceIn(0.04f, 1f)
        canvas.drawRoundRect(RectF(rpL, 35f, rpL + (rpR - rpL) * streakFrac, 50f), 7f, 7f, neonPaint)

        // ==================== 10. LIVE CLIMB EFFORT GAUGE & HILL PROFILE / DOG CHASE BANNER ====================
        val bannerCx = roadMidX
        val curHill = activePaperHill(prScrollY)
        val nextHill = upcomingPaperHill(prScrollY, lookahead = 680f)
        val climbingNow = curHill != null && paperHillSlope(prScrollY) > 0.06f

        if (running) {
            if (prDogActive) {
                val bW = 470f
                val bL = (bannerCx - bW / 2f).coerceIn(24f, w - bW - 24f)
                neonPaint.color = Color.parseColor("#F5431407")
                canvas.drawRoundRect(RectF(bL, 74f, bL + bW, 134f), 14f, 14f, neonPaint)
                strokePaint.color = Color.parseColor("#FB923C")
                strokePaint.strokeWidth = 3f
                canvas.drawRoundRect(RectF(bL, 74f, bL + bW, 134f), 14f, 14f, strokePaint)
                pillTextPaint.textSize = 16f
                pillTextPaint.color = Color.parseColor("#FEF08A")
                canvas.drawText("DOG CHASE! SPRINT ${prDifficulty.dogEscapeRpm}+ RPM (Now: $inputCadence)", bL + bW / 2f, 100f, pillTextPaint)
                neonPaint.color = Color.parseColor("#1E293B")
                canvas.drawRoundRect(RectF(bL + 28f, 111f, bL + bW - 28f, 124f), 6f, 6f, neonPaint)
                neonPaint.color = Color.parseColor("#22C55E")
                canvas.drawRoundRect(RectF(bL + 28f, 111f, bL + 28f + (bW - 56f) * prDogDistance.coerceIn(0f, 1f), 124f), 6f, 6f, neonPaint)
            } else if (climbingNow && curHill != null) {
                val showBalance = prBalance < 0.88f
                val cardW = 540f
                val cardH = if (showBalance) 118f else 88f
                val cardL = (bannerCx - cardW / 2f).coerceIn(24f, w - cardW - 24f)
                val cardT = 74f
                val effortFrac = (prClimbEffort / 1.25f).coerceIn(0.03f, 1f)
                val effortColor = when {
                    prBalance < 0.72f || prClimbEffort < 0.48f -> Color.parseColor("#EF4444")
                    prClimbEffort < 0.84f -> Color.parseColor("#F59E0B")
                    prClimbEffort < 1.08f -> Color.parseColor("#10B981")
                    else -> Color.parseColor("#38BDF8")
                }
                val effortStatus = when {
                    prBalance < 0.72f -> "STALLING! CRANK RES + PEDAL!"
                    prClimbEffort < 0.48f -> "TOO LIGHT — CRANK RES!"
                    prClimbEffort < 0.84f -> "BOGGING DOWN — ADD RES"
                    prClimbEffort < 1.08f -> "CLIMBING STRONG!"
                    else -> "POWER SURGE!"
                }
                val liveGradePct = (paperHillSlope(prScrollY) * curHill.maxGradePct).roundToInt().coerceIn(2, curHill.maxGradePct)

                neonPaint.color = Color.parseColor("#EE0F172A")
                canvas.drawRoundRect(RectF(cardL, cardT, cardL + cardW, cardT + cardH), 15f, 15f, neonPaint)
                strokePaint.color = effortColor
                strokePaint.strokeWidth = if (showBalance) 3.5f else 2.5f
                canvas.drawRoundRect(RectF(cardL, cardT, cardL + cardW, cardT + cardH), 15f, 15f, strokePaint)

                // Top header inside Effort Card
                subTextPaint.textAlign = Paint.Align.LEFT
                subTextPaint.textSize = 15.5f
                subTextPaint.color = Color.WHITE
                canvas.drawText("${curHill.name}  •  +$liveGradePct% GRADE", cardL + 16f, cardT + 25f, subTextPaint)

                subTextPaint.textAlign = Paint.Align.RIGHT
                subTextPaint.color = if (inputResistance >= curHill.targetRes) Color.parseColor("#4ADE80") else Color.parseColor("#FACC15")
                canvas.drawText("RES ${curHill.targetRes}+ (You: $inputResistance) • $inputCadence RPM", cardL + cardW - 16f, cardT + 25f, subTextPaint)

                // Live Climb Effort Bar (left 68% of card)
                val barL = cardL + 16f
                val barR = cardL + cardW - 144f
                val barT = cardT + 38f
                val barB = cardT + 60f
                neonPaint.color = Color.parseColor("#1E293B")
                canvas.drawRoundRect(RectF(barL, barT, barR, barB), 8f, 8f, neonPaint)
                neonPaint.color = effortColor
                canvas.drawRoundRect(RectF(barL, barT, barL + (barR - barL) * effortFrac, barB), 8f, 8f, neonPaint)
                // Crisp Target Effort Notch at 1.0 / 1.25 = 80%
                val targetNotchX = barL + (barR - barL) * 0.80f
                neonPaint.color = Color.WHITE
                canvas.drawRect(targetNotchX - 2f, barT - 3f, targetNotchX + 2f, barB + 3f, neonPaint)

                subTextPaint.textAlign = Paint.Align.LEFT
                subTextPaint.textSize = 13.5f
                subTextPaint.color = effortColor
                canvas.drawText(effortStatus, barL, cardT + 77f, subTextPaint)

                // Mini Hill Elevation Silhouette on right side of card
                val profL = barR + 16f
                val profR = cardL + cardW - 16f
                val profB = cardT + 76f
                val profH = 38f
                hillPath.reset()
                hillPath.moveTo(profL, profB)
                for (stepI in 0..20) {
                    val u = stepI / 20f
                    val bell = (0.5 * (1.0 - cos(2.0 * PI * u))).toFloat()
                    hillPath.lineTo(profL + (profR - profL) * u, profB - bell * profH)
                }
                hillPath.lineTo(profR, profB)
                hillPath.close()
                neonPaint.color = Color.parseColor("#334155")
                canvas.drawPath(hillPath, neonPaint)
                strokePaint.color = Color.parseColor("#94A3B8")
                strokePaint.strokeWidth = 2f
                canvas.drawPath(hillPath, strokePaint)

                val hillU = ((prScrollY - curHill.startY) / (curHill.endY - curHill.startY).coerceAtLeast(1f)).coerceIn(0f, 1f)
                val dotElev = (0.5 * (1.0 - cos(2.0 * PI * hillU))).toFloat()
                neonPaint.color = effortColor
                canvas.drawCircle(profL + (profR - profL) * hillU, profB - dotElev * profH, 5.5f, neonPaint)

                // Balance / Tip-Over Warning Bar (only when losing stability!)
                if (showBalance) {
                    val balT = cardT + 88f
                    val balB = cardT + 104f
                    neonPaint.color = Color.parseColor("#450A0A")
                    canvas.drawRoundRect(RectF(barL, balT, cardL + cardW - 16f, balB), 6f, 6f, neonPaint)
                    neonPaint.color = Color.parseColor("#EF4444")
                    canvas.drawRoundRect(
                        RectF(barL, balT, barL + (cardL + cardW - 16f - barL) * prBalance.coerceIn(0.02f, 1f), balB),
                        6f,
                        6f,
                        neonPaint
                    )
                    pillTextPaint.textSize = 11.5f
                    pillTextPaint.color = Color.WHITE
                    canvas.drawText("BIKE BALANCE — DON'T TIP OVER!", cardL + cardW / 2f, balB - 3f, pillTextPaint)
                }
            } else if (nextHill != null) {
                val distUnits = (nextHill.startY - prScrollY).coerceAtLeast(0f)
                val etaSec = (distUnits / 192f).roundToInt().coerceIn(1, 5)
                val bW = 470f
                val bL = (bannerCx - bW / 2f).coerceIn(24f, w - bW - 24f)
                neonPaint.color = Color.parseColor("#DD0F172A")
                canvas.drawRoundRect(RectF(bL, 74f, bL + bW, 114f), 12f, 12f, neonPaint)
                strokePaint.color = Color.parseColor("#38BDF8")
                strokePaint.strokeWidth = 2f
                canvas.drawRoundRect(RectF(bL, 74f, bL + bW, 114f), 12f, 12f, strokePaint)
                pillTextPaint.textSize = 14.5f
                pillTextPaint.color = Color.parseColor("#7DD3FC")
                canvas.drawText("CLIMB IN ${etaSec}s: ${nextHill.name} (+${nextHill.maxGradePct}% • CRANK RES ${nextHill.targetRes}+)", bL + bW / 2f, 100f, pillTextPaint)
            }
        }

        // Tactile Big Red THROW Button in bottom-right corner
        val tbL = w - 196f
        val tbT = h - 116f
        val tbR = w - 22f
        val tbB = h - 22f
        neonPaint.color = if (prPapers > 0) Color.parseColor("#DC2626") else Color.parseColor("#475569")
        canvas.drawRoundRect(RectF(tbL, tbT, tbR, tbB), 22f, 22f, neonPaint)
        strokePaint.color = Color.WHITE
        strokePaint.strokeWidth = 3.5f
        canvas.drawRoundRect(RectF(tbL, tbT, tbR, tbB), 22f, 22f, strokePaint)
        pillTextPaint.textSize = 22f
        pillTextPaint.color = Color.WHITE
        canvas.drawText("THROW", (tbL + tbR) / 2f, tbT + 46f, pillTextPaint)
        pillTextPaint.textSize = 14f
        pillTextPaint.color = Color.parseColor("#FEE2E2")
        canvas.drawText("($prPapers left)", (tbL + tbR) / 2f, tbT + 72f, pillTextPaint)

        // Feedback callout popup (positioned neatly below Effort Card when climbing!)
        if (prFeedbackTimer > 0f && running) {
            val fW = 480f
            val fL = (bannerCx - fW / 2f).coerceIn(24f, w - fW - 24f)
            val fy = if (climbingNow || prDogActive) h * 0.30f else h * 0.22f
            neonPaint.color = Color.parseColor("#F50F172A")
            canvas.drawRoundRect(RectF(fL, fy - 30f, fL + fW, fy + 16f), 14f, 14f, neonPaint)
            strokePaint.color = prFeedbackColor
            strokePaint.strokeWidth = 2.5f
            canvas.drawRoundRect(RectF(fL, fy - 30f, fL + fW, fy + 16f), 14f, 14f, strokePaint)
            subTextPaint.textAlign = Paint.Align.CENTER
            subTextPaint.textSize = 19.5f
            subTextPaint.color = prFeedbackColor
            canvas.drawText(prFeedbackText, fL + fW / 2f, fy, subTextPaint)
        }

        // Reset shared paints cleanly
        subTextPaint.textAlign = Paint.Align.CENTER
        subTextPaint.textSize = 23f
        subTextPaint.color = Color.parseColor("#CBD5E1")
        pillTextPaint.color = Color.WHITE
        pillTextPaint.textSize = 18f
    }
}
