package com.cyclestudio.app.ui

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.cyclestudio.app.camera.CameraCaptureDialog
import com.cyclestudio.app.camera.PhotoCardGenerator
import com.cyclestudio.app.data.RideMode
import com.cyclestudio.app.music.WorkoutRadioPlayer
import com.cyclestudio.app.sensor.TelemetrySnapshot
import com.cyclestudio.app.service.RideSessionManager
import java.io.File
import kotlin.math.roundToInt

class ArcadePane(context: Context) : LinearLayout(context) {

    private var selectedGame = ArcadeGameType.PAPER_ROUTE
    private var gpDurationSec = 120 // 120 = 2-Min Sprint, 300 = 5-Min Grand Prix
    private var brDurationSec = 600 // 300=5m, 600=10m, 900=15m, 1800=30m
    private var brDifficulty = BeatDifficulty.NORMAL
    private var prDifficulty = PaperDifficulty.NORMAL
    private lateinit var gameView: ArcadeGameView
    private val scoreTv: TextView
    private val comboTv: TextView
    private lateinit var livesTv: TextView
    private val speedMilesTv: TextView
    private var lastSpeedMilesText = ""
    private val controlsHintTv: TextView
    private lateinit var panelHeaderTv: TextView
    private lateinit var gpModeToggleRow: LinearLayout
    private lateinit var gp2MinBtn: Button
    private lateinit var gp5MinBtn: Button
    private lateinit var brOptionsBox: LinearLayout
    private lateinit var prOptionsBox: LinearLayout
    private lateinit var sensCard: LinearLayout
    private val highScoresBox: LinearLayout
    private lateinit var startStopBtn: Button
    private var playing = false

    init {
        orientation = LinearLayout.VERTICAL
        layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)

