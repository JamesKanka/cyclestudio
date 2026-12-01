package com.cyclestudio.app.music

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import kotlin.concurrent.thread
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.random.Random

/**
 * Zero-asset warm retro chiptune soundtrack & real-time synthesized SFX engine for Paper Route!
 *
 * Features a 128-step (4-section) sunny Paperboy-meets-OutRun melody with:
 * - 1-pole low-pass filtered pulse lead (warm, zero harshness on Peloton speakers)
 * - Soft harmonic arpeggio shimmer channel
 * - Bouncy triangle bassline + punchy retro drum groove
 * - Instant one-shot arcade SFX including hill wobble warning & streak fanfare
 */
class PaperRouteAudio {

    companion object {
        private const val SAMPLE_RATE = 22050
        private const val BUFFER_SAMPLES = 512

        // 128-step (A-B-C-D) uplifting C-major / F-major / Am / G-major arcade cycling soundtrack (Hz; 0 = rest)
        private val LEAD_NOTES = floatArrayOf(
            // Section A: Sunny Morning Roll
            523.25f, 0f, 659.25f, 783.99f, 880.00f, 0f, 783.99f, 659.25f,
            587.33f, 0f, 698.46f, 880.00f, 783.99f, 0f, 659.25f, 0f,
            523.25f, 659.25f, 783.99f, 1046.50f, 987.77f, 0f, 880.00f, 783.99f,
            698.46f, 659.25f, 587.33f, 0f, 659.25f, 0f, 523.25f, 0f,
            // Section B: Neighborhood Bounce
            698.46f, 0f, 880.00f, 1046.50f, 987.77f, 880.00f, 783.99f, 0f,
            659.25f, 0f, 783.99f, 987.77f, 880.00f, 783.99f, 659.25f, 0f,
            587.33f, 659.25f, 698.46f, 783.99f, 880.00f, 987.77f, 1046.50f, 0f,
            987.77f, 0f, 783.99f, 0f, 1046.50f, 0f, 0f, 0f,
            // Section C: OutRun Highway Cruise (Am -> F -> C -> G)
            880.00f, 0f, 783.99f, 659.25f, 523.25f, 659.25f, 783.99f, 0f,
            698.46f, 0f, 880.00f, 783.99f, 698.46f, 659.25f, 587.33f, 0f,
            523.25f, 0f, 659.25f, 783.99f, 1046.50f, 0f, 880.00f, 783.99f,
            783.99f, 880.00f, 987.77f, 0f, 880.00f, 783.99f, 659.25f, 0f,
            // Section D: Summit Sprint Finale
            1046.50f, 0f, 987.77f, 880.00f, 783.99f, 0f, 659.25f, 783.99f,
            880.00f, 0f, 1046.50f, 880.00f, 783.99f, 0f, 659.25f, 0f,
            698.46f, 783.99f, 880.00f, 0f, 783.99f, 880.00f, 987.77f, 0f,
            1046.50f, 0f, 783.99f, 0f, 523.25f, 0f, 0f, 0f
        )

        private val HARMONY_NOTES = floatArrayOf(
            // Soft warm triad shimmer (1 note per 2 steps, mapped per step)
            261.63f, 329.63f, 392.00f, 329.63f, 261.63f, 329.63f, 392.00f, 329.63f,
            293.66f, 349.23f, 440.00f, 349.23f, 392.00f, 493.88f, 392.00f, 329.63f,
            261.63f, 329.63f, 392.00f, 523.25f, 349.23f, 440.00f, 523.25f, 440.00f,
            293.66f, 349.23f, 392.00f, 493.88f, 261.63f, 329.63f, 392.00f, 0f,
            349.23f, 440.00f, 523.25f, 440.00f, 392.00f, 493.88f, 587.33f, 493.88f,
            329.63f, 392.00f, 493.88f, 392.00f, 220.00f, 261.63f, 329.63f, 261.63f,
            293.66f, 349.23f, 440.00f, 349.23f, 392.00f, 493.88f, 587.33f, 493.88f,
            392.00f, 493.88f, 392.00f, 329.63f, 261.63f, 329.63f, 392.00f, 0f,
            // C + D shimmer
            220.00f, 261.63f, 329.63f, 261.63f, 220.00f, 261.63f, 329.63f, 261.63f,
            349.23f, 440.00f, 523.25f, 440.00f, 349.23f, 440.00f, 523.25f, 440.00f,
            261.63f, 329.63f, 392.00f, 523.25f, 261.63f, 329.63f, 392.00f, 329.63f,
            392.00f, 493.88f, 587.33f, 493.88f, 392.00f, 493.88f, 392.00f, 329.63f,
            261.63f, 329.63f, 392.00f, 523.25f, 349.23f, 440.00f, 523.25f, 440.00f,
            220.00f, 261.63f, 329.63f, 440.00f, 392.00f, 493.88f, 587.33f, 493.88f,
            349.23f, 440.00f, 523.25f, 440.00f, 392.00f, 493.88f, 587.33f, 493.88f,
            523.25f, 392.00f, 329.63f, 261.63f, 261.63f, 329.63f, 392.00f, 0f
        )

        private val BASS_NOTES = floatArrayOf(
            130.81f, 196.00f, 130.81f, 196.00f, 164.81f, 196.00f, 130.81f, 196.00f,
            146.83f, 220.00f, 146.83f, 220.00f, 196.00f, 146.83f, 196.00f, 246.94f,
            130.81f, 196.00f, 164.81f, 196.00f, 174.61f, 220.00f, 174.61f, 220.00f,
            146.83f, 196.00f, 196.00f, 246.94f, 130.81f, 164.81f, 196.00f, 130.81f,
            174.61f, 220.00f, 174.61f, 261.63f, 196.00f, 246.94f, 196.00f, 293.66f,
            164.81f, 196.00f, 164.81f, 246.94f, 220.00f, 164.81f, 220.00f, 261.63f,
            146.83f, 174.61f, 196.00f, 220.00f, 196.00f, 246.94f, 261.63f, 196.00f,
            196.00f, 146.83f, 196.00f, 246.94f, 130.81f, 196.00f, 130.81f, 0f,
            // C + D bassline
            110.00f, 164.81f, 110.00f, 164.81f, 110.00f, 164.81f, 130.81f, 164.81f,
            174.61f, 220.00f, 174.61f, 220.00f, 174.61f, 220.00f, 196.00f, 220.00f,
            130.81f, 196.00f, 130.81f, 196.00f, 164.81f, 196.00f, 130.81f, 196.00f,
            196.00f, 246.94f, 196.00f, 246.94f, 196.00f, 146.83f, 196.00f, 246.94f,
            130.81f, 196.00f, 130.81f, 196.00f, 174.61f, 220.00f, 174.61f, 220.00f,
            110.00f, 164.81f, 110.00f, 164.81f, 196.00f, 246.94f, 196.00f, 293.66f,
            174.61f, 220.00f, 174.61f, 261.63f, 196.00f, 246.94f, 261.63f, 196.00f,
            130.81f, 196.00f, 164.81f, 196.00f, 130.81f, 196.00f, 130.81f, 0f
        )
    }

