package com.example.data

import android.content.Context
import android.util.Log
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit

data class VideoFeedCandidate(
    val videoId: String,
    val title: String,
    val videoUrl: String,
    val publishedDateIst: String,
    val liveStatus: String = "completed" // "completed", "live", "upcoming"
)

data class YouTubeVideoContext(
    val videoId: String,
    val watchUrl: String,
    val originalUrl: String,
    val title: String = "",
    val authorName: String = "",
    val description: String = "",
    val transcriptText: String = ""
)

data class SyncCheckSummary(
    val checkedAtIstLabel: String,
    val isAfterSevenPmIst: Boolean,
    val skippedCount: Int,
    val matchedCandidates: List<VideoFeedCandidate>,
    val statusMessageHi: String
)

object SyncAndVersionEngine {
    private const val TAG = "SyncAndVersionEngine"
    private const val NATIONAL_PLAYLIST_FEED =
        "https://www.youtube.com/feeds/videos.xml?playlist_id=PLOXTRjfQ1uOk"
    private const val USER_AGENT =
        "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"

    private val BLOCKED_KEYWORDS = listOf(
        "मैराथन", "महामैराथन", "marathon", "sunday", "रविवार",
        "साप्ताहिक", "weekly", "monthly", "revision", "live", "upcoming"
    )

    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(12, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()
    }

    private val moshi: Moshi by lazy {
        Moshi.Builder()
            .addLast(KotlinJsonAdapterFactory())
            .build()
    }

    fun isEligibleDailyClass(videoMeta: VideoFeedCandidate): Boolean {
        if (videoMeta.liveStatus == "live" || videoMeta.liveStatus == "upcoming") {
            return false
        }
        val titleLower = videoMeta.title.lowercase(Locale.ROOT)
        return BLOCKED_KEYWORDS.none { word -> titleLower.contains(word) }
    }

    fun isAfterSevenPmIst(nowMillis: Long = System.currentTimeMillis()): Boolean {
        val cal = Calendar.getInstance(TimeZone.getTimeZone("Asia/Kolkata"))
        cal.timeInMillis = nowMillis
        return cal.get(Calendar.HOUR_OF_DAY) >= 19
    }

    fun todayDateIst(nowMillis: Long = System.currentTimeMillis()): String {
        val sdf = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        sdf.timeZone = TimeZone.getTimeZone("Asia/Kolkata")
        return sdf.format(Date(nowMillis))
    }

    fun currentIstTimeLabel(nowMillis: Long = System.currentTimeMillis()): String {
        val sdf = SimpleDateFormat("hh:mm a 'IST'", Locale.US)
        sdf.timeZone = TimeZone.getTimeZone("Asia/Kolkata")
        return sdf.format(Date(nowMillis))
    }

    fun getRemainingDaysLabel(createdAtMillis: Long?, nowMillis: Long = System.currentTimeMillis()): String {
        if (createdAtMillis == null) return "5 दिन शेष"
        val elapsedDays = ((nowMillis - createdAtMillis).coerceAtLeast(0L) / (24L * 60L * 60L * 1000L)).toInt()
        val left = (5 - elapsedDays).coerceAtLeast(0)
        return if (left == 0) "आज रात डिलीट होगा" else "$left दिन शेष"
    }

    fun parseFourLineBlocks(rawText: String): List<QaItem> {
        val blocks = rawText.trim().split(Regex("\\n\\s*\\n")).filter { it.isNotBlank() }
        val now = System.currentTimeMillis()
        return blocks.mapIndexed { idx, blk ->
            val lines = blk.split("\n").map { it.trim() }.filter { it.isNotEmpty() }
            val title = lines.getOrElse(0) { "${idx + 1}. करंट अफेयर प्रश्न" }
            val question = lines.getOrElse(1) { "" }
                .replace(Regex("^प्रश्न\\s*[:：-]\\s*"), "")
                .ifBlank { title }
            val answer = lines.getOrElse(2) { "" }
                .replace(Regex("^उत्तर\\s*[:：-]\\s*"), "")
                .ifBlank { "विवरण देखें" }
            val detail = lines.drop(3).joinToString(" ")
                .replace(Regex("^विवरण\\s*[:：-]\\s*"), "")
            QaItem(
                id = "manual_${now}_${idx + 1}",
                title = title.take(300),
                question = question.take(1000),
                answer = answer.take(500),
                detail = detail.take(4000)
            )
        }
    }

    fun formatPatternText(items: List<QaItem>): String {
        return items.joinToString("\n\n") { item ->
            buildString {
                appendLine(item.title)
                appendLine("प्रश्न: ${item.question}")
                appendLine("उत्तर: ${item.answer}")
                append("विवरण: ${item.detail}")
            }
        }
    }

    fun formatFullExport(date: String, videoUrl: String, items: List<QaItem>): String {
        return "तारीख: $date\nवीडियो लिंक: $videoUrl\n\n${formatPatternText(items)}"
    }

