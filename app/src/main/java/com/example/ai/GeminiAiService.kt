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
private const val PRIMARY_MODEL = "gemini-4-hydrogen"
private const val FALLBACK_MODEL = "gemini-3.5-flash-lite"
private const val PRIMARY_TIMEOUT_MS = 25_000L
private const val FALLBACK_TIMEOUT_MS = 35_000L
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
 * Bilingual Gemini AI service powered by Firebase AI Logic (`Firebase.ai`) and App Check by default.
 * When the user explicitly saves their own Gemini API key in Settings, requests route directly
 * through the Gemini REST API using the `x-goog-api-key` header (never in URLs or logs).
 * Uses `gemini-4-hydrogen` (ThinkingLevel.LOW) paired with split-timeout failover to
 * `gemini-3.5-flash-lite` (ThinkingLevel.MINIMAL).
 */
class GeminiAiService(
    private val customApiKeyProvider: () -> String? = { null }
) {
    // Intentionally configured without logging interceptors so x-goog-api-key is never logged.
    private val restClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(35, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .build()
    }

    private val plannerSystemPrompt: String by lazy {
        """
        $systemPrompt
        Classify English, Bangla (বাংলা), and Banglish voice requests into a tool JSON object with keys:
        toolId (one of: none, web_search, reminder, calculator, notes, app_launcher, app_action, device_settings),
        toolTitle, toolQuery, toolTime, actionType (whatsapp_message, whatsapp_call, phone_call, sms, email, google_search, youtube_search, maps, share_text, or empty),
        contactName, messageBody, appName, directReply, suggestedMemory, requiresConfirmation (boolean).
        Examples:
        - WhatsApp call (e.g. "WhatsApp e Rahim ke call dao", "Call Mom on WhatsApp") -> toolId="app_action", actionType="whatsapp_call", contactName=<name/number>
        - WhatsApp SMS/msg (e.g. "WhatsApp e Karim ke msg dao ami aschi") -> toolId="app_action", actionType="whatsapp_message", contactName=<name/number>, messageBody=<text>
        - Phone call (e.g. "Rahim ke call koro", "Call 017...") -> toolId="app_action", actionType="phone_call", contactName=<name/number>
        - Phone SMS (e.g. "Rahim ke SMS pathao hello") -> toolId="app_action", actionType="sms", contactName=<name/number>, messageBody=<text>
        - YouTube search/video (e.g. "YouTube e Bangla natok video khuje dao", "Play lofi on YouTube") -> toolId="app_action", actionType="youtube_search", messageBody=<topic>, requiresConfirmation=false
        - Google search (e.g. "Google e gold price search koro", "গুগলে সার্চ করো...") -> toolId="app_action", actionType="google_search", messageBody=<query>, requiresConfirmation=false
        - Quick fact lookup inside chat -> toolId="web_search", toolQuery=<query>
        - Reminders, calculator, notes, opening apps, device settings -> corresponding toolId.
        Return valid JSON only.
        """.trimIndent()
    }

    private val systemPrompt = """
        You are NOVA AI, a calm, intelligent, concise bilingual personal voice assistant on Android.
        You fluently understand and respond in Bangla (বাংলা), English, and natural Bangla-English code-switching.
        Always match the user's language (or the preferred language setting if specified).
        Keep spoken answers crisp, helpful, natural, and free of raw markdown symbols.
        Never claim to have accessed private data, device sensors, or the internet unless a tool result is explicitly provided to you.
        Never invent passwords, URLs, or facts; clearly distinguish tool-fetched facts from your explanation.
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
                    "device_settings"
                ),
                description = "Which local/web tool should execute. Use 'app_action' to call, SMS, WhatsApp message/call, email, map search, YouTube search, or share text into a connected app."
            ),
            "toolTitle" to Schema.string(description = "Short title for reminder or note, or empty string."),
            "toolQuery" to Schema.string(description = "Search query, math expression, note body, app name, or settings target (wifi, bluetooth, display, sound, battery, notifications)."),
            "toolTime" to Schema.string(description = "Natural-language time/date expression for reminders in English or Bangla, or empty string."),
            "actionType" to Schema.string(description = "For app_action: one of whatsapp_message, whatsapp_call, phone_call, sms, email, google_search, youtube_search, maps, share_text. Otherwise empty string."),
            "contactName" to Schema.string(description = "For app_action: saved contact name, phone number, or email address. Otherwise empty string."),
            "messageBody" to Schema.string(description = "For app_action: message text to pre-fill in WhatsApp/SMS/email/share or search topic/query for Google/YouTube/Maps. Otherwise empty string."),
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
                thinkingConfig = thinkingConfig {
                    thinkingLevel = level
                }
            }
        )

    private fun createPlannerModel(modelName: String, level: ThinkingLevel): GenerativeModel =
        Firebase.ai.generativeModel(
            modelName = modelName,
            systemInstruction = content {
                text(
                    """
                    $systemPrompt
                    Classify English, Bangla (বাংলা), and Banglish voice requests into a tool JSON:
                    - WhatsApp call (e.g. "WhatsApp e Rahim ke call dao", "Call Mom on WhatsApp") -> toolId="app_action", actionType="whatsapp_call", contactName=<name/number>
                    - WhatsApp SMS/msg (e.g. "WhatsApp e Karim ke msg dao ami aschi") -> toolId="app_action", actionType="whatsapp_message", contactName=<name/number>, messageBody=<text>
                    - Phone call (e.g. "Rahim ke call koro", "Call 017...") -> toolId="app_action", actionType="phone_call", contactName=<name/number>
                    - Phone SMS (e.g. "Rahim ke SMS pathao hello") -> toolId="app_action", actionType="sms", contactName=<name/number>, messageBody=<text>
                    - YouTube search/video (e.g. "YouTube e Bangla natok video khuje dao", "Play lofi on YouTube") -> toolId="app_action", actionType="youtube_search", messageBody=<topic>, requiresConfirmation=false
                    - Google search (e.g. "Google e gold price search koro", "গুগলে সার্চ করো...") -> toolId="app_action", actionType="google_search", messageBody=<query>, requiresConfirmation=false
                    - Quick fact lookup inside chat -> toolId="web_search", toolQuery=<query>
                    - Reminders, calculator, notes, opening apps, device settings -> corresponding toolId.
                    """.trimIndent()
                )
            },
            generationConfig = generationConfig {
                responseMimeType = "application/json"
                responseSchema = plannerSchema
                maxOutputTokens = 4096
                thinkingConfig = thinkingConfig {
                    thinkingLevel = level
                }
            }
        )

    private val primaryChatModel by lazy { createChatModel(PRIMARY_MODEL, ThinkingLevel.LOW) }
    private val fallbackChatModel by lazy { createChatModel(FALLBACK_MODEL, ThinkingLevel.MINIMAL) }

    private val primaryPlannerModel by lazy { createPlannerModel(PRIMARY_MODEL, ThinkingLevel.LOW) }
    private val fallbackPlannerModel by lazy { createPlannerModel(FALLBACK_MODEL, ThinkingLevel.MINIMAL) }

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
                append("Recent conversation context:\n")
                recentHistory.takeLast(8).forEach { msg ->
                    append("${msg.role.uppercase()}: ${msg.content.take(260)}\n")
                }
            }
            append("\nCurrent user message: $userMessage")
        }

        val customKey = activeCustomApiKey()
        val jsonText = if (customKey != null) {
            executeRestWithFallback(
                apiKey = customKey,
                systemInstructionText = plannerSystemPrompt,
                contents = buildRestContents(emptyList(), contextBlock),
                jsonMode = true,
                maxOutputTokens = 4096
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
            append("Give a concise, natural spoken response summarizing the factual tool result in the user's language. Clearly separate fetched facts from any extra explanation.")
        }

        val customKey = activeCustomApiKey()
        if (customKey != null) {
            val reply = executeRestWithFallback(
                apiKey = customKey,
                systemInstructionText = systemPrompt,
                contents = buildRestContents(recentHistory.takeLast(8), prompt),
                jsonMode = false,
                maxOutputTokens = 2048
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
                contents = buildRestContents(recentHistory.takeLast(10), prompt),
                jsonMode = false,
                maxOutputTokens = 2048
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
