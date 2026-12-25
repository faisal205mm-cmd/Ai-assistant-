package com.example.voice

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.util.Log
import androidx.core.content.ContextCompat
import com.example.domain.model.NovaSettings
import com.google.firebase.ai.type.InlineData
import com.google.firebase.ai.type.InlineDataPart
import com.google.firebase.ai.type.LiveServerContent
import com.google.firebase.ai.type.LiveServerGoAway
import com.google.firebase.ai.type.LiveServerSetupComplete
import com.google.firebase.ai.type.LiveServerToolCall
import com.google.firebase.ai.type.LiveServerToolCallCancellation
import com.google.firebase.ai.type.LiveSession
import com.google.firebase.ai.type.PublicPreviewAPI
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

private const val TAG = "GeminiLiveProvider"
private const val INPUT_MIME = "audio/pcm;rate=16000"

/**
 * Independent Gemini Live real-time bidirectional voice provider.
 * Captures 16kHz PCM16 mono audio via [AudioRecord], streams it over Firebase AI Logic's
 * [LiveSession], routes all returned PCM audio strictly into the shared [AudioOutputManager],
 * and executes validated NOVA skills via [NovaLiveSkillBridge].
 */
@OptIn(PublicPreviewAPI::class)
class GeminiLiveProvider(
    private val context: Context,
    private val audioOutputManager: AudioOutputManager,
    private val skillBridge: NovaLiveSkillBridge,
    private val fallbackManager: VoiceFallbackManager
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val sessionManager = LiveSessionManager(fallbackManager)
    private val micRunning = AtomicBoolean(false)

    private var receiveJob: Job? = null
    private var captureJob: Job? = null

    @Volatile
    private var audioRecord: AudioRecord? = null

    @Volatile
    private var currentPlaybackGen: Long = 0L

    @Volatile
    private var activeSettings: NovaSettings = NovaSettings()

    @Volatile
    private var activeConnectedApps: List<String> = emptyList()

    @Volatile
    private var reconnectAttempts: Int = 0

    @Volatile
    private var userRequestedStop: Boolean = false

    val connectionState: StateFlow<LiveConnectionState> = sessionManager.connectionState

    private val _isConversationActive = MutableStateFlow(false)
    val isConversationActive: StateFlow<Boolean> = _isConversationActive.asStateFlow()

    private val _inputAudioLevel = MutableStateFlow(0f)
    val inputAudioLevel: StateFlow<Float> = _inputAudioLevel.asStateFlow()

    private val _transcripts = MutableSharedFlow<LiveTranscriptEvent>(extraBufferCapacity = 32)
    val transcripts: SharedFlow<LiveTranscriptEvent> = _transcripts.asSharedFlow()

    private val _activeModelLabel = MutableStateFlow("")
    val activeModelLabel: StateFlow<String> = _activeModelLabel.asStateFlow()

    fun hasRecordPermission(): Boolean {
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
    }

    /**
     * Starts or resumes a real-time hands-free bidirectional Gemini Live session.
     * Calls [onFatalFailure] if connection fails non-retryably or retries are exhausted so
     * [VoiceOrchestrator] can smoothly switch to TTS/STT fallback.
     */
    suspend fun startConversation(
        settings: NovaSettings,
        connectedAppNames: List<String> = emptyList(),
        onStateChanged: (VoiceSessionState) -> Unit = {},
        onFatalFailure: (VoiceFailureClassification) -> Unit = {}
    ): Result<Unit> {
        if (!hasRecordPermission()) {
            val classified = VoiceFailureClassification(
                kind = VoiceErrorKind.PERMISSION_DENIED,
                retryable = false,
                userMessage = "Microphone permission is required for Gemini Live."
            )
            onFatalFailure(classified)
            return Result.failure(SecurityException(classified.userMessage))
        }

        userRequestedStop = false
        activeSettings = settings
        activeConnectedApps = connectedAppNames
        reconnectAttempts = 0

        onStateChanged(VoiceSessionState.Connecting(ActiveVoiceEngine.GEMINI_LIVE, "Connecting Gemini Live..."))
        val connectResult = sessionManager.ensureConnected(
            settings = settings,
            tools = skillBridge.buildDeclaredTools(),
            connectedAppNames = connectedAppNames
        )

        return connectResult.fold(
            onSuccess = { session ->
                _isConversationActive.value = true
                _activeModelLabel.value = "${sessionManager.connectedModelName} · ${sessionManager.connectedVoiceName}"
                currentPlaybackGen = audioOutputManager.beginStream(
                    owner = ActiveVoiceEngine.GEMINI_LIVE,
                    sampleRate = TTSVoiceConfig.LIVE_OUTPUT_SAMPLE_RATE,
                    forConversation = true,
                    preferSpeakerWhenNoBluetooth = !audioOutputManager.isBluetoothConnected()
                )
                startReceivingLoop(session, onStateChanged, onFatalFailure)
                startMicCaptureLoop(session, onFatalFailure)
                onStateChanged(VoiceSessionState.Listening(ActiveVoiceEngine.GEMINI_LIVE))
                Result.success(Unit)
            },
            onFailure = { err ->
                _isConversationActive.value = false
                val classified = fallbackManager.classifyFailure(err)
                onFatalFailure(classified)
                Result.failure(err)
            }
        )
    }

    /**
     * Sends a real-time text follow-up into the active Live session if connected.
     */
    suspend fun sendFollowUpText(text: String): Boolean {
        val clean = text.trim()
        if (clean.isEmpty()) return false
        val session = sessionManager.currentSessionOrNull() ?: return false
        return try {
            currentPlaybackGen = audioOutputManager.beginStream(
                owner = ActiveVoiceEngine.GEMINI_LIVE,
                sampleRate = TTSVoiceConfig.LIVE_OUTPUT_SAMPLE_RATE,
                forConversation = true,
                preferSpeakerWhenNoBluetooth = !audioOutputManager.isBluetoothConnected()
            )
            session.send(clean, turnComplete = true)
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Failed sending follow-up text to Live session", e)
            false
        }
    }

    /**
     * Interrupts current model output audio immediately without tearing down the session.
     */
    fun interruptOutputOnly() {
        audioOutputManager.stopAndClear(releaseFocus = false)
        currentPlaybackGen = 0L
    }

    /**
     * Stops microphone capture, clears audio playback, and closes the Live session cleanly.
     */
    suspend fun stopSession() {
        userRequestedStop = true
        _isConversationActive.value = false
        stopMicCapture()
        receiveJob?.cancel()
        receiveJob = null
        currentPlaybackGen = 0L
        audioOutputManager.stopAndClear(releaseFocus = true)
        sessionManager.close()
        _activeModelLabel.value = ""
    }

    fun stopSessionAsync() {
        userRequestedStop = true
        _isConversationActive.value = false
        stopMicCapture()
        receiveJob?.cancel()
        receiveJob = null
        currentPlaybackGen = 0L
        audioOutputManager.stopAndClear(releaseFocus = true)
        _activeModelLabel.value = ""
        scope.launch {
            sessionManager.close()
        }
    }

    fun onAppBackgrounded() {
        if (_isConversationActive.value) {
            stopSessionAsync()
        }
    }

    fun onAppForegrounded() {
        // Explicit user tap or wake word restarts the mic cleanly so background privacy is respected.
    }

    private fun startReceivingLoop(
        session: LiveSession,
        onStateChanged: (VoiceSessionState) -> Unit,
        onFatalFailure: (VoiceFailureClassification) -> Unit
    ) {
        receiveJob?.cancel()
        receiveJob = scope.launch {
            try {
                session.receive().collect { message ->
                    if (userRequestedStop) return@collect
                    when (message) {
                        is LiveServerSetupComplete -> {
                            reconnectAttempts = 0
                            onStateChanged(VoiceSessionState.Listening(ActiveVoiceEngine.GEMINI_LIVE))
                        }
                        is LiveServerContent -> {
                            if (message.interrupted) {
                                audioOutputManager.stopAndClear(releaseFocus = false)
                                currentPlaybackGen = 0L
                                _transcripts.tryEmit(LiveTranscriptEvent(interrupted = true))
                                onStateChanged(VoiceSessionState.Interrupted)
                                return@collect
                            }

                            val inText = message.inputTranscription?.text?.takeIf { it.isNotBlank() }
                            val outText = message.outputTranscription?.text?.takeIf { it.isNotBlank() }
                            if (inText != null || outText != null || message.turnComplete) {
                                _transcripts.tryEmit(
                                    LiveTranscriptEvent(
                                        inputText = inText,
                                        outputText = outText,
                                        turnComplete = message.turnComplete
                                    )
                                )
                            }

                            val audioParts = message.content?.parts
                                ?.filterIsInstance<InlineDataPart>()
                                ?.filter { !it.isThought && it.inlineData.isNotEmpty() }
                                .orEmpty()

                            if (audioParts.isNotEmpty()) {
                                if (currentPlaybackGen == 0L || !audioOutputManager.isCurrentGeneration(currentPlaybackGen)) {
                                    currentPlaybackGen = audioOutputManager.beginStream(
                                        owner = ActiveVoiceEngine.GEMINI_LIVE,
                                        sampleRate = GeminiAudioParser.parseSampleRate(audioParts.first().mimeType),
                                        forConversation = true,
                                        preferSpeakerWhenNoBluetooth = !audioOutputManager.isBluetoothConnected()
                                    )
                                }
                                onStateChanged(
                                    VoiceSessionState.Speaking(
                                        ActiveVoiceEngine.GEMINI_LIVE,
                                        "Gemini Live · ${sessionManager.connectedVoiceName}"
                                    )
                                )
                                for (part in audioParts) {
                                    audioOutputManager.enqueueAudioChunk(currentPlaybackGen, part.inlineData, part.mimeType)
                                }
                            }

                            if (message.turnComplete) {
                                onStateChanged(VoiceSessionState.Listening(ActiveVoiceEngine.GEMINI_LIVE))
                            }
                        }
                        is LiveServerToolCall -> {
                            onStateChanged(VoiceSessionState.Thinking(ActiveVoiceEngine.GEMINI_LIVE, "Running NOVA skill..."))
                            val responses = message.functionCalls.map { call ->
                                skillBridge.handleFunctionCall(call, activeSettings.confirmSensitiveActions)
                            }
                            runCatching { session.sendFunctionResponse(responses) }
                                .onFailure { err -> Log.w(TAG, "Failed sending function response", err) }
                        }
                        is LiveServerToolCallCancellation -> {
                            Log.d(TAG, "Live tool call cancelled by server")
                        }
                        is LiveServerGoAway -> {
                            Log.i(TAG, "Gemini Live GoAway received (timeLeft=${message.timeLeft}); reconnecting")
                            handleReconnect(onStateChanged, onFatalFailure, IllegalStateException("Session expiring"))
                            return@collect
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                if (!userRequestedStop) {
                    Log.w(TAG, "Gemini Live receive stream ended: ${e.javaClass.simpleName}")
                    handleReconnect(onStateChanged, onFatalFailure, e)
                }
            }
        }
    }

    private suspend fun handleReconnect(
        onStateChanged: (VoiceSessionState) -> Unit,
        onFatalFailure: (VoiceFailureClassification) -> Unit,
        error: Throwable
    ) {
        if (userRequestedStop) return
        val classified = fallbackManager.classifyFailure(error)
        if (!fallbackManager.shouldReconnect(classified, reconnectAttempts)) {
            stopSession()
            onFatalFailure(classified)
            return
        }
        reconnectAttempts += 1
        stopMicCapture()
        onStateChanged(VoiceSessionState.Reconnecting(reconnectAttempts, TTSVoiceConfig.LIVE_MAX_RECONNECT_ATTEMPTS))
        val reconnected = sessionManager.reconnect(
            settings = activeSettings,
            tools = skillBridge.buildDeclaredTools(),
            connectedAppNames = activeConnectedApps,
            attempt = reconnectAttempts
        )
        reconnected.onSuccess { newSession ->
            if (userRequestedStop) {
                sessionManager.close()
                return
            }
            _activeModelLabel.value = "${sessionManager.connectedModelName} · ${sessionManager.connectedVoiceName}"
            currentPlaybackGen = audioOutputManager.beginStream(
                owner = ActiveVoiceEngine.GEMINI_LIVE,
                sampleRate = TTSVoiceConfig.LIVE_OUTPUT_SAMPLE_RATE,
                forConversation = true,
                preferSpeakerWhenNoBluetooth = !audioOutputManager.isBluetoothConnected()
            )
            startReceivingLoop(newSession, onStateChanged, onFatalFailure)
            startMicCaptureLoop(newSession, onFatalFailure)
            onStateChanged(VoiceSessionState.Listening(ActiveVoiceEngine.GEMINI_LIVE))
        }.onFailure { err ->
            val nextClassified = fallbackManager.classifyFailure(err)
            if (fallbackManager.shouldReconnect(nextClassified, reconnectAttempts)) {
                handleReconnect(onStateChanged, onFatalFailure, err)
            } else {
                stopSession()
                onFatalFailure(nextClassified)
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun startMicCaptureLoop(
        session: LiveSession,
        onFatalFailure: (VoiceFailureClassification) -> Unit
    ) {
        stopMicCapture()
        if (!hasRecordPermission()) {
            onFatalFailure(
                VoiceFailureClassification(
                    kind = VoiceErrorKind.PERMISSION_DENIED,
                    retryable = false,
                    userMessage = "Microphone permission is required."
                )
            )
            return
        }

        micRunning.set(true)
        captureJob = scope.launch {
            val sampleRate = TTSVoiceConfig.LIVE_INPUT_SAMPLE_RATE
            val minBuf = AudioRecord.getMinBufferSize(
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(3200)
            val chunkBytes = (sampleRate / 10) * 2 // 100ms low-latency frames (3200 bytes)
            val record = try {
                AudioRecord(
                    MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                    sampleRate,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    maxOf(minBuf, chunkBytes * 2)
                )
            } catch (e: Exception) {
                Log.e(TAG, "Unable to initialize AudioRecord", e)
                micRunning.set(false)
                onFatalFailure(fallbackManager.classifyFailure(e))
                return@launch
            }

            if (record.state != AudioRecord.STATE_INITIALIZED) {
                runCatching { record.release() }
                micRunning.set(false)
                onFatalFailure(
                    VoiceFailureClassification(
                        kind = VoiceErrorKind.UNKNOWN,
                        retryable = false,
                        userMessage = "Audio input hardware failed to initialize."
                    )
                )
                return@launch
            }

            audioRecord = record
            val buffer = ByteArray(chunkBytes)
            try {
                record.startRecording()
                while (isActive && micRunning.get() && !userRequestedStop) {
                    val read = record.read(buffer, 0, buffer.size)
                    if (read > 0) {
                        val level = GeminiAudioParser.computePcm16RmsLevel(buffer, 0, read)
                        _inputAudioLevel.value = level
                        val payload = if (read == buffer.size) buffer.copyOf() else buffer.copyOf(read)
                        runCatching {
                            session.sendAudioRealtime(InlineData(payload, INPUT_MIME))
                        }.onFailure { err ->
                            Log.w(TAG, "sendAudioRealtime failed: ${err.javaClass.simpleName}")
                            break
                        }
                    } else if (read < 0) {
                        Log.w(TAG, "AudioRecord.read returned error $read")
                        break
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Mic capture loop stopped: ${e.javaClass.simpleName}")
            } finally {
                _inputAudioLevel.value = 0f
                runCatching {
                    record.stop()
                }
                runCatching {
                    record.release()
                }
                if (audioRecord === record) audioRecord = null
                micRunning.set(false)
            }
        }
    }

    private fun stopMicCapture() {
        micRunning.set(false)
        captureJob?.cancel()
        captureJob = null
        val rec = audioRecord
        audioRecord = null
        rec?.let {
            runCatching { it.stop() }
            runCatching { it.release() }
        }
        _inputAudioLevel.value = 0f
    }

    fun release() {
        stopSessionAsync()
        scope.cancel()
    }
}
