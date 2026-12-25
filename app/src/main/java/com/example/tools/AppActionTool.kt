package com.example.tools

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.ContactsContract
import android.telephony.SmsManager
import android.util.Log
import androidx.core.content.ContextCompat
import com.example.data.repository.NovaRepository
import com.example.domain.engine.LanguageDetector
import com.example.domain.model.ToolExecutionResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.URLEncoder

private const val TAG = "AppActionTool"
private const val CONTACT_CACHE_TTL_MS = 60_000L

enum class AppActionType(val id: String, val label: String) {
    WHATSAPP_MESSAGE("whatsapp_message", "WhatsApp Msg"),
    WHATSAPP_CALL("whatsapp_call", "WhatsApp Call"),
    PHONE_CALL("phone_call", "Phone Call"),
    SMS("sms", "SMS"),
    EMAIL("email", "Email"),
    GOOGLE_SEARCH("google_search", "Google"),
    YOUTUBE_SEARCH("youtube_search", "YouTube"),
    YOUTUBE_BEST_VIDEO("youtube_best_video", "Best YouTube Video"),
    NOTEBOOKLM_OVERVIEW("notebooklm_overview", "NotebookLM Audio"),
    CHATGPT_IMAGE("chatgpt_image", "ChatGPT Image"),
    MAPS("maps", "Maps"),
    SHARE_TEXT("share_text", "Share to App")
}

object PhoneNumberNormalizer {
    /**
     * Normalizes Bangla/English digits and punctuation for phone dialing and wa.me deep links.
     * Strips non-digit characters (keeps leading '+' for dialer when requested).
     */
    fun toDialable(raw: String): String {
        val converted = LanguageDetector.normalizeBanglaDigits(raw).trim()
        val hasPlus = converted.startsWith("+")
        val digits = converted.filter { it.isDigit() }
        return if (hasPlus && digits.isNotEmpty()) "+$digits" else digits
    }

    fun toWhatsAppDigits(raw: String, defaultCountryCode: String = "880"): String {
        val converted = LanguageDetector.normalizeBanglaDigits(raw).trim()
        val digits = converted.filter { it.isDigit() }
        return when {
            converted.startsWith("+") -> digits
            digits.startsWith("00") -> digits.removePrefix("00")
            digits.startsWith("0") && digits.length == 11 -> "$defaultCountryCode${digits.drop(1)}"
            else -> digits
        }
    }

    fun looksLikePhoneNumber(input: String): Boolean {
        val digits = LanguageDetector.normalizeBanglaDigits(input).filter { it.isDigit() }
        return digits.length >= 6 && input.all { it.isDigit() || it in "০১২৩৪৫৬৭৮৯+ -()" }
    }
}

/**
 * Executes officially supported Android Intents inside connected apps:
 * - WhatsApp message & voice/video call handoff (using saved contacts or phone number)
 * - Phone Call (ACTION_DIAL — safe, no CALL_PHONE privilege required)
 * - SMS (ACTION_SENDTO smsto:)
 * - Email (ACTION_SENDTO mailto:)
 * - Maps navigation / search (geo:)
 * - YouTube in-app search
 * - Generic text sharing into any connected app package
 */
