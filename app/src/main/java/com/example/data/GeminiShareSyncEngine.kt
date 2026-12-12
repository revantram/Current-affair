package com.example.data

import android.annotation.SuppressLint
import android.content.Context
import android.os.Build
import android.util.Log
import android.view.View
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import java.util.Calendar
import java.util.TimeZone
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume

private const val TAG = "GeminiShareSync"

data class ParsedGeminiBatch(
    val date: String,
    val category: CurrentAffairCategory,
    val items: List<QaItem>
)

/**
 * Loads a public Google Gemini Share conversation link (`https://share.gemini.google/...` or
 * `https://gemini.google.com/share/...`) using Android's built-in WebView so the SPA renders
 * completely, then extracts and splits Rajasthan & National/International Hindi Q&As into
 * clean 4-line records ready for 1-tap copy inside the app.
 */
object GeminiShareSyncEngine {

    const val DEFAULT_GEMINI_SHARE_URL = "https://share.gemini.google/ssF5SxSPJXSj"

    private val GEMINI_SHARE_URL_REGEX = Regex(
        pattern = "https?://(?:share\\.gemini\\.google/[A-Za-z0-9_\\-]+|gemini\\.google\\.com/share/[A-Za-z0-9_\\-]+)",
        option = RegexOption.IGNORE_CASE
    )

    private val GEMINI_CHROME_LINES = setOf(
        "gemini",
        "sign in",
        "साइन इन करें",
        "try gemini",
        "ask gemini",
        "published using google gemini",
        "created with gemini",
        "opens in a new window",
        "show thinking",
        "hide thinking",
        "about gemini",
        "privacy",
        "terms",
        "google terms",
        "copy",
        "share",
        "more",
        "export to docs",
        "draft in gmail",
        "listen",
        "regenerate",
        "good response",
        "bad response",
        "skip to main content",
        "something went wrong"
    )

    private val RAJASTHAN_SECTION_REGEX = Regex(
        pattern = "(?:राजस्थान\\s*(?:करंट|समसामयिक|विशेष|समाचार|के\\s*प्रमुख)|rajasthan\\s*(?:current|special|news))",
        option = RegexOption.IGNORE_CASE
    )

    private val NATIONAL_SECTION_REGEX = Regex(
        pattern = "(?:राष्ट्रीय\\s*(?:एवं|और|व|/|-)\\s*(?:अंतर्राष्ट्रीय|अन्तर्राष्ट्रीय)|राष्ट्रीय\\s*(?:करंट|समसामयिक)|अंतर्राष्ट्रीय\\s*(?:करंट|समसामयिक)|भारत\\s*(?:एवं|और)\\s*विश्व|national\\s*(?:&|and|/)\\s*international|national\\s*current)",
        option = RegexOption.IGNORE_CASE
    )

    private val RAJASTHAN_CONTENT_MARKERS = listOf(
        "राजस्थान", "जयपुर", "जोधपुर", "उदयपुर", "बीकानेर", "कोटा", "अजमेर", "भरतपुर",
        "अलवर", "सीकर", "झुंझुनूं", "बाड़मेर", "जैसलमेर", "पाली", "नागौर", "भीलवाड़ा",
        "चित्तौड़गढ़", "बांसवाड़ा", "डूंगरपुर", "श्रीगंगानगर", "हनुमानगढ़", "चूरू", "दौसा",
        "भजनलाल", "rpsc", "ras", "मेवाड़", "मारवाड़", "हाड़ौती", "शेखावाटी", "थार",
        "राजस्थानी", "प्रवासी राजस्थानी", "rajasthan", "jaipur", "jodhpur", "udaipur"
    )

    private val DEVANAGARI_REGEX = Regex("[\\u0900-\\u097F]")

    fun extractGeminiShareUrl(text: String): String? {
        return GEMINI_SHARE_URL_REGEX.find(text.trim())?.value
    }

    fun isGeminiShareUrl(url: String): Boolean {
        return extractGeminiShareUrl(url) != null
    }

