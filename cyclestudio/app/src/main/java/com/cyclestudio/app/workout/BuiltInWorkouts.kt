package com.cyclestudio.app.workout

import com.cyclestudio.app.data.Workout
import com.cyclestudio.app.data.WorkoutCue
import com.cyclestudio.app.data.WorkoutSegment
import kotlin.math.roundToInt

object BuiltInWorkouts {

    val library: List<Workout> = listOf(
        Workout(
            id = "builtin_pze_30",
            name = "30m Power Zone Endurance",
            category = "Endurance",
            description = "Classic aerobic base builder alternating smoothly between Zone 2 and Zone 3.",
            segments = listOf(
                WorkoutSegment(300, 0.45f, 0.68f, 85, "Warmup", listOf(
                    WorkoutCue(5, "Easy spin to wake up the legs."),
                    WorkoutCue(150, "Gradually add resistance as you warm up.")
                )),
                WorkoutSegment(300, 0.65f, 0.65f, 85, "Zone 2 Base", listOf(WorkoutCue(5, "Settle into conversational Zone 2."))),
                WorkoutSegment(240, 0.82f, 0.82f, 88, "Zone 3 Tempo", listOf(WorkoutCue(5, "Bump resistance into smooth Zone 3 tempo."))),
                WorkoutSegment(180, 0.65f, 0.65f, 85, "Zone 2 Float"),
                WorkoutSegment(240, 0.84f, 0.84f, 88, "Zone 3 Tempo", listOf(WorkoutCue(5, "Hold steady Zone 3 — relaxed shoulders."))),
                WorkoutSegment(180, 0.65f, 0.65f, 85, "Zone 2 Float"),
                WorkoutSegment(180, 0.85f, 0.85f, 90, "Zone 3 Finish", listOf(WorkoutCue(5, "Final Zone 3 push!"))),
                WorkoutSegment(180, 0.60f, 0.40f, 80, "Cooldown", listOf(WorkoutCue(5, "Spin down and recover.")))
            )
        ),
        Workout(
            id = "builtin_sweet_spot_30",
            name = "30m Sweet Spot 3x6",
            category = "Sweet Spot",
            description = "High-efficiency 88–92% FTP blocks for maximum aerobic and threshold gains.",
            segments = listOf(
                WorkoutSegment(300, 0.45f, 0.72f, 85, "Warmup", listOf(WorkoutCue(5, "Build cadence smoothly to 85–90 RPM."))),
                WorkoutSegment(360, 0.90f, 0.90f, 88, "Sweet Spot #1", listOf(WorkoutCue(5, "Block 1 of 3: hold right at 90% FTP."))),
                WorkoutSegment(120, 0.55f, 0.55f, 80, "Recovery 1"),
                WorkoutSegment(360, 0.91f, 0.91f, 88, "Sweet Spot #2", listOf(WorkoutCue(5, "Block 2 of 3: steady power, smooth pedal stroke."))),
                WorkoutSegment(120, 0.55f, 0.55f, 80, "Recovery 2"),
                WorkoutSegment(360, 0.92f, 0.92f, 90, "Sweet Spot #3", listOf(WorkoutCue(5, "Final Sweet Spot block — finish strong!"))),
                WorkoutSegment(180, 0.60f, 0.40f, 78, "Cooldown")
            )
        ),
        Workout(
            id = "builtin_tabata_20",
            name = "20m HIIT Tabata Torch",
            category = "HIIT",
            description = "Two scorching Tabata sets (20s all-out / 10s float) with full recovery between.",
            segments = buildList {
                add(WorkoutSegment(300, 0.45f, 0.75f, 88, "Warmup", listOf(WorkoutCue(5, "Get the legs firing before Tabata Set 1."))))
                for (i in 1..8) {
                    add(WorkoutSegment(20, 1.35f, 1.35f, 100, "SPRINT $i/8", listOf(WorkoutCue(1, "GO! Fast cadence, high output!"))))
                    add(WorkoutSegment(10, 0.45f, 0.45f, 75, "Rest $i/8"))
                }
                add(WorkoutSegment(240, 0.55f, 0.55f, 80, "Mid-Ride Recovery", listOf(WorkoutCue(5, "Deep breaths — recover fully for Set 2."))))
                for (i in 1..8) {
                    add(WorkoutSegment(20, 1.40f, 1.40f, 100, "SPRINT $i/8", listOf(WorkoutCue(1, "Empty the tank — Set 2!"))))
                    add(WorkoutSegment(10, 0.45f, 0.45f, 75, "Rest $i/8"))
                }
                add(WorkoutSegment(180, 0.58f, 0.38f, 75, "Cooldown", listOf(WorkoutCue(5, "Awesome work — flush the legs."))))
            }
        ),
        Workout(
            id = "builtin_vo2_pyramids_30",
            name = "30m VO2 Max Pyramids",
            category = "VO2 Max",
            description = "1-2-3-2-1 minute Zone 5 surges to raise your aerobic ceiling.",
            segments = listOf(
                WorkoutSegment(360, 0.45f, 0.75f, 88, "Warmup"),
                WorkoutSegment(60, 1.15f, 1.15f, 95, "1m VO2 Surge", listOf(WorkoutCue(2, "1 minute in Zone 5!"))),
                WorkoutSegment(90, 0.55f, 0.55f, 80, "Recovery"),
                WorkoutSegment(120, 1.15f, 1.15f, 94, "2m VO2 Surge", listOf(WorkoutCue(2, "2 minutes in Zone 5 — stay tall."))),
                WorkoutSegment(120, 0.55f, 0.55f, 80, "Recovery"),
                WorkoutSegment(180, 1.14f, 1.14f, 92, "3m Peak Surge", listOf(WorkoutCue(2, "Top of the pyramid! Hold steady for 3 minutes."))),
                WorkoutSegment(180, 0.55f, 0.55f, 80, "Recovery"),
                WorkoutSegment(120, 1.16f, 1.16f, 94, "2m VO2 Surge", listOf(WorkoutCue(2, "Coming down the pyramid — 2 minutes!"))),
                WorkoutSegment(120, 0.55f, 0.55f, 80, "Recovery"),
                WorkoutSegment(60, 1.22f, 1.22f, 98, "1m Final Kick", listOf(WorkoutCue(2, "Final minute — crush it!"))),
                WorkoutSegment(390, 0.60f, 0.38f, 78, "Cooldown")
            )
        ),
        Workout(
            id = "builtin_climb_30",
            name = "30m Rolling Mountain Climb",
            category = "Climb",
            description = "Heavy-resistance low-cadence seated & out-of-saddle climbing progressions.",
            segments = listOf(
                WorkoutSegment(300, 0.48f, 0.72f, 82, "Approach Warmup"),
                WorkoutSegment(240, 0.78f, 0.92f, 74, "Climb 1 Ramp", listOf(WorkoutCue(5, "Add 2–3 resistance every minute."))),
                WorkoutSegment(120, 1.05f, 1.05f, 68, "Summit Push 1", listOf(WorkoutCue(5, "Out of the saddle if you want!"))),
                WorkoutSegment(180, 0.55f, 0.55f, 85, "Descent Recovery"),
                WorkoutSegment(240, 0.82f, 0.98f, 72, "Climb 2 Ramp", listOf(WorkoutCue(5, "Heavy gear, controlled breathing."))),
                WorkoutSegment(180, 1.08f, 1.08f, 66, "Summit Push 2", listOf(WorkoutCue(5, "Big push over the crest!"))),
                WorkoutSegment(180, 0.55f, 0.55f, 85, "Descent Recovery"),
                WorkoutSegment(180, 0.90f, 1.12f, 70, "Final Summit", listOf(WorkoutCue(5, "All the way to the top!"))),
                WorkoutSegment(180, 0.58f, 0.38f, 78, "Cooldown")
            )
        ),
        Workout(
            id = "builtin_pze_45",
            name = "45m Power Zone Endurance",
            category = "Endurance",
            description = "Longer aerobic base ride alternating Z2 and Z3 for serious stamina.",
            segments = listOf(
                WorkoutSegment(360, 0.45f, 0.68f, 85, "Warmup"),
                WorkoutSegment(360, 0.66f, 0.66f, 85, "Zone 2 Base"),
                WorkoutSegment(300, 0.82f, 0.82f, 88, "Zone 3 Tempo"),
                WorkoutSegment(240, 0.66f, 0.66f, 85, "Zone 2 Float"),
                WorkoutSegment(360, 0.84f, 0.84f, 88, "Zone 3 Tempo"),
                WorkoutSegment(240, 0.66f, 0.66f, 85, "Zone 2 Float"),
                WorkoutSegment(360, 0.85f, 0.85f, 88, "Zone 3 Tempo"),
                WorkoutSegment(240, 0.66f, 0.66f, 85, "Zone 2 Float"),
                WorkoutSegment(240, 0.58f, 0.38f, 78, "Cooldown")
            )
        ),
        Workout(
            id = "builtin_quick_ftp_5m",
            name = "5m Quick FTP Finder",
            category = "Test",
            description = "Fast 5-minute baseline ride (1m warm-up + 4m strong steady effort). Automatically sets your personal FTP up or down when finished!",
            segments = listOf(
                WorkoutSegment(60, 0.65f, 0.75f, 80, "1m Easy Warm-Up", listOf(
                    WorkoutCue(5, "Spin easy to loosen up — next 4 minutes sets your personal FTP!")
                )),
                WorkoutSegment(240, 1.00f, 1.15f, 88, "4m Strong Steady Effort", listOf(
                    WorkoutCue(5, "Ride at a challenging, steady pace you can hold for 4 minutes!"),
                    WorkoutCue(120, "Halfway! Keep a strong, even rhythm — your profile FTP will auto-set at the finish!"),
                    WorkoutCue(210, "Final 30 seconds — give it a strong finish!")
                ))
            )
        ),
        Workout(
            id = "builtin_ftp_test",
            name = "20m FTP Test",
            category = "Test",
            description = "Standard 20-minute maximum sustainable effort. Automatically updates your profile FTP to 95% of your average watts when finished!",
            segments = listOf(
                WorkoutSegment(300, 0.95f, 1.00f, 90, "Minutes 1–5: Pace Smart", listOf(
                    WorkoutCue(5, "Start right around your current FTP — don't blow up early!")
                )),
                WorkoutSegment(300, 1.00f, 1.03f, 90, "Minutes 6–10: Settle In", listOf(
                    WorkoutCue(5, "Hold steady — nudge up 1–2 resistance if you feel strong.")
                )),
                WorkoutSegment(300, 1.03f, 1.06f, 92, "Minutes 11–15: Dig Deep", listOf(
                    WorkoutCue(5, "Halfway done! Stay locked into the effort.")
                )),
                WorkoutSegment(300, 1.06f, 1.15f, 95, "Minutes 16–20: Empty the Tank", listOf(
                    WorkoutCue(5, "Final 5 minutes — leave nothing behind!")
                ))
            )
        ),
        Workout(
            id = "builtin_recovery_20",
            name = "20m Active Recovery Spin",
            category = "Recovery",
            description = "Easy Zone 1–2 flush ride to loosen sore legs without adding fatigue.",
            segments = listOf(
                WorkoutSegment(240, 0.42f, 0.52f, 82, "Easy Spin"),
                WorkoutSegment(720, 0.54f, 0.58f, 85, "Light Flush", listOf(WorkoutCue(5, "Keep resistance light and cadence smooth."))),
                WorkoutSegment(240, 0.52f, 0.38f, 78, "Gentle Cooldown")
            )
        ),
        Workout(
            id = "builtin_warmup_10",
            name = "10m Quick Warmup",
            category = "Warmup",
            description = "Progressive ramp with two short cadence spin-ups before a main session.",
            segments = listOf(
                WorkoutSegment(240, 0.42f, 0.65f, 85, "Easy Ramp"),
                WorkoutSegment(30, 0.95f, 0.95f, 100, "Spin-Up #1"),
                WorkoutSegment(90, 0.55f, 0.55f, 82, "Reset"),
                WorkoutSegment(30, 1.05f, 1.05f, 102, "Spin-Up #2"),
                WorkoutSegment(210, 0.60f, 0.72f, 88, "Ready to Ride")
            )
        ),
        Workout(
            id = "builtin_cooldown_10",
            name = "10m Post-Ride Cooldown",
            category = "Recovery",
            description = "Gradual power taper to bring your heart rate down smoothly.",
            segments = listOf(
                WorkoutSegment(600, 0.60f, 0.35f, 78, "Gradual Taper", listOf(WorkoutCue(5, "Ease off resistance every 2 minutes and stretch out.")))
            )
        ),
        Workout(
            id = "builtin_express_hiit_15",
            name = "15m Express HIIT Burn",
            category = "HIIT",
            description = "Short on time? Fast 3m warmup into 8 punchy 30s surges + 30s floats.",
            segments = buildList {
                add(WorkoutSegment(180, 0.48f, 0.75f, 88, "Fast Warmup", listOf(WorkoutCue(5, "Build cadence quickly — surges start at 3 minutes."))))
                for (i in 1..8) {
                    add(WorkoutSegment(30, 1.28f, 1.28f, 98, "HIIT Surge $i/8", listOf(WorkoutCue(1, "30 seconds hard — drive through the pedals!"))))
                    add(WorkoutSegment(30, 0.52f, 0.52f, 78, "Float $i/8"))
                }
                add(WorkoutSegment(240, 0.60f, 0.40f, 78, "Cooldown", listOf(WorkoutCue(5, "Awesome express burn — spin easy to recover."))))
            }
        ),
        Workout(
            id = "builtin_cadence_spinup_10",
            name = "10m Cadence & Spin-Up",
            category = "Endurance",
            description = "Crisp 10-minute leg opener with 3 smooth cadence builds — great before any ride.",
            segments = listOf(
                WorkoutSegment(180, 0.45f, 0.65f, 85, "Easy Wake-Up"),
                WorkoutSegment(60, 0.78f, 0.78f, 96, "Spin-Up #1", listOf(WorkoutCue(2, "Light gear, smooth fast legs at 95+ RPM."))),
                WorkoutSegment(60, 0.55f, 0.55f, 82, "Reset"),
                WorkoutSegment(60, 0.85f, 0.85f, 100, "Spin-Up #2", listOf(WorkoutCue(2, "Quick feet — no bouncing in the saddle!"))),
                WorkoutSegment(60, 0.55f, 0.55f, 82, "Reset"),
                WorkoutSegment(60, 0.92f, 0.92f, 104, "Spin-Up #3", listOf(WorkoutCue(2, "Final fast cadence build!"))),
                WorkoutSegment(120, 0.55f, 0.42f, 80, "Easy Finish")
            )
        )
    )

