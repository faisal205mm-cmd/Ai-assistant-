package com.example.domain.engine

/**
 * Pure Kotlin speech pre-processor and STT candidate selector.
 * Makes Android TextToSpeech sound natural in both Bangla and English by:
 * - Removing code blocks, raw markdown links/formatting, URLs, and emojis
 * - Expanding common units & currency symbols naturally (৳, %, °C, &, km, kg)
 * - Splitting long replies on sentence/clause/word boundaries (never mid-word)
 * - Selecting the best SpeechRecognizer hypothesis across top N candidates
 */
object SpeechTextProcessor {

    private val fencedCodeRegex = Regex("```[\\s\\S]*?```")
    private val inlineCodeRegex = Regex("`([^`]+)`")
    private val markdownLinkRegex = Regex("\\[([^\\]]+)]\\([^)]+\\)")
    private val urlRegex = Regex("https?://\\S+")
    private val markdownDecorRegex = Regex("[*_#>~]+")
    private val bulletLineRegex = Regex("(?m)^\\s*(?:[•▪▸◦\\-*]|\\d+[.)])\\s+")
    private val whitespaceRegex = Regex("\\s+")
    private val repeatedPunctRegex = Regex("([.!?।,])\\1+")

    private fun stripEmojis(input: String): String {
        val sb = StringBuilder(input.length)
        var i = 0
        while (i < input.length) {
            val cp = Character.codePointAt(input, i)
            val isEmoji = cp in 0x1F000..0x1FAFF ||
                cp in 0x2600..0x27BF ||
                cp in 0x2300..0x23FF ||
                cp in 0x2B50..0x2B55 ||
                cp == 0x200D ||
                cp == 0xFE0F
            if (!isEmoji) {
                sb.appendCodePoint(cp)
            }
            i += Character.charCount(cp)
        }
        return sb.toString()
    }

    fun cleanForSpeech(raw: String, preferBangla: Boolean = false): String {
        if (raw.isBlank()) return ""
        val hasBangla = preferBangla || raw.any { it in '\u0980'..'\u09FF' }
        val codeNotice = if (hasBangla) " কোড অংশটি স্ক্রিনে দেখুন। " else " See the code on screen. "

        var text = raw
            .replace(fencedCodeRegex, codeNotice)
            .replace(markdownLinkRegex, "$1")
            .replace(urlRegex, "")
            .replace(inlineCodeRegex, "$1")
            .replace(bulletLineRegex, ". ")
            .replace(markdownDecorRegex, "")
            .let(::stripEmojis)

        // Natural bilingual symbol & unit expansion
        text = if (hasBangla) {
            text
                .replace("৳", "টাকা ")
                .replace("°C", " ডিগ্রি সেলসিয়াস")
                .replace("°F", " ডিগ্রি ফারেনহাইট")
                .replace(Regex("(\\d)\\s*%"), "$1 শতাংশ")
                .replace("%", " শতাংশ ")
                .replace("&", " এবং ")
                .replace(Regex("\\bBDT\\b", RegexOption.IGNORE_CASE), "টাকা")
                .replace(Regex("\\bTk\\.?\\b", RegexOption.IGNORE_CASE), "টাকা")
                .replace(Regex("(\\d)\\s*km\\b", RegexOption.IGNORE_CASE), "$1 কিলোমিটার")
                .replace(Regex("(\\d)\\s*kg\\b", RegexOption.IGNORE_CASE), "$1 কেজি")
        } else {
            text
                .replace("৳", "taka ")
                .replace("$", "dollars ")
                .replace("°C", " degrees Celsius")
                .replace("°F", " degrees Fahrenheit")
                .replace(Regex("(\\d)\\s*%"), "$1 percent")
                .replace("%", " percent ")
                .replace("&", " and ")
                .replace(Regex("\\bBDT\\b", RegexOption.IGNORE_CASE), "taka")
                .replace(Regex("(\\d)\\s*km\\b", RegexOption.IGNORE_CASE), "$1 kilometers")
                .replace(Regex("(\\d)\\s*kg\\b", RegexOption.IGNORE_CASE), "$1 kilograms")
        }

        return text
            .replace(Regex("[—–]"), ", ")
            .replace(Regex("\\n+"), ". ")
            .replace(Regex("[()\\[\\]{}]"), " ")
            .replace(repeatedPunctRegex, "$1")
            .replace(Regex("^\\s*[.,;]+\\s*"), "")
            .replace(whitespaceRegex, " ")
            .trim()
    }

