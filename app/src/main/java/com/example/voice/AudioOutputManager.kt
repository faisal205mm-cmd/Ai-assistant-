package com.example.voice

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicLong

private const val TAG = "AudioOutputManager"

/**
 * Pure Kotlin generation-token guard ensuring stale audio chunks from cancelled or previous
 * turns can never play or overwrite an active stream.
 */
class PlaybackGenerationGuard {
    private val current = AtomicLong(0L)

    fun nextGeneration(): Long = current.incrementAndGet()

    fun cancelAll(): Long = current.incrementAndGet()

    fun isCurrent(token: Long): Boolean = token > 0L && current.get() == token

    fun activeToken(): Long = current.get()
}

private data class PcmQueueItem(
    val generation: Long,
    val bytes: ByteArray,
    val sampleRate: Int,
    val isEndOfStream: Boolean = false
)

/**
 * SINGLE playback owner for NOVA AI's dual-engine voice architecture.
 * Both [GeminiLiveProvider] and [GeminiTTSProvider] push raw PCM16 chunks here so audio
 * never overlaps, focus is cleanly managed, and Stop cancels immediately without stale playback.
 */
class AudioOutputManager(
    context: Context
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val guard = PlaybackGenerationGuard()
    private val trackLock = Any()

    @Volatile
    private var activeTrack: AudioTrack? = null

    @Volatile
    private var activeSampleRate: Int = 0

    @Volatile
    private var isDucked: Boolean = false

    @Volatile
    private var streamQueue = Channel<PcmQueueItem>(Channel.UNLIMITED)

    private var writerJob: Job? = null

    private val _isPlaying = MutableStateFlow(false)
    val isPlaying: StateFlow<Boolean> = _isPlaying.asStateFlow()

    private val _audioLevel = MutableStateFlow(0f)
    val audioLevel: StateFlow<Float> = _audioLevel.asStateFlow()

    private val _ownerEngine = MutableStateFlow(ActiveVoiceEngine.NONE)
    val ownerEngine: StateFlow<ActiveVoiceEngine> = _ownerEngine.asStateFlow()

    @Volatile
    private var externalFocusLossCallback: ((permanent: Boolean) -> Unit)? = null

    private val internalFocusManager: AudioFocusManager = AudioFocusManager(
        context = context,
        onFocusLost = { permanent ->
            stopAndClear()
            externalFocusLossCallback?.invoke(permanent)
        },
        onFocusDuck = { duck ->
            isDucked = duck
            applyVolumeToActiveTrack()
        }
    )

    // Use the injected focusManager if caller supplied a custom one; otherwise use our wired instance.
    private val effectiveFocus: AudioFocusManager = internalFocusManager

    fun setOnFocusLostListener(listener: ((permanent: Boolean) -> Unit)?) {
        externalFocusLossCallback = listener
    }

    /**
     * Starts a new exclusive playback stream owned by [owner].
     * Immediately stops and discards any prior stream or queued audio from any engine.
     * Returns the generation token that callers must attach to subsequent chunks.
     */
    fun beginStream(
        owner: ActiveVoiceEngine,
        sampleRate: Int = TTSVoiceConfig.TTS_DEFAULT_SAMPLE_RATE,
        forConversation: Boolean = false,
        preferSpeakerWhenNoBluetooth: Boolean = false
    ): Long {
        stopAndClear(releaseFocus = false)
        val gen = guard.nextGeneration()
        val safeRate = sampleRate.coerceIn(8_000, 48_000)

        effectiveFocus.acquireFocus(forConversation = forConversation)
        if (forConversation) {
            effectiveFocus.configureRoutingForVoice(preferSpeakerWhenNoBluetooth)
        }

        _ownerEngine.value = owner
        _isPlaying.value = true
        _audioLevel.value = 0.12f

        val newQueue = Channel<PcmQueueItem>(Channel.UNLIMITED)
        streamQueue = newQueue

        writerJob = scope.launch {
            runWriterLoop(gen, safeRate, newQueue, forConversation)
        }
        return gen
    }

    /**
     * Enqueues a PCM16 chunk (or WAV-wrapped first chunk) into the active stream.
     * Silently drops chunks whose [generation] does not match the current active token.
     */
    fun enqueueAudioChunk(generation: Long, rawBytes: ByteArray, mimeType: String? = null) {
        if (!guard.isCurrent(generation) || rawBytes.isEmpty()) return
        val pcm = GeminiAudioParser.stripWavHeaderIfPresent(rawBytes)
        if (pcm.isEmpty()) return
        val rate = if (!mimeType.isNullOrBlank()) {
            GeminiAudioParser.parseSampleRate(mimeType)
        } else {
            activeSampleRate.takeIf { it > 0 } ?: TTSVoiceConfig.TTS_DEFAULT_SAMPLE_RATE
        }
        streamQueue.trySend(PcmQueueItem(generation, pcm, rate))
    }

    /**
     * Marks the current stream complete so the writer drains remaining audio cleanly
     * before resetting playback state and abandoning audio focus.
     */
    fun finishStream(generation: Long) {
        if (!guard.isCurrent(generation)) return
        streamQueue.trySend(
            PcmQueueItem(
                generation = generation,
                bytes = ByteArray(0),
                sampleRate = activeSampleRate.takeIf { it > 0 } ?: TTSVoiceConfig.TTS_DEFAULT_SAMPLE_RATE,
                isEndOfStream = true
            )
        )
    }

    /**
     * Convenience suspend helper to play a complete PCM/WAV buffer exclusively and wait
     * until playback finishes or is cancelled by Stop / interruption.
     */
    suspend fun playSingleBuffer(
        owner: ActiveVoiceEngine,
        rawBytes: ByteArray,
        mimeType: String?,
        onAudioLevel: ((Float) -> Unit)? = null
    ): Boolean {
        val sampleRate = GeminiAudioParser.parseSampleRate(mimeType)
        val pcm = GeminiAudioParser.stripWavHeaderIfPresent(rawBytes)
        if (pcm.isEmpty()) return false

        stopAndClear(releaseFocus = false)
        val gen = guard.nextGeneration()
        effectiveFocus.acquireFocus(forConversation = false)
        _ownerEngine.value = owner
        _isPlaying.value = true

        val track = createAudioTrack(sampleRate)
        synchronized(trackLock) {
            if (!guard.isCurrent(gen)) {
                releaseTrackQuietly(track)
                return false
            }
            activeTrack = track
            activeSampleRate = sampleRate
        }

        val chunkSize = (sampleRate / 12) * 2 // ~83ms chunks for responsive orb & instant Stop
        return try {
            track.play()
            applyVolumeToActiveTrack()
            var offset = 0
            while (offset < pcm.size && guard.isCurrent(gen)) {
                val len = minOf(chunkSize, pcm.size - offset)
                val level = GeminiAudioParser.computePcm16RmsLevel(pcm, offset, len)
                _audioLevel.value = level
                onAudioLevel?.invoke(level)
                val written = runCatching { track.write(pcm, offset, len) }.getOrDefault(-1)
                if (written <= 0) break
                offset += written
            }
            if (guard.isCurrent(gen)) {
                runCatching { Thread.sleep(150L) }
                true
            } else {
                false
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Error during single-buffer PCM playback", e)
            false
        } finally {
            if (guard.isCurrent(gen)) {
                releaseTrackIfMatches(track)
                _isPlaying.value = false
                _audioLevel.value = 0f
                _ownerEngine.value = ActiveVoiceEngine.NONE
                effectiveFocus.abandonFocus()
            } else {
                releaseTrackIfMatches(track)
            }
        }
    }

    /**
     * Immediately interrupts playback, clears pending queued chunks, and releases audio focus.
     */
    fun stopAndClear(releaseFocus: Boolean = true) {
        guard.cancelAll()
        writerJob?.cancel()
        writerJob = null
        streamQueue.close()
        val trackToRelease = synchronized(trackLock) {
            val current = activeTrack
            activeTrack = null
            activeSampleRate = 0
            current
        }
        trackToRelease?.let { releaseTrackQuietly(it) }
        _isPlaying.value = false
        _audioLevel.value = 0f
        _ownerEngine.value = ActiveVoiceEngine.NONE
        if (releaseFocus) {
            effectiveFocus.abandonFocus()
        }
    }

    fun isCurrentGeneration(generation: Long): Boolean = guard.isCurrent(generation)

    fun isBluetoothConnected(): Boolean = effectiveFocus.isBluetoothOutputConnected()

    private suspend fun runWriterLoop(
        gen: Long,
        initialSampleRate: Int,
        queue: Channel<PcmQueueItem>,
        keepFocusWhileSessionActive: Boolean
    ) {
        var currentTrack: AudioTrack? = null
        var currentRate = initialSampleRate
        try {
            for (item in queue) {
                if (!guard.isCurrent(gen) || item.generation != gen) break
                if (item.isEndOfStream) {
                    if (guard.isCurrent(gen) && currentTrack != null) {
                        runCatching { Thread.sleep(160L) }
                    }
                    break
                }
                if (item.bytes.isEmpty()) continue

                if (currentTrack == null || item.sampleRate != currentRate) {
                    currentTrack?.let { releaseTrackIfMatches(it) }
                    currentRate = item.sampleRate.coerceIn(8_000, 48_000)
                    val newTrack = createAudioTrack(currentRate)
                    synchronized(trackLock) {
                        if (!guard.isCurrent(gen)) {
                            releaseTrackQuietly(newTrack)
                            return
                        }
                        activeTrack = newTrack
                        activeSampleRate = currentRate
                    }
                    currentTrack = newTrack
                    newTrack.play()
                    applyVolumeToActiveTrack()
                }

                val chunkSize = (currentRate / 12) * 2
                var offset = 0
                while (offset < item.bytes.size && guard.isCurrent(gen)) {
                    val len = minOf(chunkSize, item.bytes.size - offset)
                    _audioLevel.value = GeminiAudioParser.computePcm16RmsLevel(item.bytes, offset, len)
                    val written = runCatching { currentTrack.write(item.bytes, offset, len) }.getOrDefault(-1)
                    if (written <= 0) break
                    offset += written
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "AudioOutputManager writer error", e)
        } finally {
            currentTrack?.let { releaseTrackIfMatches(it) }
            if (guard.isCurrent(gen)) {
                _isPlaying.value = false
                _audioLevel.value = 0f
                _ownerEngine.value = ActiveVoiceEngine.NONE
                if (!keepFocusWhileSessionActive) {
                    effectiveFocus.abandonFocus()
                }
            }
        }
    }

    private fun createAudioTrack(sampleRate: Int): AudioTrack {
        val minBuffer = AudioTrack.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(4096)
        val bufferSize = maxOf(minBuffer, (sampleRate / 6) * 2) // ~166ms smooth jitter buffer
        return AudioTrack.Builder()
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
            .setBufferSizeInBytes(bufferSize)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
    }

    private fun applyVolumeToActiveTrack() {
        val vol = if (isDucked) 0.25f else 1.0f
        synchronized(trackLock) {
            runCatching { activeTrack?.setVolume(vol) }
        }
    }

    private fun releaseTrackIfMatches(track: AudioTrack) {
        val toRelease = synchronized(trackLock) {
            if (activeTrack === track) {
                activeTrack = null
                activeSampleRate = 0
                track
            } else {
                null
            }
        }
        toRelease?.let { releaseTrackQuietly(it) }
    }

    private fun releaseTrackQuietly(track: AudioTrack) {
        runCatching {
            track.pause()
            track.flush()
            track.stop()
            track.release()
        }
    }

    fun release() {
        stopAndClear(releaseFocus = true)
        scope.cancel()
    }
}
