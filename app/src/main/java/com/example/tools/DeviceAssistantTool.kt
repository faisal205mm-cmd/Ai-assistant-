package com.example.tools

import android.content.Context
import android.content.Intent
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.provider.AlarmClock
import android.provider.CalendarContract
import android.util.Log
import com.example.domain.engine.BilingualDateParser
import com.example.domain.engine.LanguageDetector
import com.example.domain.model.ReminderParseResult
import com.example.domain.model.ToolExecutionResult
import java.util.Calendar

private const val TAG = "DeviceAssistantTool"

/**
 * Pure duration parser (Bangla, Banglish & English) for system Clock timers.
 */
object TimerDurationParser {
    fun parseSeconds(rawInput: String): Int? {
        val normalized = LanguageDetector.normalizeBanglaDigits(rawInput).lowercase()
        var totalSeconds = 0

        Regex("(\\d+)\\s*(?:hr|hrs|hour|hours|ঘণ্টা|ঘন্টা|ghonta)").findAll(normalized).forEach {
            totalSeconds += (it.groupValues[1].toIntOrNull() ?: 0) * 3600
        }
        Regex("(\\d+)\\s*(?:min|mins|minute|minutes|মিনিট|minit)").findAll(normalized).forEach {
            totalSeconds += (it.groupValues[1].toIntOrNull() ?: 0) * 60
        }
        Regex("(\\d+)\\s*(?:sec|secs|second|seconds|সেকেন্ড)").findAll(normalized).forEach {
            totalSeconds += (it.groupValues[1].toIntOrNull() ?: 0)
        }
        return totalSeconds.takeIf { it in 1..86_400 }
    }

    fun formatDuration(totalSeconds: Int): String {
        val h = totalSeconds / 3600
        val m = (totalSeconds % 3600) / 60
        val s = totalSeconds % 60
        return listOfNotNull(
            if (h > 0) "$h hr" else null,
            if (m > 0) "$m min" else null,
            if (s > 0) "$s sec" else null
        ).joinToString(" ").ifBlank { "$totalSeconds sec" }
    }
}

/**
 * Executes everyday Android "Hey Google"-style device assistant actions using official
 * Android system Intents and zero-permission hardware APIs:
 * - Set real system Clock Alarm (AlarmClock.ACTION_SET_ALARM)
 * - Show Clock Alarms (AlarmClock.ACTION_SHOW_ALARMS)
 * - Set real system Clock Timer (AlarmClock.ACTION_SET_TIMER)
 * - Toggle hardware Flashlight / Torch (CameraManager.setTorchMode — zero CAMERA permission)
 * - Add Calendar event (Intent.ACTION_INSERT on CalendarContract.Events)
 * - Open device Voice Assistant ("Hey Google" / ACTION_VOICE_COMMAND)
 */
class DeviceAssistantTool(private val context: Context) : NovaTool {
    override val id = "device_assistant"
    override val name = "Device Assistant"
    override val inputSchemaDescription =
        "{ actionType: set_alarm|show_alarms|set_timer|flashlight_on|flashlight_off|calendar_event|open_assistant, time: Bangla/English time or duration, title: optional label, query: raw command }"

    @Volatile
    private var torchEnabled = false

    override suspend fun execute(args: Map<String, String>): ToolExecutionResult {
        val actionType = args["actionType"].orEmpty().trim().lowercase()
        val timeText = args["time"].orEmpty().ifBlank { args["query"].orEmpty() }.trim()
        val label = args["title"].orEmpty().ifBlank { args["message"].orEmpty() }.trim()

        return when (actionType) {
            "set_alarm" -> setAlarm(label, timeText)
            "show_alarms" -> showAlarms()
            "set_timer" -> setTimer(label, timeText)
            "flashlight_on" -> setFlashlight(true)
            "flashlight_off" -> setFlashlight(false)
            "flashlight_toggle" -> setFlashlight(!torchEnabled)
            "calendar_event" -> addCalendarEvent(label, timeText)
            "open_assistant" -> openVoiceAssistant()
            else -> inferFromText(args["query"].orEmpty())
        }
    }

