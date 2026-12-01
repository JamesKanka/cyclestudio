package com.cyclestudio.app.export

import android.content.Context
import android.util.Log
import com.cyclestudio.app.data.FavoriteVideoStore
import com.cyclestudio.app.data.SavedVideo
import com.cyclestudio.app.service.RideSessionManager
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Calendar
import java.util.concurrent.Executors
import kotlin.math.roundToInt

/**
 * Privacy-first Cloud Sync between CycleStudio on the Peloton and an optional remote
 * Family Scoreboard (Cloudflare Worker + D1 SQLite).
 *
 * Syncs ONLY family stats, Weekly/Monthly/Lifetime scoreboard standings, Weekly Goal progress,
 * Arcade high scores, Workout crowns, and recent ride summaries. ZERO photos leave home Wi-Fi.
 * Also pulls any remote YouTube Favorite URLs queued from outside the home network!
 */
object CloudScoreboardSync {
    private const val TAG = "CloudScoreboardSync"
    private const val PREFS_NAME = "cyclestudio_prefs"
    private const val KEY_CLOUD_URL = "cloud_scoreboard_url"
    private const val KEY_CLOUD_TOKEN = "cloud_scoreboard_token"
    private const val KEY_LAST_SYNC_MS = "cloud_scoreboard_last_sync_ms"

    const val DEFAULT_CLOUD_URL = ""

    private val io = Executors.newSingleThreadExecutor()
    @Volatile
    private var lastAutoSyncMs = 0L

