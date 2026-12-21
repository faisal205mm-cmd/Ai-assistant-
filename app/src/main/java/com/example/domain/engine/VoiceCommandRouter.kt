package com.example.domain.engine

/**
 * Deterministic Bangla, Banglish, and English voice command parser.
 * Provides instant routing (even offline or as a fallback to Gemini AI) for:
 * - WhatsApp call / message
 * - Phone call / SMS from saved contacts or phone numbers
 * - YouTube topic/video search
 * - Google web search
 */
object VoiceCommandRouter {

    data class RoutedCommand(
        val toolId: String,
        val args: Map<String, String>,
        val displayLabel: String
    )

    fun parse(rawInput: String): RoutedCommand? {
        val text = rawInput.trim()
        if (text.isBlank()) return null
        val lower = text.lowercase()

        // 1. YouTube search / video lookup
        val ytPatterns = listOf(
            Regex("^(?:open\\s+)?youtube\\s+(?:e|te|on|search|find|play|দেখাও|সার্চ)?\\s*(.+)$", RegexOption.IGNORE_CASE),
            Regex("^(?:search|find|play|khuje dao|খুঁজে দাও|চালাও)\\s+(.+?)\\s+(?:on|in|from|e|te)?\\s*youtube$", RegexOption.IGNORE_CASE),
            Regex("^ইউটিউব(?:ে| এ)?\\s+(.+?)(?:\\s*(?:সার্চ করো|খুঁজে দাও|ভিডিও দাও|দেখাও|চালাও|play|search))?$", RegexOption.IGNORE_CASE)
        )
        for (p in ytPatterns) {
            p.find(text)?.let { m ->
                val cleaned = cleanVideoQuery(m.groupValues[1])
                if (cleaned.isNotBlank()) {
                    return RoutedCommand(
                        toolId = "app_action",
                        args = mapOf(
                            "actionType" to "youtube_search",
                            "message" to cleaned,
                            "query" to cleaned,
                            "appName" to "YouTube"
                        ),
                        displayLabel = "Search YouTube"
                    )
                }
            }
        }
        if (("youtube" in lower || "ইউটিউব" in lower) &&
            listOf("search", "video", "play", "খুঁজ", "ভিডিও", "সার্চ", "চালাও", "দেখাও").any { it in lower }
        ) {
            val cleaned = cleanVideoQuery(
                text.replace(Regex("youtube|ইউটিউবে|ইউটিউব", RegexOption.IGNORE_CASE), "")
            )
            if (cleaned.isNotBlank()) {
                return RoutedCommand(
                    toolId = "app_action",
                    args = mapOf(
                        "actionType" to "youtube_search",
                        "message" to cleaned,
                        "query" to cleaned,
                        "appName" to "YouTube"
                    ),
                    displayLabel = "Search YouTube"
                )
            }
        }

        // 2. Google search
        val googlePatterns = listOf(
            Regex("^(?:search\\s+)?google\\s+(?:e|te|for|search|সার্চ)?\\s*(.+)$", RegexOption.IGNORE_CASE),
            Regex("^(?:google|search)\\s+(.+?)\\s+(?:on|in|e)?\\s*google$", RegexOption.IGNORE_CASE),
            Regex("^গুগল(?:ে| এ)?\\s+(.+?)(?:\\s*(?:সার্চ করো|খুঁজে দাও|search))?$", RegexOption.IGNORE_CASE),
            Regex("^search\\s+(?:on\\s+google\\s+)?(?:for\\s+)?(.+)$", RegexOption.IGNORE_CASE)
        )
        for (p in googlePatterns) {
            p.find(text)?.let { m ->
                val q = cleanSearchQuery(m.groupValues[1])
                if (q.isNotBlank()) {
                    return RoutedCommand(
                        toolId = "app_action",
                        args = mapOf(
                            "actionType" to "google_search",
                            "message" to q,
                            "query" to q,
                            "appName" to "Google"
                        ),
                        displayLabel = "Google Search"
                    )
                }
            }
        }

        // 3. WhatsApp Call
        val hasWhatsApp = "whatsapp" in lower || "what's app" in lower || "হোয়াটসঅ্যাপ" in lower || "ওয়াটসঅ্যাপ" in lower
        val isCall = listOf("call", "কল", "ফোন", "phone dao").any { it in lower }
        val isMessage = listOf("sms", "message", "msg", "text", "মেসেজ", "এসএমএস", "লিখো", "পাঠাও", "send").any { it in lower }

        if (hasWhatsApp && isCall && !isMessage) {
            val contact = extractRecipient(
                text.replace(Regex("what'?s\\s*app|হোয়াটসঅ্যাপে|হোয়াটসঅ্যাপ|ওয়াটসঅ্যাপে|ওয়াটসঅ্যাপ", RegexOption.IGNORE_CASE), "")
            )
            if (contact.isNotBlank()) {
                return RoutedCommand(
                    toolId = "app_action",
                    args = mapOf(
                        "actionType" to "whatsapp_call",
                        "contact" to contact,
                        "appName" to "WhatsApp"
                    ),
                    displayLabel = "WhatsApp Call"
                )
            }
        }

        // 4. WhatsApp Message
        if (hasWhatsApp && isMessage) {
            val stripped = text.replace(Regex("what'?s\\s*app|হোয়াটসঅ্যাপে|হোয়াটসঅ্যাপ|ওয়াটসঅ্যাপে|ওয়াটসঅ্যাপ", RegexOption.IGNORE_CASE), "")
            val (contact, msg) = extractRecipientAndMessage(stripped)
            if (contact.isNotBlank()) {
                return RoutedCommand(
                    toolId = "app_action",
                    args = mapOf(
                        "actionType" to "whatsapp_message",
                        "contact" to contact,
                        "message" to msg,
                        "appName" to "WhatsApp"
                    ),
                    displayLabel = "WhatsApp Message"
                )
            }
        }

        // 5. Phone SMS
        if (!hasWhatsApp && isMessage && (lower.contains("sms") || lower.contains("এসএমএস") || lower.contains(" ke ") || lower.contains(" কে ") || lower.startsWith("text ") || lower.startsWith("message "))) {
            val (contact, msg) = extractRecipientAndMessage(text)
            if (contact.isNotBlank()) {
                return RoutedCommand(
                    toolId = "app_action",
                    args = mapOf(
                        "actionType" to "sms",
                        "contact" to contact,
                        "message" to msg,
                        "appName" to "Messages"
                    ),
                    displayLabel = "Send SMS"
                )
            }
        }

        // 6. Phone Call
        if (!hasWhatsApp && isCall) {
            val contact = extractRecipient(text)
            if (contact.isNotBlank()) {
                return RoutedCommand(
                    toolId = "app_action",
                    args = mapOf(
                        "actionType" to "phone_call",
                        "contact" to contact,
                        "appName" to "Phone"
                    ),
                    displayLabel = "Phone Call"
                )
            }
        }

        return null
    }

