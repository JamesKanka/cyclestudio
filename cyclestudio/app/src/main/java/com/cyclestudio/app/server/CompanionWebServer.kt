package com.cyclestudio.app.server

import android.util.Log
import com.cyclestudio.app.data.FavoriteVideoStore
import com.cyclestudio.app.data.SavedVideo
import com.cyclestudio.app.export.CloudScoreboardSync
import com.cyclestudio.app.export.FitExporter
import com.cyclestudio.app.service.RideSessionManager
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.OutputStream
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.URLDecoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlin.concurrent.thread
import kotlin.math.roundToInt

/**
 * Local Wi-Fi Companion Web Portal (port 8088):
 *  - Upload .zwo / .mrc / .erg workouts or .gpx routes directly onto the bike
 *  - Push YouTube / Plex URLs directly to the bike screen
 *  - Configure per-rider FTP, Weight, Intervals.icu API Key, and Strava Token from laptop/phone
 *  - Download any rider's .fit ride files in one click
 */
object CompanionWebServer {
    private const val TAG = "CompanionWebServer"
    const val PORT = 8088

    @Volatile
    private var running = false
    private var serverSocket: ServerSocket? = null

    fun getLocalIpAddress(): String {
        runCatching {
            val ifaces = NetworkInterface.getNetworkInterfaces()
            while (ifaces.hasMoreElements()) {
                val iface = ifaces.nextElement()
                if (!iface.isUp || iface.isLoopback) continue
                val addrs = iface.inetAddresses
                while (addrs.hasMoreElements()) {
                    val addr = addrs.nextElement()
                    if (addr is Inet4Address && !addr.isLoopbackAddress) {
                        return addr.hostAddress ?: continue
                    }
                }
            }
        }
        return "127.0.0.1"
    }

    fun getUrl(): String = "http://${getLocalIpAddress()}:$PORT"

    @Synchronized
    fun start() {
        if (running) return
        running = true
        thread(name = "CycleStudioWebServer", isDaemon = true) {
            try {
                val ss = ServerSocket().apply {
                    reuseAddress = true
                    bind(InetSocketAddress(PORT))
                }
                serverSocket = ss
                Log.i(TAG, "Started companion web server on ${getUrl()}")
                while (running) {
                    val client = ss.accept()
                    thread(isDaemon = true) {
                        try {
                            handleClient(client)
                        } catch (_: SocketTimeoutException) {
                            // Normal for Safari/Chrome speculative pre-connect sockets!
                        } catch (e: Exception) {
                            Log.w(TAG, "Client connection closed: ${e.message}")
                        }
                    }
                }
            } catch (e: Exception) {
                if (running) Log.e(TAG, "Server error", e)
            } finally {
                running = false
            }
        }
    }

    @Synchronized
    fun stop() {
        running = false
        runCatching { serverSocket?.close() }
        serverSocket = null
    }

