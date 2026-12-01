package com.cyclestudio.app.workout

import android.content.Context
import android.media.AudioAttributes
import android.speech.tts.TextToSpeech
import java.util.Locale

/**
 * Offline Android Text-to-Speech Workout Coach.
 * Calls out structured interval transitions, 10-second Up Next warnings, and 3-2-1 countdowns
 * over music or SmartTube using guidance audio attributes so it never cuts off playback.
 */
class VoiceCoach(context: Context) {
    private var tts: TextToSpeech? = null
    @Volatile
    private var ready = false
    @Volatile
    var enabled: Boolean = true

    init {
        runCatching {
            tts = TextToSpeech(context.applicationContext) { status ->
                if (status == TextToSpeech.SUCCESS) {
                    tts?.let { engine ->
                        engine.language = Locale.US
                        engine.setSpeechRate(1.06f)
                        engine.setPitch(1.0f)
                        engine.setAudioAttributes(
                            AudioAttributes.Builder()
                                .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
                                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                                .build()
                        )
                    }
                    ready = true
                }
            }
        }
    }

    fun speak(message: String, flush: Boolean = true) {
        if (!enabled || !ready || message.isBlank()) return
        runCatching {
            val mode = if (flush) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
            tts?.speak(message, mode, null, "cs_coach_${System.currentTimeMillis()}")
        }
    }

    fun stop() {
        runCatching { tts?.stop() }
    }

    fun shutdown() {
        ready = false
        runCatching {
            tts?.stop()
            tts?.shutdown()
        }
        tts = null
    }
}
