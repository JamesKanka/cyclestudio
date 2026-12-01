package com.cyclestudio.app.ui

import android.annotation.SuppressLint
import android.app.AlertDialog
import android.content.Context
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.media.AudioManager
import android.media.ToneGenerator
import android.view.Gravity
import android.view.View
import android.view.ViewOutlineProvider
import android.view.inputmethod.EditorInfo
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.cyclestudio.app.data.FavoriteSort
import com.cyclestudio.app.data.FavoriteVideoStore
import com.cyclestudio.app.data.RideMode
import com.cyclestudio.app.data.SavedVideo
import com.cyclestudio.app.music.WorkoutRadioPlayer
import com.cyclestudio.app.sensor.TelemetrySnapshot
import com.cyclestudio.app.server.CompanionWebServer
import com.cyclestudio.app.service.RideSessionManager
import com.cyclestudio.app.service.RideSessionState
import java.net.URLEncoder
import kotlin.math.roundToInt

/**
 * Clean Netflix-style Videos Hub + Custom CycleStudio YouTube Cinema UI + Rich Family Favorites:
 *  - Source Picker grid with Quick-Launch Favorite Videos 16:9 thumbnail shelf & 1-tap Favorites button
 *  - Native Desktop YouTube (Dark Mode) with full-bleed Cinema Player on /watch pages
 *  - Rich Family Favorite Videos gallery:
 *      • Real 16:9 HD thumbnails (disk + LRU cached) & auto-repaired YouTube oEmbed titles/channels
 *      • Filter by Family Member (All / My Favorites / Individual Rider) & Category Tag
 *      • Pin-to-Top, Edit Title/Tag/Owner, Resume Playback Timestamp + Watch Progress Bar, + Add URL
 *      • 1-tap Save right in the top bar AND bottom Cinema HUD bar
 */
@SuppressLint("SetJavaScriptEnabled")
class VideoRidePane(context: Context) : FrameLayout(context) {

    private data class VideoSource(
        val name: String,
        val tagline: String,
        val badge: String,
        val accentHex: String,
        val bgHex: String,
        val url: String
    )

    private data class YtCategory(
        val label: String,
        val url: String,
        val isFavorites: Boolean = false
    )

    private val sources = listOf(
        VideoSource("YouTube", "Signed-in ad-free SmartTube + HUD", "POPULAR", "#EF4444", "#1F1114", "https://www.youtube.com"),
        VideoSource("Spin Classes", "SmartTube instructor-led spin classes", "WORKOUTS", "#38BDF8", "#0E1C2A", "https://www.youtube.com/results?search_query=30+minute+indoor+cycling+spin+class"),
        VideoSource("4K Scenic Rides", "SmartTube 4K POV (Built-In for Speed Sync)", "SCENIC 4K", "#10B981", "#0C211A", "https://www.youtube.com/results?search_query=4k+virtual+cycling+pov+scenic+ride"),
        VideoSource("Plex", "Your home movie & TV library", "PERSONAL", "#F59E0B", "#231B0E", "https://app.plex.tv/desktop"),
        VideoSource("Pluto TV", "Free live TV channels & movies", "FREE TV", "#60A5FA", "#101B2D", "https://pluto.tv"),
        VideoSource("Tubi", "Free on-demand movies & shows", "FREE MOVIES", "#FB923C", "#24160E", "https://tubitv.com"),
        VideoSource("Twitch", "Live streams, sports & gaming", "LIVE", "#A78BFA", "#1B132B", "https://m.twitch.tv"),
        VideoSource("Vimeo", "HD cycling documentaries & films", "CURATED", "#2DD4BF", "#0D2222", "https://vimeo.com/search?q=cycling+documentary")
    )

    private val ytCategories = listOf(
        YtCategory("Home", "https://www.youtube.com"),
        YtCategory("Favorites", "", isFavorites = true),
        YtCategory("Spin Classes", "https://www.youtube.com/results?search_query=30+minute+indoor+cycling+spin+class"),
        YtCategory("4K Scenic", "https://www.youtube.com/results?search_query=4k+virtual+cycling+pov+scenic+ride"),
        YtCategory("Music Videos", "https://www.youtube.com/results?search_query=workout+music+video+mix+2025"),
        YtCategory("Sports", "https://www.youtube.com/results?search_query=sports+highlights+today"),
        YtCategory("Kids & Gaming", "https://www.youtube.com/results?search_query=family+friendly+gaming+minecraft+nintendo"),
        YtCategory("Docs & Science", "https://www.youtube.com/results?search_query=4k+nature+space+documentary"),
        YtCategory("SmartTube (Native)", "smarttube://open")
    )

    var onLaunchExternalApp: ((packageName: String, deepLinkUrl: String?, rideTitle: String?, rideChannel: String?) -> Unit)? = null
    private val videoPrefs = context.getSharedPreferences("cyclestudio_prefs", Context.MODE_PRIVATE)
    private fun isSmartTubeInstalled(): Boolean = runCatching {
        context.packageManager.getLaunchIntentForPackage("org.smarttube.stable") != null
    }.getOrDefault(false)
    private var useSmartTubeForFavorites: Boolean
        get() = videoPrefs.getBoolean("fav_use_smarttube", isSmartTubeInstalled())
        set(v) { videoPrefs.edit().putBoolean("fav_use_smarttube", v).apply() }

    private val sourceHubView: LinearLayout
    private val hubFavBtn: Button
    private val hubQuickFavSection: LinearLayout
    private val hubQuickFavRow: LinearLayout

    private val playerView: LinearLayout
    private val topStrip: LinearLayout
    private val ytCategoryScroll: HorizontalScrollView
    private val ytCategoryButtons = mutableMapOf<String, Button>()
    private val searchInput: EditText
    private val webHost: FrameLayout
    private var webView: WebView? = null
    private val loadingBarTrack: FrameLayout
    private val loadingBarFill: View
    private val loadingPill: TextView
    private lateinit var favoritesOverlay: ScrollView
    private val favoritesGrid: LinearLayout
    private val warmupOverlay: LinearLayout
    private val warmupThumbImg: ImageView
    private val warmupNextTitleTv: TextView
    private val warmupNextSubTv: TextView
    private val warmupStagePillTv: TextView
    private val warmupTimerTv: TextView
    private val warmupCueTv: TextView
    private val warmupTargetTv: TextView
    private val warmupFeedbackTv: TextView
    private val warmupProgressTrack: FrameLayout
    private val warmupProgressFill: View
    private lateinit var warmupRadioBtn: Button
    private val dimOverlay: View
    private lateinit var speedSyncBtn: Button
    private val saveFavBtn: Button
    private val topFavBtn: Button
    private val transportGroup: LinearLayout
    private val playPauseBtn: TextView
    private val hudSaveBtn: TextView
    private val exitTheaterBtn: TextView
    private val hudCadence: TextView
    private val hudResistance: TextView
    private val hudWatts: TextView
    private val hudZone: TextView
    private val hudTimeKj: TextView

    private var speedSyncEnabled = false
    private var theaterMode = false
    private var isYouTubeMode = false
    private var isWatchingVideo = false
    private var isVideoPaused = false
    private var pausedByWorkout = false
    private var currentVideoUrl = ""
    private var currentVideoTitle = ""
    private var currentVideoChannel = ""
    private var currentVideoPosSec = 0
    private var currentVideoDurSec = 0
    private var lastProgressSaveMs = 0L
    private var lastSpeedInjectMs = 0L
    private var lastHudZoneKey = ""
    private var lastHudTextKey = ""
    private var lastHudUpdateMs = 0L

    // Favorites drawer filter & sort state
    private var favFilterRider = "ALL"      // "ALL", "MINE", or rider name
    private var favFilterCategory = "ALL"   // "ALL" or category name
    private var favSort = FavoriteSort.RECENT

    // Built-in 5-Minute Guided Warm-Up -> Auto-Play Video state
    private data class WarmupStage(
        val index: Int,
        val title: String,
        val cue: String,
        val minRpm: Int,
        val maxRpm: Int,
        val minRes: Int,
        val maxRes: Int
    )

    private val warmupStages = listOf(
        WarmupStage(1, "STAGE 1 / 5 • EASY SPIN", "Loosen up your knees, ankles, and hips with a relaxed spin.", 72, 85, 22, 30),
        WarmupStage(2, "STAGE 2 / 5 • WAKE UP THE LEGS", "Smooth circular pedal strokes — feel your legs warming up.", 82, 92, 28, 36),
        WarmupStage(3, "STAGE 3 / 5 • TEMPO BUILD", "Add a touch of resistance and gently lift your heart rate.", 85, 95, 34, 42),
        WarmupStage(4, "STAGE 4 / 5 • SPIN-UPS (3x20s)", "Quick fast-cadence bursts to open up your legs & lungs!", 95, 108, 30, 38),
        WarmupStage(5, "STAGE 5 / 5 • FLUSH & GET READY", "Easy flush, grab a sip of water — your video starts at 0:00!", 78, 88, 22, 30)
    )
    private var warmupActive = false
    private var warmupTargetVideo: SavedVideo? = null
    private var warmupTotalSec = 300
    private var warmupRemainingSec = 300
    private var warmupLastStageIdx = -1
    private var warmupStartedRadio = false
    private var warmupToneGen: ToneGenerator? = null
    private val warmupTickRunnable = object : Runnable {
        override fun run() {
            if (!warmupActive) return
            warmupRemainingSec--
            if (warmupRemainingSec <= 0) {
                finishWarmupAndPlayVideo()
                return
            }
            renderWarmupUi()
            postDelayed(this, 1000L)
        }
    }

    init {
        layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)

