package com.example.data

import android.content.Context
import android.util.Log
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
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
    val transcriptText: String = "",
    val isLiveNow: Boolean = false,
    val isUpcoming: Boolean = false,
    val broadcastDateIst: String = ""
)

data class SyncCheckSummary(
    val category: CurrentAffairCategory,
    val targetDate: String,
    val checkedAtIstLabel: String,
    val isAfterScheduledTimeIst: Boolean,
    val skippedCount: Int,
    val matchedCandidates: List<VideoFeedCandidate>,
    val statusMessageHi: String
)

object SyncAndVersionEngine {
    private const val TAG = "SyncAndVersionEngine"
    private const val DESKTOP_USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/128.0.0.0 Safari/537.36"

    // Strictly skip Shorts and non-class promotional videos while ALLOWING regular daily classes
    // as well as Sunday / Weekly / Revision / Maha-Revision Current Affairs classes.
    private val BLOCKED_KEYWORDS = listOf(
        "#shorts", "shorts", "short video", "promo", "trailer", "teaser",
        "batch launch", "new batch announcement", "course launch", "offer alert"
    )

    private val REVISION_CLASS_KEYWORDS = listOf(
        "रिवीजन", "महारिवीजन", "महा रिवीजन", "रिवीज़न", "महारिवीज़न",
        "revision", "maharevision", "maha revision",
        "साप्ताहिक", "weekly", "रविवार", "sunday",
        "मैराथन", "महामैराथन", "marathon", "maha marathon",
        "मासिक", "monthly", "अर्धवार्षिक", "half yearly",
        "वार्षिक", "yearly", "महामुकाबला", "ब्रह्मास्त्र", "brahmastra",
        "top 50", "top 100", "top 200", "one shot", "वन शॉट",
        "संपूर्ण माह", "संपूर्ण सप्ताह", "complete week", "complete month"
    )

    fun isRevisionOrMahaRevisionClass(title: String): Boolean {
        if (title.isBlank()) return false
        val lower = title.lowercase(Locale.ROOT)
        return REVISION_CLASS_KEYWORDS.any { keyword -> keyword in lower }
    }

    private val NATIONAL_CA_KEYWORDS = listOf(
        "current affairs", "current affair", "करंट अफेयर", "करेंट अफेयर",
        "करंट अफेयर्स", "करेंट अफेयर्स", "फूल पत्ती", "phool patti",
        "कुमार गौरव", "kumar gaurav", "daily current", "दैनिक करंट", "ca class"
    )

    private val RAJASTHAN_CA_KEYWORDS = listOf(
        "current affairs", "current affair", "करंट अफेयर", "करेंट अफेयर",
        "करंट अफेयर्स", "करेंट अफेयर्स", "राजस्थान करंट", "rajasthan current",
        "daily current", "दैनिक करंट"
    )

    private val MONTH_MAP: Map<String, Int> = mapOf(
        "jan" to 1, "january" to 1, "जनवरी" to 1,
        "feb" to 2, "february" to 2, "फरवरी" to 2, "फ़रवरी" to 2,
        "mar" to 3, "march" to 3, "मार्च" to 3,
        "apr" to 4, "april" to 4, "अप्रैल" to 4,
        "may" to 5, "मई" to 5,
        "jun" to 6, "june" to 6, "जून" to 6,
        "jul" to 7, "july" to 7, "जुलाई" to 7,
        "aug" to 8, "august" to 8, "अगस्त" to 8,
        "sep" to 9, "sept" to 9, "september" to 9, "सितंबर" to 9, "सितम्बर" to 9,
        "oct" to 10, "october" to 10, "अक्टूबर" to 10, "अक्तूबर" to 10,
        "nov" to 11, "november" to 11, "नवंबर" to 11, "नवम्बर" to 11,
        "dec" to 12, "december" to 12, "दिसंबर" to 12, "दिसम्बर" to 12
    )

    private const val INNERTUBE_ANDROID_UA =
        "com.google.android.youtube/19.44.38 (Linux; U; Android 14; hi_IN) gzip"

    private const val INNERTUBE_IOS_UA =
        "com.google.ios.youtube/19.45.4 (iPhone16,2; U; CPU iOS 18_1_0 like Mac OS X)"

    private val DEVANAGARI_CHAR_REGEX = Regex("[\\u0900-\\u097F]")

    // Technical / app-building / meta-chat markers that must NEVER be saved as Current Affairs Q&As
    private val NON_CURRENT_AFFAIRS_NOISE_MARKERS = listOf(
        "python script",
        "youtube-transcript-api",
        "rss feeds",
        "rss feed",
        "transcript fetcher",
        "gemini api processor",
        "gemini 2.5 flash",
        "google ai studio",
        "free tier",
        "api par bhejega",
        "extract karega",
        "id nikalega",
        "mcq generator",
        "wahi exact prompt",
        "prompt chalega",
        "github actions",
        "kotlin",
        "jetpack compose",
        "android studio",
        "build.gradle",
        "firestore",
        "एक तय समय चुनें",
        "scheduled actions",
        "शेड्यूल्ड एक्शन",
        "left sidebar",
        "ऑटोमेटिक (अपने आप) करने के लिए",
        "करंट अफेयर्स के प्रश्न-उत्तर तैयार चाहते हैं",
        "तय समय पर मैं आपको",
        "आप रोज़ किस समय करंट अफेयर्स"
    )

    fun isCorruptedNonCurrentAffairsItem(item: QaItem): Boolean {
        val combined = "${item.title}\n${item.question}\n${item.answer}\n${item.detail}"
        val lower = combined.lowercase(Locale.ROOT)
        if (NON_CURRENT_AFFAIRS_NOISE_MARKERS.any { marker -> marker in lower }) {
            return true
        }
        val devanagariCount = DEVANAGARI_CHAR_REGEX.findAll(combined).count()
        val latinLetterCount = combined.count { it in 'a'..'z' || it in 'A'..'Z' }
        // Genuine Hindi Current Affairs cards must have real Devanagari text (not pure Hinglish/English code notes)
        if (devanagariCount < 10) return true
        if (latinLetterCount > devanagariCount * 3 && devanagariCount < 30) return true

        val qTrim = item.question.trim()
        val aTrim = item.answer.trim()
        if ((qTrim.startsWith("* ") || qTrim.startsWith("- ")) &&
            (aTrim.startsWith("* ") || aTrim.startsWith("- "))
        ) {
            return true
        }
        return false
    }

    fun isValidCurrentAffairsItems(items: List<QaItem>): Boolean {
        if (items.isEmpty()) return false
        val validCount = items.count { !isCorruptedNonCurrentAffairsItem(it) }
        return validCount > 0 && validCount * 2 >= items.size
    }

    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(7, TimeUnit.SECONDS)
            .writeTimeout(7, TimeUnit.SECONDS)
            .callTimeout(9, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()
    }

    private val moshi: Moshi by lazy {
        Moshi.Builder()
            .addLast(KotlinJsonAdapterFactory())
            .build()
    }

    fun isEligibleDailyClass(
        videoMeta: VideoFeedCandidate,
        category: CurrentAffairCategory = CurrentAffairCategory.NATIONAL_INTERNATIONAL
    ): Boolean {
        if (videoMeta.liveStatus == "live" || videoMeta.liveStatus == "upcoming") {
            return false
        }
        val titleLower = videoMeta.title.lowercase(Locale.ROOT)
        if (BLOCKED_KEYWORDS.any { word -> titleLower.contains(word) }) {
            return false
        }
        val requiredKeywords = when (category) {
            CurrentAffairCategory.NATIONAL_INTERNATIONAL -> NATIONAL_CA_KEYWORDS
            CurrentAffairCategory.RAJASTHAN -> RAJASTHAN_CA_KEYWORDS
        }
        return requiredKeywords.any { word -> titleLower.contains(word) }
    }

    fun isAfterEightAmIst(nowMillis: Long = System.currentTimeMillis()): Boolean {
        val cal = Calendar.getInstance(TimeZone.getTimeZone("Asia/Kolkata"))
        cal.timeInMillis = nowMillis
        return cal.get(Calendar.HOUR_OF_DAY) >= 8
    }

    fun isAfterSevenPmIst(nowMillis: Long = System.currentTimeMillis()): Boolean {
        val cal = Calendar.getInstance(TimeZone.getTimeZone("Asia/Kolkata"))
        cal.timeInMillis = nowMillis
        return cal.get(Calendar.HOUR_OF_DAY) >= 19
    }

