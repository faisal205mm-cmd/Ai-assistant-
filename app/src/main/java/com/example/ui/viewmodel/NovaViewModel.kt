package com.example.ui.viewmodel

import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.NovaApplication
import com.example.ai.InvalidApiKeyException
import com.example.core.ApiKeyFormatter
import com.example.core.NovaConstants
import com.example.domain.engine.BilingualDateParser
import com.example.domain.engine.LanguageDetector
import com.example.domain.engine.SafeExpressionEvaluator
import com.example.domain.engine.VoiceCommandRouter
import com.example.domain.engine.VoiceStopCommandDetector
import com.example.core.ConnectedAppDataHelper
import com.example.domain.model.ChatMessage
import com.example.domain.model.ConnectedApp
import com.example.domain.model.ConnectedAppEvent
import com.example.domain.model.ConversationSummary
import com.example.domain.model.LaunchableApp
import com.example.domain.model.MemoryItem
import com.example.domain.model.NoteItem
import com.example.domain.model.NovaSettings
import com.example.domain.model.OrbState
import com.example.domain.model.PendingConfirmation
import com.example.domain.model.ReminderItem
import com.example.domain.model.ReminderParseResult
import com.example.domain.model.SettingShortcut
import com.example.domain.model.SourceLink
import com.example.domain.model.ToolExecutionResult
import com.example.domain.model.VoiceOption
import com.example.workers.ReminderScheduler
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

private const val TAG = "NovaViewModel"

data class AssistantUiState(
    val orbState: OrbState = OrbState.IDLE,
    val statusText: String = "Ready · Tap the orb or speak",
    val streamingReply: String = "",
    val lastUserUtterance: String = "",
    val lastSources: List<SourceLink> = emptyList(),
    val errorMessage: String? = null,
    val activeToolBanner: String? = null,
    val suggestedMemory: String? = null,
    val toastMessage: String? = null,
    val pendingConfirmation: PendingConfirmation? = null,
    val requestContactsPermission: Boolean = false,
    val lastWebSearchResult: ToolExecutionResult? = null,
    val isWebSearching: Boolean = false,
    val lastCalcOutput: String = "",
    val lastCalcError: String? = null,
    val installedApps: List<LaunchableApp> = emptyList(),
    val isLoadingApps: Boolean = false
)