        // ==================== 1. NETFLIX-STYLE SOURCE PICKER + QUICK FAVORITES SHELF ====================
        sourceHubView = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
        }

        val hubHeader = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = 14 }
        }
        val titleCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        titleCol.addView(TextView(context).apply {
            text = "CHOOSE A VIDEO SOURCE"
            textSize = 24f
            typeface = Typeface.create("sans-serif-black", Typeface.BOLD)
            setTextColor(Color.WHITE)
            letterSpacing = 0.04f
        })
        titleCol.addView(UiKit.makeLabel(context, "Watch while riding with live cadence, resistance, and power overlaid below.", 13.5f))
        hubHeader.addView(titleCol)

        val hubSmartTubeBtn = UiKit.makeButton(context, "SmartTube (Signed-In YouTube)", "#DC2626", "#F87171", "#FFFFFF", 13.5f, 18, 10) {
            onLaunchExternalApp?.invoke("org.smarttube.stable", null, "SmartTube Ride", null)
        }.apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { rightMargin = 10 }
        }
        hubHeader.addView(hubSmartTubeBtn)

        hubFavBtn = UiKit.makeButton(context, "Favorites", "#422006", "#FACC15", "#FEF08A", 14f, 20, 10) {
            openFavoritesFromAnywhere()
        }
        hubHeader.addView(hubFavBtn)
        sourceHubView.addView(hubHeader)

        // Quick-Launch Favorites horizontal thumbnail shelf (auto-hides when 0 favorites saved)
        hubQuickFavSection = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = 14 }
        }
        val quickHeader = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = 8 }
        }
        quickHeader.addView(UiKit.makeLabel(context, "QUICK-LAUNCH FAVORITES", 12.5f, "#FACC15", bold = true).apply {
            letterSpacing = 0.08f
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        quickHeader.addView(TextView(context).apply {
            text = "Manage All >"
            textSize = 12.5f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(Color.parseColor("#38BDF8"))
            setPadding(12, 4, 4, 4)
            setOnClickListener { openFavoritesFromAnywhere() }
        })
        hubQuickFavSection.addView(quickHeader)

        val quickScroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        hubQuickFavRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        quickScroll.addView(hubQuickFavRow)
        hubQuickFavSection.addView(quickScroll)
        sourceHubView.addView(hubQuickFavSection)

        // 2 rows x 4 large cinematic source cards
        var row: LinearLayout? = null
        sources.forEachIndexed { idx, src ->
            if (idx % 4 == 0) {
                row = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        0,
                        1f
                    ).apply { bottomMargin = 12 }
                }
                sourceHubView.addView(row)
            }
            val card = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.BOTTOM
                setPadding(22, 18, 22, 20)
                background = UiKit.cardDrawable(src.bgHex, src.accentHex, 20f, 2)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply {
                    leftMargin = 6; rightMargin = 6
                }
                setOnClickListener {
                    if (isSmartTubeInstalled() && useSmartTubeForFavorites && onLaunchExternalApp != null) {
                        when (src.name) {
                            "YouTube" -> {
                                onLaunchExternalApp?.invoke("org.smarttube.stable", null, "SmartTube Ride", null)
                                return@setOnClickListener
                            }
                            "Spin Classes" -> {
                                onLaunchExternalApp?.invoke("org.smarttube.stable", src.url, "Spin Class", null)
                                return@setOnClickListener
                            }
                            "4K Scenic Rides" -> {
                                onLaunchExternalApp?.invoke("org.smarttube.stable", src.url, "4K Scenic Ride", null)
                                return@setOnClickListener
                            }
                        }
                    }
                    if (src.name == "Spin Classes") highlightYtCategory("Spin Classes")
                    else if (src.name == "4K Scenic Rides") highlightYtCategory("4K Scenic")
                    else if (src.name == "YouTube") highlightYtCategory("Home")
                    loadUrl(src.url)
                }
            }

            val badge = TextView(context).apply {
                text = src.badge
                textSize = 10.5f
                typeface = Typeface.create("sans-serif-black", Typeface.BOLD)
                setTextColor(Color.parseColor(src.accentHex))
                letterSpacing = 0.12f
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            }
            val spacer = View(context).apply { layoutParams = LinearLayout.LayoutParams(1, 0, 1f) }
            val nameTv = TextView(context).apply {
                text = src.name
                textSize = 23f
                typeface = Typeface.create("sans-serif-black", Typeface.BOLD)
                setTextColor(Color.WHITE)
            }
            val tagTv = UiKit.makeLabel(context, src.tagline, 12.5f, "#CBD5E1").apply {
                setPadding(0, 4, 0, 0)
                maxLines = 2
            }

            card.addView(badge)
            card.addView(spacer)
            card.addView(nameTv)
            card.addView(tagTv)
            row?.addView(card)
        }

        // ==================== 2. CUSTOM YOUTUBE STUDIO & VIDEO PLAYER ====================
        playerView = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
        }

        topStrip = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = 8 }
        }

        val sourcesBtn = UiKit.makeButton(context, "Sources", "#142235", "#38BDF8", "#7DD3FC", 13f, 14, 9) {
            showSourcesHub()
        }

        val backBtn = UiKit.makeButton(context, "Back", UiKit.BG_CARD, UiKit.BORDER_SUBTLE, "#CBD5E1", 13f, 14, 9) {
            if (warmupActive) {
                cancelWarmup(returnToFavorites = true)
            } else if (favoritesOverlay.visibility == View.VISIBLE) {
                favoritesOverlay.visibility = View.GONE
                if (currentVideoUrl.isBlank()) showSourcesHub()
            } else if (webView?.canGoBack() == true) {
                webView?.goBack()
            } else {
                showSourcesHub()
            }
        }.apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { leftMargin = 8 }
        }

        topFavBtn = UiKit.makeButton(context, "Favorites", "#422006", "#854D0E", "#FEF08A", 13f, 14, 9) {
            if (favoritesOverlay.visibility == View.VISIBLE) {
                favoritesOverlay.visibility = View.GONE
                if (currentVideoUrl.isBlank()) showSourcesHub()
            } else {
                highlightYtCategory("Favorites")
                showFavoritesDrawer()
            }
        }.apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { leftMargin = 8 }
        }

        searchInput = EditText(context).apply {
            hint = "Search YouTube or enter URL..."
            setTextColor(Color.WHITE)
            setHintTextColor(Color.parseColor(UiKit.TEXT_DIM))
            isSingleLine = true
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            textSize = 14f
            setPadding(16, 9, 16, 9)
            background = UiKit.cardDrawable(UiKit.BG_CARD, UiKit.BORDER_SUBTLE, 999f)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                leftMargin = 8; rightMargin = 8
            }
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_SEARCH || actionId == EditorInfo.IME_ACTION_DONE) {
                    submitSearchOrUrl()
                    true
                } else false
            }
        }

        val searchBtn = UiKit.makeButton(context, "Search", "#EF4444", "#F87171", "#FFFFFF", 13f, 14, 9) {
            submitSearchOrUrl()
        }

        saveFavBtn = UiKit.makeButton(context, "Save", UiKit.BG_CARD, UiKit.BORDER_SUBTLE, "#FACC15", 13f, 14, 9) {
            toggleFavoriteCurrentVideo()
        }.apply {
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { leftMargin = 8 }
        }

        speedSyncBtn = UiKit.makeButton(context, "Speed Sync", UiKit.BG_CARD, UiKit.BORDER_SUBTLE, "#94A3B8", 13f, 13, 9) {
            speedSyncEnabled = !speedSyncEnabled
            speedSyncBtn.background = if (speedSyncEnabled) UiKit.pillDrawable("#0B291E", "#10B981") else UiKit.pillDrawable(UiKit.BG_CARD, UiKit.BORDER_SUBTLE)
            speedSyncBtn.setTextColor(Color.parseColor(if (speedSyncEnabled) "#6EE7B7" else "#94A3B8"))
            if (!speedSyncEnabled) setVideoPlaybackRate(1.0f)
        }.apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { leftMargin = 8 }
        }

        val theaterBtn = UiKit.makeButton(context, "Theater", UiKit.BG_CARD, UiKit.BORDER_SUBTLE, "#CBD5E1", 13f, 13, 9) {
            setTheaterMode(true)
        }.apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { leftMargin = 8 }
        }

        topStrip.addView(sourcesBtn)
        topStrip.addView(backBtn)
        topStrip.addView(topFavBtn)
        topStrip.addView(searchInput)
        topStrip.addView(searchBtn)
        topStrip.addView(saveFavBtn)
        topStrip.addView(speedSyncBtn)
        topStrip.addView(theaterBtn)
        playerView.addView(topStrip)

        // Native YouTube Category Bar (shown in YouTube browse mode, auto-hides when watching video or in Theater Mode)
        ytCategoryScroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = 10 }
        }
        val catRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        for (cat in ytCategories) {
            val isFav = cat.isFavorites
            val btn = UiKit.makeButton(
                context,
                cat.label,
                UiKit.BG_CARD,
                if (isFav) "#854D0E" else UiKit.BORDER_SUBTLE,
                if (isFav) "#FDE047" else "#E2E8F0",
                12.5f,
                16,
                8
            ) {
                highlightYtCategory(cat.label)
                if (cat.isFavorites) {
                    showFavoritesDrawer()
                } else if (cat.url == "smarttube://open") {
                    onLaunchExternalApp?.invoke("org.smarttube.stable", null, "SmartTube Ride", null)
                } else {
                    favoritesOverlay.visibility = View.GONE
                    loadUrl(cat.url)
                }
            }.apply {
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    rightMargin = 8
                }
            }
            ytCategoryButtons[cat.label] = btn
            catRow.addView(btn)
        }
        ytCategoryScroll.addView(catRow)
        playerView.addView(ytCategoryScroll)

        val frame = FrameLayout(context).apply {
            background = UiKit.cardDrawable("#080B10", UiKit.BORDER_SUBTLE, 18f)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
        }

        // Lazy WebView host container (avoids spawning Chromium until user actually opens a site!)
        webHost = FrameLayout(context).apply {
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
        }

        // Sleek 4px glowing loading progress bar along top edge of WebView
        loadingBarTrack = FrameLayout(context).apply {
            setBackgroundColor(Color.parseColor("#1E293B"))
            visibility = View.GONE
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, 5, Gravity.TOP)
        }
        loadingBarFill = View(context).apply {
            setBackgroundColor(Color.parseColor("#38BDF8"))
            layoutParams = LayoutParams(0, LayoutParams.MATCH_PARENT)
        }
        loadingBarTrack.addView(loadingBarFill)

        loadingPill = TextView(context).apply {
            text = "Loading..."
            textSize = 14f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(Color.parseColor("#E2E8F0"))
            setPadding(22, 10, 22, 10)
            background = UiKit.pillDrawable("#E60F172A", "#38BDF8")
            visibility = View.GONE
            layoutParams = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.CENTER)
        }

        // Rich Family Favorite Videos Gallery Overlay
        favoritesOverlay = ScrollView(context).apply {
            setBackgroundColor(Color.parseColor("#080B10"))
            visibility = View.GONE
            setPadding(22, 18, 22, 80)
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
        }
        favoritesGrid = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
        }
        favoritesOverlay.addView(favoritesGrid)

        // Built-In 5-Minute Guided Warm-Up Overlay (auto-transitions straight into the selected video!)
        warmupOverlay = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setBackgroundColor(Color.parseColor("#F5080B10"))
            setPadding(42, 26, 42, 86)
            visibility = View.GONE
            isClickable = true
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
        }

        // Up-Next Video Preview Card
        val upNextCard = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = UiKit.cardDrawable(UiKit.BG_CARD, "#334155", 16f)
            setPadding(14, 12, 20, 12)
            layoutParams = LinearLayout.LayoutParams(920, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = 20
            }
        }
        warmupThumbImg = ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = UiKit.cardDrawable("#111827", "#1F2937", 10f)
            clipToOutline = true
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height, 10f)
                }
            }
            layoutParams = LinearLayout.LayoutParams(178, 100).apply { rightMargin = 16 }
        }
        val upNextTextCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        upNextTextCol.addView(UiKit.makeLabel(context, "UP NEXT  •  AUTO-STARTS WHEN WARM-UP FINISHES", 11.5f, "#2DD4BF", bold = true).apply {
            letterSpacing = 0.08f
        })
        warmupNextTitleTv = TextView(context).apply {
            text = "Cycling Class"
            textSize = 18f
            typeface = Typeface.create("sans-serif-black", Typeface.BOLD)
            setTextColor(Color.WHITE)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, 4, 0, 2)
        }
        warmupNextSubTv = UiKit.makeLabel(context, "", 13f, UiKit.TEXT_MUTED)
        upNextTextCol.addView(warmupNextTitleTv)
        upNextTextCol.addView(warmupNextSubTv)
        upNextCard.addView(warmupThumbImg)
        upNextCard.addView(upNextTextCol)
        warmupOverlay.addView(upNextCard)

        // Hero Guided Warm-Up Card
        val heroCard = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            background = UiKit.cardDrawable("#0D1520", "#1E3A5F", 22f, 2)
            setPadding(36, 26, 36, 26)
            layoutParams = LinearLayout.LayoutParams(920, 0, 1f).apply { bottomMargin = 18 }
        }
        warmupStagePillTv = TextView(context).apply {
            text = "STAGE 1 / 5 • EASY SPIN"
            textSize = 13f
            typeface = Typeface.create("sans-serif-black", Typeface.BOLD)
            setTextColor(Color.parseColor("#5EEAD4"))
            letterSpacing = 0.10f
            setPadding(18, 7, 18, 7)
            background = UiKit.pillDrawable("#132A2E", "#2DD4BF")
        }
        warmupTimerTv = TextView(context).apply {
            text = "5:00"
            textSize = 86f
            typeface = Typeface.create("sans-serif-black", Typeface.BOLD)
            fontFeatureSettings = "tnum"
            setTextColor(Color.WHITE)
            setPadding(0, 8, 0, 4)
        }
        warmupCueTv = TextView(context).apply {
            text = "Loosen up your knees, ankles, and hips with a relaxed spin."
            textSize = 18f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(Color.parseColor("#E2E8F0"))
            gravity = Gravity.CENTER
            setPadding(0, 2, 0, 14)
        }
        warmupTargetTv = TextView(context).apply {
            text = "TARGET CADENCE: 72–85 RPM   •   TARGET RESISTANCE: 22–30"
            textSize = 15f
            typeface = Typeface.create("sans-serif-black", Typeface.BOLD)
            setTextColor(Color.parseColor("#38BDF8"))
            setPadding(0, 0, 0, 12)
        }
        warmupFeedbackTv = TextView(context).apply {
            text = "START PEDALING TO WARM UP"
            textSize = 13.5f
            typeface = Typeface.create("sans-serif-black", Typeface.BOLD)
            setTextColor(Color.parseColor("#FDE047"))
            setPadding(18, 7, 18, 7)
            background = UiKit.pillDrawable("#2A2210", "#F59E0B")
        }
        val progSpacer = View(context).apply { layoutParams = LinearLayout.LayoutParams(1, 0, 1f) }
        warmupProgressTrack = FrameLayout(context).apply {
            background = UiKit.pillDrawable("#1E293B")
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 14)
        }
        warmupProgressFill = View(context).apply {
            background = UiKit.pillDrawable("#14B8A6")
            layoutParams = LayoutParams(0, LayoutParams.MATCH_PARENT)
        }
        warmupProgressTrack.addView(warmupProgressFill)

        heroCard.addView(warmupStagePillTv)
        heroCard.addView(warmupTimerTv)
        heroCard.addView(warmupCueTv)
        heroCard.addView(warmupTargetTv)
        heroCard.addView(warmupFeedbackTv)
        heroCard.addView(progSpacer)
        heroCard.addView(warmupProgressTrack)
        warmupOverlay.addView(heroCard)

        // Warm-Up Action Buttons Row
        val wuControls = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(920, LinearLayout.LayoutParams.WRAP_CONTENT)
        }
        wuControls.addView(UiKit.makeButton(context, "-1 min", UiKit.BG_CARD, UiKit.BORDER_SUBTLE, "#CBD5E1", 13.5f, 16, 10) {
            adjustWarmupSeconds(-60)
        }.apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { rightMargin = 10 }
        })
        wuControls.addView(UiKit.makeButton(context, "+1 min", UiKit.BG_CARD, UiKit.BORDER_SUBTLE, "#CBD5E1", 13.5f, 16, 10) {
            adjustWarmupSeconds(60)
        }.apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { rightMargin = 14 }
        })
        warmupRadioBtn = UiKit.makeButton(context, "Radio Music: Play", "#0C2538", "#38BDF8", "#7DD3FC", 13.5f, 18, 10) {
            if (WorkoutRadioPlayer.state.value.isPlaying) {
                WorkoutRadioPlayer.togglePlayPause()
                warmupRadioBtn.text = "Radio Music: Play"
            } else {
                warmupStartedRadio = true
                WorkoutRadioPlayer.togglePlayPause()
                warmupRadioBtn.text = "Radio Music: Pause"
            }
        }.apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { rightMargin = 14 }
        }
        wuControls.addView(warmupRadioBtn)
        wuControls.addView(View(context).apply { layoutParams = LinearLayout.LayoutParams(0, 1, 1f) })
        wuControls.addView(UiKit.makeButton(context, "Cancel", "#2A1215", "#7F1D1D", "#FCA5A5", 13.5f, 16, 10) {
            cancelWarmup(returnToFavorites = true)
        }.apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { rightMargin = 10 }
        })
        wuControls.addView(UiKit.makeButton(context, "Start Video Now >", "#059669", "#10B981", "#FFFFFF", 14.5f, 22, 10) {
            finishWarmupAndPlayVideo()
        })
        warmupOverlay.addView(wuControls)

        dimOverlay = View(context).apply {
            setBackgroundColor(Color.parseColor("#88000000"))
            visibility = View.GONE
            isClickable = false
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
        }

        // ==================== SLIM BOTTOM TELEMETRY + NATIVE CINEMA TRANSPORT HUD ====================
        val hudBar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(18, 9, 18, 9)
            background = UiKit.pillDrawable("#DE080B10", "#334155")
            layoutParams = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
                bottomMargin = 12
            }
        }

        transportGroup = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                rightMargin = 10
            }
        }
        val rwBtn = makeTransportPill("-15s") { seekVideoBy(-15) }
        playPauseBtn = makeTransportPill("Pause") { toggleVideoPlayPause() }
        val ffBtn = makeTransportPill("+15s") { seekVideoBy(15) }
        hudSaveBtn = makeTransportPill("Save") { toggleFavoriteCurrentVideo() }
        val gridBtn = makeTransportPill("Back") {
            if (webView?.canGoBack() == true) webView?.goBack() else loadUrl("https://www.youtube.com")
        }
        transportGroup.addView(gridBtn)
        transportGroup.addView(rwBtn)
        transportGroup.addView(playPauseBtn)
        transportGroup.addView(ffBtn)
        transportGroup.addView(hudSaveBtn)

        hudCadence = makeHudLabel("0 RPM", "#A78BFA", 16f)
        hudResistance = makeHudLabel("RES 0", "#FB923C", 16f)
        hudWatts = makeHudLabel("0 W", "#38BDF8", 19f)
        hudZone = TextView(context).apply {
            text = "Z1"
            textSize = 11.5f
            typeface = Typeface.create("sans-serif-black", Typeface.BOLD)
            setTextColor(Color.WHITE)
            setPadding(10, 4, 10, 4)
            background = UiKit.pillDrawable("#64748B")
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                leftMargin = 4; rightMargin = 10
            }
        }
        hudTimeKj = makeHudLabel("00:00  •  0 kJ", "#E2E8F0", 15f)

        exitTheaterBtn = TextView(context).apply {
            text = "Controls"
            textSize = 12f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(Color.parseColor("#7DD3FC"))
            setPadding(13, 5, 13, 5)
            background = UiKit.pillDrawable("#0C2538", "#38BDF8")
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { leftMargin = 10 }
            setOnClickListener { setTheaterMode(false) }
        }

        hudBar.addView(transportGroup)
        hudBar.addView(hudCadence)
        hudBar.addView(hudResistance)
        hudBar.addView(hudWatts)
        hudBar.addView(hudZone)
        hudBar.addView(hudTimeKj)
        hudBar.addView(exitTheaterBtn)

        frame.addView(webHost)
        frame.addView(loadingBarTrack)
        frame.addView(loadingPill)
        frame.addView(favoritesOverlay)
        frame.addView(warmupOverlay)
        frame.addView(dimOverlay)
        frame.addView(hudBar)
        playerView.addView(frame)

        addView(sourceHubView)
        addView(playerView)

        refreshHubFavoritesShelf()
    }

    private fun ensureWebView(): WebView {
        webView?.let { return it }

        // Force native YouTube Dark Mode via YouTube's official PREF cookie
        runCatching {
            val cm = CookieManager.getInstance()
            cm.setAcceptCookie(true)
            cm.setCookie("https://www.youtube.com", "PREF=f6=400&hl=en; Domain=.youtube.com; Path=/")
            cm.flush()
        }

        val wv = WebView(context).apply {
            setBackgroundColor(Color.parseColor("#080B10"))
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
            WebViewBooster.configure(this, desktopUserAgent = true)

            addJavascriptInterface(object {
                @JavascriptInterface
                fun onWatchState(
                    watching: Boolean,
                    title: String,
                    channel: String,
                    url: String,
                    paused: Boolean,
                    posSec: Int,
                    durSec: Int
                ) {
                    post {
                        isWatchingVideo = watching
                        if (url.isNotBlank()) currentVideoUrl = url
                        val cleanTitle = cleanYouTubeTitle(title)
                        if (cleanTitle.isNotBlank()) currentVideoTitle = cleanTitle
                        if (channel.isNotBlank()) currentVideoChannel = channel.trim()
                        isVideoPaused = paused
                        currentVideoPosSec = posSec.coerceAtLeast(0)
                        currentVideoDurSec = durSec.coerceAtLeast(0)

                        val now = System.currentTimeMillis()
                        if (watching && durSec >= 45 && now - lastProgressSaveMs >= 5000L && currentVideoUrl.isNotBlank()) {
                            lastProgressSaveMs = now
                            FavoriteVideoStore.updateProgress(context, currentVideoUrl, currentVideoPosSec, currentVideoDurSec)
                        }
                        updateYouTubeChromeVisibility()
                    }
                }
            }, "CycleYT")

            webViewClient = object : WebViewClient() {
                override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? {
                    return WebViewBooster.interceptIfTracker(request?.url) ?: super.shouldInterceptRequest(view, request)
                }

                override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
                    super.onPageStarted(view, url, favicon)
                    val host = runCatching { android.net.Uri.parse(url).host?.removePrefix("www.") }.getOrNull()
                    setLoadingProgress(12, host)
                }

                override fun onPageCommitVisible(view: WebView?, url: String?) {
                    super.onPageCommitVisible(view, url)
                    val u = url ?: return
                    if (u.contains("youtube.com") || u.contains("youtu.be")) {
                        injectCustomYouTubeTheme()
                    }
                    loadingPill.visibility = View.GONE
                }

                override fun onPageFinished(view: WebView?, url: String?) {
                    super.onPageFinished(view, url)
                    setLoadingProgress(100, null)
                    runCatching { CookieManager.getInstance().flush() }
                    val u = url ?: return
                    currentVideoUrl = u
                    val isYt = u.contains("youtube.com") || u.contains("youtu.be")
                    isYouTubeMode = isYt
                    if (isYt) {
                        injectCustomYouTubeTheme()
                    } else {
                        val pageTitle = view?.title?.trim() ?: ""
                        if (pageTitle.isNotBlank()) currentVideoTitle = pageTitle
                        currentVideoChannel = ""
                    }
                    updateYouTubeChromeVisibility()
                }
            }

            webChromeClient = object : WebChromeClient() {
                override fun onProgressChanged(view: WebView?, newProgress: Int) {
                    setLoadingProgress(newProgress, null)
                }
            }
        }

        webView = wv
        webHost.addView(wv)
        return wv
    }

    private fun setLoadingProgress(progress: Int, hostLabel: String?) {
        if (hostLabel != null && hostLabel.isNotBlank()) {
            loadingPill.text = "Loading $hostLabel..."
        }
        if (progress >= 95) {
            loadingBarTrack.visibility = View.GONE
            loadingPill.visibility = View.GONE
            return
        }
        loadingBarTrack.visibility = View.VISIBLE
        if (progress < 65 && favoritesOverlay.visibility != View.VISIBLE) {
            loadingPill.visibility = View.VISIBLE
        } else {
            loadingPill.visibility = View.GONE
        }
        val trackW = loadingBarTrack.width
        if (trackW > 0) {
            val fillW = ((trackW * progress.coerceIn(8, 95)) / 100f).roundToInt()
            loadingBarFill.layoutParams = LayoutParams(fillW, LayoutParams.MATCH_PARENT)
        }
    }

    private fun cleanYouTubeTitle(raw: String): String {
        val cleaned = raw
            .replace(Regex("^\\(\\d+\\)\\s*"), "")
            .replace(" - YouTube", "")
            .trim()
        return if (FavoriteVideoStore.isGenericTitle(cleaned)) "" else cleaned
    }

    private fun makeTransportPill(label: String, onClick: () -> Unit): TextView {
        return TextView(context).apply {
            text = label
            textSize = 12f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(Color.WHITE)
            setPadding(12, 5, 12, 5)
            background = UiKit.pillDrawable("#1E293B", "#475569")
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                rightMargin = 6
            }
            setOnClickListener { onClick() }
        }
    }

    private fun highlightYtCategory(activeLabel: String) {
        for ((lbl, btn) in ytCategoryButtons) {
            val active = lbl == activeLabel
            val isFav = lbl == "Favorites"
            btn.background = when {
                active && isFav -> UiKit.pillDrawable("#854D0E", "#FACC15")
                active -> UiKit.pillDrawable("#DC2626", "#F87171")
                isFav -> UiKit.pillDrawable(UiKit.BG_CARD, "#854D0E")
                else -> UiKit.pillDrawable(UiKit.BG_CARD, UiKit.BORDER_SUBTLE)
            }
        }
    }

    private fun updateYouTubeChromeVisibility() {
        val showCat = isYouTubeMode && !theaterMode && !isWatchingVideo
        ytCategoryScroll.visibility = if (showCat) View.VISIBLE else View.GONE
        val canSave = currentVideoUrl.isNotBlank() && favoritesOverlay.visibility != View.VISIBLE
        saveFavBtn.visibility = if (canSave && !theaterMode) View.VISIBLE else View.GONE
        transportGroup.visibility = if (isYouTubeMode && isWatchingVideo && favoritesOverlay.visibility != View.VISIBLE) View.VISIBLE else View.GONE
        playPauseBtn.text = if (isVideoPaused) "Play" else "Pause"

        val isSaved = FavoriteVideoStore.isSaved(context, currentVideoUrl)
        saveFavBtn.text = if (isSaved) "Saved" else "Save"
        saveFavBtn.background = if (isSaved) UiKit.pillDrawable("#422006", "#FACC15") else UiKit.pillDrawable(UiKit.BG_CARD, UiKit.BORDER_SUBTLE)
        saveFavBtn.setTextColor(Color.parseColor(if (isSaved) "#FEF08A" else "#FACC15"))

        hudSaveBtn.text = if (isSaved) "Saved" else "Save"
        hudSaveBtn.background = if (isSaved) UiKit.pillDrawable("#422006", "#FACC15") else UiKit.pillDrawable("#1E293B", "#475569")
        hudSaveBtn.setTextColor(Color.parseColor(if (isSaved) "#FEF08A" else "#FACC15"))
    }

    private fun injectCustomYouTubeTheme() {
        val js = """
            (function() {
                if (window.__cycleYtInstalled) {
                    window.__cycleYtSync && window.__cycleYtSync();
                    return;
                }
                window.__cycleYtInstalled = true;

                const css = `
                    html, body, ytd-app {
                        background: #080B10 !important;
                        --yt-spec-base-background: #080B10 !important;
                        --yt-spec-raised-background: #121824 !important;
                    }
                    #masthead-container,
                    ytd-masthead,
                    ytd-mini-guide-renderer,
                    tp-yt-app-drawer,
                    ytd-mealbar-promo-renderer,
                    ytd-consent-bump-v2-lightbox,
                    #cinematics,
                    ytd-video-preview,
                    ytd-moving-thumbnail-renderer,
                    #mouseover-overlay,
                    #hover-overlays,
                    ytd-live-chat-frame,
                    #chat-container,
                    #masthead-ad,
                    ytd-ad-slot-renderer,
                    ytd-in-feed-ad-layout-renderer,
                    ytd-banner-promo-renderer,
                    ytd-statement-banner-renderer,
                    ytd-primetime-promo-renderer,
                    ytd-promoted-sparkles-web-renderer,
                    ytd-rich-item-renderer:has(ytd-ad-slot-renderer) {
                        display: none !important;
                        height: 0 !important;
                    }
                    ytd-app, #page-manager {
                        margin-top: 0 !important;
                        margin-left: 0 !important;
                        padding-top: 4px !important;
                    }
                    #page-manager {
                        padding-bottom: 84px !important;
                    }
                    body.cs-watching {
                        overflow: hidden !important;
                        background: #000 !important;
                    }
                    body.cs-watching #secondary,
                    body.cs-watching #below,
                    body.cs-watching #comments,
                    body.cs-watching #related {
                        display: none !important;
                    }
                    body.cs-watching #movie_player {
                        position: fixed !important;
                        top: 0 !important;
                        left: 0 !important;
                        right: 0 !important;
                        bottom: 0 !important;
                        width: 100vw !important;
                        height: 100vh !important;
                        z-index: 9999 !important;
                        background: #000 !important;
                    }
                    body.cs-watching #movie_player .html5-video-container,
                    body.cs-watching #movie_player video.html5-main-video {
                        width: 100vw !important;
                        height: 100vh !important;
                        left: 0 !important;
                        top: 0 !important;
                        object-fit: contain !important;
                    }
                `;

                const style = document.createElement('style');
                style.id = 'cyclestudio-yt-style';
                style.textContent = css;
                (document.head || document.documentElement).appendChild(style);

                var lastWatchUrl = '';
                window.__cycleYtSync = function() {
                    const url = location.href || '';
                    const watching = url.indexOf('/watch') !== -1 || url.indexOf('/shorts/') !== -1 || url.indexOf('/live/') !== -1;
                    document.body.classList.toggle('cs-watching', watching);
                    const v = document.querySelector('video');
                    if (watching && url !== lastWatchUrl) {
                        lastWatchUrl = url;
                        if (v) {
                            try { v.muted = false; v.play(); } catch(e) {}
                        }
                    } else if (!watching) {
                        lastWatchUrl = '';
                    }
                    const paused = v ? v.paused : false;
                    const posSec = (v && isFinite(v.currentTime)) ? Math.floor(v.currentTime) : 0;
                    const durSec = (v && isFinite(v.duration)) ? Math.floor(v.duration) : 0;

                    var realTitle = '';
                    try {
                        const h1 = document.querySelector('ytd-watch-metadata h1 yt-formatted-string')
                            || document.querySelector('#above-the-fold #title yt-formatted-string')
                            || document.querySelector('#title h1');
                        if (h1 && h1.textContent && h1.textContent.trim().length > 0) {
                            realTitle = h1.textContent.trim();
                        }
                    } catch(e) {}
                    if (!realTitle) realTitle = document.title || '';

                    var channel = '';
                    try {
                        const ch = document.querySelector('ytd-watch-metadata ytd-channel-name a')
                            || document.querySelector('#owner #channel-name a')
                            || document.querySelector('#upload-info ytd-channel-name a');
                        if (ch && ch.textContent) channel = ch.textContent.trim();
                    } catch(e) {}

                    try {
                        CycleYT.onWatchState(watching, realTitle, channel, url, paused, posSec, durSec);
                    } catch(e) {}
                };

                setInterval(window.__cycleYtSync, 1000);
                window.__cycleYtSync();
            })();
        """.trimIndent()
        webView?.evaluateJavascript(js, null)
    }

    private fun toggleVideoPlayPause() {
        pausedByWorkout = false
        val js = "(function(){ var v=document.querySelector('video'); if(v){ if(v.paused) v.play(); else v.pause(); window.__cycleYtSync && window.__cycleYtSync(); } })();"
        webView?.evaluateJavascript(js, null)
    }

    /**
     * Syncs active YouTube / HTML5 video playback (and Guided Warm-Up countdown)
     * with the top bar's workout PAUSE / RESUME / FINISH buttons.
     */
    fun onWorkoutPausedChanged(paused: Boolean) {
        if (paused) {
            if (warmupActive) {
                removeCallbacks(warmupTickRunnable)
                warmupFeedbackTv.text = "WORKOUT PAUSED — TAP RESUME ABOVE"
                warmupFeedbackTv.setTextColor(Color.parseColor("#FDE047"))
                warmupFeedbackTv.background = UiKit.pillDrawable("#2A2210", "#F59E0B")
            }
            val wv = webView ?: return
            val js = "(function(){ var vs=document.querySelectorAll('video'); var did=false; vs.forEach(function(v){ if(!v.paused){ try{ v.pause(); did=true; }catch(e){} } }); window.__cycleYtSync && window.__cycleYtSync(); return did ? '1' : '0'; })();"
            wv.evaluateJavascript(js) { res ->
                if (res != null && res.contains("1")) {
                    pausedByWorkout = true
                    isVideoPaused = true
                    updateYouTubeChromeVisibility()
                }
            }
        } else {
            if (warmupActive) {
                removeCallbacks(warmupTickRunnable)
                postDelayed(warmupTickRunnable, 1000L)
                renderWarmupUi()
            }
            val wv = webView ?: return
            if (pausedByWorkout || (isWatchingVideo && isVideoPaused)) {
                pausedByWorkout = false
                val js = "(function(){ var v=document.querySelector('video'); if(v && v.paused){ try{ v.play(); }catch(e){} } window.__cycleYtSync && window.__cycleYtSync(); })();"
                wv.evaluateJavascript(js, null)
                isVideoPaused = false
                updateYouTubeChromeVisibility()
            }
        }
    }

    private fun seekVideoBy(deltaSec: Int) {
        val js = "(function(){ var v=document.querySelector('video'); if(v){ v.currentTime = Math.max(0, v.currentTime + ($deltaSec)); } })();"
        webView?.evaluateJavascript(js, null)
    }

    // ==================== FAVORITE VIDEOS ACTIONS & RICH GALLERY ====================
    private fun toggleFavoriteCurrentVideo() {
        if (currentVideoUrl.isBlank()) return
        if (FavoriteVideoStore.isSaved(context, currentVideoUrl)) {
            FavoriteVideoStore.remove(context, currentVideoUrl)
            Toast.makeText(context, "Removed from Favorites", Toast.LENGTH_SHORT).show()
        } else {
            val rider = RideSessionManager.activeRider.value.name
            val title = currentVideoTitle.ifBlank { "Saved Video" }
            val cat = FavoriteVideoStore.inferCategory(title, currentVideoChannel, currentVideoUrl)
            FavoriteVideoStore.upsert(
                context,
                SavedVideo(
                    title = title,
                    url = currentVideoUrl,
                    savedBy = rider,
                    channel = currentVideoChannel,
                    category = cat,
                    resumeSec = if (currentVideoPosSec >= 15 && currentVideoDurSec >= 45) currentVideoPosSec else 0,
                    durationSec = currentVideoDurSec
                )
            )
            Toast.makeText(context, "Saved to Family Favorites!", Toast.LENGTH_SHORT).show()
            // Auto-enrich via YouTube oEmbed if title or channel wasn't ready in DOM yet
            FavoriteVideoStore.enrichMissingMetadataAsync(context) {
                refreshHubFavoritesShelf()
                if (favoritesOverlay.visibility == View.VISIBLE) showFavoritesDrawer()
            }
        }
        refreshHubFavoritesShelf()
        updateYouTubeChromeVisibility()
    }

    private fun openFavoritesFromAnywhere() {
        sourceHubView.visibility = View.GONE
        playerView.visibility = View.VISIBLE
        setTheaterMode(false)
        highlightYtCategory("Favorites")
        showFavoritesDrawer()
        FavoriteVideoStore.enrichMissingMetadataAsync(context) {
            refreshHubFavoritesShelf()
            if (favoritesOverlay.visibility == View.VISIBLE) showFavoritesDrawer()
        }
    }

    private fun launchSavedVideo(v: SavedVideo, restartFromZero: Boolean = false) {
        cancelWarmup(returnToFavorites = false)
        favoritesOverlay.visibility = View.GONE
        FavoriteVideoStore.markWatched(context, v.url)
        val targetUrl = if (!restartFromZero && v.resumeSec >= 15 && v.videoId != null) {
            "https://www.youtube.com/watch?v=${v.videoId}&t=${v.resumeSec}s"
        } else {
            v.url
        }
        if (useSmartTubeForFavorites && v.videoId != null && onLaunchExternalApp != null) {
            onLaunchExternalApp?.invoke("org.smarttube.stable", targetUrl, v.title, v.channel)
            return
        }
        RideSessionManager.armRideForPedalStart(v.title, v.videoId?.let { "yt:$it" }, v.channel)
        currentVideoTitle = v.title
        currentVideoChannel = v.channel
        loadUrl(targetUrl)
    }

    private fun startWarmupIntoVideo(v: SavedVideo) {
        removeCallbacks(warmupTickRunnable)
        warmupTargetVideo = v
        warmupTotalSec = 300
        warmupRemainingSec = 300
        warmupLastStageIdx = -1
        warmupActive = true
        warmupStartedRadio = false

        sourceHubView.visibility = View.GONE
        playerView.visibility = View.VISIBLE
        favoritesOverlay.visibility = View.GONE
        setTheaterMode(false)
        warmupOverlay.visibility = View.VISIBLE
        webView?.onPause()

        // Populate Up-Next video preview with instant cached HD thumbnail!
        warmupNextTitleTv.text = v.title
        warmupNextSubTv.text = buildString {
            if (v.channel.isNotBlank()) append(v.channel)
            val durStr = FavoriteVideoStore.formatDuration(v.effectiveDurationSec)
            if (durStr.isNotBlank()) {
                if (isNotEmpty()) append("  •  ")
                append(durStr)
            }
        }
        val thumbUrl = v.effectiveThumbnailUrl
        val cached = FavoriteVideoStore.getCachedThumbnail(thumbUrl)
        if (cached != null) {
            warmupThumbImg.setImageBitmap(cached)
        } else {
            warmupThumbImg.setImageDrawable(null)
            FavoriteVideoStore.loadThumbnailAsync(context, thumbUrl) { bmp ->
                if (bmp != null) warmupThumbImg.setImageBitmap(bmp)
            }
        }

        // Auto-start a ride session if none is active so warm-up miles & kJ count!
        if (!RideSessionManager.session.value.isRecording) {
            RideSessionManager.startFreeRide("Warm-Up + ${v.title.take(36)}", RideMode.VIDEO_RIDE)
        }
        warmupRadioBtn.text = if (WorkoutRadioPlayer.state.value.isPlaying) "Radio Music: Pause" else "Radio Music: Play"
        renderWarmupUi()
        playWarmupTone(ToneGenerator.TONE_PROP_BEEP, 80)
        postDelayed(warmupTickRunnable, 1000L)
    }

    private fun adjustWarmupSeconds(deltaSec: Int) {
        if (!warmupActive) return
        warmupRemainingSec = (warmupRemainingSec + deltaSec).coerceIn(30, 600)
        if (warmupRemainingSec > warmupTotalSec) warmupTotalSec = warmupRemainingSec
        renderWarmupUi()
    }

    private fun currentWarmupStage(): WarmupStage {
        val elapsedFrac = (1f - (warmupRemainingSec.toFloat() / warmupTotalSec.coerceAtLeast(1).toFloat())).coerceIn(0f, 0.999f)
        val idx = (elapsedFrac * warmupStages.size).toInt().coerceIn(0, warmupStages.lastIndex)
        return warmupStages[idx]
    }

    private fun renderWarmupUi() {
        val stage = currentWarmupStage()
        if (warmupLastStageIdx >= 0 && stage.index != warmupLastStageIdx) {
            playWarmupTone(ToneGenerator.TONE_PROP_BEEP, 90)
        }
        warmupLastStageIdx = stage.index
        warmupStagePillTv.text = stage.title
        warmupTimerTv.text = FavoriteVideoStore.formatDuration(warmupRemainingSec).ifBlank { "0:00" }
        warmupCueTv.text = stage.cue
        warmupTargetTv.text = "TARGET CADENCE: ${stage.minRpm}–${stage.maxRpm} RPM   •   TARGET RESISTANCE: ${stage.minRes}–${stage.maxRes}"

        val elapsedFrac = (1f - (warmupRemainingSec.toFloat() / warmupTotalSec.coerceAtLeast(1).toFloat())).coerceIn(0.02f, 1f)
        warmupProgressTrack.post {
            val w = warmupProgressTrack.width
            if (w > 0) {
                warmupProgressFill.layoutParams = LayoutParams((w * elapsedFrac).roundToInt(), LayoutParams.MATCH_PARENT)
            }
        }
    }

    private fun updateWarmupLiveFeedback(snap: TelemetrySnapshot) {
        if (!warmupActive) return
        val stage = currentWarmupStage()
        val rpm = snap.cadenceRpm
        val res = snap.resistance
        when {
            rpm < 20 -> {
                warmupFeedbackTv.text = "START PEDALING TO WARM UP"
                warmupFeedbackTv.setTextColor(Color.parseColor("#FDE047"))
                warmupFeedbackTv.background = UiKit.pillDrawable("#2A2210", "#F59E0B")
            }
            rpm < stage.minRpm - 4 -> {
                warmupFeedbackTv.text = "PICK UP CADENCE -> ${stage.minRpm}+ RPM (NOW: $rpm)"
                warmupFeedbackTv.setTextColor(Color.parseColor("#FDE047"))
                warmupFeedbackTv.background = UiKit.pillDrawable("#2A2210", "#F59E0B")
            }
            res < stage.minRes - 3 -> {
                warmupFeedbackTv.text = "ADD A TOUCH OF RESISTANCE -> ${stage.minRes}+ (NOW: $res)"
                warmupFeedbackTv.setTextColor(Color.parseColor("#FDBA74"))
                warmupFeedbackTv.background = UiKit.pillDrawable("#3B190C", "#FB923C")
            }
            else -> {
                warmupFeedbackTv.text = "ON TARGET — GREAT WARM-UP PACE! ($rpm RPM • RES $res)"
                warmupFeedbackTv.setTextColor(Color.parseColor("#6EE7B7"))
                warmupFeedbackTv.background = UiKit.pillDrawable("#0B291E", "#10B981")
            }
        }
    }

    private fun finishWarmupAndPlayVideo() {
        val target = warmupTargetVideo
        val shouldStopRadio = warmupStartedRadio && WorkoutRadioPlayer.state.value.isPlaying
        cancelWarmup(returnToFavorites = false)
        if (shouldStopRadio) {
            WorkoutRadioPlayer.stop()
        }
        playWarmupTone(ToneGenerator.TONE_PROP_BEEP2, 160)
        if (target != null) {
            Toast.makeText(context, "Warm-up complete! Starting ${target.title.take(36)}...", Toast.LENGTH_SHORT).show()
            launchSavedVideo(target, restartFromZero = false)
        }
    }

    private fun cancelWarmup(returnToFavorites: Boolean) {
        warmupActive = false
        removeCallbacks(warmupTickRunnable)
        warmupOverlay.visibility = View.GONE
        warmupTargetVideo = null
        if (returnToFavorites) {
            showFavoritesDrawer()
        }
    }

    private fun playWarmupTone(tone: Int, durationMs: Int) {
        runCatching {
            if (warmupToneGen == null) {
                warmupToneGen = ToneGenerator(AudioManager.STREAM_MUSIC, 70)
            }
            warmupToneGen?.startTone(tone, durationMs)
        }
    }

    private fun categoryColor(cat: String): Pair<String, String> = when (cat) {
        "Spin" -> "#0C2538" to "#38BDF8"
        "Scenic" -> "#0B291E" to "#34D399"
        "Warmup" -> "#132A2E" to "#2DD4BF"
        "Music" -> "#24143D" to "#C084FC"
        "Kids" -> "#3D260A" to "#FBBF24"
        "Sports" -> "#3B190C" to "#FB923C"
        "Shows" -> "#381224" to "#FB7185"
        else -> "#1E293B" to "#94A3B8"
    }

    private fun buildThumbnailBox(v: SavedVideo, heightPx: Int, compact: Boolean): FrameLayout {
        val box = FrameLayout(context).apply {
            background = UiKit.cardDrawable("#111827", "#1F2937", 12f)
            clipToOutline = true
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height, 12f)
                }
            }
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, heightPx)
        }

        // Branded fallback center label (visible until thumbnail loads or for non-YouTube URLs)
        val fallbackLabel = TextView(context).apply {
            text = when {
                v.url.contains("plex") -> "PLEX"
                v.url.contains("twitch") -> "TWITCH"
                v.url.contains("vimeo") -> "VIMEO"
                v.url.contains("pluto") -> "PLUTO TV"
                v.url.contains("tubi") -> "TUBI"
                else -> "VIDEO"
            }
            textSize = if (compact) 14f else 18f
            typeface = Typeface.create("sans-serif-black", Typeface.BOLD)
            setTextColor(Color.parseColor("#334155"))
            gravity = Gravity.CENTER
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
        }
        box.addView(fallbackLabel)

        val img = ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
        }
        box.addView(img)
        val thumbUrl = v.effectiveThumbnailUrl
        if (thumbUrl.isNotBlank()) {
            // 0ms synchronous instant hit when pre-warmed in RAM from permanent drive storage!
            val cached = FavoriteVideoStore.getCachedThumbnail(thumbUrl)
            if (cached != null) {
                img.setImageBitmap(cached)
                fallbackLabel.visibility = View.GONE
            } else {
                FavoriteVideoStore.loadThumbnailAsync(context, thumbUrl) { bmp ->
                    if (bmp != null) {
                        img.setImageBitmap(bmp)
                        fallbackLabel.visibility = View.GONE
                    }
                }
            }
        }

        // Subtle dark vignette at bottom for crisp badge readability
        val scrim = View(context).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(Color.TRANSPARENT, Color.parseColor("#99080B10"))
            )
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, heightPx / 2, Gravity.BOTTOM)
        }
        box.addView(scrim)

        // Top-left badges: PINNED + Category
        val topLeft = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.START).apply {
                leftMargin = 8; topMargin = 8
            }
        }
        if (v.pinned) {
            topLeft.addView(TextView(context).apply {
                text = "PINNED"
                textSize = 9.5f
                typeface = Typeface.create("sans-serif-black", Typeface.BOLD)
                setTextColor(Color.parseColor("#FEF08A"))
                setPadding(8, 3, 8, 3)
                background = UiKit.pillDrawable("#D9422006", "#FACC15")
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    rightMargin = 5
                }
            })
        }
        val (catBg, catFg) = categoryColor(v.category)
        topLeft.addView(TextView(context).apply {
            text = v.category.uppercase()
            textSize = 9.5f
            typeface = Typeface.create("sans-serif-black", Typeface.BOLD)
            setTextColor(Color.parseColor(catFg))
            setPadding(8, 3, 8, 3)
            background = UiKit.pillDrawable(catBg, catFg)
        })
        box.addView(topLeft)

        // Top-right badge: Resume timestamp or Duration
        val effDur = v.effectiveDurationSec
        val timeBadgeText = when {
            v.resumeSec >= 15 -> "RESUME ${FavoriteVideoStore.formatDuration(v.resumeSec)}"
            effDur >= 30 -> FavoriteVideoStore.formatDuration(effDur)
            else -> ""
        }
        if (timeBadgeText.isNotBlank()) {
            val isResume = v.resumeSec >= 15
            box.addView(TextView(context).apply {
                text = timeBadgeText
                textSize = 10f
                typeface = Typeface.create("sans-serif-black", Typeface.BOLD)
                setTextColor(if (isResume) Color.parseColor("#FEF08A") else Color.WHITE)
                setPadding(8, 3, 8, 3)
                background = UiKit.pillDrawable(if (isResume) "#E67C2D12" else "#CC0F172A", if (isResume) "#FB923C" else "#475569")
                layoutParams = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.END).apply {
                    rightMargin = 8; topMargin = 8
                }
            })
        }

        // Red YouTube watch-progress bar along bottom edge when partially watched
        if (v.resumeSec >= 15 && v.durationSec > 0) {
            val frac = (v.resumeSec.toFloat() / v.durationSec.toFloat()).coerceIn(0.05f, 0.98f)
            val barTrack = FrameLayout(context).apply {
                setBackgroundColor(Color.parseColor("#66FFFFFF"))
                layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, 5, Gravity.BOTTOM)
            }
            val barFill = View(context).apply {
                setBackgroundColor(Color.parseColor("#EF4444"))
                layoutParams = LayoutParams(0, LayoutParams.MATCH_PARENT)
            }
            barTrack.addView(barFill)
            barTrack.post {
                val fillW = (barTrack.width * frac).roundToInt().coerceAtLeast(10)
                barFill.layoutParams = LayoutParams(fillW, LayoutParams.MATCH_PARENT)
            }
            box.addView(barTrack)
        }

        return box
    }

    fun refreshHubFavoritesShelf() {
        val list = FavoriteVideoStore.loadAll(context)
        val count = list.size
        hubFavBtn.text = if (count > 0) "Favorites ($count)" else "Favorites"
        topFavBtn.text = if (count > 0) "Favorites ($count)" else "Favorites"
        ytCategoryButtons["Favorites"]?.text = if (count > 0) "Favorites ($count)" else "Favorites"

        hubQuickFavRow.removeAllViews()
        if (list.isEmpty()) {
            hubQuickFavSection.visibility = View.GONE
            return
        }
        hubQuickFavSection.visibility = View.VISIBLE

        val activeName = RideSessionManager.activeRider.value.name
        // Prioritize pinned + active rider's favorites first in the quick-launch shelf!
        val ordered = list.sortedWith(
            compareByDescending<SavedVideo> { it.pinned }
                .thenByDescending { it.savedBy.equals(activeName, ignoreCase = true) }
                .thenByDescending { it.addedAt }
        )

        for (v in ordered.take(8)) {
            val card = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                background = UiKit.cardDrawable(UiKit.BG_CARD, if (v.pinned) "#854D0E" else "#263244", 14f)
                setPadding(10, 10, 10, 10)
                layoutParams = LinearLayout.LayoutParams(276, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    rightMargin = 12
                }
                setOnClickListener { launchSavedVideo(v) }
            }
            card.addView(buildThumbnailBox(v, 134, compact = true))
            card.addView(TextView(context).apply {
                text = v.title
                textSize = 13.5f
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                setTextColor(Color.WHITE)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setPadding(2, 8, 2, 2)
            })
            val sub = buildString {
                if (v.channel.isNotBlank()) append(v.channel).append(" • ")
                append(v.savedBy)
            }
            card.addView(TextView(context).apply {
                text = sub
                textSize = 11.5f
                setTextColor(Color.parseColor(UiKit.TEXT_MUTED))
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setPadding(2, 0, 2, 0)
            })
            hubQuickFavRow.addView(card)
        }
    }

    private fun showFavoritesDrawer() {
        favoritesOverlay.visibility = View.VISIBLE
        favoritesGrid.removeAllViews()
        updateYouTubeChromeVisibility()

        val allVideos = FavoriteVideoStore.loadAll(context, favSort)
        val activeRider = RideSessionManager.activeRider.value.name

        // Header Row: Title + Companion Phone URL Tip + "+ Add URL" button
        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = 14 }
        }
        val titleStack = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        titleStack.addView(UiKit.makeLabel(context, "FAMILY FAVORITE VIDEOS (${allVideos.size})", 19f, "#FACC15", bold = true))
        titleStack.addView(
            UiKit.makeLabel(
                context,
                "Tap any video to play or resume, or scan Phone QR to send YouTube links from your phone.",
                12.5f,
                UiKit.TEXT_MUTED
            ).apply { setPadding(0, 2, 0, 0) }
        )
        header.addView(titleStack)
        header.addView(UiKit.makeButton(context, "Phone QR", "#1E293B", "#475569", "#7DD3FC", 13f, 14, 9) {
            CompanionQrDialog.show(context, "SEND YOUTUBE VIDEOS FROM PHONE", "Scan with your phone camera (on home Wi-Fi) to paste YouTube links straight into Favorites.")
        }.apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { rightMargin = 8 }
        })
        header.addView(UiKit.makeButton(context, "+ Add Video URL", "#0EA5E9", "#38BDF8", "#FFFFFF", 13f, 16, 9) {
            showAddUrlDialog()
        })
        favoritesGrid.addView(header)

        // Filter Chips Row (Rider filters + Category filters)
        val filterScroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = 16 }
        }
        val filterRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val riderOptions = mutableListOf("ALL" to "All Family", "MINE" to "My Favorites ($activeRider)")
        val distinctRiders = allVideos.map { it.savedBy }.distinct().filter { !it.equals(activeRider, ignoreCase = true) }
        for (r in distinctRiders) riderOptions.add(r to r)

        for ((key, label) in riderOptions) {
            val active = favFilterRider == key
            filterRow.addView(UiKit.makeButton(
                context,
                label,
                if (active) "#854D0E" else UiKit.BG_CARD,
                if (active) "#FACC15" else UiKit.BORDER_SUBTLE,
                if (active) "#FEF08A" else "#CBD5E1",
                12f,
                14,
                7
            ) {
                favFilterRider = key
                showFavoritesDrawer()
            }.apply {
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    rightMargin = 8
                }
            })
        }

        // Divider dot
        filterRow.addView(TextView(context).apply {
            text = "•"
            textSize = 16f
            setTextColor(Color.parseColor("#475569"))
            setPadding(6, 0, 12, 0)
        })

        val presentCats = allVideos.map { it.category }.toSet()
        val catPills = listOf("ALL") + FavoriteVideoStore.CATEGORIES.filter { it in presentCats || favFilterCategory == it }
        for (cat in catPills) {
            val active = favFilterCategory == cat
            val label = if (cat == "ALL") "All Tags" else cat
            val (cBg, cFg) = if (cat == "ALL") "#0C2538" to "#38BDF8" else categoryColor(cat)
            filterRow.addView(UiKit.makeButton(
                context,
                label,
                if (active) cBg else UiKit.BG_CARD,
                if (active) cFg else UiKit.BORDER_SUBTLE,
                if (active) "#FFFFFF" else "#CBD5E1",
                12f,
                13,
                7
            ) {
                favFilterCategory = cat
                showFavoritesDrawer()
            }.apply {
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    rightMargin = 8
                }
            })
        }

        filterScroll.addView(filterRow)
        favoritesGrid.addView(filterScroll)

        // Sort Row: Recency (Newest / Recently Watched) & Length (Shortest / Longest)
        val sortRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = 16 }
        }
        sortRow.addView(UiKit.makeLabel(context, "SORT BY:", 11.5f, UiKit.TEXT_DIM, bold = true).apply {
            letterSpacing = 0.08f
            setPadding(2, 0, 10, 0)
        })
        for (opt in FavoriteSort.values()) {
            val active = favSort == opt
            sortRow.addView(UiKit.makeButton(
                context,
                opt.label,
                if (active) "#0B291E" else UiKit.BG_CARD,
                if (active) "#10B981" else UiKit.BORDER_SUBTLE,
                if (active) "#6EE7B7" else "#CBD5E1",
                12f,
                14,
                6
            ) {
                favSort = opt
                showFavoritesDrawer()
            }.apply {
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    rightMargin = 8
                }
            })
        }
        sortRow.addView(View(context).apply { layoutParams = LinearLayout.LayoutParams(0, 1, 1f) })
        val useSt = useSmartTubeForFavorites
        sortRow.addView(UiKit.makeButton(
            context,
            if (useSt) "Player: SmartTube (Fast)" else "Player: Built-In",
            if (useSt) "#7F1D1D" else UiKit.BG_CARD,
            if (useSt) "#EF4444" else UiKit.BORDER_SUBTLE,
            if (useSt) "#FECACA" else "#CBD5E1",
            12f,
            14,
            6
        ) {
            useSmartTubeForFavorites = !useSmartTubeForFavorites
            showFavoritesDrawer()
        })
        favoritesGrid.addView(sortRow)

        // Apply active filters
        val filtered = allVideos.filter { v ->
            val riderOk = when (favFilterRider) {
                "ALL" -> true
                "MINE" -> v.savedBy.equals(activeRider, ignoreCase = true)
                else -> v.savedBy.equals(favFilterRider, ignoreCase = true)
            }
            val catOk = favFilterCategory == "ALL" || v.category.equals(favFilterCategory, ignoreCase = true)
            riderOk && catOk
        }

        if (filtered.isEmpty()) {
            val emptyMsg = if (allVideos.isEmpty()) {
                "No saved videos yet!\n\n• Play any YouTube video and tap Save in the top bar (or bottom Cinema bar)\n• Tap '+ Add Video URL' above\n• Or tap 'Phone QR' above to send links from your phone"
            } else {
                "No favorites match this filter. Tap 'All Family' or 'All Tags' above to see all ${allVideos.size} saved videos."
            }
            favoritesGrid.addView(
                UiKit.makeLabel(context, emptyMsg, 14.5f, UiKit.TEXT_MUTED).apply {
                    setPadding(8, 22, 8, 22)
                }
            )
            return
        }

        // 3-Column Visual Card Grid (pad incomplete last row so 1 or 2 cards keep exact 1/3 width!)
        val cols = 3
        val rowsCount = (filtered.size + cols - 1) / cols
        for (r in 0 until rowsCount) {
            val rowLayout = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = 16 }
            }
            for (c in 0 until cols) {
                val idx = r * cols + c
                if (idx >= filtered.size) {
                    rowLayout.addView(View(context).apply {
                        layoutParams = LinearLayout.LayoutParams(0, 1, 1f).apply { leftMargin = 7; rightMargin = 7 }
                    })
                    continue
                }
                val v = filtered[idx]
                rowLayout.addView(buildFavoriteGalleryCard(v))
            }
            favoritesGrid.addView(rowLayout)
        }
    }

    private fun buildFavoriteGalleryCard(v: SavedVideo): LinearLayout {
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = UiKit.cardDrawable(UiKit.BG_CARD, if (v.pinned) "#CA8A04" else "#263244", 16f, if (v.pinned) 2 else 1)
            setPadding(12, 12, 12, 12)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                leftMargin = 7; rightMargin = 7
            }
            setOnClickListener { launchSavedVideo(v) }
        }

        card.addView(buildThumbnailBox(v, 195, compact = false))

        card.addView(TextView(context).apply {
            text = v.title
            textSize = 15f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(Color.WHITE)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            setPadding(4, 10, 4, 4)
        })

        val metaText = buildString {
            if (v.channel.isNotBlank()) append(v.channel).append("  •  ")
            append("Saved by ").append(v.savedBy)
        }
        card.addView(TextView(context).apply {
            text = metaText
            textSize = 12f
            setTextColor(Color.parseColor(UiKit.TEXT_MUTED))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(4, 0, 4, 12)
        })

        val btnRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val playLabel = if (v.resumeSec >= 15) "Resume" else "Play"
        btnRow.addView(UiKit.makeButton(context, playLabel, "#EF4444", "#F87171", "#FFFFFF", 12f, 13, 6) {
            launchSavedVideo(v, restartFromZero = false)
        })
        if (v.category != "Warmup") {
            btnRow.addView(UiKit.makeButton(context, "+5m Warmup", "#132A2E", "#2DD4BF", "#5EEAD4", 11.5f, 10, 6) {
                startWarmupIntoVideo(v)
            }.apply {
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { leftMargin = 6 }
            })
        }
        if (v.resumeSec >= 15) {
            btnRow.addView(UiKit.makeButton(context, "0:00", "#1E293B", "#475569", "#CBD5E1", 11.5f, 9, 6) {
                launchSavedVideo(v, restartFromZero = true)
            }.apply {
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { leftMargin = 6 }
            })
        }
        btnRow.addView(View(context).apply { layoutParams = LinearLayout.LayoutParams(0, 1, 1f) })
        btnRow.addView(UiKit.makeButton(
            context,
            if (v.pinned) "Unpin" else "Pin",
            if (v.pinned) "#422006" else "#1E293B",
            if (v.pinned) "#FACC15" else "#475569",
            if (v.pinned) "#FEF08A" else "#CBD5E1",
            11.5f,
            10,
            6
        ) {
            FavoriteVideoStore.togglePin(context, v.url)
            refreshHubFavoritesShelf()
            showFavoritesDrawer()
        })
        btnRow.addView(UiKit.makeButton(context, "Edit", "#1E293B", "#475569", "#7DD3FC", 11.5f, 10, 6) {
            showEditFavoriteDialog(v)
        }.apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { leftMargin = 6 }
        })
        btnRow.addView(UiKit.makeButton(context, "Remove", "#2A1215", "#7F1D1D", "#FCA5A5", 11.5f, 10, 6) {
            AlertDialog.Builder(context)
                .setTitle("Remove Favorite?")
                .setMessage("Remove \"${v.title}\" from Family Favorites?")
                .setPositiveButton("Remove") { _, _ ->
                    FavoriteVideoStore.remove(context, v.url)
                    refreshHubFavoritesShelf()
                    showFavoritesDrawer()
                    updateYouTubeChromeVisibility()
                }
                .setNegativeButton("Cancel", null)
                .show()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { leftMargin = 6 }
        })
        card.addView(btnRow)
        return card
    }

    private fun showAddUrlDialog() {
        val box = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(36, 24, 36, 12)
        }
        val urlInput = EditText(context).apply {
            hint = "https://www.youtube.com/watch?v=..."
            isSingleLine = true
            textSize = 15f
        }
        box.addView(TextView(context).apply {
            text = "Paste a YouTube, Plex, Twitch, or Vimeo URL (title & thumbnail load automatically):"
            textSize = 13.5f
            setPadding(0, 0, 0, 10)
        })
        box.addView(urlInput)

        AlertDialog.Builder(context)
            .setTitle("Add Favorite Video")
            .setView(box)
            .setPositiveButton("Save Favorite") { _, _ ->
                val raw = urlInput.text.toString().trim()
                if (raw.isNotBlank()) {
                    val rider = RideSessionManager.activeRider.value.name
                    Toast.makeText(context, "Fetching video details...", Toast.LENGTH_SHORT).show()
                    FavoriteVideoStore.addFromUrlAsync(context, raw, rider) { saved ->
                        Toast.makeText(context, "Saved \"${saved.title}\"!", Toast.LENGTH_SHORT).show()
                        refreshHubFavoritesShelf()
                        if (favoritesOverlay.visibility == View.VISIBLE) showFavoritesDrawer()
                    }
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showEditFavoriteDialog(v: SavedVideo) {
        val box = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(36, 24, 36, 12)
        }
        val titleInput = EditText(context).apply {
            setText(v.title)
            isSingleLine = true
            textSize = 15f
        }
        box.addView(TextView(context).apply {
            text = "Video Title"
            textSize = 12.5f
            setPadding(0, 0, 0, 4)
        })
        box.addView(titleInput)

        var selectedCat = v.category
        box.addView(TextView(context).apply {
            text = "Category Tag"
            textSize = 12.5f
            setPadding(0, 14, 0, 8)
        })
        val catBtns = mutableListOf<Pair<String, Button>>()
        val catWrap = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        val catScroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            addView(catWrap)
        }
        fun restyleCatButtons() {
            for ((cat, b) in catBtns) {
                val active = cat == selectedCat
                val (bg, fg) = categoryColor(cat)
                b.background = UiKit.pillDrawable(if (active) bg else "#1E293B", if (active) fg else "#475569")
                b.setTextColor(Color.parseColor(if (active) "#FFFFFF" else "#CBD5E1"))
            }
        }
        for (cat in FavoriteVideoStore.CATEGORIES) {
            val b = UiKit.makeButton(context, cat, "#1E293B", "#475569", "#CBD5E1", 12f, 12, 6) {
                selectedCat = cat
                restyleCatButtons()
            }.apply {
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    rightMargin = 6
                }
            }
            catBtns.add(cat to b)
            catWrap.addView(b)
        }
        restyleCatButtons()
        box.addView(catScroll)

        val users = RideSessionManager.db.getAllUsers().map { it.name }.ifEmpty { listOf(v.savedBy) }
        var selectedRider = v.savedBy
        box.addView(TextView(context).apply {
            text = "Saved By"
            textSize = 12.5f
            setPadding(0, 14, 0, 8)
        })
        val riderBtns = mutableListOf<Pair<String, Button>>()
        val riderRow = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        fun restyleRiderButtons() {
            for ((r, b) in riderBtns) {
                val active = r.equals(selectedRider, ignoreCase = true)
                b.background = UiKit.pillDrawable(if (active) "#854D0E" else "#1E293B", if (active) "#FACC15" else "#475569")
                b.setTextColor(Color.parseColor(if (active) "#FEF08A" else "#CBD5E1"))
            }
        }
        for (r in users) {
            val b = UiKit.makeButton(context, r, "#1E293B", "#475569", "#CBD5E1", 12f, 12, 6) {
                selectedRider = r
                restyleRiderButtons()
            }.apply {
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    rightMargin = 6
                }
            }
            riderBtns.add(r to b)
            riderRow.addView(b)
        }
        restyleRiderButtons()
        box.addView(riderRow)

        AlertDialog.Builder(context)
            .setTitle("Edit Favorite Video")
            .setView(box)
            .setPositiveButton("Save Changes") { _, _ ->
                FavoriteVideoStore.editDetails(
                    context = context,
                    rawUrl = v.url,
                    newTitle = titleInput.text.toString(),
                    newCategory = selectedCat,
                    newSavedBy = selectedRider
                )
                refreshHubFavoritesShelf()
                showFavoritesDrawer()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showSourcesHub() {
        cancelWarmup(returnToFavorites = false)
        setTheaterMode(false)
        favoritesOverlay.visibility = View.GONE
        loadingBarTrack.visibility = View.GONE
        loadingPill.visibility = View.GONE
        isWatchingVideo = false
        webView?.onPause()
        playerView.visibility = View.GONE
        sourceHubView.visibility = View.VISIBLE
        refreshHubFavoritesShelf()
    }

    private fun setTheaterMode(enabled: Boolean) {
        theaterMode = enabled
        topStrip.visibility = if (enabled) View.GONE else View.VISIBLE
        exitTheaterBtn.visibility = if (enabled) View.VISIBLE else View.GONE
        updateYouTubeChromeVisibility()
    }

    private fun submitSearchOrUrl() {
        val q = searchInput.text.toString().trim()
        if (q.isEmpty()) return
        favoritesOverlay.visibility = View.GONE
        if (q.startsWith("http://") || q.startsWith("https://") || q.contains(".com") || q.contains(".tv") || q.contains("youtu.be")) {
            loadUrl(q)
        } else {
            val encoded = URLEncoder.encode(q, "UTF-8")
            highlightYtCategory("")
            loadUrl("https://www.youtube.com/results?search_query=$encoded")
        }
    }

    fun ensureLoaded() {
        WebViewBooster.prewarmDnsAsync()
        // Pre-warm the Chromium renderer silently right after opening Videos tab so tapping any source is instant!
        if (webView == null) {
            postDelayed({
                if (webView == null) {
                    val wv = ensureWebView()
                    if (playerView.visibility != View.VISIBLE) wv.onPause()
                }
            }, 250L)
        }
        refreshHubFavoritesShelf()
        if (favoritesOverlay.visibility == View.VISIBLE) {
            showFavoritesDrawer()
        }
        FavoriteVideoStore.prewarmAllThumbnailsAsync(context) {
            refreshHubFavoritesShelf()
            if (favoritesOverlay.visibility == View.VISIBLE) {
                showFavoritesDrawer()
            }
        }
        FavoriteVideoStore.enrichMissingMetadataAsync(context) {
            refreshHubFavoritesShelf()
            if (favoritesOverlay.visibility == View.VISIBLE) {
                showFavoritesDrawer()
            }
        }
    }

    fun loadUrl(rawUrl: String) {
        if (rawUrl.isBlank()) return
        val formatted = if (rawUrl.startsWith("http://") || rawUrl.startsWith("https://")) rawUrl else "https://$rawUrl"
        favoritesOverlay.visibility = View.GONE
        sourceHubView.visibility = View.GONE
        playerView.visibility = View.VISIBLE
        currentVideoUrl = formatted
        isYouTubeMode = formatted.contains("youtube.com") || formatted.contains("youtu.be")
        isWatchingVideo = formatted.contains("/watch") || formatted.contains("youtu.be/") || formatted.contains("/shorts/") || formatted.contains("/live/")
        updateYouTubeChromeVisibility()
        val host = runCatching { android.net.Uri.parse(formatted).host?.removePrefix("www.") }.getOrNull()
        setLoadingProgress(15, host ?: "page")
        val wv = ensureWebView()
        wv.onResume()
        wv.loadUrl(formatted)
    }

    fun updateTelemetry(snap: TelemetrySnapshot, sess: RideSessionState) {
        if (playerView.visibility != View.VISIBLE) return
        val now = System.currentTimeMillis()
        // Throttle HUD text updates to 4 Hz & skip unchanged values so we NEVER trigger 30 Hz layout passes over the WebView!
        if (now - lastHudUpdateMs >= 250L) {
            lastHudUpdateMs = now
            val w = snap.watts.roundToInt()
            val kj = sess.totalKj.roundToInt()
            val textKey = "${snap.cadenceRpm}|${snap.resistance}|$w|${sess.elapsedSec}|$kj|${sess.accountabilityAlert}"
            if (textKey != lastHudTextKey) {
                lastHudTextKey = textKey
                val zone = RideSessionManager.currentZone(snap.watts)
                hudCadence.text = "${snap.cadenceRpm} RPM"
                hudResistance.text = "RES ${snap.resistance}"
                hudWatts.text = "$w W"
                val zKey = "${zone.shortName}|${zone.colorHex}"
                if (zKey != lastHudZoneKey) {
                    lastHudZoneKey = zKey
                    hudZone.text = zone.shortName
                    hudZone.background = UiKit.pillDrawable(zone.colorHex)
                }
                hudTimeKj.text = "${UiKit.formatDuration(sess.elapsedSec)}  •  $kj kJ"
                dimOverlay.visibility = if (sess.accountabilityAlert) View.VISIBLE else View.GONE
            }
            if (warmupActive) {
                updateWarmupLiveFeedback(snap)
            }
        }

        if (speedSyncEnabled && now - lastSpeedInjectMs >= 1000L) {
            lastSpeedInjectMs = now
            val rate = if (snap.cadenceRpm < 10) 0.25f else (0.55f + (snap.speedMph / 22f) * 1.15f).coerceIn(0.5f, 1.75f)
            setVideoPlaybackRate(rate)
        }
    }

    private fun setVideoPlaybackRate(rate: Float) {
        val js = "document.querySelectorAll('video').forEach(v => { try { v.playbackRate = ${String.format("%.2f", rate)}; } catch(e){} });"
        webView?.evaluateJavascript(js, null)
    }

    private fun makeHudLabel(text: String, colorHex: String, sizeSp: Float): TextView {
        return TextView(context).apply {
            this.text = text
            textSize = sizeSp
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            fontFeatureSettings = "tnum"
            setTextColor(Color.parseColor(colorHex))
            setPadding(10, 0, 10, 0)
        }
    }
}
