package com.example.voice

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.util.Log

private const val TAG = "AudioFocusManager"

/**
 * Owns Android audio focus and Bluetooth/speaker routing state for NOVA AI voice output.
 * Single focus owner coordinated by [AudioOutputManager].
 */
class AudioFocusManager(
    context: Context,
    private val onFocusLost: (permanent: Boolean) -> Unit = {},
    private val onFocusDuck: (ducked: Boolean) -> Unit = {}
) {
    private val appContext = context.applicationContext
    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val focusLock = Any()

    private var activeFocusRequest: AudioFocusRequest? = null
    private var hasFocus: Boolean = false

    private val focusChangeListener = AudioManager.OnAudioFocusChangeListener { focusChange ->
        when (focusChange) {
            AudioManager.AUDIOFOCUS_LOSS -> {
                synchronized(focusLock) { hasFocus = false }
                onFocusLost(true)
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                synchronized(focusLock) { hasFocus = false }
                onFocusLost(false)
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                onFocusDuck(true)
            }
            AudioManager.AUDIOFOCUS_GAIN -> {
                synchronized(focusLock) { hasFocus = true }
                onFocusDuck(false)
            }
        }
    }

    /**
     * Requests transient duckable focus suitable for voice assistant speech.
     */
    fun acquireFocus(forConversation: Boolean = false): Boolean = synchronized(focusLock) {
        if (hasFocus) return true
        return try {
            val gainType = if (forConversation) {
                AudioManager.AUDIOFOCUS_GAIN_TRANSIENT
            } else {
                AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK
            }
            val result = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val attrs = AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANT)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
                val req = AudioFocusRequest.Builder(gainType)
                    .setAudioAttributes(attrs)
                    .setAcceptsDelayedFocusGain(false)
                    .setOnAudioFocusChangeListener(focusChangeListener)
                    .build()
                activeFocusRequest = req
                audioManager.requestAudioFocus(req)
            } else {
                @Suppress("DEPRECATION")
                audioManager.requestAudioFocus(
                    focusChangeListener,
                    AudioManager.STREAM_MUSIC,
                    gainType
                )
            }
            hasFocus = result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
            hasFocus
        } catch (e: Exception) {
            Log.w(TAG, "Failed to request audio focus", e)
            false
        }
    }

    /**
     * Releases any held audio focus and clears communication device overrides safely.
     */
    fun abandonFocus() = synchronized(focusLock) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                activeFocusRequest?.let { audioManager.abandonAudioFocusRequest(it) }
                activeFocusRequest = null
            } else {
                @Suppress("DEPRECATION")
                audioManager.abandonAudioFocus(focusChangeListener)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to abandon audio focus", e)
        } finally {
            hasFocus = false
            clearCommunicationRoute()
        }
    }

    /**
     * Returns true when a Bluetooth headset / SCO / A2DP / BLE output device is connected.
     */
    fun isBluetoothOutputConnected(): Boolean {
        return try {
            val outputs = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            outputs.any { device ->
                device.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                    device.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                    (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                        (device.type == AudioDeviceInfo.TYPE_BLE_HEADSET ||
                            device.type == AudioDeviceInfo.TYPE_BLE_SPEAKER))
            }
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Applies optimal output routing for live voice conversation:
     * keeps Bluetooth headset when connected, otherwise prefers speakerphone for hands-free use.
     */
    fun configureRoutingForVoice(preferSpeakerWhenNoBluetooth: Boolean) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val available = audioManager.availableCommunicationDevices
                val btDevice = available.firstOrNull {
                    it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                        it.type == AudioDeviceInfo.TYPE_BLE_HEADSET
                }
                val speaker = available.firstOrNull {
                    it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
                }
                val chosen = when {
                    btDevice != null -> btDevice
                    preferSpeakerWhenNoBluetooth && speaker != null -> speaker
                    else -> null
                }
                if (chosen != null) {
                    audioManager.setCommunicationDevice(chosen)
                }
            } else {
                @Suppress("DEPRECATION")
                if (!isBluetoothOutputConnected() && preferSpeakerWhenNoBluetooth) {
                    audioManager.isSpeakerphoneOn = true
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Unable to adjust audio communication route", e)
        }
    }

    private fun clearCommunicationRoute() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                audioManager.clearCommunicationDevice()
            } else {
                @Suppress("DEPRECATION")
                audioManager.isSpeakerphoneOn = false
            }
        } catch (_: Exception) {
        }
    }

    fun hasAudioFocus(): Boolean = synchronized(focusLock) { hasFocus }
}
