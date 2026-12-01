package com.cyclestudio.app.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import org.json.JSONArray
import java.util.Calendar

class CycleDatabase(context: Context) : SQLiteOpenHelper(context, DB_NAME, null, DB_VERSION) {
    companion object {
        private const val DB_NAME = "cyclestudio.db"
        private const val DB_VERSION = 7

        val AVATAR_COLORS = listOf(
            "#38BDF8", // Sky
            "#A78BFA", // Violet
            "#10B981", // Emerald
            "#FB923C", // Orange
            "#F43F5E", // Rose
            "#FACC15", // Yellow
            "#2DD4BF"  // Teal
        )
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE users (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                name TEXT NOT NULL,
                avatar_color TEXT NOT NULL,
                ftp_watts INTEGER NOT NULL,
                weight_kg REAL NOT NULL,
                max_hr INTEGER NOT NULL DEFAULT 185,
                intervals_athlete_id TEXT NOT NULL DEFAULT '',
                intervals_api_key TEXT NOT NULL DEFAULT '',
                strava_token TEXT NOT NULL DEFAULT '',
                strava_client_id TEXT NOT NULL DEFAULT '',
                strava_client_secret TEXT NOT NULL DEFAULT '',
                strava_refresh_token TEXT NOT NULL DEFAULT '',
                strava_expires_at INTEGER NOT NULL DEFAULT 0,
                photo_path TEXT NOT NULL DEFAULT '',
                created_at INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE rides (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                user_id INTEGER NOT NULL,
                title TEXT NOT NULL,
                mode TEXT NOT NULL,
                workout_id TEXT,
                started_at INTEGER NOT NULL,
                duration_sec INTEGER NOT NULL,
                total_kj REAL NOT NULL,
                avg_watts REAL NOT NULL,
                max_watts REAL NOT NULL,
                avg_cadence INTEGER NOT NULL,
                avg_resistance INTEGER NOT NULL,
                avg_hr INTEGER NOT NULL DEFAULT 0,
                max_hr INTEGER NOT NULL DEFAULT 0,
                distance_miles REAL NOT NULL,
                calories INTEGER NOT NULL,
                before_photo_path TEXT NOT NULL DEFAULT '',
                after_photo_path TEXT NOT NULL DEFAULT '',
                card_photo_path TEXT NOT NULL DEFAULT '',
                samples_json TEXT NOT NULL,
                FOREIGN KEY(user_id) REFERENCES users(id) ON DELETE CASCADE
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX idx_rides_user_started ON rides(user_id, started_at DESC)")
        db.execSQL("CREATE INDEX idx_rides_user_workout ON rides(user_id, workout_id)")
        createArcadeTable(db)
        createFishingTable(db)
        createGrandPrixTable(db)

        val now = System.currentTimeMillis()
        val defaults = listOf(
            Quad("Rider 1", "#38BDF8", 160, 72f),
            Quad("Rider 2", "#A78BFA", 135, 64f),
            Quad("Guest", "#10B981", 120, 68f)
        )
        for (d in defaults) {
            val cv = ContentValues().apply {
                put("name", d.name)
                put("avatar_color", d.color)
                put("ftp_watts", d.ftp)
                put("weight_kg", d.weight)
                put("max_hr", 185)
                put("created_at", now)
            }
            db.insert("users", null, cv)
        }
    }

    private data class Quad(val name: String, val color: String, val ftp: Int, val weight: Float)

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            runCatching { db.execSQL("ALTER TABLE users ADD COLUMN max_hr INTEGER NOT NULL DEFAULT 185") }
            runCatching { db.execSQL("ALTER TABLE users ADD COLUMN intervals_athlete_id TEXT NOT NULL DEFAULT ''") }
            runCatching { db.execSQL("ALTER TABLE users ADD COLUMN intervals_api_key TEXT NOT NULL DEFAULT ''") }
            runCatching { db.execSQL("ALTER TABLE users ADD COLUMN strava_token TEXT NOT NULL DEFAULT ''") }
            runCatching { db.execSQL("ALTER TABLE rides ADD COLUMN avg_hr INTEGER NOT NULL DEFAULT 0") }
            runCatching { db.execSQL("ALTER TABLE rides ADD COLUMN max_hr INTEGER NOT NULL DEFAULT 0") }
            createArcadeTable(db)
        }
        if (oldVersion < 3) {
            runCatching { db.execSQL("ALTER TABLE users ADD COLUMN photo_path TEXT NOT NULL DEFAULT ''") }
            runCatching { db.execSQL("ALTER TABLE rides ADD COLUMN before_photo_path TEXT NOT NULL DEFAULT ''") }
            runCatching { db.execSQL("ALTER TABLE rides ADD COLUMN after_photo_path TEXT NOT NULL DEFAULT ''") }
            runCatching { db.execSQL("ALTER TABLE rides ADD COLUMN card_photo_path TEXT NOT NULL DEFAULT ''") }
            runCatching { db.execSQL("ALTER TABLE arcade_scores ADD COLUMN photo_path TEXT NOT NULL DEFAULT ''") }
        }
        if (oldVersion < 4) {
            runCatching { db.execSQL("ALTER TABLE users ADD COLUMN strava_client_id TEXT NOT NULL DEFAULT ''") }
            runCatching { db.execSQL("ALTER TABLE users ADD COLUMN strava_client_secret TEXT NOT NULL DEFAULT ''") }
            runCatching { db.execSQL("ALTER TABLE users ADD COLUMN strava_refresh_token TEXT NOT NULL DEFAULT ''") }
            runCatching { db.execSQL("ALTER TABLE users ADD COLUMN strava_expires_at INTEGER NOT NULL DEFAULT 0") }
        }
        if (oldVersion < 5) {
            createFishingTable(db)
        }
        if (oldVersion < 6) {
            createGrandPrixTable(db)
        }
    }

