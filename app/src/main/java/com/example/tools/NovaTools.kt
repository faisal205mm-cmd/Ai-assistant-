package com.example.tools

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import android.util.Log
import com.example.data.repository.NovaRepository
import com.example.domain.engine.BilingualDateParser
import com.example.domain.engine.SafeExpressionEvaluator
import com.example.domain.model.LaunchableApp
import com.example.domain.model.ReminderParseResult
import com.example.domain.model.SettingShortcut
import com.example.domain.model.SourceLink
import com.example.domain.model.ToolExecutionResult
import com.example.workers.ReminderScheduler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

private const val TAG = "NovaTools"

interface NovaTool {
    val id: String
    val name: String
    val inputSchemaDescription: String
    suspend fun execute(args: Map<String, String>): ToolExecutionResult
}

/**
 * Modular registry holding all approved NOVA AI tools.
 * Every tool validates input, checks permissions/OS availability, and returns structured output.
 */
class ToolRegistry(private val tools: List<NovaTool>) {
    private val map = tools.associateBy { it.id }

    fun getTool(id: String): NovaTool? = map[id]
    fun allTools(): List<NovaTool> = tools

    suspend fun execute(toolId: String, args: Map<String, String>): ToolExecutionResult {
        val tool = map[toolId] ?: return ToolExecutionResult(
            toolId = toolId,
            success = false,
            summary = "Tool '$toolId' is not registered.",
            errorMessage = "Unknown tool: $toolId"
        )
        return try {
            tool.execute(args)
        } catch (e: Exception) {
            Log.e(TAG, "Tool '$toolId' execution error", e)
            ToolExecutionResult(
                toolId = toolId,
                success = false,
                summary = "Tool execution failed: ${e.localizedMessage ?: "unexpected error"}",
                errorMessage = e.localizedMessage
            )
        }
    }
}

/**
 * Tool A: Real Web Search via Wikipedia OpenSearch / REST + DuckDuckGo Instant Answer API.
 * Returns verified source URLs and clearly labels fetched facts vs. AI explanation.
 */
class WebSearchTool : NovaTool {
    override val id = "web_search"
    override val name = "Web Search"
    override val inputSchemaDescription = "{ query: non-empty search string }"

    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .build()