    fun getCloudUrl(context: Context = RideSessionManager.context()): String =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_CLOUD_URL, DEFAULT_CLOUD_URL)?.trim()?.trimEnd('/')
            ?.ifBlank { DEFAULT_CLOUD_URL } ?: DEFAULT_CLOUD_URL

    fun getSyncToken(context: Context = RideSessionManager.context()): String =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_CLOUD_TOKEN, "")?.trim().orEmpty()

    fun getLastSyncMs(context: Context = RideSessionManager.context()): Long =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getLong(KEY_LAST_SYNC_MS, 0L)

    fun configure(context: Context, cloudUrl: String, syncToken: String) {
        val cleanUrl = cloudUrl.trim().trimEnd('/')
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putString(KEY_CLOUD_URL, cleanUrl)
            .putString(KEY_CLOUD_TOKEN, syncToken.trim())
            .apply()
    }

    fun isConfigured(context: Context = RideSessionManager.context()): Boolean =
        getCloudUrl(context).isNotBlank() && getSyncToken(context).isNotBlank()

    /** Builds the privacy-first Family Scoreboard snapshot JSON (zero photos or secrets). */
    fun buildScoreboardSnapshotJson(): JSONObject {
        val db = RideSessionManager.db
        val weekStart = startOfWeekMs()
        val monthStart = startOfMonthMs()

        fun encodeBoard(sinceMs: Long): JSONArray {
            val arr = JSONArray()
            for (e in db.getFamilyLeaderboard(sinceMs)) {
                arr.put(JSONObject().apply {
                    put("name", e.rider.name)
                    put("initials", e.rider.initials)
                    put("color", e.rider.avatarColor)
                    put("ftpWatts", e.rider.ftpWatts)
                    put("totalKj", e.totalKj.roundToInt())
                    put("totalMiles", (e.totalMiles * 100f).roundToInt() / 100.0)
                    put("sessions", e.ridesCount + e.arcadeGames)
                    put("ridesCount", e.ridesCount)
                    put("arcadeGames", e.arcadeGames)
                    put("arcadeScore", e.arcadeScore)
                    put("peakWatts", e.peakWatts.roundToInt())
                    put("streakDays", e.streakDays)
                })
            }
            return arr
        }

        val arcadeArr = JSONArray()
        for (a in db.getTopArcadeScores(limit = 10)) {
            arcadeArr.put(JSONObject().apply {
                put("rider", a.riderName)
                put("color", a.riderColor)
                put("game", a.gameName)
                put("score", a.score)
                put("peakWatts", a.peakWatts)
                put("playedAt", a.playedAt)
            })
        }

        val crownsArr = JSONArray()
        for (c in db.getWorkoutCrowns()) {
            crownsArr.put(JSONObject().apply {
                put("workout", c.title)
                put("rider", c.riderName)
                put("color", c.riderColor)
                put("totalKj", c.totalKj.roundToInt())
                put("durationSec", c.durationSec)
            })
        }

        val allUsers = db.getAllUsers()
        val recentPairs = allUsers.flatMap { u ->
            db.getRidesForUser(u.id, includeSamples = false).take(8).map { u to it }
        }.sortedByDescending { it.second.startedAt }.take(15)

        val recentArr = JSONArray()
        for ((u, r) in recentPairs) {
            recentArr.put(JSONObject().apply {
                put("rider", u.name)
                put("color", u.avatarColor)
                put("title", r.title)
                put("mode", r.mode.label)
                put("startedAt", r.startedAt)
                put("durationSec", r.durationSec)
                put("totalKj", r.totalKj.roundToInt())
                put("avgWatts", r.avgWatts.roundToInt())
                put("maxWatts", r.maxWatts.roundToInt())
                put("distanceMiles", (r.distanceMiles * 100f).roundToInt() / 100.0)
            })
        }

        return JSONObject().apply {
            put("activeRider", RideSessionManager.activeRider.value.name)
            put("weeklyGoalKj", RideSessionManager.getFamilyWeeklyGoalKj())
            put("generatedAt", System.currentTimeMillis())
            put("periods", JSONObject().apply {
                put("week", encodeBoard(weekStart))
                put("month", encodeBoard(monthStart))
                put("lifetime", encodeBoard(0L))
            })
            put("arcadeScores", arcadeArr)
            put("crowns", crownsArr)
            put("recentRides", recentArr)
        }
    }

    /** Throttled background sync (e.g. on bike wake/resume) so we never spam the edge Worker. */
    fun syncIfDue(minIntervalMs: Long = 180_000L) {
        val now = System.currentTimeMillis()
        if (now - lastAutoSyncMs < minIntervalMs) return
        syncNowAsync()
    }

    /** Immediately pushes the Family Scoreboard snapshot and pulls any remote-queued Favorite videos. */
    fun syncNowAsync(onComplete: ((Boolean, String) -> Unit)? = null) {
        io.execute {
            val ctx = runCatching { RideSessionManager.context() }.getOrNull() ?: return@execute
            val token = getSyncToken(ctx)
            if (token.isBlank()) {
                onComplete?.invoke(false, "Cloud sync token not configured yet")
                return@execute
            }
            val urlStr = "${getCloudUrl(ctx)}/api/sync"
            lastAutoSyncMs = System.currentTimeMillis()
            try {
                val payload = buildScoreboardSnapshotJson().toString().toByteArray(Charsets.UTF_8)
                val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 8_000
                    readTimeout = 10_000
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json; charset=utf-8")
                    setRequestProperty("Authorization", "Bearer $token")
                }
                conn.outputStream.use { it.write(payload) }
                val code = conn.responseCode
                val respText = (if (code in 200..299) conn.inputStream else conn.errorStream)
                    ?.bufferedReader()?.readText().orEmpty()
                conn.disconnect()

                if (code !in 200..299) {
                    Log.w(TAG, "Cloud sync HTTP $code: $respText")
                    onComplete?.invoke(false, "Sync HTTP $code")
                    return@execute
                }

                ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
                    .putLong(KEY_LAST_SYNC_MS, System.currentTimeMillis())
                    .apply()

                var importedCount = 0
                runCatching {
                    val resp = JSONObject(respText)
                    val queued = resp.optJSONArray("queuedVideos")
                    if (queued != null && queued.length() > 0) {
                        for (i in 0 until queued.length()) {
                            val item = queued.getJSONObject(i)
                            val rawUrl = item.optString("url").trim()
                            if (rawUrl.isBlank()) continue
                            val savedBy = item.optString("savedBy", "Family").ifBlank { "Family" }
                            val cat = item.optString("category", "")
                            val canon = FavoriteVideoStore.canonicalizeUrl(rawUrl)
                            val meta = FavoriteVideoStore.fetchYouTubeMetaSync(canon)
                            val title = meta?.first?.takeIf { it.isNotBlank() } ?: "Saved Video"
                            val channel = meta?.second.orEmpty()
                            val resolvedCat = cat.ifBlank { FavoriteVideoStore.inferCategory(title, channel, canon) }
                            FavoriteVideoStore.upsert(
                                ctx,
                                SavedVideo(
                                    title = title,
                                    url = canon,
                                    savedBy = savedBy,
                                    channel = channel,
                                    category = resolvedCat
                                )
                            )
                            importedCount++
                        }
                    }
                }

                val msg = if (importedCount > 0) {
                    "Synced Remote Scoreboard + imported $importedCount remote Favorite(s)!"
                } else {
                    "Synced Family Scoreboard to cloud"
                }
                Log.i(TAG, msg)
                onComplete?.invoke(true, msg)
            } catch (e: Exception) {
                Log.w(TAG, "Cloud sync failed: ${e.message}")
                onComplete?.invoke(false, "Cloud sync error: ${e.message}")
            }
        }
    }

    private fun startOfWeekMs(): Long {
        val cal = Calendar.getInstance().apply {
            set(Calendar.DAY_OF_WEEK, firstDayOfWeek)
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        return cal.timeInMillis
    }

    private fun startOfMonthMs(): Long {
        val cal = Calendar.getInstance().apply {
            set(Calendar.DAY_OF_MONTH, 1)
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        return cal.timeInMillis
    }
}
