package com.example.domain.engine

/**
 * Deterministic Bangla, Banglish, and English voice command parser.
 * Provides instant (<5ms) routing both online and offline for:
 * - WhatsApp call / message (handles common Bangla STT spellings)
 * - Phone call / SMS from saved contacts or phone numbers
 * - YouTube topic/video search
 * - Google web search
 * - Opening installed apps (WhatsApp, Facebook, ChatGPT, Gemini, NotebookLM, etc.)
 * - Device settings (Wi-Fi, Bluetooth, Display, Sound, Battery, Notifications)
 */
object VoiceCommandRouter {

    data class RoutedCommand(
        val toolId: String,
        val args: Map<String, String>,
        val displayLabel: String
    )

    private val whatsAppRegex = Regex(
        "what'?s\\s*app|wtsp|হোয়াটসঅ্যাপে|হোয়াটসঅ্যাপ|হোয়াটসঅ্যাপে|হোয়াটসঅ্যাপ|হোয়াটস্যাপে|হোয়াটস্যাপ|ওয়াটসঅ্যাপে|ওয়াটসঅ্যাপ|ওয়াটস্যাপ",
        RegexOption.IGNORE_CASE
    )
    private val youtubeRegex = Regex("you\\s*tube|ইউটিউবে|ইউটিউব|ইউ টিউবে|ইউ টিউব", RegexOption.IGNORE_CASE)
    private val googleRegex = Regex("google|গুগলে|গুগল|গুগুল", RegexOption.IGNORE_CASE)
    private val notebookLmRegex = Regex("notebook\\s*lm|not\\s*book\\s*lm|নোটবুক\\s*এলএম|নোটবুকএলএম|নোটবুক", RegexOption.IGNORE_CASE)
    private val chatGptRegex = Regex("chat\\s*gpt|চ্যাট\\s*জিপিটি|চ্যাটজিপিটি|openai|ওপেনএআই", RegexOption.IGNORE_CASE)
    private val imageKeywords = listOf("image", "photo", "picture", "pic", "draw", "illustration", "wallpaper", "ছবি", "ইমেজ", "পিক", "ফটো", "আঁকো")
    private val imageActionKeywords = listOf("generate", "create", "make", "draw", "banao", "banaye", "baniye", "kore dao", "tairi", "toiri", "daao", "dao", "বানাও", "তৈরি", "করে দাও", "জেনারেট", "দাও", "আঁকো")
    private val alarmRegex = Regex("\\balarm\\b|\\balarms\\b|অ্যালার্ম|এলার্ম|অ্যালরম|এলরম", RegexOption.IGNORE_CASE)
    private val timerRegex = Regex("\\btimer\\b|\\bcountdown\\b|টাইমার|কাউন্টডাউন", RegexOption.IGNORE_CASE)
    private val flashlightRegex = Regex("\\bflashlight\\b|\\btorch\\b|ফ্ল্যাশলাইট|ফ্ল্যাশ\\s*লাইট|টর্চলাইট|টর্চ|ফ্ল্যাশ", RegexOption.IGNORE_CASE)
    private val calendarRegex = Regex("\\bcalendar\\b|ক্যালেন্ডার|ক্যালেন্ডারে", RegexOption.IGNORE_CASE)
    private val googleAssistantRegex = Regex("hey\\s*google|google\\s*assistant|ok\\s*google|হে\\s*গুগল|গুগল\\s*অ্যাসিস্ট্যান্ট|ওকে\\s*গুগল", RegexOption.IGNORE_CASE)
    private val bestVideoKeywords = listOf("best", "top", "good", "recommend", "konta", "sera", "bhalo", "valo", "সেরা", "সবচেয়ে ভালো", "ভালো ভিডিও", "কোনটা ভালো", "কোনটি সেরা", "কোনটা")
    private val audioOverviewKeywords = listOf("audio overview", "audio", "overview", "podcast", "summary", "summarize", "অডিও ওভারভিউ", "অডিও", "ওভারভিউ", "পডকাস্ট", "সারাংশ", "বানাও", "করে দাও")

