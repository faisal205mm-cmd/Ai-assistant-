package com.example.core

import com.example.domain.model.ConnectedAppEvent

/**
 * Pure Kotlin privacy filter & prompt formatter for connected-app notifications and shared content.
 * Prevents saving obvious OTP / verification / banking PIN alerts while keeping normal messages
 * and app updates readable for the user and NOVA AI.
 */
object ConnectedAppDataHelper {

    private val otpKeywords = listOf(
        "otp", "one-time password", "one time password", "verification code",
        "security code", "login code", "passcode", "cvv", "pin is",
        "ওটিপি", "ভেরিফিকেশন কোড", "পিন নম্বর", "সিকিউরিটি কোড"
    )

    private val fourToEightDigits = Regex("\\b\\d{4,8}\\b")

    fun looksLikeSensitiveOtp(title: String, content: String): Boolean {
        val combined = "$title $content".lowercase()
        val hasKeyword = otpKeywords.any { it in combined }
        return hasKeyword && fourToEightDigits.containsMatchIn(combined)
    }

    fun isNoiseNotification(title: String, content: String): Boolean {
        val t = title.trim()
        val c = content.trim()
        if (t.isBlank() && c.isBlank()) return true
        val lower = "$t $c".lowercase()
        // Ignore generic WhatsApp/Telegram summary placeholders like "2 new messages"
        if (c.isBlank() && Regex("^\\d+\\s+(new\\s+)?messages?$", RegexOption.IGNORE_CASE).matches(t)) return true
        if (lower in setOf("checking for new messages", "whatsapp web is currently active", "backing up messages")) return true
        return false
    }

    fun buildSummaryPrompt(appName: String, events: List<ConnectedAppEvent>): String {
        if (events.isEmpty()) {
            return "$appName থেকে এখনো কোনো নোটিফিকেশন বা শেয়ার করা ডেটা সংরক্ষণ করা হয়নি।"
        }
        val lines = events.take(12).mapIndexed { idx, e ->
            val src = when (e.source) {
                "shared" -> "Shared"
                "manual" -> "Saved"
                else -> "Notification"
            }
            val head = e.title.ifBlank { src }
            val body = e.content.replace(Regex("\\s+"), " ").take(180)
            "${idx + 1}. [$src] $head: $body"
        }.joinToString("\n")

        return "নিচের $appName অ্যাপের সাম্প্রতিক ডেটা সংক্ষেপে বুঝিয়ে বলো (প্রয়োজন হলে গুরুত্বপূর্ণ মেসেজ বা কাজ আলাদা করে উল্লেখ করো):\n\n$lines"
    }
}
