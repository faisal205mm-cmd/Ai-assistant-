package com.example.voice

import android.util.Log
import com.example.tools.ToolRegistry
import com.google.firebase.ai.type.FunctionCallPart
import com.google.firebase.ai.type.FunctionDeclaration
import com.google.firebase.ai.type.FunctionResponsePart
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.Tool
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

private const val TAG = "NovaLiveSkillBridge"
private const val MAX_ARG_LENGTH = 500

data class ValidatedSkillCall(
    val toolId: String,
    val mappedArgs: Map<String, String>,
    val displayLabel: String,
    val requiresConfirmation: Boolean
)

sealed class SkillValidationResult {
    data class Valid(val call: ValidatedSkillCall) : SkillValidationResult()
    data class Invalid(val reason: String) : SkillValidationResult()
}

/**
 * Pure Kotlin validator for function-call arguments coming from Gemini Live.
 * Never allows arbitrary shell commands, unknown tool names, or unbounded strings.
 */
object LiveSkillValidator {
    private val allowedSettings = setOf(
        "wifi", "bluetooth", "display", "sound", "battery", "notifications", "accessibility", "app"
    )
    private val allowedAssistantActions = setOf(
        "set_alarm", "show_alarms", "set_timer", "flashlight_on", "flashlight_off", "calendar_event", "open_assistant"
    )
    private val shellDangerPattern = Regex("(;\\s*(rm|sh|bash|su|chmod|curl|wget)|&&\\s*(rm|sh|su)|`[^`]+`|\\$\\([^)]+\\))", RegexOption.IGNORE_CASE)