    private fun cleanVideoQuery(raw: String): String {
        return raw
            .replace(Regex("\\b(search|find|play|video|videos|koro|dao|ber koro|khuje|te|e|on|for)\\b", RegexOption.IGNORE_CASE), " ")
            .replace(Regex("সার্চ করো|সার্চ|খুঁজে দাও|বের করো|ভিডিও দাও|ভিডিও|দেখাও|চালাও|এ"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    private fun cleanSearchQuery(raw: String): String {
        return raw
            .replace(Regex("\\b(search|koro|dao|for|on|google)\\b", RegexOption.IGNORE_CASE), " ")
            .replace(Regex("সার্চ করো|সার্চ|খুঁজে দাও|এ"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    private fun extractRecipient(raw: String): String {
        return raw
            .replace(Regex("\\b(call|phone|ring|dial|to|on|in|e|te|ke|koro|dao|please|pls|make|a|video|audio|voice)\\b", RegexOption.IGNORE_CASE), " ")
            .replace(Regex("কল দাও|কল করো|ফোন করো|ফোন দাও|কল|ফোন|কে|এ|করো|দাও|কর"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    private fun extractRecipientAndMessage(raw: String): Pair<String, String> {
        // Explicit delimiter: ":", "saying", "that", "je", "যে", "message", "msg", "sms"
        val splitters = listOf(
            Regex("^(.+?)\\s*[:,-]\\s*(.+)$"),
            Regex("^(.+?)\\s+(?:saying|that|message|msg|text|je|যে|বলে|লিখে)\\s+(.+)$", RegexOption.IGNORE_CASE),
            Regex("^(.+?)\\s+(?:ke|কে)\\s+(?:sms|message|msg|text|মেসেজ|এসএমএস)?\\s*(?:dao|pathao|koro|send|পাঠাও|দাও|করো|লিখো)?\\s*(.*)$", RegexOption.IGNORE_CASE)
        )
        for (regex in splitters) {
            regex.find(raw.trim())?.let { m ->
                val c = extractRecipient(m.groupValues[1])
                    .replace(Regex("\\b(sms|message|msg|text|send|write|likho|pathao)\\b", RegexOption.IGNORE_CASE), "")
                    .replace(Regex("মেসেজ|এসএমএস|পাঠাও|লিখো|দাও"), "")
                    .trim()
                val body = m.groupValues.getOrNull(2).orEmpty().trim()
                if (c.isNotBlank()) return Pair(c, body)
            }
        }
        val fallbackContact = raw
            .replace(Regex("\\b(sms|message|msg|text|send|to|on|in|e|ke|dao|pathao|koro|please)\\b", RegexOption.IGNORE_CASE), " ")
            .replace(Regex("মেসেজ|এসএমএস|পাঠাও|দাও|করো|কে|এ"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
        return Pair(fallbackContact, "")
    }
}
