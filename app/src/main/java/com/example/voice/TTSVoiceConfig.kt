package com.example.voice

import com.example.domain.model.LanguageMode
import com.example.domain.model.NovaSettings
import com.example.domain.model.VoiceGender
import com.example.domain.model.VoiceStyle

/**
 * Central voice configuration object shared by Gemini Live and Gemini TTS providers.
 * No API keys are stored here; all inference routes through Firebase AI Logic + App Check.
 */
object TTSVoiceConfig {
    // Gemini Live models (Firebase AI Logic Developer Preview)
    const val LIVE_PRIMARY_MODEL = "gemini-4-live"
    const val LIVE_FALLBACK_MODEL = "gemini-3.8-live"
    const val LIVE_DEFAULT_VOICE = "Fola" // Official default preset for gemini-4-live
    const val LIVE_FALLBACK_VOICE = "Aoede"
    const val LIVE_MALE_DEFAULT_VOICE = "Charon"
    const val LIVE_CONNECT_TIMEOUT_MS = 12_000L
    const val LIVE_INPUT_SAMPLE_RATE = 16_000
    const val LIVE_OUTPUT_SAMPLE_RATE = 24_000
    const val LIVE_MAX_RECONNECT_ATTEMPTS = 3

    // Gemini TTS models (Firebase AI Logic)
    const val TTS_PRIMARY_MODEL = "gemini-3.8-flash-tts"
    const val TTS_FALLBACK_MODEL = "gemini-3.8-flash-lite-tts"
    const val TTS_TIMEOUT_MS = 16_000L
    const val TTS_DEFAULT_SAMPLE_RATE = 24_000

    // Routing thresholds
    const val LONG_FORM_CHAR_THRESHOLD = 280

    // Voice profile metadata for Gemini TTS
    const val PROFILE_ARCHETYPE = "premium cinematic"
    const val PROFILE_TONE = "neutral, warm, professional, and intelligent"
    const val PROFILE_PACING = "natural conversational pacing with clean breathing pauses"

    val supportedLiveVoices: List<String> = listOf(
        "Fola", "Aoede", "Kore", "Leda", "Zephyr", "Charon", "Puck"
    )

    val personas: List<NeuralVoicePersona> = listOf(
        NeuralVoicePersona("Aoede", "Aoede", "Warm Female", true),
        NeuralVoicePersona("Fola", "Fola", "Cinematic Female", true),
        NeuralVoicePersona("Kore", "Kore", "Clear Female", true),
        NeuralVoicePersona("Leda", "Leda", "Expressive Female", true),
        NeuralVoicePersona("Zephyr", "Zephyr", "Soft Female", true),
        NeuralVoicePersona("Charon", "Charon", "Calm Male", false),
        NeuralVoicePersona("Puck", "Puck", "Friendly Male", false)
    )

    /**
     * Resolves the TTS voice preset while honoring the user's selected gender and persona.
     */
    fun resolveTtsVoiceName(settings: NovaSettings): String {
        val match = personas.firstOrNull { it.id.equals(settings.neuralVoiceName, ignoreCase = true) }
        return when {
            settings.preferredGender == VoiceGender.MALE && (match == null || match.isFemale) -> LIVE_MALE_DEFAULT_VOICE
            settings.preferredGender == VoiceGender.FEMALE && (match == null || !match.isFemale) -> LIVE_FALLBACK_VOICE
            match != null -> match.id
            else -> LIVE_FALLBACK_VOICE
        }
    }