    fun validate(functionName: String, rawArgs: Map<String, String>): SkillValidationResult {
        val cleanName = functionName.trim().lowercase()
        val sanitized = rawArgs.mapValues { (_, v) -> v.trim().take(MAX_ARG_LENGTH) }

        if (sanitized.values.any { shellDangerPattern.containsMatchIn(it) }) {
            return SkillValidationResult.Invalid("Rejected unsafe command characters in arguments.")
        }

        return when (cleanName) {
            "web_search" -> {
                val query = sanitized["query"].orEmpty()
                if (query.isBlank()) {
                    SkillValidationResult.Invalid("Search query cannot be empty.")
                } else {
                    SkillValidationResult.Valid(
                        ValidatedSkillCall(
                            toolId = "web_search",
                            mappedArgs = mapOf("query" to query),
                            displayLabel = "Web Search",
                            requiresConfirmation = false
                        )
                    )
                }
            }
            "create_reminder" -> {
                val title = sanitized["title"].orEmpty()
                val time = sanitized["time"].orEmpty()
                if (title.isBlank()) {
                    SkillValidationResult.Invalid("Reminder title cannot be empty.")
                } else {
                    SkillValidationResult.Valid(
                        ValidatedSkillCall(
                            toolId = "reminder",
                            mappedArgs = mapOf("title" to title, "time" to time),
                            displayLabel = "Set Reminder",
                            requiresConfirmation = false
                        )
                    )
                }
            }
            "calculate" -> {
                val expression = sanitized["expression"].orEmpty().ifBlank { sanitized["query"].orEmpty() }
                if (expression.isBlank()) {
                    SkillValidationResult.Invalid("Math expression cannot be empty.")
                } else {
                    SkillValidationResult.Valid(
                        ValidatedSkillCall(
                            toolId = "calculator",
                            mappedArgs = mapOf("query" to expression),
                            displayLabel = "Calculator",
                            requiresConfirmation = false
                        )
                    )
                }
            }
            "save_note" -> {
                val title = sanitized["title"].orEmpty()
                val content = sanitized["content"].orEmpty().ifBlank { sanitized["query"].orEmpty() }
                if (title.isBlank() && content.isBlank()) {
                    SkillValidationResult.Invalid("Note title or content is required.")
                } else {
                    SkillValidationResult.Valid(
                        ValidatedSkillCall(
                            toolId = "notes",
                            mappedArgs = mapOf("action" to "create", "title" to title, "query" to content),
                            displayLabel = "Save Note",
                            requiresConfirmation = false
                        )
                    )
                }
            }
            "search_notes" -> {
                val query = sanitized["query"].orEmpty()
                if (query.isBlank()) {
                    SkillValidationResult.Invalid("Search term for notes cannot be empty.")
                } else {
                    SkillValidationResult.Valid(
                        ValidatedSkillCall(
                            toolId = "notes",
                            mappedArgs = mapOf("action" to "search", "query" to query),
                            displayLabel = "Search Notes",
                            requiresConfirmation = false
                        )
                    )
                }
            }
            "open_app" -> {
                val appName = sanitized["app_name"].orEmpty().ifBlank { sanitized["query"].orEmpty() }
                if (appName.isBlank()) {
                    SkillValidationResult.Invalid("App name cannot be empty.")
                } else {
                    SkillValidationResult.Valid(
                        ValidatedSkillCall(
                            toolId = "app_launcher",
                            mappedArgs = mapOf("query" to appName),
                            displayLabel = "Open $appName",
                            requiresConfirmation = true
                        )
                    )
                }
            }
            "open_device_setting" -> {
                val setting = sanitized["setting"].orEmpty().ifBlank { sanitized["query"].orEmpty() }.lowercase()
                if (setting !in allowedSettings) {
                    SkillValidationResult.Invalid("Unsupported setting '$setting'. Allowed: ${allowedSettings.joinToString(", ")}.")
                } else {
                    SkillValidationResult.Valid(
                        ValidatedSkillCall(
                            toolId = "device_settings",
                            mappedArgs = mapOf("query" to setting),
                            displayLabel = "Open ${setting.replaceFirstChar { it.uppercase() }} Settings",
                            requiresConfirmation = true
                        )
                    )
                }
            }
            "device_assistant" -> {
                val action = sanitized["action_type"].orEmpty().lowercase()
                val query = sanitized["query"].orEmpty()
                val time = sanitized["time"].orEmpty()
                if (action !in allowedAssistantActions) {
                    SkillValidationResult.Invalid("Unsupported device action '$action'.")
                } else {
                    SkillValidationResult.Valid(
                        ValidatedSkillCall(
                            toolId = "device_assistant",
                            mappedArgs = mapOf(
                                "actionType" to action,
                                "query" to query,
                                "time" to time
                            ),
                            displayLabel = action.replace('_', ' ').replaceFirstChar { it.uppercase() },
                            requiresConfirmation = false
                        )
                    )
                }
            }
            else -> SkillValidationResult.Invalid("Unknown or disallowed tool '$cleanName'.")
        }
    }
}

/**
 * Bridges Firebase AI Logic Gemini Live function declarations to NOVA AI's existing [ToolRegistry].
 * All arguments are validated by [LiveSkillValidator] and sensitive device/app actions require
 * explicit user confirmation through [onSensitiveActionRequested].
 */
