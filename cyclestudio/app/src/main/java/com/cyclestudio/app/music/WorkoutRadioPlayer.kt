package com.cyclestudio.app.music

import android.media.AudioAttributes
import android.media.MediaPlayer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class RadioStation(
    val id: String,
    val name: String,
    val vibe: String,
    val accentHex: String,
    val streamUrl: String
)

data class RadioState(
    val currentStation: RadioStation? = null,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val statusText: String = "Select a cycling station or connect Spotify / YouTube Music"
)

/**
 * Built-in zero-login workout radio player using native Android MediaPlayer.
 * Keeps playing smoothly in the background across Just Ride, Workouts, Routes, and Arcade!
 */
object WorkoutRadioPlayer {

    val stations = listOf(
        RadioStation("poptron", "PopTron Electropop", "Upbeat synth & electropop • Great for cadence", "#38BDF8", "https://ice1.somafm.com/poptron-128-mp3"),
        RadioStation("beatblender", "Beat Blender House", "Deep house & downtempo grooves • Endurance", "#A78BFA", "https://ice1.somafm.com/beatblender-128-mp3"),
        RadioStation("indiepop", "Indie Pop Rocks", "High-energy indie & alternative • Tempo rides", "#10B981", "https://ice1.somafm.com/indiepop-128-mp3"),
        RadioStation("defcon", "DEF CON Electronic", "Fast pulsing electronic • HIIT & Tabata", "#F43F5E", "https://ice1.somafm.com/defcon-128-mp3"),
        RadioStation("metal", "Heavy Climb Rock", "High-intensity metal & rock • Steep climbs", "#FB923C", "https://ice1.somafm.com/metal-128-mp3"),
        RadioStation("groovesalad", "Groove Salad Chill", "Smooth ambient beats • Zone 2 & Cooldown", "#2DD4BF", "https://ice1.somafm.com/groovesalad-128-mp3")
    )

    private val _state = MutableStateFlow(RadioState())
    val state: StateFlow<RadioState> = _state.asStateFlow()

    private var player: MediaPlayer? = null
    @Volatile
    private var musicVolume: Float = 1.0f

    fun getVolume(): Float = musicVolume

    fun setVolume(vol: Float) {
        musicVolume = vol.coerceIn(0f, 1f)
        runCatching { player?.setVolume(musicVolume, musicVolume) }
    }

    fun playStation(station: RadioStation) {
        stop()
        _state.value = RadioState(station, isPlaying = false, isBuffering = true, statusText = "Connecting to ${station.name}...")
        val mp = MediaPlayer().apply {
            setAudioAttributes(
                AudioAttributes.Builder()
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .build()
            )
            setOnPreparedListener {
                runCatching { it.setVolume(musicVolume, musicVolume) }
                it.start()
                _state.value = RadioState(station, isPlaying = true, isBuffering = false, statusText = "Playing: ${station.name}")
            }
            setOnErrorListener { _, _, _ ->
                _state.value = RadioState(station, isPlaying = false, isBuffering = false, statusText = "Stream unavailable — try another station")
                true
            }
        }
        player = mp
        runCatching {
            mp.setDataSource(station.streamUrl)
            mp.prepareAsync()
        }.onFailure {
            _state.value = RadioState(station, isPlaying = false, isBuffering = false, statusText = "Error: ${it.message}")
        }
    }

    fun togglePlayPause() {
        val cur = _state.value
        val mp = player
        if (mp != null && cur.currentStation != null) {
            if (cur.isPlaying) {
                runCatching { mp.pause() }
                _state.value = cur.copy(isPlaying = false, statusText = "Paused: ${cur.currentStation.name}")
            } else {
                runCatching { mp.start() }
                _state.value = cur.copy(isPlaying = true, statusText = "Playing: ${cur.currentStation.name}")
            }
        } else {
            playStation(stations.first())
        }
    }

    fun prevStation() {
        val cur = _state.value.currentStation
        val idx = if (cur == null) stations.lastIndex else (stations.indexOfFirst { it.id == cur.id } - 1 + stations.size) % stations.size
        playStation(stations[idx])
    }

    fun nextStation() {
        val cur = _state.value.currentStation
        val idx = if (cur == null) 0 else (stations.indexOfFirst { it.id == cur.id } + 1) % stations.size
        playStation(stations[idx])
    }

    fun stop() {
        runCatching {
            player?.stop()
            player?.release()
        }
        player = null
        _state.value = RadioState(null, isPlaying = false, isBuffering = false, statusText = "Music stopped")
    }
}
