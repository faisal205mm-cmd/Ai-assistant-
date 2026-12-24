package com.example.tools

import com.example.domain.model.SourceLink
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

data class YouTubeVideoCandidate(
    val videoId: String,
    val title: String,
    val channel: String,
    val viewCountText: String,
    val viewCountNumeric: Long,
    val durationText: String,
    val publishedText: String,
    val url: String = "https://www.youtube.com/watch?v=$videoId"
)

/**
 * Real YouTube public search parser & ranker (zero API key required).
 * Parses YouTube's embedded `ytInitialData` JSON payload and transparently scores
 * candidates by query relevance, view count, and usable duration to recommend the best video.
 */
object YouTubeResultParser {

    private val initialDataRegex = Regex(
        "var\\s+ytInitialData\\s*=\\s*(\\{.+?\\})\\s*;</script>",
        setOf(RegexOption.DOT_MATCHES_ALL)
    )
    private val altInitialDataRegex = Regex(
        "ytInitialData\"?\\s*[:=]\\s*(\\{.+?\\})\\s*;</script>",
        setOf(RegexOption.DOT_MATCHES_ALL)
    )
    private val youtubeUrlRegex = Regex(
        "(https?://(?:www\\.|m\\.)?(?:youtube\\.com/watch\\?v=[\\w-]+|youtu\\.be/[\\w-]+|youtube\\.com/shorts/[\\w-]+)[^\\s]*)",
        RegexOption.IGNORE_CASE
    )
    private val anyUrlRegex = Regex("(https?://\\S+)", RegexOption.IGNORE_CASE)

    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(12, TimeUnit.SECONDS)
            .build()
    }

    fun extractFirstUrl(text: String): String? {
        return youtubeUrlRegex.find(text)?.groupValues?.get(1)
            ?: anyUrlRegex.find(text)?.groupValues?.get(1)
    }

    fun searchLive(query: String, limit: Int = 6): List<YouTubeVideoCandidate> {
        val clean = query.trim()
        if (clean.isBlank()) return emptyList()
        val encoded = URLEncoder.encode(clean, "UTF-8")
        val req = Request.Builder()
            .url("https://www.youtube.com/results?search_query=$encoded&hl=en")
            .header(
                "User-Agent",
                "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"
            )
            .header("Accept-Language", "en-US,en;q=0.9,bn;q=0.8")
            .build()

        return try {
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return emptyList()
                val html = resp.body?.string().orEmpty()
                parseFromHtml(html, limit)
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun parseFromHtml(html: String, limit: Int = 6): List<YouTubeVideoCandidate> {
        if (html.isBlank()) return emptyList()
        val jsonStr = initialDataRegex.find(html)?.groupValues?.get(1)
            ?: altInitialDataRegex.find(html)?.groupValues?.get(1)
            ?: return emptyList()
        return parseInitialDataJson(jsonStr, limit)
    }

    fun parseInitialDataJson(jsonStr: String, limit: Int = 6): List<YouTubeVideoCandidate> {
        return try {
            val root = JSONObject(jsonStr)
            val collected = mutableListOf<YouTubeVideoCandidate>()
            walkForVideoRenderers(root, collected, limit * 2)
            collected.distinctBy { it.videoId }.take(limit)
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun walkForVideoRenderers(node: Any?, out: MutableList<YouTubeVideoCandidate>, maxCollect: Int) {
        if (out.size >= maxCollect || node == null) return
        when (node) {
            is JSONObject -> {
                if (node.has("videoRenderer")) {
                    parseVideoRenderer(node.optJSONObject("videoRenderer"))?.let { out.add(it) }
                }
                if (node.has("videoWithContextRenderer")) {
                    parseVideoRenderer(node.optJSONObject("videoWithContextRenderer"))?.let { out.add(it) }
                }
                val keys = node.keys()
                while (keys.hasNext() && out.size < maxCollect) {
                    val key = keys.next()
                    walkForVideoRenderers(node.opt(key), out, maxCollect)
                }
            }
            is JSONArray -> {
                for (i in 0 until node.length()) {
                    if (out.size >= maxCollect) break
                    walkForVideoRenderers(node.opt(i), out, maxCollect)
                }
            }
        }
    }

    private fun parseVideoRenderer(vr: JSONObject?): YouTubeVideoCandidate? {
        vr ?: return null
        val videoId = vr.optString("videoId").trim()
        if (videoId.length < 6) return null

        val title = readTextObject(vr.optJSONObject("title"))
        if (title.isBlank()) return null

        val channel = readTextObject(vr.optJSONObject("ownerText"))
            .ifBlank { readTextObject(vr.optJSONObject("shortBylineText")) }
            .ifBlank { readTextObject(vr.optJSONObject("longBylineText")) }
            .ifBlank { "YouTube Channel" }

        val viewCountText = readTextObject(vr.optJSONObject("viewCountText"))
            .ifBlank { readTextObject(vr.optJSONObject("shortViewCountText")) }

        val durationText = readTextObject(vr.optJSONObject("lengthText"))
            .ifBlank { "Video" }

        val publishedText = readTextObject(vr.optJSONObject("publishedTimeText"))

        return YouTubeVideoCandidate(
            videoId = videoId,
            title = title,
            channel = channel,
            viewCountText = viewCountText,
            viewCountNumeric = parseViewCount(viewCountText),
            durationText = durationText,
            publishedText = publishedText
        )
    }

    private fun readTextObject(obj: JSONObject?): String {
        obj ?: return ""
        val simple = obj.optString("simpleText").trim()
        if (simple.isNotBlank()) return simple
        val runs = obj.optJSONArray("runs") ?: return ""
        val sb = StringBuilder()
        for (i in 0 until runs.length()) {
            sb.append(runs.optJSONObject(i)?.optString("text").orEmpty())
        }
        return sb.toString().trim()
    }

    fun parseViewCount(raw: String): Long {
        if (raw.isBlank()) return 0L
        val normalized = raw
            .lowercase()
            .replace(",", "")
            .replace("views", "")
            .replace("view", "")
            .trim()
        val match = Regex("(\\d+(?:\\.\\d+)?)\\s*([kmb])?").find(normalized) ?: return 0L
        val value = match.groupValues[1].toDoubleOrNull() ?: return 0L
        val mult = when (match.groupValues[2]) {
            "k" -> 1_000.0
            "m" -> 1_000_000.0
            "b" -> 1_000_000_000.0
            else -> 1.0
        }
        return (value * mult).toLong()
    }

    /**
     * Ranks videos transparently by keyword overlap + log-scaled view count
     * (so a highly relevant tutorial with 200K views beats an unrelated viral clip).
     */
    fun rankBestVideos(query: String, candidates: List<YouTubeVideoCandidate>): List<YouTubeVideoCandidate> {
        if (candidates.size <= 1) return candidates
        val terms = query.lowercase()
            .split(Regex("[\\s,?!।]+"))
            .filter { it.length >= 2 }
            .toSet()

        return candidates.sortedByDescending { v ->
            val titleLower = v.title.lowercase()
            val matchedTerms = if (terms.isEmpty()) 0 else terms.count { it in titleLower }
            val relevanceScore = if (terms.isEmpty()) 0.0 else (matchedTerms.toDouble() / terms.size) * 60.0
            val viewScore = if (v.viewCountNumeric > 0) {
                kotlin.math.log10(v.viewCountNumeric.toDouble().coerceAtLeast(1.0)) * 8.0
            } else 0.0
            val durationBonus = if (v.durationText.contains(":")) 6.0 else 0.0
            relevanceScore + viewScore + durationBonus
        }
    }

    fun toSourceLinks(videos: List<YouTubeVideoCandidate>): List<SourceLink> = videos.mapIndexed { idx, v ->
        val badge = if (idx == 0) "Best Pick · " else ""
        val meta = listOfNotNull(
            v.channel.takeIf { it.isNotBlank() },
            v.viewCountText.takeIf { it.isNotBlank() },
            v.durationText.takeIf { it.isNotBlank() && it != "Video" }
        ).joinToString(" · ")
        SourceLink(
            title = "$badge${v.title}",
            url = v.url,
            snippet = meta
        )
    }
}
