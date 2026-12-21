package com.example.domain.engine

import com.example.domain.model.LanguageMode
import com.example.domain.model.NovaSettings
import com.example.domain.model.VoiceOption
import kotlinx.coroutines.flow.StateFlow

/**
 * Replaceable voice engine abstraction so Android SpeechRecognizer/TTS or
 * a future Gemini Live bidirectional WebSocket audio stream can be swapped cleanly.
 */
interface VoiceEngine {
    val isListening: StateFlow<Boolean>
    val isSpeaking: StateFlow<Boolean>
    val audioLevel: StateFlow<Float>
    val partialTranscript: StateFlow<String>
    val availableVoices: StateFlow<List<VoiceOption>>
    val ttsReady: StateFlow<Boolean>
    val lastError: StateFlow<String?>

    fun startListening(
        languageMode: LanguageMode,
        onPartial: (String) -> Unit,
        onFinal: (String) -> Unit,
        onError: (String) -> Unit
    )

    fun stopListening()

    fun speak(
        text: String,
        detectedLanguage: String,
        settings: NovaSettings,
        onDone: () -> Unit = {},
        onError: (String) -> Unit = {}
    )

    fun previewVoice(
        settings: NovaSettings,
        sampleText: String,
        onDone: () -> Unit = {},
        onError: (String) -> Unit = {}
    )

    fun stopSpeaking()

    fun interrupt()

    fun refreshVoices()

    fun release()
}

interface WakeWordEngine {
    val isActive: StateFlow<Boolean>
    val statusMessage: StateFlow<String>
    val isSupported: Boolean

    fun start(onWakeDetected: () -> Unit): Result<Unit>
    fun stop()
}

object LanguageDetector {
    fun detectLanguage(text: String, preferred: LanguageMode = LanguageMode.AUTO): String {
        val banglaChars = text.count { it in '\u0980'..'\u09FF' }
        val latinChars = text.count { it in 'a'..'z' || it in 'A'..'Z' }
        return when {
            banglaChars > 0 && latinChars > 0 -> "mixed"
            banglaChars > 0 -> "bn"
            latinChars > 0 -> "en"
            preferred == LanguageMode.BANGLA -> "bn"
            else -> "en"
        }
    }

    fun normalizeBanglaDigits(input: String): String {
        val sb = StringBuilder(input.length)
        for (ch in input) {
            if (ch in '০'..'৯') {
                sb.append(('0'.code + (ch.code - '০'.code)).toChar())
            } else {
                sb.append(ch)
            }
        }
        return sb.toString()
    }
}