        val topBar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = 12 }
        }

        val gameButtons = mutableMapOf<ArcadeGameType, Button>()
        val accents = mapOf(
            ArcadeGameType.PAPER_ROUTE to ("#16A34A" to "#4ADE80"),
            ArcadeGameType.BEAT_RIDER to ("#DB2777" to "#F472B6"),
            ArcadeGameType.GRAND_PRIX to ("#7C3AED" to "#A78BFA"),
            ArcadeGameType.POWER_BREAKER to ("#EA580C" to "#FB923C"),
            ArcadeGameType.MONSTER_REEL to ("#0891B2" to "#22D3EE"),
            ArcadeGameType.NEON_HIGHWAY to ("#0284C7" to "#38BDF8"),
            ArcadeGameType.HILL_DASH to ("#059669" to "#10B981")
        )

        controlsHintTv = UiKit.makeLabel(context, selectedGame.controlsHint, 12.5f, UiKit.TEXT_DIM)

        fun selectGame(type: ArcadeGameType) {
            if (playing) {
                gameView.stopGame(saveScore = true)
                playing = false
                startStopBtn.background = UiKit.pillDrawable("#059669", "#10B981")
            }
            startStopBtn.text = when (type) {
                ArcadeGameType.BEAT_RIDER -> "Start Ride"
                ArcadeGameType.GRAND_PRIX -> "Start Race"
                ArcadeGameType.PAPER_ROUTE -> "Start Route"
                else -> "Start Game"
            }
            selectedGame = type
            for ((g, btn) in gameButtons) {
                val (fill, stroke) = accents[g]!!
                btn.background = if (g == type) UiKit.pillDrawable(fill, stroke) else UiKit.pillDrawable(UiKit.BG_CARD, UiKit.BORDER_SUBTLE)
            }
            controlsHintTv.text = type.controlsHint
            livesTv.text = when (type) {
                ArcadeGameType.BEAT_RIDER -> "${brDurationSec / 60}m • ${brDifficulty.label}"
                ArcadeGameType.GRAND_PRIX -> if (gpDurationSec >= 240) "5-MIN GP" else "2-MIN GP"
                ArcadeGameType.HILL_DASH -> "ENDLESS"
                ArcadeGameType.MONSTER_REEL -> "LINES: 3"
                else -> "LIVES: 3"
            }
            panelHeaderTv.text = when (type) {
                ArcadeGameType.PAPER_ROUTE -> "PAPER ROUTE"
                ArcadeGameType.BEAT_RIDER -> "BEAT RIDER LEVEL"
                ArcadeGameType.GRAND_PRIX -> "GRAND PRIX GRID"
                ArcadeGameType.MONSTER_REEL -> "FAMILY TROPHY CASE"
                else -> "FAMILY HIGH SCORES"
            }
            gpModeToggleRow.visibility = if (type == ArcadeGameType.GRAND_PRIX) View.VISIBLE else View.GONE
            brOptionsBox.visibility = if (type == ArcadeGameType.BEAT_RIDER) View.VISIBLE else View.GONE
            prOptionsBox.visibility = if (type == ArcadeGameType.PAPER_ROUTE) View.VISIBLE else View.GONE
            // Hide relative Knob Sensitivity slider for games using fixed physical resistance (Beat Rider / Paper Route)
            sensCard.visibility = if (type == ArcadeGameType.BEAT_RIDER || type == ArcadeGameType.PAPER_ROUTE) View.GONE else View.VISIBLE
            if (type == ArcadeGameType.GRAND_PRIX) loadGrandPrixGrid()
            if (type == ArcadeGameType.BEAT_RIDER) gameView.configureBeatRider(brDurationSec, brDifficulty)
            if (type == ArcadeGameType.PAPER_ROUTE) gameView.configurePaperRoute(prDifficulty)
            gameView.previewGame(type)
            refreshHighScores()
        }

        val gameScroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            layoutParams = LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = 8 }
        }
        val gamePillRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        for (type in ArcadeGameType.entries) {
            val shortLabel = when (type) {
                ArcadeGameType.PAPER_ROUTE -> "Paper Route"
                ArcadeGameType.BEAT_RIDER -> "Beat Rider"
                ArcadeGameType.GRAND_PRIX -> "Grand Prix"
                ArcadeGameType.POWER_BREAKER -> "Power Breaker"
                ArcadeGameType.MONSTER_REEL -> "Monster Reel"
                ArcadeGameType.NEON_HIGHWAY -> "Neon Highway"
                ArcadeGameType.HILL_DASH -> "Hill Dash"
            }
            val (fill, stroke) = accents[type]!!
            val b = UiKit.makeButton(
                context,
                shortLabel,
                if (type == selectedGame) fill else UiKit.BG_CARD,
                if (type == selectedGame) stroke else UiKit.BORDER_SUBTLE,
                "#FFFFFF",
                12f,
                11,
                9
            ) { selectGame(type) }.apply {
                layoutParams = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { rightMargin = 6 }
            }
            gameButtons[type] = b
            gamePillRow.addView(b)
        }
        gameScroll.addView(gamePillRow)
        topBar.addView(gameScroll)

        scoreTv = UiKit.makeLabel(context, "SCORE 0", 18f, "#FACC15", bold = true).apply {
            fontFeatureSettings = "tnum"
            setPadding(8, 0, 6, 0)
        }
        comboTv = UiKit.makeLabel(context, "x1", 15f, "#38BDF8", bold = true).apply { setPadding(3, 0, 6, 0) }
        livesTv = UiKit.makeLabel(context, "LIVES: 3", 13.5f, "#F43F5E", bold = true).apply { setPadding(2, 0, 8, 0) }
        speedMilesTv = UiKit.makeLabel(context, "0.0 mph • 0.00 mi", 13f, "#6EE7B7", bold = true).apply {
            fontFeatureSettings = "tnum"
            setPadding(12, 6, 12, 6)
            background = UiKit.pillDrawable("#0B201A", "#1E3A32")
            layoutParams = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { rightMargin = 8 }
        }

        startStopBtn = UiKit.makeButton(context, "Start Route", "#059669", "#10B981", padH = 20, padV = 10) {
            if (!playing) {
                if (selectedGame == ArcadeGameType.GRAND_PRIX) loadGrandPrixGrid()
                if (selectedGame == ArcadeGameType.BEAT_RIDER) gameView.configureBeatRider(brDurationSec, brDifficulty)
                if (selectedGame == ArcadeGameType.PAPER_ROUTE) gameView.configurePaperRoute(prDifficulty)
                playing = true
                startStopBtn.text = "End & Save"
                startStopBtn.background = UiKit.pillDrawable("#DC2626", "#EF4444")
                val curSess = RideSessionManager.session.value
                if (curSess.isRecording && curSess.mode == RideMode.VIDEO_RIDE) {
                    RideSessionManager.finishAndSaveRide()
                }
                val afterSess = RideSessionManager.session.value
                if (!afterSess.isRecording) {
                    RideSessionManager.startFreeRide("Arcade: ${selectedGame.displayName}", RideMode.ARCADE)
                } else if (afterSess.isPaused) {
                    RideSessionManager.togglePause()
                }
                gameView.startGame(selectedGame)
            } else {
                playing = false
                startStopBtn.text = when (selectedGame) {
                    ArcadeGameType.BEAT_RIDER -> "Start Ride"
                    ArcadeGameType.GRAND_PRIX -> "Start Race"
                    ArcadeGameType.PAPER_ROUTE -> "Start Route"
                    else -> "Start Game"
                }
                startStopBtn.background = UiKit.pillDrawable("#059669", "#10B981")
                gameView.stopGame(saveScore = true)
            }
        }

        topBar.addView(scoreTv)
        topBar.addView(comboTv)
        topBar.addView(livesTv)
        topBar.addView(speedMilesTv)
        topBar.addView(startStopBtn)
        addView(topBar)

        val body = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f)
        }

        var lastScore = -1
        var lastCombo = -1
        var lastLives = -1
        var lastOver = false

        gameView = ArcadeGameView(context).apply {
            background = UiKit.cardDrawable("#080B14", UiKit.BORDER_SUBTLE, 18f)
            layoutParams = LayoutParams(0, LayoutParams.MATCH_PARENT, 3.2f).apply { rightMargin = 14 }
            onScoreUpdate = { sc, _, cb, lv, over ->
                if (sc != lastScore) {
                    lastScore = sc
                    scoreTv.text = "SCORE $sc"
                }
                if (cb != lastCombo) {
                    lastCombo = cb
                    comboTv.text = "x$cb"
                }
                if (lv != lastLives) {
                    lastLives = lv
                    livesTv.text = when (selectedGame) {
                        ArcadeGameType.BEAT_RIDER -> "${brDurationSec / 60}m • ${brDifficulty.label}"
                        ArcadeGameType.GRAND_PRIX -> if (gpDurationSec >= 240) "5-MIN GP" else "2-MIN GP"
                        ArcadeGameType.HILL_DASH -> "ENDLESS"
                        ArcadeGameType.MONSTER_REEL -> "LINES: $lv"
                        else -> "LIVES: $lv"
                    }
                }
                if (over && !lastOver) {
                    lastOver = true
                    playing = false
                    startStopBtn.text = "Play Again"
                    startStopBtn.background = UiKit.pillDrawable("#059669", "#10B981")
                } else if (!over) {
                    lastOver = false
                }
            }
            onGrandPrixFinished = { durSec, meters, avgPctFtp, peakW, samples, _ ->
                val rider = RideSessionManager.activeRider.value
                RideSessionManager.db.saveGrandPrixRun(
                    userId = rider.id,
                    durationSec = durSec,
                    totalMeters = meters,
                    avgPctFtp = avgPctFtp,
                    peakWatts = peakW,
                    progressSamples = samples
                )
                post {
                    loadGrandPrixGrid()
                    refreshHighScores()
                }
            }
            onFishCaught = { species, rarity, weightLb, pts ->
                val rider = RideSessionManager.activeRider.value
                val prevRecord = RideSessionManager.db.getFamilyRecordWeight(species)
                val isRecord = weightLb > prevRecord
                RideSessionManager.db.saveFishingCatch(
                    userId = rider.id,
                    species = species,
                    rarity = rarity,
                    weightLbs = weightLb,
                    points = pts
                )
                post { refreshHighScores() }
                isRecord
            }
            onGameFinished = { name, sc, distM, peakW ->
                val rider = RideSessionManager.activeRider.value
                val prevBest = RideSessionManager.db.getHighestScoreForGame(name)
                val isNewRecord = sc > prevBest
                val scoreId = RideSessionManager.db.saveArcadeScore(
                    userId = rider.id,
                    gameName = name,
                    score = sc,
                    distanceMeters = distM,
                    peakWatts = peakW
                )
                // Auto-save the Arcade workout session into Rides so kJ, miles, peak watts & streak count immediately on the Weekly Scoreboard!
                val activeSess = RideSessionManager.session.value
                if (activeSess.isRecording && activeSess.mode == RideMode.ARCADE) {
                    RideSessionManager.finishAndSaveRide()
                }
                post {
                    refreshHighScores()
                    if (isNewRecord && scoreId > 0L) {
                        showVictoryPhotoPrompt(scoreId, rider.name, rider.avatarColor, name, sc)
                    }
                }
            }
        }

        val scorePanel = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = UiKit.cardDrawable(UiKit.BG_CARD, UiKit.BORDER_SUBTLE, 18f)
            setPadding(18, 16, 18, 16)
            layoutParams = LayoutParams(0, LayoutParams.MATCH_PARENT, 1f)
        }
        panelHeaderTv = UiKit.makeLabel(context, "PAPER ROUTE", 14f, "#FACC15", bold = true)
        scorePanel.addView(panelHeaderTv)

        // Paper Route Difficulty Selector (Hill Resistance Target & Dog Sprint RPM!) + Lean Steer & Soundtrack
        val prefs = context.getSharedPreferences("cyclestudio_prefs", Context.MODE_PRIVATE)
        prOptionsBox = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = 8 }
        }
        val prDiffBtns = mutableMapOf<PaperDifficulty, Button>()
        val prDiffRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = 4 }
        }
        val prSpecLabel = UiKit.makeLabel(context, "Hills: 42+ Res  •  Dogs: 90+ RPM", 11.5f, "#94A3B8")
        fun setPrDifficulty(d: PaperDifficulty) {
            if (playing) return
            prDifficulty = d
            for ((k, b) in prDiffBtns) {
                b.background = if (k == d) UiKit.pillDrawable("#16A34A", "#4ADE80") else UiKit.pillDrawable("#0D121A", "#334155")
            }
            prSpecLabel.text = "Hills: ${d.hillMinRes}+ Res  •  Dogs: ${d.dogEscapeRpm}+ RPM"
            gameView.configurePaperRoute(d)
        }
        for (d in PaperDifficulty.entries) {
            val b = UiKit.makeButton(
                context,
                d.label,
                if (d == prDifficulty) "#16A34A" else "#0D121A",
                if (d == prDifficulty) "#4ADE80" else "#334155",
                "#FFFFFF",
                12f,
                6,
                7
            ) { setPrDifficulty(d) }.apply {
                layoutParams = LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = if (d == PaperDifficulty.HARD) 0 else 5 }
            }
            prDiffBtns[d] = b
            prDiffRow.addView(b)
        }
        prOptionsBox.addView(prDiffRow)
        prOptionsBox.addView(prSpecLabel)

        var prLeanOn = prefs.getBoolean("pr_lean_steer", false)
        var prAirThrowOn = prefs.getBoolean("pr_air_throw", true)
        var prMusicOn = prefs.getBoolean("pr_music_enabled", true)
        val prLeanRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = 8 }
        }
        lateinit var prLeanBtn: Button
        lateinit var prRecenterBtn: Button
        lateinit var prAirThrowBtn: Button
        val prLeanNote = UiKit.makeLabel(
            context,
            "Zero photos saved — lean to steer, wave/toss hand to throw!",
            10.2f,
            "#7DD3FC"
        ).apply {
            visibility = if (prLeanOn) View.VISIBLE else View.GONE
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = 3 }
        }
        fun renderLeanUi() {
            prLeanBtn.text = if (prLeanOn) "Lean Steer: ON" else "Lean Steer: OFF"
            prLeanBtn.background = if (prLeanOn) UiKit.pillDrawable("#0284C7", "#38BDF8") else UiKit.pillDrawable("#0D121A", "#334155")
            prRecenterBtn.visibility = if (prLeanOn) View.VISIBLE else View.GONE
            prLeanNote.visibility = if (prLeanOn) View.VISIBLE else View.GONE
            prAirThrowBtn.visibility = if (prLeanOn) View.VISIBLE else View.GONE
        }
        prLeanBtn = UiKit.makeButton(context, "Lean Steer: OFF", "#0D121A", "#334155", "#FFFFFF", 11.5f, 8, 7) {
            val next = !prLeanOn
            if (next) {
                val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
                if (!granted) {
                    (context as? Activity)?.let { act ->
                        ActivityCompat.requestPermissions(act, arrayOf(Manifest.permission.CAMERA), 1044)
                    }
                    Toast.makeText(context, "Allow Camera permission for Lean Steering (zero images captured).", Toast.LENGTH_LONG).show()
                    return@makeButton
                }
                gameView.setPaperAirThrow(prAirThrowOn)
                val ok = gameView.setPaperLeanSteering(true)
                if (!ok) {
                    Toast.makeText(context, "Could not open camera for Lean Steering.", Toast.LENGTH_SHORT).show()
                    return@makeButton
                }
                prLeanOn = true
                prefs.edit().putBoolean("pr_lean_steer", true).apply()
                renderLeanUi()
                Toast.makeText(context, "Lean Steer ON — lean to steer, flick hand out to Air-Throw!", Toast.LENGTH_SHORT).show()
            } else {
                prLeanOn = false
                prefs.edit().putBoolean("pr_lean_steer", false).apply()
                gameView.setPaperLeanSteering(false)
                renderLeanUi()
            }
        }.apply {
            layoutParams = LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
        }
        prRecenterBtn = UiKit.makeButton(context, "Recenter", "#142235", "#38BDF8", "#7DD3FC", 11.5f, 10, 7) {
            gameView.recenterPaperLean()
            Toast.makeText(context, "Lean center calibrated!", Toast.LENGTH_SHORT).show()
        }.apply {
            layoutParams = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { leftMargin = 6 }
        }
        prLeanRow.addView(prLeanBtn)
        prLeanRow.addView(prRecenterBtn)
        prOptionsBox.addView(prLeanRow)
        prOptionsBox.addView(prLeanNote)

        val prExtraRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = 6 }
        }
        prAirThrowBtn = UiKit.makeButton(
            context,
            if (prAirThrowOn) "Air Throw: ON" else "Air Throw: OFF",
            if (prAirThrowOn) "#142235" else "#0D121A",
            if (prAirThrowOn) "#38BDF8" else "#334155",
            if (prAirThrowOn) "#7DD3FC" else "#94A3B8",
            11f,
            8,
            7
        ) {
            prAirThrowOn = !prAirThrowOn
            prefs.edit().putBoolean("pr_air_throw", prAirThrowOn).apply()
            gameView.setPaperAirThrow(prAirThrowOn)
            prAirThrowBtn.text = if (prAirThrowOn) "Air Throw: ON" else "Air Throw: OFF"
            prAirThrowBtn.background = if (prAirThrowOn) UiKit.pillDrawable("#142235", "#38BDF8") else UiKit.pillDrawable("#0D121A", "#334155")
            prAirThrowBtn.setTextColor(Color.parseColor(if (prAirThrowOn) "#7DD3FC" else "#94A3B8"))
        }.apply {
            layoutParams = LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = 5 }
        }

        lateinit var prMusicBtn: Button
        prMusicBtn = UiKit.makeButton(
            context,
            if (prMusicOn) "Music: ON" else "Music: OFF",
            if (prMusicOn) "#142235" else "#0D121A",
            if (prMusicOn) "#4ADE80" else "#334155",
            if (prMusicOn) "#86EFAC" else "#94A3B8",
            11f,
            8,
            7
        ) {
            prMusicOn = !prMusicOn
            prefs.edit().putBoolean("pr_music_enabled", prMusicOn).apply()
            gameView.setPaperRouteMusic(prMusicOn)
            prMusicBtn.text = if (prMusicOn) "Music: ON" else "Music: OFF"
            prMusicBtn.background = if (prMusicOn) UiKit.pillDrawable("#142235", "#4ADE80") else UiKit.pillDrawable("#0D121A", "#334155")
            prMusicBtn.setTextColor(Color.parseColor(if (prMusicOn) "#86EFAC" else "#94A3B8"))
        }.apply {
            layoutParams = LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
        }
        prExtraRow.addView(prAirThrowBtn)
        prExtraRow.addView(prMusicBtn)
        prOptionsBox.addView(prExtraRow)
        renderLeanUi()
        // Apply initial saved Paper Route toggles
        gameView.setPaperRouteMusic(prMusicOn)
        gameView.setPaperAirThrow(prAirThrowOn)
        if (prLeanOn && ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            gameView.setPaperLeanSteering(true)
        } else if (prLeanOn) {
            prLeanOn = false
            prefs.edit().putBoolean("pr_lean_steer", false).apply()
            renderLeanUi()
        }
        scorePanel.addView(prOptionsBox)

        // Beat Rider Options: Duration (5m/10m/15m/30m), Resistance Difficulty (Easy/Normal/Hard) & Music Sync
        brOptionsBox = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = 8 }
        }
        val durBtns = mutableMapOf<Int, Button>()
        val durRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = 6 }
        }
        fun setBrDuration(sec: Int) {
            if (playing) return
            brDurationSec = sec
            for ((s, b) in durBtns) {
                b.background = if (s == sec) UiKit.pillDrawable("#DB2777", "#F472B6") else UiKit.pillDrawable("#0D121A", "#334155")
            }
            livesTv.text = "${brDurationSec / 60}m • ${brDifficulty.label}"
            gameView.configureBeatRider(brDurationSec, brDifficulty)
        }
        for (sec in listOf(300, 600, 900, 1800)) {
            val b = UiKit.makeButton(
                context,
                "${sec / 60}m",
                if (sec == brDurationSec) "#DB2777" else "#0D121A",
                if (sec == brDurationSec) "#F472B6" else "#334155",
                "#FFFFFF",
                12f,
                6,
                7
            ) { setBrDuration(sec) }.apply {
                layoutParams = LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = if (sec == 1800) 0 else 5 }
            }
            durBtns[sec] = b
            durRow.addView(b)
        }
        brOptionsBox.addView(durRow)

        val diffBtns = mutableMapOf<BeatDifficulty, Button>()
        val diffRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = 6 }
        }
        fun setBrDifficulty(d: BeatDifficulty) {
            if (playing) return
            brDifficulty = d
            for ((k, b) in diffBtns) {
                b.background = if (k == d) UiKit.pillDrawable("#0284C7", "#38BDF8") else UiKit.pillDrawable("#0D121A", "#334155")
            }
            livesTv.text = "${brDurationSec / 60}m • ${brDifficulty.label}"
            gameView.configureBeatRider(brDurationSec, brDifficulty)
        }
        for (d in BeatDifficulty.entries) {
            val b = UiKit.makeButton(
                context,
                d.label,
                if (d == brDifficulty) "#0284C7" else "#0D121A",
                if (d == brDifficulty) "#38BDF8" else "#334155",
                "#FFFFFF",
                11.5f,
                6,
                7
            ) { setBrDifficulty(d) }.apply {
                layoutParams = LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = if (d == BeatDifficulty.HARD) 0 else 5 }
            }
            diffBtns[d] = b
            diffRow.addView(b)
        }
        brOptionsBox.addView(diffRow)

        val radioRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = 6 }
        }
        val radioPlayBtn = UiKit.makeButton(context, "Music: Play / Pause", "#142235", "#38BDF8", "#7DD3FC", 11.5f, 10, 7) {
            WorkoutRadioPlayer.togglePlayPause()
        }.apply {
            layoutParams = LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = 5 }
        }
        val radioNextBtn = UiKit.makeButton(context, "Next", "#0D121A", "#334155", "#CBD5E1", 11.5f, 10, 7) {
            WorkoutRadioPlayer.nextStation()
        }
        radioRow.addView(radioPlayBtn)
        radioRow.addView(radioNextBtn)
        brOptionsBox.addView(radioRow)
        scorePanel.addView(brOptionsBox)

        gpModeToggleRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            visibility = View.GONE
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = 8 }
        }
        fun setGpDuration(sec: Int) {
            if (playing) return
            gpDurationSec = sec
            gp2MinBtn.background = if (sec == 120) UiKit.pillDrawable("#7C3AED", "#A78BFA") else UiKit.pillDrawable("#0D121A", "#334155")
            gp5MinBtn.background = if (sec == 300) UiKit.pillDrawable("#7C3AED", "#A78BFA") else UiKit.pillDrawable("#0D121A", "#334155")
            livesTv.text = if (sec >= 240) "5-MIN GP" else "2-MIN GP"
            loadGrandPrixGrid()
            refreshHighScores()
        }
        gp2MinBtn = UiKit.makeButton(context, "2-Min Sprint", "#7C3AED", "#A78BFA", "#FFFFFF", 12f, 10, 7) {
            setGpDuration(120)
        }.apply {
            layoutParams = LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = 6 }
        }
        gp5MinBtn = UiKit.makeButton(context, "5-Min GP", "#0D121A", "#334155", "#FFFFFF", 12f, 10, 7) {
            setGpDuration(300)
        }.apply {
            layoutParams = LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { leftMargin = 6 }
        }
        gpModeToggleRow.addView(gp2MinBtn)
        gpModeToggleRow.addView(gp5MinBtn)
        scorePanel.addView(gpModeToggleRow)

        highScoresBox = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f).apply { topMargin = 10 }
        }
        scorePanel.addView(highScoresBox)

        // Persisted Knob Sensitivity Slider (standardized across all Arcade games!)
        val savedSlider = prefs.getInt("arcade_knob_slider", 67).coerceIn(0, 100)
        fun sliderToSpan(p: Int): Float = 14.0f - (p / 100f) * 12.0f // 0 -> ±14 (Slow), 67 -> ±6 (Fast), 100 -> ±2 (Turbo)

        sensCard = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            background = UiKit.cardDrawable("#0D121A", "#1E293B", 12f)
            setPadding(12, 10, 12, 8)
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                topMargin = 8
                bottomMargin = 8
            }
        }
        val sensHeader = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        sensHeader.addView(UiKit.makeLabel(context, "KNOB SENSITIVITY", 11.5f, "#94A3B8", bold = true).apply {
            layoutParams = LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
        })
        val sensValTv = UiKit.makeLabel(context, "$savedSlider%", 12.5f, "#38BDF8", bold = true)
        sensHeader.addView(sensValTv)
        sensCard.addView(sensHeader)

        gameView.setKnobHalfSpan(sliderToSpan(savedSlider))
        val seekBar = SeekBar(context).apply {
            max = 100
            progress = savedSlider
            progressTintList = ColorStateList.valueOf(Color.parseColor("#38BDF8"))
            thumbTintList = ColorStateList.valueOf(Color.parseColor("#38BDF8"))
            progressBackgroundTintList = ColorStateList.valueOf(Color.parseColor("#334155"))
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = 4 }
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                    val span = sliderToSpan(progress)
                    gameView.setKnobHalfSpan(span)
                    sensValTv.text = "$progress%"
                    if (fromUser) {
                        prefs.edit().putInt("arcade_knob_slider", progress).apply()
                    }
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }
        sensCard.addView(seekBar)

        val sensLabels = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
        }
        sensLabels.addView(UiKit.makeLabel(context, "Slow", 10.5f, UiKit.TEXT_DIM).apply {
            layoutParams = LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
        })
        sensLabels.addView(UiKit.makeLabel(context, "Fast", 10.5f, UiKit.TEXT_DIM).apply {
            gravity = Gravity.END
        })
        sensCard.addView(sensLabels)

        scorePanel.addView(sensCard)
        scorePanel.addView(controlsHintTv)

        body.addView(gameView)
        body.addView(scorePanel)
        addView(body)
        loadGrandPrixGrid()
        gameView.configureBeatRider(brDurationSec, brDifficulty)
        gameView.configurePaperRoute(prDifficulty)
        gameView.previewGame(selectedGame)
        refreshHighScores()
    }

    private fun loadGrandPrixGrid() {
        val activeId = RideSessionManager.activeRider.value.id
        val riders = RideSessionManager.riders.value.ifEmpty { RideSessionManager.db.getAllUsers() }
        val ghosts = RideSessionManager.db.getBestGrandPrixRunsByRider(gpDurationSec)
        val specs = riders.map { r ->
            val g = ghosts[r.id]
            GpRacerSpec(
                userId = r.id,
                name = r.name,
                initials = r.initials,
                colorHex = r.avatarColor,
                photoPath = r.photoPath,
                ftpWatts = r.ftpWatts,
                isPlayer = r.id == activeId,
                ghostSamples = g?.progressSamples ?: emptyList()
            )
        }
        gameView.configureGrandPrix(gpDurationSec, specs)
    }

    fun isGameRunning(): Boolean = playing

    fun onHostPaused() {
        gameView.onHostPaused()
    }

    fun onHostResumed() {
        gameView.onHostResumed()
    }

    fun updateTelemetry(snap: TelemetrySnapshot) {
        if (snap.packetCount <= 0L) return
        val ftp = RideSessionManager.activeRider.value.ftpWatts
        gameView.updateBikeInput(snap.cadenceRpm, snap.resistance, snap.preciseResistance, snap.watts, ftp)

        val cadenceFloorMph = if (snap.cadenceRpm >= 20) (snap.cadenceRpm / 90f) * 9.5f else 0f
        val liveMph = maxOf(snap.speedMph, cadenceFloorMph)
        val liveMiles = RideSessionManager.session.value.distanceMiles
        val txt = String.format("%.1f mph • %.2f mi", liveMph, liveMiles)
        if (txt != lastSpeedMilesText) {
            lastSpeedMilesText = txt
            speedMilesTv.text = txt
        }
    }

    fun refreshHighScores() {
        highScoresBox.removeAllViews()
        if (selectedGame == ArcadeGameType.GRAND_PRIX) {
            if (!playing) loadGrandPrixGrid()
            val riders = RideSessionManager.riders.value.ifEmpty { RideSessionManager.db.getAllUsers() }
            val ghosts = RideSessionManager.db.getBestGrandPrixRunsByRider(gpDurationSec)
            val activeId = RideSessionManager.activeRider.value.id
            val ordered = riders.sortedByDescending { ghosts[it.id]?.totalMeters ?: -1f }
            ordered.forEachIndexed { idx, r ->
                val run = ghosts[r.id]
                val isActive = r.id == activeId
                val row = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(10, 7, 10, 7)
                    background = UiKit.cardDrawable(
                        if (isActive) "#172038" else "#0D121A",
                        if (idx == 0 && run != null) "#FACC15" else if (isActive) "#A78BFA" else "#1E293B",
                        12f
                    )
                    layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = 7 }
                }
                val av = UiKit.makeAvatarView(context, r, 28, 11f).apply {
                    layoutParams = LayoutParams(28, 28).apply { rightMargin = 8 }
                }
                val nameCol = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
                }
                nameCol.addView(UiKit.makeLabel(context, r.name + if (isActive) " (YOU)" else "", 13f, r.avatarColor, bold = true))
                val sub = if (run != null) "Ghost PR • ${run.avgPctFtp.roundToInt()}% FTP" else "FTP ${r.ftpWatts}W • Pacer"
                nameCol.addView(UiKit.makeLabel(context, sub, 10.5f, UiKit.TEXT_DIM))
                val distTv = UiKit.makeLabel(
                    context,
                    if (run != null) "${run.totalMeters.roundToInt()}m" else "—",
                    13.5f,
                    if (run != null) "#FFFFFF" else UiKit.TEXT_DIM,
                    bold = true
                )
                row.addView(av)
                row.addView(nameCol)
                row.addView(distTv)
                highScoresBox.addView(row)
            }
            return
        }

        if (selectedGame == ArcadeGameType.MONSTER_REEL) {
            val catches = RideSessionManager.db.getBiggestFishingCatches(limit = 5)
            if (catches.isEmpty()) {
                highScoresBox.addView(UiKit.makeLabel(context, "No trophies caught yet!\nPedal fast to lure Legends from the abyss!", 13f, UiKit.TEXT_MUTED))
            } else {
                catches.forEachIndexed { idx, c ->
                    val rarityHex = when (c.rarity) {
                        "MYTHIC" -> "#E879F9"
                        "EPIC" -> "#FACC15"
                        "RARE" -> "#38BDF8"
                        "UNCOMMON" -> "#CBD5E1"
                        else -> "#6EE7B7"
                    }
                    val row = LinearLayout(context).apply {
                        orientation = LinearLayout.VERTICAL
                        setPadding(10, 7, 10, 7)
                        background = UiKit.cardDrawable(if (idx == 0) "#122430" else "#0D121A", if (idx == 0) "#22D3EE" else "#1E293B", 12f)
                        layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = 7 }
                    }
                    val topLine = LinearLayout(context).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                    }
                    topLine.addView(UiKit.makeLabel(context, c.species, 13.5f, rarityHex, bold = true).apply {
                        layoutParams = LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
                    })
                    topLine.addView(UiKit.makeLabel(context, "${c.weightLbs} lb", 14f, "#FFFFFF", bold = true))
                    row.addView(topLine)
                    row.addView(UiKit.makeLabel(context, "${c.riderName}  •  ${c.rarity}", 11.5f, c.riderColor))
                    highScoresBox.addView(row)
                }
            }
            val topScore = RideSessionManager.db.getTopArcadeScores(selectedGame.displayName, limit = 1).firstOrNull()
            if (topScore != null) {
                highScoresBox.addView(
                    UiKit.makeLabel(context, "Best Expedition: ${topScore.riderName} • ${topScore.score} pts", 12f, "#FACC15", bold = true).apply {
                        setPadding(4, 6, 4, 0)
                    }
                )
            }
            return
        }

        val scores = RideSessionManager.db.getTopArcadeScores(selectedGame.displayName, limit = 5)
        if (scores.isEmpty()) {
            highScoresBox.addView(UiKit.makeLabel(context, "No scores yet!\nTap Start Game to claim #1.", 13.5f, UiKit.TEXT_MUTED))
            return
        }
        scores.forEachIndexed { idx, s ->
            if (idx == 0 && s.photoPath.isNotBlank()) {
                val f = File(s.photoPath)
                if (f.exists()) {
                    val bmp = runCatching { BitmapFactory.decodeFile(f.absolutePath) }.getOrNull()
                    if (bmp != null) {
                        val img = ImageView(context).apply {
                            setImageBitmap(bmp)
                            scaleType = ImageView.ScaleType.FIT_CENTER
                            background = UiKit.cardDrawable("#080B12", "#FACC15", 12f)
                            setPadding(3, 3, 3, 3)
                            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, 134).apply { bottomMargin = 8 }
                        }
                        highScoresBox.addView(img)
                    }
                }
            }
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(10, 8, 10, 8)
                background = UiKit.cardDrawable(if (idx == 0) "#1F2212" else "#0D121A", if (idx == 0) "#FACC15" else "#1E293B", 12f)
                layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = 8 }
            }
            val rank = UiKit.makeLabel(context, "#${idx + 1}", 14f, if (idx == 0) "#FACC15" else UiKit.TEXT_DIM, bold = true).apply {
                layoutParams = LayoutParams(34, LayoutParams.WRAP_CONTENT)
            }
            val name = UiKit.makeLabel(context, s.riderName, 14f, s.riderColor, bold = true).apply {
                layoutParams = LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
            }
            val pts = TextView(context).apply {
                text = s.score.toString()
                textSize = 15f
                typeface = Typeface.create("sans-serif-black", Typeface.BOLD)
                setTextColor(Color.WHITE)
            }
            row.addView(rank)
            row.addView(name)
            row.addView(pts)
            highScoresBox.addView(row)
        }
    }

    private fun showVictoryPhotoPrompt(scoreId: Long, riderName: String, riderColor: String, gameName: String, score: Int) {
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor(UiKit.BG_ROOT))
            setPadding(34, 28, 34, 24)
            gravity = Gravity.CENTER
        }
        root.addView(UiKit.makeLabel(context, "NEW #1 FAMILY RECORD!", 24f, "#FACC15", bold = true).apply { gravity = Gravity.CENTER })
        root.addView(UiKit.makeLabel(context, "$riderName scored $score pts in $gameName!\nWant to snap a Victory Mugshot for the Family Leaderboard?", 15f, "#E2E8F0").apply {
            gravity = Gravity.CENTER
            setPadding(0, 12, 0, 22)
        })
        var dialog: AlertDialog? = null
        val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        row.addView(UiKit.makeButton(context, "Skip", "#1E293B", "#334155") { dialog?.dismiss() })
        row.addView(UiKit.makeButton(context, "Snap Victory Photo", "#059669", "#10B981") {
            dialog?.dismiss()
            CameraCaptureDialog.show(
                context = context,
                title = "Victory Mugshot!",
                subtitle = "$riderName — $score pts in $gameName"
            ) { bmp ->
                val path = PhotoCardGenerator.generateArcadeVictoryCard(
                    bmp, riderName, riderColor, gameName, score, RideSessionManager.photosDir()
                )
                RideSessionManager.db.updateArcadeScorePhoto(scoreId, path)
                refreshHighScores()
            }
        }.apply {
            layoutParams = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { leftMargin = 14 }
        })
        root.addView(row)
        dialog = AlertDialog.Builder(context).setView(root).create()
        dialog.show()
    }
}
