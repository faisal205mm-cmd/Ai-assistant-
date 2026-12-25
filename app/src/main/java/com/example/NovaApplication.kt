package com.example

import android.app.Application
import com.example.ai.GeminiAiService
import com.example.core.ApiKeyStore
import com.example.data.local.NovaDatabase
import com.example.data.local.UserPreferencesStore
import com.example.data.repository.NovaRepository
import com.example.tools.AppActionTool
import com.example.tools.AppLauncherTool
import com.example.tools.CalculatorTool
import com.example.tools.DeviceAssistantTool
import com.example.tools.DeviceSettingsTool
import com.example.tools.NotesTool
import com.example.tools.ReminderTool
import com.example.tools.ToolRegistry
import com.example.tools.WebSearchTool
import com.example.voice.AndroidVoiceEngine
import com.example.voice.AudioOutputManager
import com.example.voice.VoiceOrchestrator
import com.example.wakeword.HeyNovaWakeWordEngine
import com.example.workers.NovaNotificationChannels

/**
 * Application entry holding lightweight constructor-injected dependencies.
 * NOTE: Firebase App Check is intentionally NOT initialized here; it runs inside
 * MainActivity.onCreate() with the launch Intent per Firebase AI Logic contract.
 */
class NovaApplication : Application() {
    val apiKeyStore by lazy { ApiKeyStore(this) }
    val database by lazy { NovaDatabase.getInstance(this) }
    val preferencesStore by lazy { UserPreferencesStore(this) }
    val repository by lazy { NovaRepository(database, preferencesStore) }
    val geminiService by lazy { GeminiAiService(customApiKeyProvider = { apiKeyStore.getGeminiApiKey() }) }
    val audioOutputManager by lazy { AudioOutputManager(this) }
    val voiceEngine by lazy { AndroidVoiceEngine(this, audioOutputManager) }
    val wakeWordEngine by lazy { HeyNovaWakeWordEngine(this) }

    val webSearchTool by lazy { WebSearchTool() }
    val reminderTool by lazy { ReminderTool(this, repository) }
    val calculatorTool by lazy { CalculatorTool() }
    val notesTool by lazy { NotesTool(repository) }
    val appLauncherTool by lazy { AppLauncherTool(this, repository) }
    val appActionTool by lazy { AppActionTool(this, repository) }
    val deviceSettingsTool by lazy { DeviceSettingsTool(this) }
    val deviceAssistantTool by lazy { DeviceAssistantTool(this) }

    val toolRegistry by lazy {
        ToolRegistry(
            listOf(
                webSearchTool,
                reminderTool,
                calculatorTool,
                notesTool,
                appLauncherTool,
                appActionTool,
                deviceSettingsTool,
                deviceAssistantTool
            )
        )
    }

    val voiceOrchestrator by lazy {
        VoiceOrchestrator(
            context = this,
            audioOutputManager = audioOutputManager,
            fallbackVoiceEngine = voiceEngine,
            toolRegistry = toolRegistry
        )
    }

    override fun onCreate() {
        super.onCreate()
        com.example.tools.OpenAiImageGenerator.customKeyProvider = { apiKeyStore.getOpenAiApiKey() }
        NovaNotificationChannels.ensureCreated(this)
    }
}
