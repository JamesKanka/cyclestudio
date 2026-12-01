package com.cyclestudio.app.export

import android.util.Base64
import android.util.Log
import com.cyclestudio.app.data.RideRecord
import com.cyclestudio.app.data.RiderProfile
import com.cyclestudio.app.service.RideSessionManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.DataOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Direct per-rider auto-sync uploader for Strava (with full OAuth2 token exchange & auto-refresh)
 * and Intervals.icu. Syncing to Strava also automatically populates Apple Health when Strava's
 * iOS Apple Health integration is enabled.
 */
object CloudSyncManager {
    private const val TAG = "CloudSyncManager"

    suspend fun syncRideIfConfigured(ride: RideRecord, rider: RiderProfile): List<String> = withContext(Dispatchers.IO) {
        val results = mutableListOf<String>()
        val fitBytes by lazy { FitExporter.encode(ride) }
        val fileName = "cyclestudio_${rider.name.lowercase().replace(Regex("[^a-z0-9]+"), "_")}_${ride.id}.fit"

        if (rider.intervalsAthleteId.isNotBlank() && rider.intervalsApiKey.isNotBlank()) {
            results.add(uploadToIntervalsIcu(rider.intervalsAthleteId, rider.intervalsApiKey, ride.title, fileName, fitBytes))
        }
        if (rider.hasStravaConnected) {
            val freshToken = getValidStravaAccessToken(rider)
            if (!freshToken.isNullOrBlank()) {
                results.add(uploadToStrava(freshToken, ride.title, fileName, fitBytes))
            } else {
                results.add("Strava token refresh needed")
            }
        }
        results
    }

    /** Exchanges OAuth2 authorization code for access_token + refresh_token and persists them on the rider. */
    fun exchangeStravaOAuthCode(rider: RiderProfile, code: String): Result<RiderProfile> {
        return runCatching {
            val body = "client_id=${URLEncoder.encode(rider.stravaClientId, "UTF-8")}" +
                "&client_secret=${URLEncoder.encode(rider.stravaClientSecret, "UTF-8")}" +
                "&code=${URLEncoder.encode(code, "UTF-8")}" +
                "&grant_type=authorization_code"
            val json = postForm("https://www.strava.com/oauth/token", body)
            val updated = rider.copy(
                stravaToken = json.getString("access_token"),
                stravaRefreshToken = json.optString("refresh_token", rider.stravaRefreshToken),
                stravaExpiresAt = json.optLong("expires_at", 0L)
            )
            RideSessionManager.updateRider(updated)
            updated
        }
    }

    private fun getValidStravaAccessToken(rider: RiderProfile): String? {
        val nowSec = System.currentTimeMillis() / 1000L
        if (rider.stravaToken.isNotBlank() && (rider.stravaExpiresAt == 0L || rider.stravaExpiresAt > nowSec + 120L)) {
            return rider.stravaToken
        }
        if (rider.stravaClientId.isBlank() || rider.stravaClientSecret.isBlank() || rider.stravaRefreshToken.isBlank()) {
            return rider.stravaToken.takeIf { it.isNotBlank() }
        }
        return runCatching {
            val body = "client_id=${URLEncoder.encode(rider.stravaClientId, "UTF-8")}" +
                "&client_secret=${URLEncoder.encode(rider.stravaClientSecret, "UTF-8")}" +
                "&refresh_token=${URLEncoder.encode(rider.stravaRefreshToken, "UTF-8")}" +
                "&grant_type=refresh_token"
            val json = postForm("https://www.strava.com/oauth/token", body)
            val newAccess = json.getString("access_token")
            val newRefresh = json.optString("refresh_token", rider.stravaRefreshToken)
            val newExp = json.optLong("expires_at", 0L)
            RideSessionManager.updateRider(
                rider.copy(stravaToken = newAccess, stravaRefreshToken = newRefresh, stravaExpiresAt = newExp)
            )
            newAccess
        }.onFailure {
            Log.e(TAG, "Strava token refresh failed", it)
        }.getOrNull()
    }

    private fun postForm(url: String, formBody: String): JSONObject {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = 15_000
            readTimeout = 20_000
            setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
        }
        conn.outputStream.use { it.write(formBody.toByteArray(Charsets.UTF_8)) }
        val stream = if (conn.responseCode in 200..299) conn.inputStream else conn.errorStream
        val text = stream?.bufferedReader()?.readText().orEmpty()
        val code = conn.responseCode
        conn.disconnect()
        if (code !in 200..299) throw IllegalStateException("HTTP $code: $text")
        return JSONObject(text)
    }

    private fun uploadToIntervalsIcu(
        athleteId: String,
        apiKey: String,
        rideName: String,
        fileName: String,
        fitBytes: ByteArray
    ): String {
        return runCatching {
            val encodedName = URLEncoder.encode(rideName, "UTF-8")
            val endpoint = "https://intervals.icu/api/v1/athlete/$athleteId/activities?name=$encodedName"
            val auth = Base64.encodeToString("API_KEY:$apiKey".toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
            val code = postMultipartFile(endpoint, "Basic $auth", "file", fileName, fitBytes, emptyMap())
            if (code in 200..299) "Synced to Intervals.icu" else "Intervals.icu HTTP $code"
        }.getOrElse {
            Log.e(TAG, "Intervals.icu sync failed", it)
            "Intervals.icu error: ${it.message}"
        }
    }

    private fun uploadToStrava(
        bearerToken: String,
        rideName: String,
        fileName: String,
        fitBytes: ByteArray
    ): String {
        return runCatching {
            val code = postMultipartFile(
                url = "https://www.strava.com/api/v3/uploads",
                authHeader = "Bearer $bearerToken",
                fileFieldName = "file",
                fileName = fileName,
                fileBytes = fitBytes,
                extraFields = mapOf("data_type" to "fit", "name" to rideName, "sport_type" to "VirtualRide")
            )
            if (code in 200..299) "Synced to Strava" else "Strava HTTP $code"
        }.getOrElse {
            Log.e(TAG, "Strava sync failed", it)
            "Strava error: ${it.message}"
        }
    }

    private fun postMultipartFile(
        url: String,
        authHeader: String,
        fileFieldName: String,
        fileName: String,
        fileBytes: ByteArray,
        extraFields: Map<String, String>
    ): Int {
        val boundary = "----CycleStudioBoundary${System.currentTimeMillis()}"
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = 15_000
            readTimeout = 20_000
            setRequestProperty("Authorization", authHeader)
            setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
        }

        DataOutputStream(conn.outputStream).use { out ->
            for ((k, v) in extraFields) {
                out.writeBytes("--$boundary\r\n")
                out.writeBytes("Content-Disposition: form-data; name=\"$k\"\r\n\r\n")
                out.writeBytes("$v\r\n")
            }
            out.writeBytes("--$boundary\r\n")
            out.writeBytes("Content-Disposition: form-data; name=\"$fileFieldName\"; filename=\"$fileName\"\r\n")
            out.writeBytes("Content-Type: application/octet-stream\r\n\r\n")
            out.write(fileBytes)
            out.writeBytes("\r\n--$boundary--\r\n")
            out.flush()
        }

        val code = conn.responseCode
        conn.disconnect()
        return code
    }
}
