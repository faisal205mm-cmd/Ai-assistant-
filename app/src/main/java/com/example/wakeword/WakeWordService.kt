package com.example.wakeword

import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.example.MainActivity
import com.example.R
import com.example.core.NovaConstants
import com.example.workers.NovaNotificationChannels

private const val TAG = "WakeWordService"

/**
 * Android-compliant foreground microphone service for on-device "Hey Nova" wake-word monitoring.
 * Uses strictly on-device SpeechRecognizer (API 31+) so microphone audio is NOT continuously
 * streamed to the cloud. Stops cleanly on Stop action or when on-device recognition is unavailable.
 */
class WakeWordService : Service() {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    private var running = false

    private val wakePhrases = listOf("hey nova", "hi nova", "ok nova", "হেই নোভা", "হ্যালো নোভা", "নোভা")

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == NovaConstants.ACTION_STOP_WAKEWORD) {
            stopSelf()
            return START_NOT_STICKY
        }

        NovaNotificationChannels.ensureCreated(this)
        val notification = buildNotification()

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                ServiceCompat.startForeground(
                    this,
                    NovaConstants.WAKEWORD_NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                )
            } else {
                startForeground(NovaConstants.WAKEWORD_NOTIFICATION_ID, notification)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Unable to start foreground microphone service", e)
            stopSelf()
            return START_NOT_STICKY
        }

        if (!running) {
            running = true
            if (supportsOnDeviceRecognition()) {
                startOnDeviceLoop()
            } else {
                Log.w(TAG, "On-device speech recognizer unavailable; stopping to avoid cloud audio streaming.")
                stopSelf()
            }
        }

        return START_NOT_STICKY
    }

    private fun supportsOnDeviceRecognition(): Boolean {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            SpeechRecognizer.isOnDeviceRecognitionAvailable(this)
    }

    private fun startOnDeviceLoop() {
        if (!running || Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        mainHandler.post {
            try {
                recognizer?.destroy()
                recognizer = SpeechRecognizer.createOnDeviceSpeechRecognizer(this).apply {
                    setRecognitionListener(object : RecognitionListener {
                        override fun onReadyForSpeech(params: Bundle?) = Unit
                        override fun onBeginningOfSpeech() = Unit
                        override fun onRmsChanged(rmsdB: Float) = Unit
                        override fun onBufferReceived(buffer: ByteArray?) = Unit
                        override fun onEndOfSpeech() = Unit

                        override fun onError(error: Int) {
                            if (running) {
                                mainHandler.postDelayed({ startOnDeviceLoop() }, 650L)
                            }
                        }

                        override fun onResults(results: Bundle?) {
                            val heard = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                                ?.joinToString(" ")?.lowercase().orEmpty()
                            if (wakePhrases.any { it in heard }) {
                                emitWakeDetected()
                            }
                            if (running) {
                                mainHandler.postDelayed({ startOnDeviceLoop() }, 500L)
                            }
                        }

                        override fun onPartialResults(partialResults: Bundle?) {
                            val heard = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                                ?.joinToString(" ")?.lowercase().orEmpty()
                            if (wakePhrases.any { it in heard }) {
                                emitWakeDetected()
                            }
                        }

                        override fun onEvent(eventType: Int, params: Bundle?) = Unit
                    })
                }

                val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                    putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
                }
                recognizer?.startListening(intent)
            } catch (e: Exception) {
                Log.e(TAG, "On-device wake-word loop error", e)
                stopSelf()
            }
        }
    }

    private fun emitWakeDetected() {
        val wakeIntent = Intent(NovaConstants.ACTION_WAKEWORD_DETECTED).setPackage(packageName)
        sendBroadcast(wakeIntent)

        val openApp = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra("from_wakeword", true)
        }
        startActivity(openApp)
    }

    private fun buildNotification() = NotificationCompat.Builder(this, NovaConstants.CHANNEL_WAKEWORD_ID)
        .setSmallIcon(R.mipmap.ic_launcher)
        .setContentTitle(getString(R.string.wakeword_notif_title))
        .setContentText(getString(R.string.wakeword_notif_body))
        .setOngoing(true)
        .setPriority(NotificationCompat.PRIORITY_LOW)
        .setContentIntent(
            PendingIntent.getActivity(
                this,
                0,
                Intent(this, MainActivity::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        )
        .addAction(
            0,
            getString(R.string.action_stop),
            PendingIntent.getService(
                this,
                1,
                Intent(this, WakeWordService::class.java).apply {
                    action = NovaConstants.ACTION_STOP_WAKEWORD
                },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        )
        .build()

    override fun onDestroy() {
        running = false
        mainHandler.post {
            try {
                recognizer?.destroy()
                recognizer = null
            } catch (_: Exception) {
            }
        }
        super.onDestroy()
    }
}
