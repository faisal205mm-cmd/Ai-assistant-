package com.example.tools

import kotlin.math.max
import kotlin.math.min

data class ContactMatch(
    val displayName: String,
    val phoneNumber: String,
    val hasWhatsApp: Boolean = false
)

data class ScoredContactMatch(
    val contact: ContactMatch,
    val score: Float
)

/**
 * Pure Kotlin Bangla / Banglish / English phonetic contact matcher.
 * Enables matching saved WhatsApp and Phone contacts even when:
 * - User speaks Bangla script ("রহিম ভাই") and contact is saved in English ("Rahim Vai"), or vice versa
 * - Speech-to-text makes spelling errors ("Kareem" vs "Karim", "Rofik" vs "Rafiq", "Ashiq" vs "Ashik")
 * - User says a partial name or family alias ("আম্মু" -> "Mom" / "Ammu", "আব্বু" -> "Dad" / "Abbu")
 */
object ContactMatcher {

    private val banglaConsonants = mapOf(
        'ক' to "k", 'খ' to "kh", 'গ' to "g", 'ঘ' to "gh", 'ঙ' to "ng",
        'চ' to "ch", 'ছ' to "ch", 'জ' to "j", 'ঝ' to "jh", 'ঞ' to "n",
        'ট' to "t", 'ঠ' to "th", 'ড' to "d", 'ঢ' to "dh", 'ণ' to "n",
        'ত' to "t", 'থ' to "th", 'দ' to "d", 'ধ' to "dh", 'ন' to "n",
        'প' to "p", 'ফ' to "f", 'ব' to "b", 'ভ' to "bh", 'ম' to "m",
        'য' to "j", 'র' to "r", 'ল' to "l", 'শ' to "sh", 'ষ' to "sh",
        'স' to "s", 'হ' to "h",
        'ড়' to "r", 'ঢ়' to "rh", 'য়' to "y", 'ৎ' to "t",
        'ং' to "ng", 'ঃ' to "h", 'ঁ' to ""
    )

    private val banglaIndependentVowels = mapOf(
        'অ' to "o", 'আ' to "a", 'ই' to "i", 'ঈ' to "i",
        'উ' to "u", 'ঊ' to "u", 'ঋ' to "ri", 'এ' to "e",
        'ঐ' to "oi", 'ও' to "o", 'ঔ' to "ou"
    )

    private val banglaVowelSigns = mapOf(
        'া' to "a", 'ি' to "i", 'ী' to "i",
        'ু' to "u", 'ূ' to "u", 'ৃ' to "ri", 'ে' to "e",
        'ৈ' to "oi", 'ো' to "o", 'ৌ' to "ou"
    )

    private val familyAliasGroups: List<Set<String>> = listOf(
        setOf("abbu", "abba", "aba", "baba", "dad", "daddy", "father", "papa", "abbujan"),
        setOf("ammu", "amma", "ama", "ma", "maa", "mom", "mommy", "mother", "mummy", "ammujan"),
        setOf("vai", "bhai", "vaiya", "bhaiya", "vaija", "bhaia", "bro", "brother", "dada", "dadaa"),
        setOf("apu", "apa", "apoo", "didi", "sis", "sister"),
        setOf("mama", "mamma", "mamu"),
        setOf("mami", "mamoni"),
        setOf("chacha", "caca", "kaka", "uncle"),
        setOf("chachi", "kaki", "aunty", "aunt", "khala", "fufu", "fupi"),
        setOf("nana", "nanu", "dadu", "dada"),
        setOf("nani", "dadi"),
        setOf("bou", "bow", "wife", "hubby", "husband", "bor")
    )

    private val honorificNoiseTokens = setOf("md", "mr", "mrs", "ms", "dr", "engr", "sk", "mohammad", "mohammed", "muhammad")

    fun transliterateBanglaToLatin(input: String): String {
        val sb = StringBuilder(input.length * 2)
        var i = 0
        while (i < input.length) {
            val ch = input[i]
            val next = input.getOrNull(i + 1)
            when {
                ch in banglaConsonants -> {
                    val hasNukta = next == '\u09BC'
                    val mapped = if (hasNukta) {
                        when (ch) {
                            'ড' -> "r"
                            'ঢ' -> "rh"
                            'য' -> "y"
                            else -> banglaConsonants[ch]
                        }
                    } else {
                        banglaConsonants[ch]
                    }
                    sb.append(mapped)
                    if (hasNukta) i += 1
                    val after = input.getOrNull(i + 1)
                    when {
                        after == '্' -> i += 1 // halant suppresses inherent vowel
                        after != null && after in banglaVowelSigns -> {
                            sb.append(banglaVowelSigns[after])
                            i += 1
                        }
                        else -> {
                            // Add inherent vowel only if another letter follows in the same word
                            if (after != null && after != ' ' && after != '-' && after != '.') {
                                sb.append('o')
                            }
                        }
                    }
                }
                ch in banglaIndependentVowels -> sb.append(banglaIndependentVowels[ch])
                ch in banglaVowelSigns -> sb.append(banglaVowelSigns[ch])
                ch == '্' -> Unit
                ch in '০'..'৯' -> sb.append(('0'.code + (ch.code - '০'.code)).toChar())
                else -> sb.append(ch)
            }
            i += 1
        }
        return sb.toString()
    }

