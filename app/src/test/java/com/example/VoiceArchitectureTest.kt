package com.example

import com.example.domain.engine.LanguageDetector
import com.example.domain.model.LanguageMode
import com.example.domain.model.NovaSettings
import com.example.domain.model.VoiceGender
import com.example.domain.model.VoiceStyle
import com.example.voice.ActiveVoiceEngine
import com.example.voice.LiveSkillValidator
import com.example.voice.PlaybackGenerationGuard
import com.example.voice.SkillValidationResult
import com.example.voice.TTSVoiceConfig
import com.example.voice.VoiceErrorKind
import com.example.voice.VoiceFallbackManager
import com.example.voice.VoiceRouteMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.SocketTimeoutException
import java.net.UnknownHostException

class VoiceArchitectureTest {

    private val fallback = VoiceFallbackManager()

    @Test
    fun routingRules_routeHandsFreeAndFollowUpToLiveAndLongFormToTts() {
        val settings = NovaSettings(neuralVoiceEnabled = true)

        // 1. Hands-free conversation -> Gemini Live
        assertEquals(
            ActiveVoiceEngine.GEMINI_LIVE,
            fallback.selectPrimaryEngine(VoiceRouteMode.LIVE_CONVERSATION, 12, isOnline = true, settings = settings, liveAvailable = true)
        )
        // 2. Real-time follow-up -> Gemini Live
        assertEquals(
            ActiveVoiceEngine.GEMINI_LIVE,
            fallback.selectPrimaryEngine(VoiceRouteMode.LIVE_FOLLOW_UP, 20, isOnline = true, settings = settings, liveAvailable = true)
        )
        // 3. Long-form reading -> Gemini TTS
        assertEquals(
            ActiveVoiceEngine.GEMINI_TTS,
            fallback.selectPrimaryEngine(VoiceRouteMode.TTS_LONG_FORM, 500, isOnline = true, settings = settings, liveAvailable = true)
        )
        // 4. Exact-text announcements -> Gemini TTS
        assertEquals(
            ActiveVoiceEngine.GEMINI_TTS,
            fallback.selectPrimaryEngine(VoiceRouteMode.TTS_EXACT_ANNOUNCEMENT, 40, isOnline = true, settings = settings, liveAvailable = true)
        )
        // 5. Live failure while online -> Gemini TTS
        assertEquals(
            ActiveVoiceEngine.GEMINI_TTS,
            fallback.selectPrimaryEngine(VoiceRouteMode.LIVE_CONVERSATION, 12, isOnline = true, settings = settings, liveAvailable = false)
        )
        // Offline -> Device TTS
        assertEquals(
            ActiveVoiceEngine.DEVICE_TTS,
            fallback.selectPrimaryEngine(VoiceRouteMode.LIVE_CONVERSATION, 12, isOnline = false, settings = settings, liveAvailable = true)
        )
        assertEquals(
            ActiveVoiceEngine.DEVICE_TTS,
            fallback.selectPrimaryEngine(VoiceRouteMode.TTS_LONG_FORM, 400, isOnline = false, settings = settings)
        )
        // Fallback chain order
        assertEquals(ActiveVoiceEngine.GEMINI_TTS, fallback.nextFallbackAfter(ActiveVoiceEngine.GEMINI_LIVE, isOnline = true, neuralVoiceEnabled = true))
        assertEquals(ActiveVoiceEngine.DEVICE_TTS, fallback.nextFallbackAfter(ActiveVoiceEngine.GEMINI_LIVE, isOnline = false, neuralVoiceEnabled = true))
        assertEquals(ActiveVoiceEngine.DEVICE_TTS, fallback.nextFallbackAfter(ActiveVoiceEngine.GEMINI_TTS, isOnline = true, neuralVoiceEnabled = true))
    }

    @Test
    fun longFormDetection_flagsLongRepliesAndMultiParagraphText() {
        assertFalse(fallback.isLongFormText("Short reply."))
        assertTrue(fallback.isLongFormText("a".repeat(TTSVoiceConfig.LONG_FORM_CHAR_THRESHOLD)))
        assertTrue(fallback.isLongFormText("Line 1\nLine 2\nLine 3\nLine 4\nLine 5"))
    }

    @Test
    fun failureClassification_distinguishesAuthOfflineModelAndTransientErrors() {
        val authErr = fallback.classifyFailure(IllegalStateException("403 App Check token rejected"))
        assertEquals(VoiceErrorKind.NON_RETRYABLE_AUTH, authErr.kind)
        assertFalse(authErr.retryable)

        val offlineErr = fallback.classifyFailure(UnknownHostException("unable to resolve host"))
        assertEquals(VoiceErrorKind.OFFLINE, offlineErr.kind)
        assertFalse(offlineErr.retryable)

        val modelErr = fallback.classifyFailure(IllegalStateException("404 Model not found"))
        assertEquals(VoiceErrorKind.MODEL_UNAVAILABLE, modelErr.kind)
        assertFalse(modelErr.retryable)

        val timeoutErr = fallback.classifyFailure(SocketTimeoutException("timeout"))
        assertEquals(VoiceErrorKind.TIMEOUT, timeoutErr.kind)
        assertTrue(timeoutErr.retryable)

        val permErr = fallback.classifyFailure(SecurityException("RECORD_AUDIO permission denied"))
        assertEquals(VoiceErrorKind.PERMISSION_DENIED, permErr.kind)
        assertFalse(permErr.retryable)

        assertTrue(fallback.computeBackoffMs(1) < fallback.computeBackoffMs(2))
        assertTrue(fallback.computeBackoffMs(10) <= 6_000L)
        assertTrue(fallback.shouldReconnect(timeoutErr, attempt = 0))
        assertFalse(fallback.shouldReconnect(timeoutErr, attempt = TTSVoiceConfig.LIVE_MAX_RECONNECT_ATTEMPTS))
        assertFalse(fallback.shouldReconnect(authErr, attempt = 0))
    }