    private fun handleClient(socket: Socket) {
        socket.use { s ->
            s.soTimeout = 10_000
            val input = BufferedInputStream(s.getInputStream())
            val out = s.getOutputStream()

            val requestLine = readLine(input) ?: return
            val parts = requestLine.split(" ")
            if (parts.size < 2) return
            val method = parts[0]
            val fullPath = parts[1]
            val path = fullPath.substringBefore("?")
            val query = fullPath.substringAfter("?", "")

            val headers = mutableMapOf<String, String>()
            while (true) {
                val line = readLine(input) ?: break
                if (line.isEmpty()) break
                val colon = line.indexOf(':')
                if (colon > 0) {
                    headers[line.substring(0, colon).trim().lowercase()] = line.substring(colon + 1).trim()
                }
            }

            val contentLength = headers["content-length"]?.toIntOrNull() ?: 0
            val body = if (contentLength in 1..50_000_000) {
                val buf = ByteArray(contentLength)
                var read = 0
                while (read < contentLength) {
                    val n = input.read(buf, read, contentLength - read)
                    if (n <= 0) break
                    read += n
                }
                buf
            } else ByteArray(0)

            when {
                (method == "GET" || method == "HEAD") && path == "/" -> {
                    sendHtml(out, buildHomeHtml(), headOnly = method == "HEAD")
                }
                (method == "GET" || method == "HEAD") && path.startsWith("/fit/") -> {
                    val rideId = path.removePrefix("/fit/").substringBefore(".").toLongOrNull()
                    val ride = rideId?.let { RideSessionManager.db.getRideById(it) }
                    if (ride != null) {
                        val rider = RideSessionManager.db.getUserById(ride.userId)
                        val bytes = FitExporter.encode(ride)
                        val fname = "${(rider?.name ?: "rider").lowercase().replace(Regex("[^a-z0-9]+"), "_")}_ride_${ride.id}.fit"
                        sendBinary(out, bytes, "application/octet-stream", fname, headOnly = method == "HEAD")
                    } else {
                        sendText(out, 404, "Ride not found")
                    }
                }
                (method == "GET" || method == "HEAD") && path.startsWith("/photo/") -> {
                    val cleanName = path.removePrefix("/photo/").replace(Regex("[^a-zA-Z0-9._-]"), "")
                    val photoFile = File(RideSessionManager.photosDir(), cleanName)
                    if (cleanName.isNotBlank() && photoFile.exists() && photoFile.isFile) {
                        sendBinary(out, photoFile.readBytes(), "image/jpeg", cleanName, inline = true, headOnly = method == "HEAD")
                    } else {
                        sendText(out, 404, "Photo not found")
                    }
                }
                method == "POST" && path == "/upload" -> {
                    val nameParam = parseQueryParam(query, "name").ifBlank { "uploaded.zwo" }
                    val cleanName = nameParam.replace(Regex("[^a-zA-Z0-9._-]"), "_")
                    val ext = cleanName.substringAfterLast(".", "").lowercase()
                    val targetDir = when (ext) {
                        "zwo", "mrc", "erg" -> RideSessionManager.workoutsDir()
                        "gpx" -> RideSessionManager.routesDir()
                        else -> null
                    }
                    if (targetDir != null && body.isNotEmpty()) {
                        File(targetDir, cleanName).writeBytes(body)
                        RideSessionManager.reloadLibraries()
                        sendText(out, 200, "Uploaded $cleanName! It is now available in CycleStudio.")
                    } else {
                        sendText(out, 400, "Unsupported file type. Upload .zwo, .mrc, .erg, or .gpx files.")
                    }
                }
                method == "POST" && path == "/video" -> {
                    val url = String(body, Charsets.UTF_8).trim()
                    if (url.startsWith("http://") || url.startsWith("https://")) {
                        RideSessionManager.pushRemoteVideoUrl(url)
                        sendText(out, 200, "Sent video URL to Peloton screen!")
                    } else {
                        sendText(out, 400, "Please enter a valid http(s) URL.")
                    }
                }
                method == "POST" && path == "/favorite" -> {
                    runCatching {
                        val obj = JSONObject(String(body, Charsets.UTF_8))
                        val rawUrl = obj.optString("url").trim()
                        val savedBy = obj.optString("savedBy", RideSessionManager.activeRider.value.name).trim()
                        val cat = obj.optString("category", "").trim()
                        if (rawUrl.isBlank()) {
                            sendText(out, 400, "Please enter a valid video URL.")
                        } else {
                            val canon = FavoriteVideoStore.canonicalizeUrl(rawUrl)
                            val meta = FavoriteVideoStore.fetchYouTubeMetaSync(canon)
                            val title = meta?.first?.takeIf { it.isNotBlank() } ?: "Saved Video"
                            val channel = meta?.second ?: ""
                            val resolvedCat = cat.ifBlank { FavoriteVideoStore.inferCategory(title, channel, canon) }
                            val saved = FavoriteVideoStore.upsert(
                                RideSessionManager.context(),
                                SavedVideo(
                                    title = title,
                                    url = canon,
                                    savedBy = savedBy.ifBlank { "Family" },
                                    channel = channel,
                                    category = resolvedCat
                                )
                            )
                            sendText(out, 200, "Saved \"${saved.title}\" to ${saved.savedBy}'s Favorites ($resolvedCat)!")
                        }
                    }.onFailure {
                        sendText(out, 400, "Could not save favorite: ${it.message}")
                    }
                }
                method == "GET" && path == "/strava-callback" -> {
                    val code = parseQueryParam(query, "code")
                    val stateUid = parseQueryParam(query, "state").toLongOrNull()
                    val rider = stateUid?.let { RideSessionManager.db.getUserById(it) }
                    if (code.isNotBlank() && rider != null) {
                        val res = com.cyclestudio.app.export.CloudSyncManager.exchangeStravaOAuthCode(rider, code)
                        if (res.isSuccess) {
                            sendHtml(out, "<html><body style='background:#080b10;color:#6ee7b7;font-family:sans-serif;padding:40px'><h1>Strava Connected for ${escapeHtml(rider.name)}!</h1><p>Every finished ride will now auto-upload to Strava (and automatically sync to Apple Health when Strava Health sync is enabled on your iPhone).</p><p><a href='/' style='color:#38bdf8'>Return to CycleStudio Companion</a></p></body></html>")
                        } else {
                            sendText(out, 500, "Strava OAuth error: ${res.exceptionOrNull()?.message}")
                        }
                    } else {
                        sendText(out, 400, "Missing Strava authorization code or rider ID.")
                    }
                }
                method == "POST" && path == "/rider-sync" -> {
                    runCatching {
                        val obj = JSONObject(String(body, Charsets.UTF_8))
                        val uid = obj.getLong("userId")
                        val existing = RideSessionManager.db.getUserById(uid)
                        if (existing != null) {
                            val updated = existing.copy(
                                ftpWatts = obj.optInt("ftpWatts", existing.ftpWatts).coerceIn(50, 500),
                                weightKg = (obj.optDouble("weightLbs", existing.weightLbs.toDouble()) / 2.20462).toFloat().coerceIn(25f, 200f),
                                maxHr = obj.optInt("maxHr", existing.maxHr).coerceIn(120, 220),
                                intervalsAthleteId = obj.optString("intervalsId", existing.intervalsAthleteId).trim(),
                                intervalsApiKey = obj.optString("intervalsKey", existing.intervalsApiKey).trim(),
                                stravaToken = obj.optString("stravaToken", existing.stravaToken).trim(),
                                stravaClientId = obj.optString("stravaClientId", existing.stravaClientId).trim(),
                                stravaClientSecret = obj.optString("stravaClientSecret", existing.stravaClientSecret).trim()
                            )
                            RideSessionManager.updateRider(updated)
                            sendText(out, 200, "Saved ${updated.name}'s profile & sync settings!")
                        } else {
                            sendText(out, 404, "Rider not found")
                        }
                    }.onFailure {
                        sendText(out, 400, "Invalid request: ${it.message}")
                    }
                }
                (method == "GET" || method == "HEAD") && path == "/backup.zip" -> {
                    val zipBytes = createFullBackupZip()
                    val stamp = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
                    sendBinary(out, zipBytes, "application/zip", "cyclestudio_backup_$stamp.zip", headOnly = method == "HEAD")
                }
                method == "POST" && path == "/restore" -> {
                    if (body.isEmpty()) {
                        sendText(out, 400, "No backup .zip file uploaded.")
                    } else {
                        val result = restoreFullBackupZip(body)
                        if (result.isSuccess) {
                            sendText(out, 200, result.getOrNull() ?: "Backup restored!")
                        } else {
                            sendText(out, 400, "Restore failed: ${result.exceptionOrNull()?.message}")
                        }
                    }
                }
                (method == "GET" || method == "HEAD") && path == "/api/latest-ride" -> {
                    val riderQuery = parseQueryParam(query, "rider").trim()
                    val json = buildLatestRideJson(riderQuery)
                    sendJson(out, json, headOnly = method == "HEAD")
                }
                (method == "GET" || method == "HEAD") && path == "/api/family-scoreboard" -> {
                    val json = CloudScoreboardSync.buildScoreboardSnapshotJson().toString(2)
                    sendJson(out, json, headOnly = method == "HEAD")
                }
                method == "POST" && path == "/cloud-sync-now" -> {
                    CloudScoreboardSync.syncNowAsync()
                    sendText(out, 200, "Triggered Family Scoreboard sync to ${CloudScoreboardSync.getCloudUrl()}!")
                }
                method == "POST" && path == "/cloud-config" -> {
                    runCatching {
                        val obj = JSONObject(String(body, Charsets.UTF_8))
                        val url = obj.optString("cloudUrl", CloudScoreboardSync.DEFAULT_CLOUD_URL)
                        val token = obj.optString("syncToken", "")
                        CloudScoreboardSync.configure(RideSessionManager.context(), url, token)
                        CloudScoreboardSync.syncNowAsync()
                        sendText(out, 200, "Saved cloud sync config and started sync to $url!")
                    }.onFailure {
                        sendText(out, 400, "Invalid cloud config: ${it.message}")
                    }
                }
                else -> sendText(out, 404, "Not found")
            }
        }
    }