@OptIn(ExperimentalCoroutinesApi::class)
class NovaViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as NovaApplication
    private val repository = app.repository
    private val gemini = app.geminiService
    private val voice = app.voiceEngine
    private val wakeWord = app.wakeWordEngine
    private val tools = app.toolRegistry

    private val _uiState = MutableStateFlow(AssistantUiState())
    val uiState: StateFlow<AssistantUiState> = _uiState.asStateFlow()

    private val _activeConversationId = MutableStateFlow<Long?>(null)
    val activeConversationId: StateFlow<Long?> = _activeConversationId.asStateFlow()

    val settings: StateFlow<NovaSettings> = repository.settingsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), NovaSettings())

    val conversations: StateFlow<List<ConversationSummary>> = repository.conversationsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val currentMessages: StateFlow<List<ChatMessage>> = _activeConversationId
        .flatMapLatest { id ->
            if (id == null) flowOf(emptyList()) else repository.observeMessages(id)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val memories: StateFlow<List<MemoryItem>> = repository.memoriesFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val notes: StateFlow<List<NoteItem>> = repository.notesFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val reminders: StateFlow<List<ReminderItem>> = repository.remindersFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val connectedApps: StateFlow<List<ConnectedApp>> = repository.connectedAppsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val connectedAppEvents: StateFlow<List<ConnectedAppEvent>> = repository.connectedAppEventsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val isListening: StateFlow<Boolean> = voice.isListening
    val isSpeaking: StateFlow<Boolean> = voice.isSpeaking
    val audioLevel: StateFlow<Float> = voice.audioLevel
    val partialTranscript: StateFlow<String> = voice.partialTranscript
    val availableVoices: StateFlow<List<VoiceOption>> = voice.availableVoices
    val ttsReady: StateFlow<Boolean> = voice.ttsReady
    val activeTtsEngineName: StateFlow<String> = voice.activeEngineName
    val hasBanglaVoice: StateFlow<Boolean> = voice.hasBanglaVoice
    val wakeWordActive: StateFlow<Boolean> = wakeWord.isActive
    val wakeWordStatus: StateFlow<String> = wakeWord.statusMessage
    val wakeWordSupported: Boolean get() = wakeWord.isSupported

    private val apiKeyStore = app.apiKeyStore

    private val _hasCustomApiKey = MutableStateFlow(apiKeyStore.hasCustomApiKey())
    val hasCustomApiKey: StateFlow<Boolean> = _hasCustomApiKey.asStateFlow()

    private val _customApiKeyMask = MutableStateFlow(apiKeyStore.maskedPreview())
    val customApiKeyMask: StateFlow<String> = _customApiKeyMask.asStateFlow()

    private val _isTestingApiKey = MutableStateFlow(false)
    val isTestingApiKey: StateFlow<Boolean> = _isTestingApiKey.asStateFlow()

    // Pair(isError, message)
    private val _apiKeyFeedback = MutableStateFlow<Pair<Boolean, String>?>(null)
    val apiKeyFeedback: StateFlow<Pair<Boolean, String>?> = _apiKeyFeedback.asStateFlow()

    private val _voiceAgentActive = MutableStateFlow(false)
    val voiceAgentActive: StateFlow<Boolean> = _voiceAgentActive.asStateFlow()

    val deviceSettingShortcuts: List<SettingShortcut> get() = app.deviceSettingsTool.shortcuts

    private var activeJob: Job? = null
    private var restartListenJob: Job? = null
    private var consecutiveMicErrors = 0

    init {
        refreshInstalledApps()
        viewModelScope.launch {
            voice.isSpeaking.collect { speaking ->
                if (speaking && _uiState.value.orbState != OrbState.LISTENING) {
                    _uiState.value = _uiState.value.copy(
                        orbState = OrbState.SPEAKING,
                        statusText = if (_voiceAgentActive.value) {
                            "Speaking · Will listen again after"
                        } else {
                            "Speaking · Tap Stop to interrupt"
                        }
                    )
                } else if (!speaking && _uiState.value.orbState == OrbState.SPEAKING) {
                    if (!_voiceAgentActive.value) {
                        _uiState.value = _uiState.value.copy(
                            orbState = OrbState.IDLE,
                            statusText = "Ready · Tap the orb or speak"
                        )
                    }
                }
            }
        }
    }

    fun startNewConversation() {
        interrupt()
        _activeConversationId.value = null
        _uiState.value = _uiState.value.copy(
            orbState = OrbState.IDLE,
            statusText = "New conversation ready",
            streamingReply = "",
            lastUserUtterance = "",
            lastSources = emptyList(),
            errorMessage = null,
            activeToolBanner = null,
            suggestedMemory = null
        )
    }

    fun selectConversation(conversationId: Long) {
        interrupt()
        _activeConversationId.value = conversationId
        _uiState.value = _uiState.value.copy(
            orbState = OrbState.IDLE,
            statusText = "Resumed conversation",
            streamingReply = "",
            errorMessage = null
        )
    }

    fun deleteConversation(id: Long) {
        viewModelScope.launch {
            repository.deleteConversation(id)
            if (_activeConversationId.value == id) {
                _activeConversationId.value = null
            }
            showToast("Conversation deleted")
        }
    }

    fun clearAllConversations() {
        viewModelScope.launch {
            repository.clearAllConversations()
            _activeConversationId.value = null
            showToast("All chat history cleared")
        }
    }

    fun startVoiceListening() {
        _voiceAgentActive.value = true
        consecutiveMicErrors = 0
        listenForNextTurn()
    }

    private fun listenForNextTurn() {
        restartListenJob?.cancel()
        activeJob?.cancel()
        voice.stopSpeaking()
        _uiState.value = _uiState.value.copy(
            orbState = OrbState.LISTENING,
            statusText = if (_voiceAgentActive.value) {
                "Voice Agent active · Speak now (say \"Stop\" to end)"
            } else {
                "Listening (Bangla / English)..."
            },
            errorMessage = null,
            streamingReply = ""
        )
        voice.startListening(
            languageMode = settings.value.languageMode,
            onPartial = { partial ->
                _uiState.value = _uiState.value.copy(
                    orbState = OrbState.LISTENING,
                    lastUserUtterance = partial
                )
            },
            onFinal = { finalText ->
                consecutiveMicErrors = 0
                if (VoiceStopCommandDetector.isStopCommand(finalText)) {
                    stopVoiceAgentByVoice(finalText)
                } else {
                    sendUserMessage(finalText)
                }
            },
            onError = { err ->
                val lower = err.lowercase()
                val fatal = "permission" in lower || "unavailable" in lower
                if (_voiceAgentActive.value && !fatal && consecutiveMicErrors < 4) {
                    consecutiveMicErrors += 1
                    _uiState.value = _uiState.value.copy(
                        orbState = OrbState.LISTENING,
                        statusText = "Reconnecting mic..."
                    )
                    scheduleNextVoiceTurn(1200L)
                } else {
                    _voiceAgentActive.value = false
                    _uiState.value = _uiState.value.copy(
                        orbState = OrbState.ERROR,
                        statusText = err,
                        errorMessage = err
                    )
                }
            },
            onNoSpeech = {
                if (_voiceAgentActive.value) {
                    _uiState.value = _uiState.value.copy(
                        orbState = OrbState.LISTENING,
                        statusText = "Listening... Say anything or \"Stop\" to end"
                    )
                    scheduleNextVoiceTurn(550L)
                } else {
                    _uiState.value = _uiState.value.copy(
                        orbState = OrbState.IDLE,
                        statusText = "Didn't catch that · Tap the orb to speak"
                    )
                }
            }
        )
    }

    private fun stopVoiceAgentByVoice(spokenText: String) {
        restartListenJob?.cancel()
        activeJob?.cancel()
        _voiceAgentActive.value = false
        voice.stopListening()
        val isBangla = spokenText.any { it in '\u0980'..'\u09FF' } ||
            settings.value.languageMode.code == "bn"
        val bye = if (isBangla) "ঠিক আছে, আমি থামছি। আবার কথা বলতে চাইলে ট্যাপ করুন।" else "Okay, stopping voice mode. Tap the orb anytime to talk again."
        _uiState.value = _uiState.value.copy(
            orbState = OrbState.IDLE,
            statusText = "Voice Agent stopped · Tap the orb to restart",
            errorMessage = null,
            activeToolBanner = null
        )
        if (settings.value.autoSpeakReplies) {
            voice.speak(
                text = bye,
                detectedLanguage = if (isBangla) "bn" else "en",
                settings = settings.value
            )
        }
    }

    private fun scheduleNextVoiceTurn(delayMs: Long) {
        restartListenJob?.cancel()
        if (!_voiceAgentActive.value) return
        restartListenJob = viewModelScope.launch {
            delay(delayMs)
            if (
                _voiceAgentActive.value &&
                !voice.isSpeaking.value &&
                _uiState.value.orbState != OrbState.THINKING &&
                _uiState.value.pendingConfirmation == null
            ) {
                listenForNextTurn()
            }
        }
    }

    fun interrupt() {
        restartListenJob?.cancel()
        restartListenJob = null
        activeJob?.cancel()
        activeJob = null
        _voiceAgentActive.value = false
        voice.interrupt()
        _uiState.value = _uiState.value.copy(
            orbState = OrbState.IDLE,
            statusText = "Stopped · Tap the orb to start Voice Agent",
            activeToolBanner = null
        )
    }

    fun replayMessage(message: ChatMessage) {
        if (message.content.isBlank()) return
        restartListenJob?.cancel()
        val currentSettings = settings.value
        val msgLang = LanguageDetector.detectLanguage(message.content, currentSettings.languageMode)
        voice.speak(
            text = message.content,
            detectedLanguage = msgLang,
            settings = currentSettings,
            onDone = {
                if (_voiceAgentActive.value) scheduleNextVoiceTurn(450L)
            },
            onError = { err -> showToast(err) }
        )
    }

    fun toggleAutoSpeak() {
        val next = !settings.value.autoSpeakReplies
        updateSettings { it.copy(autoSpeakReplies = next) }
        showToast(if (next) "Voice replies ON" else "Voice replies muted")
    }

    fun sendUserMessage(rawText: String) {
        val text = rawText.trim()
        if (text.isBlank()) return

        activeJob?.cancel()
        voice.stopSpeaking()

        activeJob = viewModelScope.launch {
            val currentSettings = settings.value
            val detectedLang = LanguageDetector.detectLanguage(text, currentSettings.languageMode)

            _uiState.value = _uiState.value.copy(
                orbState = OrbState.THINKING,
                statusText = "Thinking...",
                lastUserUtterance = text,
                streamingReply = "",
                lastSources = emptyList(),
                errorMessage = null,
                suggestedMemory = null,
                activeToolBanner = null
            )

            try {
                // Ensure conversation exists
                val convId = _activeConversationId.value ?: repository.createConversation(text.take(44)).also {
                    _activeConversationId.value = it
                }
                val history = repository.getRecentMessages(convId, NovaConstants.MAX_SHORT_TERM_MESSAGES)
                if (currentSettings.keepTranscriptHistory) {
                    repository.addMessage(convId, "user", text, detectedLang)
                }

                // Instant local fast-path (<5ms): calculator & direct Bangla/Banglish/English device commands
                val localCalc = SafeExpressionEvaluator.evaluate(text)
                if (localCalc.isSuccess) {
                    val calc = localCalc.getOrThrow()
                    val calcMsg = "${calc.normalizedExpression} = ${calc.formatted}"
                    finalizeAssistantReply(convId, calcMsg, detectedLang, "calculator", emptyList(), currentSettings)
                    return@launch
                }

                val routedLocal = VoiceCommandRouter.parse(text)
                if (routedLocal != null) {
                    dispatchAppActionOrConfirm(
                        convId,
                        routedLocal.toolId,
                        routedLocal.args,
                        routedLocal.displayLabel,
                        text,
                        history,
                        emptyList(),
                        detectedLang,
                        currentSettings,
                        null
                    )
                    return@launch
                }

                if (!hasInternetConnection()) {
                    throw IllegalStateException("No internet connection. Local tools (Calculator, Notes, Reminders, Call/SMS, App Launcher, Settings) still work.")
                }

                val activeMemories = if (currentSettings.memoryEnabled) {
                    repository.getActiveMemories(NovaConstants.MAX_MEMORY_CONTEXT_ITEMS)
                } else {
                    emptyList()
                }

                val connectedLabels = repository.getConnectedApps().map {
                    if (it.alias.isNotBlank()) "${it.appName} (alias: ${it.alias})" else it.appName
                }
                val plan = gemini.planTurn(
                    userMessage = text,
                    recentHistory = history,
                    memories = activeMemories,
                    languageMode = currentSettings.languageMode,
                    connectedAppNames = connectedLabels
                )

                val cleanMemorySuggestion = plan.suggestedMemory.trim().takeIf { it.isNotBlank() && currentSettings.memoryEnabled }

                // Prefer Gemini plan; fall back to deterministic VoiceCommandRouter if Gemini returned "none" for a clear command
                val resolvedToolId = if (plan.toolId != "none") plan.toolId else routedLocal?.toolId ?: "none"
                if (resolvedToolId != "none") {
                    val args = if (plan.toolId != "none") {
                        mapOf(
                            "query" to plan.toolQuery.ifBlank { text },
                            "title" to plan.toolTitle,
                            "time" to plan.toolTime,
                            "actionType" to plan.actionType,
                            "contact" to plan.contactName,
                            "message" to plan.messageBody,
                            "appName" to plan.appName
                        )
                    } else {
                        routedLocal!!.args
                    }
                    val actionLabel = if (plan.toolId != "none") labelForTool(resolvedToolId, plan.actionType) else routedLocal!!.displayLabel
                    dispatchAppActionOrConfirm(
                        convId,
                        resolvedToolId,
                        args,
                        actionLabel,
                        text,
                        history,
                        activeMemories,
                        detectedLang,
                        currentSettings,
                        cleanMemorySuggestion
                    )
                } else {
                    val reply = if (plan.directReply.isNotBlank()) {
                        _uiState.value = _uiState.value.copy(streamingReply = plan.directReply)
                        plan.directReply
                    } else {
                        gemini.streamConversationReply(
                            userMessage = text,
                            recentHistory = history,
                            memories = activeMemories,
                            languageMode = currentSettings.languageMode
                        ) { partial ->
                            _uiState.value = _uiState.value.copy(streamingReply = partial)
                        }
                    }

                    if (reply.isBlank()) {
                        throw IllegalStateException("NOVA AI returned an empty reply. Please try again.")
                    }

                    finalizeAssistantReply(convId, reply, detectedLang, null, emptyList(), currentSettings, cleanMemorySuggestion)
                }
            } catch (e: TimeoutCancellationException) {
                Log.e(TAG, "AI request timed out", e)
                surfaceError("Request timed out. Please check your connection and try again.")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Failed handling assistant turn", e)
                val friendly = mapFriendlyAiError(e)
                surfaceError(friendly)
            }
        }
    }

    private suspend fun executePlannedToolAndSynthesize(
        convId: Long,
        userText: String,
        history: List<ChatMessage>,
        memories: List<MemoryItem>,
        toolId: String,
        args: Map<String, String>,
        detectedLang: String,
        currentSettings: NovaSettings,
        suggestedMemory: String? = null
    ) {
        _uiState.value = _uiState.value.copy(
            orbState = OrbState.THINKING,
            statusText = "Running ${toolId.replace('_', ' ')}...",
            activeToolBanner = "Tool: ${toolId.replace('_', ' ')}"
        )

        val toolResult = tools.execute(toolId, args)
        if (toolResult.needsClarification) {
            finalizeAssistantReply(convId, toolResult.summary, detectedLang, toolId, toolResult.sources, currentSettings, suggestedMemory)
            return
        }

        val facts = if (toolResult.factualData.isNotBlank()) toolResult.factualData else toolResult.summary
        val synthesized = try {
            gemini.streamSynthesizedReply(
                userMessage = userText,
                recentHistory = history,
                memories = memories,
                toolName = toolId,
                toolFacts = facts,
                languageMode = currentSettings.languageMode
            ) { partial ->
                _uiState.value = _uiState.value.copy(
                    streamingReply = partial,
                    lastSources = toolResult.sources
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Synthesis fallback to raw tool summary", e)
            toolResult.summary
        }

        finalizeAssistantReply(
            convId,
            synthesized.ifBlank { toolResult.summary },
            detectedLang,
            toolId,
            toolResult.sources,
            currentSettings,
            suggestedMemory,
            imagePath = toolResult.imagePath
        )
    }

    private fun labelForTool(toolId: String, actionType: String): String = when (toolId) {
        "app_launcher" -> "Open App"
        "device_settings" -> "Open Settings"
        "app_action" -> when (actionType) {
            "whatsapp_call" -> "WhatsApp Call"
            "whatsapp_message" -> "WhatsApp Message"
            "phone_call" -> "Phone Call"
            "sms" -> "Send SMS"
            "email" -> "Send Email"
            "google_search" -> "Google Search"
            "maps" -> "Open Maps"
            "youtube_search" -> "Search YouTube"
            "youtube_best_video" -> "Best YouTube Video"
            "notebooklm_overview" -> "NotebookLM Audio"
            "chatgpt_image" -> "ChatGPT Image"
            else -> "App Action"
        }
        "device_assistant" -> when (actionType) {
            "set_alarm" -> "Set Alarm"
            "show_alarms" -> "Show Alarms"
            "set_timer" -> "Set Timer"
            "flashlight_on" -> "Flashlight On"
            "flashlight_off" -> "Flashlight Off"
            "calendar_event" -> "Add Calendar Event"
            "open_assistant" -> "Google Assistant"
            else -> "Device Assistant"
        }
        else -> "Proceed"
    }

    private suspend fun dispatchAppActionOrConfirm(
        convId: Long,
        toolId: String,
        args: Map<String, String>,
        label: String,
        userText: String,
        history: List<ChatMessage>,
        memories: List<MemoryItem>,
        detectedLang: String,
        currentSettings: NovaSettings,
        suggestedMemory: String?
    ) {
        val actionType = args["actionType"].orEmpty()
        // Auto-prompt Contacts permission immediately when a contact-lookup command lacks permission
        val needsContacts = toolId == "app_action" &&
            actionType in listOf("whatsapp_call", "whatsapp_message", "phone_call", "sms") &&
            args["contact"].orEmpty().isNotBlank() &&
            !com.example.tools.PhoneNumberNormalizer.looksLikePhoneNumber(args["contact"].orEmpty()) &&
            !app.appActionTool.hasContactsPermission()

        if (needsContacts) {
            _uiState.value = _uiState.value.copy(
                orbState = OrbState.IDLE,
                statusText = "Contacts permission needed to find \"${args["contact"]}\"",
                requestContactsPermission = true
            )
            return
        }

        // Skip confirmation popup for read-only search / ranking / NotebookLM / ChatGPT image / instant device_assistant actions
        val isReadOnlySearch = toolId == "app_action" &&
            actionType in listOf("google_search", "youtube_search", "youtube_best_video", "notebooklm_overview", "chatgpt_image", "maps")
        val isInstantAssistant = toolId == "device_assistant"
        val isConsequentialExternal = (toolId == "app_launcher" || toolId == "device_settings" || toolId == "app_action") && !isReadOnlySearch && !isInstantAssistant

        if (currentSettings.confirmSensitiveActions && isConsequentialExternal) {
            val detail = if (toolId == "app_action") {
                buildString {
                    append("Action: $label")
                    args["contact"]?.takeIf { it.isNotBlank() }?.let { append("\nTo: $it") }
                    args["message"]?.takeIf { it.isNotBlank() }?.let { append("\nContent: \"$it\"") }
                    append("\n\nNOVA AI will open the app pre-filled for your final tap.")
                }
            } else {
                "NOVA AI wants to execute $label for \"${args["query"]}\". Proceed?"
            }
            _uiState.value = _uiState.value.copy(
                orbState = OrbState.IDLE,
                statusText = "Waiting for your confirmation",
                pendingConfirmation = PendingConfirmation(
                    title = label,
                    message = detail,
                    toolId = toolId,
                    arguments = args,
                    actionLabel = label
                )
            )
            return
        }

        executePlannedToolAndSynthesize(convId, userText, history, memories, toolId, args, detectedLang, currentSettings, suggestedMemory)
    }

    fun consumeContactsPermissionPrompt() {
        _uiState.value = _uiState.value.copy(requestContactsPermission = false)
    }

    fun confirmPendingAction() {
        val pending = _uiState.value.pendingConfirmation ?: return
        _uiState.value = _uiState.value.copy(pendingConfirmation = null)
        viewModelScope.launch {
            val result = tools.execute(pending.toolId, pending.arguments)
            val convId = _activeConversationId.value ?: repository.createConversation(pending.title).also {
                _activeConversationId.value = it
            }
            finalizeAssistantReply(
                convId = convId,
                reply = result.summary,
                detectedLang = "en",
                toolName = pending.toolId,
                sources = result.sources,
                currentSettings = settings.value
            )
        }
    }

    fun dismissPendingAction() {
        _uiState.value = _uiState.value.copy(
            pendingConfirmation = null,
            orbState = OrbState.IDLE,
            statusText = "Action cancelled"
        )
    }

    private suspend fun finalizeAssistantReply(
        convId: Long,
        reply: String,
        detectedLang: String,
        toolName: String?,
        sources: List<SourceLink>,
        currentSettings: NovaSettings,
        suggestedMemory: String? = null,
        imagePath: String? = null
    ) {
        val replyLang = LanguageDetector.detectLanguage(reply, currentSettings.languageMode)
        if (currentSettings.keepTranscriptHistory) {
            repository.addMessage(convId, "assistant", reply, replyLang, toolName, sources, imagePath = imagePath)
        }
        val shouldSpeak = currentSettings.autoSpeakReplies || _voiceAgentActive.value
        _uiState.value = _uiState.value.copy(
            orbState = if (shouldSpeak) OrbState.SPEAKING else OrbState.IDLE,
            statusText = when {
                shouldSpeak && _voiceAgentActive.value -> "Speaking · Will listen again after"
                shouldSpeak -> "Speaking reply..."
                toolName != null -> "Completed · ${toolName.replace('_', ' ')}"
                else -> "Ready"
            },
            streamingReply = reply,
            lastSources = sources,
            activeToolBanner = toolName?.replace('_', ' '),
            suggestedMemory = suggestedMemory
        )
        if (shouldSpeak) {
            voice.speak(
                text = reply,
                detectedLanguage = replyLang,
                settings = currentSettings,
                onDone = {
                    if (_voiceAgentActive.value) {
                        scheduleNextVoiceTurn(450L)
                    }
                },
                onError = { err ->
                    showToast(err)
                    if (_voiceAgentActive.value) {
                        scheduleNextVoiceTurn(900L)
                    }
                }
            )
        } else if (_voiceAgentActive.value) {
            scheduleNextVoiceTurn(600L)
        }
    }

    private fun surfaceError(message: String) {
        val wasAgentActive = _voiceAgentActive.value
        _voiceAgentActive.value = false
        restartListenJob?.cancel()
        _uiState.value = _uiState.value.copy(
            orbState = OrbState.ERROR,
            statusText = message,
            errorMessage = message,
            activeToolBanner = null
        )
        if (wasAgentActive && settings.value.autoSpeakReplies) {
            voice.speak(
                text = message,
                detectedLanguage = "en",
                settings = settings.value
            )
        }
    }

    private fun mapFriendlyAiError(e: Exception): String {
        if (e is InvalidApiKeyException) {
            return e.message ?: "Invalid Gemini API key. Check or remove it in Settings."
        }
        val raw = e.localizedMessage.orEmpty()
        val lower = raw.lowercase()
        return when {
            "api key not valid" in lower || "api_key_invalid" in lower -> "Invalid Gemini API key. Check or remove it in Settings."
            "app check" in lower || "403" in lower -> {
                if (apiKeyStore.hasCustomApiKey()) {
                    "Custom Gemini API key was rejected (403). Check or remove it in Settings."
                } else {
                    "AI authentication (App Check) failed. Verify Firebase setup and relaunch."
                }
            }
            "quota" in lower || "429" in lower -> "AI quota limit reached. Please wait a moment and retry."
            "unable to resolve host" in lower || "no internet" in lower || "network" in lower -> "No internet connection. Please check your network."
            else -> raw.ifBlank { "Unable to reach NOVA AI right now." }
        }
    }

    private fun hasInternetConnection(): Boolean {
        val cm = getApplication<Application>().getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val net = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(net) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    // Memory actions
    fun acceptSuggestedMemory() {
        val text = _uiState.value.suggestedMemory ?: return
        addMemory("Preference", text)
        _uiState.value = _uiState.value.copy(suggestedMemory = null)
    }

    fun dismissSuggestedMemory() {
        _uiState.value = _uiState.value.copy(suggestedMemory = null)
    }

    fun addMemory(category: String, content: String) {
        viewModelScope.launch {
            repository.addMemory(category, content).fold(
                onSuccess = { showToast("Saved to memory") },
                onFailure = { e -> showToast(e.message ?: "Could not save memory") }
            )
        }
    }

    fun updateMemory(item: MemoryItem) {
        viewModelScope.launch {
            repository.updateMemory(item).fold(
                onSuccess = { showToast("Memory updated") },
                onFailure = { e -> showToast(e.message ?: "Could not update memory") }
            )
        }
    }

    fun deleteMemory(id: Long) {
        viewModelScope.launch {
            repository.deleteMemory(id)
            showToast("Memory removed")
        }
    }

    fun clearAllMemories() {
        viewModelScope.launch {
            repository.clearAllMemories()
            showToast("All memories cleared")
        }
    }

    // Direct Tool actions
    fun runWebSearch(query: String) {
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isWebSearching = true)
            val result = app.webSearchTool.execute(mapOf("query" to query))
            _uiState.value = _uiState.value.copy(isWebSearching = false, lastWebSearchResult = result)
        }
    }

    fun evaluateExpression(expression: String) {
        SafeExpressionEvaluator.evaluate(expression).fold(
            onSuccess = { calc ->
                _uiState.value = _uiState.value.copy(lastCalcOutput = "${calc.normalizedExpression} = ${calc.formatted}", lastCalcError = null)
            },
            onFailure = { e ->
                _uiState.value = _uiState.value.copy(lastCalcError = e.message ?: "Invalid expression", lastCalcOutput = "")
            }
        )
    }

    fun setCalcResult(output: String?, error: String?) {
        _uiState.value = _uiState.value.copy(lastCalcOutput = output.orEmpty(), lastCalcError = error)
    }

    fun addNote(title: String, content: String) {
        viewModelScope.launch {
            repository.addNote(title, content)
            showToast("Note saved")
        }
    }

    fun updateNote(item: NoteItem) {
        viewModelScope.launch {
            repository.updateNote(item)
            showToast("Note updated")
        }
    }

    fun deleteNote(id: Long) {
        viewModelScope.launch {
            repository.deleteNote(id)
            showToast("Note deleted")
        }
    }

    fun createReminderFromNaturalLanguage(title: String, whenText: String, onResult: (ReminderParseResult) -> Unit) {
        val parsed = BilingualDateParser.parse(title, whenText)
        onResult(parsed)
        if (parsed is ReminderParseResult.Parsed) {
            viewModelScope.launch {
                val id = repository.addReminder(parsed.title, parsed.triggerAtMillis)
                val workId = ReminderScheduler.schedule(getApplication(), id, parsed.title, parsed.triggerAtMillis)
                repository.setReminderWorkId(id, workId)
                showToast("Reminder set for ${parsed.humanTime}")
            }
        }
    }

    fun toggleReminderCompleted(item: ReminderItem) {
        viewModelScope.launch {
            val next = !item.isCompleted
            repository.setReminderCompleted(item.id, next)
            if (next) {
                ReminderScheduler.cancel(getApplication(), item.id, item.workRequestId)
            } else if (item.triggerAtMillis > System.currentTimeMillis()) {
                val wid = ReminderScheduler.schedule(getApplication(), item.id, item.title, item.triggerAtMillis)
                repository.setReminderWorkId(item.id, wid)
            }
        }
    }

    fun updateReminder(item: ReminderItem) {
        viewModelScope.launch {
            ReminderScheduler.cancel(getApplication(), item.id, item.workRequestId)
            val newWorkId = if (!item.isCompleted && item.triggerAtMillis > System.currentTimeMillis()) {
                ReminderScheduler.schedule(getApplication(), item.id, item.title, item.triggerAtMillis)
            } else null
            repository.updateReminder(item.copy(workRequestId = newWorkId))
            showToast("Reminder updated")
        }
    }

    fun deleteReminder(item: ReminderItem) {
        viewModelScope.launch {
            ReminderScheduler.cancel(getApplication(), item.id, item.workRequestId)
            repository.deleteReminder(item.id)
            showToast("Reminder deleted")
        }
    }

    fun refreshInstalledApps() {
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isLoadingApps = true)
            val apps = app.appLauncherTool.listLaunchableAppsAsync()
            _uiState.value = _uiState.value.copy(installedApps = apps, isLoadingApps = false)
        }
    }

    fun launchApp(appItem: LaunchableApp) {
        app.appLauncherTool.launchPackage(appItem.packageName).fold(
            onSuccess = { showToast("Opening ${appItem.appName}") },
            onFailure = { e -> showToast(e.message ?: "Unable to launch app") }
        )
    }

    fun launchConnectedApp(appItem: ConnectedApp) {
        app.appLauncherTool.launchPackage(appItem.packageName).fold(
            onSuccess = { showToast("Opening ${appItem.appName}") },
            onFailure = { e -> showToast(e.message ?: "Unable to launch app") }
        )
    }

    fun connectApp(appItem: LaunchableApp, alias: String = "") {
        viewModelScope.launch {
            repository.connectApp(appItem.packageName, appItem.appName, alias)
            showToast("Connected ${appItem.appName}")
        }
    }

    fun disconnectApp(packageName: String, appName: String) {
        viewModelScope.launch {
            repository.disconnectApp(packageName)
            showToast("Disconnected $appName")
        }
    }

    fun addConnectedAppEntry(target: ConnectedApp, source: String, title: String, content: String) {
        viewModelScope.launch {
            repository.recordConnectedAppEvent(
                packageName = target.packageName,
                appName = target.appName,
                source = source,
                title = title,
                content = content
            )
            showToast("Saved to ${target.appName}")
        }
    }

    fun deleteConnectedAppEvent(eventId: Long) {
        viewModelScope.launch {
            repository.deleteConnectedAppEvent(eventId)
        }
    }

    fun clearConnectedAppEvents(packageName: String, appName: String) {
        viewModelScope.launch {
            repository.clearConnectedAppEvents(packageName)
            showToast("Cleared saved data for $appName")
        }
    }

    fun askNovaAboutConnectedApp(target: ConnectedApp, events: List<ConnectedAppEvent>) {
        val prompt = ConnectedAppDataHelper.buildSummaryPrompt(target.appName, events)
        sendUserMessage(prompt)
    }

    fun importSharedContent(subject: String, text: String, sourcePackage: String?) {
        val cleanText = text.trim()
        if (cleanText.isBlank()) return
        viewModelScope.launch {
            val allConnected = repository.getConnectedApps()
            val matched = when {
                !sourcePackage.isNullOrBlank() -> allConnected.firstOrNull { it.packageName == sourcePackage }
                else -> null
            } ?: allConnected.firstOrNull {
                cleanText.contains(it.appName, ignoreCase = true)
            }
            val pkg = matched?.packageName ?: sourcePackage?.takeIf { it.isNotBlank() } ?: "android.shared"
            val name = matched?.appName ?: if (pkg == "android.shared") "Shared Content" else pkg.substringAfterLast('.')
            repository.recordConnectedAppEvent(
                packageName = pkg,
                appName = name,
                source = "shared",
                title = subject.ifBlank { "Shared from $name" },
                content = cleanText
            )
            showToast("Saved shared data to $name")
        }
    }

    fun importSharedImage(localPath: String, caption: String, sourcePackage: String?) {
        if (localPath.isBlank()) return
        viewModelScope.launch {
            val allConnected = repository.getConnectedApps()
            val matched = sourcePackage?.takeIf { it.isNotBlank() }?.let { pkg ->
                allConnected.firstOrNull { it.packageName == pkg }
            } ?: allConnected.firstOrNull { it.appName.contains("ChatGPT", ignoreCase = true) }
            val appName = matched?.appName ?: if (sourcePackage?.contains("openai", true) == true) "ChatGPT" else "Shared Image"
            val pkg = matched?.packageName ?: sourcePackage?.takeIf { it.isNotBlank() } ?: "android.shared"

            val convId = _activeConversationId.value ?: repository.createConversation("$appName Image").also {
                _activeConversationId.value = it
            }
            val displayText = caption.ifBlank { "$appName থেকে শেয়ার করা ছবিটি এখানে দেখানো হলো।" }
            repository.addMessage(
                conversationId = convId,
                role = "assistant",
                content = displayText,
                detectedLanguage = LanguageDetector.detectLanguage(displayText, settings.value.languageMode),
                toolName = "chatgpt_image",
                imagePath = localPath
            )
            repository.recordConnectedAppEvent(
                packageName = pkg,
                appName = appName,
                source = "shared",
                title = "Shared Image",
                content = caption.ifBlank { "Image received from $appName" }
            )
            showToast("Image displayed from $appName")
        }
    }

    fun hasContactsPermission(): Boolean = app.appActionTool.hasContactsPermission()

    fun runAppAction(
        actionType: String,
        contact: String,
        message: String,
        appName: String = "",
        onFeedback: (String, Boolean) -> Unit = { _, _ -> }
    ) {
        viewModelScope.launch {
            val result = app.appActionTool.execute(
                mapOf(
                    "actionType" to actionType,
                    "contact" to contact,
                    "message" to message,
                    "appName" to appName
                )
            )
            onFeedback(result.summary, result.success)
            showToast(result.summary)
        }
    }

    fun openSettingShortcut(shortcut: SettingShortcut) {
        app.deviceSettingsTool.openShortcut(shortcut).fold(
            onSuccess = { msg -> showToast(msg) },
            onFailure = { e -> showToast(e.message ?: "Unable to open setting") }
        )
    }

    // Settings & Voice
    fun updateSettings(transform: (NovaSettings) -> NovaSettings) {
        viewModelScope.launch {
            repository.updateSettings(transform)
        }
    }

    fun saveCustomGeminiApiKey(rawKey: String, onSaved: () -> Unit = {}) {
        apiKeyStore.saveGeminiApiKey(rawKey).fold(
            onSuccess = { mask ->
                _hasCustomApiKey.value = true
                _customApiKeyMask.value = mask
                _apiKeyFeedback.value = false to "Saved securely ($mask). Custom key is now active."
                showToast("Gemini API key saved securely")
                onSaved()
            },
            onFailure = { e ->
                _apiKeyFeedback.value = true to (e.message ?: "Could not save API key.")
                showToast(e.message ?: "Could not save API key.")
            }
        )
    }

    fun testCustomGeminiApiKey(rawDraftKey: String) {
        val candidate = ApiKeyFormatter.normalize(rawDraftKey)
            .ifEmpty { apiKeyStore.getGeminiApiKey().orEmpty() }
        if (candidate.isEmpty()) {
            _apiKeyFeedback.value = true to "Enter a Gemini API key first to test."
            return
        }
        if (!ApiKeyFormatter.looksValidFormat(candidate)) {
            _apiKeyFeedback.value = true to "That doesn't look like a valid API key format."
            return
        }
        if (!hasInternetConnection()) {
            _apiKeyFeedback.value = true to "No internet connection to verify the API key."
            return
        }
        viewModelScope.launch {
            _isTestingApiKey.value = true
            _apiKeyFeedback.value = null
            val result = gemini.testCustomApiKey(candidate)
            _isTestingApiKey.value = false
            result.fold(
                onSuccess = { msg ->
                    _apiKeyFeedback.value = false to msg
                    showToast(msg)
                },
                onFailure = { e ->
                    _apiKeyFeedback.value = true to (e.message ?: "API key test failed.")
                }
            )
        }
    }

    fun clearCustomGeminiApiKey() {
        apiKeyStore.clearGeminiApiKey()
        _hasCustomApiKey.value = false
        _customApiKeyMask.value = ""
        _apiKeyFeedback.value = false to "Custom key removed. Using Firebase AI Logic (default)."
        showToast("Custom API key removed")
    }

    fun previewCurrentVoice() {
        val s = settings.value
        val sample = when (s.languageMode.code) {
            "bn" -> "নমস্কার! আমি নোভা এআই, আপনার ব্যক্তিগত বাংলা ও ইংরেজি ভয়েস অ্যাসিস্ট্যান্ট। এখন আমার কণ্ঠ আগের চেয়ে অনেক স্পষ্ট ও স্বাভাবিক।"
            "en" -> "Hello! I am NOVA AI, your bilingual personal voice assistant. My voice is now clearer, warmer, and more natural."
            else -> "হ্যালো! আমি নোভা এআই। I am ready to talk clearly in both বাংলা and English."
        }
        voice.previewVoice(s, sample, onError = { showToast(it) })
    }

    fun toggleWakeWord(enable: Boolean) {
        if (enable) {
            wakeWord.start(onWakeDetected = { startVoiceListening() }).fold(
                onSuccess = {
                    updateSettings { it.copy(wakeWordEnabled = true) }
                    showToast("Hey Nova Wake Word enabled (on-device)")
                },
                onFailure = { e ->
                    updateSettings { it.copy(wakeWordEnabled = false) }
                    showToast(e.message ?: "Wake Word unavailable on this device")
                }
            )
        } else {
            wakeWord.stop()
            updateSettings { it.copy(wakeWordEnabled = false) }
            showToast("Wake Word stopped")
        }
    }

    fun refreshVoices() = voice.refreshVoices()

    fun showToast(message: String) {
        _uiState.value = _uiState.value.copy(toastMessage = message)
    }

    fun consumeToast() {
        _uiState.value = _uiState.value.copy(toastMessage = null)
    }

    override fun onCleared() {
        restartListenJob?.cancel()
        _voiceAgentActive.value = false
        voice.release()
        wakeWord.stop()
        super.onCleared()
    }
}