    private val banglaAppAliases = mapOf(
        "হোয়াটসঅ্যাপ" to "WhatsApp",
        "হোয়াটসঅ্যাপ" to "WhatsApp",
        "হোয়াটস্যাপ" to "WhatsApp",
        "ওয়াটসঅ্যাপ" to "WhatsApp",
        "ওয়াটস্যাপ" to "WhatsApp",
        "ফেসবুক" to "Facebook",
        "ফেইসবুক" to "Facebook",
        "ইউটিউব" to "YouTube",
        "গুগল" to "Google",
        "মেসেঞ্জার" to "Messenger",
        "ইন্সটাগ্রাম" to "Instagram",
        "ইনস্টাগ্রাম" to "Instagram",
        "টেলিগ্রাম" to "Telegram",
        "চ্যাটজিপিটি" to "ChatGPT",
        "জেমিনি" to "Gemini",
        "নোটবুকএলএম" to "NotebookLM",
        "নোটবুক এলএম" to "NotebookLM",
        "ক্রোম" to "Chrome",
        "ক্যামেরা" to "Camera",
        "গ্যালারি" to "Gallery",
        "ম্যাপ" to "Maps",
        "ম্যাপস" to "Maps",
        "ইমো" to "imo",
        "টিকটক" to "TikTok",
        "ক্যালকুলেটর" to "Calculator",
        "ফোন" to "Phone",
        "ঘড়ি" to "Clock",
        "পেইমেন্ট" to "bKash",
        "বিকাশ" to "bKash",
        "নগদ" to "Nagad"
    )