    /**
     * Splits text into natural spoken chunks no longer than [maxLen] characters
     * without ever cutting inside a word.
     */
    fun splitIntoChunks(text: String, maxLen: Int = 260): List<String> {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return emptyList()
        if (trimmed.length <= maxLen) return listOf(trimmed)

        val sentences = trimmed.split(Regex("(?<=[.!?।])\\s+"))
        val chunks = mutableListOf<String>()
        val current = StringBuilder()

        fun flush() {
            val s = current.toString().trim()
            if (s.isNotEmpty()) chunks.add(s)
            current.setLength(0)
        }

        for (sentence in sentences) {
            val s = sentence.trim()
            if (s.isEmpty()) continue
            if (s.length <= maxLen) {
                if (current.isNotEmpty() && current.length + 1 + s.length > maxLen) {
                    flush()
                }
                if (current.isNotEmpty()) current.append(' ')
                current.append(s)
            } else {
                flush()
                // Split long sentence at clause punctuation first, then safe word boundaries
                val clauses = s.split(Regex("(?<=[,;:])\\s+"))
                for (clause in clauses) {
                    val c = clause.trim()
                    if (c.isEmpty()) continue
                    if (c.length <= maxLen) {
                        if (current.isNotEmpty() && current.length + 1 + c.length > maxLen) {
                            flush()
                        }
                        if (current.isNotEmpty()) current.append(' ')
                        current.append(c)
                    } else {
                        flush()
                        val words = c.split(' ')
                        for (w in words) {
                            if (w.isEmpty()) continue
                            if (current.isNotEmpty() && current.length + 1 + w.length > maxLen) {
                                flush()
                            }
                            if (current.isNotEmpty()) current.append(' ')
                            current.append(w)
                        }
                    }
                }
            }
        }
        flush()
        return chunks
    }
}

/**
 * Picks the strongest transcript from Android SpeechRecognizer's N-best hypotheses.
 * When #1 is slightly misheard but #2/#3 cleanly matches a stop command, device action,
 * or saved WhatsApp/Phone contact name (and has acceptable confidence), that match wins.
 */
object SpeechMatchSelector {
    fun pickBest(
        matches: List<String>,
        confidenceScores: FloatArray? = null,
        contactNames: List<String> = emptyList()
    ): String {
        val cleaned = matches
            .mapIndexed { idx, raw ->
                Triple(
                    idx,
                    raw.trim(),
                    if (confidenceScores != null && idx < confidenceScores.size) confidenceScores[idx] else -1f
                )
            }
            .filter { it.second.isNotEmpty() }

        if (cleaned.isEmpty()) return ""
        val top = cleaned.first()
        val topConfidence = top.third
        val topIsCommand = VoiceStopCommandDetector.isStopCommand(top.second) ||
            VoiceCommandRouter.parse(top.second) != null
        val topContactScore = if (contactNames.isNotEmpty()) {
            com.example.tools.ContactMatcher.bestContactHitInUtterance(top.second, contactNames)
        } else 0f

        // If #1 is already a valid stop phrase or clear command with strong contact match, keep it
        if (topIsCommand && (contactNames.isEmpty() || topContactScore >= 0.88f)) {
            return top.second
        }

        // Check runner-up candidates (up to index 4) for a confident command or stronger saved-contact match
        for (candidate in cleaned.drop(1).take(4)) {
            val confidenceOk = candidate.third < 0f ||
                topConfidence < 0f ||
                candidate.third >= 0.50f ||
                (topConfidence - candidate.third) <= 0.30f
            if (!confidenceOk) continue

            val candIsCommand = VoiceStopCommandDetector.isStopCommand(candidate.second) ||
                VoiceCommandRouter.parse(candidate.second) != null
            val candContactScore = if (contactNames.isNotEmpty()) {
                com.example.tools.ContactMatcher.bestContactHitInUtterance(candidate.second, contactNames)
            } else 0f

            if (!topIsCommand && candIsCommand) {
                return candidate.second
            }
            if (candContactScore >= 0.84f && candContactScore > topContactScore + 0.03f) {
                return candidate.second
            }
        }

        if (topIsCommand) return top.second

        // Otherwise pick highest confidence if scores are valid and meaningfully higher than #1
        val bestScored = cleaned.filter { it.third >= 0f }.maxByOrNull { it.third }
        if (bestScored != null && topConfidence >= 0f && bestScored.third > topConfidence + 0.05f) {
            return bestScored.second
        }

        return top.second
    }
}