    fun extractYouTubeVideoId(url: String): String {
        val trimmed = url.trim()
        val patterns = listOf(
            Regex("youtu\\.be/([a-zA-Z0-9_-]{6,})"),
            Regex("youtube\\.com/watch\\?.*v=([a-zA-Z0-9_-]{6,})"),
            Regex("youtube\\.com/live/([a-zA-Z0-9_-]{6,})"),
            Regex("youtube\\.com/shorts/([a-zA-Z0-9_-]{6,})"),
            Regex("youtube\\.com/embed/([a-zA-Z0-9_-]{6,})")
        )
        for (pattern in patterns) {
            val match = pattern.find(trimmed)
            if (match != null) return match.groupValues[1]
        }
        return ""
    }

    fun isYouTubeUrl(url: String): Boolean = extractYouTubeVideoId(url).isNotBlank()

    fun normalizeYouTubeWatchUrl(url: String): String {
        val videoId = extractYouTubeVideoId(url)
        return if (videoId.isNotBlank()) {
            "https://www.youtube.com/watch?v=$videoId"
        } else {
            url.trim()
        }
    }

    suspend fun fetchYouTubeVideoContext(videoUrl: String): YouTubeVideoContext =
        withContext(Dispatchers.IO) {
            val trimmed = videoUrl.trim()
            val videoId = extractYouTubeVideoId(trimmed)
            val watchUrl = normalizeYouTubeWatchUrl(trimmed)
            if (videoId.isBlank()) {
                return@withContext YouTubeVideoContext(
                    videoId = trimmed.take(64),
                    watchUrl = trimmed,
                    originalUrl = trimmed
                )
            }

            var title = ""
            var author = ""
            var description = ""
            var transcript = ""

            // 1. Fetch oEmbed for reliable title + channel name
            try {
                val encoded = URLEncoder.encode(watchUrl, "UTF-8")
                val oembedReq = Request.Builder()
                    .url("https://www.youtube.com/oembed?url=$encoded&format=json")
                    .header("User-Agent", USER_AGENT)
                    .build()
                httpClient.newCall(oembedReq).execute().use { resp ->
                    if (resp.isSuccessful) {
                        val body = resp.body?.string().orEmpty()
                        if (body.isNotBlank()) {
                            val obj = JSONObject(body)
                            title = obj.optString("title").trim()
                            author = obj.optString("author_name").trim()
                        }
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "oEmbed lookup failed for $videoId: ${e.message}")
            }

            // 2. Fetch watch page to extract shortDescription + Hindi/English captionTracks
            try {
                val pageReq = Request.Builder()
                    .url(watchUrl)
                    .header("User-Agent", USER_AGENT)
                    .header("Accept-Language", "hi-IN,hi;q=0.9,en-US;q=0.8,en;q=0.7")
                    .build()
                val html = httpClient.newCall(pageReq).execute().use { resp ->
                    if (resp.isSuccessful) resp.body?.string().orEmpty() else ""
                }

                if (html.isNotBlank()) {
                    val descMatch = Regex("\"shortDescription\":\"((?:\\\\.|[^\"\\\\])*)\"").find(html)
                    if (descMatch != null) {
                        description = unescapeJsonString(descMatch.groupValues[1]).take(4000)
                    }
                    if (title.isBlank()) {
                        val titleMatch = Regex("\"title\":\"((?:\\\\.|[^\"\\\\])*)\"").find(html)
                        if (titleMatch != null) {
                            title = unescapeJsonString(titleMatch.groupValues[1]).take(300)
                        }
                    }

                    // Locate captionTracks JSON array inside ytInitialPlayerResponse
                    val tracksMatch = Regex("\"captionTracks\":(\\[.*?\\])").find(html)
                    if (tracksMatch != null) {
                        val tracksJson = tracksMatch.groupValues[1]
                        val captionUrl = pickBestCaptionTrackUrl(tracksJson)
                        if (captionUrl.isNotBlank()) {
                            transcript = fetchAndCleanCaptionText(captionUrl).take(14000)
                        }
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Watch page / caption fetch failed for $videoId: ${e.message}")
            }

            YouTubeVideoContext(
                videoId = videoId,
                watchUrl = watchUrl,
                originalUrl = trimmed,
                title = title,
                authorName = author,
                description = description,
                transcriptText = transcript
            )
        }

    private fun pickBestCaptionTrackUrl(tracksJson: String): String {
        return try {
            val arr = JSONArray(tracksJson)
            var hiUrl = ""
            var enUrl = ""
            var fallbackUrl = ""
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                val lang = obj.optString("languageCode").lowercase(Locale.ROOT)
                val baseUrl = obj.optString("baseUrl").replace("\\u0026", "&")
                if (baseUrl.isBlank()) continue
                if (fallbackUrl.isBlank()) fallbackUrl = baseUrl
                if (lang.startsWith("hi") && hiUrl.isBlank()) {
                    hiUrl = baseUrl
                } else if (lang.startsWith("en") && enUrl.isBlank()) {
                    enUrl = baseUrl
                }
            }
            hiUrl.ifBlank { enUrl }.ifBlank { fallbackUrl }
        } catch (_: Exception) {
            ""
        }
    }

    private fun fetchAndCleanCaptionText(captionUrl: String): String {
        return try {
            val req = Request.Builder()
                .url(captionUrl)
                .header("User-Agent", USER_AGENT)
                .build()
            val xml = httpClient.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) resp.body?.string().orEmpty() else ""
            }
            if (xml.isBlank()) return ""
            val textRegex = Regex("<text[^>]*>(.*?)</text>", RegexOption.DOT_MATCHES_ALL)
            val parts = textRegex.findAll(xml).map { m ->
                decodeHtmlEntities(m.groupValues[1])
                    .replace(Regex("\\s+"), " ")
                    .trim()
            }.filter { it.isNotEmpty() }.toList()
            parts.joinToString(" ")
        } catch (_: Exception) {
            ""
        }
    }

