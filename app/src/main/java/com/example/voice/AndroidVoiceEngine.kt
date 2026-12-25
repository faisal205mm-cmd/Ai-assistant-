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
import com.example.domain.engine.LanguageDetector
import com.example.domain.engine.SpeechMatchSelector
import com.example.domain.engine.SpeechTextProcessor
import com.example.domain.engine.VoiceEngine
import com.example.domain.model.LanguageMode
import com.example.domain.model.NovaSettings
import com.example.domain.model.VoiceGender
import com.example.domain.model.VoiceOption
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.sin

private const val TAG = "AndroidVoiceEngine"
private const val GOOGLE_TTS_PACKAGE = "com.google.android.tts"
private const val MAX_TTS_CHUNK_LEN = 260
private const val INTER_CHUNK_PAUSE_MS = 110L

private data class PendingSpeech(
    val text: String,
    val detectedLanguage: String,
    val settings: NovaSettings,
    val onDone: () -> Unit,
    val onError: (String) -> Unit
)

private data class ActiveUtteranceCallbacks(
    val isLastChunk: Boolean,
    val onDone: () -> Unit,
    val onError: (String) -> Unit
)

/**
 * Production VoiceEngine implementation backed by Android SpeechRecognizer
 * (real-time mic input + RMS level updates) and TextToSpeech (real device voices,
 * Google TTS fallback, chunked long-reply playback, AudioAttributes, AudioFocus,
 * pending-init queue, reliable onDone callbacks, and client-side interruption).
 */
