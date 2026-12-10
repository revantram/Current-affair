package com.example.data

import android.content.Context
import android.util.Log
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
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

    private val BLOCKED_KEYWORDS = listOf(
        "मैराथन", "महामैराथन", "marathon", "sunday", "रविवार",
        "साप्ताहिक", "weekly", "monthly", "revision", "live", "upcoming"
    )

    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(8, TimeUnit.SECONDS)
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
        val patterns = listOf(
            Regex("youtu\\.be/([a-zA-Z0-9_-]{6,})"),
            Regex("youtube\\.com/watch\\?.*v=([a-zA-Z0-9_-]{6,})"),
            Regex("youtube\\.com/live/([a-zA-Z0-9_-]{6,})"),
            Regex("youtube\\.com/shorts/([a-zA-Z0-9_-]{6,})")
        )
        for (pattern in patterns) {
            val match = pattern.find(url)
            if (match != null) return match.groupValues[1]
        }
        return url.take(64)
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
            val request = Request.Builder().url(NATIONAL_PLAYLIST_FEED).build()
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
