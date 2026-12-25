package com.example.domain.model

enum class OrbState {
    IDLE,
    LISTENING,
    THINKING,
    SPEAKING,
    ERROR
}

enum class LanguageMode(val code: String, val displayName: String, val bcp47: String) {
    AUTO("auto", "Auto (Bangla + English)", "bn-BD"),
    ENGLISH("en", "English", "en-US"),
    BANGLA("bn", "বাংলা (Bangla)", "bn-BD")
}

enum class VoiceGender(val key: String, val label: String) {
    ANY("any", "Default"),
    FEMALE("female", "Female"),
    MALE("male", "Male")
}

enum class VoiceStyle(val key: String, val label: String, val rateMult: Float, val pitchMult: Float) {
    NATURAL("natural", "Natural", 0.98f, 1.0f),
    WARM("warm", "Warm & Calm", 0.92f, 0.96f),
    CRISP("crisp", "Crisp & Fast", 1.10f, 1.02f),
    EXPRESSIVE("expressive", "Expressive", 0.99f, 1.06f)
}

enum class ToolType(val id: String, val title: String, val subtitle: String) {
    WEB_SEARCH("web_search", "Web Search", "Live internet lookup with sources"),
    REMINDER("reminder", "Reminders", "Bangla & English scheduled alerts"),
    CALCULATOR("calculator", "Calculator", "Math, % & financial formulas"),
    NOTES("notes", "Notes", "Voice & text notes stored locally"),
    APP_LAUNCHER("app_launcher", "App Launcher", "Launch installed device apps"),
    DEVICE_SETTINGS("device_settings", "Device Settings", "Wi-Fi, Bluetooth, display & more")
}

data class VoiceOption(
    val id: String,
    val displayName: String,
    val localeTag: String,
    val languageLabel: String,
    val isFemaleHint: Boolean,
    val isNetworkRequired: Boolean,
    val qualityScore: Int = 300,
    val qualityLabel: String = "Standard"
)

data class SourceLink(
    val title: String,
    val url: String,
    val snippet: String = ""
)

data class ChatMessage(
    val id: Long = 0,
    val conversationId: Long,
    val role: String, // "user", "assistant", "tool"
    val content: String,
    val timestamp: Long = System.currentTimeMillis(),
    val detectedLanguage: String = "en",
    val toolName: String? = null,
    val sources: List<SourceLink> = emptyList(),
    val isError: Boolean = false,
    val imagePath: String? = null
)

data class ConversationSummary(
    val id: Long,
    val title: String,
    val lastMessagePreview: String,
    val updatedAt: Long,
    val messageCount: Int
)

data class MemoryItem(
    val id: Long = 0,
    val category: String,
    val content: String,
    val updatedAt: Long = System.currentTimeMillis(),
    val isEnabled: Boolean = true
)

data class NoteItem(
    val id: Long = 0,
    val title: String,
    val content: String,
    val updatedAt: Long = System.currentTimeMillis()
)

data class ReminderItem(
    val id: Long = 0,
    val title: String,
    val triggerAtMillis: Long,
    val isCompleted: Boolean = false,
    val workRequestId: String? = null,
    val createdAt: Long = System.currentTimeMillis()
)

data class LaunchableApp(
    val appName: String,
    val packageName: String
)

data class ConnectedApp(
    val packageName: String,
    val appName: String,
    val alias: String = "",
    val connectedAt: Long = System.currentTimeMillis()
)

data class ConnectedAppEvent(
    val id: Long = 0,
    val packageName: String,
    val appName: String,
    val source: String, // "notification", "shared", "manual"
    val title: String,
    val content: String,
    val timestamp: Long = System.currentTimeMillis(),
    val notificationKey: String? = null
)

data class ConnectedAppMetadata(
    val packageName: String,
    val appName: String,
    val versionName: String,
    val installedAt: Long,
    val updatedAt: Long,
    val isSystemApp: Boolean
)

data class SettingShortcut(
    val id: String,
    val title: String,
    val subtitle: String,
    val action: String
)

data class NovaSettings(
    val languageMode: LanguageMode = LanguageMode.AUTO,
    val selectedVoiceId: String = "",
    val preferredGender: VoiceGender = VoiceGender.FEMALE,
    val voiceStyle: VoiceStyle = VoiceStyle.NATURAL,
    val neuralVoiceEnabled: Boolean = true,
    val neuralVoiceName: String = "Aoede",
    val speechRate: Float = 1.0f,
    val speechPitch: Float = 1.0f,
    val autoSpeakReplies: Boolean = true,
    val wakeWordEnabled: Boolean = false,
    val memoryEnabled: Boolean = true,
    val confirmSensitiveActions: Boolean = true,
    val keepTranscriptHistory: Boolean = true
)

data class PendingConfirmation(
    val title: String,
    val message: String,
    val toolId: String,
    val arguments: Map<String, String>,
    val actionLabel: String = "Proceed",
    val voicePrompt: String = "",
    val isListeningForVoiceConfirm: Boolean = false
)

data class ToolExecutionResult(
    val toolId: String,
    val success: Boolean,
    val summary: String,
    val factualData: String = "",
    val sources: List<SourceLink> = emptyList(),
    val needsClarification: Boolean = false,
    val errorMessage: String? = null,
    val imagePath: String? = null
)

sealed interface ReminderParseResult {
    data class Parsed(val title: String, val triggerAtMillis: Long, val humanTime: String) : ReminderParseResult
    data class Ambiguous(val reason: String, val suggestions: List<String>) : ReminderParseResult
}

data class WakeWordStatus(
    val isRunning: Boolean = false,
    val isSupportedOnDevice: Boolean = true,
    val statusMessage: String = "Tap-to-Talk ready",
    val lastDetectedAt: Long? = null
)
