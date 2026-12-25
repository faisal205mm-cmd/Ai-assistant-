package com.example.ui.screens

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.size
import com.example.domain.model.LanguageMode
import com.example.domain.model.NovaSettings
import com.example.domain.model.VoiceGender
import com.example.domain.model.VoiceOption
import com.example.domain.model.VoiceStyle
import com.example.ui.components.GlassCard
import com.example.ui.components.SectionHeader
import com.example.ui.theme.ElectricViolet
import com.example.ui.theme.NovaCyan
import com.example.ui.theme.NovaError
import com.example.ui.theme.NovaErrorSoft
import com.example.ui.theme.NovaSuccess
import com.example.ui.theme.NovaSurfaceElevated
import com.example.voice.GeminiNeuralTtsEngine
import java.util.Locale

@Composable
fun SettingsScreen(
    settings: NovaSettings,
    availableVoices: List<VoiceOption>,
    wakeWordActive: Boolean,
    wakeWordSupported: Boolean,
    wakeWordStatus: String,
    micPermissionGranted: Boolean,
    notifPermissionGranted: Boolean,
    hasCustomApiKey: Boolean = false,
    customApiKeyMask: String = "",
    isTestingApiKey: Boolean = false,
    apiKeyFeedback: Pair<Boolean, String>? = null,
    onSaveApiKey: (String, () -> Unit) -> Unit = { _, _ -> },
    onTestApiKey: (String) -> Unit = {},
    onClearApiKey: () -> Unit = {},
    hasOpenAiApiKey: Boolean = false,
    openAiApiKeyMask: String = "",
    isTestingOpenAiKey: Boolean = false,
    openAiKeyFeedback: Pair<Boolean, String>? = null,
    onSaveOpenAiApiKey: (String, () -> Unit) -> Unit = { _, _ -> },
    onTestOpenAiApiKey: (String) -> Unit = {},
    onClearOpenAiApiKey: () -> Unit = {},
    onUpdateSettings: ((NovaSettings) -> NovaSettings) -> Unit,
    onPreviewVoice: () -> Unit,
    onRefreshVoices: () -> Unit,
    activeEngineName: String = "System TTS",
    hasBanglaVoice: Boolean = false,
    onDownloadVoicePack: () -> Unit = {},
    onToggleWakeWord: (Boolean) -> Unit,
    onRequestMicPermission: () -> Unit,
    onRequestNotifPermission: () -> Unit,
    onClearChats: () -> Unit,
    onClearMemories: () -> Unit
) {
    var confirmClearChats by remember { mutableStateOf(false) }
    var confirmClearMemories by remember { mutableStateOf(false) }
    var apiKeyDraft by remember { mutableStateOf("") }
    var showApiKey by remember { mutableStateOf(false) }
    var openAiKeyDraft by remember { mutableStateOf("") }
    var showOpenAiKey by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .widthIn(max = 680.dp)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        SectionHeader(
            title = "Settings",
            subtitle = "Voice, language, wake word & privacy controls"
        )

        // 1. Language Settings
        GlassCard(modifier = Modifier.fillMaxWidth()) {
            Text("Language Mode", style = MaterialTheme.typography.titleMedium)
            Spacer(modifier = Modifier.height(6.dp))
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                LanguageMode.entries.forEach { mode ->
                    FilterChip(
                        selected = settings.languageMode == mode,
                        onClick = { onUpdateSettings { it.copy(languageMode = mode) } },
                        label = { Text(mode.displayName) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = ElectricViolet,
                            selectedLabelColor = Color.White
                        )
                    )
                }
            }
        }

        // 2. Voice Selection & Tuning
        GlassCard(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("Voice System", style = MaterialTheme.typography.titleMedium)
                IconButton(onClick = onRefreshVoices) {
                    Icon(Icons.Default.Refresh, contentDescription = "Refresh installed voices", tint = NovaCyan)
                }
            }
            Text(
                text = if (settings.neuralVoiceEnabled) {
                    "Studio AI neural voice delivers natural human-like Bangla & English, with Google Speech Services offline fallback."
                } else {
                    "Uses neural voices installed on your device (Google Speech Services preferred for natural Bangla & English)."
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(8.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Studio AI Voice (Ultra-Natural)", style = MaterialTheme.typography.bodyLarge)
                    Text(
                        text = "Natural human female/male speech via cloud AI",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = settings.neuralVoiceEnabled,
                    onCheckedChange = { checked -> onUpdateSettings { it.copy(neuralVoiceEnabled = checked) } },
                    colors = SwitchDefaults.colors(checkedTrackColor = ElectricViolet),
                    modifier = Modifier.testTag("studio_voice_switch")
                )
            }

            if (settings.neuralVoiceEnabled) {
                val orderedPersonas = remember(settings.preferredGender) {
                    when (settings.preferredGender) {
                        VoiceGender.MALE -> GeminiNeuralTtsEngine.personas.filter { !it.isFemale } +
                            GeminiNeuralTtsEngine.personas.filter { it.isFemale }
                        else -> GeminiNeuralTtsEngine.personas.filter { it.isFemale } +
                            GeminiNeuralTtsEngine.personas.filter { !it.isFemale }
                    }
                }
                val activePersonaId = GeminiNeuralTtsEngine.resolvePersonaName(settings)
                Spacer(modifier = Modifier.height(6.dp))
                Text("AI Voice Persona", style = MaterialTheme.typography.labelLarge, color = NovaCyan)
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    orderedPersonas.forEach { persona ->
                        FilterChip(
                            selected = activePersonaId == persona.id,
                            onClick = {
                                onUpdateSettings { cur ->
                                    cur.copy(
                                        neuralVoiceName = persona.id,
                                        preferredGender = if (persona.isFemale) VoiceGender.FEMALE else VoiceGender.MALE
                                    )
                                }
                            },
                            label = { Text("${persona.label} · ${persona.subtitle}") },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = ElectricViolet,
                                selectedLabelColor = Color.White
                            ),
                            modifier = Modifier.testTag("persona_chip_${persona.id.lowercase()}")
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(8.dp))

            Surface(
                color = NovaSurfaceElevated,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = if (settings.neuralVoiceEnabled || hasBanglaVoice) Icons.Default.CheckCircle else Icons.Default.ErrorOutline,
                        contentDescription = null,
                        tint = if (settings.neuralVoiceEnabled || hasBanglaVoice) NovaSuccess else NovaErrorSoft,
                        modifier = Modifier.size(20.dp)
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Engine: $activeEngineName",
                            style = MaterialTheme.typography.labelLarge
                        )
                        Text(
                            text = when {
                                settings.neuralVoiceEnabled && hasBanglaVoice ->
                                    "Studio AI Female Voice active · Offline Bangla backup ready"
                                settings.neuralVoiceEnabled ->
                                    "Studio AI Voice active (online) · Offline pack optional"
                                hasBanglaVoice ->
                                    "Bangla & English voices ready (HD ranked first)"
                                else ->
                                    "Bangla voice pack missing · Install for natural speech"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(8.dp))

            // Gender Filter
            Text("Preferred Voice", style = MaterialTheme.typography.labelLarge, color = NovaCyan)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                VoiceGender.entries.forEach { g ->
                    FilterChip(
                        selected = settings.preferredGender == g,
                        onClick = { onUpdateSettings { it.copy(preferredGender = g, selectedVoiceId = "") } },
                        label = { Text(g.label) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = ElectricViolet,
                            selectedLabelColor = Color.White
                        )
                    )
                }
            }

            // Style
            Spacer(modifier = Modifier.height(6.dp))
            Text("Speaking Style", style = MaterialTheme.typography.labelLarge, color = NovaCyan)
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                VoiceStyle.entries.forEach { st ->
                    FilterChip(
                        selected = settings.voiceStyle == st,
                        onClick = { onUpdateSettings { it.copy(voiceStyle = st) } },
                        label = { Text(st.label) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = ElectricViolet,
                            selectedLabelColor = Color.White
                        )
                    )
                }
            }

            // Specific device voices list (Bangla HD first, then English HD)
            if (availableVoices.isNotEmpty()) {
                Spacer(modifier = Modifier.height(8.dp))
                Text("Available Device Voices (${availableVoices.size})", style = MaterialTheme.typography.labelLarge, color = NovaCyan)
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    availableVoices.take(16).forEach { v ->
                        FilterChip(
                            selected = settings.selectedVoiceId == v.id,
                            onClick = {
                                onUpdateSettings { cur ->
                                    cur.copy(selectedVoiceId = if (cur.selectedVoiceId == v.id) "" else v.id)
                                }
                            },
                            label = { Text(v.displayName) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = ElectricViolet,
                                selectedLabelColor = Color.White
                            )
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = "Speaking Speed: ${String.format(Locale.US, "%.2fx", settings.speechRate)}",
                style = MaterialTheme.typography.bodyMedium
            )
            Slider(
                value = settings.speechRate,
                onValueChange = { rate -> onUpdateSettings { it.copy(speechRate = rate) } },
                valueRange = 0.6f..1.8f,
                colors = SliderDefaults.colors(thumbColor = NovaCyan, activeTrackColor = ElectricViolet)
            )

            Text(
                text = "Voice Pitch: ${String.format(Locale.US, "%.2f", settings.speechPitch)}",
                style = MaterialTheme.typography.bodyMedium
            )
            Slider(
                value = settings.speechPitch,
                onValueChange = { pitch -> onUpdateSettings { it.copy(speechPitch = pitch) } },
                valueRange = 0.7f..1.4f,
                colors = SliderDefaults.colors(thumbColor = NovaCyan, activeTrackColor = ElectricViolet)
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Auto-speak replies", style = MaterialTheme.typography.bodyLarge)
                Switch(
                    checked = settings.autoSpeakReplies,
                    onCheckedChange = { checked -> onUpdateSettings { it.copy(autoSpeakReplies = checked) } },
                    colors = SwitchDefaults.colors(checkedTrackColor = ElectricViolet)
                )
            }

            Spacer(modifier = Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Button(
                    onClick = onPreviewVoice,
                    colors = ButtonDefaults.buttonColors(containerColor = ElectricViolet),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("preview_voice_button")
                ) {
                    Icon(Icons.Default.PlayArrow, contentDescription = null)
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Preview")
                }
                OutlinedButton(
                    onClick = onDownloadVoicePack,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("download_voice_button")
                ) {
                    Icon(Icons.Default.Download, contentDescription = null)
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("HD Voices")
                }
            }
        }

        // 3. Wake Word ("Hey Nova")
        GlassCard(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Wake Word (\"Hey Nova\")", style = MaterialTheme.typography.titleMedium)
                    Text(
                        text = wakeWordStatus,
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (wakeWordActive) NovaSuccess
                        else if (!wakeWordSupported) NovaErrorSoft
                        else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = wakeWordActive,
                    onCheckedChange = onToggleWakeWord,
                    modifier = Modifier.testTag("wakeword_switch"),
                    colors = SwitchDefaults.colors(checkedTrackColor = ElectricViolet)
                )
            }
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "Uses strictly on-device recognition inside an Android foreground microphone service with a persistent Stop notification. Audio is never continuously streamed to the cloud. Tap-to-Talk is always available as a fallback.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        // 4. Permissions
        GlassCard(modifier = Modifier.fillMaxWidth()) {
            Text("Permissions", style = MaterialTheme.typography.titleMedium)
            Spacer(modifier = Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Default.Mic, contentDescription = null, tint = if (micPermissionGranted) NovaSuccess else NovaError)
                    Text(if (micPermissionGranted) "Microphone: Granted" else "Microphone: Denied")
                }
                if (!micPermissionGranted) {
                    OutlinedButton(onClick = onRequestMicPermission) { Text("Grant") }
                }
            }
            Spacer(modifier = Modifier.height(6.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Default.Notifications, contentDescription = null, tint = if (notifPermissionGranted) NovaSuccess else NovaErrorSoft)
                    Text(if (notifPermissionGranted) "Notifications: Granted" else "Notifications: Off")
                }
                if (!notifPermissionGranted) {
                    OutlinedButton(onClick = onRequestNotifPermission) { Text("Grant") }
                }
            }
        }

        // 5. Privacy & Safety
        GlassCard(modifier = Modifier.fillMaxWidth()) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Default.Security, contentDescription = null, tint = NovaCyan)
                Text("Privacy & Safety", style = MaterialTheme.typography.titleMedium)
            }
            Spacer(modifier = Modifier.height(8.dp))
            SettingToggleRow(
                title = "Confirm before opening apps/settings",
                checked = settings.confirmSensitiveActions,
                onCheckedChange = { c -> onUpdateSettings { it.copy(confirmSensitiveActions = c) } }
            )
            SettingToggleRow(
                title = "Save conversation transcripts locally",
                checked = settings.keepTranscriptHistory,
                onCheckedChange = { c -> onUpdateSettings { it.copy(keepTranscriptHistory = c) } }
            )
            SettingToggleRow(
                title = "Use approved long-term memory",
                checked = settings.memoryEnabled,
                onCheckedChange = { c -> onUpdateSettings { it.copy(memoryEnabled = c) } }
            )
        }

        // 6. AI Engine Configuration & Gemini API Key Bar
        GlassCard(modifier = Modifier.fillMaxWidth()) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Default.VerifiedUser, contentDescription = null, tint = NovaCyan)
                Text("AI Engine Configuration", style = MaterialTheme.typography.titleMedium)
            }
            Spacer(modifier = Modifier.height(8.dp))

            // Active Provider Status Badge
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = if (hasCustomApiKey) NovaSuccess.copy(alpha = 0.14f) else NovaCyan.copy(alpha = 0.12f),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = if (hasCustomApiKey) Icons.Default.Key else Icons.Default.VerifiedUser,
                        contentDescription = null,
                        tint = if (hasCustomApiKey) NovaSuccess else NovaCyan,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = if (hasCustomApiKey) {
                            "Custom API Key Active · $customApiKeyMask"
                        } else {
                            "Default · Firebase AI Logic (No key needed)"
                        },
                        style = MaterialTheme.typography.labelLarge,
                        color = if (hasCustomApiKey) NovaSuccess else NovaCyan
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))
            Text(
                text = "Gemini API Key (Optional)",
                style = MaterialTheme.typography.labelLarge
            )
            Spacer(modifier = Modifier.height(6.dp))

            OutlinedTextField(
                value = apiKeyDraft,
                onValueChange = { apiKeyDraft = it },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("gemini_api_key_input"),
                singleLine = true,
                placeholder = {
                    Text(
                        if (hasCustomApiKey) "Enter new key to replace saved key"
                        else "Paste your Gemini API key"
                    )
                },
                leadingIcon = {
                    Icon(Icons.Default.Key, contentDescription = null, tint = NovaCyan)
                },
                trailingIcon = {
                    IconButton(
                        onClick = { showApiKey = !showApiKey },
                        modifier = Modifier.testTag("toggle_api_key_visibility")
                    ) {
                        Icon(
                            imageVector = if (showApiKey) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                            contentDescription = if (showApiKey) "Hide API key" else "Show API key",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                visualTransformation = if (showApiKey) VisualTransformation.None else PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Password,
                    autoCorrectEnabled = false,
                    imeAction = ImeAction.Done
                ),
                keyboardActions = KeyboardActions(
                    onDone = {
                        if (apiKeyDraft.isNotBlank()) {
                            onSaveApiKey(apiKeyDraft) {
                                apiKeyDraft = ""
                                showApiKey = false
                            }
                        }
                    }
                ),
                shape = RoundedCornerShape(14.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = NovaCyan,
                    unfocusedBorderColor = Color.White.copy(alpha = 0.2f),
                    focusedTextColor = Color.White,
                    unfocusedTextColor = Color.White,
                    cursorColor = NovaCyan
                )
            )

            apiKeyFeedback?.let { (isError, msg) ->
                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = if (isError) Icons.Default.ErrorOutline else Icons.Default.CheckCircle,
                        contentDescription = null,
                        tint = if (isError) NovaError else NovaSuccess,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = msg,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (isError) NovaErrorSoft else NovaSuccess
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = {
                        onSaveApiKey(apiKeyDraft) {
                            apiKeyDraft = ""
                            showApiKey = false
                        }
                    },
                    enabled = apiKeyDraft.isNotBlank() && !isTestingApiKey,
                    colors = ButtonDefaults.buttonColors(containerColor = ElectricViolet),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("save_api_key_button")
                ) {
                    Text("Save")
                }

                OutlinedButton(
                    onClick = { onTestApiKey(apiKeyDraft) },
                    enabled = (apiKeyDraft.isNotBlank() || hasCustomApiKey) && !isTestingApiKey,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("test_api_key_button")
                ) {
                    if (isTestingApiKey) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = NovaCyan
                        )
                    } else {
                        Text("Test")
                    }
                }

                if (hasCustomApiKey) {
                    OutlinedButton(
                        onClick = {
                            apiKeyDraft = ""
                            showApiKey = false
                            onClearApiKey()
                        },
                        enabled = !isTestingApiKey,
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = NovaError),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("clear_api_key_button")
                    ) {
                        Text("Remove")
                    }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = "Encrypted on this device with Android Keystore and sent only in the x-goog-api-key header to Google Gemini. Primary: gemini-3.5-flash-lite (Fast) · Fallback: gemini-4-hydrogen.",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Spacer(modifier = Modifier.height(16.dp))
            HorizontalDivider(color = Color.White.copy(alpha = 0.12f))
            Spacer(modifier = Modifier.height(14.dp))

            // OpenAI API Key Bar (directly below Gemini API Key bar)
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = if (hasOpenAiApiKey) NovaSuccess.copy(alpha = 0.14f) else ElectricViolet.copy(alpha = 0.14f),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = if (hasOpenAiApiKey) Icons.Default.Key else Icons.Default.VerifiedUser,
                        contentDescription = null,
                        tint = if (hasOpenAiApiKey) NovaSuccess else NovaCyan,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = if (hasOpenAiApiKey) {
                            "OpenAI API Key Active · $openAiApiKeyMask"
                        } else {
                            "OpenAI / ChatGPT Images · Not configured"
                        },
                        style = MaterialTheme.typography.labelLarge,
                        color = if (hasOpenAiApiKey) NovaSuccess else NovaCyan
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))
            Text(
                text = "OpenAI API Key (Optional)",
                style = MaterialTheme.typography.labelLarge
            )
            Spacer(modifier = Modifier.height(6.dp))

            OutlinedTextField(
                value = openAiKeyDraft,
                onValueChange = { openAiKeyDraft = it },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("openai_api_key_input"),
                singleLine = true,
                placeholder = {
                    Text(
                        if (hasOpenAiApiKey) "Enter new key to replace saved OpenAI key"
                        else "Paste your OpenAI API key (sk-...)"
                    )
                },
                leadingIcon = {
                    Icon(Icons.Default.Key, contentDescription = null, tint = ElectricViolet)
                },
                trailingIcon = {
                    IconButton(
                        onClick = { showOpenAiKey = !showOpenAiKey },
                        modifier = Modifier.testTag("toggle_openai_api_key_visibility")
                    ) {
                        Icon(
                            imageVector = if (showOpenAiKey) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                            contentDescription = if (showOpenAiKey) "Hide OpenAI API key" else "Show OpenAI API key",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                visualTransformation = if (showOpenAiKey) VisualTransformation.None else PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Password,
                    autoCorrectEnabled = false,
                    imeAction = ImeAction.Done
                ),
                keyboardActions = KeyboardActions(
                    onDone = {
                        if (openAiKeyDraft.isNotBlank()) {
                            onSaveOpenAiApiKey(openAiKeyDraft) {
                                openAiKeyDraft = ""
                                showOpenAiKey = false
                            }
                        }
                    }
                ),
                shape = RoundedCornerShape(14.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = NovaCyan,
                    unfocusedBorderColor = Color.White.copy(alpha = 0.2f),
                    focusedTextColor = Color.White,
                    unfocusedTextColor = Color.White,
                    cursorColor = NovaCyan
                )
            )

            openAiKeyFeedback?.let { (isError, msg) ->
                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = if (isError) Icons.Default.ErrorOutline else Icons.Default.CheckCircle,
                        contentDescription = null,
                        tint = if (isError) NovaError else NovaSuccess,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = msg,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (isError) NovaErrorSoft else NovaSuccess
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = {
                        onSaveOpenAiApiKey(openAiKeyDraft) {
                            openAiKeyDraft = ""
                            showOpenAiKey = false
                        }
                    },
                    enabled = openAiKeyDraft.isNotBlank() && !isTestingOpenAiKey,
                    colors = ButtonDefaults.buttonColors(containerColor = ElectricViolet),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("save_openai_api_key_button")
                ) {
                    Text("Save")
                }

                OutlinedButton(
                    onClick = { onTestOpenAiApiKey(openAiKeyDraft) },
                    enabled = (openAiKeyDraft.isNotBlank() || hasOpenAiApiKey) && !isTestingOpenAiKey,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("test_openai_api_key_button")
                ) {
                    if (isTestingOpenAiKey) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = NovaCyan
                        )
                    } else {
                        Text("Test")
                    }
                }

                if (hasOpenAiApiKey) {
                    OutlinedButton(
                        onClick = {
                            openAiKeyDraft = ""
                            showOpenAiKey = false
                            onClearOpenAiApiKey()
                        },
                        enabled = !isTestingOpenAiKey,
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = NovaError),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("clear_openai_api_key_button")
                    ) {
                        Text("Remove")
                    }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = "Encrypted on this device with Android Keystore and used only for OpenAI/ChatGPT image generation (gpt-image-1 / dall-e-3).",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        // 7. Data Management
        GlassCard(modifier = Modifier.fillMaxWidth()) {
            Text("Data Management", style = MaterialTheme.typography.titleMedium)
            Spacer(modifier = Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(
                    onClick = { confirmClearChats = true },
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = NovaError)
                ) {
                    Icon(Icons.Default.DeleteForever, contentDescription = null)
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Clear Chats")
                }
                OutlinedButton(
                    onClick = { confirmClearMemories = true },
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = NovaError)
                ) {
                    Icon(Icons.Default.DeleteForever, contentDescription = null)
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Clear Memory")
                }
            }
        }

        Spacer(modifier = Modifier.height(24.dp))
    }

    if (confirmClearChats) {
        AlertDialog(
            onDismissRequest = { confirmClearChats = false },
            containerColor = NovaSurfaceElevated,
            title = { Text("Clear all chat history?") },
            text = { Text("All saved conversations on this device will be permanently deleted.") },
            confirmButton = {
                Button(
                    onClick = { onClearChats(); confirmClearChats = false },
                    colors = ButtonDefaults.buttonColors(containerColor = NovaError)
                ) { Text("Delete All") }
            },
            dismissButton = { OutlinedButton(onClick = { confirmClearChats = false }) { Text("Cancel") } }
        )
    }

    if (confirmClearMemories) {
        AlertDialog(
            onDismissRequest = { confirmClearMemories = false },
            containerColor = NovaSurfaceElevated,
            title = { Text("Clear all saved memories?") },
            text = { Text("All approved long-term memories will be permanently removed.") },
            confirmButton = {
                Button(
                    onClick = { onClearMemories(); confirmClearMemories = false },
                    colors = ButtonDefaults.buttonColors(containerColor = NovaError)
                ) { Text("Delete All") }
            },
            dismissButton = { OutlinedButton(onClick = { confirmClearMemories = false }) { Text("Cancel") } }
        )
    }
}

@Composable
private fun SettingToggleRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(title, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(checkedTrackColor = ElectricViolet)
        )
    }
}
