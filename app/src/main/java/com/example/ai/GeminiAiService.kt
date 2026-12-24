package com.example.ai

import android.util.Log
import com.example.domain.model.ChatMessage
import com.example.domain.model.LanguageMode
import com.example.domain.model.MemoryItem
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.Content
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit

private const val TAG = "GeminiAiService"
private const val PRIMARY_MODEL = "gemini-3.5-flash-lite"
private const val FALLBACK_MODEL = "gemini-4-hydrogen"
private const val PRIMARY_TIMEOUT_MS = 12_000L
private const val FALLBACK_TIMEOUT_MS = 22_000L
private const val GEMINI_REST_BASE = "https://generativelanguage.googleapis.com/v1beta/models"
private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

class InvalidApiKeyException(message: String) : IllegalStateException(message)

private val TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:429|503|504)\\b")
private val NON_TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:400|401|403)\\b")
private val TRANSIENT_SERVER_ERROR_PHRASES = listOf(
    "unavailable",
    "overloaded",
    "high demand",
    "resource exhausted",
    "resource_exhausted",
    "quota",
    "rate limit",
    "too many requests",
    "deadline exceeded"
)

data class PlannedAssistantTurn(
    val toolId: String, // "none", "web_search", "reminder", "calculator", "notes", "app_launcher", "app_action", "device_settings"
    val toolQuery: String,
    val toolTime: String,
    val toolTitle: String,
    val actionType: String,
    val contactName: String,
    val messageBody: String,
    val appName: String,
    val directReply: String,
    val suggestedMemory: String,
    val requiresConfirmation: Boolean
)

/**
 * Fast bilingual Gemini AI service powered by Firebase AI Logic (`Firebase.ai`) and App Check by default.
 * When the user explicitly saves their own Gemini API key in Settings, requests route directly
 * through the Gemini REST API using the `x-goog-api-key` header (never in URLs or logs).
 * Uses `gemini-3.5-flash-lite` (ThinkingLevel.MINIMAL) as the primary low-latency model with
 * failover to `gemini-4-hydrogen` (ThinkingLevel.LOW).
 */
