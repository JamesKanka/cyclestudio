package com.cyclestudio.app.ui

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.media.AudioManager
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import com.cyclestudio.app.music.RadioState
import com.cyclestudio.app.music.WorkoutRadioPlayer

/**
 * Integrated Music Hub:
 *  - Mode 1: Instant Zero-Login Cycling Radio (6 ad-free streams, plays across all tabs!)
 *  - Mode 2: Streaming Web Player (YouTube Music, Spotify Web, Apple Music, SoundCloud)
 *  - Built-in Volume slider + 1-tap Bluetooth Headphones / Speaker pairing
 */
@SuppressLint("SetJavaScriptEnabled")
class MusicPane(context: Context) : LinearLayout(context) {

    private val radioModeBtn: Button
    private val streamingModeBtn: Button
    private val radioContainer: LinearLayout
    private val streamingContainer: LinearLayout
    private val radioStatusTv: TextView
    private val playPauseBtn: Button
    private val webHost: FrameLayout
    private val loadingBarTrack: FrameLayout
    private val loadingBarFill: View
    private var webView: WebView? = null
    private var loadedStreamUrl: String? = null

    private val streamingServices = listOf(
        Triple("YouTube Music", "https://music.youtube.com", "#EF4444"),
        Triple("Spotify Web", "https://open.spotify.com", "#22C55E"),
        Triple("Apple Music", "https://music.apple.com", "#F43F5E"),
        Triple("SoundCloud", "https://soundcloud.com", "#FB923C")
    )

    init {
        orientation = LinearLayout.VERTICAL
        layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)

