package com.example.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.domain.model.LanguageMode
import com.example.domain.model.NovaSettings
import com.example.domain.model.VoiceGender
import com.example.domain.model.VoiceStyle
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import java.io.IOException

private val Context.novaDataStore: DataStore<Preferences> by preferencesDataStore(name = "nova_settings")

class UserPreferencesStore(private val context: Context) {
    private object Keys {
        val LANGUAGE_MODE = stringPreferencesKey("language_mode")
        val VOICE_ID = stringPreferencesKey("selected_voice_id")
        val PREFERRED_GENDER = stringPreferencesKey("preferred_gender")
        val VOICE_STYLE = stringPreferencesKey("voice_style")
        val NEURAL_VOICE_ENABLED = booleanPreferencesKey("neural_voice_enabled")
        val NEURAL_VOICE_NAME = stringPreferencesKey("neural_voice_name")
        val SPEECH_RATE = floatPreferencesKey("speech_rate")
        val SPEECH_PITCH = floatPreferencesKey("speech_pitch")
        val AUTO_SPEAK = booleanPreferencesKey("auto_speak_replies")
        val WAKE_WORD_ENABLED = booleanPreferencesKey("wake_word_enabled")
        val MEMORY_ENABLED = booleanPreferencesKey("memory_enabled")
        val CONFIRM_SENSITIVE = booleanPreferencesKey("confirm_sensitive_actions")
        val KEEP_HISTORY = booleanPreferencesKey("keep_transcript_history")
    }

    val settingsFlow: Flow<NovaSettings> = context.novaDataStore.data
        .catch { e ->
            if (e is IOException) emit(emptyPreferences()) else throw e
        }
        .map { prefs ->
            NovaSettings(
                languageMode = LanguageMode.entries.firstOrNull {
                    it.code == prefs[Keys.LANGUAGE_MODE]
                } ?: LanguageMode.AUTO,
                selectedVoiceId = prefs[Keys.VOICE_ID].orEmpty(),
                preferredGender = VoiceGender.entries.firstOrNull {
                    it.key == prefs[Keys.PREFERRED_GENDER]
                } ?: VoiceGender.FEMALE,
                voiceStyle = VoiceStyle.entries.firstOrNull {
                    it.key == prefs[Keys.VOICE_STYLE]
                } ?: VoiceStyle.NATURAL,
                neuralVoiceEnabled = prefs[Keys.NEURAL_VOICE_ENABLED] ?: true,
                neuralVoiceName = prefs[Keys.NEURAL_VOICE_NAME] ?: "Aoede",
                speechRate = (prefs[Keys.SPEECH_RATE] ?: 1.0f).coerceIn(0.6f, 1.8f),
                speechPitch = (prefs[Keys.SPEECH_PITCH] ?: 1.0f).coerceIn(0.7f, 1.4f),
                autoSpeakReplies = prefs[Keys.AUTO_SPEAK] ?: true,
                wakeWordEnabled = prefs[Keys.WAKE_WORD_ENABLED] ?: false,
                memoryEnabled = prefs[Keys.MEMORY_ENABLED] ?: true,
                confirmSensitiveActions = prefs[Keys.CONFIRM_SENSITIVE] ?: true,
                keepTranscriptHistory = prefs[Keys.KEEP_HISTORY] ?: true
            )
        }

    suspend fun update(transform: (NovaSettings) -> NovaSettings) {
        context.novaDataStore.edit { prefs ->
            val current = NovaSettings(
                languageMode = LanguageMode.entries.firstOrNull { it.code == prefs[Keys.LANGUAGE_MODE] } ?: LanguageMode.AUTO,
                selectedVoiceId = prefs[Keys.VOICE_ID].orEmpty(),
                preferredGender = VoiceGender.entries.firstOrNull { it.key == prefs[Keys.PREFERRED_GENDER] } ?: VoiceGender.FEMALE,
                voiceStyle = VoiceStyle.entries.firstOrNull { it.key == prefs[Keys.VOICE_STYLE] } ?: VoiceStyle.NATURAL,
                neuralVoiceEnabled = prefs[Keys.NEURAL_VOICE_ENABLED] ?: true,
                neuralVoiceName = prefs[Keys.NEURAL_VOICE_NAME] ?: "Aoede",
                speechRate = prefs[Keys.SPEECH_RATE] ?: 1.0f,
                speechPitch = prefs[Keys.SPEECH_PITCH] ?: 1.0f,
                autoSpeakReplies = prefs[Keys.AUTO_SPEAK] ?: true,
                wakeWordEnabled = prefs[Keys.WAKE_WORD_ENABLED] ?: false,
                memoryEnabled = prefs[Keys.MEMORY_ENABLED] ?: true,
                confirmSensitiveActions = prefs[Keys.CONFIRM_SENSITIVE] ?: true,
                keepTranscriptHistory = prefs[Keys.KEEP_HISTORY] ?: true
            )
            val updated = transform(current)
            prefs[Keys.LANGUAGE_MODE] = updated.languageMode.code
            prefs[Keys.VOICE_ID] = updated.selectedVoiceId
            prefs[Keys.PREFERRED_GENDER] = updated.preferredGender.key
            prefs[Keys.VOICE_STYLE] = updated.voiceStyle.key
            prefs[Keys.NEURAL_VOICE_ENABLED] = updated.neuralVoiceEnabled
            prefs[Keys.NEURAL_VOICE_NAME] = updated.neuralVoiceName
            prefs[Keys.SPEECH_RATE] = updated.speechRate.coerceIn(0.6f, 1.8f)
            prefs[Keys.SPEECH_PITCH] = updated.speechPitch.coerceIn(0.7f, 1.4f)
            prefs[Keys.AUTO_SPEAK] = updated.autoSpeakReplies
            prefs[Keys.WAKE_WORD_ENABLED] = updated.wakeWordEnabled
            prefs[Keys.MEMORY_ENABLED] = updated.memoryEnabled
            prefs[Keys.CONFIRM_SENSITIVE] = updated.confirmSensitiveActions
            prefs[Keys.KEEP_HISTORY] = updated.keepTranscriptHistory
        }
    }
}
