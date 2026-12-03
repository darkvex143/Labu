package com.darkvex.labu.ai.gf.voice

import android.content.Context
import android.speech.tts.TextToSpeech
import com.darkvex.labu.ai.gf.core.debug.DebugLogger
import com.darkvex.labu.ai.gf.core.debug.LogCategory
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Provides Android local TextToSpeech fallback and Wake-Word phrase detection
 * alongside Gemini Live Audio-to-Audio without altering the low-latency PCM16 stream.
 */
class WakeWordAndTtsHelper(
    private val context: Context,
    private val logger: DebugLogger
) : TextToSpeech.OnInitListener {

    private var tts: TextToSpeech? = null
    private val ttsReady = AtomicBoolean(false)

    fun warmUp() {
        if (tts != null) return
        runCatching {
            tts = TextToSpeech(context.applicationContext, this)
        }.onFailure { err ->
            logger.w(LogCategory.VOICE, "LocalTTS", "TTS unavailable: ${err.message}")
        }
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            tts?.language = Locale.US
            ttsReady.set(true)
            logger.d(LogCategory.VOICE, "LocalTTS", "Android TextToSpeech ready (fallback)")
        } else {
            ttsReady.set(false)
            logger.w(LogCategory.VOICE, "LocalTTS", "TextToSpeech init status=$status")
        }
    }

    fun speakFallback(text: String) {
        if (text.isBlank()) return
        warmUp()
        if (ttsReady.get()) {
            tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "labu_tts_${System.currentTimeMillis()}")
            logger.d(LogCategory.VOICE, "LocalTTS", "Spoke fallback: ${text.take(80)}")
        }
    }

    fun stopSpeaking() {
        tts?.stop()
    }

    fun matchesWakePhrase(transcript: String, wakePhrase: String): Boolean {
        val cleanText = transcript.lowercase().trim()
        val cleanPhrase = wakePhrase.lowercase().trim()
        if (cleanText.isBlank() || cleanPhrase.isBlank()) return false
        return cleanText.contains(cleanPhrase) || cleanText.contains("labu")
    }

    fun shutdown() {
        tts?.stop()
        tts?.shutdown()
        tts = null
        ttsReady.set(false)
    }
}
