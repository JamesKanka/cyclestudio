package com.cyclestudio.app.service

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import java.lang.ref.WeakReference

/**
 * Lightweight AccessibilityService that provides:
 *  1) A working real Android Back button in the CycleStudio Top Chrome Bar over SmartTube/external apps.
 *  2) Automatic detection of the currently playing video title inside SmartTube's PlaybackActivity
 *     so rides picked directly inside SmartTube get real class/video titles instead of "SmartTube Ride".
 */
class CycleNavAccessibilityService : AccessibilityService() {

    companion object {
        private const val SMARTTUBE_PKG = "org.smarttube.stable"
        private val PLAYBACK_TITLE_IDS = listOf(
            "org.smarttube.stable:id/video_title",
            "org.smarttube.stable:id/player_title",
            "org.smarttube.stable:id/pip_title",
            "org.smarttube.stable:id/lb_details_description_title"
        )
        private val IGNORED_TITLES = setOf(
            "smarttube", "home", "search", "settings", "history", "subscriptions",
            "library", "channels", "playlists", "music", "gaming", "news", "sports",
            "trending", "watch later", "liked videos", "back", "ok", "cancel"
        )

        @Volatile
        private var instanceRef: WeakReference<CycleNavAccessibilityService>? = null

        fun isConnected(): Boolean = instanceRef?.get() != null

        fun performBack(): Boolean {
            val svc = instanceRef?.get() ?: return false
            return svc.performGlobalAction(GLOBAL_ACTION_BACK)
        }
    }

    private var lastScanMs = 0L
    private var lastDetectedTitle = ""
    private var inSmartTubePlayback = false

    override fun onServiceConnected() {
        super.onServiceConnected()
        instanceRef = WeakReference(this)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val pkg = event?.packageName?.toString() ?: return
        if (pkg != SMARTTUBE_PKG) {
            inSmartTubePlayback = false
            return
        }

        if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            val cls = event.className?.toString().orEmpty()
            if (cls.contains("PlaybackActivity", ignoreCase = true)) {
                inSmartTubePlayback = true
                scanSmartTubeTitle(force = true)
            } else if (cls.contains("BrowseActivity", ignoreCase = true) || cls.contains("SearchActivity", ignoreCase = true)) {
                inSmartTubePlayback = false
            }
            return
        }

        // Only scan content changes while SmartTube's video player is active (throttled to ~1.2s)
        if (!inSmartTubePlayback) return
        scanSmartTubeTitle(force = false)
    }

    private fun scanSmartTubeTitle(force: Boolean) {
        val now = System.currentTimeMillis()
        if (!force && now - lastScanMs < 1200L) return
        lastScanMs = now

        val root = runCatching { rootInActiveWindow }.getOrNull() ?: return
        try {
            var found: String? = null
            for (viewId in PLAYBACK_TITLE_IDS) {
                val nodes = runCatching { root.findAccessibilityNodeInfosByViewId(viewId) }.getOrNull()
                if (!nodes.isNullOrEmpty()) {
                    for (node in nodes) {
                        val txt = node.text?.toString()?.trim().orEmpty()
                        if (isLikelyVideoTitle(txt)) {
                            found = txt
                            break
                        }
                    }
                    @Suppress("DEPRECATION")
                    nodes.forEach { runCatching { it.recycle() } }
                }
                if (found != null) break
            }

            if (found != null && found != lastDetectedTitle) {
                lastDetectedTitle = found
                RideSessionManager.onExternalVideoTitleDetected(found)
            }
        } finally {
            @Suppress("DEPRECATION")
            runCatching { root.recycle() }
        }
    }

    private fun isLikelyVideoTitle(txt: String): Boolean {
        if (txt.length < 5) return false
        if (txt.matches(Regex("^\\d{1,2}:\\d{2}(:\\d{2})?(\\s*/\\s*\\d{1,2}:\\d{2}(:\\d{2})?)?$"))) return false
        if (txt.lowercase() in IGNORED_TITLES) return false
        return true
    }

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        super.onDestroy()
        if (instanceRef?.get() === this) {
            instanceRef = null
        }
    }
}
