package com.example.domain.engine

import com.example.tools.ContactMatch
import com.example.tools.ContactMatcher

enum class ConfirmationVerdict {
    YES,
    NO,
    UNKNOWN
}

/**
 * Pure Kotlin detector for hands-free spoken permission replies (Bangla, Banglish, and English).
 * Checks negative phrases FIRST so "কল করো না" / "don't send" never falsely trigger confirmation.
 */
object VoiceConfirmationDetector {

    private val strongNegativeContains = listOf(
        "কল করো না", "কল দিও না", "পাঠাবে না", "পাঠাবেন না", "পাঠিও না", "পাঠাইও না",
        "কোরো না", "করো না", "করিও না", "করবে না", "করবেন না",
        "দরকার নেই", "দরকার নাই", "লাগবে না", "চাই না", "বাদ দাও", "বাতিল করো", "বাতিল",
        "ক্যানসেল", "থাক লাগবে না", "পাঠাতে হবে না", "কল করতে হবে না",
        "don't send", "dont send", "don t send", "do not send",
        "don't call", "dont call", "don t call", "do not call",
        "don't", "dont", "cancel", "never mind", "nevermind", "bad dao", "batil", "dorkar nei", "dorkar nai",
        "lagbe na", "pathabe na", "pathio na", "koro na", "korbe na", "call koro na", "no thanks"
    )

    private val negativeExact = setOf(
        "no", "nope", "nah", "na", "naa", "nahi", "stop", "skip", "cancel",
        "thak", "bad", "batil", "bondho", "off", "never",
        "না", "নাহ", "নাহ্", "থাক", "বাদ", "বাতিল", "বন্ধ", "থামো", "নাই", "নেই"
    )

    private val affirmativeExact = setOf(
        "yes", "yeah", "yep", "yup", "ok", "okay", "sure", "confirm", "confirmed",
        "send", "call", "dial", "go", "proceed", "alright", "fine", "done", "do it",
        "ha", "haa", "hae", "hyan", "hye", "hm", "hmm", "hum", "ji", "jii", "jee",
        "koro", "dao", "pathao", "patiye dao", "pathiye dao", "kore dao", "call koro",
        "call dao", "send koro", "send it", "call now", "call him", "call her", "go ahead",
        "thik ache", "thik ase", "acca", "accha", "bhalo",
        "হ্যাঁ", "হ্যা", "হুম", "জি", "জ্বি", "ওকে", "ঠিক আছে", "আচ্ছা",
        "পাঠাও", "পাঠিয়ে দাও", "পাঠিয়ে দাও", "পাঠা", "কল করো", "কল দাও", "কল কর",
        "করো", "দাও", "করে দাও", "কনফার্ম", "হ্যাঁ পাঠাও", "হ্যাঁ কল করো", "হ্যাঁ দাও",
        "হ্যাঁ করো", "জি পাঠাও", "জি কল করো", "জ্বি পাঠাও", "জ্বি কল করো", "অবশ্যই"
    )

    private val affirmativeContains = listOf(
        "হ্যাঁ পাঠাও", "হ্যাঁ কল", "হ্যাঁ দাও", "হ্যাঁ করো", "হ্যাঁ পাঠিয়ে", "হ্যাঁ পাঠিয়ে",
        "পাঠিয়ে দাও", "পাঠিয়ে দাও", "কল করে দাও", "ঠিক আছে", "অবশ্যই",
        "yes please", "yes send", "yes call", "go ahead", "do it", "send it",
        "ha pathao", "ha call", "ha dao", "ha koro", "pathiye dao", "thik ache", "okay send", "ok send", "ok call", "okay call"
    )

    private val numberWords = listOf(
        1 to listOf("1", "১", "one", "first", "1st", "ek", "ekta", "prothom", "এক", "একটা", "এক নম্বর", "প্রথম", "প্রথমটা"),
        2 to listOf("2", "২", "two", "second", "2nd", "dui", "duita", "ditiyo", "দুই", "দুইটা", "দুই নম্বর", "দ্বিতীয়", "দ্বিতীয়", "দ্বিতীয়টা"),
        3 to listOf("3", "৩", "three", "third", "3rd", "tin", "tinta", "tritiyo", "তিন", "তিনটা", "তিন নম্বর", "তৃতীয়", "তৃতীয়"),
        4 to listOf("4", "৪", "four", "fourth", "4th", "char", "charta", "চার", "চারটা", "চার নম্বর", "চতুর্থ"),
        5 to listOf("5", "৫", "five", "fifth", "5th", "pach", "pachta", "পাঁচ", "পাঁচটা", "পাঁচ নম্বর", "পঞ্চম")
    )

    fun detect(rawText: String): ConfirmationVerdict {
        val cleaned = rawText.trim().lowercase()
            .replace(Regex("[.,!?।\":;]+"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
        if (cleaned.isBlank()) return ConfirmationVerdict.UNKNOWN

        // Check negative phrases first so negations never pass as YES
        if (cleaned in negativeExact) return ConfirmationVerdict.NO
        if (strongNegativeContains.any { it in cleaned }) return ConfirmationVerdict.NO

        val tokens = cleaned.split(" ")
        if (tokens.size <= 3 && tokens.any { it in setOf("no", "nope", "nah", "na", "না", "নাহ") }) {
            return ConfirmationVerdict.NO
        }

        if (cleaned in affirmativeExact) return ConfirmationVerdict.YES
        if (affirmativeContains.any { it in cleaned }) return ConfirmationVerdict.YES
        if (tokens.size <= 4 && tokens.any { it in setOf("yes", "yeah", "yep", "confirm", "হ্যাঁ", "হ্যা", "জি", "জ্বি", "ok", "okay", "ওকে") }) {
            return ConfirmationVerdict.YES
        }
        return ConfirmationVerdict.UNKNOWN
    }

    /**
     * Parses a spoken choice from a list of contact candidates ("১", "প্রথমটা", "second", or the contact's name).
     * Returns 0-based index or null if ambiguous.
     */
    fun parseChoiceIndex(rawText: String, candidates: List<ContactMatch>): Int? {
        if (candidates.isEmpty()) return null
        val cleaned = LanguageDetector.normalizeBanglaDigits(rawText.trim().lowercase())
            .replace(Regex("[.,!?।]+"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
        if (cleaned.isBlank()) return null

        val tokens = cleaned.split(" ")
        for ((number, words) in numberWords) {
            if (number > candidates.size) continue
            if (cleaned in words || words.any { w -> tokens.contains(w) }) {
                return number - 1
            }
        }

        // Fallback: phonetically match the spoken reply against the offered candidate names
        val ranked = candidates.mapIndexed { idx, c ->
            idx to ContactMatcher.scoreMatch(cleaned, c)
        }.sortedByDescending { it.second }

        val best = ranked.firstOrNull() ?: return null
        val runnerUp = ranked.getOrNull(1)?.second ?: 0f
        return if (best.second >= 0.65f && (best.second - runnerUp) >= 0.08f) best.first else null
    }
}