    fun parse(rawInput: String): RoutedCommand? {
        val text = rawInput.trim().replace(Regex("\\s+"), " ")
        if (text.isBlank()) return null
        val lower = text.lowercase()

        // 0. ChatGPT Image Generation (direct OpenAI API if configured, else auto-connect to ChatGPT app)
        if (chatGptRegex.containsMatchIn(text) && imageKeywords.any { it in lower } && imageActionKeywords.any { it in lower }) {
            val cleanedPrompt = text
                .replace(chatGptRegex, " ")
                .replace(Regex("\\b(generate|create|make|draw|using|with|via|by|from|diye|te|e|an|a|the|of|for|image|photo|picture|pic|kore dao|kore|dao|daao|banao|baniye|banaye|tairi|toiri|ekti|ekta|akta|jekono|please|pls|me)\\b", RegexOption.IGNORE_CASE), " ")
                .replace(Regex("দিয়ে|দিয়ে|থেকে|এর|একটি|একটা|যেকোনো|যেকোন|ছবি|ইমেজ|ফটো|পিক|জেনারেট|তৈরি|বানাও|করে দাও|করে|দাও|আঁকো|প্লিজ"), " ")
                .replace(Regex("[?!।:]+"), " ")
                .replace(Regex("\\s+"), " ")
                .trim()
            if (cleanedPrompt.isNotBlank()) {
                return RoutedCommand(
                    toolId = "app_action",
                    args = mapOf(
                        "actionType" to "chatgpt_image",
                        "message" to cleanedPrompt,
                        "query" to cleanedPrompt,
                        "appName" to "ChatGPT"
                    ),
                    displayLabel = "ChatGPT Image"
                )
            }
        }

        // 0.5 NotebookLM Audio Overview (video URL or topic -> NotebookLM + instant spoken overview)
        if (notebookLmRegex.containsMatchIn(text) && audioOverviewKeywords.any { it in lower }) {
            val cleanedTopic = text
                .replace(notebookLmRegex, " ")
                .replace(Regex("\\b(audio overview|overview|audio|podcast|summary|summarize|banao|kore dao|diye|te|e|for|of|the|a|make|create|generate|video|er|from|in|with|using)\\b", RegexOption.IGNORE_CASE), " ")
                .replace(Regex("অডিও ওভারভিউ|অডিও|ওভারভিউ|পডকাস্ট|সারাংশ|বানাও|করে দাও|দিয়ে|দিয়ে|ভিডিওর|ভিডিও এর|ভিডিও|এর|একটা|একটি|করে|দাও"), " ")
                .replace(Regex("\\s+"), " ")
                .trim()
            if (cleanedTopic.isNotBlank()) {
                return RoutedCommand(
                    toolId = "app_action",
                    args = mapOf(
                        "actionType" to "notebooklm_overview",
                        "message" to cleanedTopic,
                        "query" to cleanedTopic,
                        "appName" to "NotebookLM"
                    ),
                    displayLabel = "NotebookLM Audio"
                )
            }
        }

        // 1. YouTube search / best video recommendation
        val wantsBestVideo = bestVideoKeywords.any { it in lower }
        val ytPatterns = listOf(
            Regex("^(?:open\\s+)?you\\s*tube\\s+(?:e|te|on|search|find|play|দেখাও|সার্চ)?\\s*(.+)$", RegexOption.IGNORE_CASE),
            Regex("^(?:search|find|play|khuje dao|খুঁজে দাও|চালাও)\\s+(.+?)\\s+(?:on|in|from|e|te)?\\s*you\\s*tube$", RegexOption.IGNORE_CASE),
            Regex("^(?:ইউটিউবে|ইউটিউব এ|ইউ টিউবে|ইউটিউব)\\s+(.+?)(?:\\s*(?:সার্চ করো|সার্চ কর|খুঁজে দাও|ভিডিও দাও|দেখাও|চালাও|play|search))?$", RegexOption.IGNORE_CASE)
        )
        for (p in ytPatterns) {
            p.find(text)?.let { m ->
                val cleaned = cleanVideoQuery(m.groupValues[1])
                if (cleaned.isNotBlank() && !isJustOpenWord(cleaned)) {
                    val action = if (wantsBestVideo) "youtube_best_video" else "youtube_search"
                    return RoutedCommand(
                        toolId = "app_action",
                        args = mapOf(
                            "actionType" to action,
                            "message" to cleaned,
                            "query" to cleaned,
                            "appName" to "YouTube"
                        ),
                        displayLabel = if (wantsBestVideo) "Best YouTube Video" else "Search YouTube"
                    )
                }
            }
        }
        if (youtubeRegex.containsMatchIn(text) &&
            (wantsBestVideo || listOf("search", "video", "play", "খুঁজ", "খোঁজ", "ভিডিও", "সার্চ", "চালাও", "দেখাও", "গান").any { it in lower })
        ) {
            val cleaned = cleanVideoQuery(text.replace(youtubeRegex, " "))
            if (cleaned.isNotBlank()) {
                val action = if (wantsBestVideo) "youtube_best_video" else "youtube_search"
                return RoutedCommand(
                    toolId = "app_action",
                    args = mapOf(
                        "actionType" to action,
                        "message" to cleaned,
                        "query" to cleaned,
                        "appName" to "YouTube"
                    ),
                    displayLabel = if (wantsBestVideo) "Best YouTube Video" else "Search YouTube"
                )
            }
        }

        // 2. Google search
        val googlePatterns = listOf(
            Regex("^(?:search\\s+)?google\\s+(?:e|te|for|search|সার্চ)?\\s*(.+)$", RegexOption.IGNORE_CASE),
            Regex("^(?:google|search)\\s+(.+?)\\s+(?:on|in|e)?\\s*google$", RegexOption.IGNORE_CASE),
            Regex("^(?:গুগলে|গুগল এ|গুগুলে|গুগল)\\s+(.+?)(?:\\s*(?:সার্চ করো|সার্চ কর|খুঁজে দাও|খোঁজো|search))?$", RegexOption.IGNORE_CASE),
            Regex("^search\\s+(?:on\\s+google\\s+)?(?:for\\s+)?(.+)$", RegexOption.IGNORE_CASE)
        )
        for (p in googlePatterns) {
            p.find(text)?.let { m ->
                val q = cleanSearchQuery(m.groupValues[1])
                if (q.isNotBlank() && !isJustOpenWord(q) && !q.contains("সম্পর্কে")) {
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
        val hasWhatsApp = whatsAppRegex.containsMatchIn(text)
        val isCall = listOf("call", "ring", "dial", "কল", "ফোন", "ডায়াল", "ডায়াল", "phone dao", "phone koro").any { it in lower }
        val isMessage = listOf("sms", "message", "msg", "text", "মেসেজ", "ম্যাসেজ", "এসএমএস", "এস এম এস", "টেক্সট", "বার্তা", "লিখো", "পাঠাও", "send").any { it in lower }

        if (hasWhatsApp && isCall && !isMessage) {
            val contact = extractRecipient(text.replace(whatsAppRegex, " "))
            val isVideo = listOf("video", "ভিডিও").any { it in lower }
            if (contact.isNotBlank()) {
                return RoutedCommand(
                    toolId = "app_action",
                    args = mapOf(
                        "actionType" to "whatsapp_call",
                        "contact" to contact,
                        "callMode" to if (isVideo) "video" else "voice",
                        "appName" to "WhatsApp"
                    ),
                    displayLabel = if (isVideo) "WhatsApp Video Call" else "WhatsApp Call"
                )
            }
        }

        // 4. WhatsApp Message
        if (hasWhatsApp && isMessage) {
            val stripped = text.replace(whatsAppRegex, " ")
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
        if (!hasWhatsApp && isMessage && (
                lower.contains("sms") || lower.contains("এসএমএস") || lower.contains("এস এম এস") ||
                    lower.contains("মেসেজ") || lower.contains("ম্যাসেজ") ||
                    lower.contains(" ke ") || lower.contains(" কে ") ||
                    lower.contains("কে ") || lower.startsWith("text ") || lower.startsWith("message ")
                )
        ) {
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

        // 6. Phone Call (avoids false positives on "ফোন কী?" or "ফোনের দাম")
        val isQuestionAboutPhone = listOf("দাম", "price", "কী", "কিভাবে", "কোন", "best", "spec").any { it in lower }
        if (!hasWhatsApp && isCall && !isQuestionAboutPhone) {
            val contact = extractRecipient(text)
            if (contact.isNotBlank() && contact.length <= 40) {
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

        // 6.5 Direct share/prompt handoff to any connected app ("Send this to ChatGPT: ...")
        Regex("^send\\s+this\\s+to\\s+([^:]+):\\s*(.+)$", RegexOption.IGNORE_CASE).find(text)?.let { m ->
            val targetApp = m.groupValues[1].trim()
            val payload = m.groupValues[2].trim()
            if (targetApp.isNotBlank() && payload.isNotBlank()) {
                return RoutedCommand(
                    toolId = "app_action",
                    args = mapOf(
                        "actionType" to "share_text",
                        "appName" to targetApp,
                        "message" to payload,
                        "query" to payload
                    ),
                    displayLabel = "Send to $targetApp"
                )
            }
        }

        // 6.7 Device Assistant ("Hey Google"-style system actions: alarm, timer, flashlight, calendar, voice assistant)
        if (alarmRegex.containsMatchIn(text)) {
            val wantsList = listOf("show", "list", "check", "all", "dekhao", "dekhaw", "দেখাও", "সব", "কয়টা").any { it in lower } &&
                !Regex("\\d|[০-৯]").containsMatchIn(text)
            return if (wantsList) {
                RoutedCommand(
                    toolId = "device_assistant",
                    args = mapOf("actionType" to "show_alarms", "query" to text),
                    displayLabel = "Show Alarms"
                )
            } else {
                RoutedCommand(
                    toolId = "device_assistant",
                    args = mapOf("actionType" to "set_alarm", "time" to text, "title" to "Alarm", "query" to text),
                    displayLabel = "Set Alarm"
                )
            }
        }

        if (timerRegex.containsMatchIn(text)) {
            return RoutedCommand(
                toolId = "device_assistant",
                args = mapOf("actionType" to "set_timer", "time" to text, "title" to "Timer", "query" to text),
                displayLabel = "Set Timer"
            )
        }

        if (flashlightRegex.containsMatchIn(text)) {
            val turnOff = listOf("off", "stop", "close", "bondho", "bandho", "nibhao", "নিভাও", "বন্ধ", "অফ").any { it in lower }
            return RoutedCommand(
                toolId = "device_assistant",
                args = mapOf("actionType" to if (turnOff) "flashlight_off" else "flashlight_on", "query" to text),
                displayLabel = if (turnOff) "Flashlight Off" else "Flashlight On"
            )
        }

        if (calendarRegex.containsMatchIn(text) && listOf("add", "create", "set", "schedule", "event", "meeting", "যোগ", "এড", "রাখো", "মিটিং", "ইভেন্ট", "বানাও").any { it in lower }) {
            val cleanTitle = text
                .replace(calendarRegex, " ")
                .replace(Regex("\\b(add|create|set|schedule|event|to|on|in|e|te|kore|dao|koro|please)\\b", RegexOption.IGNORE_CASE), " ")
                .replace(Regex("যোগ করো|যোগ কর|এড করো|রাখো|করে দাও|করে|দাও|ইভেন্ট"), " ")
                .replace(Regex("\\s+"), " ")
                .trim()
                .ifBlank { "Event" }
            return RoutedCommand(
                toolId = "device_assistant",
                args = mapOf("actionType" to "calendar_event", "title" to cleanTitle, "time" to text, "query" to text),
                displayLabel = "Add Calendar Event"
            )
        }

        if (googleAssistantRegex.containsMatchIn(text)) {
            return RoutedCommand(
                toolId = "device_assistant",
                args = mapOf("actionType" to "open_assistant", "query" to text),
                displayLabel = "Google Assistant"
            )
        }

        // 7. Device Settings shortcuts (Bangla, Banglish, English)
        val settingsTarget = detectSettingShortcut(lower)
        if (settingsTarget != null) {
            return RoutedCommand(
                toolId = "device_settings",
                args = mapOf("query" to settingsTarget),
                displayLabel = "Open Settings"
            )
        }

        // 8. Instant App Launcher ("open WhatsApp", "হোয়াটসঅ্যাপ খোলো", "ফেসবুক ওপেন করো")
        val openVerbs = listOf("খোলো", "খুলো", "ওপেন করো", "ওপেন কর", "ওপেন", "চালাও", "open ", "launch ", "khulo", "kholo", "open koro")
        if (openVerbs.any { it in lower }) {
            val rawApp = text
                .replace(Regex("^(open|launch|start)\\s+", RegexOption.IGNORE_CASE), "")
                .replace(Regex("(ওপেন করো|ওপেন কর|ওপেন|খোলো|খুলো|চালাও|অ্যাপটি|অ্যাপ|open koro|kholo|khulo|app)$", RegexOption.IGNORE_CASE), "")
                .replace(Regex("\\s+"), " ")
                .trim()
            if (rawApp.isNotBlank() && rawApp.length <= 32) {
                val normalized = banglaAppAliases.entries.firstOrNull { rawApp.contains(it.key) }?.value ?: rawApp
                return RoutedCommand(
                    toolId = "app_launcher",
                    args = mapOf("query" to normalized, "appName" to normalized),
                    displayLabel = "Open $normalized"
                )
            }
        }

        return null
    }

    private fun isJustOpenWord(value: String): Boolean {
        val l = value.lowercase().trim()
        return l in setOf("open", "খোলো", "খুলো", "ওপেন", "kholo", "khulo")
    }

    private fun detectSettingShortcut(lower: String): String? {
        val hasAction = listOf("খোলো", "খুলো", "ওপেন", "অন", "অফ", "সেটিংস", "setting", "open", "turn on", "turn off", "on koro", "off koro").any { it in lower }
        if (!hasAction) return null
        return when {
            "wi-fi" in lower || "wifi" in lower || "ওয়াইফাই" in lower || "ওয়াইফাই" in lower -> "wifi"
            "bluetooth" in lower || "ব্লুটুথ" in lower -> "bluetooth"
            "brightness" in lower || "display" in lower || "ডিসপ্লে" in lower || "ব্রাইটনেস" in lower -> "display"
            "battery" in lower || "ব্যাটারি" in lower -> "battery"
            "sound setting" in lower || "volume setting" in lower || "সাউন্ড সেটিংস" in lower -> "sound"
            "notification setting" in lower || "নোটিফিকেশন সেটিংস" in lower -> "notifications"
            else -> null
        }
    }

    private fun cleanVideoQuery(raw: String): String {
        return raw
            .replace(Regex("\\b(search|find|play|video|videos|best|top|good|recommend|which|one|is|the|konta|sera|bhalo|valo|koro|dao|ber koro|khuje|bolo|bole|te|e|on|for|from)\\b", RegexOption.IGNORE_CASE), " ")
            .replace(Regex("সার্চ করো|সার্চ কর|সার্চ|খুঁজে দাও|খোঁজো|বের করো|ভিডিও দাও|ভিডিও|দেখাও|চালাও|সেরা|সবচেয়ে ভালো|সবচেয়ে ভালো|ভালো|কোনটা|কোনটি|বলো|বলে দাও|করে|সেই|এর|থেকে"), " ")
            .replace(Regex("[?!।]+"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    private fun cleanSearchQuery(raw: String): String {
        return raw
            .replace(Regex("\\b(search|koro|dao|for|on|google)\\b", RegexOption.IGNORE_CASE), " ")
            .replace(Regex("সার্চ করো|সার্চ কর|সার্চ|খুঁজে দাও|খোঁজো"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    private fun extractRecipient(raw: String): String {
        val cleaned = raw
            .replace(Regex("\\b(call|phone|ring|dial|to|on|in|e|te|ke|re|koro|dao|de|dio|kor|please|pls|make|a|video|audio|voice|din|ekta|akta|একটা|একটি)\\b", RegexOption.IGNORE_CASE), " ")
            .replace(Regex("কল দাও|কল করো|কল কর|কল দে|ফোন করো|ফোন দাও|ফোন কর|ফোন দে|ডায়াল করো|ডায়াল করো|কল|ফোন|ডায়াল|ডায়াল|একটা|একটি|করো|দাও|কর|দিও|দে|প্লিজ"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
        // Strip trailing Bangla dative case markers ("রহিমকে" -> "রহিম", "রহিমরে" -> "রহিম")
        return cleaned.split(" ").joinToString(" ") { word ->
            when {
                word.length > 3 && (word.endsWith("কে") || word.endsWith("রে")) -> word.dropLast(2)
                else -> word
            }
        }.trim()
    }

    private fun extractRecipientAndMessage(raw: String): Pair<String, String> {
        val cleanedRaw = raw.trim()
            .replace(Regex("^(please|pls|দয়া করে|প্লিজ)\\s+", RegexOption.IGNORE_CASE), "")
        val splitters = listOf(
            Regex("^(.+?)\\s*[:,-]\\s*(.+)$"),
            Regex("^(.+?)\\s+(?:saying|that|je|যে|বলে|লিখে)\\s+(.+)$", RegexOption.IGNORE_CASE),
            Regex("^(.+?)\\s*(?:ke|re|কে|রে)\\s+(?:akta\\s+|ekta\\s+|একটা\\s+|একটি\\s+)?(?:sms|message|msg|text|মেসেজ|ম্যাসেজ|এসএমএস|এস এম এস|টেক্সট|বার্তা)\\s*(?:dao|pathao|pathiye dao|koro|send|likho|de|পাঠাও|পাঠিয়ে দাও|পাঠিয়ে দাও|দাও|করো|লিখো|দে)?\\s*(.*)$", RegexOption.IGNORE_CASE),
            Regex("^(.+?)\\s*(?:ke|re|কে|রে)\\s+(?:dao|pathao|koro|send|likho|de|পাঠাও|দাও|করো|লিখো|দে)\\s+(.+)$", RegexOption.IGNORE_CASE),
            Regex("^(?:send\\s+)?(?:a\\s+)?(?:sms|message|msg|text)\\s+(?:to\\s+)?([^\\s]+(?:\\s+[^\\s]+)?)(?:\\s+(?:saying|that)\\s+(.+)|\\s+(.+))?$", RegexOption.IGNORE_CASE)
        )
        for (regex in splitters) {
            regex.find(cleanedRaw)?.let { m ->
                val c = extractRecipient(m.groupValues[1])
                    .replace(Regex("\\b(sms|message|msg|text|send|write|likho|pathao|akta|ekta|to|a)\\b", RegexOption.IGNORE_CASE), "")
                    .replace(Regex("মেসেজ|ম্যাসেজ|এসএমএস|এস এম এস|টেক্সট|বার্তা|পাঠাও|লিখো|দাও|একটা|একটি"), "")
                    .replace(Regex("\\s+"), " ")
                    .trim()
                val body = m.groupValues.drop(2).firstOrNull { it.isNotBlank() }.orEmpty()
                    .replace(Regex("^(je|যে|saying|that)\\s+", RegexOption.IGNORE_CASE), "")
                    .trim()
                if (c.isNotBlank()) return Pair(c, body)
            }
        }
        val fallbackContact = extractRecipient(
            cleanedRaw
                .replace(Regex("\\b(sms|message|msg|text|send|to|on|in|pathao|likho)\\b", RegexOption.IGNORE_CASE), " ")
                .replace(Regex("মেসেজ|ম্যাসেজ|এসএমএস|এস এম এস|টেক্সট|বার্তা|পাঠাও|লিখো"), " ")
        )
        return Pair(fallbackContact, "")
    }
}