    fun isAfterScheduledSyncTimeIst(
        category: CurrentAffairCategory,
        nowMillis: Long = System.currentTimeMillis()
    ): Boolean {
        val cal = Calendar.getInstance(TimeZone.getTimeZone("Asia/Kolkata"))
        cal.timeInMillis = nowMillis
        val nowMinutes = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)
        val syncMinutes = category.syncHourIst * 60 + category.syncMinuteIst
        return nowMinutes >= syncMinutes
    }

    fun todayDateIst(nowMillis: Long = System.currentTimeMillis()): String {
        val sdf = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        sdf.timeZone = TimeZone.getTimeZone("Asia/Kolkata")
        return sdf.format(Date(nowMillis))
    }

    fun isSundayDate(dateStr: String): Boolean {
        val parts = dateStr.trim().split("-")
        if (parts.size != 3) return false
        val y = parts[0].toIntOrNull() ?: return false
        val m = parts[1].toIntOrNull() ?: return false
        val d = parts[2].toIntOrNull() ?: return false
        if (m !in 1..12 || d !in 1..31) return false
        val cal = Calendar.getInstance(TimeZone.getTimeZone("Asia/Kolkata")).apply {
            set(Calendar.YEAR, y)
            set(Calendar.MONTH, m - 1)
            set(Calendar.DAY_OF_MONTH, d)
            set(Calendar.HOUR_OF_DAY, 12)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        return cal.get(Calendar.DAY_OF_WEEK) == Calendar.SUNDAY
    }

    fun isCategoryScheduledOnDate(
        category: CurrentAffairCategory,
        dateStr: String
    ): Boolean {
        if (category == CurrentAffairCategory.RAJASTHAN && isSundayDate(dateStr)) {
            return false
        }
        return true
    }

    /**
     * Enforces per-category live class completion windows in IST:
     * - National & International (6:30–8:00 AM): sync allowed anytime from 8:00 AM IST onward.
     * - Rajasthan (6:00–7:00 PM, Mon–Sat): sync allowed only from 7:00 PM IST onward.
     * - Past dates: always eligible (except Sunday Rajasthan). Future dates: never eligible.
     */
    fun isCategoryEligibleToSyncNow(
        category: CurrentAffairCategory,
        targetDate: String,
        nowMillis: Long = System.currentTimeMillis()
    ): Boolean {
        if (!isCategoryScheduledOnDate(category, targetDate)) return false
        val today = todayDateIst(nowMillis)
        if (targetDate > today) return false
        if (targetDate < today) return true
        return isAfterScheduledSyncTimeIst(category, nowMillis)
    }

    fun recentDatesIst(days: Int = 5, nowMillis: Long = System.currentTimeMillis()): List<String> {
        val sdf = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("Asia/Kolkata")
        }
        val cal = Calendar.getInstance(TimeZone.getTimeZone("Asia/Kolkata")).apply {
            timeInMillis = nowMillis
        }
        val result = mutableListOf<String>()
        for (i in 0 until days.coerceAtLeast(1)) {
            result.add(sdf.format(cal.time))
            cal.add(Calendar.DAY_OF_YEAR, -1)
        }
        return result
    }

    fun todayYearMonthIst(nowMillis: Long = System.currentTimeMillis()): Pair<Int, Int> {
        val cal = Calendar.getInstance(TimeZone.getTimeZone("Asia/Kolkata"))
        cal.timeInMillis = nowMillis
        return cal.get(Calendar.YEAR) to (cal.get(Calendar.MONTH) + 1)
    }

    fun currentIstTimeLabel(nowMillis: Long = System.currentTimeMillis()): String {
        val sdf = SimpleDateFormat("hh:mm a 'IST'", Locale.US)
        sdf.timeZone = TimeZone.getTimeZone("Asia/Kolkata")
        return sdf.format(Date(nowMillis))
    }

    fun parseIsoTimestampToIstDate(isoTimestamp: String): String {
        val trimmed = isoTimestamp.trim()
        if (trimmed.matches(Regex("^\\d{4}-\\d{2}-\\d{2}$"))) {
            return trimmed
        }
        val normalized = trimmed
            .replace(Regex("\\.\\d+"), "")
            .replace("Z", "+00:00")
        val patterns = listOf(
            "yyyy-MM-dd'T'HH:mm:ssXXX",
            "yyyy-MM-dd'T'HH:mm:ssZ",
            "yyyy-MM-dd'T'HH:mm:ss"
        )
        for (pattern in patterns) {
            try {
                val parser = SimpleDateFormat(pattern, Locale.US).apply {
                    timeZone = TimeZone.getTimeZone("UTC")
                }
                val parsed = parser.parse(normalized)
                if (parsed != null) {
                    val istFmt = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply {
                        timeZone = TimeZone.getTimeZone("Asia/Kolkata")
                    }
                    return istFmt.format(parsed)
                }
            } catch (_: Exception) {
                // Try next pattern
            }
        }
        return trimmed.take(10)
    }

    /**
     * Extracts ALL explicit dates mentioned in a YouTube title, including date ranges such as:
     * "Weekly Current Affairs | 7 Dec to 13 Dec 2026", "07-13 दिसंबर 2026 महारिवीजन",
     * "10 Dec 2026 Current Affairs", "10/12/2026".
     */
    fun extractAllDatesFromTitle(
        title: String,
        fallbackYear: Int = todayYearMonthIst().first
    ): Set<String> {
        if (title.isBlank()) return emptySet()
        val lower = title.lowercase(Locale.ROOT)
        val dates = linkedSetOf<String>()

        fun addIfValid(y: Int, mo: Int, d: Int) {
            if (y in 2020..2099 && mo in 1..12 && d in 1..31) {
                dates.add(String.format(Locale.US, "%04d-%02d-%02d", y, mo, d))
            }
        }

        Regex("\\b(20\\d{2})[-/](0?[1-9]|1[0-2])[-/](0?[1-9]|[12]\\d|3[01])\\b")
            .findAll(lower).forEach { m ->
                addIfValid(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt())
            }

        Regex("\\b(0?[1-9]|[12]\\d|3[01])[-/.](0?[1-9]|1[0-2])[-/.](20\\d{2})\\b")
            .findAll(lower).forEach { m ->
                addIfValid(m.groupValues[3].toInt(), m.groupValues[2].toInt(), m.groupValues[1].toInt())
            }

        val monthPattern = MONTH_MAP.keys.sortedByDescending { it.length }.joinToString("|") { Regex.escape(it) }

        // Range pattern: "7-13 Dec 2026", "07 to 13 December 2026", "7 से 13 दिसंबर 2026"
        val dayRangeMonthRegex = Regex(
            "(?:^|[^\\d])(0?[1-9]|[12]\\d|3[01])(?:st|nd|rd|th)?\\s*(?:-|–|—|to|से)\\s*(0?[1-9]|[12]\\d|3[01])(?:st|nd|rd|th)?\\s*[-,./]?\\s*($monthPattern)(?:\\s*[-,./]?\\s*(20\\d{2}))?"
        )
        dayRangeMonthRegex.findAll(lower).forEach { m ->
            val d1 = m.groupValues[1].toInt()
            val d2 = m.groupValues[2].toInt()
            val mo = MONTH_MAP[m.groupValues[3]] ?: return@forEach
            val y = m.groupValues[4].toIntOrNull() ?: fallbackYear
            addIfValid(y, mo, d1)
            addIfValid(y, mo, d2)
        }

        val dayMonthRegex = Regex(
            "(?:^|[^\\d])(0?[1-9]|[12]\\d|3[01])(?:st|nd|rd|th)?\\s*[-,./]?\\s*($monthPattern)(?:\\s*[-,./]?\\s*(20\\d{2}))?"
        )
        dayMonthRegex.findAll(lower).forEach { m ->
            val d = m.groupValues[1].toInt()
            val mo = MONTH_MAP[m.groupValues[2]] ?: return@forEach
            val y = m.groupValues[3].toIntOrNull() ?: fallbackYear
            addIfValid(y, mo, d)
        }

        val monthDayRegex = Regex(
            "($monthPattern)\\s+(0?[1-9]|[12]\\d|3[01])(?:st|nd|rd|th)?(?:\\s*,?\\s*(20\\d{2}))?"
        )
        monthDayRegex.findAll(lower).forEach { m ->
            val mo = MONTH_MAP[m.groupValues[1]] ?: return@forEach
            val d = m.groupValues[2].toInt()
            val y = m.groupValues[3].toIntOrNull() ?: fallbackYear
            addIfValid(y, mo, d)
        }

        return dates
    }

    /**
     * Parses an explicit class date from a YouTube title like:
     * "10 Dec 2026 Current Affairs", "7-13 Dec 2026 Weekly Revision", "10 दिसंबर 2026", "10/12/2026".
     * For date ranges, returns the latest date (the actual broadcast/revision date).
     */
    fun extractDateFromTitle(
        title: String,
        fallbackYear: Int = todayYearMonthIst().first
    ): String? {
        return extractAllDatesFromTitle(title, fallbackYear).maxOrNull()
    }

    fun getRemainingDaysLabel(createdAtMillis: Long?, nowMillis: Long = System.currentTimeMillis()): String {
        if (createdAtMillis == null) return "7 दिन शेष"
        val elapsedDays = ((nowMillis - createdAtMillis).coerceAtLeast(0L) / (24L * 60L * 60L * 1000L)).toInt()
        val left = (7 - elapsedDays).coerceAtLeast(0)
        return if (left == 0) "आज रात डिलीट होगा" else "$left दिन शेष"
    }

    fun parseFourLineBlocks(rawText: String): List<QaItem> {
        // Normalize markdown headings and ensure numbered items start a fresh block even if blank lines were omitted
        val normalized = rawText
            .replace("\r\n", "\n")
            .replace(Regex("^#+\\s*", RegexOption.MULTILINE), "")
            .replace(Regex("(?<=\\n)(?=\\d{1,2}[.)]\\s+[^\\n]+\\n\\s*प्रश्न\\s*[:：-])"), "\n")
            .trim()
        val blocks = normalized.split(Regex("\\n\\s*\\n")).filter { it.isNotBlank() }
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

    fun cleanMarkdownForCopy(raw: String): String {
        return raw
            .replace("**", "")
            .replace(Regex("(?<!\\*)\\*([^*\\n]{2,})\\*(?!\\*)"), "$1")
            .trim()
    }

    /**
     * Returns the class video URL ready to be placed at the very top of copied clipboard text,
     * excluding Gemini share chat links so only the actual class link is included.
     */
    fun extractCopyableClassLink(videoUrl: String): String {
        val trimmed = videoUrl.trim()
        if (trimmed.isBlank()) return ""
        if (GeminiShareSyncEngine.isGeminiShareUrl(trimmed)) return ""
        if (!trimmed.startsWith("http://", ignoreCase = true) &&
            !trimmed.startsWith("https://", ignoreCase = true)
        ) {
            return ""
        }
        return if (isYouTubeUrl(trimmed)) {
            normalizeYouTubeWatchUrl(trimmed)
        } else {
            trimmed
        }
    }

    fun formatPatternText(items: List<QaItem>): String {
        return items.joinToString("\n\n") { item ->
            val cleanTitle = cleanMarkdownForCopy(item.title)
            val cleanQuestion = cleanMarkdownForCopy(item.question)
            val cleanAnswer = cleanMarkdownForCopy(item.answer)
            val cleanDetail = cleanMarkdownForCopy(item.detail)
            buildString {
                appendLine(cleanTitle)
                appendLine("प्रश्न: $cleanQuestion")
                appendLine("उत्तर: $cleanAnswer")
                if (cleanDetail.contains("\n") || cleanDetail.startsWith("•")) {
                    appendLine("मुख्य बिंदु:")
                    append(cleanDetail)
                } else {
                    append("विवरण: $cleanDetail")
                }
            }
        }
    }

    fun formatSingleItemExport(
        title: String,
        question: String,
        answer: String,
        detail: String,
        videoUrl: String
    ): String {
        val classLink = extractCopyableClassLink(videoUrl)
        val cleanTitle = cleanMarkdownForCopy(title)
        val cleanQuestion = cleanMarkdownForCopy(question)
        val cleanAnswer = cleanMarkdownForCopy(answer)
        val cleanDetail = cleanMarkdownForCopy(detail)
        return buildString {
            if (classLink.isNotBlank()) {
                appendLine(classLink)
                appendLine()
            }
            appendLine(cleanTitle)
            appendLine("प्रश्न: $cleanQuestion")
            appendLine("उत्तर: $cleanAnswer")
            if (cleanDetail.contains("\n") || cleanDetail.startsWith("•")) {
                appendLine("मुख्य बिंदु:")
                append(cleanDetail)
            } else {
                append("विवरण: $cleanDetail")
            }
        }
    }

    fun formatFullExport(date: String, videoUrl: String, items: List<QaItem>): String {
        val classLink = extractCopyableClassLink(videoUrl)
        val header = buildString {
            if (classLink.isNotBlank()) {
                appendLine(classLink)
                appendLine()
            }
            append("तारीख: $date")
        }
        return "$header\n\n${formatPatternText(items)}"
    }

    /**
     * Generates a clean copy-history preview with all URLs and link labels stripped so
     * class links remain completely hidden in the app UI while still copied to clipboard.
     */
    fun buildHistoryPreviewWithoutLinks(rawText: String, maxLen: Int = 90): String {
        val withoutLinks = rawText
            .replace(Regex("वीडियो\\s*लिंक\\s*[:：]?\\s*https?://\\S+", RegexOption.IGNORE_CASE), "")
            .replace(Regex("क्लास\\s*लिंक\\s*[:：]?\\s*https?://\\S+", RegexOption.IGNORE_CASE), "")
            .replace(Regex("https?://\\S+", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\s+"), " ")
            .trim()
        val clean = cleanMarkdownForCopy(withoutLinks).ifBlank { "करंट अफेयर नोट्स" }
        return if (clean.length > maxLen) "${clean.take(maxLen)}..." else clean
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

    fun extractYouTubeWatchUrl(text: String): String? {
        val videoId = extractYouTubeVideoId(text)
        return if (videoId.isNotBlank()) "https://www.youtube.com/watch?v=$videoId" else null
    }

    /**
     * Extracts ONLY the current video's `ytInitialPlayerResponse` JSON object from the watch page HTML,
     * preventing unrelated live/upcoming sidebar videos in `ytInitialData` from causing false positives.
     */
    internal fun extractPlayerResponseJson(html: String): JSONObject? {
        val markers = listOf(
            "var ytInitialPlayerResponse = ",
            "ytInitialPlayerResponse = "
        )
        for (marker in markers) {
            val startIdx = html.indexOf(marker)
            if (startIdx < 0) continue
            val jsonStart = html.indexOf('{', startIdx + marker.length)
            if (jsonStart < 0) continue
            var depth = 0
            var inString = false
            var escaped = false
            for (i in jsonStart until html.length) {
                val ch = html[i]
                if (escaped) {
                    escaped = false
                    continue
                }
                if (ch == '\\' && inString) {
                    escaped = true
                    continue
                }
                if (ch == '"') {
                    inString = !inString
                } else if (!inString) {
                    if (ch == '{') depth++
                    else if (ch == '}') {
                        depth--
                        if (depth == 0) {
                            return try {
                                JSONObject(html.substring(jsonStart, i + 1))
                            } catch (_: Exception) {
                                null
                            }
                        }
                    }
                }
            }
        }
        return null
    }

    /**
     * Fetches YouTube's lightweight Innertube Android player JSON (~15 KB, < 1s).
     * Reliably returns `captionTracks`, `videoDetails`, and `liveBroadcastDetails`
     * even when desktop watch page HTML omits captions for unauthenticated clients.
     */
    private fun fetchInnertubePlayerJson(
        videoId: String,
        useIosClient: Boolean = false
    ): JSONObject? {
        return try {
            val clientObj = if (useIosClient) {
                JSONObject()
                    .put("clientName", "IOS")
                    .put("clientVersion", "19.45.4")
                    .put("deviceMake", "Apple")
                    .put("deviceModel", "iPhone16,2")
                    .put("hl", "hi")
                    .put("gl", "IN")
            } else {
                JSONObject()
                    .put("clientName", "ANDROID")
                    .put("clientVersion", "19.44.38")
                    .put("androidSdkVersion", 34)
                    .put("hl", "hi")
                    .put("gl", "IN")
            }
            val bodyJson = JSONObject()
                .put("videoId", videoId)
                .put("context", JSONObject().put("client", clientObj))
                .put("contentCheckOk", true)
                .put("racyCheckOk", true)

            val req = Request.Builder()
                .url("https://www.youtube.com/youtubei/v1/player?prettyPrint=false")
                .header("User-Agent", if (useIosClient) INNERTUBE_IOS_UA else INNERTUBE_ANDROID_UA)
                .header("Accept-Language", "hi-IN,hi;q=0.9,en;q=0.8")
                .post(bodyJson.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()

            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return null
                val raw = resp.body?.string().orEmpty()
                if (raw.isBlank()) null else JSONObject(raw)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Innertube player fetch (${if (useIosClient) "IOS" else "ANDROID"}) skipped for $videoId: ${e.message}")
            null
        }
    }

    suspend fun fetchYouTubeVideoContext(
        videoUrl: String,
        includeTranscript: Boolean = true,
        minStartMs: Long = 0L
    ): YouTubeVideoContext =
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
            var isLiveNow = false
            var isUpcoming = false
            var broadcastDateIst = ""
            var captionUrl = ""

            fun extractFromPlayerJson(playerJson: JSONObject) {
                val playabilityStatus = playerJson.optJSONObject("playabilityStatus")
                val statusStr = playabilityStatus?.optString("status").orEmpty()
                val videoDetails = playerJson.optJSONObject("videoDetails")
                val microformat = playerJson.optJSONObject("microformat")
                    ?.optJSONObject("playerMicroformatRenderer")
                val liveDetails = microformat?.optJSONObject("liveBroadcastDetails")

                if (liveDetails?.optBoolean("isLiveNow", false) == true ||
                    videoDetails?.optBoolean("isLive", false) == true
                ) {
                    isLiveNow = true
                }
                if (videoDetails?.optBoolean("isUpcoming", false) == true ||
                    statusStr == "LIVE_STREAM_OFFLINE"
                ) {
                    isUpcoming = true
                }

                if (title.isBlank()) {
                    title = videoDetails?.optString("title").orEmpty().trim().take(300)
                }
                if (author.isBlank()) {
                    author = videoDetails?.optString("author").orEmpty().trim()
                }
                if (description.isBlank()) {
                    description = videoDetails?.optString("shortDescription").orEmpty().take(4500)
                }

                if (broadcastDateIst.isBlank()) {
                    val startTs = liveDetails?.optString("startTimestamp").orEmpty()
                    val endTs = liveDetails?.optString("endTimestamp").orEmpty()
                    val pubDateRaw = microformat?.optString("publishDate").orEmpty()
                    val uploadDateRaw = microformat?.optString("uploadDate").orEmpty()
                    val bestDateRaw = listOf(startTs, endTs, pubDateRaw, uploadDateRaw)
                        .firstOrNull { it.isNotBlank() }
                    if (!bestDateRaw.isNullOrBlank()) {
                        broadcastDateIst = parseIsoTimestampToIstDate(bestDateRaw)
                    }
                }

                if (includeTranscript && captionUrl.isBlank()) {
                    val captionTracks = playerJson.optJSONObject("captions")
                        ?.optJSONObject("playerCaptionsTracklistRenderer")
                        ?.optJSONArray("captionTracks")
                    if (captionTracks != null && captionTracks.length() > 0) {
                        captionUrl = pickBestCaptionTrackUrl(captionTracks)
                    }
                }
            }

            // 1. Fast Path: Innertube Android player JSON (~15 KB, < 1s)
            val innertubeJson = fetchInnertubePlayerJson(videoId, useIosClient = false)
            if (innertubeJson != null) {
                extractFromPlayerJson(innertubeJson)
            }

            // 1.5 Secondary Innertube iOS player JSON if captions or metadata were missing
            if (title.isBlank() || broadcastDateIst.isBlank() || (includeTranscript && captionUrl.isBlank())) {
                val iosJson = fetchInnertubePlayerJson(videoId, useIosClient = true)
                if (iosJson != null) {
                    extractFromPlayerJson(iosJson)
                }
            }

            // 2. Fallback to Desktop watch page ONLY if metadata or requested captions were missing
            val needWatchFallback = title.isBlank() ||
                broadcastDateIst.isBlank() ||
                (includeTranscript && captionUrl.isBlank())
            if (needWatchFallback) {
                try {
                    val pageReq = Request.Builder()
                        .url(watchUrl)
                        .header("User-Agent", DESKTOP_USER_AGENT)
                        .header("Accept-Language", "hi-IN,hi;q=0.9,en-US;q=0.8,en;q=0.7")
                        .header("Cookie", "CONSENT=YES+cb")
                        .build()
                    val html = httpClient.newCall(pageReq).execute().use { resp ->
                        if (resp.isSuccessful) resp.body?.string().orEmpty() else ""
                    }
                    if (html.isNotBlank()) {
                        extractPlayerResponseJson(html)?.let { extractFromPlayerJson(it) }
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "Watch page fallback failed for $videoId: ${e.message}")
                }
            }

            // 3. Download & clean transcript (respecting optional minStartMs, e.g. 20 min for regular National CA;
            // allow up to 55k chars so full Revision / Maha-Revision classes capture every question)
            if (includeTranscript && captionUrl.isNotBlank()) {
                transcript = fetchAndCleanCaptionText(captionUrl, minStartMs = minStartMs).take(55000)
            }

            // 4. Lightweight oEmbed fallback only if title is still blank
            if (title.isBlank()) {
                try {
                    val encoded = URLEncoder.encode(watchUrl, "UTF-8")
                    val oembedReq = Request.Builder()
                        .url("https://www.youtube.com/oembed?url=$encoded&format=json")
                        .header("User-Agent", DESKTOP_USER_AGENT)
                        .build()
                    httpClient.newCall(oembedReq).execute().use { resp ->
                        if (resp.isSuccessful) {
                            val body = resp.body?.string().orEmpty()
                            if (body.isNotBlank()) {
                                val obj = JSONObject(body)
                                title = obj.optString("title").trim()
                                if (author.isBlank()) author = obj.optString("author_name").trim()
                            }
                        }
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "oEmbed lookup failed for $videoId: ${e.message}")
                }
            }

            if (broadcastDateIst.isBlank() && title.isNotBlank()) {
                broadcastDateIst = extractDateFromTitle(title).orEmpty()
            }

            YouTubeVideoContext(
                videoId = videoId,
                watchUrl = watchUrl,
                originalUrl = trimmed,
                title = title,
                authorName = author,
                description = description,
                transcriptText = transcript,
                isLiveNow = isLiveNow,
                isUpcoming = isUpcoming,
                broadcastDateIst = broadcastDateIst
            )
        }

    private fun pickBestCaptionTrackUrl(arr: JSONArray): String {
        return try {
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

    internal fun parseJson3Captions(
        jsonStr: String,
        minStartMs: Long = 0L
    ): String {
        if (jsonStr.isBlank()) return ""
        try {
            val root = JSONObject(jsonStr)
            val events = root.optJSONArray("events")
            if (events != null && events.length() > 0) {
                fun collectFrom(startThresholdMs: Long): String {
                    val sb = StringBuilder()
                    for (i in 0 until events.length()) {
                        val ev = events.optJSONObject(i) ?: continue
                        val tStart = ev.optLong("tStartMs", 0L)
                        if (startThresholdMs > 0L && tStart < startThresholdMs) continue
                        val segs = ev.optJSONArray("segs") ?: continue
                        for (j in 0 until segs.length()) {
                            val seg = segs.optJSONObject(j) ?: continue
                            val utf8 = seg.optString("utf8").replace("\n", " ").trim()
                            if (utf8.isNotEmpty() && utf8 != "[संगीत]" && utf8 != "[Music]") {
                                if (sb.isNotEmpty()) sb.append(' ')
                                sb.append(utf8)
                            }
                        }
                    }
                    return sb.toString().replace(Regex("\\s+"), " ").trim()
                }

                val filtered = collectFrom(minStartMs)
                if (filtered.length >= 120 || minStartMs <= 0L) {
                    if (filtered.isNotEmpty()) return filtered
                }
                // If video was shorter than minStartMs, gracefully include full transcript
                val full = collectFrom(0L)
                if (full.isNotEmpty()) return full
            }
        } catch (_: Exception) {
            // Fall through to resilient event/utf8 segment scan (works in pure JVM too)
        }

        // Pure-JVM / regex fallback that also respects "tStartMs":<ms> when minStartMs > 0
        if (minStartMs > 0L && "\"tStartMs\"" in jsonStr) {
            val eventBlocks = jsonStr.split("\"tStartMs\"")
            val segRegex = Regex("\"utf8\"\\s*:\\s*\"((?:\\\\.|[^\"\\\\])*)\"")
            val timeRegex = Regex("^\\s*:\\s*(\\d+)")
            val kept = mutableListOf<String>()
            for (idx in 1 until eventBlocks.size) {
                val blk = eventBlocks[idx]
                val tMs = timeRegex.find(blk)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
                if (tMs < minStartMs) continue
                for (m in segRegex.findAll(blk)) {
                    val raw = m.groupValues[1]
                        .replace("\\n", " ")
                        .replace("\\\"", "\"")
                        .replace("\\\\", "\\")
                        .trim()
                    if (raw.isNotEmpty() && raw != "[संगीत]" && raw != "[Music]") {
                        kept.add(raw)
                    }
                }
            }
            val joinedFiltered = kept.joinToString(" ").replace(Regex("\\s+"), " ").trim()
            if (joinedFiltered.length >= 40) return joinedFiltered
        }

        val segRegex = Regex("\"utf8\"\\s*:\\s*\"((?:\\\\.|[^\"\\\\])*)\"")
        val parts = segRegex.findAll(jsonStr).mapNotNull { m ->
            val raw = m.groupValues[1]
                .replace("\\n", " ")
                .replace("\\\"", "\"")
                .replace("\\\\", "\\")
                .trim()
            if (raw.isEmpty() || raw == "[संगीत]" || raw == "[Music]") null else raw
        }.toList()
        return parts.joinToString(" ").replace(Regex("\\s+"), " ").trim()
    }

    private fun parseXmlCaptions(xml: String, minStartMs: Long = 0L): String {
        if (xml.isBlank()) return ""
        val minStartSec = minStartMs / 1000.0

        fun extractWithRegex(
            regex: Regex,
            isMillisAttr: Boolean,
            applyOffset: Boolean
        ): String {
            val parts = regex.findAll(xml).mapNotNull { m ->
                if (applyOffset && minStartMs > 0L) {
                    val attrVal = m.groupValues[1].toDoubleOrNull()
                    if (attrVal != null) {
                        val ok = if (isMillisAttr) attrVal >= minStartMs else attrVal >= minStartSec
                        if (!ok) return@mapNotNull null
                    }
                }
                val clean = decodeHtmlEntities(m.groupValues[2])
                    .replace(Regex("<[^>]+>"), " ")
                    .replace(Regex("\\s+"), " ")
                    .trim()
                clean.ifEmpty { null }
            }.toList()
            return parts.joinToString(" ")
        }

        val textWithStart = Regex("<text[^>]*\\bstart=\"([0-9.]+)\"[^>]*>(.*?)</text>", RegexOption.DOT_MATCHES_ALL)
        val filteredText = extractWithRegex(textWithStart, isMillisAttr = false, applyOffset = true)
        if (filteredText.length >= 120) return filteredText
        val fullText = extractWithRegex(textWithStart, isMillisAttr = false, applyOffset = false)
        if (fullText.isNotEmpty()) return fullText

        val pWithT = Regex("<p[^>]*\\bt=\"(\\d+)\"[^>]*>(.*?)</p>", RegexOption.DOT_MATCHES_ALL)
        val filteredP = extractWithRegex(pWithT, isMillisAttr = true, applyOffset = true)
        if (filteredP.length >= 120) return filteredP
        val fullP = extractWithRegex(pWithT, isMillisAttr = true, applyOffset = false)
        if (fullP.isNotEmpty()) return fullP

        val plainText = Regex("<text[^>]*>(.*?)</text>", RegexOption.DOT_MATCHES_ALL)
        return plainText.findAll(xml).map { m ->
            decodeHtmlEntities(m.groupValues[1])
                .replace(Regex("<[^>]+>"), " ")
                .replace(Regex("\\s+"), " ")
                .trim()
        }.filter { it.isNotEmpty() }.joinToString(" ")
    }

    private fun fetchAndCleanCaptionText(
        captionUrl: String,
        minStartMs: Long = 0L
    ): String {
        // 1. Try JSON3 format first (most reliable for Hindi auto-captions + exact ms timestamps)
        try {
            val json3Url = if ("fmt=" in captionUrl) {
                captionUrl.replace(Regex("fmt=[^&]+"), "fmt=json3")
            } else {
                val sep = if ('?' in captionUrl) "&" else "?"
                "${captionUrl}${sep}fmt=json3"
            }
            val req = Request.Builder()
                .url(json3Url)
                .header("User-Agent", INNERTUBE_ANDROID_UA)
                .header("Cookie", "CONSENT=YES+cb")
                .build()
            val body = httpClient.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) resp.body?.string().orEmpty() else ""
            }
            val parsedJson3 = parseJson3Captions(body, minStartMs = minStartMs)
            if (parsedJson3.length >= 80) {
                return parsedJson3
            }
        } catch (_: Exception) {
            // Fall through to XML captions
        }

        // 2. Fallback to standard XML timedtext (<text start="..."> / <p t="...">)
        return try {
            val req = Request.Builder()
                .url(captionUrl)
                .header("User-Agent", DESKTOP_USER_AGENT)
                .header("Cookie", "CONSENT=YES+cb")
                .build()
            val xml = httpClient.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) resp.body?.string().orEmpty() else ""
            }
            parseXmlCaptions(xml, minStartMs = minStartMs)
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

    private fun fetchRssFeedEntries(feedUrl: String): List<VideoFeedCandidate> {
        val entries = mutableListOf<VideoFeedCandidate>()
        try {
            val request = Request.Builder()
                .url(feedUrl)
                .header("User-Agent", DESKTOP_USER_AGENT)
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
                        val title = decodeHtmlEntities(
                            titleRegex.find(block)?.groupValues?.get(1)?.trim().orEmpty()
                        )
                        val pubRaw = publishedRegex.find(block)?.groupValues?.get(1)?.trim().orEmpty()
                        val pubDateIst = parseIsoTimestampToIstDate(pubRaw)
                        if (vid.isNotBlank()) {
                            entries.add(
                                VideoFeedCandidate(
                                    videoId = vid,
                                    title = title,
                                    videoUrl = "https://www.youtube.com/watch?v=$vid",
                                    publishedDateIst = pubDateIst
                                )
                            )
                        }
                    }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "RSS feed fetch skipped for $feedUrl: ${e.message}")
        }
        return entries
    }

    /**
     * Scans the channel's /streams tab supporting both `videoRenderer` and YouTube's newer
     * `lockupViewModel` schema so live/completed Utkarsh streams are always extracted fast.
     */
    private fun fetchRecentStreamCandidates(channelHandle: String): List<VideoFeedCandidate> {
        val found = mutableListOf<VideoFeedCandidate>()
        val seenIds = mutableSetOf<String>()
        val url = "https://www.youtube.com/$channelHandle/streams"
        val vidRegex = Regex("\"(?:videoId|contentId)\":\"([a-zA-Z0-9_-]{11})\"")
        val thumbVidRegex = Regex("i\\.ytimg\\.com/vi/([a-zA-Z0-9_-]{11})/")
        val titleRunsRegex = Regex("\"title\":\\{\"runs\":\\[\\{\"text\":\"((?:\\\\.|[^\"\\\\])*)\"")
        val titleSimpleRegex = Regex("\"title\":\\{\"simpleText\":\"((?:\\\\.|[^\"\\\\])*)\"")
        val titleContentRegex = Regex("\"title\":\\{\"content\":\"((?:\\\\.|[^\"\\\\])*)\"")

        try {
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", DESKTOP_USER_AGENT)
                .header("Accept-Language", "hi-IN,hi;q=0.9,en-US;q=0.8,en;q=0.7")
                .header("Cookie", "CONSENT=YES+cb")
                .build()
            val html = httpClient.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) resp.body?.string().orEmpty() else ""
            }
            if (html.isNotBlank()) {
                val chunks = html.split(
                    Regex("\"(?:videoRenderer|gridVideoRenderer|videoWithContextRenderer|lockupViewModel)\":\\{")
                )
                var addedFromTab = 0
                for (i in 1 until chunks.size) {
                    val block = chunks[i].take(6500)
                    val vid = vidRegex.find(block)?.groupValues?.get(1)
                        ?: thumbVidRegex.find(block)?.groupValues?.get(1)
                        ?: ""
                    if (vid.isBlank() || vid in seenIds) continue
                    val rawTitle = titleRunsRegex.find(block)?.groupValues?.get(1)
                        ?: titleSimpleRegex.find(block)?.groupValues?.get(1)
                        ?: titleContentRegex.find(block)?.groupValues?.get(1)
                        ?: ""
                    val title = unescapeJsonString(rawTitle).trim()
                    if (title.isBlank()) continue

                    val status = when {
                        "\"upcomingEventData\"" in block ||
                            "\"style\":\"UPCOMING\"" in block ||
                            "BADGE_STYLE_TYPE_UPCOMING" in block ||
                            "THUMBNAIL_OVERLAY_BADGE_STYLE_UPCOMING" in block ||
                            "जल्द ही लाइव होने वाला है" in block -> "upcoming"
                        "BADGE_STYLE_TYPE_LIVE_NOW" in block ||
                            "THUMBNAIL_OVERLAY_BADGE_STYLE_LIVE" in block ||
                            "\"iconType\":\"LIVE\"" in block -> "live"
                        else -> "completed"
                    }

                    seenIds.add(vid)
                    found.add(
                        VideoFeedCandidate(
                            videoId = vid,
                            title = title,
                            videoUrl = "https://www.youtube.com/watch?v=$vid",
                            publishedDateIst = "",
                            liveStatus = status
                        )
                    )
                    addedFromTab++
                    if (addedFromTab >= 40) break
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Channel tab scan skipped for $url: ${e.message}")
        }
        return found
    }

    internal fun formatDateForYouTubeSearch(dateStr: String): String {
        val parts = dateStr.trim().split("-")
        if (parts.size != 3) return dateStr
        val y = parts[0].toIntOrNull() ?: return dateStr
        val m = parts[1].toIntOrNull() ?: return dateStr
        val d = parts[2].toIntOrNull() ?: return dateStr
        val monthNames = arrayOf(
            "January", "February", "March", "April", "May", "June",
            "July", "August", "September", "October", "November", "December"
        )
        val monthName = monthNames.getOrNull(m - 1) ?: return dateStr
        return "$d $monthName $y"
    }

    /**
     * Queries YouTube's Innertube JSON search endpoint (`youtubei/v1/search`) for the exact Utkarsh
     * class date so yesterday's or older classes pushed out of RSS / /streams are still discovered
     * reliably on mobile IPs.
     */
    private fun fetchInnertubeSearchCandidates(
        category: CurrentAffairCategory,
        targetDates: Set<String>
    ): List<VideoFeedCandidate> {
        val found = mutableListOf<VideoFeedCandidate>()
        val seenIds = mutableSetOf<String>()
        val vidRegex = Regex("\"videoId\":\"([a-zA-Z0-9_-]{11})\"")
        val titleRunsRegex = Regex("\"title\":\\{\"runs\":\\[\\{\"text\":\"((?:\\\\.|[^\"\\\\])*)\"")
        val titleSimpleRegex = Regex("\"title\":\\{\"simpleText\":\"((?:\\\\.|[^\"\\\\])*)\"")

        val queries = buildList {
            for (dateStr in targetDates.take(2)) {
                val humanDate = formatDateForYouTubeSearch(dateStr)
                when (category) {
                    CurrentAffairCategory.NATIONAL_INTERNATIONAL -> {
                        add("$humanDate Current Affairs Kumar Gaurav Utkarsh Classes")
                        if (isSundayDate(dateStr)) {
                            add("Weekly Current Affairs Revision $humanDate Kumar Gaurav Utkarsh")
                        }
                    }
                    CurrentAffairCategory.RAJASTHAN -> {
                        add("$humanDate Rajasthan Current Affairs Narendra Sir Utkarsh")
                    }
                }
            }
        }

        for (query in queries) {
            try {
                val clientObj = JSONObject()
                    .put("clientName", "WEB")
                    .put("clientVersion", "2.20250501.00.00")
                    .put("hl", "hi")
                    .put("gl", "IN")
                val bodyJson = JSONObject()
                    .put("query", query)
                    .put("context", JSONObject().put("client", clientObj))

                val req = Request.Builder()
                    .url("https://www.youtube.com/youtubei/v1/search?prettyPrint=false")
                    .header("User-Agent", DESKTOP_USER_AGENT)
                    .header("Accept-Language", "hi-IN,hi;q=0.9,en-US;q=0.8,en;q=0.7")
                    .post(bodyJson.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                    .build()

                val rawJson = httpClient.newCall(req).execute().use { resp ->
                    if (resp.isSuccessful) resp.body?.string().orEmpty() else ""
                }
                if (rawJson.isBlank()) continue

                val chunks = rawJson.split(Regex("\"(?:videoRenderer|videoWithContextRenderer)\":\\{"))
                var added = 0
                for (i in 1 until chunks.size) {
                    val block = chunks[i].take(4500)
                    val vid = vidRegex.find(block)?.groupValues?.get(1).orEmpty()
                    if (vid.isBlank() || vid in seenIds) continue
                    val rawTitle = titleRunsRegex.find(block)?.groupValues?.get(1)
                        ?: titleSimpleRegex.find(block)?.groupValues?.get(1)
                        ?: ""
                    val title = unescapeJsonString(rawTitle).trim()
                    if (title.isBlank()) continue
                    val blockLower = block.lowercase(Locale.ROOT)
                    // Keep results from Utkarsh channels only
                    if ("utkarsh" !in blockLower && "उत्कर्ष" !in blockLower &&
                        category.channelId.lowercase(Locale.ROOT) !in blockLower
                    ) {
                        continue
                    }

                    val status = when {
                        "\"upcomingEventData\"" in block ||
                            "BADGE_STYLE_TYPE_UPCOMING" in block -> "upcoming"
                        "BADGE_STYLE_TYPE_LIVE_NOW" in block ||
                            "\"iconType\":\"LIVE\"" in block -> "live"
                        else -> "completed"
                    }

                    seenIds.add(vid)
                    found.add(
                        VideoFeedCandidate(
                            videoId = vid,
                            title = title,
                            videoUrl = "https://www.youtube.com/watch?v=$vid",
                            publishedDateIst = "",
                            liveStatus = status
                        )
                    )
                    added++
                    if (added >= 12) break
                }
            } catch (e: Exception) {
                Log.w(TAG, "Innertube search skipped for '$query': ${e.message}")
            }
        }
        return found
    }

    internal fun resolveBestClassDate(
        title: String,
        watchBroadcastDateIst: String,
        rssPublishedDateIst: String,
        allowedDates: Set<String>? = null
    ): String {
        val fallbackYear = watchBroadcastDateIst.take(4).toIntOrNull()
            ?: rssPublishedDateIst.take(4).toIntOrNull()
            ?: todayYearMonthIst().first
        val titleDates = extractAllDatesFromTitle(title, fallbackYear)
        if (!allowedDates.isNullOrEmpty()) {
            val matchingTitleDate = titleDates.filter { it in allowedDates }.maxOrNull()
            if (!matchingTitleDate.isNullOrBlank()) return matchingTitleDate
            if (watchBroadcastDateIst in allowedDates) return watchBroadcastDateIst
            if (rssPublishedDateIst in allowedDates) return rssPublishedDateIst
        }
        val bestTitleDate = titleDates.maxOrNull()
        return when {
            !bestTitleDate.isNullOrBlank() -> bestTitleDate
            watchBroadcastDateIst.isNotBlank() -> watchBroadcastDateIst
            else -> rssPublishedDateIst
        }
    }

    suspend fun discoverCompletedDailyClasses(
        category: CurrentAffairCategory,
        allowedDates: Set<String>? = null,
        maxWatchChecks: Int = 5
    ): Pair<List<VideoFeedCandidate>, Int> = withContext(Dispatchers.IO) {
        var skipped = 0
        val matched = mutableListOf<VideoFeedCandidate>()
        val seenVideoIds = mutableSetOf<String>()
        val rawPool = mutableListOf<VideoFeedCandidate>()

        val rssUrl = "https://www.youtube.com/feeds/videos.xml?channel_id=${category.channelId}"
        val (rssCandidates, streamCandidates, searchCandidates) = coroutineScope {
            val rssDeferred = async { fetchRssFeedEntries(rssUrl) }
            val streamsDeferred = async { fetchRecentStreamCandidates(category.channelHandle) }
            val searchDeferred = async {
                if (!allowedDates.isNullOrEmpty()) {
                    fetchInnertubeSearchCandidates(category, allowedDates)
                } else {
                    emptyList()
                }
            }
            Triple(rssDeferred.await(), streamsDeferred.await(), searchDeferred.await())
        }

        for (candidate in rssCandidates + streamCandidates + searchCandidates) {
            if (candidate.videoId in seenVideoIds) continue
            seenVideoIds.add(candidate.videoId)
            if (!isEligibleDailyClass(candidate, category)) {
                skipped++
                continue
            }
            rawPool.add(candidate)
        }

        fun teacherPriorityScore(title: String): Int {
            val low = title.lowercase(Locale.ROOT)
            return when (category) {
                CurrentAffairCategory.RAJASTHAN -> when {
                    ("narendra sir" in low || "नरेंद्र सर" in low) &&
                        ("daily current" in low || "rajasthan current" in low || "december" in low || "जनवरी" in low || "दिसंबर" in low) -> 20
                    "daily current" in low || "दैनिक करंट" in low -> 12
                    "#" in low && "daily" !in low && "narendra" !in low -> -5
                    else -> 0
                }
                CurrentAffairCategory.NATIONAL_INTERNATIONAL -> when {
                    ("kumar gaurav" in low || "कुमार गौरव" in low) &&
                        ("episode" in low || "फूल पत्ती" in low || "current affairs" in low) -> 20
                    "फूल पत्ती" in low || "daily current" in low -> 12
                    "#" in low && "kumar gaurav" !in low && "episode" !in low -> -5
                    else -> 0
                }
            }
        }

        val prioritized = if (!allowedDates.isNullOrEmpty()) {
            rawPool.sortedByDescending { cand ->
                val titleDates = extractAllDatesFromTitle(cand.title)
                val baseDateScore = when {
                    titleDates.any { it in allowedDates } -> 100
                    cand.publishedDateIst in allowedDates -> 70
                    isRevisionOrMahaRevisionClass(cand.title) -> 40
                    else -> 10
                }
                baseDateScore + teacherPriorityScore(cand.title)
            }
        } else {
            rawPool.sortedByDescending { teacherPriorityScore(it.title) }
        }

        var checked = 0
        val matchedDates = mutableSetOf<String>()
        for (candidate in prioritized) {
            currentCoroutineContext().ensureActive()
            if (checked >= maxWatchChecks) break

            val titleDateHints = extractAllDatesFromTitle(candidate.title)
            val isRevisionCandidate = isRevisionOrMahaRevisionClass(candidate.title)
            if (!allowedDates.isNullOrEmpty() &&
                titleDateHints.isNotEmpty() &&
                titleDateHints.none { it in allowedDates } &&
                candidate.publishedDateIst !in allowedDates &&
                !isRevisionCandidate
            ) {
                continue
            }

            checked++
            val ctx = fetchYouTubeVideoContext(candidate.videoUrl, includeTranscript = false)
            if (ctx.isLiveNow || ctx.isUpcoming) {
                skipped++
                continue
            }
            val resolvedTitle = ctx.title.ifBlank { candidate.title }
            val recheck = candidate.copy(title = resolvedTitle)
            if (!isEligibleDailyClass(recheck, category)) {
                skipped++
                continue
            }

            val exactDate = resolveBestClassDate(
                title = resolvedTitle,
                watchBroadcastDateIst = ctx.broadcastDateIst,
                rssPublishedDateIst = candidate.publishedDateIst,
                allowedDates = allowedDates
            )
            if (exactDate.isBlank()) continue
            if (!allowedDates.isNullOrEmpty() && exactDate !in allowedDates) continue
            if (exactDate in matchedDates) continue

            matchedDates.add(exactDate)
            matched.add(
                candidate.copy(
                    title = resolvedTitle,
                    publishedDateIst = exactDate,
                    liveStatus = "completed"
                )
            )
            if (!allowedDates.isNullOrEmpty() && matchedDates.containsAll(allowedDates)) {
                break
            }
        }

        matched to skipped
    }

    suspend fun runSmartDailySyncCheck(
        targetDate: String,
        category: CurrentAffairCategory,
        manual: Boolean
    ): SyncCheckSummary = withContext(Dispatchers.IO) {
        val isToday = targetDate == todayDateIst()
        val afterScheduled = isAfterScheduledSyncTimeIst(category)
        val timeLabel = currentIstTimeLabel()

        if (!manual && isToday && !afterScheduled) {
            return@withContext SyncCheckSummary(
                category = category,
                targetDate = targetDate,
                checkedAtIstLabel = timeLabel,
                isAfterScheduledTimeIst = false,
                skippedCount = 0,
                matchedCandidates = emptyList(),
                statusMessageHi = "${category.labelHi}: ${category.syncTimeLabelHi} पर ऑटो-सिंक चलेगा"
            )
        }

        val (matched, skipped) = discoverCompletedDailyClasses(
            category = category,
            allowedDates = setOf(targetDate),
            maxWatchChecks = 8
        )

        val message = if (matched.isNotEmpty()) {
            "${category.channelHandle}: $targetDate की नियमित क्लास मिली ($skipped स्किप)"
        } else {
            "$targetDate को कोई नियमित दैनिक करंट अफेयर क्लास नहीं मिली — तारीख खाली रखी गई है"
        }

        SyncCheckSummary(
            category = category,
            targetDate = targetDate,
            checkedAtIstLabel = timeLabel,
            isAfterScheduledTimeIst = afterScheduled,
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

    /**
     * Compares a remote GitHub Release tag (e.g. "v1.2.0-build.14" or "v1.3.0") against the
     * installed app's tag/version so automatic in-app update prompts trigger reliably.
     */
    fun isRemoteReleaseNewer(
        remoteTag: String,
        installedTag: String,
        installedVersion: String
    ): Boolean {
        val cleanRemote = remoteTag.trim()
        if (cleanRemote.isBlank()) return false
        if (cleanRemote.equals(installedTag.trim(), ignoreCase = true)) return false

        fun parseVersionTuple(raw: String): List<Int> {
            val base = raw.lowercase(Locale.ROOT).removePrefix("v")
            val mainPart = base.substringBefore("-")
            val buildNum = Regex("build\\.(\\d+)").find(base)?.groupValues?.get(1)?.toIntOrNull() ?: 0
            val nums = mainPart.split(".").map { it.toIntOrNull() ?: 0 }
            val major = nums.getOrElse(0) { 0 }
            val minor = nums.getOrElse(1) { 0 }
            val patch = nums.getOrElse(2) { 0 }
            return listOf(major, minor, patch, buildNum)
        }

        val r = parseVersionTuple(cleanRemote)
        val installedBasis = if (installedTag.contains("build.")) installedTag else installedVersion
        val c = parseVersionTuple(installedBasis)
        for (i in 0 until 4) {
            if (r[i] != c[i]) return r[i] > c[i]
        }
        return false
    }

    private fun parseGitHubReleaseJson(
        json: JSONObject,
        cleanRepo: String,
        installedConfig: VersionConfig
    ): VersionConfig? {
        val tagName = json.optString("tag_name").trim()
        if (tagName.isBlank()) return null
        val isNewer = isRemoteReleaseNewer(
            remoteTag = tagName,
            installedTag = installedConfig.releaseTag,
            installedVersion = installedConfig.currentVersion
        )
        if (!isNewer) return null

        val releaseName = json.optString("name").trim().ifBlank { "नया अपडेट $tagName उपलब्ध है" }
        val htmlUrl = json.optString("html_url").trim()
        val rawNotes = json.optString("body").trim()

        var apkUrl = ""
        val assets = json.optJSONArray("assets")
        if (assets != null) {
            for (i in 0 until assets.length()) {
                val asset = assets.getJSONObject(i)
                val name = asset.optString("name").lowercase(Locale.ROOT)
                val url = asset.optString("browser_download_url").trim()
                if (name.endsWith(".apk") && url.isNotBlank()) {
                    apkUrl = url
                    break
                }
            }
        }

        val changelogLines = rawNotes
            .lines()
            .map { it.trim().removePrefix("-").removePrefix("*").removePrefix("•").trim() }
            .filter { it.isNotBlank() && !it.startsWith("#") }
            .take(4)
            .ifEmpty {
                listOf("नया सुधारित APK वर्ज़न ($tagName) अब सीधे डाउनलोड के लिए तैयार है।")
            }

        return VersionConfig(
            currentVersion = installedConfig.currentVersion,
            latestVersion = tagName.removePrefix("v"),
            releaseTag = tagName,
            githubRepo = cleanRepo,
            releaseTitle = releaseName,
            changelog = changelogLines,
            downloadUrl = apkUrl.ifBlank { htmlUrl }
        )
    }

    private fun resolveApkUrlFromExpandedAssets(cleanRepo: String, tagName: String): String {
        return try {
            val req = Request.Builder()
                .url("https://github.com/$cleanRepo/releases/expanded_assets/$tagName")
                .header("User-Agent", DESKTOP_USER_AGENT)
                .header("Cache-Control", "no-cache")
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return ""
                val html = resp.body?.string().orEmpty()
                val apkHref = Regex("href=\"(/[^\"]+\\.apk)\"")
                    .find(html)?.groupValues?.get(1).orEmpty()
                if (apkHref.isNotBlank()) "https://github.com$apkHref" else ""
            }
        } catch (_: Exception) {
            ""
        }
    }

    /**
     * Checks GitHub Releases for a newer APK with zero-rate-limit priority:
     * 1) Direct `releases/latest/download/version.json` (no API rate limit — works on 5G CGNAT)
     * 2) Web redirect `github.com/<repo>/releases/latest` -> tag + expanded_assets `.apk` (no API rate limit)
     * 3) GitHub REST API `/releases/latest` and `/releases?per_page=1`
     */
    suspend fun checkGitHubReleaseUpdate(
        githubRepo: String,
        installedConfig: VersionConfig
    ): VersionConfig? = withContext(Dispatchers.IO) {
        val cleanRepo = githubRepo.trim()
            .removePrefix("https://github.com/")
            .removePrefix("http://github.com/")
            .trim('/')
        if (cleanRepo.isBlank() || !cleanRepo.contains("/")) return@withContext null

        // Layer 1: Direct release asset version.json (ZERO GitHub API rate limit!)
        try {
            val req = Request.Builder()
                .url("https://github.com/$cleanRepo/releases/latest/download/version.json")
                .header("User-Agent", DESKTOP_USER_AGENT)
                .header("Cache-Control", "no-cache")
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) {
                    val body = resp.body?.string().orEmpty()
                    if (body.isNotBlank() && body.trimStart().startsWith("{")) {
                        val remote = moshi.adapter(VersionConfig::class.java).fromJson(body)
                        if (remote != null) {
                            val tag = remote.releaseTag.ifBlank { "v${remote.latestVersion}" }
                            val isNewer = isRemoteReleaseNewer(
                                remoteTag = tag,
                                installedTag = installedConfig.releaseTag,
                                installedVersion = installedConfig.currentVersion
                            )
                            if (isNewer) {
                                val resolvedApk = remote.downloadUrl.takeIf { it.endsWith(".apk") }
                                    ?: resolveApkUrlFromExpandedAssets(cleanRepo, tag)
                                    .ifBlank { "https://github.com/$cleanRepo/releases/tag/$tag" }
                                return@withContext remote.copy(
                                    currentVersion = installedConfig.currentVersion,
                                    latestVersion = tag.removePrefix("v"),
                                    releaseTag = tag,
                                    githubRepo = cleanRepo,
                                    downloadUrl = resolvedApk
                                )
                            } else {
                                return@withContext null
                            }
                        }
                    }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Direct version.json check skipped for $cleanRepo: ${e.message}")
        }

        // Layer 2: Web redirect github.com/<repo>/releases/latest (ZERO GitHub API rate limit!)
        try {
            val req = Request.Builder()
                .url("https://github.com/$cleanRepo/releases/latest")
                .header("User-Agent", DESKTOP_USER_AGENT)
                .header("Cache-Control", "no-cache")
                .build()
            httpClient.newCall(req).execute().use { resp ->
                val finalUrl = resp.request.url.toString()
                if (resp.isSuccessful && "/releases/tag/" in finalUrl) {
                    val tagName = finalUrl.substringAfter("/releases/tag/")
                        .substringBefore("?")
                        .substringBefore("#")
                        .trim()
                    if (tagName.isNotBlank()) {
                        val isNewer = isRemoteReleaseNewer(
                            remoteTag = tagName,
                            installedTag = installedConfig.releaseTag,
                            installedVersion = installedConfig.currentVersion
                        )
                        if (isNewer) {
                            val apkUrl = resolveApkUrlFromExpandedAssets(cleanRepo, tagName)
                                .ifBlank { finalUrl }
                            return@withContext VersionConfig(
                                currentVersion = installedConfig.currentVersion,
                                latestVersion = tagName.removePrefix("v"),
                                releaseTag = tagName,
                                githubRepo = cleanRepo,
                                releaseTitle = "नया अपडेट $tagName उपलब्ध है",
                                changelog = listOf("नया सुधारित APK वर्ज़न ($tagName) अब सीधे डाउनलोड के लिए तैयार है।"),
                                downloadUrl = apkUrl
                            )
                        } else {
                            return@withContext null
                        }
                    }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Web redirect release check skipped for $cleanRepo: ${e.message}")
        }

        // Layer 3: GitHub REST API (/releases/latest then /releases?per_page=1)
        val apiUrls = listOf(
            "https://api.github.com/repos/$cleanRepo/releases/latest",
            "https://api.github.com/repos/$cleanRepo/releases?per_page=1"
        )
        for (apiUrl in apiUrls) {
            try {
                val req = Request.Builder()
                    .url(apiUrl)
                    .header("Accept", "application/vnd.github+json")
                    .header("User-Agent", "CurrentAffairAndroidApp")
                    .header("Cache-Control", "no-cache")
                    .build()
                httpClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@use
                    val body = resp.body?.string().orEmpty().trim()
                    if (body.isBlank()) return@use
                    val releaseJson = if (body.startsWith("[")) {
                        JSONArray(body).optJSONObject(0)
                    } else {
                        JSONObject(body)
                    } ?: return@use
                    val parsed = parseGitHubReleaseJson(releaseJson, cleanRepo, installedConfig)
                    if (parsed != null) return@withContext parsed
                }
            } catch (e: Exception) {
                Log.w(TAG, "GitHub API release check skipped for $apiUrl: ${e.message}")
            }
        }
        null
    }

    /**
     * Converts a GitHub repository slug (e.g. `revantram/Current-affair`) into its live
     * GitHub Pages iOS/Web PWA URL (`https://revantram.github.io/Current-affair/`).
     */
    fun buildGitHubPagesWebAppUrl(githubRepo: String): String {
        val clean = githubRepo.trim()
            .removePrefix("https://github.com/")
            .removePrefix("http://github.com/")
            .trim('/')
        val parts = clean.split("/").filter { it.isNotBlank() }
        return if (parts.size >= 2) {
            "https://${parts[0].lowercase(Locale.US)}.github.io/${parts[1]}/"
        } else {
            "https://revantram.github.io/Current-affair/"
        }
    }

    /**
     * Checks whether a public web URL (such as the GitHub Pages iOS PWA URL) currently
     * responds with HTTP 2xx/3xx rather than 404.
     */
    suspend fun isUrlLive(url: String): Boolean = withContext(Dispatchers.IO) {
        if (!url.startsWith("http://", ignoreCase = true) &&
            !url.startsWith("https://", ignoreCase = true)
        ) {
            return@withContext false
        }
        return@withContext try {
            val req = Request.Builder()
                .url(url.substringBefore("#"))
                .header("User-Agent", "CurrentAffairAndroidApp")
                .header("Cache-Control", "no-cache")
                .get()
                .build()
            httpClient.newCall(req).execute().use { resp ->
                resp.isSuccessful
            }
        } catch (_: Exception) {
            false
        }
    }

    internal fun encodeBase64UrlNoPadding(bytes: ByteArray): String {
        val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"
        val out = StringBuilder(((bytes.size + 2) / 3) * 4)
        var i = 0
        while (i < bytes.size) {
            val b0 = bytes[i].toInt() and 0xFF
            val hasB1 = i + 1 < bytes.size
            val hasB2 = i + 2 < bytes.size
            val b1 = if (hasB1) bytes[i + 1].toInt() and 0xFF else 0
            val b2 = if (hasB2) bytes[i + 2].toInt() and 0xFF else 0
            out.append(alphabet[b0 ushr 2])
            out.append(alphabet[((b0 and 0x03) shl 4) or (b1 ushr 4)])
            if (hasB1) out.append(alphabet[((b1 and 0x0F) shl 2) or (b2 ushr 6)])
            if (hasB2) out.append(alphabet[b2 and 0x3F])
            i += 3
        }
        return out.toString()
    }

    internal data class ShareWebItemPayload(
        val id: String,
        val title: String,
        val question: String,
        val answer: String,
        val detail: String
    )

    internal data class ShareWebRecordPayload(
        val id: String,
        val date: String,
        val category: String,
        val videoUrl: String,
        val createdAt: Long,
        val items: List<ShareWebItemPayload>
    )

    internal data class ShareWebEnvelopePayload(
        val records: List<ShareWebRecordPayload>
    )

    /**
     * Compresses [records] into a `#s=<gzip-base64url>` hash fragment readable by `docs/index.html`
     * so shared iOS links load today's Current Affairs immediately in Safari.
     */
    fun buildShareableWebPayloadFragment(
        records: List<DailyRecord>,
        maxEncodedLength: Int = 3600
    ): String {
        val valid = records.filter { it.items.isNotEmpty() }
        if (valid.isEmpty()) return ""

        val adapter = moshi.adapter(ShareWebEnvelopePayload::class.java)
        fun encodeSubset(subset: List<DailyRecord>): String {
            val payload = ShareWebEnvelopePayload(
                records = subset.map { rec ->
                    ShareWebRecordPayload(
                        id = rec.id,
                        date = rec.date,
                        category = rec.category,
                        videoUrl = rec.videoUrl,
                        createdAt = rec.createdAtMillis,
                        items = rec.items.map { item ->
                            ShareWebItemPayload(
                                id = item.id,
                                title = item.title,
                                question = item.question,
                                answer = item.answer,
                                detail = item.detail
                            )
                        }
                    )
                }
            )
            val jsonBytes = adapter.toJson(payload).toByteArray(Charsets.UTF_8)
            val baos = java.io.ByteArrayOutputStream()
            java.util.zip.GZIPOutputStream(baos).use { gz -> gz.write(jsonBytes) }
            return encodeBase64UrlNoPadding(baos.toByteArray())
        }

        for (count in valid.size downTo 1) {
            val enc = encodeSubset(valid.take(count))
            if (enc.length <= maxEncodedLength) return "#s=$enc"
        }

        val primary = valid.first()
        for (count in (primary.items.size - 1) downTo 1) {
            val trimmed = primary.copy(items = primary.items.take(count))
            val enc = encodeSubset(listOf(trimmed))
            if (enc.length <= maxEncodedLength) return "#s=$enc"
        }
        return ""
    }

    internal fun decodeBase64UrlNoPadding(encoded: String): ByteArray {
        val clean = encoded.trim()
            .replace('-', '+')
            .replace('_', '/')
        val padLen = (4 - (clean.length % 4)) % 4
        val padded = clean + "=".repeat(padLen)
        return android.util.Base64.decode(padded, android.util.Base64.DEFAULT)
    }

    /**
     * Pure-Kotlin base64url decoder usable on JVM unit tests (even without Android Base64 shadows).
     */
    internal fun decodeBase64UrlPureJvm(encoded: String): ByteArray {
        val clean = encoded.trim()
            .replace('-', '+')
            .replace('_', '/')
        val padLen = (4 - (clean.length % 4)) % 4
        return java.util.Base64.getDecoder().decode(clean + "=".repeat(padLen))
    }

    /**
     * Inverse of [buildShareableWebPayloadFragment]: decodes any `#s=<gzip-base64url>` share link
     * generated by Android or iOS/Web back into [DailyRecord] items for instant cross-device transfer.
     */
    fun decodeShareableWebPayloadFragment(rawInput: String): List<DailyRecord> {
        val markerIdx = rawInput.indexOf("#s=")
        val fragment = when {
            markerIdx >= 0 -> rawInput.substring(markerIdx + 3)
            rawInput.trim().startsWith("H4sI") -> rawInput.trim()
            else -> return emptyList()
        }.substringBefore("&").substringBefore(" ").substringBefore("\n").trim()
        if (fragment.isBlank()) return emptyList()

        return runCatching {
            val bytes = decodeBase64UrlPureJvm(fragment)
            val jsonText = if (bytes.size >= 2 &&
                (bytes[0].toInt() and 0xFF) == 0x1F &&
                (bytes[1].toInt() and 0xFF) == 0x8B
            ) {
                java.util.zip.GZIPInputStream(java.io.ByteArrayInputStream(bytes))
                    .bufferedReader(Charsets.UTF_8)
                    .use { it.readText() }
            } else {
                String(bytes, Charsets.UTF_8)
            }
            val adapter = moshi.adapter(ShareWebEnvelopePayload::class.java)
            val envelope = adapter.fromJson(jsonText) ?: return emptyList()
            val now = System.currentTimeMillis()
            envelope.records.mapNotNull { rec ->
                val cat = CurrentAffairCategory.fromWire(rec.category)
                val cleanItems = rec.items.mapIndexed { idx, it ->
                    QaItem(
                        id = it.id.ifBlank { "imp_${rec.date}_${cat.wireValue}_${idx + 1}" },
                        title = it.title,
                        question = it.question,
                        answer = it.answer,
                        detail = it.detail
                    )
                }.filterNot { isCorruptedNonCurrentAffairsItem(it) }
                if (cleanItems.isEmpty() || !rec.date.matches(Regex("^\\d{4}-\\d{2}-\\d{2}$"))) {
                    null
                } else {
                    DailyRecord(
                        id = "${rec.date}_${cat.wireValue}",
                        date = rec.date,
                        category = cat.wireValue,
                        videoId = extractYouTubeVideoId(rec.videoUrl),
                        videoUrl = rec.videoUrl,
                        items = cleanItems,
                        createdAtMillis = rec.createdAt.takeIf { it > 0L } ?: now,
                        updatedAtMillis = now
                    )
                }
            }
        }.getOrElse {
            Log.w(TAG, "decodeShareableWebPayloadFragment failed: ${it.message}")
            emptyList()
        }
    }

    internal data class CloudSyncPinDto(
        val id: String? = null,
        val itemId: String? = null,
        val date: String? = null,
        val category: String? = null,
        val title: String? = null,
        val question: String? = null,
        val answer: String? = null,
        val detail: String? = null,
        val videoUrl: String? = null,
        val createdAt: Long? = null
    )

    internal data class CloudSyncItemDto(
        val id: String? = null,
        val title: String? = null,
        val question: String? = null,
        val answer: String? = null,
        val detail: String? = null
    )

    internal data class CloudSyncRecordDto(
        val id: String? = null,
        val date: String? = null,
        val category: String? = null,
        val videoUrl: String? = null,
        val createdAt: Long? = null,
        val updatedAt: Long? = null,
        val items: List<CloudSyncItemDto>? = null
    )

    internal data class CloudSyncSnapshotDto(
        val updatedAt: Long? = null,
        val records: List<CloudSyncRecordDto>? = null,
        val pins: List<CloudSyncPinDto>? = null,
        val deletedRecords: Map<String, Long>? = null,
        val deletedPins: Map<String, Long>? = null,
        val theme: String? = null,
        val font: String? = null
    )

    data class CloudSyncSnapshot(
        val updatedAt: Long = 0L,
        val records: List<DailyRecord> = emptyList(),
        val pins: List<PinnedItem> = emptyList(),
        val deletedRecords: Map<String, Long> = emptyMap(),
        val deletedPins: Map<String, Long> = emptyMap(),
        val theme: String = "",
        val font: String = ""
    )

    private val tombstoneMapAdapter by lazy {
        val type = com.squareup.moshi.Types.newParameterizedType(
            Map::class.java,
            String::class.java,
            java.lang.Long::class.java
        )
        moshi.adapter<Map<String, Long>>(type)
    }

    fun parseTombstonesJson(rawJson: String): Map<String, Long> {
        if (rawJson.isBlank()) return emptyMap()
        return runCatching {
            val decoded = tombstoneMapAdapter.fromJson(rawJson).orEmpty()
            decoded.filter { (k, v) -> k.isNotBlank() && v > 0L }
        }.getOrElse { emptyMap() }
    }

    fun serializeTombstonesJson(tombstones: Map<String, Long>): String {
        return runCatching {
            tombstoneMapAdapter.toJson(tombstones)
        }.getOrElse { "{}" }
    }

    fun mergeTombstones(
        local: Map<String, Long>,
        remote: Map<String, Long>,
        nowMillis: Long = System.currentTimeMillis(),
        maxAgeMillis: Long = 7L * 24L * 60L * 60L * 1000L
    ): Map<String, Long> {
        val merged = mutableMapOf<String, Long>()
        (local.keys + remote.keys).forEach { key ->
            val maxTs = maxOf(local[key] ?: 0L, remote[key] ?: 0L)
            if (maxTs > 0L && (nowMillis - maxTs) <= maxAgeMillis) {
                merged[key] = maxTs
            }
        }
        return merged
    }

    fun mergeCloudRecords(
        localRecords: List<DailyRecord>,
        remoteRecords: List<DailyRecord>,
        tombstones: Map<String, Long>
    ): List<DailyRecord> {
        val byId = linkedMapOf<String, DailyRecord>()
        fun acceptCandidate(cand: DailyRecord) {
            if (cand.id.isBlank() || cand.items.isEmpty()) return
            val deletedAt = tombstones[cand.id] ?: 0L
            if (deletedAt > 0L && deletedAt >= cand.updatedAtMillis) {
                return
            }
            val existing = byId[cand.id]
            if (existing == null) {
                byId[cand.id] = cand
            } else if (cand.updatedAtMillis > existing.updatedAtMillis ||
                (cand.updatedAtMillis == existing.updatedAtMillis && cand.items.size > existing.items.size)
            ) {
                byId[cand.id] = cand.copy(
                    videoUrl = cand.videoUrl.ifBlank { existing.videoUrl },
                    createdAtMillis = minOf(cand.createdAtMillis, existing.createdAtMillis)
                )
            }
        }
        localRecords.forEach(::acceptCandidate)
        remoteRecords.forEach(::acceptCandidate)
        return byId.values.sortedWith(compareByDescending<DailyRecord> { it.date }.thenByDescending { it.category })
    }

    fun mergePins(
        localPins: List<PinnedItem>,
        remotePins: List<PinnedItem>,
        deletedPins: Map<String, Long>
    ): List<PinnedItem> {
        val byKey = linkedMapOf<String, PinnedItem>()
        fun acceptPin(pin: PinnedItem) {
            val key = pin.id.ifBlank { pin.itemId }.trim()
            if (key.isBlank()) return
            val delTs = maxOf(
                deletedPins[key] ?: 0L,
                if (pin.itemId.isNotBlank()) deletedPins[pin.itemId] ?: 0L else 0L
            )
            if (delTs > 0L && delTs >= pin.createdAtMillis) return
            val existing = byKey[key]
            if (existing == null || pin.createdAtMillis > existing.createdAtMillis) {
                byKey[key] = pin
            }
        }
        localPins.forEach(::acceptPin)
        remotePins.forEach(::acceptPin)
        return byKey.values.sortedByDescending { it.createdAtMillis }
    }

    fun parseCloudSyncSnapshotJson(rawJson: String): CloudSyncSnapshot? {
        if (rawJson.isBlank()) return null
        return runCatching {
            val dto = moshi.adapter(CloudSyncSnapshotDto::class.java).fromJson(rawJson) ?: return null
            val now = System.currentTimeMillis()
            val records = dto.records.orEmpty().mapNotNull { r ->
                val date = r.date.orEmpty().trim()
                val cat = CurrentAffairCategory.fromWire(r.category.orEmpty())
                val id = r.id.orEmpty().trim().ifBlank { "${date}_${cat.wireValue}" }
                val videoUrl = r.videoUrl.orEmpty().trim()
                val createdAt = r.createdAt ?: now
                val recUpdatedAt = r.updatedAt ?: createdAt
                val items = r.items.orEmpty().mapIndexedNotNull { j, it ->
                    val qa = QaItem(
                        id = it.id.orEmpty().ifBlank { "sync_${date}_${cat.wireValue}_${j + 1}" },
                        title = it.title.orEmpty(),
                        question = it.question.orEmpty(),
                        answer = it.answer.orEmpty(),
                        detail = it.detail.orEmpty()
                    )
                    if (qa.question.isNotBlank() && qa.answer.isNotBlank() && !isCorruptedNonCurrentAffairsItem(qa)) {
                        qa
                    } else {
                        null
                    }
                }
                if (date.matches(Regex("^\\d{4}-\\d{2}-\\d{2}$")) && items.isNotEmpty()) {
                    DailyRecord(
                        id = id,
                        date = date,
                        category = cat.wireValue,
                        videoId = extractYouTubeVideoId(videoUrl).ifBlank { id },
                        videoUrl = videoUrl,
                        items = items,
                        createdAtMillis = createdAt,
                        updatedAtMillis = recUpdatedAt
                    )
                } else {
                    null
                }
            }
            val pins = dto.pins.orEmpty().mapNotNull { p ->
                val pid = p.id.orEmpty().trim()
                if (pid.isBlank()) return@mapNotNull null
                PinnedItem(
                    id = pid,
                    itemId = p.itemId.orEmpty().ifBlank { pid },
                    date = p.date.orEmpty(),
                    category = p.category.orEmpty(),
                    title = p.title.orEmpty(),
                    question = p.question.orEmpty(),
                    answer = p.answer.orEmpty(),
                    detail = p.detail.orEmpty(),
                    videoUrl = p.videoUrl.orEmpty(),
                    createdAtMillis = p.createdAt ?: now
                )
            }
            val deletedMap = dto.deletedRecords.orEmpty()
                .filter { (k, v) -> k.isNotBlank() && v > 0L }
            val deletedPinsMap = dto.deletedPins.orEmpty()
                .filter { (k, v) -> k.isNotBlank() && v > 0L }
            CloudSyncSnapshot(
                updatedAt = dto.updatedAt ?: 0L,
                records = records,
                pins = pins,
                deletedRecords = deletedMap,
                deletedPins = deletedPinsMap,
                theme = dto.theme.orEmpty().trim(),
                font = dto.font.orEmpty().trim()
            )
        }.getOrElse {
            runCatching { Log.w(TAG, "parseCloudSyncSnapshotJson failed: ${it.message}") }
            null
        }
    }

    fun serializeCloudSyncSnapshotJson(snapshot: CloudSyncSnapshot): String {
        val dto = CloudSyncSnapshotDto(
            updatedAt = snapshot.updatedAt,
            records = snapshot.records.map { rec ->
                CloudSyncRecordDto(
                    id = rec.id,
                    date = rec.date,
                    category = rec.category,
                    videoUrl = rec.videoUrl,
                    createdAt = rec.createdAtMillis,
                    updatedAt = rec.updatedAtMillis,
                    items = rec.items.map { item ->
                        CloudSyncItemDto(
                            id = item.id,
                            title = item.title,
                            question = item.question,
                            answer = item.answer,
                            detail = item.detail
                        )
                    }
                )
            },
            pins = snapshot.pins.map { pin ->
                CloudSyncPinDto(
                    id = pin.id,
                    itemId = pin.itemId,
                    date = pin.date,
                    category = pin.category,
                    title = pin.title,
                    question = pin.question,
                    answer = pin.answer,
                    detail = pin.detail,
                    videoUrl = pin.videoUrl,
                    createdAt = pin.createdAtMillis
                )
            },
            deletedRecords = snapshot.deletedRecords,
            deletedPins = snapshot.deletedPins,
            theme = snapshot.theme,
            font = snapshot.font
        )
        return moshi.adapter(CloudSyncSnapshotDto::class.java).indent("  ").toJson(dto) + "\n"
    }

    private fun cleanRepoSlug(githubRepo: String): String =
        githubRepo.trim()
            .removePrefix("https://github.com/")
            .removePrefix("http://github.com/")
            .trim('/')
            .ifBlank { "revantram/Current-affair" }

    private fun fetchJsonFileWithPagesFallback(
        cleanRepo: String,
        relPath: String
    ): String? {
        val pagesBase = buildGitHubPagesWebAppUrl(cleanRepo).trimEnd('/')
        val urls = listOf(
            "https://raw.githubusercontent.com/$cleanRepo/main/$relPath?t=${System.currentTimeMillis()}",
            "$pagesBase/${relPath.removePrefix("docs/")}?t=${System.currentTimeMillis()}"
        )
        for (url in urls) {
            try {
                val req = Request.Builder()
                    .url(url)
                    .header("User-Agent", DESKTOP_USER_AGENT)
                    .header("Cache-Control", "no-cache")
                    .build()
                httpClient.newCall(req).execute().use { resp ->
                    if (resp.isSuccessful) {
                        val body = resp.body?.string().orEmpty()
                        if (body.trimStart().startsWith("{")) return body
                    }
                }
            } catch (_: Exception) {
            }
        }
        return null
    }

    /**
     * Fetches the shared official daily Q&As from `docs/data/latest.json` so Android and iOS
     * share any server-synced updates seamlessly.
     */
    suspend fun fetchRemoteFeedRecords(githubRepo: String): List<DailyRecord> = withContext(Dispatchers.IO) {
        val cleanRepo = cleanRepoSlug(githubRepo)
        val raw = fetchJsonFileWithPagesFallback(cleanRepo, "docs/data/latest.json")
            ?: return@withContext emptyList()
        val parsed = parseCloudSyncSnapshotJson(raw) ?: return@withContext emptyList()
        parsed.records
    }

    /**
     * Fetches `docs/data/cloud_sync.json`. When [githubToken] is present, reads via GitHub Contents API
     * (zero CDN delay, immediate iOS ↔ Android bidirectional sync); otherwise reads public raw/Pages URL.
     */
    suspend fun fetchCloudSyncSnapshot(
        githubRepo: String,
        githubToken: String = ""
    ): Pair<CloudSyncSnapshot?, String?> = withContext(Dispatchers.IO) {
        val cleanRepo = cleanRepoSlug(githubRepo)
        val token = githubToken.trim()
        if (token.isNotBlank()) {
            try {
                val apiUrl = "https://api.github.com/repos/$cleanRepo/contents/docs/data/cloud_sync.json"
                val req = Request.Builder()
                    .url(apiUrl)
                    .header("Authorization", "Bearer $token")
                    .header("Accept", "application/vnd.github+json")
                    .header("User-Agent", "CurrentAffairAndroidApp")
                    .header("Cache-Control", "no-cache")
                    .build()
                httpClient.newCall(req).execute().use { resp ->
                    if (resp.isSuccessful) {
                        val body = resp.body?.string().orEmpty()
                        val meta = JSONObject(body)
                        val sha = meta.optString("sha").trim().ifBlank { null }
                        val encodedContent = meta.optString("content").replace("\n", "").trim()
                        if (encodedContent.isNotBlank()) {
                            val decodedBytes = java.util.Base64.getDecoder().decode(encodedContent)
                            val snap = parseCloudSyncSnapshotJson(String(decodedBytes, Charsets.UTF_8))
                            return@withContext snap to sha
                        }
                        return@withContext null to sha
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "GitHub API cloud_sync read skipped: ${e.message}")
            }
        }
        val raw = fetchJsonFileWithPagesFallback(cleanRepo, "docs/data/cloud_sync.json")
        (raw?.let { parseCloudSyncSnapshotJson(it) }) to null
    }

    /**
     * Pushes bidirectional cross-device state (`cloud_sync.json`) to GitHub Contents API using the
     * user's Fine-grained PAT, merging against any newer iOS edits before writing.
     */
    suspend fun pushCloudSyncSnapshot(
        githubRepo: String,
        githubToken: String,
        localSnapshot: CloudSyncSnapshot
    ): Result<CloudSyncSnapshot> = withContext(Dispatchers.IO) {
        val cleanRepo = cleanRepoSlug(githubRepo)
        val token = githubToken.trim()
        if (token.isBlank()) {
            return@withContext Result.failure(IllegalStateException("GitHub Sync Token नहीं मिला"))
        }

        val apiUrl = "https://api.github.com/repos/$cleanRepo/contents/docs/data/cloud_sync.json"
        repeat(2) { attempt ->
            val (remoteSnap, remoteSha) = fetchCloudSyncSnapshot(cleanRepo, token)
            val now = System.currentTimeMillis()
            val mergedTombstones = mergeTombstones(
                local = localSnapshot.deletedRecords,
                remote = remoteSnap?.deletedRecords.orEmpty(),
                nowMillis = now
            )
            val mergedPinTombstones = mergeTombstones(
                local = localSnapshot.deletedPins,
                remote = remoteSnap?.deletedPins.orEmpty(),
                nowMillis = now
            )
            val mergedRecords = mergeCloudRecords(
                localRecords = localSnapshot.records,
                remoteRecords = remoteSnap?.records.orEmpty(),
                tombstones = mergedTombstones
            )
            val mergedPins = mergePins(
                localPins = localSnapshot.pins,
                remotePins = remoteSnap?.pins.orEmpty(),
                deletedPins = mergedPinTombstones
            )

            val mergedSnapshot = CloudSyncSnapshot(
                updatedAt = now,
                records = mergedRecords,
                pins = mergedPins,
                deletedRecords = mergedTombstones,
                deletedPins = mergedPinTombstones,
                theme = localSnapshot.theme.ifBlank { remoteSnap?.theme.orEmpty() },
                font = localSnapshot.font.ifBlank { remoteSnap?.font.orEmpty() }
            )

            val jsonText = serializeCloudSyncSnapshotJson(mergedSnapshot)
            val b64 = java.util.Base64.getEncoder().encodeToString(jsonText.toByteArray(Charsets.UTF_8))
            val putBody = JSONObject().apply {
                put("message", "sync: cross-device cloud sync [skip ci]")
                put("content", b64)
                if (!remoteSha.isNullOrBlank()) {
                    put("sha", remoteSha)
                }
            }
            val req = Request.Builder()
                .url(apiUrl)
                .header("Authorization", "Bearer $token")
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "CurrentAffairAndroidApp")
                .put(putBody.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()
            try {
                httpClient.newCall(req).execute().use { resp ->
                    if (resp.isSuccessful) {
                        return@withContext Result.success(mergedSnapshot)
                    }
                    if (resp.code == 409 && attempt == 0) {
                        return@repeat
                    }
                    val err = resp.body?.string()?.take(180).orEmpty()
                    return@withContext Result.failure(
                        IllegalStateException("GitHub Sync HTTP ${resp.code}: $err")
                    )
                }
            } catch (e: Exception) {
                if (attempt == 1) return@withContext Result.failure(e)
            }
        }
        Result.failure(IllegalStateException("GitHub Cloud Sync retry exhausted"))
    }

    suspend fun triggerServerWebSyncWorkflow(
        githubRepo: String,
        githubToken: String
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val cleanRepo = cleanRepoSlug(githubRepo)
        val token = githubToken.trim()
        if (token.isBlank()) {
            return@withContext Result.failure(IllegalStateException("कृपया पहले ऊपर GitHub Sync Token सेव करें"))
        }
        val apiUrl = "https://api.github.com/repos/$cleanRepo/actions/workflows/daily-web-sync.yml/dispatches"
        val body = JSONObject().put("ref", "main").toString()
            .toRequestBody("application/json; charset=utf-8".toMediaType())
        val req = Request.Builder()
            .url(apiUrl)
            .header("Authorization", "Bearer $token")
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "CurrentAffairAndroidApp")
            .post(body)
            .build()
        try {
            httpClient.newCall(req).execute().use { resp ->
                if (resp.isSuccessful || resp.code == 204) {
                    Result.success(Unit)
                } else {
                    Result.failure(
                        IllegalStateException("टोकन में Actions (Read & Write) अनुमति जांचें (HTTP ${resp.code})")
                    )
                }
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
}
