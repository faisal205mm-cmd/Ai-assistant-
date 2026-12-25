package com.example.voice

import android.util.Log
import com.example.domain.model.NovaSettings
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.InlineDataPart
import com.google.firebase.ai.type.PublicPreviewAPI
import com.google.firebase.ai.type.ResponseModality
import com.google.firebase.ai.type.SpeechConfig
import com.google.firebase.ai.type.Voice
import com.google.firebase.ai.type.generationConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.util.concurrent.ConcurrentHashMap

private const val TAG = "GeminiTTSProvider"

/**
 * Independent premium Gemini TTS provider powered by Firebase AI Logic.
 * Primary model:  `gemini-3.8-flash-tts`
 * Fallback model: `gemini-3.8-flash-lite-tts`
 *
 * Uses streaming (`generateContentStream`) where audio chunks arrive incrementally,
 * falls back cleanly to unary `generateContent()` and the lite TTS model on error,
 * and routes ALL audio strictly through the single shared [AudioOutputManager].
 */
@OptIn(PublicPreviewAPI::class)
class GeminiTTSProvider(
    private val audioOutputManager: AudioOutputManager,
    private val fallbackManager: VoiceFallbackManager
) {
    private val modelCache = ConcurrentHashMap<String, GenerativeModel>()

    private fun modelFor(modelName: String, voiceName: String): GenerativeModel {
        val key = "$modelName|$voiceName"
        return modelCache.getOrPut(key) {
            Firebase.ai.generativeModel(
                modelName = modelName,
                generationConfig = generationConfig {
                    responseModalities = listOf(ResponseModality.AUDIO)
                    speechConfig = SpeechConfig(voice = Voice(voiceName))
                }
            )
        }
    }

    /**
     * Synthesizes exact [text] with premium cinematic/neutral/professional pacing and plays it
     * through [audioOutputManager]. Returns true if audio playback started/completed cleanly,
     * or false so [VoiceOrchestrator] can fall back to device TTS or text-only.
     */
    suspend fun synthesizeAndPlay(
        text: String,
        wantsBangla: Boolean,
        settings: NovaSettings,
        isLongForm: Boolean = fallbackManager.isLongFormText(text),
        onStarted: (label: String) -> Unit = {}
    ): Boolean = withContext(Dispatchers.IO) {
        val cleanText = text.trim()
        if (cleanText.isEmpty()) return@withContext true

        val voiceName = TTSVoiceConfig.resolveTtsVoiceName(settings)
        val isFemale = TTSVoiceConfig.personas.firstOrNull { it.id.equals(voiceName, true) }?.isFemale ?: true
        val prompt = TTSVoiceConfig.buildTtsSpeechPrompt(
            text = cleanText,
            wantsBangla = wantsBangla,
            style = settings.voiceStyle,
            isFemale = isFemale,
            isLongForm = isLongForm
        )

        val modelsToTry = listOf(
            TTSVoiceConfig.TTS_PRIMARY_MODEL,
            TTSVoiceConfig.TTS_FALLBACK_MODEL
        )

        for (modelName in modelsToTry) {
            try {
                val model = modelFor(modelName, voiceName)
                val streamed = tryStreamingSynthesis(model, modelName, voiceName, prompt, onStarted)
                if (streamed) return@withContext true

                val unary = tryUnarySynthesis(model, modelName, voiceName, prompt, onStarted)
                if (unary) return@withContext true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                val classified = fallbackManager.classifyFailure(e)
                Log.w(TAG, "Gemini TTS ($modelName) failed (${classified.kind})")
                if (classified.kind == VoiceErrorKind.NON_RETRYABLE_AUTH || classified.kind == VoiceErrorKind.OFFLINE) {
                    return@withContext false
                }
            }
        }
        false
    }

    private suspend fun tryStreamingSynthesis(
        model: GenerativeModel,
        modelName: String,
        voiceName: String,
        prompt: String,
        onStarted: (String) -> Unit
    ): Boolean {
        var generation = 0L
        var receivedAnyAudio = false
        val label = if (modelName == TTSVoiceConfig.TTS_PRIMARY_MODEL) {
            "NOVA Cinematic · $voiceName"
        } else {
            "NOVA Lite TTS · $voiceName"
        }

        return try {
            withTimeout(TTSVoiceConfig.TTS_TIMEOUT_MS) {
                model.generateContentStream(prompt).collect { chunk ->
                    val audioParts = chunk.candidates.firstOrNull()
                        ?.content?.parts
                        ?.filterIsInstance<InlineDataPart>()
                        ?.filter { !it.isThought && it.inlineData.isNotEmpty() }
                        .orEmpty()
                    val bestParts = audioParts.filter { it.mimeType.startsWith("audio/", ignoreCase = true) }
                        .ifEmpty { audioParts }

                    for (part in bestParts) {
                        if (!receivedAnyAudio) {
                            receivedAnyAudio = true
                            val rate = GeminiAudioParser.parseSampleRate(part.mimeType)
                            generation = audioOutputManager.beginStream(
                                owner = ActiveVoiceEngine.GEMINI_TTS,
                                sampleRate = rate,
                                forConversation = false
                            )
                            onStarted(label)
                        }
                        audioOutputManager.enqueueAudioChunk(generation, part.inlineData, part.mimeType)
                    }
                }
            }
            if (receivedAnyAudio && generation > 0L) {
                audioOutputManager.finishStream(generation)
                true
            } else {
                false
            }
        } catch (e: CancellationException) {
            if (generation > 0L) audioOutputManager.stopAndClear()
            throw e
        } catch (e: Throwable) {
            if (receivedAnyAudio && generation > 0L) {
                audioOutputManager.stopAndClear()
            }
            val classified = fallbackManager.classifyFailure(e)
            if (classified.kind == VoiceErrorKind.NON_RETRYABLE_AUTH || classified.kind == VoiceErrorKind.OFFLINE) {
                throw e
            }
            Log.d(TAG, "Streaming TTS unavailable on $modelName (${classified.kind}); trying unary")
            false
        }
    }

    private suspend fun tryUnarySynthesis(
        model: GenerativeModel,
        modelName: String,
        voiceName: String,
        prompt: String,
        onStarted: (String) -> Unit
    ): Boolean {
        val label = if (modelName == TTSVoiceConfig.TTS_PRIMARY_MODEL) {
            "NOVA Cinematic · $voiceName"
        } else {
            "NOVA Lite TTS · $voiceName"
        }
        val response = withTimeout(TTSVoiceConfig.TTS_TIMEOUT_MS) {
            model.generateContent(prompt)
        }
        val inlineParts = response.candidates.firstOrNull()
            ?.content?.parts
            ?.filterIsInstance<InlineDataPart>()
            ?.filter { !it.isThought && it.inlineData.isNotEmpty() }
            .orEmpty()
        val audioPart = inlineParts.firstOrNull { it.mimeType.startsWith("audio/", ignoreCase = true) }
            ?: inlineParts.firstOrNull()
            ?: run {
                Log.w(TAG, "No inline audio returned from $modelName")
                return false
            }

        onStarted(label)
        return audioOutputManager.playSingleBuffer(
            owner = ActiveVoiceEngine.GEMINI_TTS,
            rawBytes = audioPart.inlineData,
            mimeType = audioPart.mimeType
        )
    }

    fun stop() {
        if (audioOutputManager.ownerEngine.value == ActiveVoiceEngine.GEMINI_TTS) {
            audioOutputManager.stopAndClear(releaseFocus = true)
        }
    }
}