    @Test
    fun ttsVoiceConfig_modelsVoicesAndPromptsMatchSpec() {
        assertEquals("gemini-4-live", TTSVoiceConfig.LIVE_PRIMARY_MODEL)
        assertEquals("gemini-3.8-live", TTSVoiceConfig.LIVE_FALLBACK_MODEL)
        assertEquals("gemini-3.8-flash-tts", TTSVoiceConfig.TTS_PRIMARY_MODEL)
        assertEquals("gemini-3.8-flash-lite-tts", TTSVoiceConfig.TTS_FALLBACK_MODEL)

        val defaults = NovaSettings()
        val unsetVoice = defaults.copy(neuralVoiceName = "")
        assertEquals("Fola", TTSVoiceConfig.resolveLiveVoiceName(unsetVoice, TTSVoiceConfig.LIVE_PRIMARY_MODEL))
        assertEquals("Aoede", TTSVoiceConfig.resolveLiveVoiceName(unsetVoice, TTSVoiceConfig.LIVE_FALLBACK_MODEL))
        assertEquals("Aoede", TTSVoiceConfig.resolveLiveVoiceName(defaults, TTSVoiceConfig.LIVE_PRIMARY_MODEL))
        assertEquals("Aoede", TTSVoiceConfig.resolveTtsVoiceName(defaults))

        val male = defaults.copy(preferredGender = VoiceGender.MALE, neuralVoiceName = "Aoede")
        assertEquals("Charon", TTSVoiceConfig.resolveLiveVoiceName(male, TTSVoiceConfig.LIVE_PRIMARY_MODEL))
        assertEquals("Charon", TTSVoiceConfig.resolveTtsVoiceName(male))

        val prompt = TTSVoiceConfig.buildTtsSpeechPrompt(
            text = "আজকে ঢাকার আবহাওয়া খুব সুন্দর। Today feels bright.",
            wantsBangla = true,
            style = VoiceStyle.NATURAL,
            isFemale = true,
            isLongForm = true
        )
        assertTrue(prompt.contains("premium cinematic"))
        assertTrue(prompt.contains("Bangladeshi Bangla"))
        assertTrue(prompt.contains("long-form narration"))
        assertTrue(prompt.contains("আজকে ঢাকার আবহাওয়া খুব সুন্দর। Today feels bright."))

        val mixedInstruction = TTSVoiceConfig.buildLiveSystemInstruction(LanguageMode.AUTO, listOf("WhatsApp", "YouTube"))
        assertTrue(mixedInstruction.contains("Bangla-English"))
        assertTrue(mixedInstruction.contains("WhatsApp"))
    }

    @Test
    fun playbackGenerationGuard_rejectsStaleChunksAfterStopOrNewTurn() {
        val guard = PlaybackGenerationGuard()
        val first = guard.nextGeneration()
        assertTrue(guard.isCurrent(first))

        val second = guard.nextGeneration()
        assertFalse(guard.isCurrent(first))
        assertTrue(guard.isCurrent(second))

        guard.cancelAll()
        assertFalse(guard.isCurrent(second))
    }

    @Test
    fun liveSkillValidator_validatesArgsBlocksUnsafeCommandsAndGatesSensitiveActions() {
        // Safe tools
        val search = LiveSkillValidator.validate("web_search", mapOf("query" to "Dhaka weather"))
        assertTrue(search is SkillValidationResult.Valid)
        assertFalse((search as SkillValidationResult.Valid).call.requiresConfirmation)

        val calc = LiveSkillValidator.validate("calculate", mapOf("expression" to "15% of 200"))
        assertTrue(calc is SkillValidationResult.Valid)

        val reminder = LiveSkillValidator.validate("create_reminder", mapOf("title" to "ওষুধ খাওয়া", "time" to "১০ মিনিট পর"))
        assertTrue(reminder is SkillValidationResult.Valid)

        // Sensitive actions MUST require confirmation
        val openApp = LiveSkillValidator.validate("open_app", mapOf("app_name" to "WhatsApp"))
        assertTrue(openApp is SkillValidationResult.Valid)
        assertTrue((openApp as SkillValidationResult.Valid).call.requiresConfirmation)

        val wifiSetting = LiveSkillValidator.validate("open_device_setting", mapOf("setting" to "wifi"))
        assertTrue(wifiSetting is SkillValidationResult.Valid)
        assertTrue((wifiSetting as SkillValidationResult.Valid).call.requiresConfirmation)

        // Blocked / invalid calls
        assertTrue(LiveSkillValidator.validate("open_device_setting", mapOf("setting" to "root_shell")) is SkillValidationResult.Invalid)
        assertTrue(LiveSkillValidator.validate("exec_shell", mapOf("cmd" to "ls")) is SkillValidationResult.Invalid)
        assertTrue(LiveSkillValidator.validate("web_search", mapOf("query" to "   ")) is SkillValidationResult.Invalid)
        assertTrue(LiveSkillValidator.validate("web_search", mapOf("query" to "test; rm -rf /")) is SkillValidationResult.Invalid)
    }

    @Test
    fun languageDetector_handlesMixedBanglaAndEnglishConversation() {
        assertEquals("bn", LanguageDetector.detectLanguage("আজকে আমার মিটিং আছে"))
        assertEquals("en", LanguageDetector.detectLanguage("Set a reminder for tomorrow morning"))
        assertEquals("mixed", LanguageDetector.detectLanguage("WhatsApp এ Rahim কে call দাও"))
    }
}
