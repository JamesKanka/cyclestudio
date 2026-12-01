package com.cyclestudio.app.data

import android.graphics.Color
import kotlin.math.roundToInt

enum class RideMode(val label: String) {
    FREE_RIDE("Just Ride"),
    WORKOUT("Structured Workout"),
    GPX_ROUTE("GPX Route"),
    VIDEO_RIDE("Video Ride"),
    ARCADE("Arcade Mode"),
    HUD_OVERLAY("Floating HUD")
}

data class RiderProfile(
    val id: Long = 0L,
    val name: String,
    val avatarColor: String = "#38BDF8",
    val ftpWatts: Int = 160,
    val weightKg: Float = 75f,
    val maxHr: Int = 185,
    val intervalsAthleteId: String = "",
    val intervalsApiKey: String = "",
    val stravaToken: String = "",
    val stravaClientId: String = "",
    val stravaClientSecret: String = "",
    val stravaRefreshToken: String = "",
    val stravaExpiresAt: Long = 0L,
    val photoPath: String = "",
    val createdAt: Long = System.currentTimeMillis()
) {
    val initials: String
        get() = name.trim()
            .split(Regex("\\s+"))
            .filter { it.isNotEmpty() }
            .take(2)
            .joinToString("") { it.first().uppercase() }
            .ifEmpty { "R" }

    val weightLbs: Int
        get() = (weightKg * 2.20462f).roundToInt()

    val hasStravaConnected: Boolean
        get() = stravaToken.isNotBlank() || (stravaClientId.isNotBlank() && stravaClientSecret.isNotBlank() && stravaRefreshToken.isNotBlank())

    val hasCloudSync: Boolean
        get() = (intervalsAthleteId.isNotBlank() && intervalsApiKey.isNotBlank()) || hasStravaConnected
}

data class TelemetrySample(
    val elapsedSec: Int,
    val watts: Float,
    val cadence: Int,
    val resistance: Int,
    val speedMph: Float,
    val distanceMiles: Float,
    val heartRateBpm: Int = 0
)

data class RideRecord(
    val id: Long = 0L,
    val userId: Long,
    val title: String,
    val mode: RideMode,
    val workoutId: String? = null,
    val startedAt: Long,
    val durationSec: Int,
    val totalKj: Float,
    val avgWatts: Float,
    val maxWatts: Float,
    val avgCadence: Int,
    val avgResistance: Int,
    val avgHr: Int = 0,
    val maxHr: Int = 0,
    val distanceMiles: Float,
    val calories: Int,
    val beforePhotoPath: String = "",
    val afterPhotoPath: String = "",
    val cardPhotoPath: String = "",
    val samples: List<TelemetrySample> = emptyList()
)

data class RiderStats(
    val totalRides: Int = 0,
    val totalDurationSec: Long = 0L,
    val totalKj: Float = 0f,
    val totalMiles: Float = 0f,
    val peakWatts: Float = 0f,
    val bestRideKj: Float = 0f,
    val longestRideSec: Int = 0,
    val currentStreakDays: Int = 0
)

data class LeaderboardEntry(
    val rider: RiderProfile,
    val ridesCount: Int,
    val totalKj: Float,
    val totalMiles: Float,
    val totalDurationSec: Long,
    val peakWatts: Float,
    val streakDays: Int,
    val arcadeGames: Int = 0,
    val arcadeScore: Int = 0
)

data class ArcadeScore(
    val id: Long = 0L,
    val userId: Long,
    val riderName: String = "",
    val riderColor: String = "#38BDF8",
    val gameName: String,
    val score: Int,
    val distanceMeters: Int,
    val peakWatts: Int,
    val photoPath: String = "",
    val playedAt: Long = System.currentTimeMillis()
)

data class FishingCatch(
    val id: Long = 0L,
    val userId: Long,
    val riderName: String = "",
    val riderColor: String = "#38BDF8",
    val species: String,
    val rarity: String,
    val weightLbs: Int,
    val points: Int,
    val caughtAt: Long = System.currentTimeMillis()
)

data class GrandPrixRun(
    val id: Long = 0L,
    val userId: Long,
    val riderName: String = "",
    val riderColor: String = "#38BDF8",
    val durationSec: Int, // 120 (2-Min) or 300 (5-Min)
    val totalMeters: Float,
    val avgPctFtp: Float,
    val peakWatts: Int,
    val progressSamples: List<Float> = emptyList(), // 1 Hz cumulative meters
    val playedAt: Long = System.currentTimeMillis()
)

data class CrownHolder(
    val workoutId: String,
    val title: String,
    val riderName: String,
    val riderColor: String,
    val totalKj: Float,
    val durationSec: Int
)