        // Header strip: Mode switch + Volume + Bluetooth Audio
        val topBar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = 14 }
        }

        radioModeBtn = UiKit.makeButton(context, "Workout Radio (Free)", "#0EA5E9", "#38BDF8", padH = 20, padV = 10) {}
        streamingModeBtn = UiKit.makeButton(context, "Spotify / YouTube / Apple Music", UiKit.BG_CARD, UiKit.BORDER_SUBTLE, "#CBD5E1", 13.5f, 20, 10) {}.apply {
            layoutParams = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { leftMargin = 10 }
        }

        // Volume slider tied directly to Android STREAM_MUSIC
        val audioMgr = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val maxVol = audioMgr.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val curVol = audioMgr.getStreamVolume(AudioManager.STREAM_MUSIC)

        val volIcon = UiKit.makeIconView(context, AppIcon.VOLUME, 24, "#94A3B8").apply {
            layoutParams = LayoutParams(24, 24).apply { leftMargin = 22; rightMargin = 8 }
        }
        val volSeek = SeekBar(context).apply {
            max = maxVol
            progress = curVol
            layoutParams = LayoutParams(190, LayoutParams.WRAP_CONTENT).apply { rightMargin = 14 }
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                    if (fromUser) audioMgr.setStreamVolume(AudioManager.STREAM_MUSIC, progress, 0)
                }
                override fun onStartTrackingTouch(sb: SeekBar?) = Unit
                override fun onStopTrackingTouch(sb: SeekBar?) = Unit
            })
        }

        val btAudioBtn = UiKit.makeButton(context, "Bluetooth Audio", UiKit.BG_CARD, "#334155", "#7DD3FC", 13f, 16, 10) {
            runCatching { context.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) }
        }

        topBar.addView(radioModeBtn)
        topBar.addView(streamingModeBtn)
        topBar.addView(View(context).apply { layoutParams = LayoutParams(0, 1, 1f) })
        topBar.addView(volIcon)
        topBar.addView(volSeek)
        topBar.addView(btAudioBtn)
        addView(topBar)

        val contentStack = FrameLayout(context).apply {
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f)
        }

        // === MODE 1: ZERO-LOGIN WORKOUT RADIO ===
        radioContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }

        // Now Playing banner
        val nowPlayingBar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = UiKit.cardDrawable(UiKit.BG_CARD, "#243044", 18f)
            setPadding(24, 18, 24, 18)
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = 16 }
        }
        val musicIcon = UiKit.makeIconView(context, AppIcon.MUSIC, 30, "#38BDF8").apply {
            layoutParams = LayoutParams(30, 30).apply { rightMargin = 16 }
        }
        radioStatusTv = UiKit.makeLabel(context, "Pick a station below — plays in the background while you ride!", 17f, "#FFFFFF", bold = true).apply {
            layoutParams = LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
        }
        playPauseBtn = UiKit.makeButton(context, "Play", "#059669", "#10B981", padH = 24, padV = 10) {
            WorkoutRadioPlayer.togglePlayPause()
        }
        val nextBtn = UiKit.makeButton(context, "Next Station", "#1E293B", "#334155", padH = 18, padV = 10) {
            WorkoutRadioPlayer.nextStation()
        }.apply {
            layoutParams = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { leftMargin = 10 }
        }
        val stopBtn = UiKit.makeButton(context, "Stop", "#1E293B", "#334155", "#94A3B8", 13.5f, 16, 10) {
            WorkoutRadioPlayer.stop()
        }.apply {
            layoutParams = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { leftMargin = 10 }
        }

        nowPlayingBar.addView(musicIcon)
        nowPlayingBar.addView(radioStatusTv)
        nowPlayingBar.addView(playPauseBtn)
        nowPlayingBar.addView(nextBtn)
        nowPlayingBar.addView(stopBtn)
        radioContainer.addView(nowPlayingBar)

        // 2x3 Station Cards Grid
        val stations = WorkoutRadioPlayer.stations
        var gridRow: LinearLayout? = null
        stations.forEachIndexed { idx, st ->
            if (idx % 3 == 0) {
                gridRow = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f).apply { bottomMargin = 14 }
                }
                radioContainer.addView(gridRow)
            }
            val card = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(26, 22, 26, 22)
                background = UiKit.cardDrawable(UiKit.BG_CARD, st.accentHex, 20f)
                layoutParams = LayoutParams(0, LayoutParams.MATCH_PARENT, 1f).apply { leftMargin = 7; rightMargin = 7 }
                setOnClickListener { WorkoutRadioPlayer.playStation(st) }
            }
            card.addView(UiKit.makeLabel(context, "AD-FREE RADIO", 11.5f, st.accentHex, bold = true))
            card.addView(TextView(context).apply {
                text = st.name
                textSize = 22f
                typeface = Typeface.create("sans-serif-black", Typeface.BOLD)
                setTextColor(Color.WHITE)
                layoutParams = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { topMargin = 6; bottomMargin = 6 }
            })
            card.addView(UiKit.makeLabel(context, st.vibe, 14f, UiKit.TEXT_MUTED))
            gridRow?.addView(card)
        }

        // === MODE 2: STREAMING SERVICES (SPOTIFY / YT MUSIC / APPLE MUSIC / SOUNDCLOUD) ===
        streamingContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }

        val serviceBar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = 10 }
        }
        for ((name, url, accent) in streamingServices) {
            serviceBar.addView(UiKit.makeButton(context, name, UiKit.BG_CARD, accent, "#FFFFFF", 13.5f, 18, 9) {
                WorkoutRadioPlayer.stop()
                loadStreamingUrl(url)
            }.apply {
                layoutParams = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { rightMargin = 10 }
            })
        }
        serviceBar.addView(UiKit.makeLabel(context, "Audio keeps playing when you switch back to Workouts or Just Ride.", 13f, UiKit.TEXT_DIM).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(12, 0, 0, 0)
        })
        streamingContainer.addView(serviceBar)

        webHost = FrameLayout(context).apply {
            background = UiKit.cardDrawable("#080B10", UiKit.BORDER_SUBTLE, 18f)
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f)
        }
        loadingBarTrack = FrameLayout(context).apply {
            setBackgroundColor(Color.parseColor("#1E293B"))
            visibility = View.GONE
            layoutParams = FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, 5, Gravity.TOP)
        }
        loadingBarFill = View(context).apply {
            setBackgroundColor(Color.parseColor("#38BDF8"))
            layoutParams = FrameLayout.LayoutParams(0, FrameLayout.LayoutParams.MATCH_PARENT)
        }
        loadingBarTrack.addView(loadingBarFill)
        webHost.addView(loadingBarTrack)
        streamingContainer.addView(webHost)

        contentStack.addView(radioContainer)
        contentStack.addView(streamingContainer)
        addView(contentStack)

        fun showRadioMode(isRadio: Boolean) {
            radioContainer.visibility = if (isRadio) View.VISIBLE else View.GONE
            streamingContainer.visibility = if (isRadio) View.GONE else View.VISIBLE
            radioModeBtn.background = if (isRadio) UiKit.pillDrawable("#0EA5E9", "#38BDF8") else UiKit.pillDrawable(UiKit.BG_CARD, UiKit.BORDER_SUBTLE)
            streamingModeBtn.background = if (!isRadio) UiKit.pillDrawable("#0EA5E9", "#38BDF8") else UiKit.pillDrawable(UiKit.BG_CARD, UiKit.BORDER_SUBTLE)
            if (isRadio) {
                webView?.onPause()
            } else {
                webView?.onResume()
                if (loadedStreamUrl == null) {
                    loadStreamingUrl(streamingServices.first().second)
                }
            }
        }
        radioModeBtn.setOnClickListener { showRadioMode(true) }
        streamingModeBtn.setOnClickListener { showRadioMode(false) }
    }

    private fun ensureMusicWebView(): WebView {
        webView?.let { return it }
        val wv = WebView(context).apply {
            setBackgroundColor(Color.parseColor("#080B10"))
            layoutParams = FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
            WebViewBooster.configure(this, desktopUserAgent = true)
            webViewClient = object : WebViewClient() {
                override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? {
                    return WebViewBooster.interceptIfTracker(request?.url) ?: super.shouldInterceptRequest(view, request)
                }
                override fun onPageFinished(view: WebView?, url: String?) {
                    super.onPageFinished(view, url)
                    loadingBarTrack.visibility = View.GONE
                    runCatching { CookieManager.getInstance().flush() }
                }
            }
            webChromeClient = object : WebChromeClient() {
                override fun onProgressChanged(view: WebView?, newProgress: Int) {
                    if (newProgress >= 95) {
                        loadingBarTrack.visibility = View.GONE
                    } else {
                        loadingBarTrack.visibility = View.VISIBLE
                        val tw = loadingBarTrack.width
                        if (tw > 0) {
                            loadingBarFill.layoutParams = FrameLayout.LayoutParams((tw * newProgress.coerceIn(10, 95)) / 100, FrameLayout.LayoutParams.MATCH_PARENT)
                        }
                    }
                }
            }
        }
        webView = wv
        webHost.addView(wv, 0)
        return wv
    }

    private fun loadStreamingUrl(url: String) {
        loadedStreamUrl = url
        loadingBarTrack.visibility = View.VISIBLE
        val wv = ensureMusicWebView()
        wv.onResume()
        wv.loadUrl(url)
    }

    fun openStreamingService(url: String) {
        radioContainer.visibility = View.GONE
        streamingContainer.visibility = View.VISIBLE
        radioModeBtn.background = UiKit.pillDrawable(UiKit.BG_CARD, UiKit.BORDER_SUBTLE)
        streamingModeBtn.background = UiKit.pillDrawable("#0EA5E9", "#38BDF8")
        loadStreamingUrl(url)
    }

    fun renderRadioState(st: RadioState) {
        radioStatusTv.text = st.statusText
        playPauseBtn.text = if (st.isPlaying) "Pause" else "Play"
        playPauseBtn.background = if (st.isPlaying) UiKit.pillDrawable("#D97706", "#F59E0B") else UiKit.pillDrawable("#059669", "#10B981")
    }
}