    fun normalizePhonetic(raw: String): String {
        val latin = transliterateBanglaToLatin(raw.lowercase())
            .replace(Regex("[^a-z0-9\\s]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
        if (latin.isBlank()) return ""

        val tokens = latin.split(" ").map { token ->
            var t = token
            t = t.replace("bhai", "vai")
                .replace("bh", "v")
                .replace("ph", "f")
                .replace("sh", "s")
                .replace("kh", "k")
                .replace("gh", "g")
                .replace("th", "t")
                .replace("dh", "d")
                .replace("jh", "j")
                .replace("ch", "c")
                .replace("ck", "k")
                .replace("qu", "k")
                .replace("q", "k")
                .replace("w", "v")
                .replace("z", "j")
                .replace("ee", "i")
                .replace("oo", "u")
                .replace("aa", "a")
                .replace("y", "i")
            collapseRepeats(t)
        }
        return tokens.joinToString(" ")
    }

    fun toConsonantSkeleton(raw: String): String {
        val norm = normalizePhonetic(raw)
        if (norm.isBlank()) return ""
        return norm.split(" ").joinToString(" ") { tok ->
            if (tok.length <= 2) {
                tok
            } else {
                val stripped = tok.filter { it !in "aeiou" }
                collapseRepeats(stripped.ifBlank { tok })
            }
        }
    }

    private fun collapseRepeats(s: String): String {
        if (s.length <= 1) return s
        val sb = StringBuilder(s.length)
        var prev = '\u0000'
        for (c in s) {
            if (c != prev) {
                sb.append(c)
                prev = c
            }
        }
        return sb.toString()
    }

    private fun areFamilyAliases(a: String, b: String): Boolean {
        if (a.isBlank() || b.isBlank()) return false
        val normA = transliterateBanglaToLatin(a.lowercase()).replace(Regex("[^a-z]"), "")
        val normB = transliterateBanglaToLatin(b.lowercase()).replace(Regex("[^a-z]"), "")
        val phA = normalizePhonetic(a).replace(" ", "")
        val phB = normalizePhonetic(b).replace(" ", "")
        return familyAliasGroups.any { group ->
            val aHit = normA in group || phA in group || group.any { normalizePhonetic(it) == phA }
            val bHit = normB in group || phB in group || group.any { normalizePhonetic(it) == phB }
            aHit && bHit
        }
    }

    fun scoreMatch(
        query: String,
        contact: ContactMatch,
        preferWhatsApp: Boolean = false
    ): Float {
        val qRaw = query.trim().lowercase()
        val cRaw = contact.displayName.trim().lowercase()
        if (qRaw.isBlank() || cRaw.isBlank()) return 0f

        var best = 0f
        if (qRaw == cRaw) best = 1.0f
        else if (cRaw.startsWith(qRaw) && qRaw.length >= 2) best = 0.94f
        else if (cRaw.contains(qRaw) && qRaw.length >= 3) best = 0.90f

        val qNorm = normalizePhonetic(qRaw)
        val cNorm = normalizePhonetic(cRaw)
        if (qNorm.isNotBlank() && cNorm.isNotBlank()) {
            if (qNorm == cNorm) best = max(best, 0.96f)
            else if (cNorm.startsWith(qNorm) && qNorm.length >= 2) best = max(best, 0.91f)
            else if (cNorm.contains(qNorm) && qNorm.length >= 3) best = max(best, 0.87f)
        }

        val qTokens = qNorm.split(" ").filter { it.isNotBlank() && it !in honorificNoiseTokens }
        val cTokens = cNorm.split(" ").filter { it.isNotBlank() && it !in honorificNoiseTokens }
        val qSkelTokens = toConsonantSkeleton(qRaw).split(" ").filter { it.isNotBlank() }
        val cSkelTokens = toConsonantSkeleton(cRaw).split(" ").filter { it.isNotBlank() }

        if (qTokens.isNotEmpty() && cTokens.isNotEmpty()) {
            var matchedQueryTokens = 0f
            for (qi in qTokens.indices) {
                val qt = qTokens[qi]
                val qs = qSkelTokens.getOrElse(qi) { qt }
                var tokenBest = 0f
                for (ci in cTokens.indices) {
                    val ct = cTokens[ci]
                    val cs = cSkelTokens.getOrElse(ci) { ct }
                    val score = when {
                        qt == ct -> 1.0f
                        areFamilyAliases(qt, ct) -> 0.93f
                        qs.length >= 2 && qs == cs -> 0.89f
                        ct.startsWith(qt) && qt.length >= 3 -> 0.86f
                        qt.startsWith(ct) && ct.length >= 3 -> 0.82f
                        else -> {
                            val levPhon = normalizedSimilarity(qt, ct)
                            val levSkel = if (qs.length >= 2 && cs.length >= 2) normalizedSimilarity(qs, cs) else 0f
                            max(levPhon, levSkel * 0.95f)
                        }
                    }
                    if (score > tokenBest) tokenBest = score
                }
                if (tokenBest >= 0.62f) {
                    matchedQueryTokens += tokenBest
                }
            }
            val coverage = matchedQueryTokens / qTokens.size.toFloat()
            if (coverage > 0f) {
                val candidateScore = when {
                    qTokens.size == 1 && cTokens.size == 1 -> coverage * 0.95f
                    qTokens.size == 1 -> coverage * 0.89f
                    else -> coverage * 0.94f
                }
                best = max(best, candidateScore)
            }
        }

        // Full-string phonetic fuzzy fallback (handles missing spaces: "RahimVai" vs "Rahim Vai")
        val qCompact = qNorm.replace(" ", "")
        val cCompact = cNorm.replace(" ", "")
        if (qCompact.length >= 3 && cCompact.length >= 3) {
            best = max(best, normalizedSimilarity(qCompact, cCompact) * 0.90f)
        }

        val waBoost = if (preferWhatsApp && contact.hasWhatsApp && best >= 0.58f) 0.03f else 0f
        return (best + waBoost).coerceAtMost(1.0f)
    }

    fun rankMatches(
        query: String,
        contacts: List<ContactMatch>,
        preferWhatsApp: Boolean = false,
        minScore: Float = 0.58f,
        maxResults: Int = 5
    ): List<ScoredContactMatch> {
        if (query.isBlank() || contacts.isEmpty()) return emptyList()
        return contacts
            .map { ScoredContactMatch(it, scoreMatch(query, it, preferWhatsApp)) }
            .filter { it.score >= minScore }
            .sortedWith(
                compareByDescending<ScoredContactMatch> { it.score }
                    .thenByDescending { preferWhatsApp && it.contact.hasWhatsApp }
                    .thenBy { it.contact.displayName.length }
            )
            .distinctBy { PhoneNumberNormalizer.toDialable(it.contact.phoneNumber).ifBlank { it.contact.displayName.lowercase() } }
            .take(maxResults)
    }

    /**
     * Returns the single winner when the top match is unambiguously ahead of #2,
     * avoiding unnecessary disambiguation prompts.
     */
    fun pickUnambiguousWinner(ranked: List<ScoredContactMatch>): ScoredContactMatch? {
        if (ranked.isEmpty()) return null
        if (ranked.size == 1) return ranked.first()
        val first = ranked[0]
        val second = ranked[1]
        return if (first.score >= 0.85f && (first.score - second.score) >= 0.14f) first else null
    }

    /**
     * Checks whether a speech-recognition hypothesis contains a strong match for any saved contact name.
     * Used by SpeechMatchSelector to pick the right N-best STT hypothesis!
     */
    fun bestContactHitInUtterance(utterance: String, contactNames: List<String>): Float {
        if (utterance.isBlank() || contactNames.isEmpty()) return 0f
        val uttLower = utterance.trim().lowercase()
        val uttNorm = normalizePhonetic(uttLower)
        val words = utterance.trim().split(Regex("\\s+")).filter { it.length >= 2 }
        if (words.isEmpty()) return 0f
        var best = 0f
        for (name in contactNames) {
            val nameLower = name.trim().lowercase()
            if (nameLower.length >= 3 && uttLower.contains(nameLower)) {
                return 0.99f
            }
            val nameNorm = normalizePhonetic(nameLower)
            if (nameNorm.length >= 3 && uttNorm.contains(nameNorm)) {
                best = max(best, 0.93f)
                continue
            }
            val contact = ContactMatch(name, "")
            val fullScore = scoreMatch(utterance, contact)
            if (fullScore > best) best = fullScore
            for (w in words) {
                val s = scoreMatch(w, contact) * 0.90f
                if (s > best) best = s
            }
        }
        return best
    }

    private fun normalizedSimilarity(a: String, b: String): Float {
        if (a == b) return 1f
        val maxLen = max(a.length, b.length)
        if (maxLen == 0) return 0f
        val dist = levenshtein(a, b)
        return (1f - dist.toFloat() / maxLen.toFloat()).coerceIn(0f, 1f)
    }

    private fun levenshtein(a: String, b: String): Int {
        if (a.isEmpty()) return b.length
        if (b.isEmpty()) return a.length
        val prev = IntArray(b.length + 1) { it }
        val curr = IntArray(b.length + 1)
        for (i in 1..a.length) {
            curr[0] = i
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                curr[j] = min(min(curr[j - 1] + 1, prev[j] + 1), prev[j - 1] + cost)
            }
            System.arraycopy(curr, 0, prev, 0, prev.size)
        }
        return prev[b.length]
    }
}
