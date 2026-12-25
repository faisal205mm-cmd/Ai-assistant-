package com.example.voice

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.util.Log
import com.example.domain.model.NovaSettings
import com.example.domain.model.VoiceGender
import com.example.domain.model.VoiceStyle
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
import kotlin.math.sqrt

private const val TAG = "GeminiNeuralTts"
private const val TTS_MODEL_NAME = "gemini-3.1-flash-tts-preview"
private const val TTS_TIMEOUT_MS = 14_000L
private const val DEFAULT_SAMPLE_RATE = 24_000

data class NeuralVoicePersona(
    val id: String,
    val label: String,
    val subtitle: String,
    val isFemale: Boolean
)

/**
 * Pure Kotlin helpers for Gemini TTS audio parsing and orb amplitude calculation.
 */
object GeminiAudioParser {
    fun parseSampleRate(mimeType: String?): Int {
        if (mimeType.isNullOrBlank()) return DEFAULT_SAMPLE_RATE
        val match = Regex("rate\\s*=\\s*(\\d{4,6})", RegexOption.IGNORE_CASE).find(mimeType)
        return match?.groupValues?.get(1)?.toIntOrNull()?.coerceIn(8_000, 48_000) ?: DEFAULT_SAMPLE_RATE
    }

    /**
     * Strips a 44-byte RIFF/WAVE header if the returned bytes are wrapped in WAV so AudioTrack
     * plays pure linear 16-bit PCM cleanly without an initial click/pop.
     */
    fun stripWavHeaderIfPresent(bytes: ByteArray): ByteArray {
        if (bytes.size > 44 &&
            bytes[0] == 'R'.code.toByte() &&
            bytes[1] == 'I'.code.toByte() &&
            bytes[2] == 'F'.code.toByte() &&
            bytes[3] == 'F'.code.toByte() &&
            bytes[8] == 'W'.code.toByte() &&
            bytes[9] == 'A'.code.toByte() &&
            bytes[10] == 'V'.code.toByte() &&
            bytes[11] == 'E'.code.toByte()
        ) {
            return bytes.copyOfRange(44, bytes.size)
        }
        return bytes
    }

    fun computePcm16RmsLevel(pcmBytes: ByteArray, offset: Int, length: Int): Float {
        if (length < 2 || offset < 0 || offset + length > pcmBytes.size) return 0f
        val samples = length / 2
        var sumSq = 0.0
        var i = offset
        val limit = offset + samples * 2
        while (i < limit) {
            val lo = pcmBytes[i].toInt() and 0xFF
            val hi = pcmBytes[i + 1].toInt()
            val sample = ((hi shl 8) or lo).toDouble() / 32768.0
            sumSq += sample * sample
            i += 2
        }
        val rms = sqrt(sumSq / samples).toFloat()
        return (rms * 3.8f).coerceIn(0.08f, 1.0f)
    }

    fun buildSpeechPrompt(text: String, wantsBangla: Boolean, style: VoiceStyle, isFemale: Boolean): String {
        val tone = when (style) {
            VoiceStyle.WARM -> "warm, gentle, caring, and softly paced"
            VoiceStyle.CRISP -> "clear, lively, crisp, and confident"
            VoiceStyle.EXPRESSIVE -> "warm, friendly, expressive, and genuinely human"
            VoiceStyle.NATURAL -> "natural, warm, friendly, and conversational like a real person"
        }
        val persona = if (isFemale) "real human female" else "real human male"
        val langNote = if (wantsBangla) {
            "Speak in natural, crystal-clear Bangladeshi Bangla pronunciation (and natural English for English words)"
        } else {
            "Speak in clear, natural English"
        }
        return "Read the following message aloud as a $persona voice assistant. $langNote. Keep the delivery $tone, with natural breathing pauses. Do not add any extra words before or after:\n$text"
    }
}

/**
 * Studio-quality neural TTS engine powered by Firebase AI Logic (`gemini-3.1-flash-tts-preview`).
 * Needs NO API key and NO billing. Falls back transparently to Android's on-device TTS when
 * offline or if the backend call fails.
 */