    override suspend fun execute(args: Map<String, String>): ToolExecutionResult = withContext(Dispatchers.IO) {
        val query = args["query"].orEmpty().trim()
        if (query.isBlank()) {
            return@withContext ToolExecutionResult(
                toolId = id,
                success = false,
                summary = "Please provide a search query.",
                needsClarification = true,
                errorMessage = "Empty search query."
            )
        }

        val sources = mutableListOf<SourceLink>()
        val facts = StringBuilder()
        val encoded = URLEncoder.encode(query, "UTF-8")

        // 1. DuckDuckGo Instant Answer API (zero-key public JSON endpoint)
        try {
            val ddgReq = Request.Builder()
                .url("https://api.duckduckgo.com/?q=$encoded&format=json&no_html=1&skip_disambig=1")
                .header("User-Agent", "NOVA-AI-Android/1.0")
                .build()
            client.newCall(ddgReq).execute().use { resp ->
                if (resp.isSuccessful) {
                    val body = resp.body?.string().orEmpty()
                    if (body.isNotBlank()) {
                        val json = JSONObject(body)
                        val abstractText = json.optString("AbstractText").trim()
                        val abstractUrl = json.optString("AbstractURL").trim()
                        val heading = json.optString("Heading").trim().ifBlank { query }
                        if (abstractText.isNotBlank() && abstractUrl.isNotBlank()) {
                            sources.add(SourceLink(heading, abstractUrl, abstractText.take(220)))
                            facts.append("Source [DuckDuckGo/Reference]: $abstractText\n")
                        }
                        val related = json.optJSONArray("RelatedTopics")
                        if (related != null) {
                            for (i in 0 until minOf(related.length(), 4)) {
                                val item = related.optJSONObject(i) ?: continue
                                val text = item.optString("Text").trim()
                                val url = item.optString("FirstURL").trim()
                                if (text.isNotBlank() && url.isNotBlank() && sources.none { it.url == url }) {
                                    sources.add(SourceLink(text.take(64), url, text.take(180)))
                                }
                            }
                        }
                    }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "DuckDuckGo search error", e)
        }

        // 2. Wikipedia Search API (supports English & Bangla scripts automatically)
        val hasBangla = query.any { it in '\u0980'..'\u09FF' }
        val wikiHost = if (hasBangla) "bn.wikipedia.org" else "en.wikipedia.org"
        try {
            val wikiReq = Request.Builder()
                .url("https://$wikiHost/w/api.php?action=query&list=search&srsearch=$encoded&format=json&utf8=1&srlimit=4")
                .header("User-Agent", "NOVA-AI-Android/1.0")
                .build()
            client.newCall(wikiReq).execute().use { resp ->
                if (resp.isSuccessful) {
                    val body = resp.body?.string().orEmpty()
                    val results = JSONObject(body).optJSONObject("query")?.optJSONArray("search")
                    if (results != null) {
                        for (i in 0 until results.length()) {
                            val obj = results.optJSONObject(i) ?: continue
                            val title = obj.optString("title").trim()
                            val snippet = obj.optString("snippet")
                                .replace(Regex("<[^>]*>"), "")
                                .replace("&quot;", "\"")
                                .replace("&amp;", "&")
                                .trim()
                            val pageUrl = "https://$wikiHost/wiki/${URLEncoder.encode(title.replace(" ", "_"), "UTF-8")}"
                            if (title.isNotBlank() && sources.none { it.url == pageUrl }) {
                                sources.add(SourceLink(title, pageUrl, snippet))
                                facts.append("- $title: $snippet\n")
                            }
                        }
                    }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Wikipedia search error", e)
        }

        if (sources.isEmpty()) {
            return@withContext ToolExecutionResult(
                toolId = id,
                success = false,
                summary = "No live web results found for \"$query\". Check your internet connection or try a broader query.",
                errorMessage = "No results or network unavailable."
            )
        }

        ToolExecutionResult(
            toolId = id,
            success = true,
            summary = "Found ${sources.size} live web sources for \"$query\".",
            factualData = "Verified web results for \"$query\":\n$facts",
            sources = sources.take(6)
        )
    }
}

/**
 * Tool B: Bilingual Reminders backed by Room + WorkManager + NotificationManager.
 */
class ReminderTool(
    private val context: Context,
    private val repository: NovaRepository
) : NovaTool {
    override val id = "reminder"
    override val name = "Reminders"
    override val inputSchemaDescription = "{ title: string, time: natural-language Bangla/English date & time }"

    override suspend fun execute(args: Map<String, String>): ToolExecutionResult {
        val rawTitle = args["title"].orEmpty().ifBlank { args["query"].orEmpty() }.trim()
        val rawTime = args["time"].orEmpty().trim()
        if (rawTitle.isBlank()) {
            return ToolExecutionResult(
                toolId = id,
                success = false,
                summary = "What should I remind you about?",
                needsClarification = true,
                errorMessage = "Missing reminder title."
            )
        }

        return when (val parsed = BilingualDateParser.parse(rawTitle, rawTime)) {
            is ReminderParseResult.Ambiguous -> {
                ToolExecutionResult(
                    toolId = id,
                    success = false,
                    summary = "${parsed.reason}\nSuggestions: ${parsed.suggestions.joinToString(", ")}",
                    needsClarification = true,
                    factualData = parsed.reason
                )
            }
            is ReminderParseResult.Parsed -> {
                val idInserted = repository.addReminder(parsed.title, parsed.triggerAtMillis)
                val workId = ReminderScheduler.schedule(context, idInserted, parsed.title, parsed.triggerAtMillis)
                repository.setReminderWorkId(idInserted, workId)
                ToolExecutionResult(
                    toolId = id,
                    success = true,
                    summary = "Reminder set: \"${parsed.title}\" for ${parsed.humanTime}.",
                    factualData = "Saved reminder #${idInserted}: \"${parsed.title}\" scheduled for ${parsed.humanTime}."
                )
            }
        }
    }
}

/**
 * Tool C: Safe Calculator (never evaluates arbitrary code).
 */
class CalculatorTool : NovaTool {
    override val id = "calculator"
    override val name = "Calculator"
    override val inputSchemaDescription = "{ query: mathematical expression, percentage, or basic finance formula }"

    override suspend fun execute(args: Map<String, String>): ToolExecutionResult {
        val expr = args["query"].orEmpty().trim()
        val res = SafeExpressionEvaluator.evaluate(expr)
        return res.fold(
            onSuccess = { calc ->
                ToolExecutionResult(
                    toolId = id,
                    success = true,
                    summary = "${calc.normalizedExpression} = ${calc.formatted}",
                    factualData = "Exact calculation result: ${calc.normalizedExpression} = ${calc.formatted}"
                )
            },
            onFailure = { err ->
                ToolExecutionResult(
                    toolId = id,
                    success = false,
                    summary = err.message ?: "Invalid math expression.",
                    errorMessage = err.message
                )
            }
        )
    }
}

/**
 * Tool D: Notes stored persistently in Room.
 */
class NotesTool(private val repository: NovaRepository) : NovaTool {
    override val id = "notes"
    override val name = "Notes"
    override val inputSchemaDescription = "{ action: create|search, title: string, query: note content or search query }"

    override suspend fun execute(args: Map<String, String>): ToolExecutionResult {
        val query = args["query"].orEmpty().trim()
        val title = args["title"].orEmpty().trim()
        val action = args["action"].orEmpty().lowercase()

        if (action == "search" || (query.startsWith("search ", true) || query.startsWith("find ", true))) {
            val term = query.removePrefix("search ").removePrefix("find ").trim()
            val matches = repository.searchNotes(term)
            return if (matches.isEmpty()) {
                ToolExecutionResult(
                    toolId = id,
                    success = true,
                    summary = "No saved notes matched \"$term\".",
                    factualData = "Searched local notes for \"$term\": 0 matches."
                )
            } else {
                val preview = matches.take(5).joinToString("\n") { "- ${it.title}: ${it.content.take(100)}" }
                ToolExecutionResult(
                    toolId = id,
                    success = true,
                    summary = "Found ${matches.size} note(s):\n$preview",
                    factualData = "Matching local notes:\n$preview"
                )
            }
        }

        if (query.isBlank() && title.isBlank()) {
            return ToolExecutionResult(
                toolId = id,
                success = false,
                summary = "What would you like me to save in your note?",
                needsClarification = true,
                errorMessage = "Empty note content."
            )
        }

        val finalTitle = title.ifBlank { query.take(36) }
        val finalBody = query.ifBlank { title }
        repository.addNote(finalTitle, finalBody)
        return ToolExecutionResult(
            toolId = id,
            success = true,
            summary = "Saved note \"$finalTitle\" locally.",
            factualData = "Created local note titled \"$finalTitle\" with content: \"$finalBody\"."
        )
    }
}

/**
 * Tool E: App Launcher respecting Android 11+ <queries> package visibility rules.
 */
class AppLauncherTool(
    private val context: Context,
    private val repository: NovaRepository
) : NovaTool {
    override val id = "app_launcher"
    override val name = "App Launcher"
    override val inputSchemaDescription = "{ query: app display name, custom alias, or package name }"

    fun listLaunchableApps(): List<LaunchableApp> {
        val pm = context.packageManager
        val intent = Intent(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_LAUNCHER) }
        // IMPORTANT: Do NOT pass MATCH_DEFAULT_ONLY here — most launcher activities (WhatsApp,
        // ChatGPT, Gemini, Facebook, NotebookLM, etc.) do not declare CATEGORY_DEFAULT and
        // would otherwise be hidden from the list.
        val resolved = try {
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
                pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0L))
            } else {
                @Suppress("DEPRECATION")
                pm.queryIntentActivities(intent, 0)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed querying launchable apps", e)
            emptyList()
        }
        return resolved
            .filter { it.activityInfo.packageName != context.packageName }
            .map { info ->
                val label = runCatching { info.loadLabel(pm)?.toString().orEmpty() }
                    .getOrDefault("")
                    .trim()
                    .ifBlank { info.activityInfo.packageName }
                LaunchableApp(
                    appName = label,
                    packageName = info.activityInfo.packageName
                )
            }
            .distinctBy { it.packageName }
            .sortedBy { it.appName.lowercase() }
    }

