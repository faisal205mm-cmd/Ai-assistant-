package com.example.core

/**
 * Blocks obviously sensitive secrets (passwords, OTPs, card numbers, API keys, PINs)
 * from being saved into long-term conversational memory.
 */
object SensitiveDataGuard {
    private val SENSITIVE_KEYWORDS = listOf(
        "password", "passcode", "pin code", "secret key", "api key", "private key",
        "credit card", "debit card", "cvv", "ssn", "social security", "bank account",
        "routing number", "otp", "one-time password", "auth token", "bearer ",
        "পাসওয়ার্ড", "পিন নম্বর", "ওটিপি", "কার্ড নম্বর", "গোপন নম্বর", "ব্যাংক একাউন্ট"
    )

    private val LONG_DIGIT_SEQ = Regex("\\b(?:\\d[ -]?){13,19}\\b")
    private val API_KEY_PATTERN = Regex("\\b(?:AIza[0-9A-Za-z_-]{20,}|sk-[0-9A-Za-z]{20,}|ghp_[0-9A-Za-z]{20,})\\b")

    fun checkMemorySafety(text: String): String? {
        val lower = text.lowercase()
        if (SENSITIVE_KEYWORDS.any { it in lower }) {
            return "Blocked for your privacy: NOVA AI never stores passwords, PINs, OTPs, card details, or secret keys in memory."
        }
        if (LONG_DIGIT_SEQ.containsMatchIn(text)) {
            return "Blocked for your privacy: this text looks like a payment card or account number."
        }
        if (API_KEY_PATTERN.containsMatchIn(text)) {
            return "Blocked for your privacy: this text looks like an API key or authentication token."
        }
        return null
    }
}