class AppActionTool(
    private val context: Context,
    private val repository: NovaRepository
) : NovaTool {
    override val id = "app_action"
    override val name = "Connected App Action"
    override val inputSchemaDescription =
        "{ actionType: whatsapp_message|whatsapp_call|phone_call|sms|email|google_search|youtube_search|youtube_best_video|notebooklm_overview|chatgpt_image|maps|share_text, contact: name or phone/email, message: text body/topic/URL/image prompt, appName: optional connected app, callMode: voice|video }"

    @Volatile
    private var cachedContacts: List<ContactMatch> = emptyList()

    @Volatile
    private var cachedContactsAtMs: Long = 0L

    fun hasContactsPermission(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED

    fun hasCallPhonePermission(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED

    fun hasSendSmsPermission(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.SEND_SMS) == PackageManager.PERMISSION_GRANTED

    fun invalidateContactCache() {
        cachedContactsAtMs = 0L
    }

    /**
     * Loads all phone contacts PLUS WhatsApp-synced contact entries (`com.whatsapp.profile` /
     * `voip.call` / `video.call`) and merges them with a 60s cache so voice lookups stay instant.
     */
    suspend fun loadAllContacts(forceRefresh: Boolean = false): List<ContactMatch> = withContext(Dispatchers.IO) {
        if (!hasContactsPermission()) return@withContext emptyList()
        val now = System.currentTimeMillis()
        if (!forceRefresh && cachedContacts.isNotEmpty() && (now - cachedContactsAtMs) < CONTACT_CACHE_TTL_MS) {
            return@withContext cachedContacts
        }

        val byDigits = LinkedHashMap<String, ContactMatch>()
        val waNames = mutableSetOf<String>()
        val waDigitsSet = mutableSetOf<String>()

        // 1. Identify WhatsApp-registered phone tails/names first so they get boosted
        try {
            val waMimes = arrayOf(
                "vnd.android.cursor.item/vnd.com.whatsapp.profile",
                "vnd.android.cursor.item/vnd.com.whatsapp.voip.call",
                "vnd.android.cursor.item/vnd.com.whatsapp.video.call"
            )
            val projection = arrayOf(
                ContactsContract.Data.DISPLAY_NAME,
                ContactsContract.Data.DATA1,
                ContactsContract.Data.DATA3
            )
            val selection = "${ContactsContract.Data.MIMETYPE} IN (?, ?, ?)"
            context.contentResolver.query(
                ContactsContract.Data.CONTENT_URI,
                projection,
                selection,
                waMimes,
                null
            )?.use { cursor ->
                val nameIdx = cursor.getColumnIndex(ContactsContract.Data.DISPLAY_NAME)
                val d1Idx = cursor.getColumnIndex(ContactsContract.Data.DATA1)
                val d3Idx = cursor.getColumnIndex(ContactsContract.Data.DATA3)
                while (cursor.moveToNext()) {
                    val name = if (nameIdx >= 0) cursor.getString(nameIdx).orEmpty().trim() else ""
                    val rawD1 = if (d1Idx >= 0) cursor.getString(d1Idx).orEmpty() else ""
                    val rawD3 = if (d3Idx >= 0) cursor.getString(d3Idx).orEmpty() else ""
                    val digits = rawD1.filter { it.isDigit() }
                    val tail = if (digits.length >= 8) digits.takeLast(8) else digits
                    if (name.isNotBlank()) waNames.add(name.lowercase())
                    if (tail.length >= 7) waDigitsSet.add(tail)

                    // Some WhatsApp-only rows carry a usable display name + number directly in DATA1/DATA3
                    val cleanName = name.ifBlank {
                        rawD3.replace(Regex("^(Message|Voice call|Video call)\\s+", RegexOption.IGNORE_CASE), "").trim()
                    }
                    if (cleanName.isNotBlank() && digits.length >= 7) {
                        val key = tail
                        byDigits.putIfAbsent(key, ContactMatch(cleanName, "+$digits", hasWhatsApp = true))
                    }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "WhatsApp contact index scan skipped", e)
        }

        // 2. Load all standard Phone contacts and flag WhatsApp-enabled entries
        try {
            val uri = ContactsContract.CommonDataKinds.Phone.CONTENT_URI
            val projection = arrayOf(
                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                ContactsContract.CommonDataKinds.Phone.NUMBER
            )
            context.contentResolver.query(uri, projection, null, null, null)?.use { cursor ->
                val nameIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
                val numIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
                while (cursor.moveToNext()) {
                    val name = if (nameIdx >= 0) cursor.getString(nameIdx).orEmpty().trim() else ""
                    val num = if (numIdx >= 0) cursor.getString(numIdx).orEmpty().trim() else ""
                    if (name.isBlank() || num.isBlank()) continue
                    val digits = PhoneNumberNormalizer.toDialable(num).filter { it.isDigit() }
                    val tail = if (digits.length >= 8) digits.takeLast(8) else digits
                    val isWa = (tail.length >= 7 && tail in waDigitsSet) || name.lowercase() in waNames
                    val existing = byDigits[tail]
                    if (existing == null) {
                        byDigits[tail] = ContactMatch(name, num, hasWhatsApp = isWa)
                    } else if (!existing.hasWhatsApp && isWa) {
                        byDigits[tail] = existing.copy(displayName = name, hasWhatsApp = true)
                    } else if (existing.phoneNumber.startsWith("+") && !num.startsWith("+") && existing.displayName == name) {
                        // Keep existing formatted number
                    } else {
                        byDigits[tail] = ContactMatch(name, num, hasWhatsApp = isWa || existing.hasWhatsApp)
                    }
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error querying phone contacts", e)
        }

        val merged = byDigits.values.toList()
        cachedContacts = merged
        cachedContactsAtMs = now
        merged
    }

    suspend fun getTopContactNamesForSpeechBiasing(limit: Int = 50): List<String> {
        val all = loadAllContacts()
        return all
            .sortedByDescending { it.hasWhatsApp }
            .map { it.displayName.trim() }
            .filter { it.length in 2..36 }
            .distinct()
            .take(limit)
    }

    suspend fun findMatchingContacts(query: String, preferWhatsApp: Boolean = false): List<ContactMatch> {
        if (!hasContactsPermission() || query.isBlank()) return emptyList()
        val all = loadAllContacts()
        return ContactMatcher.rankMatches(query, all, preferWhatsApp = preferWhatsApp)
            .map { it.contact }
    }

    suspend fun resolveRecipientForVoiceFlow(
        contactOrNumber: String,
        preferWhatsApp: Boolean = false
    ): RecipientResolution {
        if (contactOrNumber.isBlank()) {
            return RecipientResolution.Missing("কার সাথে যোগাযোগ করব, নাম অথবা নম্বর বলুন।")
        }
        if (PhoneNumberNormalizer.looksLikePhoneNumber(contactOrNumber)) {
            return RecipientResolution.Resolved(contactOrNumber, contactOrNumber)
        }
        if (!hasContactsPermission()) {
            return RecipientResolution.NeedsPermission(
                "Contacts permission লাগবে \"$contactOrNumber\" নামটি খুঁজে পেতে।"
            )
        }
        val ranked = ContactMatcher.rankMatches(
            query = contactOrNumber,
            contacts = loadAllContacts(),
            preferWhatsApp = preferWhatsApp,
            minScore = 0.56f,
            maxResults = 4
        )
        val winner = ContactMatcher.pickUnambiguousWinner(ranked)
        return when {
            winner != null -> RecipientResolution.Resolved(winner.contact.displayName, winner.contact.phoneNumber)
            ranked.isEmpty() -> RecipientResolution.NotFound(
                "আপনার কন্টাক্ট লিস্টে \"$contactOrNumber\" নামে কাউকে খুঁজে পাইনি। পুরো নাম অথবা নম্বরটি আবার বলুন।"
            )
            else -> RecipientResolution.Multiple(
                reason = "\"$contactOrNumber\" নামে একাধিক কন্টাক্ট পেয়েছি।",
                candidates = ranked.map { it.contact }
            )
        }
    }

    private fun findWhatsAppVoipCallDataId(phoneDigits: String, preferVideo: Boolean = false): Pair<Long, String>? {
        if (!hasContactsPermission() || phoneDigits.length < 7) return null
        val tail = phoneDigits.takeLast(8)
        val primaryMime = if (preferVideo) {
            "vnd.android.cursor.item/vnd.com.whatsapp.video.call"
        } else {
            "vnd.android.cursor.item/vnd.com.whatsapp.voip.call"
        }
        val secondaryMime = if (preferVideo) {
            "vnd.android.cursor.item/vnd.com.whatsapp.voip.call"
        } else {
            "vnd.android.cursor.item/vnd.com.whatsapp.video.call"
        }
        return try {
            val uri = ContactsContract.Data.CONTENT_URI
            val projection = arrayOf(
                ContactsContract.Data._ID,
                ContactsContract.Data.MIMETYPE,
                ContactsContract.Data.DATA1
            )
            val selection = "(${ContactsContract.Data.MIMETYPE} = ? OR ${ContactsContract.Data.MIMETYPE} = ?)"
            val args = arrayOf(primaryMime, secondaryMime)
            context.contentResolver.query(uri, projection, selection, args, null)?.use { cursor ->
                val idIdx = cursor.getColumnIndex(ContactsContract.Data._ID)
                val mimeIdx = cursor.getColumnIndex(ContactsContract.Data.MIMETYPE)
                val data1Idx = cursor.getColumnIndex(ContactsContract.Data.DATA1)
                var fallbackMatch: Pair<Long, String>? = null
                while (cursor.moveToNext()) {
                    val data1 = if (data1Idx >= 0) cursor.getString(data1Idx).orEmpty() else ""
                    if (data1.filter { it.isDigit() }.contains(tail)) {
                        val id = cursor.getLong(idIdx)
                        val mime = cursor.getString(mimeIdx)
                        if (mime == primaryMime) return Pair(id, mime)
                        if (fallbackMatch == null) fallbackMatch = Pair(id, mime)
                    }
                }
                fallbackMatch
            }
        } catch (e: Exception) {
            Log.w(TAG, "WhatsApp VoIP contact lookup unavailable", e)
            null
        }
    }

    override suspend fun execute(args: Map<String, String>): ToolExecutionResult {
        val actionRaw = args["actionType"].orEmpty().trim().lowercase()
        val contactQuery = args["contact"].orEmpty().ifBlank { args["title"].orEmpty() }.trim()
        val displayNameHint = args["displayName"].orEmpty().trim()
        val messageBody = args["message"].orEmpty().ifBlank { args["query"].orEmpty() }.trim()
        val appNameHint = args["appName"].orEmpty().trim()
        val preferVideo = args["callMode"].orEmpty().equals("video", ignoreCase = true)

        val action = AppActionType.entries.firstOrNull { it.id == actionRaw }
            ?: inferActionType(actionRaw, appNameHint)

        return when (action) {
            AppActionType.WHATSAPP_MESSAGE -> handleWhatsAppMessage(contactQuery, messageBody, displayNameHint)
            AppActionType.WHATSAPP_CALL -> handleWhatsAppCall(contactQuery, preferVideo, displayNameHint)
            AppActionType.PHONE_CALL -> handlePhoneCall(contactQuery, displayNameHint)
            AppActionType.SMS -> handleSms(contactQuery, messageBody, displayNameHint)
            AppActionType.EMAIL -> handleEmail(contactQuery, messageBody)
            AppActionType.GOOGLE_SEARCH -> handleGoogleSearch(messageBody.ifBlank { contactQuery })
            AppActionType.MAPS -> handleMaps(messageBody.ifBlank { contactQuery })
            AppActionType.YOUTUBE_SEARCH -> handleYouTube(messageBody.ifBlank { contactQuery })
            AppActionType.YOUTUBE_BEST_VIDEO -> handleYouTubeBestVideo(messageBody.ifBlank { contactQuery })
            AppActionType.NOTEBOOKLM_OVERVIEW -> handleNotebookLmOverview(messageBody.ifBlank { contactQuery })
            AppActionType.CHATGPT_IMAGE -> handleChatGptImage(messageBody.ifBlank { contactQuery })
            AppActionType.SHARE_TEXT -> handleShareToConnectedApp(appNameHint, messageBody.ifBlank { contactQuery })
        }
    }

    private fun inferActionType(actionRaw: String, appHint: String): AppActionType {
        val combined = "$actionRaw $appHint".lowercase()
        return when {
            "notebook" in combined || "audio overview" in combined || "নোটবুক" in combined -> AppActionType.NOTEBOOKLM_OVERVIEW
            ("chatgpt" in combined || "openai" in combined || "চ্যাটজিপিটি" in combined) &&
                listOf("image", "photo", "pic", "picture", "draw", "ছবি", "ইমেজ").any { it in combined } ->
                AppActionType.CHATGPT_IMAGE
            ("youtube" in combined || "ইউটিউব" in combined) &&
                listOf("best", "top", "good", "recommend", "sera", "bhalo", "সেরা", "ভালো", "কোনটা").any { it in combined } ->
                AppActionType.YOUTUBE_BEST_VIDEO
            "whatsapp" in combined && "call" in combined -> AppActionType.WHATSAPP_CALL
            "whatsapp" in combined -> AppActionType.WHATSAPP_MESSAGE
            "google" in combined || "গুগল" in combined -> AppActionType.GOOGLE_SEARCH
            "youtube" in combined || "video" in combined || "ইউটিউব" in combined -> AppActionType.YOUTUBE_SEARCH
            "sms" in combined || "text" in combined || "মেসেজ" in combined -> AppActionType.SMS
            "call" in combined || "কল" in combined || "ফোন" in combined -> AppActionType.PHONE_CALL
            "mail" in combined || "ইমেইল" in combined -> AppActionType.EMAIL
            "map" in combined || "route" in combined || "direction" in combined -> AppActionType.MAPS
            else -> AppActionType.SHARE_TEXT
        }
    }

    private suspend fun resolveRecipient(
        contactOrNumber: String,
        preferWhatsApp: Boolean = false
    ): RecipientResolution {
        val res = resolveRecipientForVoiceFlow(contactOrNumber, preferWhatsApp)
        if (res is RecipientResolution.Multiple) {
            val desc = res.candidates.mapIndexed { idx, c -> "${idx + 1}. ${c.displayName} (${c.phoneNumber})" }.joinToString(", ")
            return res.copy(reason = "Found multiple contacts for \"$contactOrNumber\": $desc. Which one should I use?")
        }
        return res
    }

    private suspend fun handleWhatsAppMessage(contact: String, message: String, nameHint: String = ""): ToolExecutionResult {
        return when (val res = resolveRecipient(contact, preferWhatsApp = true)) {
            is RecipientResolution.Resolved -> {
                val shownName = nameHint.ifBlank { res.displayName }
                val waDigits = PhoneNumberNormalizer.toWhatsAppDigits(res.phoneNumber)
                val encodedMsg = URLEncoder.encode(message, "UTF-8")
                val uri = Uri.parse(
                    if (message.isNotBlank()) "https://wa.me/$waDigits?text=$encodedMsg"
                    else "https://wa.me/$waDigits"
                )
                val launched = launchWhatsAppIntent(uri)
                if (launched.isSuccess) {
                    ToolExecutionResult(
                        toolId = id,
                        success = true,
                        summary = "$shownName-এর হোয়াটসঅ্যাপ চ্যাট খুলে দিয়েছি${if (message.isNotBlank()) " মেসেজসহ — Send বাটনে ট্যাপ করুন।" else "।"}",
                        factualData = "WhatsApp chat intent launched for $shownName ($waDigits). Note: user taps Send inside WhatsApp."
                    )
                } else {
                    ToolExecutionResult(
                        toolId = id,
                        success = false,
                        summary = launched.exceptionOrNull()?.message ?: "Could not open WhatsApp.",
                        errorMessage = launched.exceptionOrNull()?.message
                    )
                }
            }
            is RecipientResolution.Missing -> clarificationResult(res.reason)
            is RecipientResolution.NeedsPermission -> clarificationResult(res.reason)
            is RecipientResolution.NotFound -> clarificationResult(res.reason)
            is RecipientResolution.Multiple -> clarificationResult(res.reason)
        }
    }

    private suspend fun handleWhatsAppCall(contact: String, preferVideo: Boolean = false, nameHint: String = ""): ToolExecutionResult {
        return when (val res = resolveRecipient(contact, preferWhatsApp = true)) {
            is RecipientResolution.Resolved -> {
                val shownName = nameHint.ifBlank { res.displayName }
                val waDigits = PhoneNumberNormalizer.toWhatsAppDigits(res.phoneNumber)
                val voipData = findWhatsAppVoipCallDataId(waDigits, preferVideo)
                if (voipData != null) {
                    val (dataId, mimeType) = voipData
                    try {
                        for (pkg in listOf("com.whatsapp", "com.whatsapp.w4b")) {
                            val callIntent = Intent(Intent.ACTION_VIEW).apply {
                                setDataAndType(Uri.parse("content://com.android.contacts/data/$dataId"), mimeType)
                                setPackage(pkg)
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            }
                            if (callIntent.resolveActivity(context.packageManager) != null) {
                                context.startActivity(callIntent)
                                val kind = if (mimeType.contains("video")) "ভিডিও কল" else "ভয়েস কল"
                                return ToolExecutionResult(
                                    toolId = id,
                                    success = true,
                                    summary = "$shownName-কে হোয়াটসঅ্যাপ $kind করা হচ্ছে।",
                                    factualData = "Opened WhatsApp $kind intent for $shownName."
                                )
                            }
                        }
                    } catch (e: Exception) {
                        Log.w(TAG, "Direct WhatsApp VoIP intent failed, falling back to chat", e)
                    }
                }
                // Safe fallback: open WhatsApp chat for that saved contact so user can tap Call
                val uri = Uri.parse("https://wa.me/$waDigits")
                val launched = launchWhatsAppIntent(uri)
                if (launched.isSuccess) {
                    ToolExecutionResult(
                        toolId = id,
                        success = true,
                        summary = "$shownName-এর হোয়াটসঅ্যাপ চ্যাট খুলেছি — কল আইকনে ট্যাপ করে কল শুরু করুন।",
                        factualData = "Opened WhatsApp chat for $shownName ($waDigits) for calling."
                    )
                } else {
                    ToolExecutionResult(
                        toolId = id,
                        success = false,
                        summary = launched.exceptionOrNull()?.message ?: "WhatsApp is not installed on this device.",
                        errorMessage = launched.exceptionOrNull()?.message
                    )
                }
            }
            is RecipientResolution.Missing -> clarificationResult(res.reason)
            is RecipientResolution.NeedsPermission -> clarificationResult(res.reason)
            is RecipientResolution.NotFound -> clarificationResult(res.reason)
            is RecipientResolution.Multiple -> clarificationResult(res.reason)
        }
    }

    private fun launchWhatsAppIntent(uri: Uri): Result<Unit> {
        val candidates = listOf("com.whatsapp", "com.whatsapp.w4b", null)
        for (pkg in candidates) {
            try {
                val intent = Intent(Intent.ACTION_VIEW, uri).apply {
                    if (pkg != null) setPackage(pkg)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                if (intent.resolveActivity(context.packageManager) != null) {
                    context.startActivity(intent)
                    return Result.success(Unit)
                }
            } catch (_: Exception) {
            }
        }
        return Result.failure(IllegalStateException("WhatsApp is not installed or cannot handle this link on this device."))
    }

    private suspend fun handlePhoneCall(contact: String, nameHint: String = ""): ToolExecutionResult {
        return when (val res = resolveRecipient(contact)) {
            is RecipientResolution.Resolved -> {
                val shownName = nameHint.ifBlank { res.displayName }
                val number = PhoneNumberNormalizer.toDialable(res.phoneNumber)
                return try {
                    if (hasCallPhonePermission()) {
                        val callIntent = Intent(Intent.ACTION_CALL, Uri.parse("tel:$number")).apply {
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        }
                        context.startActivity(callIntent)
                        ToolExecutionResult(
                            toolId = id,
                            success = true,
                            summary = "$shownName-কে সরাসরি কল করা হচ্ছে ($number)।",
                            factualData = "Direct ACTION_CALL placed to $shownName ($number)."
                        )
                    } else {
                        val intent = Intent(Intent.ACTION_DIAL, Uri.parse("tel:$number")).apply {
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        }
                        context.startActivity(intent)
                        ToolExecutionResult(
                            toolId = id,
                            success = true,
                            summary = "$shownName-এর ডায়ালার খুলে দেওয়া হয়েছে ($number)। সরাসরি কল করার জন্য Call permission চালু করুন।",
                            factualData = "Dialer opened with $number ($shownName) because CALL_PHONE permission is not granted."
                        )
                    }
                } catch (e: Exception) {
                    ToolExecutionResult(toolId = id, success = false, summary = "Could not place phone call: ${e.localizedMessage}", errorMessage = e.localizedMessage)
                }
            }
            is RecipientResolution.Missing -> clarificationResult(res.reason)
            is RecipientResolution.NeedsPermission -> clarificationResult(res.reason)
            is RecipientResolution.NotFound -> clarificationResult(res.reason)
            is RecipientResolution.Multiple -> clarificationResult(res.reason)
        }
    }

    private suspend fun handleSms(contact: String, message: String, nameHint: String = ""): ToolExecutionResult {
        return when (val res = resolveRecipient(contact)) {
            is RecipientResolution.Resolved -> {
                val shownName = nameHint.ifBlank { res.displayName }
                val number = PhoneNumberNormalizer.toDialable(res.phoneNumber)
                return try {
                    if (hasSendSmsPermission() && message.isNotBlank()) {
                        val smsManager = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                            context.getSystemService(SmsManager::class.java)
                        } else {
                            @Suppress("DEPRECATION")
                            SmsManager.getDefault()
                        }
                        val parts = smsManager.divideMessage(message)
                        if (parts.size > 1) {
                            smsManager.sendMultipartTextMessage(number, null, parts, null, null)
                        } else {
                            smsManager.sendTextMessage(number, null, message, null, null)
                        }
                        ToolExecutionResult(
                            toolId = id,
                            success = true,
                            summary = "$shownName-কে এসএমএস পাঠানো হয়েছে: \"$message\"",
                            factualData = "SMS sent directly via SmsManager to $shownName ($number)."
                        )
                    } else {
                        val intent = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:$number")).apply {
                            putExtra("sms_body", message)
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        }
                        context.startActivity(intent)
                        ToolExecutionResult(
                            toolId = id,
                            success = true,
                            summary = if (message.isNotBlank()) {
                                "$shownName-এর জন্য এসএমএস লিখে খুলে দিয়েছি। সরাসরি পাঠাতে SMS permission চালু করুন।"
                            } else {
                                "$shownName-এর SMS বক্স খুলে দিয়েছি।"
                            },
                            factualData = "SMS composer opened for $shownName ($number)."
                        )
                    }
                } catch (e: Exception) {
                    ToolExecutionResult(toolId = id, success = false, summary = "Could not send SMS: ${e.localizedMessage}", errorMessage = e.localizedMessage)
                }
            }
            is RecipientResolution.Missing -> clarificationResult(res.reason)
            is RecipientResolution.NeedsPermission -> clarificationResult(res.reason)
            is RecipientResolution.NotFound -> clarificationResult(res.reason)
            is RecipientResolution.Multiple -> clarificationResult(res.reason)
        }
    }

    private fun handleEmail(address: String, body: String): ToolExecutionResult {
        if (address.isBlank() || !address.contains("@")) {
            return clarificationResult("Please provide a valid email address to send an email.")
        }
        return try {
            val intent = Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:${Uri.encode(address)}")).apply {
                putExtra(Intent.EXTRA_TEXT, body)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            ToolExecutionResult(
                toolId = id,
                success = true,
                summary = "Opened email composer for $address.",
                factualData = "Email composer opened for $address."
            )
        } catch (e: Exception) {
            ToolExecutionResult(toolId = id, success = false, summary = "No email app available on this device.", errorMessage = e.localizedMessage)
        }
    }

    private fun handleGoogleSearch(query: String): ToolExecutionResult {
        if (query.isBlank()) return clarificationResult("What would you like me to search on Google?")
        // 1. Try native Google Search app intent
        try {
            val webSearch = Intent(Intent.ACTION_WEB_SEARCH).apply {
                putExtra(android.app.SearchManager.QUERY, query)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (webSearch.resolveActivity(context.packageManager) != null) {
                context.startActivity(webSearch)
                return ToolExecutionResult(
                    toolId = id,
                    success = true,
                    summary = "Searching Google for \"$query\".",
                    factualData = "Opened Google Search for \"$query\"."
                )
            }
        } catch (e: Exception) {
            Log.w(TAG, "ACTION_WEB_SEARCH failed, falling back to browser", e)
        }
        // 2. Fallback to Google web URL
        return try {
            val uri = Uri.parse("https://www.google.com/search?q=${URLEncoder.encode(query, "UTF-8")}")
            val intent = Intent(Intent.ACTION_VIEW, uri).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            ToolExecutionResult(
                toolId = id,
                success = true,
                summary = "Opened Google Search for \"$query\".",
                factualData = "Opened Google Search URL for \"$query\"."
            )
        } catch (e: Exception) {
            ToolExecutionResult(toolId = id, success = false, summary = "Could not open Google Search.", errorMessage = e.localizedMessage)
        }
    }

    private fun handleMaps(place: String): ToolExecutionResult {
        if (place.isBlank()) return clarificationResult("Where would you like to search or navigate on Maps?")
        return try {
            val uri = Uri.parse("geo:0,0?q=${Uri.encode(place)}")
            val intent = Intent(Intent.ACTION_VIEW, uri).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            ToolExecutionResult(toolId = id, success = true, summary = "Opened Maps for \"$place\".", factualData = "Maps intent opened for $place.")
        } catch (e: Exception) {
            ToolExecutionResult(toolId = id, success = false, summary = "Could not open Maps on this device.", errorMessage = e.localizedMessage)
        }
    }

    private fun handleYouTube(query: String): ToolExecutionResult {
        if (query.isBlank()) return clarificationResult("What video or topic should I search on YouTube?")
        val encoded = URLEncoder.encode(query, "UTF-8")
        // 1. Prefer launching YouTube app directly to search results
        try {
            val appIntent = Intent(Intent.ACTION_SEARCH).apply {
                setPackage("com.google.android.youtube")
                putExtra("query", query)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (appIntent.resolveActivity(context.packageManager) != null) {
                context.startActivity(appIntent)
                return ToolExecutionResult(
                    toolId = id,
                    success = true,
                    summary = "Searching YouTube app for \"$query\" videos.",
                    factualData = "Opened YouTube app search for \"$query\"."
                )
            }
        } catch (e: Exception) {
            Log.w(TAG, "Direct YouTube app search failed, falling back to URL", e)
        }
        // 2. Fallback to YouTube results URL (opens YouTube app or browser)
        return try {
            val uri = Uri.parse("https://www.youtube.com/results?search_query=$encoded")
            val intent = Intent(Intent.ACTION_VIEW, uri).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            ToolExecutionResult(toolId = id, success = true, summary = "Searching YouTube for \"$query\" videos.", factualData = "Opened YouTube search for $query.")
        } catch (e: Exception) {
            ToolExecutionResult(toolId = id, success = false, summary = "Could not open YouTube.", errorMessage = e.localizedMessage)
        }
    }

    private suspend fun handleYouTubeBestVideo(query: String): ToolExecutionResult = withContext(Dispatchers.IO) {
        if (query.isBlank()) return@withContext clarificationResult("Which topic should I search on YouTube to find the best video?")
        val rawVideos = YouTubeResultParser.searchLive(query, limit = 8)
        if (rawVideos.isEmpty()) {
            // Fall back cleanly to opening YouTube search directly so the user isn't blocked
            val openFallback = handleYouTube(query)
            return@withContext openFallback.copy(
                summary = "Could not fetch live YouTube ranking right now, so I opened YouTube search for \"$query\".",
                factualData = "Live YouTube HTML results unavailable; opened YouTube search directly for \"$query\"."
            )
        }

        val ranked = YouTubeResultParser.rankBestVideos(query, rawVideos).take(5)
        val best = ranked.first()
        val sources = YouTubeResultParser.toSourceLinks(ranked)
        val facts = buildString {
            appendLine("Live YouTube search results for \"$query\" (ranked by topic relevance, views, and duration):")
            appendLine("BEST PICK (#1):")
            appendLine("- Title: ${best.title}")
            appendLine("- Channel: ${best.channel}")
            if (best.viewCountText.isNotBlank()) appendLine("- Views: ${best.viewCountText}")
            appendLine("- Duration: ${best.durationText}")
            if (best.publishedText.isNotBlank()) appendLine("- Published: ${best.publishedText}")
            appendLine("- URL: ${best.url}")
            if (ranked.size > 1) {
                appendLine("Other top options:")
                ranked.drop(1).take(3).forEachIndexed { idx, v ->
                    appendLine("${idx + 2}. ${v.title} — ${v.channel} (${v.viewCountText.ifBlank { "views n/a" }}, ${v.durationText}) ${v.url}")
                }
            }
        }

        ToolExecutionResult(
            toolId = id,
            success = true,
            summary = "Best YouTube video for \"$query\": ${best.title} (${best.channel}, ${best.viewCountText.ifBlank { best.durationText }}).",
            factualData = facts,
            sources = sources
        )
    }

    private suspend fun handleNotebookLmOverview(topicOrUrl: String): ToolExecutionResult = withContext(Dispatchers.IO) {
        if (topicOrUrl.isBlank()) {
            return@withContext clarificationResult("Please give a YouTube link or topic to create an Audio Overview with NotebookLM.")
        }

        val directUrl = YouTubeResultParser.extractFirstUrl(topicOrUrl)
        var pickedVideo: YouTubeVideoCandidate? = null
        val targetUrl: String
        val sources = mutableListOf<com.example.domain.model.SourceLink>()

        if (directUrl != null) {
            targetUrl = directUrl
            sources.add(
                com.example.domain.model.SourceLink(
                    title = "Source Link for NotebookLM",
                    url = directUrl,
                    snippet = "Ready to add as a source in NotebookLM Audio Overview"
                )
            )
        } else {
            val ranked = YouTubeResultParser.rankBestVideos(topicOrUrl, YouTubeResultParser.searchLive(topicOrUrl, limit = 6))
            pickedVideo = ranked.firstOrNull()
            targetUrl = pickedVideo?.url.orEmpty()
            sources.addAll(YouTubeResultParser.toSourceLinks(ranked.take(3)))
        }

        if (targetUrl.isNotBlank()) {
            runCatching {
                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("NotebookLM Source URL", targetUrl))
            }
        }

        // Discover NotebookLM dynamically from connected apps or installed launcher apps
        val notebookPkg = findInstalledPackageByHints(listOf("notebooklm", "notebook lm", "tailwind"))
        var handoffNote = "NotebookLM app is not installed on this device, so I generated an instant in-app Audio Overview below."
        if (notebookPkg != null && targetUrl.isNotBlank()) {
            val shared = tryShareToPackage(notebookPkg, targetUrl)
            handoffNote = if (shared) {
                "Shared the source link directly to NotebookLM (and copied it to clipboard). Tap Audio Overview inside NotebookLM for Google's two-host podcast."
            } else {
                val launched = runCatching {
                    context.packageManager.getLaunchIntentForPackage(notebookPkg)?.let {
                        it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        context.startActivity(it)
                        true
                    } ?: false
                }.getOrDefault(false)
                if (launched) {
                    "Copied the video link to clipboard and opened NotebookLM. Paste it as a source and tap Audio Overview."
                } else {
                    "Copied the video link to clipboard. Paste it into NotebookLM for Audio Overview."
                }
            }
        }

        val facts = buildString {
            appendLine("NotebookLM Audio Overview request for: \"$topicOrUrl\"")
            if (pickedVideo != null) {
                appendLine("Selected best YouTube video:")
                appendLine("- Title: ${pickedVideo.title}")
                appendLine("- Channel: ${pickedVideo.channel}")
                if (pickedVideo.viewCountText.isNotBlank()) appendLine("- Views: ${pickedVideo.viewCountText}")
                appendLine("- Duration: ${pickedVideo.durationText}")
            }
            if (targetUrl.isNotBlank()) appendLine("- Source URL: $targetUrl")
            appendLine("App handoff status: $handoffNote")
        }

        ToolExecutionResult(
            toolId = id,
            success = true,
            summary = if (pickedVideo != null) {
                "Found \"${pickedVideo.title}\" for NotebookLM Audio Overview. $handoffNote"
            } else {
                handoffNote
            },
            factualData = facts,
            sources = sources
        )
    }

    private suspend fun handleChatGptImage(rawPrompt: String): ToolExecutionResult = withContext(Dispatchers.IO) {
        val prompt = rawPrompt.trim()
        if (prompt.isBlank()) {
            return@withContext clarificationResult("Which image would you like me to generate with ChatGPT?")
        }

        // 1. Direct OpenAI/ChatGPT Images API (fully automatic in-chat image display when OPENAI_API_KEY is configured)
        if (OpenAiImageGenerator.isConfigured()) {
            when (val res = OpenAiImageGenerator.generate(context, prompt)) {
                is GeneratedImageResult.Success -> {
                    return@withContext ToolExecutionResult(
                        toolId = id,
                        success = true,
                        summary = "Generated image via ChatGPT/OpenAI (${res.modelUsed}) for \"$prompt\".",
                        factualData = "ChatGPT image generation succeeded.\nModel: ${res.modelUsed}\nPrompt: $prompt\nRevised prompt: ${res.revisedPrompt}\nThe image is displayed directly in the chat bubble with Save and Share buttons.",
                        imagePath = res.filePath
                    )
                }
                is GeneratedImageResult.Error -> {
                    val handoff = launchChatGptImageHandoff(prompt)
                    return@withContext ToolExecutionResult(
                        toolId = id,
                        success = false,
                        summary = "OpenAI API failed (${res.message}). $handoff",
                        factualData = "ChatGPT image handoff status: API error (${res.message}). Fallback: $handoff",
                        errorMessage = res.message
                    )
                }
                is GeneratedImageResult.NotConfigured -> Unit
            }
        }

        // 2. Fallback: automatically copy formatted prompt & open installed ChatGPT app via Android share intent
        val handoff = launchChatGptImageHandoff(prompt)
        ToolExecutionResult(
            toolId = id,
            success = true,
            summary = handoff,
            factualData = "ChatGPT image generation request for \"$prompt\".\nStatus: $handoff\nImportant limitation: The ChatGPT Android app does not let other apps silently pull a generated image back automatically. Share the finished image from ChatGPT → NOVA AI to show it right here in chat, or configure OPENAI_API_KEY in the AI Studio Secrets panel for automatic in-chat generation."
        )
    }

    private suspend fun launchChatGptImageHandoff(prompt: String): String {
        val formattedPrompt = "Generate an image of: $prompt"
        runCatching {
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("ChatGPT Image Prompt", formattedPrompt))
        }
        val chatGptPkg = findInstalledPackageByHints(listOf("com.openai.chatgpt", "chatgpt", "openai"))
        if (chatGptPkg != null) {
            if (tryShareToPackage(chatGptPkg, formattedPrompt)) {
                return "Sent your image prompt directly to ChatGPT (and copied it to clipboard). When ChatGPT finishes generating, tap Share → NOVA AI to display the image here automatically."
            }
            val launched = runCatching {
                context.packageManager.getLaunchIntentForPackage(chatGptPkg)?.let {
                    it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    context.startActivity(it)
                    true
                } ?: false
            }.getOrDefault(false)
            if (launched) {
                return "Copied your image prompt and opened ChatGPT. Paste it to generate, then tap Share → NOVA AI to display the image here."
            }
        }
        return "Copied your image prompt to clipboard. Install ChatGPT or add OPENAI_API_KEY in AI Studio Secrets for automatic in-chat image generation."
    }

    private suspend fun findInstalledPackageByHints(hints: List<String>): String? {
        val connected = repository.getConnectedApps()
        connected.firstOrNull { app ->
            hints.any { h ->
                app.appName.contains(h, true) || app.packageName.contains(h, true) || app.alias.contains(h, true)
            }
        }?.let { return it.packageName }

        val pm = context.packageManager
        val intent = Intent(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_LAUNCHER) }
        val resolved = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0L))
            } else {
                @Suppress("DEPRECATION")
                pm.queryIntentActivities(intent, 0)
            }
        }.getOrDefault(emptyList())

        return resolved.firstOrNull { info ->
            val pkg = info.activityInfo.packageName
            val label = runCatching { info.loadLabel(pm).toString() }.getOrDefault("")
            hints.any { h -> label.contains(h, true) || pkg.contains(h, true) }
        }?.activityInfo?.packageName
    }

    private fun tryShareToPackage(pkg: String, text: String): Boolean {
        return try {
            val sendIntent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, text)
                setPackage(pkg)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (sendIntent.resolveActivity(context.packageManager) != null) {
                context.startActivity(sendIntent)
                true
            } else {
                false
            }
        } catch (_: Exception) {
            false
        }
    }

    private suspend fun handleShareToConnectedApp(appNameHint: String, text: String): ToolExecutionResult {
        if (text.isBlank()) return clarificationResult("What text would you like to send or share?")
        val connected = repository.getConnectedApps()
        val connectedTarget = connected.firstOrNull {
            appNameHint.isNotBlank() && (
                it.appName.contains(appNameHint, true) ||
                    (it.alias.isNotBlank() && it.alias.contains(appNameHint, true)) ||
                    it.packageName.equals(appNameHint, true)
                )
        }
        val targetPkg = connectedTarget?.packageName
            ?: if (appNameHint.isNotBlank()) findInstalledPackageByHints(listOf(appNameHint)) else null
        val displayTarget = connectedTarget?.appName ?: appNameHint.ifBlank { "app" }

        return try {
            if (targetPkg != null && tryShareToPackage(targetPkg, text)) {
                ToolExecutionResult(
                    toolId = id,
                    success = true,
                    summary = "Sent your content directly to $displayTarget.",
                    factualData = "ACTION_SEND to $displayTarget ($targetPkg)."
                )
            } else {
                runCatching {
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("NOVA Shared Text", text))
                }
                val chooser = Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_TEXT, text)
                }, "Send with $displayTarget").apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
                context.startActivity(chooser)
                ToolExecutionResult(
                    toolId = id,
                    success = true,
                    summary = "Copied and opened share menu for $displayTarget.",
                    factualData = "Copied text and opened Android share sheet."
                )
            }
        } catch (e: Exception) {
            ToolExecutionResult(toolId = id, success = false, summary = "Could not share content: ${e.localizedMessage}", errorMessage = e.localizedMessage)
        }
    }

    private fun clarificationResult(reason: String) = ToolExecutionResult(
        toolId = id,
        success = false,
        summary = reason,
        needsClarification = true,
        factualData = reason
    )

    sealed interface RecipientResolution {
        data class Resolved(val displayName: String, val phoneNumber: String) : RecipientResolution
        data class Missing(val reason: String) : RecipientResolution
        data class NeedsPermission(val reason: String) : RecipientResolution
        data class NotFound(val reason: String) : RecipientResolution
        data class Multiple(val reason: String, val candidates: List<ContactMatch>) : RecipientResolution
    }
}