enum class HrZone(val zone: Int, val shortName: String, val label: String, val minRatio: Float, val colorHex: String) {
    Z1(1, "HR1", "Warmup", 0.00f, "#64748B"),
    Z2(2, "HR2", "Fat Burn", 0.60f, "#38BDF8"),
    Z3(3, "HR3", "Aerobic", 0.70f, "#22C55E"),
    Z4(4, "HR4", "Threshold", 0.80f, "#F97316"),
    Z5(5, "HR5", "Peak", 0.90f, "#EF4444");

    companion object {
        fun forBpm(bpm: Int, maxHr: Int): HrZone {
            val ratio = bpm.toFloat() / maxHr.coerceIn(120, 220).toFloat()
            return entries.lastOrNull { ratio >= it.minRatio } ?: Z1
        }
    }
}

enum class PowerZone(
    val zone: Int,
    val shortName: String,
    val label: String,
    val minFtpRatio: Float,
    val maxFtpRatio: Float,
    val colorHex: String
) {
    Z1(1, "Z1", "Active Recovery", 0.00f, 0.55f, "#64748B"),
    Z2(2, "Z2", "Endurance", 0.55f, 0.75f, "#38BDF8"),
    Z3(3, "Z3", "Tempo", 0.75f, 0.90f, "#22C55E"),
    Z4(4, "Z4", "Threshold", 0.90f, 1.05f, "#EAB308"),
    Z5(5, "Z5", "VO2 Max", 1.05f, 1.20f, "#F97316"),
    Z6(6, "Z6", "Anaerobic", 1.20f, 1.50f, "#EF4444"),
    Z7(7, "Z7", "Neuromuscular", 1.50f, 3.00f, "#C084FC");

    val colorInt: Int get() = Color.parseColor(colorHex)

    companion object {
        fun forWatts(watts: Float, ftpWatts: Int): PowerZone {
            val ftp = ftpWatts.coerceAtLeast(50).toFloat()
            val ratio = watts / ftp
            return entries.firstOrNull { ratio < it.maxFtpRatio } ?: Z7
        }

        fun forRatio(ratio: Float): PowerZone {
            return entries.firstOrNull { ratio < it.maxFtpRatio } ?: Z7
        }
    }
}

data class WorkoutCue(
    val offsetSec: Int,
    val message: String
)

data class WorkoutSegment(
    val durationSec: Int,
    val startFtpRatio: Float,
    val endFtpRatio: Float,
    val targetCadence: Int? = null,
    val label: String = "",
    val cues: List<WorkoutCue> = emptyList()
) {
    fun ftpRatioAt(offsetSec: Int): Float {
        if (durationSec <= 0) return startFtpRatio
        val frac = (offsetSec.toFloat() / durationSec.toFloat()).coerceIn(0f, 1f)
        return startFtpRatio + (endFtpRatio - startFtpRatio) * frac
    }
}

data class Workout(
    val id: String,
    val name: String,
    val category: String,
    val author: String = "CycleStudio Open Library",
    val description: String = "",
    val segments: List<WorkoutSegment>,
    val isCustomImport: Boolean = false
) {
    val totalDurationSec: Int get() = segments.sumOf { it.durationSec }
}

data class GpxPoint(
    val distanceMeters: Float,
    val elevationMeters: Float,
    val gradePercent: Float
)

data class GpxRoute(
    val id: String,
    val name: String,
    val region: String,
    val description: String,
    val points: List<GpxPoint>,
    val isCustomImport: Boolean = false
) {
    val totalDistanceMeters: Float get() = points.lastOrNull()?.distanceMeters ?: 0f
    val totalDistanceMiles: Float get() = totalDistanceMeters / 1609.344f
    val totalElevationGainMeters: Float
        get() {
            var gain = 0f
            for (i in 1 until points.size) {
                val diff = points[i].elevationMeters - points[i - 1].elevationMeters
                if (diff > 0f) gain += diff
            }
            return gain
        }
    val totalElevationGainFeet: Int get() = (totalElevationGainMeters * 3.28084f).roundToInt()

    fun pointAtDistance(distMeters: Float): GpxPoint {
        if (points.isEmpty()) return GpxPoint(0f, 0f, 0f)
        val clamped = distMeters.coerceIn(0f, totalDistanceMeters)
        var lo = 0
        var hi = points.lastIndex
        while (lo < hi) {
            val mid = (lo + hi) / 2
            if (points[mid].distanceMeters < clamped) lo = mid + 1 else hi = mid
        }
        val idx = lo
        if (idx == 0) return points.first()
        val prev = points[idx - 1]
        val next = points[idx]
        val span = (next.distanceMeters - prev.distanceMeters).coerceAtLeast(0.1f)
        val t = ((clamped - prev.distanceMeters) / span).coerceIn(0f, 1f)
        return GpxPoint(
            distanceMeters = clamped,
            elevationMeters = prev.elevationMeters + (next.elevationMeters - prev.elevationMeters) * t,
            gradePercent = prev.gradePercent + (next.gradePercent - prev.gradePercent) * t
        )
    }
}