class GeminiAiService(
    private val customApiKeyProvider: () -> String? = { null }
) {
    // Intentionally configured without logging interceptors so x-goog-api-key is never logged.
    private val restClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(22, TimeUnit.SECONDS)
            .writeTimeout(10, TimeUnit.SECONDS)
            .build()
    }

    private val plannerSystemPrompt: String by lazy {
        """
        $systemPrompt
        Output ONLY a JSON object with keys:
        toolId (none, web_search, reminder, calculator, notes, app_launcher, app_action, device_settings, device_assistant),
        toolTitle, toolQuery, toolTime,
        actionType (whatsapp_message, whatsapp_call, phone_call, sms, email, google_search, youtube_search, youtube_best_video, notebooklm_overview, chatgpt_image, maps, share_text, set_alarm, show_alarms, set_timer, flashlight_on, flashlight_off, calendar_event, open_assistant, or ""),
        contactName, messageBody, appName, directReply, suggestedMemory, requiresConfirmation (boolean).
        Always understand colloquial Bangladeshi/West-Bengal Bangla (বাংলা), Banglish, and English voice transcripts even with minor speech-to-text errors.
        Examples:
        - "WhatsApp e Rahim ke call dao" / "হোয়াটসঅ্যাপে রহিমকে কল দাও" -> toolId="app_action", actionType="whatsapp_call", contactName=<name>
        - "WhatsApp e Karim ke msg dao ami aschi" / "হোয়াটসঅ্যাপে করিমকে মেসেজ দাও আমি আসছি" -> toolId="app_action", actionType="whatsapp_message", contactName=<name>, messageBody=<text>
        - "Rahim ke call koro" / "রহিমকে ফোন দাও" -> toolId="app_action", actionType="phone_call", contactName=<name>
        - "YouTube e Bangla natok video" / "ইউটিউবে নাটক দেখাও" -> toolId="app_action", actionType="youtube_search", messageBody=<topic>, requiresConfirmation=false
        - "YouTube e Python sikhar best video konta" / "ইউটিউবে সেরা পাইথন ভিডিও কোনটা" -> toolId="app_action", actionType="youtube_best_video", messageBody=<topic>, requiresConfirmation=false
        - "NotebookLM diye ei video er audio overview banao" / "নোটবুক এলএম দিয়ে অডিও ওভারভিউ" -> toolId="app_action", actionType="notebooklm_overview", messageBody=<topic or url>, requiresConfirmation=false
        - "ChatGPT diye ekti biraler chobi banao" / "চ্যাটজিপিটি দিয়ে একটি বিড়ালের ছবি জেনারেট করো" -> toolId="app_action", actionType="chatgpt_image", appName="ChatGPT", messageBody=<image description>, requiresConfirmation=false
        - "ChatGPT e ei prosno ta jiggesh koro" -> toolId="app_action", actionType="share_text", appName="ChatGPT", messageBody=<prompt>, requiresConfirmation=false
        - "Google e gold price search" / "গুগলে সোনার দাম খোঁজো" -> toolId="app_action", actionType="google_search", messageBody=<query>, requiresConfirmation=false
        - "Sokal 7 tay alarm dao" / "সকাল ৭টায় অ্যালার্ম সেট করো" -> toolId="device_assistant", actionType="set_alarm", toolTime=<time>, requiresConfirmation=false
        - "5 minute timer dao" / "১০ মিনিটের টাইমার দাও" -> toolId="device_assistant", actionType="set_timer", toolTime=<duration>, requiresConfirmation=false
        - "Torch on koro" / "টর্চ বন্ধ করো" -> toolId="device_assistant", actionType="flashlight_on" or "flashlight_off", requiresConfirmation=false
        - "Hey Google open koro" / "গুগল অ্যাসিস্ট্যান্ট চালু করো" -> toolId="device_assistant", actionType="open_assistant", requiresConfirmation=false
        - "ফেসবুক খোলো" / "open ChatGPT" / "জেমিনি ওপেন করো" -> toolId="app_launcher", toolQuery=<app name>, appName=<app name>
        - "ওয়াইফাই সেটিংস খোলো" / "open bluetooth" -> toolId="device_settings", toolQuery=<wifi|bluetooth|display|sound|battery|notifications>
        - For normal questions (toolId="none"), ALWAYS fill directReply immediately with a crisp 1-3 sentence spoken answer in the user's language so no second call is needed.
        """.trimIndent()
    }

    private val systemPrompt = """
        You are NOVA AI, a fast, natural bilingual Android voice assistant.
        You understand Bangladeshi/West-Bengal Bangla (বাংলা), Banglish, and English fluently — including noisy voice-to-text transcripts.
        Always reply in the user's language (if they speak Bangla or Banglish, reply in natural Bangla).
        Keep replies short, crisp, spoken-friendly (1-3 sentences unless asked for detail), and free of markdown symbols.
        Never invent passwords, URLs, or facts; distinguish tool results from your explanation.
    """.trimIndent()

    private val plannerSchema = Schema.obj(
        properties = mapOf(
            "toolId" to Schema.enumeration(
                values = listOf(
                    "none",
                    "web_search",
                    "reminder",
                    "calculator",
                    "notes",
                    "app_launcher",
                    "app_action",
                    "device_settings",
                    "device_assistant"
                ),
                description = "Which local/web tool should execute. Use 'device_assistant' for system Clock alarms/timers, flashlight toggle, calendar events, or opening Google Assistant."
            ),
            "toolTitle" to Schema.string(description = "Short title for reminder or note, or empty string."),
            "toolQuery" to Schema.string(description = "Search query, math expression, note body, app name, or settings target (wifi, bluetooth, display, sound, battery, notifications)."),
            "toolTime" to Schema.string(description = "Natural-language time/date expression for reminders in English or Bangla, or empty string."),
            "actionType" to Schema.string(description = "For app_action: whatsapp_message, whatsapp_call, phone_call, sms, email, google_search, youtube_search, youtube_best_video, notebooklm_overview, chatgpt_image, maps, share_text. For device_assistant: set_alarm, show_alarms, set_timer, flashlight_on, flashlight_off, calendar_event, open_assistant. Otherwise empty string."),
            "contactName" to Schema.string(description = "For app_action: saved contact name, phone number, or email address. Otherwise empty string."),
            "messageBody" to Schema.string(description = "For app_action: message text to pre-fill in WhatsApp/SMS/email/share, search topic/query for Google/YouTube/Maps, image description for ChatGPT image generation, or video URL/topic for NotebookLM Audio Overview. Otherwise empty string."),
            "appName" to Schema.string(description = "For app_action or app_launcher: target connected app name (e.g. WhatsApp, YouTube, Google, Telegram, Maps). Otherwise empty string."),
            "directReply" to Schema.string(description = "Natural spoken reply when toolId is 'none', or a brief status line if executing a tool."),
            "suggestedMemory" to Schema.string(description = "Non-sensitive user preference worth offering to save to long-term memory, or empty string. NEVER include passwords, PINs, OTPs, cards, or secrets."),
            "requiresConfirmation" to Schema.boolean(description = "True if the action is sensitive/consequential (such as calling, messaging, launching an external app, or opening settings).")
        )
    )

    private fun createChatModel(modelName: String, level: ThinkingLevel): GenerativeModel =
        Firebase.ai.generativeModel(
            modelName = modelName,
            systemInstruction = content { text(systemPrompt) },
            generationConfig = generationConfig {
                maxOutputTokens = 1024
                thinkingConfig = thinkingConfig {
                    thinkingLevel = level
                }
            }
        )

    private fun createPlannerModel(modelName: String, level: ThinkingLevel): GenerativeModel =
        Firebase.ai.generativeModel(
            modelName = modelName,
            systemInstruction = content {
                text(plannerSystemPrompt)
            },
            generationConfig = generationConfig {
                responseMimeType = "application/json"
                responseSchema = plannerSchema
                maxOutputTokens = 1024
                thinkingConfig = thinkingConfig {
                    thinkingLevel = level
                }
            }
        )

    private val primaryChatModel by lazy { createChatModel(PRIMARY_MODEL, ThinkingLevel.MINIMAL) }
    private val fallbackChatModel by lazy { createChatModel(FALLBACK_MODEL, ThinkingLevel.LOW) }

    private val primaryPlannerModel by lazy { createPlannerModel(PRIMARY_MODEL, ThinkingLevel.MINIMAL) }
    private val fallbackPlannerModel by lazy { createPlannerModel(FALLBACK_MODEL, ThinkingLevel.LOW) }

    private fun activeCustomApiKey(): String? = customApiKeyProvider()?.trim()?.takeIf { it.isNotEmpty() }

    private fun stripMarkdownJsonFence(raw: String): String {
        val trimmed = raw.trim()
        if (!trimmed.startsWith("```")) return trimmed
        return trimmed
            .removePrefix("```json")
            .removePrefix("```JSON")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()
    }

    private fun buildRestContents(
        recentHistory: List<ChatMessage>,
        userPrompt: String
    ): JSONArray {
        val array = JSONArray()
        recentHistory.forEach { msg ->
            val role = if (msg.role == "user") "user" else "model"
            array.put(
                JSONObject()
                    .put("role", role)
                    .put("parts", JSONArray().put(JSONObject().put("text", msg.content.take(400))))
            )
        }
        array.put(
            JSONObject()
                .put("role", "user")
                .put("parts", JSONArray().put(JSONObject().put("text", userPrompt)))
        )
        return array
    }

    private suspend fun executeRestWithFallback(
        apiKey: String,
        systemInstructionText: String,
        contents: JSONArray,
        jsonMode: Boolean = false,
        maxOutputTokens: Int = 4096
    ): Pair<String, String> {
        var primaryError: Exception? = null
        try {
            val text = withTimeout(PRIMARY_TIMEOUT_MS) {
                executeRestSingleModel(apiKey, PRIMARY_MODEL, systemInstructionText, contents, jsonMode, maxOutputTokens)
            }
            return PRIMARY_MODEL to text
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "Custom key primary model timed out; falling back")
            primaryError = e
        } catch (e: CancellationException) {
            throw e
        } catch (e: InvalidApiKeyException) {
            throw e
        } catch (e: Exception) {
            if (!isTransientRestFailure(e)) throw e
            Log.w(TAG, "Custom key primary model transient error (${e.javaClass.simpleName}); falling back")
            primaryError = e
        }
        return try {
            val text = withTimeout(FALLBACK_TIMEOUT_MS) {
                executeRestSingleModel(apiKey, FALLBACK_MODEL, systemInstructionText, contents, jsonMode, maxOutputTokens)
            }
            FALLBACK_MODEL to text
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            throw e.also { if (primaryError != null) Log.w(TAG, "Fallback model failed after primary error") }
        }
    }

    private fun isTransientRestFailure(e: Exception): Boolean {
        if (e is SocketTimeoutException || e is RequestTimeoutException) return true
        if (e is InvalidApiKeyException) return false
        val msg = e.message.orEmpty().lowercase()
        if (NON_TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(msg)) return false
        return TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(msg) ||
            TRANSIENT_SERVER_ERROR_PHRASES.any { it in msg }
    }

    private suspend fun executeRestSingleModel(
        apiKey: String,
        modelName: String,
        systemInstructionText: String,
        contents: JSONArray,
        jsonMode: Boolean,
        maxOutputTokens: Int
    ): String = withContext(Dispatchers.IO) {
        val genConfig = JSONObject().put("maxOutputTokens", maxOutputTokens)
        if (jsonMode) {
            genConfig.put("responseMimeType", "application/json")
        }
        val payload = JSONObject()
            .put(
                "system_instruction",
                JSONObject().put("parts", JSONArray().put(JSONObject().put("text", systemInstructionText)))
            )
            .put("contents", contents)
            .put("generationConfig", genConfig)

        val request = Request.Builder()
            .url("$GEMINI_REST_BASE/$modelName:generateContent")
            .header("x-goog-api-key", apiKey)
            .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()

        restClient.newCall(request).execute().use { response ->
            val rawBody = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                val apiErrorMsg = runCatching {
                    JSONObject(rawBody).optJSONObject("error")?.optString("message").orEmpty()
                }.getOrDefault("")
                val lowerErr = apiErrorMsg.lowercase()
                if (response.code == 401 || response.code == 403 || "api key not valid" in lowerErr || "api_key_invalid" in lowerErr) {
                    throw InvalidApiKeyException("Invalid Gemini API key. Check or remove it in Settings.")
                }
                if (response.code == 429) {
                    throw IllegalStateException("HTTP 429: Gemini API quota reached. Please wait and retry.")
                }
                if (response.code == 503 || response.code == 504) {
                    throw IllegalStateException("HTTP ${response.code}: Gemini service temporarily unavailable.")
                }
                val safeMsg = apiErrorMsg.replace(apiKey, "[REDACTED]").ifBlank { "Request failed (HTTP ${response.code})." }
                throw IllegalStateException("HTTP ${response.code}: $safeMsg")
            }

            val root = JSONObject(rawBody)
            val candidates = root.optJSONArray("candidates")
                ?: throw IllegalStateException("NOVA AI returned no candidates.")
            val first = candidates.optJSONObject(0)
                ?: throw IllegalStateException("NOVA AI returned an empty response.")
            val parts = first.optJSONObject("content")?.optJSONArray("parts")
                ?: throw IllegalStateException("NOVA AI returned no content parts.")
            val out = StringBuilder()
            for (i in 0 until parts.length()) {
                val part = parts.optJSONObject(i) ?: continue
                if (!part.optBoolean("thought", false)) {
                    out.append(part.optString("text", ""))
                }
            }
            out.toString()
        }
    }

    /**
     * Sends a lightweight test request using the provided Gemini API key to confirm it works.
     */
    suspend fun testCustomApiKey(apiKey: String): Result<String> {
        val cleaned = apiKey.trim()
        if (cleaned.isEmpty()) {
            return Result.failure(IllegalArgumentException("Please enter a Gemini API key to test."))
        }
        return try {
            val contents = buildRestContents(emptyList(), "Reply with OK.")
            val (modelUsed, _) = executeRestWithFallback(
                apiKey = cleaned,
                systemInstructionText = "Reply concisely with OK.",
                contents = contents,
                jsonMode = false,
                maxOutputTokens = 16
            )
            Result.success("API key verified · Connected to $modelUsed")
        } catch (e: CancellationException) {
            throw e
        } catch (e: InvalidApiKeyException) {
            Result.failure(e)
        } catch (e: IOException) {
            Result.failure(IllegalStateException("Network error while verifying API key."))
        } catch (e: Exception) {
            Result.failure(IllegalStateException(e.message?.replace(cleaned, "[REDACTED]") ?: "Unable to verify API key."))
        }
    }

    private fun isTransientAiFailure(e: Exception): Boolean {
        if (e is RequestTimeoutException || e is QuotaExceededException) return true
        if (e is ServerException) {
            val message = e.message.orEmpty().lowercase()
            if ("app check" in message || NON_TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message)) {
                return false
            }
            return TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message) ||
                TRANSIENT_SERVER_ERROR_PHRASES.any { it in message }
        }
        return false
    }

    private suspend fun <T> runWithFallback(
        primary: GenerativeModel,
        fallback: GenerativeModel,
        block: suspend (GenerativeModel) -> T
    ): T {
        try {
            return withTimeout(PRIMARY_TIMEOUT_MS) { block(primary) }
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "Primary model timed out after ${PRIMARY_TIMEOUT_MS}ms; falling back", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isTransientAiFailure(e)) throw e
            Log.w(TAG, "Primary model transient error; falling back", e)
        }
        return withTimeout(FALLBACK_TIMEOUT_MS) { block(fallback) }
    }

    suspend fun planTurn(
        userMessage: String,
        recentHistory: List<ChatMessage>,
        memories: List<MemoryItem>,
        languageMode: LanguageMode,
        connectedAppNames: List<String> = emptyList()
    ): PlannedAssistantTurn {
        val contextBlock = buildString {
            append("Preferred Language Mode: ${languageMode.displayName}\n")
            if (connectedAppNames.isNotEmpty()) {
                append("User-connected mobile apps: ${connectedAppNames.joinToString(", ")}\n")
            }
            if (memories.isNotEmpty()) {
                append("User-approved long-term memories:\n")
                memories.forEach { append("- [${it.category}] ${it.content}\n") }
            }
            if (recentHistory.isNotEmpty()) {
                append("Recent context:\n")
                recentHistory.takeLast(6).forEach { msg ->
                    append("${msg.role.uppercase()}: ${msg.content.take(200)}\n")
                }
            }
            append("\nUser: $userMessage")
        }

        val customKey = activeCustomApiKey()
        val jsonText = if (customKey != null) {
            executeRestWithFallback(
                apiKey = customKey,
                systemInstructionText = plannerSystemPrompt,
                contents = buildRestContents(emptyList(), contextBlock),
                jsonMode = true,
                maxOutputTokens = 1024
            ).second
        } else {
            runWithFallback(primaryPlannerModel, fallbackPlannerModel) { model ->
                val buffer = StringBuilder()
                model.generateContentStream(contextBlock).collect { chunk ->
                    buffer.append(chunk.text.orEmpty())
                }
                buffer.toString()
            }
        }

        if (jsonText.isBlank()) {
            throw IllegalStateException("NOVA AI returned an empty response.")
        }

        val obj = JSONObject(stripMarkdownJsonFence(jsonText))
        return PlannedAssistantTurn(
            toolId = obj.optString("toolId", "none"),
            toolQuery = obj.optString("toolQuery", ""),
            toolTime = obj.optString("toolTime", ""),
            toolTitle = obj.optString("toolTitle", ""),
            actionType = obj.optString("actionType", ""),
            contactName = obj.optString("contactName", ""),
            messageBody = obj.optString("messageBody", ""),
            appName = obj.optString("appName", ""),
            directReply = obj.optString("directReply", ""),
            suggestedMemory = obj.optString("suggestedMemory", ""),
            requiresConfirmation = obj.optBoolean("requiresConfirmation", false)
        )
    }

    suspend fun streamSynthesizedReply(
        userMessage: String,
        recentHistory: List<ChatMessage>,
        memories: List<MemoryItem>,
        toolName: String,
        toolFacts: String,
        languageMode: LanguageMode,
        onChunk: (String) -> Unit
    ): String {
        val historyContents = mutableListOf<Content>()
        recentHistory.takeLast(8).forEach { msg ->
            val role = if (msg.role == "user") "user" else "model"
            historyContents.add(content(role) { text(msg.content.take(400)) })
        }

        val prompt = buildString {
            append("Language mode: ${languageMode.displayName}.\n")
            if (memories.isNotEmpty()) {
                append("Active user preferences: ")
                append(memories.joinToString("; ") { it.content })
                append("\n")
            }
            append("User asked: $userMessage\n\n")
            append("Executed tool: $toolName\n")
            append("Tool output / facts:\n$toolFacts\n\n")
            when {
                toolFacts.contains("BEST PICK (#1):") ->
                    append("Clearly announce the #1 best YouTube video title, channel, views, and duration in natural spoken Bangla/English (2-3 short sentences, no raw URLs). Tell the user the clickable video links are right below.")
                toolFacts.contains("NotebookLM Audio Overview request") ->
                    append("Give an engaging, crisp podcast-style Audio Overview (4-6 spoken sentences in Bangla/English, no markdown or URLs) explaining the key takeaways of the video/topic, AND briefly confirm the NotebookLM app handoff status.")
                toolFacts.contains("ChatGPT image generation succeeded.") ->
                    append("Confirm cheerfully in 1-2 short spoken sentences in the user's language that the ChatGPT image has been generated and is now visible right in the chat bubble with Save and Share options.")
                toolFacts.contains("ChatGPT image generation request") ->
                    append("Explain clearly and honestly in 2-3 short spoken sentences in the user's language what happened (prompt sent/copied to ChatGPT app, tap Share -> NOVA AI after generating to display it here, or add OPENAI_API_KEY in AI Studio Secrets for automatic in-chat image generation).")
                else ->
                    append("Give a concise, natural spoken response summarizing the factual tool result in the user's language. Clearly separate fetched facts from any extra explanation.")
            }
        }

        val customKey = activeCustomApiKey()
        if (customKey != null) {
            val reply = executeRestWithFallback(
                apiKey = customKey,
                systemInstructionText = systemPrompt,
                contents = buildRestContents(recentHistory.takeLast(6), prompt),
                jsonMode = false,
                maxOutputTokens = 1024
            ).second
            if (reply.isNotBlank()) onChunk(reply)
            return reply
        }

        return runWithFallback(primaryChatModel, fallbackChatModel) { model ->
            val chat = model.startChat(history = historyContents)
            val accumulated = StringBuilder()
            chat.sendMessageStream(prompt).collect { chunk ->
                val delta = chunk.text
                if (!delta.isNullOrEmpty()) {
                    accumulated.append(delta)
                    onChunk(accumulated.toString())
                }
            }
            accumulated.toString()
        }
    }

    suspend fun streamConversationReply(
        userMessage: String,
        recentHistory: List<ChatMessage>,
        memories: List<MemoryItem>,
        languageMode: LanguageMode,
        onChunk: (String) -> Unit
    ): String {
        val historyContents = mutableListOf<Content>()
        recentHistory.takeLast(10).forEach { msg ->
            val role = if (msg.role == "user") "user" else "model"
            historyContents.add(content(role) { text(msg.content.take(400)) })
        }

        val prompt = buildString {
            if (memories.isNotEmpty()) {
                append("[User-approved context: ${memories.joinToString("; ") { it.content }}]\n")
            }
            if (languageMode != LanguageMode.AUTO) {
                append("[Respond in ${languageMode.displayName}]\n")
            }
            append(userMessage)
        }

        val customKey = activeCustomApiKey()
        if (customKey != null) {
            val reply = executeRestWithFallback(
                apiKey = customKey,
                systemInstructionText = systemPrompt,
                contents = buildRestContents(recentHistory.takeLast(6), prompt),
                jsonMode = false,
                maxOutputTokens = 1024
            ).second
            if (reply.isNotBlank()) onChunk(reply)
            return reply
        }

        return runWithFallback(primaryChatModel, fallbackChatModel) { model ->
            val chat = model.startChat(history = historyContents)
            val accumulated = StringBuilder()
            chat.sendMessageStream(prompt).collect { chunk ->
                val delta = chunk.text
                if (!delta.isNullOrEmpty()) {
                    accumulated.append(delta)
                    onChunk(accumulated.toString())
                }
            }
            accumulated.toString()
        }
    }
}
