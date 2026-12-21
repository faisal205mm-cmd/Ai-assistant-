package com.example.voice

import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import android.util.Log
import com.example.domain.engine.VoiceEngine
import com.example.domain.model.LanguageMode
import com.example.domain.model.NovaSettings
import com.example.domain.model.VoiceGender
import com.example.domain.model.VoiceOption
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale
import java.util.UUID
import kotlin.math.sin

private const val TAG = "AndroidVoiceEngine"

/**
 * Production VoiceEngine implementation backed by Android SpeechRecognizer
 * (real-time mic input + RMS level updates) and TextToSpeech (real device voices,
 * speed/pitch/style tuning, AudioFocus management, and client-side interruption).
 */
class AndroidVoiceEngine(private val context: Context) : VoiceEngine, TextToSpeech.OnInitListener {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    private var speechRecognizer: SpeechRecognizer? = null
    private var textToSpeech: TextToSpeech? = null
    private var audioFocusRequest: AudioFocusRequest? = null
    private var cachedVoices: List<Voice> = emptyList()

    private val _isListening = MutableStateFlow(false)
    override val isListening: StateFlow<Boolean> = _isListening.asStateFlow()

    private val _isSpeaking = MutableStateFlow(false)
    override val isSpeaking: StateFlow<Boolean> = _isSpeaking.asStateFlow()

    private val _audioLevel = MutableStateFlow(0f)
    override val audioLevel: StateFlow<Float> = _audioLevel.asStateFlow()

    private val _partialTranscript = MutableStateFlow("")
    override val partialTranscript: StateFlow<String> = _partialTranscript.asStateFlow()

    private val _availableVoices = MutableStateFlow<List<VoiceOption>>(emptyList())
    override val availableVoices: StateFlow<List<VoiceOption>> = _availableVoices.asStateFlow()

    private val _ttsReady = MutableStateFlow(false)
    override val ttsReady: StateFlow<Boolean> = _ttsReady.asStateFlow()

    private val _lastError = MutableStateFlow<String?>(null)
    override val lastError: StateFlow<String?> = _lastError.asStateFlow()

    private var speakingPulseRunnable: Runnable? = null
    private var speakingTick = 0f

    init {
        mainHandler.post {
            try {
                textToSpeech = TextToSpeech(context.applicationContext, this)
            } catch (e: Exception) {
                Log.e(TAG, "Failed to initialize TTS engine", e)
                _lastError.value = "Text-to-Speech unavailable on this device."
            }
        }
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            _ttsReady.value = true
            refreshVoices()
            textToSpeech?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {
                    _isSpeaking.value = true
                    startSpeakingPulse()
                }

                override fun onDone(utteranceId: String?) {
                    stopSpeakingPulse()
                    _isSpeaking.value = false
                    _audioLevel.value = 0f
                    abandonAudioFocus()
                }

                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) {
                    stopSpeakingPulse()
                    _isSpeaking.value = false
                    _audioLevel.value = 0f
                    abandonAudioFocus()
                }

