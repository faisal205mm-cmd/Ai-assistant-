package com.example.voice

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.util.Log
import com.example.domain.engine.VoiceEngine
import com.example.domain.model.NovaSettings
import com.example.tools.ToolRegistry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.launch

private const val TAG = "VoiceOrchestrator"

/**
 * Central dual-engine voice coordinator owning independent [GeminiLiveProvider] and
 * [GeminiTTSProvider] instances, a single shared [AudioOutputManager], and graceful
 * fallback to the existing on-device [VoiceEngine].
 *
 * Guarantees:
 * - Never plays the same response through both engines simultaneously.
 * - Single [AudioOutputManager] owns playback and Android audio focus.
 * - Explicit Stop cancels TTS, closes/stops Live session, clears pending audio, and releases focus.
 */
class VoiceOrchestrator(
    context: Context,
    val audioOutputManager: AudioOutputManager,
    private val fallbackVoiceEngine: VoiceEngine,
    toolRegistry: ToolRegistry
) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    val fallbackManager = VoiceFallbackManager()

    @Volatile
    private var sensitiveActionListener: ((toolId: String, args: Map<String, String>, label: String) -> Unit)? = null

    private val skillBridge = NovaLiveSkillBridge(
        toolRegistry = toolRegistry,
        onSensitiveActionRequested = { toolId, args, label ->
            scope.launch {
                sensitiveActionListener?.invoke(toolId, args, label)
            }
        }
    )

    val liveProvider = GeminiLiveProvider(
        context = appContext,
        audioOutputManager = audioOutputManager,
        skillBridge = skillBridge,
        fallbackManager = fallbackManager
    )

    val ttsProvider = GeminiTTSProvider(
        audioOutputManager = audioOutputManager,
        fallbackManager = fallbackManager
    )

    private var activeTtsJob: Job? = null
    private var activeLiveJob: Job? = null

    private val _sessionState = MutableStateFlow<VoiceSessionState>(VoiceSessionState.Idle)
    val sessionState: StateFlow<VoiceSessionState> = _sessionState.asStateFlow()

    private val _activeEngine = MutableStateFlow(ActiveVoiceEngine.NONE)
    val activeEngine: StateFlow<ActiveVoiceEngine> = _activeEngine.asStateFlow()

    private val _activeEngineLabel = MutableStateFlow("Ready")
    val activeEngineLabel: StateFlow<String> = _activeEngineLabel.asStateFlow()

    val liveConnectionState: StateFlow<LiveConnectionState> = liveProvider.connectionState
    val liveTranscripts: SharedFlow<LiveTranscriptEvent> = liveProvider.transcripts
    val isLiveConversationActive: StateFlow<Boolean> = liveProvider.isConversationActive

    /**
     * Unified audio level driving the NOVA orb from whichever engine owns input/output right now.
     */
    val unifiedAudioLevel: StateFlow<Float> = combine(
        audioOutputManager.audioLevel,
        liveProvider.inputAudioLevel,
        fallbackVoiceEngine.audioLevel
    ) { outputLvl, liveInLvl, fallbackLvl ->
        maxOf(outputLvl, liveInLvl, fallbackLvl).coerceIn(0f, 1f)
    }.stateIn(scope, SharingStarted.Eagerly, 0f)

    init {
        // If Android revokes audio focus (e.g., incoming phone call), halt both engines immediately.
        audioOutputManager.setOnFocusLostListener { permanent ->
            if (permanent || liveProvider.isConversationActive.value) {
                stopAll()
            } else {
                ttsProvider.stop()
                fallbackVoiceEngine.stopSpeaking()
            }
        }
    }

    fun setOnSensitiveActionListener(
        listener: ((toolId: String, args: Map<String, String>, label: String) -> Unit)?
    ) {
        sensitiveActionListener = listener
    }

    /**
     * Attempts to start a real-time hands-free bidirectional Gemini Live session.
     * If Live is offline or unavailable, invokes [onFallbackToStandardVoice] so the ViewModel
     * seamlessly continues via the existing STT + Gemini + TTS pipeline.
     */
    fun startLiveConversation(
        settings: NovaSettings,
        connectedAppNames: List<String> = emptyList(),
        onLiveStarted: () -> Unit = {},
        onFallbackToStandardVoice: (reason: String) -> Unit
    ) {
        // Stop any TTS or fallback speech BEFORE starting Live so engines never overlap.
        cancelTtsOnly()
        fallbackVoiceEngine.interrupt()

        if (!isOnline()) {
            val reason = "No internet connection. Switching to standard voice mode."
            _activeEngine.value = ActiveVoiceEngine.DEVICE_TTS
            _sessionState.value = VoiceSessionState.FallbackText(reason, ActiveVoiceEngine.DEVICE_TTS)
            onFallbackToStandardVoice(reason)
            return
        }

        activeLiveJob?.cancel()
        _activeEngine.value = ActiveVoiceEngine.GEMINI_LIVE
        _activeEngineLabel.value = "Connecting Gemini Live..."
        activeLiveJob = scope.launch {
            val result = liveProvider.startConversation(
                settings = settings,
                connectedAppNames = connectedAppNames,
                onStateChanged = { state ->
                    _sessionState.value = state
                    when (state) {
                        is VoiceSessionState.Speaking -> _activeEngineLabel.value = state.label
                        is VoiceSessionState.Listening -> _activeEngineLabel.value = "Gemini Live · Listening"
                        is VoiceSessionState.Connecting -> _activeEngineLabel.value = state.detail
                        is VoiceSessionState.Reconnecting -> _activeEngineLabel.value = "Reconnecting (${state.attempt}/${state.maxAttempts})..."
                        else -> Unit
                    }
                },
                onFatalFailure = { failure ->
                    Log.w(TAG, "Gemini Live fatal failure (${failure.kind}); falling back")
                    _activeEngine.value = ActiveVoiceEngine.NONE
                    _sessionState.value = VoiceSessionState.FallbackText(
                        reason = failure.userMessage,
                        fallbackEngine = if (isOnline() && settings.neuralVoiceEnabled) {
                            ActiveVoiceEngine.GEMINI_TTS
                        } else {
                            ActiveVoiceEngine.DEVICE_TTS
                        }
                    )
                    onFallbackToStandardVoice(failure.userMessage)
                }
            )
            if (result.isSuccess) {
                onLiveStarted()
            }
        }
    }

    /**
     * Routes exact-text speech (long-form reading, announcements, tool summaries, confirmations,
     * message replays) through Gemini TTS (primary: gemini-3.8-flash-tts, fallback:
     * gemini-3.8-flash-lite-tts), with automatic fallback to on-device TTS.
     */
    fun speakExactText(
        text: String,
        wantsBangla: Boolean,
        settings: NovaSettings,
        routeMode: VoiceRouteMode = if (fallbackManager.isLongFormText(text)) {
            VoiceRouteMode.TTS_LONG_FORM
        } else {
            VoiceRouteMode.TTS_EXACT_ANNOUNCEMENT
        },
        onDone: () -> Unit = {},
        onError: (String) -> Unit = {}
    ) {
        val clean = text.trim()
        if (clean.isEmpty()) {
            onDone()
            return
        }

        // Single-owner guarantee: interrupt any active Live audio output before TTS plays.
        if (liveProvider.isConversationActive.value) {
            liveProvider.interruptOutputOnly()
        }
        cancelTtsOnly()
        fallbackVoiceEngine.stopSpeaking()

        val selectedEngine = fallbackManager.selectPrimaryEngine(
            mode = routeMode,
            textLength = clean.length,
            isOnline = isOnline(),
            settings = settings,
            liveAvailable = false
        )

        if (selectedEngine == ActiveVoiceEngine.GEMINI_TTS) {
            _activeEngine.value = ActiveVoiceEngine.GEMINI_TTS
            _sessionState.value = VoiceSessionState.Connecting(ActiveVoiceEngine.GEMINI_TTS, "Generating voice...")
            activeTtsJob = scope.launch {
                val played = try {
                    ttsProvider.synthesizeAndPlay(
                        text = clean,
                        wantsBangla = wantsBangla,
                        settings = settings,
                        isLongForm = routeMode == VoiceRouteMode.TTS_LONG_FORM,
                        onStarted = { label ->
                            _activeEngineLabel.value = label
                            _sessionState.value = VoiceSessionState.Speaking(ActiveVoiceEngine.GEMINI_TTS, label)
                        }
                    )
                } catch (_: CancellationException) {
                    return@launch
                }

                if (played) {
                    // Wait for single AudioOutputManager stream to finish draining naturally
                    awaitAudioOutputDrain()
                    if (_activeEngine.value == ActiveVoiceEngine.GEMINI_TTS) {
                        _activeEngine.value = ActiveVoiceEngine.NONE
                        _sessionState.value = VoiceSessionState.Idle
                    }
                    onDone()
                } else {
                    playWithDeviceFallback(clean, wantsBangla, settings, onDone, onError)
                }
            }
        } else {
            playWithDeviceFallback(clean, wantsBangla, settings, onDone, onError)
        }
    }

    private suspend fun awaitAudioOutputDrain() {
        if (!audioOutputManager.isPlaying.value) return
        audioOutputManager.isPlaying.collect { playing ->
            if (!playing) throw DrainCompleteSignal()
        }
    }

    private fun playWithDeviceFallback(
        text: String,
        wantsBangla: Boolean,
        settings: NovaSettings,
        onDone: () -> Unit,
        onError: (String) -> Unit
    ) {
        _activeEngine.value = ActiveVoiceEngine.DEVICE_TTS
        _activeEngineLabel.value = "Device TTS Fallback"
        _sessionState.value = VoiceSessionState.Speaking(ActiveVoiceEngine.DEVICE_TTS, "Device TTS")
        // Force on-device path here so we never double-attempt Gemini TTS.
        fallbackVoiceEngine.speak(
            text = text,
            detectedLanguage = if (wantsBangla) "bn" else "en",
            settings = settings.copy(neuralVoiceEnabled = false),
            onDone = {
                if (_activeEngine.value == ActiveVoiceEngine.DEVICE_TTS) {
                    _activeEngine.value = ActiveVoiceEngine.NONE
                    _sessionState.value = VoiceSessionState.Idle
                }
                onDone()
            },
            onError = { err ->
                if (_activeEngine.value == ActiveVoiceEngine.DEVICE_TTS) {
                    _activeEngine.value = ActiveVoiceEngine.NONE
                    _sessionState.value = VoiceSessionState.Error(err, retryable = true)
                }
                onError(err)
            }
        )
    }

    /**
     * Explicit global Stop handler:
     * - Cancels current TTS synthesis & playback
     * - Stops/closes active Live conversation session
     * - Clears pending audio queue
     * - Releases Android audio focus
     */
    fun stopAll() {
        cancelTtsOnly()
        activeLiveJob?.cancel()
        activeLiveJob = null
        liveProvider.stopSessionAsync()
        audioOutputManager.stopAndClear(releaseFocus = true)
        fallbackVoiceEngine.interrupt()
        _activeEngine.value = ActiveVoiceEngine.NONE
        _activeEngineLabel.value = "Stopped"
        _sessionState.value = VoiceSessionState.Idle
    }

    private fun cancelTtsOnly() {
        activeTtsJob?.cancel()
        activeTtsJob = null
        ttsProvider.stop()
    }

    fun onAppBackgrounded() {
        liveProvider.onAppBackgrounded()
    }

    fun onAppForegrounded() {
        liveProvider.onAppForegrounded()
    }

    private fun isOnline(): Boolean {
        return try {
            val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            val net = cm.activeNetwork ?: return false
            val caps = cm.getNetworkCapabilities(net) ?: return false
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        } catch (_: Exception) {
            false
        }
    }

    fun release() {
        stopAll()
        liveProvider.release()
        audioOutputManager.release()
        scope.cancel()
    }

    private class DrainCompleteSignal : CancellationException()
}