    private fun buildHomeHtml(): String {
        val snap = RideSessionManager.telemetry.value
        val hr = RideSessionManager.hrState.value.bpm
        val activeRider = RideSessionManager.activeRider.value
        val allUsers = RideSessionManager.db.getAllUsers()
        val df = SimpleDateFormat("MMM d, yyyy h:mm a", Locale.US)

        val riderOptionsHtml = allUsers.joinToString("") { u ->
            "<option value='${u.id}' data-ftp='${u.ftpWatts}' data-lbs='${u.weightLbs}' data-hr='${u.maxHr}' data-iid='${escapeHtml(u.intervalsAthleteId)}' data-ikey='${escapeHtml(u.intervalsApiKey)}' data-scid='${escapeHtml(u.stravaClientId)}' data-scsec='${escapeHtml(u.stravaClientSecret)}' data-strava='${escapeHtml(u.stravaToken)}'>${escapeHtml(u.name)}</option>"
        }

        val ridesHtml = buildString {
            for (u in allUsers) {
                val rides = RideSessionManager.db.getRidesForUser(u.id, includeSamples = false)
                val syncBadge = if (u.hasCloudSync) "<span class='tag'>AUTO-SYNC</span>" else ""
                append("<h3><span class='dot' style='background:${u.avatarColor}'></span>${escapeHtml(u.name)} (FTP ${u.ftpWatts}W) $syncBadge — ${rides.size} rides</h3>")
                if (rides.isEmpty()) {
                    append("<p class='muted'>No saved rides yet.</p>")
                } else {
                    append("<table><tr><th>Date</th><th>Ride</th><th>Time</th><th>Output</th><th>Avg W</th><th>Avg HR</th><th>FIT</th></tr>")
                    for (r in rides.take(25)) {
                        val m = r.durationSec / 60
                        val s = r.durationSec % 60
                        val hrStr = if (r.avgHr > 0) "${r.avgHr} bpm" else "—"
                        val photoLink = if (r.cardPhotoPath.isNotBlank()) {
                            val fn = File(r.cardPhotoPath).name
                            " <a class='btn' style='background:#10b981' href='/photo/$fn' target='_blank'>Photo</a>"
                        } else ""
                        append(
                            "<tr><td>${df.format(Date(r.startedAt))}</td>" +
                                "<td>${escapeHtml(r.title)}</td>" +
                                "<td>${String.format("%d:%02d", m, s)}</td>" +
                                "<td>${r.totalKj.roundToInt()} kJ</td>" +
                                "<td>${r.avgWatts.roundToInt()} W</td>" +
                                "<td>$hrStr</td>" +
                                "<td><a class='btn' href='/fit/${r.id}.fit'>.fit</a>$photoLink</td></tr>"
                        )
                    }
                    append("</table>")
                }
            }
        }

        return """
            <!doctype html>
            <html><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
            <title>CycleStudio Companion</title>
            <style>
              body{font-family:-apple-system,system-ui,sans-serif;background:#0a0d12;color:#e2e8f0;max-width:900px;margin:0 auto;padding:24px}
              h1{margin:0 0 8px;letter-spacing:1px}
              .card{background:#111722;border:1px solid #1f2937;border-radius:14px;padding:18px;margin:16px 0}
              .muted{color:#94a3b8;font-size:14px}
              .pill{display:inline-block;padding:5px 14px;border-radius:99px;background:#0b291e;border:1px solid #10b981;color:#6ee7b7;font-weight:700;font-size:13px}
              .tag{display:inline-block;padding:2px 8px;border-radius:99px;background:#0c2538;border:1px solid #38bdf8;color:#7dd3fc;font-size:11px;margin-left:8px}
              .dot{display:inline-block;width:12px;height:12px;border-radius:50%;margin-right:8px}
              input,select{width:100%;padding:10px;border-radius:8px;border:1px solid #334155;background:#0a0d12;color:#fff;box-sizing:border-box;margin:6px 0 12px}
              .grid{display:grid;grid-template-columns:1fr 1fr 1fr;gap:12px}
              button,.btn{background:#0ea5e9;color:#fff;border:none;border-radius:8px;padding:9px 16px;font-weight:700;cursor:pointer;text-decoration:none;display:inline-block;font-size:13px}
              table{width:100%;border-collapse:collapse;font-size:14px;margin-bottom:14px}
              th,td{padding:8px;border-bottom:1px solid #1e293b;text-align:left}
              th{color:#94a3b8}
              .ok{color:#6ee7b7;font-weight:600;margin-top:8px}
            </style></head><body>
            <h1>CYCLESTUDIO COMPANION</h1>
            <div style="display:flex;align-items:center;justify-content:space-between;flex-wrap:wrap;gap:10px;margin-bottom:14px">
              <div class="pill">Active: ${escapeHtml(activeRider.name)} • ${snap.watts.roundToInt()}W / ${snap.cadenceRpm} RPM / Res ${snap.resistance}${if (hr > 0) " / HR $hr" else ""}</div>
              ${
                if (CloudScoreboardSync.isConfigured()) {
                    """<div>
                <a class="btn" href="${escapeHtml(CloudScoreboardSync.getCloudUrl())}" target="_blank" style="background:#0c2538;border:1px solid #38bdf8;color:#7dd3fc">Remote Scoreboard &rarr;</a>
                <button onclick="syncCloudNow()" style="background:#10b981;color:#052e16;margin-left:6px">Sync Cloud Now</button>
              </div>"""
                } else ""
              }
            </div>
            <div id="cmsg" class="ok"></div>

            <div class="card">
              <div style="display:flex;align-items:center;justify-content:space-between;flex-wrap:wrap;gap:10px;margin-bottom:12px">
                <h2 style="margin:0">Family Scoreboard &amp; Weekly Goal</h2>
                <div>
                  <button class="btn" id="sbWeek" onclick="setSbPeriod('week')" style="padding:6px 12px">This Week</button>
                  <button class="btn" id="sbMonth" onclick="setSbPeriod('month')" style="padding:6px 12px;background:#1e293b">This Month</button>
                  <button class="btn" id="sbLife" onclick="setSbPeriod('lifetime')" style="padding:6px 12px;background:#1e293b">Lifetime</button>
                </div>
              </div>
              <div id="sbGoalLabel" style="color:#6ee7b7;font-weight:700;font-size:14px;margin-bottom:8px"></div>
              <div id="sbGoalBar" style="height:18px;border-radius:99px;background:#080b10;border:1px solid #334155;padding:3px;display:flex;gap:2px;margin-bottom:12px"></div>
              <div id="sbTable"></div>
              <div style="display:grid;grid-template-columns:1fr 1fr;gap:12px;margin-top:12px">
                <div style="background:#0a0d12;border:1px solid #1e293b;border-radius:10px;padding:12px">
                  <div style="color:#a78bfa;font-weight:800;font-size:12px;letter-spacing:1px;margin-bottom:8px">ARCADE HIGH SCORES</div>
                  <div id="sbArcade" class="muted"></div>
                </div>
                <div style="background:#0a0d12;border:1px solid #1e293b;border-radius:10px;padding:12px">
                  <div style="color:#facc15;font-weight:800;font-size:12px;letter-spacing:1px;margin-bottom:8px">WORKOUT &amp; CLIMB CROWNS</div>
                  <div id="sbCrowns" class="muted"></div>
                </div>
              </div>
            </div>

            <div class="card">
              <h2>1. Upload Workout (.zwo / .mrc / .erg) or Route (.gpx)</h2>
              <p class="muted">Files appear immediately inside CycleStudio on your Peloton screen.</p>
              <input type="file" id="fileInput" accept=".zwo,.mrc,.erg,.gpx">
              <button onclick="uploadFile()">Upload to Bike</button>
              <div id="msg" class="ok"></div>
            </div>

            <div class="card">
              <h2>2. Send Video URL to Peloton or Save to Favorites</h2>
              <p class="muted">Paste any YouTube spin class, 4K scenic ride, or Plex URL from your phone — open it live or bookmark it directly into CycleStudio Favorites with thumbnail &amp; title.</p>
              <input type="text" id="videoUrl" placeholder="https://www.youtube.com/watch?v=...">
              <div style="display:grid;grid-template-columns:1fr 1fr;gap:12px">
                <div><label>Save Under Rider</label><select id="favRiderSel">${allUsers.joinToString("") { u -> "<option value='${escapeHtml(u.name)}'>${escapeHtml(u.name)}</option>" }}</select></div>
                <div><label>Category Tag</label><select id="favCatSel"><option value="">Auto-Detect</option>${FavoriteVideoStore.CATEGORIES.joinToString("") { c -> "<option value='$c'>$c</option>" }}</select></div>
              </div>
              <button onclick="sendVideo()">Open on Peloton</button>
              <button onclick="saveFavoriteVideo()" style="background:#eab308;color:#0a0d12;margin-left:8px">Save to Favorites</button>
              <div id="vmsg" class="ok"></div>
            </div>

            <div class="card">
              <h2>3. Connect Strava, Apple Health & Intervals.icu (Per Rider)</h2>
              <p class="muted"><strong>Strava OAuth (Auto-Refreshes Forever):</strong> Create a free API app at <a href="https://www.strava.com/settings/api" target="_blank" style="color:#38bdf8">strava.com/settings/api</a> with Callback Domain <code>${getLocalIpAddress()}</code>, enter Client ID &amp; Secret below, Save, then click <strong>Authorize Strava</strong>.<br>
              <strong>Apple Health:</strong> Enable <em>Strava &rarr; Settings &rarr; Connect to Health</em> on your iPhone so every synced ride automatically fills your Apple Fitness rings (or tap <strong>.fit</strong> below on iPhone with HealthFit/RunGap).</p>
              <label>Rider</label>
              <select id="riderSel" onchange="fillRider()">$riderOptionsHtml</select>
              <div class="grid">
                <div><label>FTP (W)</label><input type="number" id="rFtp"></div>
                <div><label>Weight (lbs)</label><input type="number" id="rLbs"></div>
                <div><label>Max HR</label><input type="number" id="rHr"></div>
              </div>
              <div style="display:grid;grid-template-columns:1fr 1fr;gap:12px">
                <div><label>Strava Client ID</label><input type="text" id="rScid" placeholder="From strava.com/settings/api"></div>
                <div><label>Strava Client Secret</label><input type="text" id="rScsec" placeholder="From strava.com/settings/api"></div>
              </div>
              <label>Intervals.icu Athlete ID (optional)</label>
              <input type="text" id="rIid" placeholder="e.g. i12345">
              <label>Intervals.icu API Key (optional)</label>
              <input type="text" id="rIkey" placeholder="Optional">
              <button onclick="saveRider()">Save Settings</button>
              <button onclick="authorizeStrava()" style="background:#fc4c02;margin-left:8px">Authorize Strava</button>
              <div id="smsg" class="ok"></div>
            </div>

            <div class="card">
              <h2>4. Family Ride History & .FIT Downloads</h2>
              $ridesHtml
            </div>

            <div class="card">
              <h2>5. Family Photo Wall (Before/After Cards & Arcade Victory Mugshots)</h2>
              <p class="muted">Click any photo to view full resolution or save to your phone.</p>
              <div style="display:grid;grid-template-columns:1fr 1fr;gap:14px">
                ${buildPhotoWallHtml()}
              </div>
            </div>

            <div class="card">
              <h2>6. Full Family Backup &amp; Restore + Apple Health Shortcut</h2>
              <p class="muted">Back up all 5 family profiles, selfie avatars, ride history, Arcade high scores, custom workouts, and Favorite Videos in one <code>.zip</code> file.</p>
              <a class="btn" href="/backup.zip" style="background:#10b981;color:#052e16">Download Full Backup (.zip)</a>
              <a class="btn" href="/api/latest-ride" target="_blank" style="background:#1e293b;margin-left:8px">View /api/latest-ride JSON</a>
              <div style="margin-top:16px">
                <label class="muted">Restore from a previous CycleStudio Backup (.zip)</label>
                <input type="file" id="backupInput" accept=".zip">
                <button onclick="restoreBackup()" style="background:#f59e0b;color:#0a0d12">Restore Backup</button>
                <div id="bmsg" class="ok"></div>
              </div>
              <div style="margin-top:16px;padding:12px 14px;border-radius:10px;background:#0a0d12;border:1px solid #1e293b">
                <strong style="color:#38bdf8">Free iPhone Shortcuts &rarr; Apple Health (No Strava Needed):</strong>
                <div class="muted" style="margin-top:6px;line-height:1.6">
                  1. Open Apple <strong>Shortcuts</strong> on iPhone &rarr; tap <strong>+</strong>.<br>
                  2. Add <strong>Get Contents of URL</strong>: <code>${getUrl()}/api/latest-ride?rider=${escapeHtml(activeRider.name)}</code><br>
                  3. Add <strong>Get Dictionary from Input</strong>, then add <strong>Log Workout</strong> (Type: <em>Indoor Cycling</em>, Date: <code>startDateIso</code>, Duration: <code>durationMinutes</code> min, Calories: <code>calories</code> kcal, Distance: <code>distanceMiles</code> mi).<br>
                  4. Tap the shortcut after any ride to log it straight into Apple Health &amp; Activity Rings!
                </div>
              </div>
            </div>

            <script>
              function fillRider(){
                const opt = document.getElementById('riderSel').selectedOptions[0];
                if(!opt) return;
                document.getElementById('rFtp').value = opt.dataset.ftp;
                document.getElementById('rLbs').value = opt.dataset.lbs;
                document.getElementById('rHr').value = opt.dataset.hr;
                document.getElementById('rIid').value = opt.dataset.iid;
                document.getElementById('rIkey').value = opt.dataset.ikey;
                document.getElementById('rScid').value = opt.dataset.scid;
                document.getElementById('rScsec').value = opt.dataset.scsec;
              }
              fillRider();
              async function saveRider(){
                const payload = {
                  userId: Number(document.getElementById('riderSel').value),
                  ftpWatts: Number(document.getElementById('rFtp').value),
                  weightLbs: Number(document.getElementById('rLbs').value),
                  maxHr: Number(document.getElementById('rHr').value),
                  intervalsId: document.getElementById('rIid').value.trim(),
                  intervalsKey: document.getElementById('rIkey').value.trim(),
                  stravaClientId: document.getElementById('rScid').value.trim(),
                  stravaClientSecret: document.getElementById('rScsec').value.trim()
                };
                const res = await fetch('/rider-sync', { method:'POST', body: JSON.stringify(payload) });
                document.getElementById('smsg').textContent = await res.text();
              }
              async function authorizeStrava(){
                await saveRider();
                const cid = document.getElementById('rScid').value.trim();
                const uid = document.getElementById('riderSel').value;
                if(!cid){ alert('Enter your Strava Client ID & Secret first.'); return; }
                const cb = encodeURIComponent('${getUrl()}/strava-callback');
                window.location.href = 'https://www.strava.com/oauth/authorize?client_id=' + encodeURIComponent(cid) + '&response_type=code&redirect_uri=' + cb + '&approval_prompt=auto&scope=activity:write&state=' + uid;
              }
              async function uploadFile(){
                const f = document.getElementById('fileInput').files[0];
                if(!f){ alert('Select a .zwo, .mrc, .erg, or .gpx file first.'); return; }
                const res = await fetch('/upload?name=' + encodeURIComponent(f.name), { method:'POST', body: f });
                document.getElementById('msg').textContent = await res.text();
              }
              async function sendVideo(){
                const u = document.getElementById('videoUrl').value.trim();
                if(!u) return;
                const res = await fetch('/video', { method:'POST', body: u });
                document.getElementById('vmsg').textContent = await res.text();
              }
              async function saveFavoriteVideo(){
                const u = document.getElementById('videoUrl').value.trim();
                if(!u){ alert('Paste a video URL first.'); return; }
                document.getElementById('vmsg').textContent = 'Fetching title & thumbnail...';
                const payload = {
                  url: u,
                  savedBy: document.getElementById('favRiderSel').value,
                  category: document.getElementById('favCatSel').value
                };
                const res = await fetch('/favorite', { method:'POST', body: JSON.stringify(payload) });
                document.getElementById('vmsg').textContent = await res.text();
              }
              let sbData = null;
              let sbPeriod = 'week';
              async function loadLocalScoreboard(){
                try {
                  const res = await fetch('/api/family-scoreboard');
                  sbData = await res.json();
                  renderLocalScoreboard();
                } catch(e){}
              }
              function setSbPeriod(p){
                sbPeriod = p;
                document.getElementById('sbWeek').style.background = p==='week' ? '#0ea5e9' : '#1e293b';
                document.getElementById('sbMonth').style.background = p==='month' ? '#0ea5e9' : '#1e293b';
                document.getElementById('sbLife').style.background = p==='lifetime' ? '#0ea5e9' : '#1e293b';
                renderLocalScoreboard();
              }
              function renderLocalScoreboard(){
                if(!sbData) return;
                const board = (sbData.periods && sbData.periods[sbPeriod]) || [];
                const goal = Number(sbData.weeklyGoalKj || 1000) * (sbPeriod==='month' ? 4 : sbPeriod==='lifetime' ? 5 : 1);
                const sumKj = board.reduce((a,r)=>a+Number(r.totalKj||0),0);
                const pct = Math.round((sumKj/Math.max(1,goal))*100);
                document.getElementById('sbGoalLabel').textContent = (sbPeriod==='week'?'FAMILY WEEKLY GOAL: ':sbPeriod==='month'?'FAMILY MONTHLY GOAL: ':'FAMILY LIFETIME TOTAL: ') + sumKj + ' / ' + goal + ' kJ (' + pct + '%)';
                const denom = Math.max(goal, sumKj, 1);
                const contribs = board.filter(r=>r.totalKj>0);
                document.getElementById('sbGoalBar').innerHTML = contribs.length
                  ? contribs.map(r=>'<div style="height:100%;border-radius:99px;width:'+Math.max(2,(r.totalKj/denom)*100).toFixed(1)+'%;background:'+r.color+'"></div>').join('')
                  : '<div style="height:100%;border-radius:99px;width:2%;background:#334155"></div>';
                document.getElementById('sbTable').innerHTML = '<table><tr><th>#</th><th>Rider</th><th>Output</th><th>Miles</th><th>Sessions</th><th>Arcade</th><th>Peak W</th><th>Streak</th></tr>'
                  + board.map((r,i)=>'<tr><td style="font-weight:800;color:'+(i===0?'#facc15':i===1?'#cbd5e1':i===2?'#fb923c':'#64748b')+'">#'+(i+1)+'</td><td><span class="dot" style="background:'+r.color+'"></span><strong>'+r.name+'</strong></td><td style="color:#38bdf8;font-weight:700">'+r.totalKj+' kJ</td><td>'+Number(r.totalMiles).toFixed(1)+' mi</td><td>'+r.sessions+'</td><td style="color:#facc15;font-weight:700">'+Number(r.arcadeScore).toLocaleString()+'</td><td style="color:#fb923c">'+r.peakWatts+'W</td><td>'+r.streakDays+'d</td></tr>').join('')
                  + '</table>';
                const arc = sbData.arcadeScores || [];
                document.getElementById('sbArcade').innerHTML = arc.length
                  ? arc.slice(0,6).map((a,i)=>'<div style="display:flex;justify-content:space-between;padding:4px 0"><span><strong style="color:'+a.color+'">#'+(i+1)+' '+a.rider+'</strong> ('+a.game+')</span><strong style="color:#facc15">'+Number(a.score).toLocaleString()+'</strong></div>').join('')
                  : 'No Arcade scores yet.';
                const cr = sbData.crowns || [];
                document.getElementById('sbCrowns').innerHTML = cr.length
                  ? cr.slice(0,6).map(c=>'<div style="display:flex;justify-content:space-between;padding:4px 0"><span>'+c.workout+'</span><strong style="color:'+c.color+'">'+c.rider+' ('+c.totalKj+' kJ)</strong></div>').join('')
                  : 'Complete a Workout or Climb to claim a Crown!';
              }
              async function syncCloudNow(){
                document.getElementById('cmsg').textContent = 'Syncing to Remote Scoreboard...';
                const res = await fetch('/cloud-sync-now', { method:'POST' });
                document.getElementById('cmsg').textContent = await res.text();
              }
              loadLocalScoreboard();
              async function restoreBackup(){
                const f = document.getElementById('backupInput').files[0];
                if(!f){ alert('Select a cyclestudio_backup_*.zip file first.'); return; }
                if(!confirm('Restore this backup onto your Peloton? Current rides and profiles will be replaced by the backup.')) return;
                document.getElementById('bmsg').textContent = 'Restoring backup...';
                const res = await fetch('/restore', { method:'POST', body: f });
                document.getElementById('bmsg').textContent = await res.text();
              }
            </script></body></html>
        """.trimIndent()
    }

