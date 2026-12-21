package com.example.domain.engine

import com.example.domain.model.ReminderParseResult
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * Parses natural-language English and Bangla reminder expressions.
 * Explicitly flags ambiguous dates/times so NOVA AI can ask for clarification.
 */
object BilingualDateParser {
    private val displayFormat = SimpleDateFormat("EEE, MMM d · h:mm a", Locale.getDefault())

    fun formatMillis(millis: Long): String = displayFormat.format(Date(millis))

    fun parse(
        rawTitle: String,
        rawWhen: String,
        nowMillis: Long = System.currentTimeMillis()
    ): ReminderParseResult {
        val title = rawTitle.trim().ifBlank { "Reminder" }
        val normalized = LanguageDetector.normalizeBanglaDigits(rawWhen).trim().lowercase()

        if (normalized.isBlank() || normalized in listOf("later", "soon", "sometime", "পরে", "একটু পর", "কিছুক্ষণ পর")) {
            return ReminderParseResult.Ambiguous(
                reason = "When would you like me to remind you? (কখন মনে করিয়ে দেব?)",
                suggestions = listOf("In 15 minutes", "In 1 hour", "Today at 6 PM", "Tomorrow at 9 AM")
            )
        }

        // Relative minutes/hours (English & Bangla)
        Regex("(?:in\\s+)?(\\d+)\\s*(?:min|mins|minute|minutes|মিনিট)(?:\\s*(?:পর|পরে))?").find(normalized)?.let { m ->
            val mins = m.groupValues[1].toLongOrNull() ?: return ambiguousTime()
            if (mins in 1..10_080) {
                val target = nowMillis + mins * 60_000L
                return ReminderParseResult.Parsed(title, target, formatMillis(target))
            }
        }
        Regex("(?:in\\s+)?(\\d+)\\s*(?:hr|hrs|hour|hours|ঘণ্টা|ঘন্টা)(?:\\s*(?:পর|পরে))?").find(normalized)?.let { m ->
            val hours = m.groupValues[1].toLongOrNull() ?: return ambiguousTime()
            if (hours in 1..720) {
                val target = nowMillis + hours * 3_600_000L
                return ReminderParseResult.Parsed(title, target, formatMillis(target))
            }
        }
        Regex("(?:in\\s+)?(\\d+)\\s*(?:day|days|দিন)(?:\\s*(?:পর|পরে))?").find(normalized)?.let { m ->
            val days = m.groupValues[1].toLongOrNull() ?: return ambiguousTime()
            if (days in 1..365) {
                val target = nowMillis + days * 86_400_000L
                return ReminderParseResult.Parsed(title, target, formatMillis(target))
            }
        }

        val cal = Calendar.getInstance().apply { timeInMillis = nowMillis }
        val isTomorrow = "tomorrow" in normalized || "আগামীকাল" in normalized || "কাল" in normalized
        val isToday = "today" in normalized || "আজ" in normalized || "আজকে" in normalized
        val isMorning = "morning" in normalized || "সকাল" in normalized
        val isAfternoon = "afternoon" in normalized || "দুপুর" in normalized || "বিকাল" in normalized || "বিকেল" in normalized
        val isEvening = "evening" in normalized || "সন্ধ্যা" in normalized
        val isNight = "night" in normalized || "tonight" in normalized || "রাত" in normalized

        if (isTomorrow) {
            cal.add(Calendar.DAY_OF_YEAR, 1)
        }

        // Explicit clock time e.g. "9:30 am", "18:00", "৯টা", "8 pm", "7:15টায়"
        val timeMatch = Regex("(\\d{1,2})(?::(\\d{2}))?\\s*(am|pm|টা|টায়|টার)?").find(normalized)
        if (timeMatch != null) {
            var hour = timeMatch.groupValues[1].toIntOrNull() ?: -1
            val minute = timeMatch.groupValues[2].toIntOrNull() ?: 0
            val suffix = timeMatch.groupValues[3]

            if (hour in 0..23 && minute in 0..59) {
                when {
                    suffix == "pm" && hour < 12 -> hour += 12
                    suffix == "am" && hour == 12 -> hour = 0
                    (isEvening || isNight || isAfternoon) && hour in 1..11 -> hour += 12
                    !isMorning && suffix.isBlank() && !isEvening && !isNight && !isAfternoon && hour in 1..11 -> {
                        // Ambiguous AM vs PM when no indicator is provided
                        return ReminderParseResult.Ambiguous(
                            reason = "Did you mean $hour:${minute.toString().padStart(2, '0')} AM or PM?",
                            suggestions = listOf(
                                "$hour:${minute.toString().padStart(2, '0')} AM",
                                "$hour:${minute.toString().padStart(2, '0')} PM"
                            )
                        )
                    }
                }
                cal.set(Calendar.HOUR_OF_DAY, hour)
                cal.set(Calendar.MINUTE, minute)
                cal.set(Calendar.SECOND, 0)
                cal.set(Calendar.MILLISECOND, 0)

                if (!isTomorrow && !isToday && cal.timeInMillis <= nowMillis) {
                    cal.add(Calendar.DAY_OF_YEAR, 1)
                }
                if (isToday && cal.timeInMillis <= nowMillis) {
                    return ReminderParseResult.Ambiguous(
                        reason = "That time has already passed today. Would you like to set it for tomorrow?",
                        suggestions = listOf("Tomorrow at ${hour}:${minute.toString().padStart(2, '0')}", "In 1 hour")
                    )
                }
                return ReminderParseResult.Parsed(title, cal.timeInMillis, formatMillis(cal.timeInMillis))
            }
        }

        // Day part without exact hour -> default gracefully or clarify
        if (isTomorrow || isMorning || isAfternoon || isEvening || isNight) {
            val defaultHour = when {
                isMorning -> 9
                isAfternoon -> 14
                isEvening -> 18
                isNight -> 21
                else -> return ReminderParseResult.Ambiguous(
                    reason = "What time tomorrow should I remind you? (আগামীকাল কয়টায়?)",
                    suggestions = listOf("Tomorrow 9 AM", "Tomorrow 2 PM", "Tomorrow 7 PM")
                )
            }
            cal.set(Calendar.HOUR_OF_DAY, defaultHour)
            cal.set(Calendar.MINUTE, 0)
            cal.set(Calendar.SECOND, 0)
            cal.set(Calendar.MILLISECOND, 0)
            if (cal.timeInMillis <= nowMillis) cal.add(Calendar.DAY_OF_YEAR, 1)
            return ReminderParseResult.Parsed(title, cal.timeInMillis, formatMillis(cal.timeInMillis))
        }

        return ambiguousTime()
    }

    private fun ambiguousTime() = ReminderParseResult.Ambiguous(
        reason = "I couldn't determine an exact date and time. Please clarify.",
        suggestions = listOf("In 15 minutes", "In 1 hour", "Today 8 PM", "Tomorrow 9 AM")
    )
}