class NovaLiveSkillBridge(
    private val toolRegistry: ToolRegistry,
    private val onSensitiveActionRequested: (toolId: String, args: Map<String, String>, label: String) -> Unit = { _, _, _ -> }
) {
    fun buildDeclaredTools(): List<Tool> {
        val declarations = listOf(
            FunctionDeclaration(
                name = "web_search",
                description = "Search live public web sources (DuckDuckGo and Wikipedia) in Bangla or English for factual questions.",
                parameters = mapOf(
                    "query" to Schema.string("Concise search query in Bangla or English.")
                )
            ),
            FunctionDeclaration(
                name = "create_reminder",
                description = "Create a local scheduled reminder with a title and natural-language Bangla or English date/time.",
                parameters = mapOf(
                    "title" to Schema.string("Short reminder title."),
                    "time" to Schema.string("When to trigger the reminder, e.g. tomorrow 8am or কাল সকাল ৮টা.")
                )
            ),
            FunctionDeclaration(
                name = "calculate",
                description = "Evaluate a safe mathematical expression or percentage calculation.",
                parameters = mapOf(
                    "expression" to Schema.string("Math expression such as (250 * 0.15) + 40.")
                )
            ),
            FunctionDeclaration(
                name = "save_note",
                description = "Save a note locally on the user's device.",
                parameters = mapOf(
                    "title" to Schema.string("Short title for the note."),
                    "content" to Schema.string("Full text body of the note.")
                ),
                optionalParameters = listOf("title")
            ),
            FunctionDeclaration(
                name = "search_notes",
                description = "Search saved local notes by keyword.",
                parameters = mapOf(
                    "query" to Schema.string("Keyword to look up in local notes.")
                )
            ),
            FunctionDeclaration(
                name = "open_app",
                description = "Request to open an installed Android app (requires user confirmation).",
                parameters = mapOf(
                    "app_name" to Schema.string("Display name or alias of the installed app, e.g. WhatsApp or YouTube.")
                )
            ),
            FunctionDeclaration(
                name = "open_device_setting",
                description = "Request to open a supported Android system settings page (requires user confirmation).",
                parameters = mapOf(
                    "setting" to Schema.enumeration(
                        values = listOf("wifi", "bluetooth", "display", "sound", "battery", "notifications", "accessibility", "app"),
                        description = "Supported Android settings screen."
                    )
                )
            ),
            FunctionDeclaration(
                name = "device_assistant",
                description = "Perform supported Android device assistant actions like setting an alarm, timer, flashlight, calendar event, or opening Google Assistant.",
                parameters = mapOf(
                    "action_type" to Schema.enumeration(
                        values = listOf("set_alarm", "show_alarms", "set_timer", "flashlight_on", "flashlight_off", "calendar_event", "open_assistant"),
                        description = "Action to perform."
                    ),
                    "query" to Schema.string("Optional alarm label, timer duration, event title, or query."),
                    "time" to Schema.string("Optional time text such as 7:30 am or 10 minutes.")
                ),
                optionalParameters = listOf("query", "time")
            )
        )
        return listOf(Tool.functionDeclarations(declarations))
    }

    suspend fun handleFunctionCall(
        call: FunctionCallPart,
        confirmSensitiveActions: Boolean
    ): FunctionResponsePart {
        val rawArgs = call.args.mapValues { (_, element) -> element.asPlainString() }
        val validation = LiveSkillValidator.validate(call.name, rawArgs)

        if (validation is SkillValidationResult.Invalid) {
            Log.w(TAG, "Blocked invalid live tool call '${call.name}': ${validation.reason}")
            return FunctionResponsePart(
                name = call.name,
                response = buildJsonObject {
                    put("ok", false)
                    put("error", validation.reason)
                },
                id = call.id
            )
        }

        val valid = (validation as SkillValidationResult.Valid).call

        if (valid.requiresConfirmation && confirmSensitiveActions) {
            onSensitiveActionRequested(valid.toolId, valid.mappedArgs, valid.displayLabel)
            return FunctionResponsePart(
                name = call.name,
                response = buildJsonObject {
                    put("ok", true)
                    put("status", "awaiting_user_confirmation")
                    put("message", "Asked the user to confirm '${valid.displayLabel}' before executing.")
                },
                id = call.id
            )
        }

        val result = toolRegistry.execute(valid.toolId, valid.mappedArgs)
        val summary = result.factualData.ifBlank { result.summary }.take(1200)
        return FunctionResponsePart(
            name = call.name,
            response = buildJsonObject {
                put("ok", result.success)
                put("summary", result.summary.take(500))
                if (summary.isNotBlank()) put("data", summary)
                if (!result.errorMessage.isNullOrBlank()) put("error", result.errorMessage.take(200))
            },
            id = call.id
        )
    }

    private fun JsonElement.asPlainString(): String = when (this) {
        is JsonPrimitive -> this.contentOrNull.orEmpty()
        else -> this.toString()
    }
}