    private fun parseQueryParam(query: String, key: String): String {
        for (pair in query.split("&")) {
            val kv = pair.split("=", limit = 2)
            if (kv.size == 2 && kv[0] == key) {
                return runCatching { URLDecoder.decode(kv[1], "UTF-8") }.getOrDefault(kv[1])
            }
        }
        return ""
    }

    private fun readLine(input: BufferedInputStream): String? {
        val baos = ByteArrayOutputStream()
        while (true) {
            val b = input.read()
            if (b == -1) return if (baos.size() == 0) null else baos.toString("UTF-8")
            if (b == '\n'.code) break
            if (b != '\r'.code) baos.write(b)
        }
        return baos.toString("UTF-8")
    }

    private fun sendHtml(out: OutputStream, html: String, headOnly: Boolean = false) {
        val bytes = html.toByteArray(Charsets.UTF_8)
        val header = "HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n"
        out.write(header.toByteArray(Charsets.US_ASCII))
        if (!headOnly) out.write(bytes)
        out.flush()
    }

    private fun sendText(out: OutputStream, code: Int, text: String) {
        val bytes = text.toByteArray(Charsets.UTF_8)
        val status = if (code == 200) "200 OK" else "$code Error"
        val header = "HTTP/1.1 $status\r\nContent-Type: text/plain; charset=utf-8\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n"
        out.write(header.toByteArray(Charsets.US_ASCII))
        out.write(bytes)
        out.flush()
    }