    /** Real cycling-science Normalized Intensity Factor (IF) estimate from FTP ratios. */
    fun estimateIntensityFactor(workout: Workout): Float {
        val total = workout.totalDurationSec.coerceAtLeast(1).toDouble()
        var weightedFourth = 0.0
        for (s in workout.segments) {
            val mid = ((s.startFtpRatio + s.endFtpRatio) * 0.5).coerceAtLeast(0.1)
            weightedFourth += s.durationSec * mid * mid * mid * mid
        }
        return Math.pow(weightedFourth / total, 0.25).toFloat()
    }

    /** Estimated Training Stress Score (TSS) for a rider at their current FTP. */
    fun estimateTss(workout: Workout): Int {
        val intensityFactor = estimateIntensityFactor(workout)
        val hours = workout.totalDurationSec / 3600.0
        return (hours * intensityFactor * intensityFactor * 100.0).roundToInt().coerceAtLeast(1)
    }

    fun generateQuickWorkout(durationMinutes: Int, style: String): Workout {
        val totalSec = durationMinutes.coerceIn(10, 90) * 60
        val warmupSec = (totalSec * 0.16f).roundToInt().coerceIn(120, 360)
        val cooldownSec = (totalSec * 0.12f).roundToInt().coerceIn(120, 300)
        val mainSec = (totalSec - warmupSec - cooldownSec).coerceAtLeast(180)

        val segments = mutableListOf<WorkoutSegment>()
        segments.add(WorkoutSegment(warmupSec, 0.45f, 0.70f, 85, "Warmup", listOf(WorkoutCue(5, "Warm up steadily."))))

        when (style) {
            "HIIT" -> {
                val blockDur = 90 // 30s hard + 60s easy
                val reps = (mainSec / blockDur).coerceAtLeast(3)
                for (i in 1..reps) {
                    segments.add(WorkoutSegment(30, 1.30f, 1.30f, 98, "Sprint $i/$reps", listOf(WorkoutCue(1, "Hard 30s effort!"))))
                    segments.add(WorkoutSegment(60, 0.52f, 0.52f, 78, "Recover $i/$reps"))
                }
            }
            "Sweet Spot" -> {
                val reps = (mainSec / 360).coerceAtLeast(2)
                val workSec = (mainSec * 0.72f / reps).roundToInt().coerceAtLeast(120)
                val restSec = ((mainSec - workSec * reps) / reps).coerceAtLeast(60)
                for (i in 1..reps) {
                    segments.add(WorkoutSegment(workSec, 0.90f, 0.90f, 88, "Sweet Spot $i/$reps", listOf(WorkoutCue(5, "Lock into 90% FTP."))))
                    segments.add(WorkoutSegment(restSec, 0.55f, 0.55f, 80, "Easy Spin"))
                }
            }
            "Climb" -> {
                val reps = (mainSec / 300).coerceAtLeast(2)
                val climbSec = (mainSec * 0.70f / reps).roundToInt().coerceAtLeast(120)
                val restSec = ((mainSec - climbSec * reps) / reps).coerceAtLeast(60)
                for (i in 1..reps) {
                    segments.add(WorkoutSegment(climbSec, 0.80f, 1.06f, 70, "Climb $i/$reps", listOf(WorkoutCue(5, "Add resistance gradually to the crest."))))
                    segments.add(WorkoutSegment(restSec, 0.55f, 0.55f, 85, "Descent"))
                }
            }
            else -> { // Zone 2 Endurance
                val blocks = (mainSec / 240).coerceAtLeast(2)
                val blockSec = mainSec / blocks
                for (i in 1..blocks) {
                    val ratio = if (i % 2 == 1) 0.67f else 0.78f
                    segments.add(WorkoutSegment(blockSec, ratio, ratio, 86, if (i % 2 == 1) "Zone 2 Base" else "Zone 3 Tempo"))
                }
            }
        }

        segments.add(WorkoutSegment(cooldownSec, 0.58f, 0.38f, 78, "Cooldown", listOf(WorkoutCue(5, "Great session — cool down smoothly."))))

        return Workout(
            id = "generated_${style.lowercase().replace(" ", "_")}_${durationMinutes}m",
            name = "${durationMinutes}m $style Builder",
            category = style,
            author = "CycleStudio Generator",
            description = "Auto-generated ${durationMinutes}-minute $style structured ride tailored to your FTP.",
            segments = segments
        )
    }
}
