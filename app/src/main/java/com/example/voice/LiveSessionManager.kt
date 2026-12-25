package com.example.voice

import android.util.Log
import com.example.domain.model.LanguageMode
import com.example.domain.model.NovaSettings
import com.google.firebase.Firebase
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.AudioTranscriptionConfig
import com.google.firebase.ai.type.Content
import com.google.firebase.ai.type.LiveSession
import com.google.firebase.ai.type.PublicPreviewAPI
import com.google.firebase.ai.type.ResponseModality
import com.google.firebase.ai.type.SpeechConfig
import com.google.firebase.ai.type.Tool
import com.google.firebase.ai.type.Voice
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.liveGenerationConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout

private const val TAG = "LiveSessionManager"

/**
 * Owns the persistent Firebase AI Logic Gemini Live session lifecycle:
 * connect timeout, model fallback (gemini-4-live -> gemini-3.8-live on MODEL_UNAVAILABLE),
 * bounded exponential-backoff reconnect, and safe cleanup.
 */
@OptIn(PublicPreviewAPI::class)
class LiveSessionManager(
    private val fallbackManager: VoiceFallbackManager
) {
    private val mutex = Mutex()

    @Volatile
    private var currentSession: LiveSession? = null

    @Volatile
    private var activeModelName: String = TTSVoiceConfig.LIVE_PRIMARY_MODEL

    @Volatile
    private var activeVoiceName: String = TTSVoiceConfig.LIVE_DEFAULT_VOICE

    @Volatile
    private var lastLanguageMode: LanguageMode? = null

    private val _connectionState = MutableStateFlow(LiveConnectionState.DISCONNECTED)
    val connectionState: StateFlow<LiveConnectionState> = _connectionState.asStateFlow()

    val connectedModelName: String get() = activeModelName
    val connectedVoiceName: String get() = activeVoiceName

    fun isConnected(): Boolean {
        val s = currentSession ?: return false
        return runCatching { !s.isClosed() }.getOrDefault(false)
    }

    /**
     * Returns an existing open session if voice/language match, or opens a fresh one.
     * Falls back from gemini-4-live to gemini-3.8-live ONLY when the primary model is unavailable.
     */
    suspend fun ensureConnected(
        settings: NovaSettings,
        tools: List<Tool>,
        connectedAppNames: List<String> = emptyList()
    ): Result<LiveSession> = mutex.withLock {
        val desiredVoice = TTSVoiceConfig.resolveLiveVoiceName(settings, activeModelName)
        if (isConnected() && desiredVoice == activeVoiceName && lastLanguageMode == settings.languageMode) {
            return@withLock Result.success(currentSession!!)
        }

        closeInternalLocked()
        _connectionState.value = LiveConnectionState.CONNECTING

        val modelsToTry = listOf(
            TTSVoiceConfig.LIVE_PRIMARY_MODEL,
            TTSVoiceConfig.LIVE_FALLBACK_MODEL
        )
        var lastError: Throwable? = null

        for (modelName in modelsToTry) {
            val voiceName = TTSVoiceConfig.resolveLiveVoiceName(settings, modelName)
            val result = attemptConnect(modelName, voiceName, settings.languageMode, tools, connectedAppNames)
            result.onSuccess { session ->
                currentSession = session
                activeModelName = modelName
                activeVoiceName = voiceName
                lastLanguageMode = settings.languageMode
                _connectionState.value = LiveConnectionState.CONNECTED
                Log.i(TAG, "Gemini Live connected (model=$modelName, voice=$voiceName)")
                return@withLock Result.success(session)
            }.onFailure { err ->
                lastError = err
                val classified = fallbackManager.classifyFailure(err)
                Log.w(TAG, "Live connect failed for $modelName (${classified.kind})")
                // Do not fall back to another model on auth/App Check/permission/offline errors
                if (classified.kind != VoiceErrorKind.MODEL_UNAVAILABLE && modelName == TTSVoiceConfig.LIVE_PRIMARY_MODEL) {
                    _connectionState.value = LiveConnectionState.FAILED
                    return@withLock Result.failure(err)
                }
            }
        }

        _connectionState.value = LiveConnectionState.FAILED
        Result.failure(lastError ?: IllegalStateException("Unable to connect to Gemini Live."))
    }

    /**
     * Reconnects after a transient drop or GoAway signal with bounded exponential backoff.
     */
    suspend fun reconnect(
        settings: NovaSettings,
        tools: List<Tool>,
        connectedAppNames: List<String> = emptyList(),
        attempt: Int
    ): Result<LiveSession> {
        val backoff = fallbackManager.computeBackoffMs(attempt)
        _connectionState.value = LiveConnectionState.RECONNECTING
        delay(backoff)
        return ensureConnected(settings, tools, connectedAppNames)
    }

    private suspend fun attemptConnect(
        modelName: String,
        voiceName: String,
        languageMode: LanguageMode,
        tools: List<Tool>,
        connectedAppNames: List<String>
    ): Result<LiveSession> {
        return try {
            val systemInstruction: Content = content {
                text(TTSVoiceConfig.buildLiveSystemInstruction(languageMode, connectedAppNames))
            }
            val config = liveGenerationConfig {
                responseModality = ResponseModality.AUDIO
                speechConfig = SpeechConfig(voice = Voice(voiceName))
                inputAudioTranscription = AudioTranscriptionConfig()
                outputAudioTranscription = AudioTranscriptionConfig()
            }
            val liveModel = Firebase.ai.liveModel(
                modelName = modelName,
                generationConfig = config,
                tools = tools,
                systemInstruction = systemInstruction
            )
            val session = withTimeout(TTSVoiceConfig.LIVE_CONNECT_TIMEOUT_MS) {
                liveModel.connect()
            }
            Result.success(session)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            Result.failure(e)
        }
    }

    fun currentSessionOrNull(): LiveSession? = currentSession?.takeIf {
        runCatching { !it.isClosed() }.getOrDefault(false)
    }

    suspend fun close() = mutex.withLock {
        closeInternalLocked()
    }

    private suspend fun closeInternalLocked() {
        val session = currentSession
        currentSession = null
        lastLanguageMode = null
        if (session != null) {
            runCatching { session.stopReceiving() }
            runCatching { session.close() }
        }
        _connectionState.value = LiveConnectionState.DISCONNECTED
    }
}
