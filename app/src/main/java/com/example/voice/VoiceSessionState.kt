package com.example.voice

/**
 * High-level active audio engine currently owning speech output or conversation.
 * Guarantees at most one engine produces audio at any point in time.
 */
enum class ActiveVoiceEngine(val displayLabel: String) {
    NONE("Idle"),
    GEMINI_LIVE("Gemini Live"),
    GEMINI_TTS("Gemini TTS"),
    DEVICE_TTS("Device TTS")
}

/**
 * Routing intent evaluated by [VoiceFallbackManager].
 */
enum class VoiceRouteMode {
    LIVE_CONVERSATION,
    LIVE_FOLLOW_UP,
    TTS_LONG_FORM,
    TTS_EXACT_ANNOUNCEMENT,
    CONFIRMATION_LISTEN
}

/**
 * Connection lifecycle of the persistent Gemini Live WebSocket session.
 */
enum class LiveConnectionState {
    DISCONNECTED,
    CONNECTING,
    CONNECTED,
    RECONNECTING,
    FAILED
}

/**
 * Sealed representation of the dual-engine voice orchestrator state.
 */
sealed class VoiceSessionState {
    data object Idle : VoiceSessionState()

    data class Connecting(
        val engine: ActiveVoiceEngine,
        val detail: String = "Connecting..."
    ) : VoiceSessionState()

    data class Listening(
        val engine: ActiveVoiceEngine,
        val partialTranscript: String = ""
    ) : VoiceSessionState()

    data class Thinking(
        val engine: ActiveVoiceEngine,
        val detail: String = "Thinking..."
    ) : VoiceSessionState()

    data class Speaking(
        val engine: ActiveVoiceEngine,
        val label: String = engine.displayLabel
    ) : VoiceSessionState()

    data object Interrupted : VoiceSessionState()

    data class Reconnecting(
        val attempt: Int,
        val maxAttempts: Int
    ) : VoiceSessionState()

    data class FallbackText(
        val reason: String,
        val fallbackEngine: ActiveVoiceEngine
    ) : VoiceSessionState()

    data class Error(
        val message: String,
        val retryable: Boolean
    ) : VoiceSessionState()
}

/**
 * Categorized failure reasons for retry/fallback decisions.
 */
enum class VoiceErrorKind {
    NON_RETRYABLE_AUTH,
    MODEL_UNAVAILABLE,
    PERMISSION_DENIED,
    OFFLINE,
    TRANSIENT_NETWORK,
    TIMEOUT,
    EMPTY_AUDIO,
    UNKNOWN
}

data class VoiceFailureClassification(
    val kind: VoiceErrorKind,
    val retryable: Boolean,
    val userMessage: String
)

data class LiveTranscriptEvent(
    val inputText: String? = null,
    val outputText: String? = null,
    val turnComplete: Boolean = false,
    val interrupted: Boolean = false
)
