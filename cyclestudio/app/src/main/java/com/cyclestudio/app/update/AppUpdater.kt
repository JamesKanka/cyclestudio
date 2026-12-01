package com.cyclestudio.app.update

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import androidx.core.content.FileProvider
import com.cyclestudio.app.BuildConfig
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.Executors

data class UpdateInfo(
    val versionCode: Int,
    val versionName: String,
    val apkUrl: String,
    val sha256: String,
    val notes: String
)

/**
 * Built-in 1-Tap OTA Self-Updater for CycleStudio.
 *
 * Checks a lightweight static JSON manifest (e.g. hosted on Cloudflare Workers / GitHub Releases)
 * with ZERO telemetry or personal data transmitted. When a newer signed release is available,
 * downloads the APK to app cache, verifies SHA-256, and opens Android's native Package Installer.
 */
object AppUpdater {
    private const val TAG = "AppUpdater"
    private const val PREFS = "cyclestudio_prefs"
    private const val KEY_FEED_URL = "ota_feed_url"
    private const val CHECK_COOLDOWN_MS = 6L * 60L * 60L * 1000L // 6 hours for automatic background checks

    // Default signed-release feed URL (overridable via BuildConfig or SharedPreferences)
    val defaultFeedUrl: String
        get() = BuildConfig.UPDATE_FEED_URL.trim()

    private val io = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile
    private var lastAutoCheckMs = 0L

    @Volatile
    var latestAvailable: UpdateInfo? = null
        private set

    fun getFeedUrl(context: Context): String {
        val custom = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_FEED_URL, "")?.trim().orEmpty()
        return if (custom.isNotBlank()) custom else defaultFeedUrl
    }

    fun setFeedUrl(context: Context, url: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_FEED_URL, url.trim())
            .apply()
    }

    /**
     * Checks the update feed asynchronously.
     * Callback runs on the Main thread with: (updateAvailableOrNull, statusMessage).
     */
    fun checkForUpdate(
        context: Context,
        force: Boolean = false,
        onResult: (UpdateInfo?, String) -> Unit
    ) {
        val feedUrl = getFeedUrl(context)
        if (feedUrl.isBlank() || feedUrl.equals("off", ignoreCase = true)) {
            mainHandler.post { onResult(null, "Update feed not configured") }
            return
        }
        val now = System.currentTimeMillis()
        if (!force && now - lastAutoCheckMs < CHECK_COOLDOWN_MS) {
            mainHandler.post {
                val cur = latestAvailable
                if (cur != null && cur.versionCode > BuildConfig.VERSION_CODE) {
                    onResult(cur, "Update available: v${cur.versionName}")
                } else {
                    onResult(null, "Up to date (v${BuildConfig.VERSION_NAME})")
                }
            }
            return
        }
        lastAutoCheckMs = now

        io.execute {
            try {
                val conn = (URL(feedUrl).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 7000
                    readTimeout = 7000
                    setRequestProperty("Cache-Control", "no-cache")
                }
                val code = conn.responseCode
                if (code !in 200..299) {
                    conn.disconnect()
                    mainHandler.post { onResult(null, "Could not check updates (HTTP $code)") }
                    return@execute
                }
                val body = conn.inputStream.bufferedReader().use { it.readText() }
                conn.disconnect()

                val obj = JSONObject(body)
                val remoteCode = obj.optInt("versionCode", 0)
                val remoteName = obj.optString("versionName", "").trim()
                val apkUrl = obj.optString("apkUrl", "").trim()
                val sha256 = obj.optString("sha256", "").trim().lowercase()
                val notes = obj.optString("notes", "").trim()

                if (remoteCode > BuildConfig.VERSION_CODE && apkUrl.startsWith("https://")) {
                    val info = UpdateInfo(remoteCode, remoteName.ifBlank { remoteCode.toString() }, apkUrl, sha256, notes)
                    latestAvailable = info
                    mainHandler.post { onResult(info, "Update available: v${info.versionName}") }
                } else {
                    latestAvailable = null
                    mainHandler.post { onResult(null, "Up to date (v${BuildConfig.VERSION_NAME})") }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Update check failed: ${e.message}")
                mainHandler.post { onResult(null, "Update check failed (offline?)") }
            }
        }
    }

    /**
     * Downloads the APK to app cache with progress callbacks, verifies SHA-256 if provided,
     * and launches Android's native Package Installer via FileProvider.
     */
    fun downloadAndInstall(
        activity: Activity,
        info: UpdateInfo,
        onProgress: (pct: Int, status: String) -> Unit,
        onFinished: (success: Boolean, message: String) -> Unit
    ) {
        // Android 8+ requires explicit "Install unknown apps" permission once per device
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !activity.packageManager.canRequestPackageInstalls()) {
            runCatching {
                val intent = Intent(
                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:${activity.packageName}")
                )
                activity.startActivity(intent)
            }
            onFinished(false, "Enable 'Allow from this source' for CycleStudio, then tap Update again.")
            return
        }

        val appCtx = activity.applicationContext
        io.execute {
            try {
                mainHandler.post { onProgress(0, "Connecting to release server...") }
                val updatesDir = File(appCtx.cacheDir, "updates").apply { mkdirs() }
                val outFile = File(updatesDir, "CycleStudio-v${info.versionCode}.apk")
                if (outFile.exists()) outFile.delete()

                val conn = (URL(info.apkUrl).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 12000
                    readTimeout = 30000
                    instanceFollowRedirects = true
                }
                val code = conn.responseCode
                if (code !in 200..299) {
                    conn.disconnect()
                    mainHandler.post { onFinished(false, "Download failed (HTTP $code)") }
                    return@execute
                }

                val totalBytes = conn.contentLengthLong
                val digest = MessageDigest.getInstance("SHA-256")
                var downloaded = 0L
                var lastPct = -1

                conn.inputStream.use { input ->
                    FileOutputStream(outFile).use { output ->
                        val buf = ByteArray(16 * 1024)
                        while (true) {
                            val read = input.read(buf)
                            if (read <= 0) break
                            output.write(buf, 0, read)
                            digest.update(buf, 0, read)
                            downloaded += read
                            if (totalBytes > 0L) {
                                val pct = ((downloaded * 100L) / totalBytes).toInt().coerceIn(0, 100)
                                if (pct != lastPct && (pct % 4 == 0 || pct == 100)) {
                                    lastPct = pct
                                    mainHandler.post { onProgress(pct, "Downloading v${info.versionName}... $pct%") }
                                }
                            }
                        }
                    }
                }
                conn.disconnect()

                if (info.sha256.isNotBlank()) {
                    val actualSha = digest.digest().joinToString("") { "%02x".format(it) }
                    if (!actualSha.equals(info.sha256, ignoreCase = true)) {
                        outFile.delete()
                        mainHandler.post { onFinished(false, "Checksum mismatch — download aborted for safety.") }
                        return@execute
                    }
                }

                val apkUri = FileProvider.getUriForFile(
                    appCtx,
                    "${appCtx.packageName}.fileprovider",
                    outFile
                )
                val installIntent = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(apkUri, "application/vnd.android.package-archive")
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }

                mainHandler.post {
                    onProgress(100, "Opening installer...")
                    runCatching {
                        activity.startActivity(installIntent)
                        onFinished(true, "Tap Update on the Android prompt to finish!")
                    }.onFailure { err ->
                        onFinished(false, "Could not open installer: ${err.message}")
                    }
                }
            } catch (e: Exception) {
                Log.e(TAG, "OTA download failed", e)
                mainHandler.post { onFinished(false, "Download error: ${e.message}") }
            }
        }
    }
}