    private val shareHttpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .followRedirects(true)
            .followSslRedirects(true)
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .callTimeout(12, TimeUnit.SECONDS)
            .build()
    }

    private suspend fun fetchShareTextViaOkHttp(cleanUrl: String): String = withContext(Dispatchers.IO) {
        try {
            val req = Request.Builder()
                .url(cleanUrl)
                .header(
                    "User-Agent",
                    "Mozilla/5.0 (Linux; Android 15; Pixel 9) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
                )
                .header("Accept-Language", "hi-IN,hi;q=0.9,en;q=0.8")
                .build()
            shareHttpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@withContext ""
                val html = resp.body?.string().orEmpty()
                if (html.isBlank()) return@withContext ""
                // Extract any Devanagari / Q&A blocks embedded in SSR HTML or AF_initDataCallback strings
                val unescaped = html
                    .replace("\\n", "\n")
                    .replace("\\u003c", "<")
                    .replace("\\u003e", ">")
                    .replace("\\\"", "\"")
                val strippedTags = unescaped
                    .replace(Regex("<script[^>]*>.*?</script>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)), "\n")
                    .replace(Regex("<style[^>]*>.*?</style>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)), "\n")
                    .replace(Regex("<[^>]+>"), "\n")
                val cleaned = stripGeminiChromeLines(strippedTags)
                if (hasMeaningfulCurrentAffairsText(cleaned)) cleaned else ""
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "OkHttp pre-fetch for Gemini Share URL failed: ${e.message}")
            ""
        }
    }

    /**
     * Loads a public Gemini Share URL:
     * 1) First tries lightweight OkHttp (zero Chromium renderer overhead / crash risk).
     * 2) On explicit user tap (`allowWebViewFallback = true`), renders in an offscreen software-layer
     *    WebView with `onRenderProcessGone` crash protection so SPA content hydrates safely.
     */
    @SuppressLint("SetJavaScriptEnabled")
    suspend fun extractTextFromGeminiShareUrl(
        context: Context,
        shareUrl: String,
        timeoutMs: Long = 16_000L,
        allowWebViewFallback: Boolean = true
    ): String {
        val cleanUrl = extractGeminiShareUrl(shareUrl)
            ?: throw IllegalArgumentException("कृपया मान्य Gemini शेयर लिंक डालें (https://share.gemini.google/...)।")

        val httpText = fetchShareTextViaOkHttp(cleanUrl)
        if (httpText.isNotBlank()) {
            return httpText
        }
        if (!allowWebViewFallback) {
            return ""
        }

        return withTimeout(timeoutMs) {
            withContext(Dispatchers.Main) {
                var webView: WebView? = null
                try {
                    val wv = WebView(context.applicationContext)
                    webView = wv
                    // Software layer avoids GPU rendernode errors on emulators and low-RAM devices
                    wv.setLayerType(View.LAYER_TYPE_SOFTWARE, null)

                    var pageFinished = false
                    var rendererGone = false
                    var lastHttpError: String? = null

                    wv.settings.apply {
                        javaScriptEnabled = true
                        domStorageEnabled = true
                        loadsImagesAutomatically = false
                        blockNetworkImage = true
                        cacheMode = WebSettings.LOAD_NO_CACHE
                        userAgentString =
                            "Mozilla/5.0 (Linux; Android 15; Pixel 9) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
                    }

                    wv.webViewClient = object : WebViewClient() {
                        override fun onPageFinished(view: WebView?, url: String?) {
                            pageFinished = true
                        }

                        override fun onReceivedError(
                            view: WebView?,
                            request: WebResourceRequest?,
                            error: WebResourceError?
                        ) {
                            if (request?.isForMainFrame == true) {
                                lastHttpError = error?.description?.toString()
                            }
                        }

                        override fun onRenderProcessGone(
                            view: WebView?,
                            detail: RenderProcessGoneDetail?
                        ): Boolean {
                            Log.w(TAG, "WebView renderer exited cleanly; handling without app crash")
                            rendererGone = true
                            runCatching { view?.destroy() }
                            if (webView === view) webView = null
                            return true
                        }
                    }

                    wv.loadUrl(cleanUrl)

                    var bestText = ""
                    var stablePolls = 0
                    val maxPolls = 20

                    for (attempt in 0 until maxPolls) {
                        delay(600L)
                        if (rendererGone || webView == null) break
                        if (attempt < 2 && !pageFinished) continue

                        val jsText = evalBodyInnerText(wv)
                        val stripped = stripGeminiChromeLines(jsText)

                        if (stripped.length > bestText.length) {
                            bestText = stripped
                            stablePolls = 0
                        } else if (stripped.isNotBlank() && stripped.length == bestText.length) {
                            stablePolls++
                        }

                        val hasQaContent = hasMeaningfulCurrentAffairsText(bestText)
                        if (hasQaContent && (stablePolls >= 2 || bestText.length >= 1200)) {
                            break
                        }
                        if (pageFinished && attempt >= 10 && stablePolls >= 3 && bestText.length >= 120) {
                            break
                        }
                    }

                    if (!hasMeaningfulCurrentAffairsText(bestText)) {
                        val lower = bestText.lowercase()
                        when {
                            rendererGone ->
                                throw IllegalStateException("Gemini वेब पेज इस डिवाइस पर लोड नहीं हुआ। Gemini ऐप से सीधे Share → करंट अफेयर करें।")
                            !lastHttpError.isNullOrBlank() ->
                                throw IllegalStateException("Gemini शेयर लिंक लोड नहीं हुआ ($lastHttpError)। इंटरनेट जांचें।")
                            "sign in" in lower || "साइन इन" in lower ->
                                throw IllegalStateException("यह Gemini लिंक पब्लिक नहीं है या लॉगिन मांग रहा है। Gemini में नया पब्लिक शेयर लिंक बनाएं।")
                            else ->
                                throw IllegalStateException("इस Gemini शेयर लिंक में अभी कोई करंट अफेयर प्रश्न नहीं मिले। Gemini ऐप से सीधे Share → करंट अफेयर भी कर सकते हैं।")
                        }
                    }

                    bestText
                } finally {
                    withContext(NonCancellable + Dispatchers.Main) {
                        runCatching {
                            webView?.stopLoading()
                            webView?.destroy()
                        }
                    }
                }
            }
        }
    }

    private suspend fun evalBodyInnerText(webView: WebView): String =
        suspendCancellableCoroutine { cont ->
            try {
                webView.evaluateJavascript(
                    "(function(){ return (document.body && document.body.innerText) ? document.body.innerText : ''; })()"
                ) { raw ->
                    if (!cont.isActive) return@evaluateJavascript
                    val decoded = decodeJsString(raw)
                    cont.resume(decoded)
                }
            } catch (e: Exception) {
                Log.w(TAG, "WebView JS eval failed", e)
                if (cont.isActive) cont.resume("")
            }
        }

    internal fun decodeJsString(raw: String?): String {
        if (raw.isNullOrBlank() || raw == "null") return ""
        return try {
            JSONArray("[$raw]").optString(0, "")
        } catch (_: Exception) {
            raw.trim('"')
                .replace("\\n", "\n")
                .replace("\\t", "\t")
                .replace("\\\"", "\"")
        }
    }

    private fun hasMeaningfulCurrentAffairsText(text: String): Boolean {
        if (text.length < 100) return false
        val hasDevanagari = DEVANAGARI_REGEX.containsMatchIn(text)
        val hasMarkers = text.contains("प्रश्न") ||
            text.contains("उत्तर") ||
            text.contains("विवरण") ||
            text.contains("व्याख्या") ||
            text.contains("राजस्थान") ||
            text.contains("करंट") ||
            text.contains("राष्ट्रीय") ||
            Regex("(?m)^\\s*(?:Q\\.?\\s*\\d+|\\d+\\.)\\s+.{10,}").containsMatchIn(text)
        return hasDevanagari && hasMarkers
    }

    internal fun stripGeminiChromeLines(rawText: String): String {
        return rawText
            .replace("\r\n", "\n")
            .replace("\r", "\n")
            .lines()
            .map { it.trim() }
            .filter { line ->
                if (line.isEmpty()) return@filter true
                val lower = line.lowercase()
                if (lower in GEMINI_CHROME_LINES) return@filter false
                if (lower.startsWith("gemini can make mistakes") ||
                    lower.startsWith("google privacy") ||
                    lower.startsWith("created with gemini") ||
                    lower.startsWith("published with gemini") ||
                    lower.startsWith("gemini से गलतियाँ हो सकती हैं")
                ) {
                    return@filter false
                }
                true
            }
            .joinToString("\n")
            .replace(Regex("\n{3,}"), "\n\n")
            .trim()
    }

    /**
     * Parses a Gemini chat transcript (containing Rajasthan and/or National & International
     * Current Affairs, optionally across multiple dated turns) into clean category+date batches.
     */
    fun parseGeminiChatIntoCategoryRecords(
        rawText: String,
        fallbackDate: String = SyncAndVersionEngine.todayDateIst()
    ): List<ParsedGeminiBatch> {
        val cleaned = stripGeminiChromeLines(rawText)
            .replace("**", "")
            .replace("###", "")
            .replace("##", "")
            .trim()
        if (cleaned.isBlank()) return emptyList()

        val fallbackYear = fallbackDate.substringBefore("-").toIntOrNull()
            ?: Calendar.getInstance(TimeZone.getTimeZone("Asia/Kolkata")).get(Calendar.YEAR)

        val buckets = linkedMapOf<Pair<String, CurrentAffairCategory?>, StringBuilder>()
        var currentDate = fallbackDate
        var currentCategory: CurrentAffairCategory? = null
        var sawExplicitHeading = false

        for (rawLine in cleaned.lines()) {
            val line = rawLine.trim()
            if (line.isEmpty()) {
                buckets.getOrPut(currentDate to currentCategory) { StringBuilder() }.append('\n')
                continue
            }

            // Skip short conversational prompt echoes like "आज के करंट अफेयर बताओ"
            if (isPromptEchoLine(line)) continue

            // Check if a short heading line updates the date
            if (line.length <= 120) {
                val headingDate = SyncAndVersionEngine.extractDateFromTitle(line, fallbackYear)
                if (headingDate != null && isLikelyHeaderLine(line)) {
                    currentDate = headingDate
                }
            }

            // Check if a heading switches section between Rajasthan and National/International
            val detectedSection = detectSectionHeading(line)
            if (detectedSection != null) {
                currentCategory = detectedSection
                sawExplicitHeading = true
                // Still check if this heading itself contains a date
                SyncAndVersionEngine.extractDateFromTitle(line, fallbackYear)?.let { currentDate = it }
                continue
            }

            buckets.getOrPut(currentDate to currentCategory) { StringBuilder() }
                .appendLine(line)
        }

        val combinedByDateAndCat = linkedMapOf<Pair<String, CurrentAffairCategory>, MutableList<QaItem>>()

        for ((key, builder) in buckets) {
            val (date, explicitCat) = key
            val sectionText = builder.toString().trim()
            if (sectionText.length < 30) continue

            val items = parseFlexibleHindiQaBlocks(sectionText)
            if (items.isEmpty()) continue

            if (explicitCat != null) {
                combinedByDateAndCat.getOrPut(date to explicitCat) { mutableListOf() }.addAll(items)
            } else {
                // Classify each item when Gemini didn't print explicit section headings
                for (item in items) {
                    val guessed = classifySingleItem(item)
                    combinedByDateAndCat.getOrPut(date to guessed) { mutableListOf() }.add(item)
                }
            }
        }

        // If explicit heading existed only for part of the chat, merge & deduplicate cleanly
        val recentAllowed = SyncAndVersionEngine.recentDatesIst(days = 5).toSet() + fallbackDate
        val results = combinedByDateAndCat.entries
            .mapNotNull { (key, rawItems) ->
                val (date, category) = key
                val deduped = deduplicateAndRenumber(rawItems)
                if (deduped.isEmpty()) null else ParsedGeminiBatch(date, category, deduped)
            }
            .sortedByDescending { it.date }

        val withinWindow = results.filter { it.date in recentAllowed }
        return if (withinWindow.isNotEmpty()) withinWindow else results.take(2)
    }

    private fun isLikelyHeaderLine(line: String): Boolean {
        val clean = line.trim()
        if (clean.startsWith("प्रश्न:") || clean.startsWith("उत्तर:") || clean.startsWith("विवरण:")) return false
        return clean.contains("करंट") ||
            clean.contains("अफेयर") ||
            clean.contains("समसामयिक") ||
            clean.contains("राजस्थान") ||
            clean.contains("राष्ट्रीय") ||
            clean.contains("Current Affairs", ignoreCase = true) ||
            clean.startsWith("तारीख") ||
            clean.startsWith("दिनांक") ||
            clean.length <= 55
    }

    private fun isPromptEchoLine(line: String): Boolean {
        val lower = line.lowercase()
        if (line.length > 130) return false
        return (lower.contains("बना कर दो") ||
            lower.contains("बनाकर दो") ||
            lower.contains("लिख कर दो") ||
            lower.contains("20 मिनट के बाद चर्चा") ||
            lower.startsWith("you said")) && !line.startsWith("प्रश्न")
    }

    private fun detectSectionHeading(line: String): CurrentAffairCategory? {
        val clean = line.trim().trim('#', '*', '-', '•', ':', ' ')
        if (clean.isEmpty() || clean.length > 110) return null
        if (clean.startsWith("प्रश्न") || clean.startsWith("उत्तर") || clean.startsWith("विवरण")) return null
        if (clean.endsWith("?")) return null

        val hasRaj = RAJASTHAN_SECTION_REGEX.containsMatchIn(clean)
        val hasNat = NATIONAL_SECTION_REGEX.containsMatchIn(clean)
        return when {
            hasRaj && !hasNat -> CurrentAffairCategory.RAJASTHAN
            hasNat && !hasRaj -> CurrentAffairCategory.NATIONAL_INTERNATIONAL
            else -> null
        }
    }

    private fun classifySingleItem(item: QaItem): CurrentAffairCategory {
        val combined = "${item.title} ${item.question} ${item.answer} ${item.detail}".lowercase()
        return if (RAJASTHAN_CONTENT_MARKERS.any { it in combined }) {
            CurrentAffairCategory.RAJASTHAN
        } else {
            CurrentAffairCategory.NATIONAL_INTERNATIONAL
        }
    }

    /**
     * Parses Gemini's Hindi Current Affairs output in multiple common styles:
     * 1) Strict 4-line (`1. शीर्षक` / `प्रश्न:` / `उत्तर:` / `विवरण:`)
     * 2) Numbered Q&A (`1. ...?` / `उत्तर: ...` / `व्याख्या/विवरण/तथ्य: ...`)
     * 3) `प्र.1:` or `Q1.` style blocks
     */
    internal fun parseFlexibleHindiQaBlocks(rawText: String): List<QaItem> {
        val normalized = rawText
            .replace(Regex("(?m)^\\s*[•▪▸]\\s*"), "")
            .replace(Regex("(?i)(?:^|\\n)\\s*(?:प्र\\.?\\s*\\d+|प्रश्न\\s*\\d+|Q\\.?\\s*\\d+)\\s*[:.\\-)]\\s*")) { match ->
                val num = Regex("\\d+").find(match.value)?.value ?: ""
                "\n\n$num. महत्वपूर्ण प्रश्न\nप्रश्न: "
            }
            .replace(Regex("(?m)^\\s*(?:सही\\s*उत्तर|उत्तर|उ\\.|Ans(?:wer)?)\\s*[:\\-]\\s*", RegexOption.IGNORE_CASE), "उत्तर: ")
            .replace(Regex("(?m)^\\s*(?:विवरण|व्याख्या|विस्तृत\\s*विवरण|मुख्य\\s*बिंदु|प्रमुख\\s*तथ्य|तथ्य|नोट|Explanation|Details?)\\s*[:\\-]\\s*", RegexOption.IGNORE_CASE), "विवरण: ")
            .replace(Regex("(?m)^\\s*(?:प्रश्न|सवाल|Question)\\s*[:\\-]\\s*", RegexOption.IGNORE_CASE), "प्रश्न: ")
            .trim()

        // First try splitting when numbered headings appear without blank lines between items
        val spaced = normalized.replace(
            Regex("(?m)(?<!\\n)\\n(\\d+\\.\\s+[^\\n]+)")
        ) { "\n\n${it.groupValues[1]}" }

        val strictParsed = SyncAndVersionEngine.parseFourLineBlocks(spaced)
            .filter { item ->
                item.question.length >= 10 &&
                    item.answer.isNotBlank() &&
                    item.answer != "विवरण देखें"
            }

        if (strictParsed.isNotEmpty()) {
            return strictParsed.mapIndexed { idx, item ->
                val cleanTitle = cleanTitleFromItem(item.title, item.question, idx + 1)
                item.copy(title = cleanTitle)
            }
        }

        // Fallback: split by numbered items `1. ...` when Gemini gave headline + bulleted details
        val chunks = spaced.split(Regex("(?m)(?=^\\d+\\.\\s+)"))
            .map { it.trim() }
            .filter { it.length >= 25 }

        val now = System.currentTimeMillis()
        val fallbackItems = mutableListOf<QaItem>()
        for (chunk in chunks) {
            val lines = chunk.lines().map { it.trim() }.filter { it.isNotEmpty() }
            if (lines.size < 2) continue
            val first = lines.first().replace(Regex("^\\d+\\.\\s*"), "").trim()
            val rest = lines.drop(1)
            val ansLine = rest.firstOrNull { it.startsWith("उत्तर:") }
                ?.removePrefix("उत्तर:")?.trim()
                ?: rest.first().take(160)
            val detailText = rest
                .filterNot { it.startsWith("उत्तर:") }
                .joinToString(" ") { it.removePrefix("विवरण:").trim() }
                .trim()
                .ifBlank { rest.joinToString(" ") }

            if (first.length >= 8 && ansLine.isNotBlank()) {
                val num = fallbackItems.size + 1
                fallbackItems.add(
                    QaItem(
                        id = "gem_${now}_$num",
                        title = "$num. ${first.take(80)}",
                        question = if (first.endsWith("?")) first else "$first के संबंध में प्रमुख तथ्य क्या हैं?",
                        answer = ansLine.take(500),
                        detail = detailText.take(3500)
                    )
                )
            }
        }
        return fallbackItems
    }

    private fun cleanTitleFromItem(title: String, question: String, index: Int): String {
        val stripped = title.replace(Regex("^\\d+\\.\\s*"), "").trim()
        val best = if (stripped.isBlank() || stripped == "महत्वपूर्ण प्रश्न") {
            question.replace("?", "").trim().take(65)
        } else {
            stripped
        }
        return "$index. $best"
    }

    private fun deduplicateAndRenumber(items: List<QaItem>): List<QaItem> {
        val seen = mutableSetOf<String>()
        val result = mutableListOf<QaItem>()
        for (item in items) {
            val key = item.question.lowercase().replace(Regex("\\s+"), " ").take(90)
            if (key.isBlank() || key in seen) continue
            seen.add(key)
            val idx = result.size + 1
            val strippedTitle = item.title.replace(Regex("^\\d+\\.\\s*"), "").trim()
            result.add(item.copy(title = "$idx. $strippedTitle"))
        }
        return result
    }
}