    enum class Sfx {
        THROW,
        MAILBOX_BULLSEYE,
        PORCH_DELIVERY,
        GLASS_SMASH,
        TRASH_CLANG,
        RESTOCK,
        HILL_CREST,
        DOG_BARK,
        CRASH,
        DAY_COMPLETE,
        EMPTY_BUZZ,
        WOBBLE_WARN
    }

    private data class ActiveVoice(
        val sfx: Sfx,
        var ageSec: Float = 0f,
        val durationSec: Float,
        var phase: Double = 0.0
    )

    @Volatile
    var musicEnabled: Boolean = true

    @Volatile
    var sfxEnabled: Boolean = true

    @Volatile
    var tempoMultiplier: Float = 1.0f // 0.82 hill strain .. 1.0 cruise .. 1.24 dog sprint

    @Volatile
    private var playing = false

    @Volatile
    private var paused = false

    private var audioTrack: AudioTrack? = null
    private var audioThread: Thread? = null
    private val activeVoices = mutableListOf<ActiveVoice>()
    private val voiceLock = Any()

    fun start() {
        if (playing) {
            paused = false
            return
        }
        playing = true
        paused = false

        val minBuf = AudioTrack.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(BUFFER_SAMPLES * 4)

        val track = runCatching {
            AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_GAME)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setSampleRate(SAMPLE_RATE)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setBufferSizeInBytes(minBuf)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
        }.getOrNull()