    private fun createGrandPrixTable(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS grand_prix_runs (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                user_id INTEGER NOT NULL,
                duration_sec INTEGER NOT NULL,
                total_meters REAL NOT NULL,
                avg_pct_ftp REAL NOT NULL,
                peak_watts INTEGER NOT NULL,
                samples_json TEXT NOT NULL,
                played_at INTEGER NOT NULL,
                FOREIGN KEY(user_id) REFERENCES users(id) ON DELETE CASCADE
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_gp_user_dur ON grand_prix_runs(user_id, duration_sec, total_meters DESC)")
    }

    private fun createFishingTable(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS fishing_catches (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                user_id INTEGER NOT NULL,
                species TEXT NOT NULL,
                rarity TEXT NOT NULL,
                weight_lbs INTEGER NOT NULL,
                points INTEGER NOT NULL,
                caught_at INTEGER NOT NULL,
                FOREIGN KEY(user_id) REFERENCES users(id) ON DELETE CASCADE
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_fishing_weight ON fishing_catches(weight_lbs DESC)")
    }

    private fun createArcadeTable(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS arcade_scores (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                user_id INTEGER NOT NULL,
                game_name TEXT NOT NULL,
                score INTEGER NOT NULL,
                distance_m INTEGER NOT NULL,
                peak_watts INTEGER NOT NULL,
                photo_path TEXT NOT NULL DEFAULT '',
                played_at INTEGER NOT NULL,
                FOREIGN KEY(user_id) REFERENCES users(id) ON DELETE CASCADE
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_arcade_game_score ON arcade_scores(game_name, score DESC)")
    }

    private val userColumns = "id, name, avatar_color, ftp_watts, weight_kg, max_hr, intervals_athlete_id, intervals_api_key, strava_token, strava_client_id, strava_client_secret, strava_refresh_token, strava_expires_at, photo_path, created_at"

    fun getAllUsers(): List<RiderProfile> {
        val list = mutableListOf<RiderProfile>()
        readableDatabase.rawQuery("SELECT $userColumns FROM users ORDER BY id ASC", null).use { c ->
            while (c.moveToNext()) list.add(readUserCursor(c))
        }
        return list
    }

    fun getUserById(userId: Long): RiderProfile? {
        readableDatabase.rawQuery("SELECT $userColumns FROM users WHERE id = ?", arrayOf(userId.toString())).use { c ->
            if (c.moveToFirst()) return readUserCursor(c)
        }
        return null
    }

    private fun readUserCursor(c: android.database.Cursor): RiderProfile = RiderProfile(
        id = c.getLong(0),
        name = c.getString(1),
        avatarColor = c.getString(2),
        ftpWatts = c.getInt(3),
        weightKg = c.getFloat(4),
        maxHr = c.getInt(5),
        intervalsAthleteId = c.getString(6) ?: "",
        intervalsApiKey = c.getString(7) ?: "",
        stravaToken = c.getString(8) ?: "",
        stravaClientId = c.getString(9) ?: "",
        stravaClientSecret = c.getString(10) ?: "",
        stravaRefreshToken = c.getString(11) ?: "",
        stravaExpiresAt = c.getLong(12),
        photoPath = c.getString(13) ?: "",
        createdAt = c.getLong(14)
    )

    fun createUser(
        name: String,
        avatarColor: String,
        ftpWatts: Int,
        weightKg: Float,
        maxHr: Int = 185,
        intervalsAthleteId: String = "",
        intervalsApiKey: String = "",
        stravaToken: String = "",
        photoPath: String = ""
    ): RiderProfile {
        val now = System.currentTimeMillis()
        val cleanName = name.trim().ifEmpty { "Rider" }
        val cv = ContentValues().apply {
            put("name", cleanName)
            put("avatar_color", avatarColor)
            put("ftp_watts", ftpWatts.coerceIn(50, 500))
            put("weight_kg", weightKg.coerceIn(25f, 200f))
            put("max_hr", maxHr.coerceIn(120, 220))
            put("intervals_athlete_id", intervalsAthleteId.trim())
            put("intervals_api_key", intervalsApiKey.trim())
            put("strava_token", stravaToken.trim())
            put("photo_path", photoPath)
            put("created_at", now)
        }
        val id = writableDatabase.insert("users", null, cv)
        return RiderProfile(
            id = id, name = cleanName, avatarColor = avatarColor,
            ftpWatts = ftpWatts.coerceIn(50, 500), weightKg = weightKg.coerceIn(25f, 200f),
            maxHr = maxHr.coerceIn(120, 220), intervalsAthleteId = intervalsAthleteId.trim(),
            intervalsApiKey = intervalsApiKey.trim(), stravaToken = stravaToken.trim(),
            photoPath = photoPath, createdAt = now
        )
    }

    fun updateUser(profile: RiderProfile) {
        val cv = ContentValues().apply {
            put("name", profile.name.trim().ifEmpty { "Rider" })
            put("avatar_color", profile.avatarColor)
            put("ftp_watts", profile.ftpWatts.coerceIn(50, 500))
            put("weight_kg", profile.weightKg.coerceIn(25f, 200f))
            put("max_hr", profile.maxHr.coerceIn(120, 220))
            put("intervals_athlete_id", profile.intervalsAthleteId.trim())
            put("intervals_api_key", profile.intervalsApiKey.trim())
            put("strava_token", profile.stravaToken.trim())
            put("strava_client_id", profile.stravaClientId.trim())
            put("strava_client_secret", profile.stravaClientSecret.trim())
            put("strava_refresh_token", profile.stravaRefreshToken.trim())
            put("strava_expires_at", profile.stravaExpiresAt)
            put("photo_path", profile.photoPath)
        }
        writableDatabase.update("users", cv, "id = ?", arrayOf(profile.id.toString()))
    }

    fun updateUserPhoto(userId: Long, photoPath: String) {
        val cv = ContentValues().apply { put("photo_path", photoPath) }
        writableDatabase.update("users", cv, "id = ?", arrayOf(userId.toString()))
    }

    fun deleteUser(userId: Long) {
        writableDatabase.delete("arcade_scores", "user_id = ?", arrayOf(userId.toString()))
        writableDatabase.delete("rides", "user_id = ?", arrayOf(userId.toString()))
        writableDatabase.delete("users", "id = ?", arrayOf(userId.toString()))
    }

    fun saveRide(ride: RideRecord): Long {
        val cv = ContentValues().apply {
            put("user_id", ride.userId)
            put("title", ride.title)
            put("mode", ride.mode.name)
            put("workout_id", ride.workoutId)
            put("started_at", ride.startedAt)
            put("duration_sec", ride.durationSec)
            put("total_kj", ride.totalKj)
            put("avg_watts", ride.avgWatts)
            put("max_watts", ride.maxWatts)
            put("avg_cadence", ride.avgCadence)
            put("avg_resistance", ride.avgResistance)
            put("avg_hr", ride.avgHr)
            put("max_hr", ride.maxHr)
            put("distance_miles", ride.distanceMiles)
            put("calories", ride.calories)
            put("before_photo_path", ride.beforePhotoPath)
            put("after_photo_path", ride.afterPhotoPath)
            put("card_photo_path", ride.cardPhotoPath)
            put("samples_json", serializeSamples(ride.samples))
        }
        return writableDatabase.insert("rides", null, cv)
    }

    fun updateRidePhotos(rideId: Long, beforePath: String, afterPath: String, cardPath: String) {
        val cv = ContentValues().apply {
            put("before_photo_path", beforePath)
            put("after_photo_path", afterPath)
            put("card_photo_path", cardPath)
        }
        writableDatabase.update("rides", cv, "id = ?", arrayOf(rideId.toString()))
    }

    fun updateRideTitle(rideId: Long, newTitle: String) {
        val clean = newTitle.trim().take(90)
        if (clean.isEmpty()) return
        val cv = ContentValues().apply { put("title", clean) }
        writableDatabase.update("rides", cv, "id = ?", arrayOf(rideId.toString()))
    }

    fun deleteRide(rideId: Long) {
        writableDatabase.delete("rides", "id = ?", arrayOf(rideId.toString()))
    }

    fun getRidesForUser(userId: Long, includeSamples: Boolean = false, sinceMs: Long = 0L): List<RideRecord> {
        val list = mutableListOf<RideRecord>()
        val cols = if (includeSamples) {
            "id, user_id, title, mode, workout_id, started_at, duration_sec, total_kj, avg_watts, max_watts, avg_cadence, avg_resistance, avg_hr, max_hr, distance_miles, calories, before_photo_path, after_photo_path, card_photo_path, samples_json"
        } else {
            "id, user_id, title, mode, workout_id, started_at, duration_sec, total_kj, avg_watts, max_watts, avg_cadence, avg_resistance, avg_hr, max_hr, distance_miles, calories, before_photo_path, after_photo_path, card_photo_path"
        }
        readableDatabase.rawQuery(
            "SELECT $cols FROM rides WHERE user_id = ? AND started_at >= ? ORDER BY started_at DESC",
            arrayOf(userId.toString(), sinceMs.toString())
        ).use { c ->
            while (c.moveToNext()) {
                val samples = if (includeSamples) deserializeSamples(c.getString(19)) else emptyList()
                list.add(readRideCursor(c, samples))
            }
        }
        return list
    }

    fun getRideById(rideId: Long): RideRecord? {
        readableDatabase.rawQuery(
            "SELECT id, user_id, title, mode, workout_id, started_at, duration_sec, total_kj, avg_watts, max_watts, avg_cadence, avg_resistance, avg_hr, max_hr, distance_miles, calories, before_photo_path, after_photo_path, card_photo_path, samples_json FROM rides WHERE id = ?",
            arrayOf(rideId.toString())
        ).use { c ->
            if (c.moveToFirst()) return readRideCursor(c, deserializeSamples(c.getString(19)))
        }
        return null
    }

    private fun readRideCursor(c: android.database.Cursor, samples: List<TelemetrySample>): RideRecord = RideRecord(
        id = c.getLong(0),
        userId = c.getLong(1),
        title = c.getString(2),
        mode = runCatching { RideMode.valueOf(c.getString(3)) }.getOrDefault(RideMode.FREE_RIDE),
        workoutId = c.getString(4),
        startedAt = c.getLong(5),
        durationSec = c.getInt(6),
        totalKj = c.getFloat(7),
        avgWatts = c.getFloat(8),
        maxWatts = c.getFloat(9),
        avgCadence = c.getInt(10),
        avgResistance = c.getInt(11),
        avgHr = c.getInt(12),
        maxHr = c.getInt(13),
        distanceMiles = c.getFloat(14),
        calories = c.getInt(15),
        beforePhotoPath = c.getString(16) ?: "",
        afterPhotoPath = c.getString(17) ?: "",
        cardPhotoPath = c.getString(18) ?: "",
        samples = samples
    )

    fun getBestGhostRide(userId: Long?, workoutId: String): Pair<RideRecord, RiderProfile?>? {
        val sql = if (userId != null) {
            "SELECT id, user_id, title, mode, workout_id, started_at, duration_sec, total_kj, avg_watts, max_watts, avg_cadence, avg_resistance, avg_hr, max_hr, distance_miles, calories, before_photo_path, after_photo_path, card_photo_path, samples_json FROM rides WHERE user_id = ? AND workout_id = ? ORDER BY total_kj DESC LIMIT 1"
        } else {
            "SELECT id, user_id, title, mode, workout_id, started_at, duration_sec, total_kj, avg_watts, max_watts, avg_cadence, avg_resistance, avg_hr, max_hr, distance_miles, calories, before_photo_path, after_photo_path, card_photo_path, samples_json FROM rides WHERE workout_id = ? ORDER BY total_kj DESC LIMIT 1"
        }
        val args = if (userId != null) arrayOf(userId.toString(), workoutId) else arrayOf(workoutId)
        readableDatabase.rawQuery(sql, args).use { c ->
            if (c.moveToFirst()) {
                val ride = readRideCursor(c, deserializeSamples(c.getString(19)))
                return ride to getUserById(ride.userId)
            }
        }
        return null
    }

    fun getStatsForUser(userId: Long, sinceMs: Long = 0L): RiderStats {
        val rides = getRidesForUser(userId, includeSamples = false, sinceMs = sinceMs)
        val (_, _, arcPeakW) = getArcadeSummaryForUser(userId, sinceMs = sinceMs)
        val allRidesForStreak = if (sinceMs > 0L) getRidesForUser(userId, includeSamples = false, sinceMs = 0L) else rides
        val allTimestamps = allRidesForStreak.map { it.startedAt } + getArcadeTimestampsForUser(userId)
        val streak = computeStreakDaysFromTimestamps(allTimestamps)
        if (rides.isEmpty() && arcPeakW == 0 && streak == 0) return RiderStats()
        return RiderStats(
            totalRides = rides.size,
            totalDurationSec = rides.sumOf { it.durationSec.toLong() },
            totalKj = rides.sumOf { it.totalKj.toDouble() }.toFloat(),
            totalMiles = rides.sumOf { it.distanceMiles.toDouble() }.toFloat(),
            peakWatts = maxOf(rides.maxOfOrNull { it.maxWatts } ?: 0f, arcPeakW.toFloat()),
            bestRideKj = rides.maxOfOrNull { it.totalKj } ?: 0f,
            longestRideSec = rides.maxOfOrNull { it.durationSec } ?: 0,
            currentStreakDays = streak
        )
    }

    fun getArcadeSummaryForUser(userId: Long, sinceMs: Long = 0L): Triple<Int, Int, Int> {
        readableDatabase.rawQuery(
            "SELECT COUNT(*), COALESCE(SUM(score), 0), COALESCE(MAX(peak_watts), 0) FROM arcade_scores WHERE user_id = ? AND played_at >= ?",
            arrayOf(userId.toString(), sinceMs.toString())
        ).use { c ->
            if (c.moveToFirst()) {
                return Triple(c.getInt(0), c.getInt(1), c.getInt(2))
            }
        }
        return Triple(0, 0, 0)
    }

    private fun getArcadeTimestampsForUser(userId: Long): List<Long> {
        val list = mutableListOf<Long>()
        readableDatabase.rawQuery(
            "SELECT played_at FROM arcade_scores WHERE user_id = ?",
            arrayOf(userId.toString())
        ).use { c ->
            while (c.moveToNext()) list.add(c.getLong(0))
        }
        return list
    }

    fun getFamilyLeaderboard(sinceMs: Long = 0L): List<LeaderboardEntry> {
        return getAllUsers().map { rider ->
            val st = getStatsForUser(rider.id, sinceMs = sinceMs)
            val (arcGames, arcScore, arcPeakW) = getArcadeSummaryForUser(rider.id, sinceMs = sinceMs)
            val allRideTimes = getRidesForUser(rider.id, includeSamples = false, sinceMs = 0L).map { it.startedAt }
            val combinedStreak = computeStreakDaysFromTimestamps(allRideTimes + getArcadeTimestampsForUser(rider.id))
            LeaderboardEntry(
                rider = rider,
                ridesCount = st.totalRides,
                totalKj = st.totalKj,
                totalMiles = st.totalMiles,
                totalDurationSec = st.totalDurationSec,
                peakWatts = maxOf(st.peakWatts, arcPeakW.toFloat()),
                streakDays = maxOf(st.currentStreakDays, combinedStreak),
                arcadeGames = arcGames,
                arcadeScore = arcScore
            )
        }.sortedWith(
            compareByDescending<LeaderboardEntry> { it.totalKj }
                .thenByDescending { it.arcadeScore }
                .thenByDescending { it.ridesCount + it.arcadeGames }
        )
    }

    fun getWorkoutCrowns(): List<CrownHolder> {
        val crowns = mutableListOf<CrownHolder>()
        readableDatabase.rawQuery(
            """
            SELECT r.workout_id, r.title, u.name, u.avatar_color, MAX(r.total_kj) as best_kj, r.duration_sec
            FROM rides r
            JOIN users u ON r.user_id = u.id
            WHERE r.workout_id IS NOT NULL AND r.workout_id != ''
            GROUP BY r.workout_id
            ORDER BY best_kj DESC
            LIMIT 12
            """.trimIndent(),
            null
        ).use { c ->
            while (c.moveToNext()) {
                crowns.add(CrownHolder(c.getString(0), c.getString(1), c.getString(2), c.getString(3), c.getFloat(4), c.getInt(5)))
            }
        }
        return crowns
    }

    fun getHighestScoreForGame(gameName: String): Int {
        readableDatabase.rawQuery(
            "SELECT MAX(score) FROM arcade_scores WHERE game_name = ?",
            arrayOf(gameName)
        ).use { c ->
            if (c.moveToFirst() && !c.isNull(0)) return c.getInt(0)
        }
        return 0
    }

    fun saveArcadeScore(userId: Long, gameName: String, score: Int, distanceMeters: Int, peakWatts: Int, photoPath: String = ""): Long {
        if (score <= 0) return -1L
        val cv = ContentValues().apply {
            put("user_id", userId)
            put("game_name", gameName)
            put("score", score)
            put("distance_m", distanceMeters)
            put("peak_watts", peakWatts)
            put("photo_path", photoPath)
            put("played_at", System.currentTimeMillis())
        }
        val id = writableDatabase.insert("arcade_scores", null, cv)
        com.cyclestudio.app.export.CloudScoreboardSync.syncNowAsync()
        return id
    }

    fun updateArcadeScorePhoto(scoreId: Long, photoPath: String) {
        val cv = ContentValues().apply { put("photo_path", photoPath) }
        writableDatabase.update("arcade_scores", cv, "id = ?", arrayOf(scoreId.toString()))
    }

    fun getFamilyRecordWeight(species: String): Int {
        readableDatabase.rawQuery(
            "SELECT MAX(weight_lbs) FROM fishing_catches WHERE species = ?",
            arrayOf(species)
        ).use { c ->
            if (c.moveToFirst() && !c.isNull(0)) return c.getInt(0)
        }
        return 0
    }

    fun saveFishingCatch(userId: Long, species: String, rarity: String, weightLbs: Int, points: Int): Long {
        val cv = ContentValues().apply {
            put("user_id", userId)
            put("species", species)
            put("rarity", rarity)
            put("weight_lbs", weightLbs)
            put("points", points)
            put("caught_at", System.currentTimeMillis())
        }
        return writableDatabase.insert("fishing_catches", null, cv)
    }

    fun getBiggestFishingCatches(limit: Int = 6): List<FishingCatch> {
        val list = mutableListOf<FishingCatch>()
        readableDatabase.rawQuery(
            """
            SELECT f.id, f.user_id, u.name, u.avatar_color, f.species, f.rarity, f.weight_lbs, f.points, f.caught_at
            FROM fishing_catches f
            JOIN users u ON f.user_id = u.id
            ORDER BY f.weight_lbs DESC
            LIMIT $limit
            """.trimIndent(),
            null
        ).use { c ->
            while (c.moveToNext()) {
                list.add(
                    FishingCatch(
                        id = c.getLong(0),
                        userId = c.getLong(1),
                        riderName = c.getString(2),
                        riderColor = c.getString(3),
                        species = c.getString(4),
                        rarity = c.getString(5),
                        weightLbs = c.getInt(6),
                        points = c.getInt(7),
                        caughtAt = c.getLong(8)
                    )
                )
            }
        }
        return list
    }

    fun saveGrandPrixRun(
        userId: Long,
        durationSec: Int,
        totalMeters: Float,
        avgPctFtp: Float,
        peakWatts: Int,
        progressSamples: List<Float>
    ): Long {
        val arr = JSONArray()
        for (m in progressSamples) arr.put(String.format("%.1f", m).toDouble())
        val cv = ContentValues().apply {
            put("user_id", userId)
            put("duration_sec", durationSec)
            put("total_meters", totalMeters)
            put("avg_pct_ftp", avgPctFtp)
            put("peak_watts", peakWatts)
            put("samples_json", arr.toString())
            put("played_at", System.currentTimeMillis())
        }
        return writableDatabase.insert("grand_prix_runs", null, cv)
    }

    fun getBestGrandPrixRunsByRider(durationSec: Int): Map<Long, GrandPrixRun> {
        val map = mutableMapOf<Long, GrandPrixRun>()
        readableDatabase.rawQuery(
            """
            SELECT g.id, g.user_id, u.name, u.avatar_color, g.duration_sec, g.total_meters, g.avg_pct_ftp, g.peak_watts, g.samples_json, g.played_at
            FROM grand_prix_runs g
            JOIN users u ON g.user_id = u.id
            WHERE g.duration_sec = ?
            ORDER BY g.total_meters DESC
            """.trimIndent(),
            arrayOf(durationSec.toString())
        ).use { c ->
            while (c.moveToNext()) {
                val uid = c.getLong(1)
                if (!map.containsKey(uid)) {
                    val samples = mutableListOf<Float>()
                    runCatching {
                        val arr = JSONArray(c.getString(8))
                        for (i in 0 until arr.length()) samples.add(arr.getDouble(i).toFloat())
                    }
                    map[uid] = GrandPrixRun(
                        id = c.getLong(0),
                        userId = uid,
                        riderName = c.getString(2),
                        riderColor = c.getString(3),
                        durationSec = c.getInt(4),
                        totalMeters = c.getFloat(5),
                        avgPctFtp = c.getFloat(6),
                        peakWatts = c.getInt(7),
                        progressSamples = samples,
                        playedAt = c.getLong(9)
                    )
                }
            }
        }
        return map
    }

    fun getTopArcadeScores(gameName: String? = null, limit: Int = 10, sinceMs: Long = 0L): List<ArcadeScore> {
        val list = mutableListOf<ArcadeScore>()
        val conditions = mutableListOf<String>()
        val argList = mutableListOf<String>()
        if (gameName != null) {
            conditions.add("a.game_name = ?")
            argList.add(gameName)
        }
        if (sinceMs > 0L) {
            conditions.add("a.played_at >= ?")
            argList.add(sinceMs.toString())
        }
        val where = if (conditions.isNotEmpty()) "WHERE " + conditions.joinToString(" AND ") else ""
        val args = if (argList.isNotEmpty()) argList.toTypedArray() else null
        readableDatabase.rawQuery(
            """
            SELECT a.id, a.user_id, u.name, u.avatar_color, a.game_name, a.score, a.distance_m, a.peak_watts, a.photo_path, a.played_at
            FROM arcade_scores a
            JOIN users u ON a.user_id = u.id
            $where
            ORDER BY a.score DESC
            LIMIT $limit
            """.trimIndent(),
            args
        ).use { c ->
            while (c.moveToNext()) {
                list.add(
                    ArcadeScore(
                        id = c.getLong(0), userId = c.getLong(1), riderName = c.getString(2),
                        riderColor = c.getString(3), gameName = c.getString(4), score = c.getInt(5),
                        distanceMeters = c.getInt(6), peakWatts = c.getInt(7),
                        photoPath = c.getString(8) ?: "", playedAt = c.getLong(9)
                    )
                )
            }
        }
        return list
    }

    private fun computeStreakDays(rides: List<RideRecord>): Int =
        computeStreakDaysFromTimestamps(rides.map { it.startedAt })

    private fun computeStreakDaysFromTimestamps(timestamps: List<Long>): Int {
        if (timestamps.isEmpty()) return 0
        val daysSet = HashSet<Long>()
        val cal = Calendar.getInstance()
        for (ts in timestamps) {
            cal.timeInMillis = ts
            daysSet.add(cal.get(Calendar.YEAR) * 1000L + cal.get(Calendar.DAY_OF_YEAR))
        }
        var streak = 0
        cal.timeInMillis = System.currentTimeMillis()
        var dayKey = cal.get(Calendar.YEAR) * 1000L + cal.get(Calendar.DAY_OF_YEAR)
        if (!daysSet.contains(dayKey)) {
            cal.add(Calendar.DAY_OF_YEAR, -1)
            dayKey = cal.get(Calendar.YEAR) * 1000L + cal.get(Calendar.DAY_OF_YEAR)
        }
        while (daysSet.contains(dayKey)) {
            streak++
            cal.add(Calendar.DAY_OF_YEAR, -1)
            dayKey = cal.get(Calendar.YEAR) * 1000L + cal.get(Calendar.DAY_OF_YEAR)
        }
        return streak
    }

    private fun serializeSamples(samples: List<TelemetrySample>): String {
        val arr = JSONArray()
        for (s in samples) {
            val row = JSONArray()
            row.put(s.elapsedSec)
            row.put(String.format("%.1f", s.watts).toDouble())
            row.put(s.cadence)
            row.put(s.resistance)
            row.put(String.format("%.2f", s.speedMph).toDouble())
            row.put(String.format("%.3f", s.distanceMiles).toDouble())
            row.put(s.heartRateBpm)
            arr.put(row)
        }
        return arr.toString()
    }

    private fun deserializeSamples(json: String?): List<TelemetrySample> {
        if (json.isNullOrBlank()) return emptyList()
        val result = mutableListOf<TelemetrySample>()
        try {
            val arr = JSONArray(json)
            for (i in 0 until arr.length()) {
                val row = arr.getJSONArray(i)
                result.add(
                    TelemetrySample(
                        elapsedSec = row.getInt(0),
                        watts = row.getDouble(1).toFloat(),
                        cadence = row.getInt(2),
                        resistance = row.getInt(3),
                        speedMph = row.getDouble(4).toFloat(),
                        distanceMiles = row.getDouble(5).toFloat(),
                        heartRateBpm = if (row.length() > 6) row.getInt(6) else 0
                    )
                )
            }
        } catch (_: Exception) {
        }
        return result
    }
}