    private fun inferFromText(raw: String): ToolExecutionResult {
        val lower = raw.lowercase()
        return when {
            "alarm" in lower || "অ্যালার্ম" in lower || "এলার্ম" in lower -> setAlarm("", raw)
            "timer" in lower || "টাইমার" in lower -> setTimer("", raw)
            "flash" in lower || "torch" in lower || "টর্চ" in lower || "ফ্ল্যাশ" in lower ->
                setFlashlight(!listOf("off", "bandho", "bondho", "বন্ধ", "নিভাও").any { it in lower })
            "calendar" in lower || "event" in lower || "ক্যালেন্ডার" in lower -> addCalendarEvent(raw, raw)
            else -> openVoiceAssistant()
        }
    }

    private fun setAlarm(label: String, timeText: String): ToolExecutionResult {
        val parsed = BilingualDateParser.parse(label.ifBlank { "Alarm" }, timeText)
        if (parsed is ReminderParseResult.Ambiguous) {
            return ToolExecutionResult(
                toolId = id,
                success = false,
                summary = "${parsed.reason}\nSuggestions: ${parsed.suggestions.joinToString(", ")}",
                needsClarification = true,
                factualData = parsed.reason
            )
        }

        val ok = parsed as ReminderParseResult.Parsed
        val cal = Calendar.getInstance().apply { timeInMillis = ok.triggerAtMillis }
        val hour = cal.get(Calendar.HOUR_OF_DAY)
        val minute = cal.get(Calendar.MINUTE)
        val cleanMsg = label.ifBlank { "NOVA Alarm" }

        return try {
            val intent = Intent(AlarmClock.ACTION_SET_ALARM).apply {
                putExtra(AlarmClock.EXTRA_HOUR, hour)
                putExtra(AlarmClock.EXTRA_MINUTES, minute)
                putExtra(AlarmClock.EXTRA_MESSAGE, cleanMsg)
                putExtra(AlarmClock.EXTRA_SKIP_UI, true)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (intent.resolveActivity(context.packageManager) != null) {
                context.startActivity(intent)
                ToolExecutionResult(
                    toolId = id,
                    success = true,
                    summary = "Alarm set for ${ok.humanTime} (\"$cleanMsg\") in your device Clock.",
                    factualData = "System Clock alarm set via AlarmClock.ACTION_SET_ALARM: hour=$hour, minute=$minute, label=\"$cleanMsg\" (${ok.humanTime})."
                )
            } else {
                // Emulator/custom ROM without AlarmClock handler -> fallback to device assistant
                openVoiceAssistant(
                    fallbackNote = "No Clock app handled ACTION_SET_ALARM directly, so I opened your device assistant to set the alarm for ${ok.humanTime}."
                )
            }
        } catch (e: Exception) {
            Log.w(TAG, "ACTION_SET_ALARM failed", e)
            ToolExecutionResult(
                toolId = id,
                success = false,
                summary = "Could not set alarm: ${e.localizedMessage}",
                errorMessage = e.localizedMessage
            )
        }
    }

    private fun showAlarms(): ToolExecutionResult {
        return try {
            val intent = Intent(AlarmClock.ACTION_SHOW_ALARMS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (intent.resolveActivity(context.packageManager) != null) {
                context.startActivity(intent)
                ToolExecutionResult(
                    toolId = id,
                    success = true,
                    summary = "Opened your device Clock alarms.",
                    factualData = "Opened AlarmClock.ACTION_SHOW_ALARMS."
                )
            } else {
                ToolExecutionResult(
                    toolId = id,
                    success = false,
                    summary = "No Clock app found on this device.",
                    errorMessage = "AlarmClock handler unavailable."
                )
            }
        } catch (e: Exception) {
            ToolExecutionResult(toolId = id, success = false, summary = "Could not open alarms.", errorMessage = e.localizedMessage)
        }
    }

    private fun setTimer(label: String, timeText: String): ToolExecutionResult {
        val seconds = TimerDurationParser.parseSeconds(timeText)
            ?: return ToolExecutionResult(
                toolId = id,
                success = false,
                summary = "How long should I set the timer for? (e.g. 5 minutes, ১০ মিনিট, 30 seconds)",
                needsClarification = true
            )
        val human = TimerDurationParser.formatDuration(seconds)
        val cleanMsg = label.ifBlank { "NOVA Timer" }
        return try {
            val intent = Intent(AlarmClock.ACTION_SET_TIMER).apply {
                putExtra(AlarmClock.EXTRA_LENGTH, seconds)
                putExtra(AlarmClock.EXTRA_MESSAGE, cleanMsg)
                putExtra(AlarmClock.EXTRA_SKIP_UI, true)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (intent.resolveActivity(context.packageManager) != null) {
                context.startActivity(intent)
                ToolExecutionResult(
                    toolId = id,
                    success = true,
                    summary = "Timer started for $human in your device Clock.",
                    factualData = "System Clock timer started via AlarmClock.ACTION_SET_TIMER: $seconds seconds ($human), label=\"$cleanMsg\"."
                )
            } else {
                openVoiceAssistant(
                    fallbackNote = "No Clock app handled ACTION_SET_TIMER directly, so I opened your device assistant for a $human timer."
                )
            }
        } catch (e: Exception) {
            Log.w(TAG, "ACTION_SET_TIMER failed", e)
            ToolExecutionResult(toolId = id, success = false, summary = "Could not set timer.", errorMessage = e.localizedMessage)
        }
    }

    private fun setFlashlight(enable: Boolean): ToolExecutionResult {
        return try {
            val cm = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
            val cameraId = cm.cameraIdList.firstOrNull { id ->
                val chars = cm.getCameraCharacteristics(id)
                chars.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            } ?: return ToolExecutionResult(
                toolId = id,
                success = false,
                summary = "This device does not have a flashlight.",
                errorMessage = "No camera flash unit found."
            )
            cm.setTorchMode(cameraId, enable)
            torchEnabled = enable
            val state = if (enable) "ON" else "OFF"
            ToolExecutionResult(
                toolId = id,
                success = true,
                summary = "Flashlight turned $state.",
                factualData = "Device torch/flashlight switched $state via CameraManager.setTorchMode."
            )
        } catch (e: Exception) {
            Log.w(TAG, "Flashlight toggle failed", e)
            ToolExecutionResult(
                toolId = id,
                success = false,
                summary = "Could not toggle flashlight: ${e.localizedMessage}",
                errorMessage = e.localizedMessage
            )
        }
    }

    private fun addCalendarEvent(label: String, timeText: String): ToolExecutionResult {
        val parsed = BilingualDateParser.parse(label.ifBlank { "Event" }, timeText)
        val beginMillis = if (parsed is ReminderParseResult.Parsed) parsed.triggerAtMillis else System.currentTimeMillis() + 3_600_000L
        val endMillis = beginMillis + 3_600_000L
        val title = if (parsed is ReminderParseResult.Parsed) parsed.title else label.ifBlank { "New Event" }
        return try {
            val intent = Intent(Intent.ACTION_INSERT).apply {
                data = CalendarContract.Events.CONTENT_URI
                putExtra(CalendarContract.Events.TITLE, title)
                putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, beginMillis)
                putExtra(CalendarContract.EXTRA_EVENT_END_TIME, endMillis)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (intent.resolveActivity(context.packageManager) != null) {
                context.startActivity(intent)
                val whenStr = if (parsed is ReminderParseResult.Parsed) " for ${parsed.humanTime}" else ""
                ToolExecutionResult(
                    toolId = id,
                    success = true,
                    summary = "Opened Calendar to save \"$title\"$whenStr.",
                    factualData = "Opened Calendar event composer with title=\"$title\"$whenStr."
                )
            } else {
                ToolExecutionResult(
                    toolId = id,
                    success = false,
                    summary = "No Calendar app found on this device.",
                    errorMessage = "Calendar handler unavailable."
                )
            }
        } catch (e: Exception) {
            ToolExecutionResult(toolId = id, success = false, summary = "Could not open Calendar.", errorMessage = e.localizedMessage)
        }
    }

    private fun openVoiceAssistant(fallbackNote: String? = null): ToolExecutionResult {
        val candidates = listOf(
            Intent(Intent.ACTION_VOICE_COMMAND),
            Intent(Intent.ACTION_ASSIST)
        )
        for (intent in candidates) {
            try {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                if (intent.resolveActivity(context.packageManager) != null) {
                    context.startActivity(intent)
                    val msg = fallbackNote ?: "Opened your device's Google / Voice Assistant."
                    return ToolExecutionResult(
                        toolId = id,
                        success = true,
                        summary = msg,
                        factualData = msg
                    )
                }
            } catch (_: Exception) {
            }
        }
        return ToolExecutionResult(
            toolId = id,
            success = false,
            summary = "No device voice assistant (Hey Google) is available on this device.",
            errorMessage = "Voice assistant intent unavailable."
        )
    }
}
