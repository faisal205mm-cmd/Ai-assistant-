package com.example.tools

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.ContactsContract
import android.util.Log
import androidx.core.content.ContextCompat
import com.example.data.repository.NovaRepository
import com.example.domain.engine.LanguageDetector
import com.example.domain.model.ToolExecutionResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.URLEncoder

private const val TAG = "AppActionTool"

data class ContactMatch(
    val displayName: String,
    val phoneNumber: String
)

enum class AppActionType(val id: String, val label: String) {
    WHATSAPP_MESSAGE("whatsapp_message", "WhatsApp Msg"),
    WHATSAPP_CALL("whatsapp_call", "WhatsApp Call"),
    PHONE_CALL("phone_call", "Phone Call"),
    SMS("sms", "SMS"),
    EMAIL("email", "Email"),
    GOOGLE_SEARCH("google_search", "Google"),
    YOUTUBE_SEARCH("youtube_search", "YouTube"),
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
        "{ actionType: whatsapp_message|whatsapp_call|phone_call|sms|email|google_search|youtube_search|maps|share_text, contact: name or phone/email, message: text body or search query, appName: optional connected app }"

    fun hasContactsPermission(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED

    suspend fun findMatchingContacts(query: String): List<ContactMatch> = withContext(Dispatchers.IO) {
        if (!hasContactsPermission() || query.isBlank()) return@withContext emptyList()
        val results = mutableListOf<ContactMatch>()
        try {
            val uri = ContactsContract.CommonDataKinds.Phone.CONTENT_URI
            val projection = arrayOf(
                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                ContactsContract.CommonDataKinds.Phone.NUMBER
            )
            val selection = "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} LIKE ?"
            val selectionArgs = arrayOf("%${query.trim()}%")
            context.contentResolver.query(uri, projection, selection, selectionArgs, null)?.use { cursor ->
                val nameIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
                val numIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
                while (cursor.moveToNext() && results.size < 6) {
                    val name = if (nameIdx >= 0) cursor.getString(nameIdx).orEmpty() else ""
                    val num = if (numIdx >= 0) cursor.getString(numIdx).orEmpty() else ""
                    if (name.isNotBlank() && num.isNotBlank()) {
                        results.add(ContactMatch(name, num))
                    }
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error querying contacts", e)
        }
        results.distinctBy { PhoneNumberNormalizer.toDialable(it.phoneNumber) }
    }

    private fun findWhatsAppVoipCallDataId(phoneDigits: String): Pair<Long, String>? {
        if (!hasContactsPermission() || phoneDigits.length < 7) return null
        val tail = phoneDigits.takeLast(8)
        return try {
            val uri = ContactsContract.Data.CONTENT_URI
            val projection = arrayOf(
                ContactsContract.Data._ID,
                ContactsContract.Data.MIMETYPE,
                ContactsContract.Data.DATA1
            )
            val selection = "(${ContactsContract.Data.MIMETYPE} = ? OR ${ContactsContract.Data.MIMETYPE} = ?)"
            val args = arrayOf(
                "vnd.android.cursor.item/vnd.com.whatsapp.voip.call",
                "vnd.android.cursor.item/vnd.com.whatsapp.video.call"
            )
            context.contentResolver.query(uri, projection, selection, args, null)?.use { cursor ->
                val idIdx = cursor.getColumnIndex(ContactsContract.Data._ID)
                val mimeIdx = cursor.getColumnIndex(ContactsContract.Data.MIMETYPE)
                val data1Idx = cursor.getColumnIndex(ContactsContract.Data.DATA1)
                while (cursor.moveToNext()) {
                    val data1 = if (data1Idx >= 0) cursor.getString(data1Idx).orEmpty() else ""
                    if (data1.filter { it.isDigit() }.contains(tail)) {
                        val id = cursor.getLong(idIdx)
                        val mime = cursor.getString(mimeIdx)
                        return Pair(id, mime)
                    }
                }
            }
            null
        } catch (e: Exception) {
            Log.w(TAG, "WhatsApp VoIP contact lookup unavailable", e)
            null
        }
    }

    override suspend fun execute(args: Map<String, String>): ToolExecutionResult {
        val actionRaw = args["actionType"].orEmpty().trim().lowercase()
        val contactQuery = args["contact"].orEmpty().ifBlank { args["title"].orEmpty() }.trim()
        val messageBody = args["message"].orEmpty().ifBlank { args["query"].orEmpty() }.trim()
        val appNameHint = args["appName"].orEmpty().trim()

        val action = AppActionType.entries.firstOrNull { it.id == actionRaw }
            ?: inferActionType(actionRaw, appNameHint)

        return when (action) {
            AppActionType.WHATSAPP_MESSAGE -> handleWhatsAppMessage(contactQuery, messageBody)
            AppActionType.WHATSAPP_CALL -> handleWhatsAppCall(contactQuery)
            AppActionType.PHONE_CALL -> handlePhoneCall(contactQuery)
            AppActionType.SMS -> handleSms(contactQuery, messageBody)
            AppActionType.EMAIL -> handleEmail(contactQuery, messageBody)
            AppActionType.GOOGLE_SEARCH -> handleGoogleSearch(messageBody.ifBlank { contactQuery })
            AppActionType.MAPS -> handleMaps(messageBody.ifBlank { contactQuery })
            AppActionType.YOUTUBE_SEARCH -> handleYouTube(messageBody.ifBlank { contactQuery })
            AppActionType.SHARE_TEXT -> handleShareToConnectedApp(appNameHint, messageBody.ifBlank { contactQuery })
        }
    }

    private fun inferActionType(actionRaw: String, appHint: String): AppActionType {
        val combined = "$actionRaw $appHint".lowercase()
        return when {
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

    private suspend fun resolveRecipient(contactOrNumber: String): RecipientResolution {
        if (contactOrNumber.isBlank()) {
            return RecipientResolution.Missing("Please specify a contact name or phone number.")
        }
        if (PhoneNumberNormalizer.looksLikePhoneNumber(contactOrNumber)) {
            return RecipientResolution.Resolved(contactOrNumber, contactOrNumber)
        }
        if (!hasContactsPermission()) {
            return RecipientResolution.NeedsPermission(
                "Contacts permission is needed to find \"$contactOrNumber\" from your saved contacts. Grant Contacts access or enter the phone number directly."
            )
        }
        val matches = findMatchingContacts(contactOrNumber)
        return when {
            matches.isEmpty() -> RecipientResolution.NotFound(
                "Couldn't find \"$contactOrNumber\" in your saved contacts. Please check the name or provide the phone number."
            )
            matches.size == 1 -> RecipientResolution.Resolved(matches[0].displayName, matches[0].phoneNumber)
            else -> RecipientResolution.Multiple(
                "Found multiple contacts for \"$contactOrNumber\": " +
                    matches.joinToString(", ") { "${it.displayName} (${it.phoneNumber})" } +
                    ". Which one should I use?"
            )
        }
    }

    private suspend fun handleWhatsAppMessage(contact: String, message: String): ToolExecutionResult {
        return when (val res = resolveRecipient(contact)) {
            is RecipientResolution.Resolved -> {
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
                        summary = "Opened WhatsApp chat with ${res.displayName} (${res.phoneNumber})${if (message.isNotBlank()) " with your message ready to send." else "."}",
                        factualData = "WhatsApp chat intent launched for ${res.displayName} ($waDigits). Note: user taps Send inside WhatsApp."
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

    private suspend fun handleWhatsAppCall(contact: String): ToolExecutionResult {
        return when (val res = resolveRecipient(contact)) {
            is RecipientResolution.Resolved -> {
                val waDigits = PhoneNumberNormalizer.toWhatsAppDigits(res.phoneNumber)
                val voipData = findWhatsAppVoipCallDataId(waDigits)
                if (voipData != null) {
                    val (dataId, mimeType) = voipData
                    try {
                        val callIntent = Intent(Intent.ACTION_VIEW).apply {
                            setDataAndType(Uri.parse("content://com.android.contacts/data/$dataId"), mimeType)
                            setPackage("com.whatsapp")
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        }
                        if (callIntent.resolveActivity(context.packageManager) != null) {
                            context.startActivity(callIntent)
                            return ToolExecutionResult(
                                toolId = id,
                                success = true,
                                summary = "Starting WhatsApp call screen for ${res.displayName}.",
                                factualData = "Opened WhatsApp VoIP call intent for ${res.displayName}."
                            )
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
                        summary = "Opened ${res.displayName}'s WhatsApp chat — tap the Call icon inside WhatsApp to start the call.",
                        factualData = "Opened WhatsApp chat for ${res.displayName} ($waDigits) for calling."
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

    private suspend fun handlePhoneCall(contact: String): ToolExecutionResult {
        return when (val res = resolveRecipient(contact)) {
            is RecipientResolution.Resolved -> {
                val number = PhoneNumberNormalizer.toDialable(res.phoneNumber)
                return try {
                    val intent = Intent(Intent.ACTION_DIAL, Uri.parse("tel:$number")).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    context.startActivity(intent)
                    ToolExecutionResult(
                        toolId = id,
                        success = true,
                        summary = "Opened dialer for ${res.displayName} ($number). Tap Call to place the call.",
                        factualData = "Dialer opened with $number (${res.displayName})."
                    )
                } catch (e: Exception) {
                    ToolExecutionResult(toolId = id, success = false, summary = "Could not open phone dialer: ${e.localizedMessage}", errorMessage = e.localizedMessage)
                }
            }
            is RecipientResolution.Missing -> clarificationResult(res.reason)
            is RecipientResolution.NeedsPermission -> clarificationResult(res.reason)
            is RecipientResolution.NotFound -> clarificationResult(res.reason)
            is RecipientResolution.Multiple -> clarificationResult(res.reason)
        }
    }

    private suspend fun handleSms(contact: String, message: String): ToolExecutionResult {
        return when (val res = resolveRecipient(contact)) {
            is RecipientResolution.Resolved -> {
                val number = PhoneNumberNormalizer.toDialable(res.phoneNumber)
                return try {
                    val intent = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:$number")).apply {
                        putExtra("sms_body", message)
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    context.startActivity(intent)
                    ToolExecutionResult(
                        toolId = id,
                        success = true,
                        summary = "Opened SMS to ${res.displayName} ($number)${if (message.isNotBlank()) " with your message ready." else "."}",
                        factualData = "SMS composer opened for ${res.displayName} ($number)."
                    )
                } catch (e: Exception) {
                    ToolExecutionResult(toolId = id, success = false, summary = "Could not open SMS app: ${e.localizedMessage}", errorMessage = e.localizedMessage)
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

    private suspend fun handleShareToConnectedApp(appNameHint: String, text: String): ToolExecutionResult {
        if (text.isBlank()) return clarificationResult("What text would you like to send or share?")
        val connected = repository.getConnectedApps()
        val targetApp = connected.firstOrNull {
            appNameHint.isNotBlank() && (
                it.appName.contains(appNameHint, true) ||
                    (it.alias.isNotBlank() && it.alias.contains(appNameHint, true))
                )
        }
        return try {
            val sendIntent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, text)
                if (targetApp != null) setPackage(targetApp.packageName)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (targetApp != null && sendIntent.resolveActivity(context.packageManager) != null) {
                context.startActivity(sendIntent)
                ToolExecutionResult(toolId = id, success = true, summary = "Shared your message to ${targetApp.appName}.", factualData = "ACTION_SEND to ${targetApp.appName}.")
            } else {
                val chooser = Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_TEXT, text)
                }, "Send with app").apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
                context.startActivity(chooser)
                ToolExecutionResult(toolId = id, success = true, summary = "Opened share sheet to send your content to any app.", factualData = "Share sheet opened.")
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

    private sealed interface RecipientResolution {
        data class Resolved(val displayName: String, val phoneNumber: String) : RecipientResolution
        data class Missing(val reason: String) : RecipientResolution
        data class NeedsPermission(val reason: String) : RecipientResolution
        data class NotFound(val reason: String) : RecipientResolution
        data class Multiple(val reason: String) : RecipientResolution
    }
}