class AndroidVoiceEngine(
    private val context: Context,
    sharedAudioOutputManager: AudioOutputManager? = null
) : VoiceEngine, TextToSpeech.OnInitListener {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    private var speechRecognizer: SpeechRecognizer? = null
    private var textToSpeech: TextToSpeech? = null
    private var currentTtsPackage: String? = null
    private var triedGoogleTts = false
    private var triedDefaultTts = false
    private var audioFocusRequest: AudioFocusRequest? = null
    private var cachedVoices: List<Voice> = emptyList()

    private val neuralTts = GeminiNeuralTtsEngine(sharedAudioOutputManager)
    private val engineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var neuralSpeakJob: Job? = null

    @Volatile
    private var contactHintNames: List<String> = emptyList()

    private var pendingSpeech: PendingSpeech? = null
    private val utteranceCallbacks = ConcurrentHashMap<String, ActiveUtteranceCallbacks>()

    override fun setDynamicContactHints(names: List<String>) {
        contactHintNames = names
            .map { it.trim() }
            .filter { it.length in 2..40 }
            .distinct()
            .take(50)
    }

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

    private val _activeEngineName = MutableStateFlow("Initializing...")
    override val activeEngineName: StateFlow<String> = _activeEngineName.asStateFlow()

    private val _hasBanglaVoice = MutableStateFlow(false)
    override val hasBanglaVoice: StateFlow<Boolean> = _hasBanglaVoice.asStateFlow()

    private val _lastError = MutableStateFlow<String?>(null)
    override val lastError: StateFlow<String?> = _lastError.asStateFlow()

    private var speakingPulseRunnable: Runnable? = null
    private var speakingTick = 0f

    init {
        mainHandler.post { initPreferredTts() }
    }

    private fun isGoogleTtsInstalled(): Boolean = try {
        context.packageManager.getPackageInfo(GOOGLE_TTS_PACKAGE, 0)
        true
    } catch (_: Exception) {
        false
    }

    private fun initPreferredTts() {
        // Google Speech Services provides significantly clearer Bangla & English neural voices
        // compared to most OEM vendor TTS engines.
        if (isGoogleTtsInstalled()) {
            triedGoogleTts = true
            initTts(GOOGLE_TTS_PACKAGE)
        } else {
            triedDefaultTts = true
            initTts(null)
        }
    }

    private fun initTts(enginePackage: String?) {
        currentTtsPackage = enginePackage
        try {
            textToSpeech?.shutdown()
            textToSpeech = if (enginePackage != null) {
                TextToSpeech(context.applicationContext, this, enginePackage)
            } else {
                TextToSpeech(context.applicationContext, this)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to initialize TTS engine (pkg=$enginePackage)", e)
            handleTtsInitFailure()
        }
    }

    private fun handleTtsInitFailure() {
        when {
            !triedGoogleTts && isGoogleTtsInstalled() -> {
                triedGoogleTts = true
                initTts(GOOGLE_TTS_PACKAGE)
            }
            !triedDefaultTts -> {
                triedDefaultTts = true
                initTts(null)
            }
            else -> {
                _ttsReady.value = false
                _activeEngineName.value = "Unavailable"
                val msg = "Speech synthesis unavailable. Install Google Speech Services to hear replies."
                _lastError.value = msg
                val queued = pendingSpeech
                pendingSpeech = null
                queued?.onError?.invoke(msg)
            }
        }
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            _ttsReady.value = true
            _lastError.value = null
            _activeEngineName.value = resolveEngineDisplayName()
            applyAudioAttributes()
            refreshVoices()
            textToSpeech?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {
                    _isSpeaking.value = true
                    startSpeakingPulse()
                }

                override fun onDone(utteranceId: String?) {
                    val cb = utteranceId?.let { utteranceCallbacks.remove(it) }
                    if (cb?.isLastChunk == true || utteranceCallbacks.isEmpty()) {
                        finishSpeakingState()
                        mainHandler.post { cb?.onDone?.invoke() }
                    }
                }

                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) {
                    val cb = utteranceId?.let { utteranceCallbacks.remove(it) }
                    finishSpeakingState()
                    val msg = "Audio playback failed on this device."
                    _lastError.value = msg
                    mainHandler.post { cb?.onError?.invoke(msg) }
                }

                override fun onError(utteranceId: String?, errorCode: Int) {
                    val cb = utteranceId?.let { utteranceCallbacks.remove(it) }
                    finishSpeakingState()
                    val msg = "Audio playback failed (code $errorCode)."
                    _lastError.value = msg
                    mainHandler.post { cb?.onError?.invoke(msg) }
                }

                override fun onStop(utteranceId: String?, interrupted: Boolean) {
                    utteranceId?.let { utteranceCallbacks.remove(it) }
                    if (utteranceCallbacks.isEmpty()) {
                        finishSpeakingState()
                    }
                }
            })

            // Flush any reply that arrived while TTS was still initializing
            val queued = pendingSpeech
            pendingSpeech = null
            if (queued != null) {
                mainHandler.post { speakNow(queued) }
            }
        } else {
            Log.w(TAG, "TTS init failed (status=$status, pkg=$currentTtsPackage); attempting fallback")
            mainHandler.post { handleTtsInitFailure() }
        }
    }

    private fun resolveEngineDisplayName(): String {
        val activePkg = currentTtsPackage ?: textToSpeech?.defaultEngine.orEmpty()
        return when {
            activePkg == GOOGLE_TTS_PACKAGE -> "Google Speech Services"
            activePkg.contains("samsung", ignoreCase = true) -> "Samsung TTS"
            activePkg.isNotBlank() -> activePkg.substringAfterLast('.').replaceFirstChar { it.uppercase() }
            else -> "System Default TTS"
        }
    }

    private fun finishSpeakingState() {
        stopSpeakingPulse()
        _isSpeaking.value = false
        _audioLevel.value = 0f
        abandonAudioFocus()
    }

    private fun applyAudioAttributes() {
        try {
            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANT)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build()
            textToSpeech?.setAudioAttributes(attrs)
        } catch (e: Exception) {
            Log.w(TAG, "Could not apply TTS audio attributes", e)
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
                .sortedWith(
                    compareBy<Voice> { localeRank(it.locale) }
                        .thenByDescending { it.quality }
                        .thenBy { it.isNetworkConnectionRequired }
                        .thenBy { it.latency }
                        .thenBy { it.name }
                )

            cachedVoices = all
            val hasBnVoice = all.any { it.locale?.language.equals("bn", true) } ||
                isLanguageReady(tts, Locale.forLanguageTag("bn-BD")) ||
                isLanguageReady(tts, Locale.forLanguageTag("bn-IN"))
            _hasBanglaVoice.value = hasBnVoice

            _availableVoices.value = all.mapIndexed { idx, voice ->
                val femaleHint = inferFemaleHint(voice, idx)
                val localeTag = voice.locale?.toLanguageTag() ?: "en-US"
                val langLabel = when {
                    localeTag.startsWith("bn", true) -> "Bangla ($localeTag)"
                    else -> "English ($localeTag)"
                }
                val qualityLabel = voiceQualityLabel(voice.quality)
                VoiceOption(
                    id = voice.name,
                    displayName = prettifyVoiceName(voice, femaleHint, qualityLabel),
                    localeTag = localeTag,
                    languageLabel = langLabel,
                    isFemaleHint = femaleHint,
                    isNetworkRequired = voice.isNetworkConnectionRequired,
                    qualityScore = voice.quality,
                    qualityLabel = qualityLabel
                )
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error listing TTS voices", e)
        }
    }

    private fun isLanguageReady(tts: TextToSpeech, locale: Locale): Boolean = try {
        val code = tts.isLanguageAvailable(locale)
        code >= TextToSpeech.LANG_AVAILABLE
    } catch (_: Exception) {
        false
    }

    private fun localeRank(locale: Locale?): Int = when (locale?.toLanguageTag()?.lowercase()) {
        "bn-bd" -> 0
        "bn-in" -> 1
        "en-us" -> 2
        "en-gb" -> 3
        "en-in" -> 4
        else -> if (locale?.language == "bn") 1 else 5
    }

    private fun voiceQualityLabel(quality: Int): String = when {
        quality >= Voice.QUALITY_VERY_HIGH -> "HD+"
        quality >= Voice.QUALITY_HIGH -> "HD"
        quality >= Voice.QUALITY_NORMAL -> "Natural"
        else -> "Standard"
    }

    private fun inferFemaleHint(voice: Voice, idx: Int): Boolean {
        val nameLower = voice.name.lowercase()
        return when {
            nameLower.contains("female") ||
                nameLower.contains("-sfg") ||
                nameLower.contains("-sfb") ||
                nameLower.contains("-tpf") ||
                nameLower.contains("-iol") ||
                nameLower.contains("-iob") ||
                nameLower.contains("-ief") ||
                nameLower.contains("-bnf") ||
                nameLower.contains("-bng") ||
                nameLower.contains("-gba") ||
                nameLower.contains("-gbc") ||
                nameLower.contains("-ene") ||
                nameLower.contains("-ban") -> true
            nameLower.contains("male") ||
                nameLower.contains("-iom") ||
                nameLower.contains("-mol") ||
                nameLower.contains("-rjs") ||
                nameLower.contains("-tpd") ||
                nameLower.contains("-bnn") -> false
            else -> idx % 2 == 0
        }
    }

    private fun prettifyVoiceName(voice: Voice, femaleHint: Boolean, qualityLabel: String): String {
        val lang = if (voice.locale?.language == "bn") "Bangla" else "English"
        val region = voice.locale?.country?.takeIf { it.isNotBlank() }?.let { " $it" }.orEmpty()
        val gender = if (femaleHint) "Female" else "Male"
        val net = if (voice.isNetworkConnectionRequired) " · Online" else ""
        return "$lang$region · $gender · $qualityLabel$net"
    }

    override fun startListening(
        languageMode: LanguageMode,
        onPartial: (String) -> Unit,
        onFinal: (String) -> Unit,
        onError: (String) -> Unit,
        onNoSpeech: () -> Unit,
        isConfirmationMode: Boolean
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

            var lastGoodPartial = ""
            var deliveredFinal = false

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
                            val raw = ((rmsdB + 2f) / 11f).coerceIn(0.05f, 1f)
                            _audioLevel.value = (_audioLevel.value * 0.35f + raw * 0.65f).coerceIn(0.05f, 1f)
                        }

                        override fun onBufferReceived(buffer: ByteArray?) = Unit

                        override fun onEndOfSpeech() {
                            _isListening.value = false
                            _audioLevel.value = 0f
                        }

                        override fun onError(error: Int) {
                            _isListening.value = false
                            _audioLevel.value = 0f
                            when (error) {
                                SpeechRecognizer.ERROR_CLIENT -> Unit
                                SpeechRecognizer.ERROR_NO_MATCH,
                                SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> {
                                    val rescued = lastGoodPartial.trim()
                                    if (!deliveredFinal && rescued.length >= 3) {
                                        deliveredFinal = true
                                        _partialTranscript.value = rescued
                                        onFinal(rescued)
                                    } else {
                                        onNoSpeech()
                                    }
                                }
                                else -> {
                                    val msg = mapSpeechError(error)
                                    _lastError.value = msg
                                    onError(msg)
                                }
                            }
                        }

                        override fun onResults(results: Bundle?) {
                            _isListening.value = false
                            _audioLevel.value = 0f
                            val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty()
                            val scores = results?.getFloatArray(SpeechRecognizer.CONFIDENCE_SCORES)
                            val text = SpeechMatchSelector.pickBest(matches, scores, contactHintNames)
                            val rescued = text.ifBlank { lastGoodPartial.trim().takeIf { it.length >= 2 }.orEmpty() }
                            _partialTranscript.value = rescued
                            if (rescued.isNotBlank() && !deliveredFinal) {
                                deliveredFinal = true
                                onFinal(rescued)
                            } else if (!deliveredFinal) {
                                onNoSpeech()
                            }
                        }

                        override fun onPartialResults(partialResults: Bundle?) {
                            val partial = partialResults
                                ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                                ?.firstOrNull()
                                .orEmpty()
                            _partialTranscript.value = partial
                            if (partial.isNotBlank()) {
                                lastGoodPartial = partial
                                onPartial(partial)
                            }
                        }

                        override fun onEvent(eventType: Int, params: Bundle?) = Unit
                    })
                }

                val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                    putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5)
                    if (isConfirmationMode) {
                        putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 220L)
                        putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 900L)
                        putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 700L)
                    } else {
                        putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 500L)
                        putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1450L)
                        putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 1100L)
                    }
                    val targetLocale = when (languageMode) {
                        LanguageMode.BANGLA -> "bn-BD"
                        LanguageMode.ENGLISH -> "en-US"
                        // On Android, bn-BD recognizes both natural Bangla and common English app/action words.
                        // Using Locale.getDefault() fell back to en-US on most phones and garbled Bangla speech.
                        LanguageMode.AUTO -> "bn-BD"
                    }
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE, targetLocale)
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, targetLocale)
                    putExtra(RecognizerIntent.EXTRA_ONLY_RETURN_LANGUAGE_PREFERENCE, false)
                    putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, false)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        putExtra(
                            RecognizerIntent.EXTRA_ENABLE_FORMATTING,
                            RecognizerIntent.FORMATTING_OPTIMIZE_QUALITY
                        )
                        val bias = if (isConfirmationMode) {
                            arrayListOf(
                                "হ্যাঁ", "না", "পাঠাও", "কল করো", "বাদ দাও", "বাতিল",
                                "Yes", "No", "Send", "Call", "Confirm", "Cancel",
                                "প্রথম", "দ্বিতীয়", "এক", "দুই", "First", "Second"
                            )
                        } else {
                            val base = mutableListOf(
                                "NOVA", "WhatsApp", "YouTube", "ChatGPT", "Gemini",
                                "NotebookLM", "Alarm", "Timer", "Flashlight", "Torch",
                                "Hey Google", "হোয়াটসঅ্যাপ", "ইউটিউব", "চ্যাটজিপিটি",
                                "জেমিনি", "নোটবুকএলএম", "অ্যালার্ম", "টাইমার", "টর্চ",
                                "এসএমএস", "কল দাও", "মেসেজ দাও"
                            )
                            base.addAll(contactHintNames.take(45))
                            ArrayList(base.distinct().take(65))
                        }
                        putStringArrayListExtra(RecognizerIntent.EXTRA_BIASING_STRINGS, bias)
                    }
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
        val preferBangla = detectedLanguage == "bn" ||
            detectedLanguage == "mixed" ||
            settings.languageMode == LanguageMode.BANGLA
        val cleanText = SpeechTextProcessor.cleanForSpeech(text, preferBangla)
        if (cleanText.isBlank()) {
            onDone()
            return
        }

        val actualLang = LanguageDetector.detectLanguage(cleanText, settings.languageMode).let {
            if (it == "mixed") "bn" else it.ifBlank { detectedLanguage }
        }
        val req = PendingSpeech(cleanText, actualLang, settings, onDone, onError)

        mainHandler.post {
            neuralSpeakJob?.cancel()
            neuralSpeakJob = null
            neuralTts.stop()

            if (settings.neuralVoiceEnabled) {
                pendingSpeech = null
                utteranceCallbacks.clear()
                runCatching { textToSpeech?.stop() }
                requestAudioFocus()
                _isSpeaking.value = true
                _audioLevel.value = 0.2f

                neuralSpeakJob = engineScope.launch {
                    val played = try {
                        neuralTts.synthesizeAndPlay(
                            text = cleanText,
                            wantsBangla = actualLang == "bn",
                            settings = settings,
                            onStarted = { label -> _activeEngineName.value = label },
                            onAudioLevel = { lvl -> _audioLevel.value = lvl }
                        )
                    } catch (_: CancellationException) {
                        return@launch
                    }

                    if (played) {
                        finishSpeakingState()
                        req.onDone()
                    } else {
                        if (_ttsReady.value) {
                            _activeEngineName.value = resolveEngineDisplayName()
                        }
                        speakWithDeviceTts(req)
                    }
                }
                return@post
            }

            speakWithDeviceTts(req)
        }
    }

    private fun speakWithDeviceTts(req: PendingSpeech) {
        if (textToSpeech == null || !_ttsReady.value) {
            // Queue so the reply plays automatically as soon as TTS finishes initializing
            pendingSpeech = req
            if (textToSpeech == null) {
                initPreferredTts()
            }
            return
        }
        speakNow(req)
    }

    private fun speakNow(req: PendingSpeech) {
        val tts = textToSpeech ?: run {
            req.onError("Text-to-Speech is unavailable on this device.")
            return
        }

        try {
            utteranceCallbacks.clear()
            tts.stop()
            requestAudioFocus()
            applyAudioAttributes()

            // Refresh voice list lazily if empty (some engines populate voices asynchronously after onInit)
            if (cachedVoices.isEmpty()) refreshVoices()

            val wantsBangla = req.detectedLanguage == "bn" ||
                req.detectedLanguage == "mixed" ||
                req.settings.languageMode == LanguageMode.BANGLA

            val targetLocale = if (wantsBangla) Locale.forLanguageTag("bn-BD") else Locale.US
            val configuredVoice = selectBestVoice(tts, targetLocale, req.settings)
            if (configuredVoice != null) {
                tts.voice = configuredVoice
            } else {
                val res = tts.setLanguage(targetLocale)
                if (res == TextToSpeech.LANG_MISSING_DATA || res == TextToSpeech.LANG_NOT_SUPPORTED) {
                    val altBn = Locale.forLanguageTag("bn-IN")
                    val altRes = if (wantsBangla) tts.setLanguage(altBn) else res
                    if (altRes == TextToSpeech.LANG_MISSING_DATA || altRes == TextToSpeech.LANG_NOT_SUPPORTED) {
                        val fallbackRes = tts.setLanguage(Locale.US)
                        if (fallbackRes == TextToSpeech.LANG_MISSING_DATA || fallbackRes == TextToSpeech.LANG_NOT_SUPPORTED) {
                            tts.setLanguage(Locale.getDefault())
                        }
                        if (wantsBangla) {
                            Log.w(TAG, "Bangla TTS pack missing; falling back to default voice")
                        }
                    }
                }
            }

            val femalePitchNudge = if (req.settings.preferredGender == VoiceGender.FEMALE) 0.04f else 0f
            val effectiveRate = (req.settings.speechRate * req.settings.voiceStyle.rateMult).coerceIn(0.6f, 2.0f)
            val effectivePitch = (req.settings.speechPitch * req.settings.voiceStyle.pitchMult + femalePitchNudge)
                .coerceIn(0.6f, 1.6f)
            tts.setSpeechRate(effectiveRate)
            tts.setPitch(effectivePitch)

            val chunks = SpeechTextProcessor.splitIntoChunks(req.text, MAX_TTS_CHUNK_LEN)
            if (chunks.isEmpty()) {
                abandonAudioFocus()
                req.onDone()
                return
            }

            val params = Bundle().apply {
                putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, 1.0f)
            }

            val needsWarmup = req.text.length > 20
            if (needsWarmup) {
                val warmupId = UUID.randomUUID().toString()
                utteranceCallbacks[warmupId] = ActiveUtteranceCallbacks(
                    isLastChunk = false,
                    onDone = {},
                    onError = {}
                )
                tts.playSilentUtterance(40L, TextToSpeech.QUEUE_FLUSH, warmupId)
            }

            var startedAny = false
            chunks.forEachIndexed { idx, chunk ->
                if (idx > 0 && startedAny) {
                    val pauseId = UUID.randomUUID().toString()
                    utteranceCallbacks[pauseId] = ActiveUtteranceCallbacks(
                        isLastChunk = false,
                        onDone = {},
                        onError = {}
                    )
                    tts.playSilentUtterance(INTER_CHUNK_PAUSE_MS, TextToSpeech.QUEUE_ADD, pauseId)
                }
                val utteranceId = UUID.randomUUID().toString()
                val isLast = idx == chunks.lastIndex
                utteranceCallbacks[utteranceId] = ActiveUtteranceCallbacks(
                    isLastChunk = isLast,
                    onDone = req.onDone,
                    onError = req.onError
                )
                val queueMode = if (idx == 0 && !needsWarmup) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
                val speakResult = tts.speak(chunk, queueMode, params, utteranceId)
                if (speakResult == TextToSpeech.ERROR) {
                    utteranceCallbacks.remove(utteranceId)
                } else {
                    startedAny = true
                }
            }

            if (!startedAny) {
                finishSpeakingState()
                val msg = "Audio playback failed to start. Check your phone's TTS settings."
                _lastError.value = msg
                req.onError(msg)
            } else {
                _isSpeaking.value = true
                startSpeakingPulse()
            }
        } catch (e: Exception) {
            Log.e(TAG, "TTS speak failed", e)
            utteranceCallbacks.clear()
            finishSpeakingState()
            req.onError(e.localizedMessage ?: "Speech output error.")
        }
    }

    override fun previewVoice(
        settings: NovaSettings,
        sampleText: String,
        onDone: () -> Unit,
        onError: (String) -> Unit
    ) {
        val lang = LanguageDetector.detectLanguage(sampleText, settings.languageMode)
        speak(sampleText, lang, settings, onDone, onError)
    }

    private fun selectBestVoice(tts: TextToSpeech, desiredLocale: Locale, settings: NovaSettings): Voice? {
        if (cachedVoices.isEmpty()) return null

        // Explicit user-selected voice ID takes priority if it matches the reply language
        if (settings.selectedVoiceId.isNotBlank()) {
            val exact = cachedVoices.firstOrNull { it.name == settings.selectedVoiceId }
            if (exact != null && exact.locale?.language.equals(desiredLocale.language, true)) {
                return exact
            }
        }

        val matchingLocale = cachedVoices
            .filter { it.locale?.language.equals(desiredLocale.language, true) }
            .sortedWith(
                compareBy<Voice> { localeRank(it.locale) }
                    .thenByDescending { it.quality }
                    .thenBy { it.isNetworkConnectionRequired }
                    .thenBy { it.latency }
            )
        if (matchingLocale.isEmpty()) return null

        // Strongly prefer offline/local voices sorted by highest quality (HD+ / HD) so playback starts instantly
        val localFirst = matchingLocale.filter { !it.isNetworkConnectionRequired }
        val pool = localFirst.ifEmpty { matchingLocale }
        val optionsById = _availableVoices.value.associateBy { it.id }

        return when (settings.preferredGender) {
            VoiceGender.FEMALE -> pool.firstOrNull { optionsById[it.name]?.isFemaleHint == true } ?: pool.firstOrNull()
            VoiceGender.MALE -> pool.firstOrNull { optionsById[it.name]?.isFemaleHint == false } ?: pool.firstOrNull()
            VoiceGender.ANY -> pool.firstOrNull()
        } ?: if (isLanguageReady(tts, desiredLocale)) matchingLocale.firstOrNull() else null
    }

    override fun stopSpeaking() {
        mainHandler.post {
            neuralSpeakJob?.cancel()
            neuralSpeakJob = null
            neuralTts.stop()
            pendingSpeech = null
            utteranceCallbacks.clear()
            try {
                textToSpeech?.stop()
            } catch (e: Exception) {
                Log.w(TAG, "Error stopping TTS", e)
            } finally {
                finishSpeakingState()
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
        neuralSpeakJob?.cancel()
        neuralSpeakJob = null
        neuralTts.stop()
        engineScope.cancel()
        pendingSpeech = null
        utteranceCallbacks.clear()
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
