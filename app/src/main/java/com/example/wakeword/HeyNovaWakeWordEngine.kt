package com.example.wakeword

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.speech.SpeechRecognizer
import androidx.core.content.ContextCompat
import com.example.core.NovaConstants
import com.example.domain.engine.WakeWordEngine
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Coordinates WakeWordService lifecycle and reports honest on-device capability.
 * Never streams audio continuously to the cloud when on-device recognition is unavailable.
 */
class HeyNovaWakeWordEngine(private val context: Context) : WakeWordEngine {
    private val _isActive = MutableStateFlow(false)
    override val isActive: StateFlow<Boolean> = _isActive.asStateFlow()

    override val isSupported: Boolean
        get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            SpeechRecognizer.isOnDeviceRecognitionAvailable(context)

    private val _statusMessage = MutableStateFlow(
        if (isSupported) "On-device \"Hey Nova\" ready"
        else "On-device wake-word unavailable on this Android version/device. Use Tap-to-Talk instead."
    )
    override val statusMessage: StateFlow<String> = _statusMessage.asStateFlow()

    private var wakeCallback: (() -> Unit)? = null
    private var receiverRegistered = false

    private val wakeReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            if (intent?.action == NovaConstants.ACTION_WAKEWORD_DETECTED) {
                wakeCallback?.invoke()
            }
        }
    }

    override fun start(onWakeDetected: () -> Unit): Result<Unit> {
        val micGranted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (!micGranted) {
            val msg = "Microphone permission is required for \"Hey Nova\" Wake Word mode."
            _statusMessage.value = msg
            return Result.failure(SecurityException(msg))
        }

        if (!isSupported) {
            val msg = "On-device wake-word detection is not supported on this device/OS. NOVA AI will not stream continuous audio to the cloud — please use Tap-to-Talk."
            _statusMessage.value = msg
            _isActive.value = false
            return Result.failure(UnsupportedOperationException(msg))
        }

        wakeCallback = onWakeDetected
        if (!receiverRegistered) {
            val filter = IntentFilter(NovaConstants.ACTION_WAKEWORD_DETECTED)
            ContextCompat.registerReceiver(context, wakeReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
            receiverRegistered = true
        }

        return try {
            val serviceIntent = Intent(context, WakeWordService::class.java)
            ContextCompat.startForegroundService(context, serviceIntent)
            _isActive.value = true
            _statusMessage.value = "Listening on-device for \"Hey Nova\""
            Result.success(Unit)
        } catch (e: Exception) {
            val msg = "Foreground wake-word service blocked by OS restrictions (${e.localizedMessage ?: "error"}). Use Tap-to-Talk."
            _statusMessage.value = msg
            _isActive.value = false
            Result.failure(e)
        }
    }

    override fun stop() {
        try {
            context.stopService(Intent(context, WakeWordService::class.java))
        } catch (_: Exception) {
        }
        if (receiverRegistered) {
            try {
                context.unregisterReceiver(wakeReceiver)
            } catch (_: Exception) {
            }
            receiverRegistered = false
        }
        _isActive.value = false
        _statusMessage.value = if (isSupported) "Wake-word stopped · Tap-to-Talk ready"
        else "On-device wake-word unavailable · Use Tap-to-Talk"
    }
}