class GeminiNeuralTtsEngine(
    private val sharedOutputManager: AudioOutputManager? = null
) {

    companion object {
        val personas: List<NeuralVoicePersona> = TTSVoiceConfig.personas

        fun resolvePersonaName(settings: NovaSettings): String {
            return TTSVoiceConfig.resolveTtsVoiceName(settings)
        }
    }

    private val fallbackManager = VoiceFallbackManager()
    private val modelCache = ConcurrentHashMap<String, GenerativeModel>()
    private val trackLock = Any()

    @Volatile
    private var activeTrack: AudioTrack? = null

    private val delegatedProvider: GeminiTTSProvider? = sharedOutputManager?.let {
        GeminiTTSProvider(it, fallbackManager)
    }

    @OptIn(PublicPreviewAPI::class)
    private fun modelForVoice(modelName: String, voiceName: String): GenerativeModel {
        return modelCache.getOrPut("$modelName|$voiceName") {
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
     * Synthesizes [text] using Gemini TTS (`gemini-3.8-flash-tts`, fallback
     * `gemini-3.8-flash-lite-tts`) and routes audio through the shared [AudioOutputManager]
     * when available. Returns true on completion/playback start, false to fall back to device TTS.
     */
    suspend fun synthesizeAndPlay(
        text: String,
        wantsBangla: Boolean,
        settings: NovaSettings,
        onStarted: (String) -> Unit,
        onAudioLevel: (Float) -> Unit
    ): Boolean = withContext(Dispatchers.IO) {
        val provider = delegatedProvider
        if (provider != null && sharedOutputManager != null) {
            return@withContext provider.synthesizeAndPlay(
                text = text,
                wantsBangla = wantsBangla,
                settings = settings,
                onStarted = onStarted
            )
        }

        stop()
        val voiceName = resolvePersonaName(settings)
        val isFemale = personas.firstOrNull { it.id == voiceName }?.isFemale ?: true
        val prompt = TTSVoiceConfig.buildTtsSpeechPrompt(
            text = text,
            wantsBangla = wantsBangla,
            style = settings.voiceStyle,
            isFemale = isFemale,
            isLongForm = fallbackManager.isLongFormText(text)
        )

        for (modelName in listOf(TTSVoiceConfig.TTS_PRIMARY_MODEL, TTSVoiceConfig.TTS_FALLBACK_MODEL)) {
            try {
                val response = withTimeout(TTSVoiceConfig.TTS_TIMEOUT_MS) {
                    modelForVoice(modelName, voiceName).generateContent(prompt)
                }
                val inlineParts = response.candidates.firstOrNull()
                    ?.content?.parts
                    ?.filterIsInstance<InlineDataPart>()
                    ?.filter { !it.isThought && it.inlineData.isNotEmpty() }
                    .orEmpty()
                val audioPart = inlineParts.firstOrNull { it.mimeType.startsWith("audio/", ignoreCase = true) }
                    ?: inlineParts.firstOrNull()
                    ?: continue

                val rawBytes = audioPart.inlineData
                if (rawBytes.isEmpty()) continue
                val sampleRate = GeminiAudioParser.parseSampleRate(audioPart.mimeType)
                val pcmBytes = GeminiAudioParser.stripWavHeaderIfPresent(rawBytes)
                val label = if (modelName == TTSVoiceConfig.TTS_PRIMARY_MODEL) {
                    "NOVA Cinematic · $voiceName"
                } else {
                    "NOVA Lite TTS · $voiceName"
                }
                onStarted(label)
                playPcm16(pcmBytes, sampleRate, onAudioLevel)
                return@withContext true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Neural TTS ($modelName) unavailable (${e.javaClass.simpleName}); trying fallback")
            }
        }
        false
    }

    private fun playPcm16(pcmBytes: ByteArray, sampleRate: Int, onAudioLevel: (Float) -> Unit) {
        val minBuffer = AudioTrack.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(4096)
        val chunkSize = (sampleRate / 10) * 2 // ~100ms chunks for responsive orb & instant stop

        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANT)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(sampleRate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            .setBufferSizeInBytes(maxOf(minBuffer, chunkSize * 2))
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()

        synchronized(trackLock) {
            activeTrack = track
        }
        try {
            track.play()
            var offset = 0
            while (offset < pcmBytes.size && activeTrack === track) {
                val len = minOf(chunkSize, pcmBytes.size - offset)
                val level = GeminiAudioParser.computePcm16RmsLevel(pcmBytes, offset, len)
                onAudioLevel(level)
                val written = runCatching { track.write(pcmBytes, offset, len) }.getOrDefault(-1)
                if (written <= 0) break
                offset += written
            }
            // Small drain delay so the final syllable isn't clipped before releasing
            if (activeTrack === track) {
                runCatching { Thread.sleep(160L) }
            }
        } finally {
            releaseTrackIfMatches(track)
        }
    }

    private fun releaseTrackIfMatches(track: AudioTrack) {
        val toRelease = synchronized(trackLock) {
            if (activeTrack === track) {
                activeTrack = null
                track
            } else {
                null
            }
        }
        toRelease?.let {
            runCatching {
                it.pause()
                it.flush()
                it.stop()
                it.release()
            }
        }
    }

    fun stop() {
        delegatedProvider?.stop()
        val toRelease = synchronized(trackLock) {
            val current = activeTrack
            activeTrack = null
            current
        }
        toRelease?.let {
            runCatching {
                it.pause()
                it.flush()
                it.stop()
                it.release()
            }
        }
    }
}