    suspend fun listLaunchableAppsAsync(): List<LaunchableApp> = withContext(Dispatchers.IO) {
        listLaunchableApps()
    }

    fun launchPackage(packageName: String): Result<String> {
        return try {
            val launchIntent = context.packageManager.getLaunchIntentForPackage(packageName)
                ?: return Result.failure(IllegalStateException("App is not installed or cannot be launched."))
            launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(launchIntent)
            Result.success("Opened app successfully.")
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun execute(args: Map<String, String>): ToolExecutionResult {
        val target = args["query"].orEmpty().trim()
        if (target.isBlank()) {
            return ToolExecutionResult(
                toolId = id,
                success = false,
                summary = "Which app would you like to open?",
                needsClarification = true,
                errorMessage = "App name is empty."
            )
        }

        val connected = repository.getConnectedApps()
        val connectedMatch = connected.firstOrNull {
            it.alias.isNotBlank() && it.alias.equals(target, true)
        } ?: connected.firstOrNull {
            it.packageName.equals(target, true) || it.appName.equals(target, true)
        } ?: connected.firstOrNull {
            (it.alias.isNotBlank() && it.alias.contains(target, true)) || it.appName.contains(target, true)
        }

        val match = connectedMatch?.let { LaunchableApp(it.appName, it.packageName) } ?: run {
            val apps = listLaunchableApps()
            apps.firstOrNull { it.packageName.equals(target, true) }
                ?: apps.firstOrNull { it.appName.equals(target, true) }
                ?: apps.firstOrNull { it.appName.contains(target, true) }
        }

        if (match == null) {
            return ToolExecutionResult(
                toolId = id,
                success = false,
                summary = "I couldn't find \"$target\" installed on this device.",
                errorMessage = "App not installed: $target"
            )
        }

        return launchPackage(match.packageName).fold(
            onSuccess = {
                ToolExecutionResult(
                    toolId = id,
                    success = true,
                    summary = "Opening ${match.appName}.",
                    factualData = "Launched app ${match.appName} (${match.packageName})."
                )
            },
            onFailure = { e ->
                ToolExecutionResult(
                    toolId = id,
                    success = false,
                    summary = "Unable to open ${match.appName}: ${e.localizedMessage ?: "error"}.",
                    errorMessage = e.localizedMessage
                )
            }
        )
    }
}

/**
 * Tool F: Device Settings using officially supported Android Settings Intents only.
 */
class DeviceSettingsTool(private val context: Context) : NovaTool {
    override val id = "device_settings"
    override val name = "Device Settings"
    override val inputSchemaDescription = "{ query: wifi | bluetooth | display | sound | battery | notifications | accessibility | app }"

    val shortcuts: List<SettingShortcut> = listOf(
        SettingShortcut("wifi", "Wi-Fi", "Manage wireless networks", Settings.ACTION_WIFI_SETTINGS),
        SettingShortcut("bluetooth", "Bluetooth", "Pair & manage devices", Settings.ACTION_BLUETOOTH_SETTINGS),
        SettingShortcut("display", "Display", "Brightness, dark mode & timeout", Settings.ACTION_DISPLAY_SETTINGS),
        SettingShortcut("sound", "Sound & Vibration", "Volume, ringtone & alerts", Settings.ACTION_SOUND_SETTINGS),
        SettingShortcut("battery", "Battery", "Power usage & saver mode", Settings.ACTION_BATTERY_SAVER_SETTINGS),
        SettingShortcut("notifications", "Notifications", "App alert preferences", Settings.ACTION_APP_NOTIFICATION_SETTINGS),
        SettingShortcut("accessibility", "Accessibility", "TalkBack, captions & zoom", Settings.ACTION_ACCESSIBILITY_SETTINGS),
        SettingShortcut("app", "NOVA App Info", "Permissions & storage details", Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
    )

    fun openShortcut(shortcut: SettingShortcut): Result<String> {
        return try {
            val intent = when (shortcut.id) {
                "app" -> Intent(shortcut.action).apply {
                    data = Uri.fromParts("package", context.packageName, null)
                }
                "notifications" -> Intent(shortcut.action).apply {
                    putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                }
                else -> Intent(shortcut.action)
            }.apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (intent.resolveActivity(context.packageManager) != null) {
                context.startActivity(intent)
                Result.success("Opened ${shortcut.title} settings.")
            } else {
                val fallback = Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(fallback)
                Result.success("Opened System Settings (direct ${shortcut.title} screen unavailable on this device).")
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun execute(args: Map<String, String>): ToolExecutionResult {
        val q = args["query"].orEmpty().trim().lowercase()
        val shortcut = shortcuts.firstOrNull {
            q.contains(it.id) || q.contains(it.title.lowercase())
        } ?: when {
            "net" in q || "internet" in q || "ওয়াইফাই" in q -> shortcuts.first { it.id == "wifi" }
            "bt" in q || "ব্লুটুথ" in q -> shortcuts.first { it.id == "bluetooth" }
            "screen" in q || "bright" in q || "ডিসপ্লে" in q -> shortcuts.first { it.id == "display" }
            "volume" in q || "audio" in q || "সাউন্ড" in q -> shortcuts.first { it.id == "sound" }
            "power" in q || "charge" in q || "ব্যাটারি" in q -> shortcuts.first { it.id == "battery" }
            "perm" in q || "privacy" in q -> shortcuts.first { it.id == "app" }
            else -> null
        }

        if (shortcut == null) {
            return ToolExecutionResult(
                toolId = id,
                success = false,
                summary = "Please specify which setting to open: Wi-Fi, Bluetooth, Display, Sound, Battery, Notifications, or Accessibility.",
                needsClarification = true
            )
        }

        return openShortcut(shortcut).fold(
            onSuccess = { msg ->
                ToolExecutionResult(toolId = id, success = true, summary = msg, factualData = msg)
            },
            onFailure = { e ->
                ToolExecutionResult(
                    toolId = id,
                    success = false,
                    summary = "Could not open ${shortcut.title} settings: ${e.localizedMessage ?: "unsupported"}",
                    errorMessage = e.localizedMessage
                )
            }
        )
    }
}