    /**
     * Resolves the Live API voice preset. Defaults to Fola for gemini-4-live
     * (and Aoede for gemini-3.8-live fallback) when no gender-matching choice is set.
     */
    fun resolveLiveVoiceName(settings: NovaSettings, modelName: String = LIVE_PRIMARY_MODEL): String {
        val preferred = settings.neuralVoiceName.trim()
        val match = personas.firstOrNull { it.id.equals(preferred, ignoreCase = true) }
        return when {
            settings.preferredGender == VoiceGender.MALE -> {
                if (match != null && !match.isFemale && match.id in supportedLiveVoices) match.id else LIVE_MALE_DEFAULT_VOICE
            }
            settings.preferredGender == VoiceGender.FEMALE -> {
                when {
                    modelName == LIVE_PRIMARY_MODEL && (match == null || match.id.equals("Fola", true)) -> LIVE_DEFAULT_VOICE
                    match != null && match.isFemale && match.id in supportedLiveVoices -> {
                        if (modelName == LIVE_FALLBACK_MODEL && match.id.equals("Fola", true)) LIVE_FALLBACK_VOICE else match.id
                    }
                    modelName == LIVE_PRIMARY_MODEL -> LIVE_DEFAULT_VOICE
                    else -> LIVE_FALLBACK_VOICE
                }
            }
            match != null && match.id in supportedLiveVoices -> {
                if (modelName == LIVE_FALLBACK_MODEL && match.id.equals("Fola", true)) LIVE_FALLBACK_VOICE else match.id
            }
            modelName == LIVE_PRIMARY_MODEL -> LIVE_DEFAULT_VOICE
            else -> LIVE_FALLBACK_VOICE
        }
    }

    /**
     * Builds exact-text speech synthesis instructions incorporating style metadata,
     * neutral/professional cinematic tone, and clear Bangla/English pronunciation guidance.
     */
    fun buildTtsSpeechPrompt(
        text: String,
        wantsBangla: Boolean,
        style: VoiceStyle,
        isFemale: Boolean,
        isLongForm: Boolean = false
    ): String {
        val styleTone = when (style) {
            VoiceStyle.WARM -> "warm, calm, reassuring, and gently paced"
            VoiceStyle.CRISP -> "crisp, articulate, poised, and precise"
            VoiceStyle.EXPRESSIVE -> "natural, engaging, poised, and subtly expressive"
            VoiceStyle.NATURAL -> PROFILE_TONE
        }
        val persona = if (isFemale) "refined female voice assistant" else "refined male voice assistant"
        val langNote = if (wantsBangla) {
            "Pronounce Bangladeshi Bangla naturally and crystal clearly, and pronounce embedded English words with clean, fluent English diction."
        } else {
            "Pronounce English clearly with crisp diction, and pronounce any Bengali words naturally."
        }
        val pacing = if (isLongForm) {
            "Use steady, comfortable long-form narration pacing with clear sentence pauses so it is effortless to listen to."
        } else {
            "Use $PROFILE_PACING."
        }
        return buildString {
            append("You are performing an exact-text voice readout with a $PROFILE_ARCHETYPE delivery as a $persona. ")
            append("Tone: $styleTone. ")
            append("$pacing ")
            append("$langNote ")
            append("Read ONLY the exact text below verbatim. Do not add, omit, translate, or comment on anything:\n")
            append(text.trim())
        }
    }

    /**
     * Builds the system instruction for real-time Gemini Live bilingual conversations.
     */
    fun buildLiveSystemInstruction(languageMode: LanguageMode, connectedAppNames: List<String> = emptyList()): String {
        val langRule = when (languageMode) {
            LanguageMode.BANGLA -> "Respond primarily in natural, clear Bangladeshi Bangla unless the user explicitly asks for English."
            LanguageMode.ENGLISH -> "Respond primarily in clear, natural English unless the user speaks Bangla."
            LanguageMode.AUTO -> "Mirror the user's language seamlessly: reply in natural Bangladeshi Bangla for Bangla, English for English, and natural mixed Bangla-English when the user code-switches."
        }
        val connectedContext = if (connectedAppNames.isNotEmpty()) {
            " User-connected apps: ${connectedAppNames.take(10).joinToString(", ")}."
        } else ""
        return buildString {
            append("You are NOVA AI, a calm, intelligent, professional bilingual personal voice assistant on Android. ")
            append("Keep live spoken responses concise (1-3 natural sentences unless asked for detail), clear, and pleasant. ")
            append("$langRule ")
            append("Understand Bengali, English, and Banglish mixed speech accurately. ")
            append("When a task needs real data or device action (web search, reminder, calculator, note, app launch, device setting, alarm/timer/flashlight), call the appropriate declared function instead of guessing. ")
            append("Never pretend to execute shell commands, never bypass Android permissions, and respect confirmation results for sensitive external actions.$connectedContext")
        }
    }
}
