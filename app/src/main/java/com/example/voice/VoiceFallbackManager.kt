package com.example.voice

import com.example.domain.model.NovaSettings
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.TimeoutException
import kotlin.math.min

/**
 * Pure routing, failure-classification, and backoff policy manager for the dual-engine
 * voice architecture (Gemini Live + Gemini TTS + Device TTS fallback).
 */
class VoiceFallbackManager {

    /**
     * Selects the primary engine for a request based on the master routing policy:
     * 1. Normal hands-free conversation -> Gemini Live
     * 2. Real-time follow-up conversation -> Gemini Live
     * 3. Long-form reading -> Gemini TTS
     * 4. Exact-text announcements -> Gemini TTS
     * 5. Offline / Live unavailable -> Gemini TTS (online) -> Device TTS
     */
    fun selectPrimaryEngine(
        mode: VoiceRouteMode,
        textLength: Int,
        isOnline: Boolean,
        settings: NovaSettings,
        liveAvailable: Boolean = true
    ): ActiveVoiceEngine {
        return when (mode) {
            VoiceRouteMode.LIVE_CONVERSATION,
            VoiceRouteMode.LIVE_FOLLOW_UP -> {
                when {
                    isOnline && liveAvailable -> ActiveVoiceEngine.GEMINI_LIVE
                    isOnline && settings.neuralVoiceEnabled -> ActiveVoiceEngine.GEMINI_TTS
                    else -> ActiveVoiceEngine.DEVICE_TTS
                }
            }
            VoiceRouteMode.TTS_LONG_FORM,
            VoiceRouteMode.TTS_EXACT_ANNOUNCEMENT -> {
                when {
                    isOnline && settings.neuralVoiceEnabled -> ActiveVoiceEngine.GEMINI_TTS
                    else -> ActiveVoiceEngine.DEVICE_TTS
                }
            }
            VoiceRouteMode.CONFIRMATION_LISTEN -> {
                // Exact spoken confirmations stay deterministic via TTS; listen via STT/Live cleanly.
                if (isOnline && settings.neuralVoiceEnabled) ActiveVoiceEngine.GEMINI_TTS
                else ActiveVoiceEngine.DEVICE_TTS
            }
        }
    }

    /**
     * Returns true when text should be classified as long-form narration and routed to Gemini TTS.
     */
    fun isLongFormText(text: String): Boolean {
        val trimmed = text.trim()
        return trimmed.length >= TTSVoiceConfig.LONG_FORM_CHAR_THRESHOLD ||
            trimmed.count { it == '\n' } >= 4
    }

    /**
     * Selects the next fallback engine after [failedEngine] encounters an error.
     */
    fun nextFallbackAfter(
        failedEngine: ActiveVoiceEngine,
        isOnline: Boolean,
        neuralVoiceEnabled: Boolean
    ): ActiveVoiceEngine {
        return when (failedEngine) {
            ActiveVoiceEngine.GEMINI_LIVE -> when {
                isOnline && neuralVoiceEnabled -> ActiveVoiceEngine.GEMINI_TTS
                else -> ActiveVoiceEngine.DEVICE_TTS
            }
            ActiveVoiceEngine.GEMINI_TTS -> ActiveVoiceEngine.DEVICE_TTS
            ActiveVoiceEngine.DEVICE_TTS -> ActiveVoiceEngine.NONE
            ActiveVoiceEngine.NONE -> ActiveVoiceEngine.NONE
        }
    }

    /**
     * Classifies an exception without exposing sensitive tokens or internal stack traces.
     */
    fun classifyFailure(error: Throwable): VoiceFailureClassification {
        val msg = error.message.orEmpty().lowercase()
        return when {
            error is SecurityException || "permission" in msg || "record_audio" in msg -> {
                VoiceFailureClassification(
                    kind = VoiceErrorKind.PERMISSION_DENIED,
                    retryable = false,
                    userMessage = "Microphone permission is required for live voice conversation."
                )
            }
            "app check" in msg || "403" in msg || "401" in msg || "unauthenticated" in msg ||
                "permission_denied" in msg || "api key not valid" in msg || "400" in msg -> {
                VoiceFailureClassification(
                    kind = VoiceErrorKind.NON_RETRYABLE_AUTH,
                    retryable = false,
                    userMessage = "Voice service authentication failed. Switching to standard voice mode."
                )
            }
            "404" in msg || "not found" in msg || "not supported" in msg || "unsupported model" in msg -> {
                VoiceFailureClassification(
                    kind = VoiceErrorKind.MODEL_UNAVAILABLE,
                    retryable = false,
                    userMessage = "Selected voice model is unavailable right now. Using fallback voice."
                )
            }
            error is UnknownHostException || "unable to resolve host" in msg || "no internet" in msg -> {
                VoiceFailureClassification(
                    kind = VoiceErrorKind.OFFLINE,
                    retryable = false,
                    userMessage = "No internet connection. Using on-device voice fallback."
                )
            }
            error is SocketTimeoutException || error is TimeoutException || "timeout" in msg -> {
                VoiceFailureClassification(
                    kind = VoiceErrorKind.TIMEOUT,
                    retryable = true,
                    userMessage = "Voice connection timed out. Retrying..."
                )
            }
            error is IOException || "websocket" in msg || "connection" in msg ||
                "reset" in msg || "429" in msg || "503" in msg || "unavailable" in msg -> {
                VoiceFailureClassification(
                    kind = VoiceErrorKind.TRANSIENT_NETWORK,
                    retryable = true,
                    userMessage = "Voice connection interrupted. Reconnecting..."
                )
            }
            else -> {
                VoiceFailureClassification(
                    kind = VoiceErrorKind.UNKNOWN,
                    retryable = false,
                    userMessage = "Voice stream unavailable. Switching to fallback mode."
                )
            }
        }
    }

    /**
     * Bounded exponential backoff delay for transient Live reconnect attempts.
     */
    fun computeBackoffMs(attempt: Int, baseDelayMs: Long = 800L, maxDelayMs: Long = 6_000L): Long {
        val safeAttempt = attempt.coerceAtLeast(1)
        val multiplier = 1L shl min(safeAttempt - 1, 4)
        return min(baseDelayMs * multiplier, maxDelayMs)
    }

    fun shouldReconnect(classification: VoiceFailureClassification, attempt: Int, maxAttempts: Int = TTSVoiceConfig.LIVE_MAX_RECONNECT_ATTEMPTS): Boolean {
        return classification.retryable && attempt < maxAttempts
    }
}