                override fun onError(utteranceId: String?, errorCode: Int) {
                    stopSpeakingPulse()
                    _isSpeaking.value = false
                    _audioLevel.value = 0f
                    abandonAudioFocus()
                    _lastError.value = "Audio playback failed (code $errorCode)."
                }
            })
        } else {
            _ttsReady.value = false
            _lastError.value = "Speech synthesis initialization failed."
        }
    }

    override fun refreshVoices() {
        val tts = textToSpeech ?: return
        try {
            val all = tts.voices?.toList().orEmpty()
                .filter { v ->
                    val lang = v.locale?.language.orEmpty().lowercase()
                    lang == "en" || lang == "bn"
                }
                .sortedWith(compareBy({ it.locale?.language != "bn" && it.locale?.language != "en" }, { it.locale?.toLanguageTag() }, { it.name }))

            cachedVoices = all
            _availableVoices.value = all.mapIndexed { idx, voice ->
                val nameLower = voice.name.lowercase()
                val femaleHint = nameLower.contains("female") ||
                    nameLower.contains("sfg") ||
                    nameLower.contains("tpf") ||
                    nameLower.contains("iol") ||
                    nameLower.contains("iom") ||
                    nameLower.contains("bn-bd-x-ban") ||
                    nameLower.contains("iob") ||
                    (!nameLower.contains("male") && idx % 2 == 0)

                val localeTag = voice.locale?.toLanguageTag() ?: "en-US"
                val langLabel = when {
                    localeTag.startsWith("bn", true) -> "Bangla (${localeTag})"
                    else -> "English (${localeTag})"
                }
                VoiceOption(
                    id = voice.name,
                    displayName = prettifyVoiceName(voice, femaleHint, idx),
                    localeTag = localeTag,
                    languageLabel = langLabel,
                    isFemaleHint = femaleHint,
                    isNetworkRequired = voice.isNetworkConnectionRequired
                )
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error listing TTS voices", e)
        }
    }

    private fun prettifyVoiceName(voice: Voice, femaleHint: Boolean, index: Int): String {
        val lang = if (voice.locale?.language == "bn") "Bangla" else "English"
        val region = voice.locale?.country?.takeIf { it.isNotBlank() }?.let { " $it" }.orEmpty()
        val gender = if (femaleHint) "Female" else "Male"
        val shortId = voice.name.substringAfterLast("-").take(6).uppercase()
        return "$lang$region · $gender ($shortId)"
    }

    override fun startListening(
        languageMode: LanguageMode,
        onPartial: (String) -> Unit,
        onFinal: (String) -> Unit,
        onError: (String) -> Unit
    ) {
        mainHandler.post {
            // Client-side interruption: cancel any ongoing TTS playback before listening.
            stopSpeaking()
            _lastError.value = null
            _partialTranscript.value = ""

            if (!SpeechRecognizer.isRecognitionAvailable(context)) {
                val msg = "Speech recognition service is unavailable on this device. You can still type to NOVA AI."
                _lastError.value = msg
                onError(msg)
                return@post
            }

            try {
                speechRecognizer?.destroy()
                speechRecognizer = SpeechRecognizer.createSpeechRecognizer(context.applicationContext).apply {
                    setRecognitionListener(object : RecognitionListener {
                        override fun onReadyForSpeech(params: Bundle?) {
                            _isListening.value = true
                            _audioLevel.value = 0.1f
                        }

                        override fun onBeginningOfSpeech() {
                            _isListening.value = true
                        }

                        override fun onRmsChanged(rmsdB: Float) {
                            // Map SpeechRecognizer dB range (-2..10) smoothly to 0..1
                            val normalized = ((rmsdB + 2f) / 12f).coerceIn(0.05f, 1f)
                            _audioLevel.value = normalized
                        }

                        override fun onBufferReceived(buffer: ByteArray?) = Unit

                        override fun onEndOfSpeech() {
                            _isListening.value = false
                            _audioLevel.value = 0f
                        }

                        override fun onError(error: Int) {
                            _isListening.value = false
                            _audioLevel.value = 0f
                            val msg = mapSpeechError(error)
                            if (error != SpeechRecognizer.ERROR_CLIENT) {
                                _lastError.value = msg
                                onError(msg)
                            }
                        }

                        override fun onResults(results: Bundle?) {
                            _isListening.value = false
                            _audioLevel.value = 0f
                            val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                            val text = matches?.firstOrNull().orEmpty().trim()
                            _partialTranscript.value = text
                            if (text.isNotBlank()) {
                                onFinal(text)
                            } else {
                                onError("Didn't catch that. Please try speaking again.")
                            }
                        }

                        override fun onPartialResults(partialResults: Bundle?) {
                            val partial = partialResults
                                ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                                ?.firstOrNull()
                                .orEmpty()
                            _partialTranscript.value = partial
                            if (partial.isNotBlank()) onPartial(partial)
                        }

                        override fun onEvent(eventType: Int, params: Bundle?) = Unit
                    })
                }

                val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                    putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
                    val targetLocale = when (languageMode) {
                        LanguageMode.BANGLA -> "bn-BD"
                        LanguageMode.ENGLISH -> "en-US"
                        LanguageMode.AUTO -> Locale.getDefault().toLanguageTag().ifBlank { "en-US" }
                    }
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE, targetLocale)
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, targetLocale)
                }

                _isListening.value = true
                speechRecognizer?.startListening(intent)
            } catch (e: Exception) {
                Log.e(TAG, "Failed to start SpeechRecognizer", e)
                _isListening.value = false
                _audioLevel.value = 0f
                val msg = "Audio input failed: ${e.localizedMessage ?: "unknown error"}"
                _lastError.value = msg
                onError(msg)
            }
        }
    }

    override fun stopListening() {
        mainHandler.post {
            try {
                speechRecognizer?.stopListening()
                speechRecognizer?.cancel()
            } catch (e: Exception) {
                Log.w(TAG, "Error stopping SpeechRecognizer", e)
            } finally {
                _isListening.value = false
                _audioLevel.value = 0f
            }
        }
    }

    override fun speak(
        text: String,
        detectedLanguage: String,
        settings: NovaSettings,
        onDone: () -> Unit,
        onError: (String) -> Unit
    ) {
        val cleanText = text
            .replace(Regex("https?://\\S+"), "")
            .replace(Regex("[*_`#>]"), "")
            .trim()
        if (cleanText.isBlank()) {
            onDone()
            return
        }

        mainHandler.post {
            val tts = textToSpeech
            if (tts == null || !_ttsReady.value) {
                val msg = "Text-to-Speech is not ready on this device."
                _lastError.value = msg
                onError(msg)
                return@post
            }

            try {
                requestAudioFocus()
                val desiredLocale = when {
                    detectedLanguage == "bn" || detectedLanguage == "mixed" -> Locale.forLanguageTag("bn-BD")
                    settings.languageMode == LanguageMode.BANGLA -> Locale.forLanguageTag("bn-BD")
                    else -> Locale.US
                }

                val selectedVoice = selectVoice(desiredLocale, settings)
                if (selectedVoice != null) {
                    tts.voice = selectedVoice
                } else {
                    val res = tts.setLanguage(desiredLocale)
                    if (res == TextToSpeech.LANG_MISSING_DATA || res == TextToSpeech.LANG_NOT_SUPPORTED) {
                        tts.setLanguage(Locale.US)
                    }
                }

                val effectiveRate = (settings.speechRate * settings.voiceStyle.rateMult).coerceIn(0.6f, 2.0f)
                val effectivePitch = (settings.speechPitch * settings.voiceStyle.pitchMult).coerceIn(0.6f, 1.6f)
                tts.setSpeechRate(effectiveRate)
                tts.setPitch(effectivePitch)

                val utteranceId = UUID.randomUUID().toString()
                val speakResult = tts.speak(cleanText, TextToSpeech.QUEUE_FLUSH, null, utteranceId)
                if (speakResult == TextToSpeech.ERROR) {
                    abandonAudioFocus()
                    val msg = "Audio playback failed to start."
                    _lastError.value = msg
                    onError(msg)
                }
            } catch (e: Exception) {
                Log.e(TAG, "TTS speak failed", e)
                abandonAudioFocus()
                _isSpeaking.value = false
                onError(e.localizedMessage ?: "Speech output error.")
            }
        }
    }

    override fun previewVoice(
        settings: NovaSettings,
        sampleText: String,
        onDone: () -> Unit,
        onError: (String) -> Unit
    ) {
        val lang = if (settings.languageMode == LanguageMode.BANGLA) "bn" else "en"
        speak(sampleText, lang, settings, onDone, onError)
    }

    private fun selectVoice(desiredLocale: Locale, settings: NovaSettings): Voice? {
        if (cachedVoices.isEmpty()) return null

        // Explicit user-selected voice ID takes priority if available for that language
        if (settings.selectedVoiceId.isNotBlank()) {
            val exact = cachedVoices.firstOrNull { it.name == settings.selectedVoiceId }
            if (exact != null && exact.locale?.language.equals(desiredLocale.language, true)) {
                return exact
            }
        }

        val matchingLocale = cachedVoices.filter {
            it.locale?.language.equals(desiredLocale.language, true)
        }
        val pool = matchingLocale.ifEmpty { cachedVoices }
        val optionsById = _availableVoices.value.associateBy { it.id }

        return when (settings.preferredGender) {
            VoiceGender.FEMALE -> pool.firstOrNull { optionsById[it.name]?.isFemaleHint == true } ?: pool.firstOrNull()
            VoiceGender.MALE -> pool.firstOrNull { optionsById[it.name]?.isFemaleHint == false } ?: pool.firstOrNull()
            VoiceGender.ANY -> pool.firstOrNull()
        }
    }

    override fun stopSpeaking() {
        mainHandler.post {
            try {
                textToSpeech?.stop()
            } catch (e: Exception) {
                Log.w(TAG, "Error stopping TTS", e)
            } finally {
                stopSpeakingPulse()
                _isSpeaking.value = false
                _audioLevel.value = 0f
                abandonAudioFocus()
            }
        }
    }

    override fun interrupt() {
        stopSpeaking()
        stopListening()
    }

    private fun startSpeakingPulse() {
        stopSpeakingPulse()
        speakingTick = 0f
        val runnable = object : Runnable {
            override fun run() {
                if (!_isSpeaking.value) return
                speakingTick += 0.28f
                val pulse = (0.35f + 0.45f * ((sin(speakingTick) + 1f) / 2f) + 0.2f * ((sin(speakingTick * 2.3f) + 1f) / 2f))
                    .coerceIn(0.15f, 1f)
                _audioLevel.value = pulse
                mainHandler.postDelayed(this, 60L)
            }
        }
        speakingPulseRunnable = runnable
        mainHandler.post(runnable)
    }

    private fun stopSpeakingPulse() {
        speakingPulseRunnable?.let { mainHandler.removeCallbacks(it) }
        speakingPulseRunnable = null
    }

    private fun requestAudioFocus() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val attrs = AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANT)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
                val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                    .setAudioAttributes(attrs)
                    .build()
                audioFocusRequest = req
                audioManager.requestAudioFocus(req)
            } else {
                @Suppress("DEPRECATION")
                audioManager.requestAudioFocus(null, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Could not acquire audio focus", e)
        }
    }

    private fun abandonAudioFocus() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                audioFocusRequest?.let { audioManager.abandonAudioFocusRequest(it) }
            } else {
                @Suppress("DEPRECATION")
                audioManager.abandonAudioFocus(null)
            }
        } catch (_: Exception) {
        }
    }

    private fun mapSpeechError(code: Int): String = when (code) {
        SpeechRecognizer.ERROR_AUDIO -> "Audio recording error."
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Microphone permission is required."
        SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Network error during speech recognition."
        SpeechRecognizer.ERROR_NO_MATCH -> "No speech recognized. Please speak clearly."
        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "Microphone is busy. Please wait a moment."
        SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "No speech detected."
        SpeechRecognizer.ERROR_SERVER -> "Speech service temporarily unavailable."
        else -> "Speech recognition error (code $code)."
    }

    override fun release() {
        stopSpeakingPulse()
        mainHandler.post {
            try {
                speechRecognizer?.destroy()
                speechRecognizer = null
                textToSpeech?.stop()
                textToSpeech?.shutdown()
                textToSpeech = null
                abandonAudioFocus()
            } catch (e: Exception) {
                Log.w(TAG, "Error releasing VoiceEngine", e)
            }
        }
    }
}