    private fun unescapeJsonString(raw: String): String {
        return try {
            JSONObject("{\"v\":\"$raw\"}").getString("v")
        } catch (_: Exception) {
            raw.replace("\\n", "\n").replace("\\\"", "\"")
        }
    }

    private fun decodeHtmlEntities(text: String): String {
        return text
            .replace("&amp;", "&")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&apos;", "'")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&#xA;", " ")
            .replace("\n", " ")
    }

    suspend fun runSmartDailySyncCheck(
        targetDate: String,
        manual: Boolean
    ): SyncCheckSummary = withContext(Dispatchers.IO) {
        val afterSeven = isAfterSevenPmIst()
        val timeLabel = currentIstTimeLabel()
        if (!manual && !afterSeven) {
            return@withContext SyncCheckSummary(
                checkedAtIstLabel = timeLabel,
                isAfterSevenPmIst = false,
                skippedCount = 0,
                matchedCandidates = emptyList(),
                statusMessageHi = "शाम 7:00 PM IST पर ऑटो-सिंक चलेगा"
            )
        }

        var skipped = 0
        val matched = mutableListOf<VideoFeedCandidate>()

        try {
            val request = Request.Builder()
                .url(NATIONAL_PLAYLIST_FEED)
                .header("User-Agent", USER_AGENT)
                .build()
            httpClient.newCall(request).execute().use { response ->
                if (response.isSuccessful) {
                    val xml = response.body?.string().orEmpty()
                    val entryRegex = Regex("<entry>(.*?)</entry>", RegexOption.DOT_MATCHES_ALL)
                    val idRegex = Regex("<yt:videoId>(.*?)</yt:videoId>")
                    val titleRegex = Regex("<title>(.*?)</title>")
                    val publishedRegex = Regex("<published>(.*?)</published>")

                    for (match in entryRegex.findAll(xml)) {
                        val block = match.groupValues[1]
                        val vid = idRegex.find(block)?.groupValues?.get(1)?.trim().orEmpty()
                        val title = titleRegex.find(block)?.groupValues?.get(1)?.trim().orEmpty()
                        val pubRaw = publishedRegex.find(block)?.groupValues?.get(1)?.trim().orEmpty()
                        val pubDate = pubRaw.take(10)

                        if (vid.isNotBlank()) {
                            val candidate = VideoFeedCandidate(
                                videoId = vid,
                                title = title,
                                videoUrl = "https://www.youtube.com/watch?v=$vid",
                                publishedDateIst = pubDate
                            )
                            if (!isEligibleDailyClass(candidate)) {
                                skipped++
                            } else if (pubDate == targetDate) {
                                matched.add(candidate)
                            }
                        }
                    }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "YouTube RSS check skipped or offline: ${e.message}")
        }

        val message = if (matched.isNotEmpty()) {
            "शाम 7:00 PM ऑटो-सिंक: $targetDate की ${matched.size} क्लास मिली ($skipped स्किप)"
        } else {
            "शाम 7:00 PM ऑटो-सिंक जांचा गया (सख्त तारीख मिलान सक्रिय)"
        }

        SyncCheckSummary(
            checkedAtIstLabel = timeLabel,
            isAfterSevenPmIst = afterSeven,
            skippedCount = skipped,
            matchedCandidates = matched,
            statusMessageHi = message
        )
    }

    fun loadBundledVersionConfig(context: Context): VersionConfig {
        return try {
            val json = context.assets.open("version.json").bufferedReader().use { it.readText() }
            moshi.adapter(VersionConfig::class.java).fromJson(json) ?: VersionConfig()
        } catch (e: Exception) {
            Log.w(TAG, "Failed to parse version.json: ${e.message}")
            VersionConfig()
        }
    }
}