    private fun buildPhotoWallHtml(): String {
        val photos = RideSessionManager.photosDir().listFiles()
            ?.filter { it.isFile && (it.name.startsWith("card_") || it.name.startsWith("victory_")) }
            ?.sortedByDescending { it.lastModified() }
            ?.take(20)
            .orEmpty()
        if (photos.isEmpty()) {
            return "<p class='muted'>No Workout Cards or Arcade Victory Photos yet — snap one on the bike!</p>"
        }
        return photos.joinToString("") { f ->
            "<a href='/photo/${f.name}' target='_blank'><img src='/photo/${f.name}' style='width:100%;border-radius:12px;border:1px solid #334155'></a>"
        }
    }

    private fun buildLatestRideJson(riderFilter: String): String {
        val users = RideSessionManager.db.getAllUsers()
        val targetUsers = if (riderFilter.isNotBlank()) {
            users.filter { it.name.equals(riderFilter, ignoreCase = true) }
        } else {
            listOf(RideSessionManager.activeRider.value)
        }
        val bestPair = targetUsers
            .mapNotNull { u -> RideSessionManager.db.getRidesForUser(u.id).firstOrNull()?.let { u to it } }
            .maxByOrNull { it.second.startedAt }
            ?: users.mapNotNull { u -> RideSessionManager.db.getRidesForUser(u.id).firstOrNull()?.let { u to it } }
                .maxByOrNull { it.second.startedAt }

        if (bestPair == null) {
            return JSONObject().put("error", "No saved rides yet").toString(2)
        }
        val (rider, r) = bestPair
        val isoFmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.US)
        val endMs = r.startedAt + (r.durationSec * 1000L)
        return JSONObject().apply {
            put("rideId", r.id)
            put("rider", rider.name)
            put("title", r.title)
            put("workoutType", "Indoor Cycling")
            put("startDateIso", isoFmt.format(Date(r.startedAt)))
            put("endDateIso", isoFmt.format(Date(endMs)))
            put("durationMinutes", ((r.durationSec / 60.0) * 10.0).roundToInt() / 10.0)
            put("durationSeconds", r.durationSec)
            put("calories", r.calories)
            put("totalKj", r.totalKj.roundToInt())
            put("distanceMiles", (r.distanceMiles * 100.0).roundToInt() / 100.0)
            put("avgWatts", r.avgWatts.roundToInt())
            put("maxWatts", r.maxWatts.roundToInt())
            put("avgCadence", r.avgCadence)
            put("avgResistance", r.avgResistance)
            put("avgHr", r.avgHr)
            put("maxHr", r.maxHr)
            put("fitUrl", "${getUrl()}/fit/${r.id}.fit")
        }.toString(2)
    }

    private fun createFullBackupZip(): ByteArray {
        val ctx = RideSessionManager.context()
        // Flush SQLite WAL journal into the main database file so the backup is 100% consistent
        runCatching {
            RideSessionManager.db.writableDatabase.rawQuery("PRAGMA wal_checkpoint(FULL)", null).use { }
        }
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            fun addFile(file: File, entryName: String) {
                if (!file.exists() || !file.isFile) return
                runCatching {
                    zos.putNextEntry(ZipEntry(entryName))
                    file.inputStream().use { it.copyTo(zos) }
                    zos.closeEntry()
                }
            }
            fun addDir(dir: File, prefix: String) {
                dir.listFiles()?.forEach { f ->
                    if (f.isFile) addFile(f, "$prefix/${f.name}")
                }
            }
            addFile(ctx.getDatabasePath("cyclestudio.db"), "databases/cyclestudio.db")
            val prefsFile = File(ctx.applicationInfo.dataDir, "shared_prefs/cyclestudio_prefs.xml")
            addFile(prefsFile, "shared_prefs/cyclestudio_prefs.xml")
            addDir(RideSessionManager.photosDir(), "photos")
            addDir(RideSessionManager.workoutsDir(), "workouts")
            addDir(RideSessionManager.routesDir(), "routes")
        }
        return baos.toByteArray()
    }

    private fun restoreFullBackupZip(zipBytes: ByteArray): Result<String> = runCatching {
        val ctx = RideSessionManager.context()
        var restoredCount = 0
        var restoredDb = false
        ZipInputStream(ByteArrayInputStream(zipBytes)).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                val name = entry.name
                if (!entry.isDirectory && !name.contains("..") && !name.startsWith("/")) {
                    val dest: File? = when {
                        name == "databases/cyclestudio.db" -> {
                            runCatching { RideSessionManager.db.close() }
                            val dbFile = ctx.getDatabasePath("cyclestudio.db")
                            File(dbFile.path + "-wal").delete()
                            File(dbFile.path + "-shm").delete()
                            restoredDb = true
                            dbFile
                        }
                        name == "shared_prefs/cyclestudio_prefs.xml" -> {
                            File(ctx.applicationInfo.dataDir, "shared_prefs/cyclestudio_prefs.xml")
                        }
                        name.startsWith("photos/") -> File(RideSessionManager.photosDir(), name.removePrefix("photos/"))
                        name.startsWith("workouts/") -> File(RideSessionManager.workoutsDir(), name.removePrefix("workouts/"))
                        name.startsWith("routes/") -> File(RideSessionManager.routesDir(), name.removePrefix("routes/"))
                        else -> null
                    }
                    if (dest != null) {
                        dest.parentFile?.mkdirs()
                        dest.outputStream().use { zis.copyTo(it) }
                        restoredCount++
                    }
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }
        if (restoredCount == 0) error("Backup archive contained no CycleStudio files.")
        if (restoredDb) {
            RideSessionManager.reloadRiders()
        }
        RideSessionManager.reloadLibraries()
        "Restored $restoredCount files! Profiles, rides, photos, and favorites are back."
    }

    private fun sendJson(out: OutputStream, json: String, headOnly: Boolean = false) {
        val bytes = json.toByteArray(Charsets.UTF_8)
        val header = "HTTP/1.1 200 OK\r\nContent-Type: application/json; charset=utf-8\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n"
        out.write(header.toByteArray(Charsets.US_ASCII))
        if (!headOnly) out.write(bytes)
        out.flush()
    }

    private fun sendBinary(out: OutputStream, bytes: ByteArray, mime: String, filename: String, inline: Boolean = false, headOnly: Boolean = false) {
        val disp = if (inline) "inline" else "attachment"
        val header = "HTTP/1.1 200 OK\r\nContent-Type: $mime\r\nContent-Disposition: $disp; filename=\"$filename\"\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n"
        out.write(header.toByteArray(Charsets.US_ASCII))
        if (!headOnly) out.write(bytes)
        out.flush()
    }

    private fun escapeHtml(s: String): String =
        s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("'", "&#39;")
}