        if (track == null) {
            playing = false
            return
        }
        audioTrack = track
        runCatching { track.play() }

        audioThread = thread(name = "PaperRouteAudio", isDaemon = true) {
            val pcm = ShortArray(BUFFER_SAMPLES)
            var leadPhase = 0.0
            var harmPhase = 0.0
            var bassPhase = 0.0
            var leadLp = 0f // 1-pole low-pass filter for silky warm retro tone
            var stepCursor = 0.0
            var lastStep = -1
            var drumAge = 1.0f
            var drumType = 0

            while (playing) {
                if (paused) {
                    pcm.fill(0)
                    runCatching { track.write(pcm, 0, pcm.size) }
                    continue
                }

                // Automatically duck soundtrack if user is streaming Workout Radio
                val playMusic = musicEnabled && !WorkoutRadioPlayer.state.value.isPlaying
                val stepsPerSec = 7.4 * tempoMultiplier.coerceIn(0.80f, 1.35f)
                val stepInc = stepsPerSec / SAMPLE_RATE.toDouble()
                val dt = 1f / SAMPLE_RATE.toFloat()

                for (i in 0 until BUFFER_SAMPLES) {
                    var mix = 0f

                    if (playMusic) {
                        stepCursor += stepInc
                        val step = stepCursor.toInt() % LEAD_NOTES.size
                        val stepFrac = (stepCursor - stepCursor.toInt()).toFloat()
                        if (step != lastStep) {
                            lastStep = step
                            drumAge = 0f
                            drumType = when (step % 4) {
                                0 -> 0 // Kick
                                2 -> 2 // Snare
                                else -> 1 // Hi-hat
                            }
                        }

                        // 1) Warm low-pass filtered 28%-duty pulse lead melody
                        val leadFreq = LEAD_NOTES[step]
                        val rawLead = if (leadFreq > 0f && stepFrac < 0.82f) {
                            leadPhase += leadFreq / SAMPLE_RATE.toDouble()
                            if (leadPhase >= 1.0) leadPhase -= 1.0
                            val attack = (stepFrac * 14f).coerceIn(0f, 1f)
                            val decay = (1f - stepFrac * 0.52f).coerceIn(0f, 1f)
                            val sq = if (leadPhase < 0.28) 1f else -1f
                            sq * 0.11f * attack * decay
                        } else 0f
                        leadLp = leadLp * 0.62f + rawLead * 0.38f
                        mix += leadLp

                        // 2) Soft shimmering harmony arpeggio (gentle sine-triangle blend)
                        val harmFreq = HARMONY_NOTES[step]
                        if (harmFreq > 0f) {
                            harmPhase += harmFreq / SAMPLE_RATE.toDouble()
                            if (harmPhase >= 1.0) harmPhase -= 1.0
                            val hWave = sin(2.0 * PI * harmPhase).toFloat()
                            val hEnv = (1f - stepFrac * 0.45f).coerceIn(0.2f, 1f)
                            mix += hWave * 0.048f * hEnv
                        }

                        // 3) Warm triangle bassline
                        val bassFreq = BASS_NOTES[step]
                        if (bassFreq > 0f) {
                            bassPhase += bassFreq / SAMPLE_RATE.toDouble()
                            if (bassPhase >= 1.0) bassPhase -= 1.0
                            val tri = (4.0 * abs(bassPhase - 0.5) - 1.0).toFloat()
                            val bEnv = (1f - stepFrac * 0.34f).coerceIn(0.25f, 1f)
                            mix += tri * 0.135f * bEnv
                        }

                        // 4) Crisp retro percussion groove
                        if (drumAge < 0.08f) {
                            when (drumType) {
                                0 -> {
                                    val kFreq = 135f * (1f - drumAge * 10f).coerceAtLeast(0.3f)
                                    val kEnv = (1f - drumAge / 0.07f).coerceAtLeast(0f)
                                    mix += sin(2.0 * PI * kFreq * drumAge).toFloat() * 0.115f * kEnv
                                }
                                1 -> {
                                    val hEnv = (1f - drumAge / 0.022f).coerceAtLeast(0f)
                                    mix += (Random.nextFloat() * 2f - 1f) * 0.030f * hEnv
                                }
                                else -> {
                                    val sEnv = (1f - drumAge / 0.052f).coerceAtLeast(0f)
                                    mix += (Random.nextFloat() * 2f - 1f) * 0.058f * sEnv
                                }
                            }
                            drumAge += dt
                        }
                    }

                    // 5) Mix all active one-shot SFX voices
                    if (sfxEnabled) {
                        synchronized(voiceLock) {
                            var idx = activeVoices.size - 1
                            while (idx >= 0) {
                                val v = activeVoices[idx]
                                mix += sampleSfx(v, dt)
                                v.ageSec += dt
                                if (v.ageSec >= v.durationSec) {
                                    activeVoices.removeAt(idx)
                                }
                                idx--
                            }
                        }
                    }

                    val clamped = mix.coerceIn(-0.92f, 0.92f)
                    pcm[i] = (clamped * 32767f).toInt().toShort()
                }

                runCatching { track.write(pcm, 0, pcm.size) }
            }
        }
    }

    fun setPaused(isPaused: Boolean) {
        paused = isPaused
    }

    fun playSfx(sfx: Sfx) {
        if (!sfxEnabled) return
        val dur = when (sfx) {
            Sfx.THROW -> 0.13f
            Sfx.MAILBOX_BULLSEYE -> 0.34f
            Sfx.PORCH_DELIVERY -> 0.22f
            Sfx.GLASS_SMASH -> 0.28f
            Sfx.TRASH_CLANG -> 0.22f
            Sfx.RESTOCK -> 0.30f
            Sfx.HILL_CREST -> 0.45f
            Sfx.DOG_BARK -> 0.20f
            Sfx.CRASH -> 0.40f
            Sfx.DAY_COMPLETE -> 0.58f
            Sfx.EMPTY_BUZZ -> 0.14f
            Sfx.WOBBLE_WARN -> 0.16f
        }
        synchronized(voiceLock) {
            if (activeVoices.size < 8) {
                activeVoices.add(ActiveVoice(sfx, 0f, dur))
            }
        }
    }

    private fun sampleSfx(v: ActiveVoice, dt: Float): Float {
        val t = v.ageSec
        val p = (t / v.durationSec).coerceIn(0f, 1f)
        val env = (1f - p)
        return when (v.sfx) {
            Sfx.THROW -> {
                val freq = 360.0 + p * 280.0
                v.phase += freq * dt
                val noise = (Random.nextFloat() * 2f - 1f) * 0.14f
                val tone = sin(2.0 * PI * v.phase).toFloat() * 0.09f
                (noise + tone) * sin(PI * p).toFloat()
            }
            Sfx.MAILBOX_BULLSEYE -> {
                val freq = when {
                    p < 0.25f -> 523.25
                    p < 0.50f -> 659.25
                    p < 0.75f -> 783.99
                    else -> 1046.50
                }
                v.phase += freq * dt
                val sq = if (v.phase % 1.0 < 0.4) 0.7f else -0.7f
                val sine = sin(2.0 * PI * v.phase).toFloat() * 0.3f
                (sq + sine) * 0.22f * (0.35f + env * 0.65f)
            }
            Sfx.PORCH_DELIVERY -> {
                val freq = if (p < 0.45f) 523.25 else 783.99
                v.phase += freq * dt
                sin(2.0 * PI * v.phase).toFloat() * 0.24f * env
            }
            Sfx.GLASS_SMASH -> {
                val pingFreq = 1900.0 + ((t * 60f).toInt() % 5) * 430.0
                v.phase += pingFreq * dt
                val shatter = (Random.nextFloat() * 2f - 1f) * 0.24f * env
                val ping = sin(2.0 * PI * v.phase).toFloat() * 0.12f * env
                shatter + ping
            }
            Sfx.TRASH_CLANG -> {
                val freq = 420.0 + sin(t * 95.0) * 110.0
                v.phase += freq * dt
                (sin(2.0 * PI * v.phase).toFloat() * 0.20f + (Random.nextFloat() * 2f - 1f) * 0.08f) * env
            }
            Sfx.RESTOCK -> {
                val freq = 440.0 + p * 680.0
                v.phase += freq * dt
                val sq = if (v.phase % 1.0 < 0.35) 1f else -1f
                sq * 0.20f * env
            }
            Sfx.HILL_CREST -> {
                val freq = when {
                    p < 0.22f -> 523.25
                    p < 0.44f -> 659.25
                    p < 0.66f -> 783.99
                    else -> 1046.50
                }
                v.phase += freq * dt
                val wave = (if (v.phase % 1.0 < 0.45) 0.60f else -0.60f) + sin(2.0 * PI * v.phase).toFloat() * 0.40f
                wave * 0.24f * (0.3f + env * 0.7f)
            }
            Sfx.DOG_BARK -> {
                val freq = 460.0 - p * 310.0
                v.phase += freq * dt
                val saw = ((v.phase % 1.0) * 2.0 - 1.0).toFloat()
                val rasp = (Random.nextFloat() * 2f - 1f) * 0.10f
                (saw * 0.24f + rasp) * sin(PI * p).toFloat()
            }
            Sfx.CRASH -> {
                val freq = 260.0 - p * 200.0
                v.phase += freq.coerceAtLeast(45.0) * dt
                val buzz = if (v.phase % 1.0 < 0.5) 1f else -1f
                val crunch = (Random.nextFloat() * 2f - 1f) * 0.22f
                (buzz * 0.20f + crunch) * env
            }
            Sfx.DAY_COMPLETE -> {
                val freq = when {
                    p < 0.18f -> 523.25
                    p < 0.36f -> 659.25
                    p < 0.54f -> 783.99
                    p < 0.74f -> 880.00
                    else -> 1046.50
                }
                v.phase += freq * dt
                val sq = if (v.phase % 1.0 < 0.35) 0.7f else -0.7f
                (sq + sin(2.0 * PI * v.phase).toFloat() * 0.3f) * 0.24f * (0.4f + env * 0.6f)
            }
            Sfx.EMPTY_BUZZ -> {
                v.phase += 140.0 * dt
                (if (v.phase % 1.0 < 0.5) 0.16f else -0.16f) * env
            }
            Sfx.WOBBLE_WARN -> {
                // Urgent low double-pulse warning when bike balance is draining on a climb!
                val pulseGate = if (p < 0.42f || p > 0.58f) 1f else 0f
                val freq = if (p < 0.5f) 240.0 else 190.0
                v.phase += freq * dt
                sin(2.0 * PI * v.phase).toFloat() * 0.18f * pulseGate * env
            }
        }
    }

    fun stop() {
        playing = false
        paused = false
        synchronized(voiceLock) { activeVoices.clear() }
        runCatching { audioTrack?.stop() }
        runCatching { audioTrack?.release() }
        audioTrack = null
        audioThread = null
    }
}
