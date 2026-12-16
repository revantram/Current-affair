package com.example.data

import android.annotation.SuppressLint
import android.content.Context
import android.os.Build
import android.util.Log
import android.view.View
import android.webkit.CookieManager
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
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.Calendar
import java.util.TimeZone
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume

private const val TAG = "GeminiShareSync"

data class ParsedGeminiBatch(
    val date: String,
    val category: CurrentAffairCategory,
    val items: List<QaItem>,
    val classVideoUrl: String = ""
)

sealed interface GeminiFetchResult {
    data class Success(val rawText: String, val resolvedUrl: String) : GeminiFetchResult
    data class NeedsInteractiveBrowser(val url: String, val reasonHi: String) : GeminiFetchResult
    data class Failure(val reasonHi: String) : GeminiFetchResult
}

/**
 * Single-source Google Gemini Share Chat sync engine (`https://share.gemini.google/mQgNBiz3fsjG`).
 *
 * Extraction layers:
 * 1) Fast OkHttp fetch that decodes Google's `AF_initDataCallback` / WIZ embedded JSON strings
 *    and SSR HTML text directly (zero WebView overhead).
 * 2) Properly sized (`1080x2400`) software-rendered WebView with persistent cookies and
 *    `onRenderProcessGone` crash protection so Angular/WIZ SPA conversation nodes hydrate reliably.
 * 3) Shared DOM extraction script also reused by the in-app interactive Gemini Chat import sheet.
 */
object GeminiShareSyncEngine {

    const val DEFAULT_GEMINI_SHARE_URL = "https://share.gemini.google/gqng4O7Qce8k"
    const val GEMINI_REFINE_CHAT_URL = "https://share.gemini.google/9ieZTwSLKKkB"
    const val LEGACY_GEMINI_SHARE_URL = "https://share.gemini.google/mQgNBiz3fsjG"
    val LEGACY_GEMINI_SHARE_URLS = setOf(
        "https://share.gemini.google/mQgNBiz3fsjG",
        "https://share.gemini.google/ssF5SxSPJXSj"
    )

    private const val MOBILE_CHROME_UA =
        "Mozilla/5.0 (Linux; Android 15; Pixel 9) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

    private val GEMINI_SHARE_URL_REGEX = Regex(
        pattern = "https?://(?:share\\.gemini\\.google/[A-Za-z0-9_\\-]+|gemini\\.google\\.com/share/[A-Za-z0-9_\\-]+|g\\.co/gemini/share/[A-Za-z0-9_\\-]+)",
        option = RegexOption.IGNORE_CASE
    )

    private val GEMINI_CHROME_LINES = setOf(
        "gemini",
        "google gemini",
        "sign in",
        "साइन इन करें",
        "साइन इन",
        "try gemini",
        "ask gemini",
        "open in gemini",
        "gemini में खोलें",
        "published using google gemini",
        "created with gemini",
        "opens in a new window",
        "show thinking",
        "hide thinking",
        "about gemini",
        "privacy",
        "गोपनीयता",
        "terms",
        "नियम",
        "google terms",
        "copy",
        "कॉपी करें",
        "share",
        "शेयर करें",
        "more",
        "export to docs",
        "draft in gmail",
        "listen",
        "regenerate",
        "good response",
        "bad response",
        "skip to main content",
        "something went wrong",
        "menu",
        "new chat",
        "chat with gemini"
    )

    private val GEMINI_LANDING_NOISE_MARKERS = listOf(
        "gstatic.com/lamda/images/landing",
        "∞",
        "∰",
        "माफ़ी के लिए मैसेज",
        "हिप-हॉप संगीत",
        "उत्तर भारत घूमने",
        "हर साल 20 किताबें",
        "यह जगह इंडिया गेट",
        "नौकरी के लिए आवेदन",
        "फूलों की सजावट"
    )

    private val RAJASTHAN_SECTION_REGEX = Regex(
        pattern = "(?:राजस्थान\\s*(?:करंट|करेंट|समसामयिक|विशेष|समाचार|के\\s*प्रमुख|जीके|सामान्य\\s*ज्ञान)|rajasthan\\s*(?:current|special|news|gk))",
        option = RegexOption.IGNORE_CASE
    )

    private val NATIONAL_SECTION_REGEX = Regex(
        pattern = "(?:राष्ट्रीय\\s*(?:एवं|और|व|/|-)\\s*(?:अंतर्राष्ट्रीय|अन्तर्राष्ट्रीय|अंतरराष्ट्रीय)|राष्ट्रीय\\s*(?:करंट|करेंट|समसामयिक|समाचार)|(?:अंतर्राष्ट्रीय|अन्तर्राष्ट्रीय|अंतरराष्ट्रीय)\\s*(?:करंट|करेंट|समसामयिक)|भारत\\s*(?:एवं|और)\\s*विश्व|देश\\s*(?:एवं|और)\\s*दुनिया|national\\s*(?:&|and|/)\\s*international|national\\s*current|international\\s*current)",
        option = RegexOption.IGNORE_CASE
    )

    private val RAJASTHAN_CONTENT_MARKERS = listOf(
        "राजस्थान", "जयपुर", "जोधपुर", "उदयपुर", "बीकानेर", "कोटा", "अजमेर", "भरतपुर",
        "अलवर", "सीकर", "झुंझुनूं", "बाड़मेर", "जैसलमेर", "पाली", "नागौर", "भीलवाड़ा",
        "चित्तौड़गढ़", "बांसवाड़ा", "डूंगरपुर", "श्रीगंगानगर", "हनुमानगढ़", "चूरू", "दौसा",
        "टोंक", "बूंदी", "झालावाड़", "बारां", "सिरोही", "जालोर", "प्रतापगढ़", "राजसमंद",
        "सवाई माधोपुर", "करौली", "धौलपुर", "भजनलाल", "हरिभाऊ बागड़े", "rpsc", "ras",
        "मेवाड़", "मारवाड़", "हाड़ौती", "शेखावाटी", "थार", "राजस्थानी", "प्रवासी राजस्थानी",
        "राजस्थान सरकार", "rajasthan", "jaipur", "jodhpur", "udaipur", "bikaner", "kota"
    )

    private val DEVANAGARI_REGEX = Regex("[\\u0900-\\u097F]")

    private val GEMINI_META_CHATTER_MARKERS = listOf(
        "एक तय समय चुनें",
        "scheduled actions",
        "शेड्यूल्ड एक्शन",
        "left sidebar",
        "ऑटोमेटिक (अपने आप) करने के लिए",
        "करंट अफेयर्स के प्रश्न-उत्तर तैयार चाहते हैं",
        "तय समय पर मैं आपको",
        "आप रोज़ किस समय करंट अफेयर्स",
        "क्लास नहीं मिल पा रही",
        "वीडियो अभी उपलब्ध नहीं हुआ है",
        "लाइव/प्रोसेसिंग चरण में है"
    )

    /**
     * JS snippet evaluated both in the offscreen WebView and the interactive in-app WebView dialog
     * to read rendered Gemini response containers cleanly (and auto-expand collapsed sections).
     */
    val GEMINI_DOM_EXTRACTION_JS: String = """
        (function() {
          try {
            window.scrollTo(0, document.body ? document.body.scrollHeight : 0);
            var expandBtns = document.querySelectorAll('button');
            for (var i = 0; i < expandBtns.length; i++) {
              var lbl = (expandBtns[i].innerText || expandBtns[i].getAttribute('aria-label') || '').toLowerCase();
              if (lbl.indexOf('accept all') !== -1 || lbl.indexOf('i agree') !== -1 || lbl === 'show more' || lbl === 'और दिखाएं') {
                try { expandBtns[i].click(); } catch (e) {}
              }
            }
            var selectors = [
              'message-content',
              '.model-response-text',
              '.markdown',
              'model-response',
              '[data-message-author-role="model"]',
              'share-viewer',
              'main',
              'article'
            ];
            var collected = [];
            var seen = {};
            for (var s = 0; s < selectors.length; s++) {
              var nodes = document.querySelectorAll(selectors[s]);
              for (var n = 0; n < nodes.length; n++) {
                var txt = (nodes[n].innerText || '').trim();
                if (txt.length >= 60 && !seen[txt]) {
                  seen[txt] = true;
                  collected.push(txt);
                }
              }
              if (collected.length > 0 && collected.join('\n\n').length >= 250) {
                return collected.join('\n\n');
              }
            }
            return (document.body && document.body.innerText) ? document.body.innerText : '';
          } catch (e) {
            return (document.body && document.body.innerText) ? document.body.innerText : '';
          }
        })();
    """.trimIndent()

    fun extractGeminiShareUrl(text: String): String? {
        return GEMINI_SHARE_URL_REGEX.find(text.trim())?.value
    }

    fun isGeminiShareUrl(url: String): Boolean {
        return extractGeminiShareUrl(url) != null
    }

    fun isRunningOnEmulator(): Boolean {
        val fp = Build.FINGERPRINT.lowercase()
        val model = Build.MODEL.lowercase()
        val hardware = Build.HARDWARE.lowercase()
        val product = Build.PRODUCT.lowercase()
        return fp.contains("generic") ||
            fp.contains("emulator") ||
            fp.contains("robolectric") ||
            model.contains("emulator") ||
            model.contains("android sdk built for") ||
            hardware.contains("ranchu") ||
            hardware.contains("goldfish") ||
            product.contains("sdk_gphone") ||
            product.contains("emulator")
    }

    private val shareHttpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .followRedirects(true)
            .followSslRedirects(true)
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(45, TimeUnit.SECONDS)
            .callTimeout(60, TimeUnit.SECONDS)
            .build()
    }

    /**
     * Extracts Devanagari Current Affairs text embedded inside Google WIZ / `AF_initDataCallback`
     * `<script>` blocks as well as rendered HTML body text using a linear O(N) scanner
     * (zero regex backtracking / zero StackOverflowError even on multi-megabyte HTML).
     */
    internal fun extractTextFromGeminiHtml(html: String): String {
        if (html.isBlank()) return ""

        val scriptFragments = mutableListOf<String>()
        val seen = mutableSetOf<String>()
        val lowerHtml = html.lowercase()

        // 1. Linear scan through all <script>...</script> blocks for JSON string literals
        var searchPos = 0
        while (searchPos < html.length) {
            val scriptOpen = lowerHtml.indexOf("<script", searchPos)
            if (scriptOpen < 0) break
            val contentStart = html.indexOf('>', scriptOpen)
            if (contentStart < 0) break
            val scriptClose = lowerHtml.indexOf("</script>", contentStart + 1)
            if (scriptClose < 0) break
            searchPos = scriptClose + 9

            val scriptBody = html.substring(contentStart + 1, scriptClose)
            if (!containsDevanagariOrUnicodeEscape(scriptBody) &&
                !scriptBody.contains("AF_initDataCallback")
            ) {
                continue
            }

            scanJsonStringLiterals(scriptBody) { rawLit ->
                if (rawLit.length < 35) return@scanJsonStringLiterals
                if (!containsDevanagariOrUnicodeEscape(rawLit)) return@scanJsonStringLiterals

                val decoded = unescapeJsonLiteral(rawLit)
                if (decoded.length < 35) return@scanJsonStringLiterals
                if (!DEVANAGARI_REGEX.containsMatchIn(decoded)) return@scanJsonStringLiterals
                if (decoded.startsWith("http://") || decoded.startsWith("https://") || decoded.startsWith("function(")) {
                    return@scanJsonStringLiterals
                }
                if (isGeminiLandingBoilerplate(decoded)) {
                    return@scanJsonStringLiterals
                }

                val cleaned = stripGeminiChromeLines(stripHtmlTagsLinear(decoded))
                if (cleaned.length >= 35 && cleaned !in seen) {
                    val lower = cleaned.lowercase()
                    if ("कुकीज़" in lower && "गोपनीयता" in lower && cleaned.length < 400) {
                        return@scanJsonStringLiterals
                    }
                    seen.add(cleaned)
                    scriptFragments.add(cleaned)
                }
            }
        }

        if (scriptFragments.isNotEmpty()) {
            val merged = scriptFragments.joinToString("\n\n")
            if (hasMeaningfulCurrentAffairsText(merged)) {
                return merged
            }
        }

        // 2. Fallback: extract non-script visible HTML text without recursive regexes
        val withoutScripts = removeBlocksLinear(html, "<script", "</script>")
        val withoutStyles = removeBlocksLinear(withoutScripts, "<style", "</style>")
        val bodyText = stripHtmlTagsLinear(withoutStyles)
            .replace("&nbsp;", " ")
            .replace("&amp;", "&")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
        val cleanedBody = stripGeminiChromeLines(bodyText)
        if (hasMeaningfulCurrentAffairsText(cleanedBody)) {
            return cleanedBody
        }

        return ""
    }

    private fun containsDevanagariOrUnicodeEscape(text: String): Boolean {
        for (i in text.indices) {
            val ch = text[i]
            if (ch in '\u0900'..'\u097F') return true
            if (ch == '\\' && i + 4 < text.length &&
                (text[i + 1] == 'u' || text[i + 1] == 'U') &&
                text[i + 2] == '0' &&
                text[i + 3] == '9'
            ) {
                return true
            }
        }
        return false
    }

    private inline fun scanJsonStringLiterals(text: String, onLiteral: (String) -> Unit) {
        var i = 0
        val len = text.length
        while (i < len) {
            if (text[i] == '"') {
                val start = i + 1
                var j = start
                var escaped = false
                while (j < len) {
                    val c = text[j]
                    if (escaped) {
                        escaped = false
                    } else if (c == '\\') {
                        escaped = true
                    } else if (c == '"') {
                        break
                    }
                    j++
                }
                if (j < len && j - start >= 35) {
                    onLiteral(text.substring(start, j))
                }
                i = j + 1
            } else {
                i++
            }
        }
    }

    private fun removeBlocksLinear(html: String, openTag: String, closeTag: String): String {
        val lower = html.lowercase()
        val sb = StringBuilder(html.length)
        var pos = 0
        while (pos < html.length) {
            val openIdx = lower.indexOf(openTag, pos)
            if (openIdx < 0) {
                sb.append(html, pos, html.length)
                break
            }
            sb.append(html, pos, openIdx)
            val closeIdx = lower.indexOf(closeTag, openIdx + openTag.length)
            if (closeIdx < 0) break
            sb.append('\n')
            pos = closeIdx + closeTag.length
        }
        return sb.toString()
    }

    private fun stripHtmlTagsLinear(input: String): String {
        val sb = StringBuilder(input.length)
        var inTag = false
        var i = 0
        while (i < input.length) {
            val c = input[i]
            if (c == '<') {
                inTag = true
                // Preserve line breaks for block-closing tags or <br>
                val look = input.substring(i, (i + 6).coerceAtMost(input.length)).lowercase()
                if (look.startsWith("<br") || look.startsWith("</p") || look.startsWith("</div") ||
                    look.startsWith("</li") || look.startsWith("</h") || look.startsWith("</tr")
                ) {
                    sb.append('\n')
                }
            } else if (c == '>') {
                inTag = false
            } else if (!inTag) {
                sb.append(c)
            }
            i++
        }
        return sb.toString()
    }

    internal fun unescapeJsonLiteral(raw: String): String {
        return try {
            JSONObject("{\"s\":\"$raw\"}").getString("s")
        } catch (_: Exception) {
            val sb = StringBuilder(raw.length)
            var i = 0
            while (i < raw.length) {
                val c = raw[i]
                if (c == '\\' && i + 1 < raw.length) {
                    when (val next = raw[i + 1]) {
                        'n' -> { sb.append('\n'); i += 2 }
                        'r' -> { sb.append('\n'); i += 2 }
                        't' -> { sb.append(' '); i += 2 }
                        '"' -> { sb.append('"'); i += 2 }
                        '\\' -> { sb.append('\\'); i += 2 }
                        '/' -> { sb.append('/'); i += 2 }
                        'u' -> {
                            if (i + 5 < raw.length) {
                                val hex = raw.substring(i + 2, i + 6)
                                val code = hex.toIntOrNull(16)
                                if (code != null) {
                                    sb.append(code.toChar())
                                    i += 6
                                } else {
                                    sb.append(c)
                                    i++
                                }
                            } else {
                                sb.append(c)
                                i++
                            }
                        }
                        else -> { sb.append(next); i += 2 }
                    }
                } else {
                    sb.append(c)
                    i++
                }
            }
            sb.toString()
        }
    }

    private fun isGeminiLandingBoilerplate(text: String): Boolean {
        return GEMINI_LANDING_NOISE_MARKERS.any { text.contains(it, ignoreCase = true) }
    }

    internal fun isGeminiMetaChatter(text: String): Boolean {
        val plain = text.replace("**", "").lowercase()
        val hasSetupPhrase = GEMINI_META_CHATTER_MARKERS.any { marker ->
            marker.lowercase() in plain
        }
        if (!hasSetupPhrase) return false
        val hasRealQaLabel = Regex("(?m)^[\\t *•▪▸🔹🔸\\-]*(?:प्रश्न|उत्तर)\\s*[:：\\-]").containsMatchIn(plain)
        return !hasRealQaLabel
    }

    /**
     * Parses the public Gemini Share `batchexecute` (`ujx1Bf`) RPC response linearly
     * (zero recursive regexes, safe on 3+ MB responses) and returns all assistant response turns
     * in chronological order (oldest -> newest).
     */
    internal fun extractAssistantTurnsFromBatchExecute(rpcBody: String): List<String> {
        if (rpcBody.isBlank()) return emptyList()
        val marker = "\"ujx1Bf\",\""
        val markerIdx = rpcBody.indexOf(marker)
        if (markerIdx < 0) return emptyList()

        val start = markerIdx + marker.length
        var i = start
        var escaped = false
        while (i < rpcBody.length) {
            val c = rpcBody[i]
            if (escaped) {
                escaped = false
            } else if (c == '\\') {
                escaped = true
            } else if (c == '"') {
                break
            }
            i++
        }
        if (i <= start || i >= rpcBody.length) return emptyList()

        val innerJson = unescapeJsonLiteral(rpcBody.substring(start, i))
        if (innerJson.isBlank()) return emptyList()

        val turns = mutableListOf<String>()
        var pos = 0
        while (pos < innerJson.length) {
            val rcIdx = innerJson.indexOf("[\"rc_", pos)
            if (rcIdx < 0) break
            val arrStart = innerJson.indexOf(",[\"", rcIdx)
            if (arrStart < 0 || arrStart - rcIdx > 80) {
                pos = rcIdx + 6
                continue
            }
            val strStart = arrStart + 3
            var j = strStart
            var esc = false
            while (j < innerJson.length) {
                val c = innerJson[j]
                if (esc) {
                    esc = false
                } else if (c == '\\') {
                    esc = true
                } else if (c == '"') {
                    break
                }
                j++
            }
            if (j < innerJson.length && j > strStart) {
                val decoded = unescapeJsonLiteral(innerJson.substring(strStart, j))
                if (decoded.length >= 90 && !isGeminiLandingBoilerplate(decoded)) {
                    turns.add(decoded)
                }
            }
            pos = j + 1
        }
        return turns
    }

    internal fun selectLatestQaTurns(
        allTurns: List<String>,
        recentAllowedDates: Set<String> = SyncAndVersionEngine.recentDatesIst(days = 6).toSet()
    ): List<String> {
        val qaTurns = allTurns.filter {
            !isGeminiMetaChatter(it) && hasMeaningfulCurrentAffairsText(it)
        }
        if (qaTurns.size <= 14) return qaTurns

        // ujx1Bf returns turns in chronological order (oldest -> newest). Keep the newest turns
        // plus any turns explicitly tagged with dates in the recent 6-day window (never take(12)
        // from the top of the conversation, which could drop today's Dec 14 turn).
        val recentIndexed = qaTurns.mapIndexedNotNull { idx, turn ->
            val headerDates = SyncAndVersionEngine.extractAllDatesFromTitle(turn.take(650))
            if (headerDates.any { it in recentAllowedDates }) idx else null
        }
        val minKeepIdx = (recentIndexed.minOrNull() ?: (qaTurns.size - 14))
            .coerceAtMost(qaTurns.size - 14)
            .coerceAtLeast(qaTurns.size - 24)
        return qaTurns.subList(minKeepIdx, qaTurns.size)
    }

    private fun fetchShareTurnsViaBatchExecute(
        resolvedUrl: String,
        html: String
    ): String {
        val shareId = Regex("/share/([A-Za-z0-9_\\-]+)").find(resolvedUrl)?.groupValues?.get(1)
            ?.takeIf { it.isNotBlank() } ?: return ""
        val bl = Regex("\"cfb2h\":\"([^\"]+)\"").find(html)?.groupValues?.get(1).orEmpty()
        val fsid = Regex("\"FdrFJe\":\"([^\"]+)\"").find(html)?.groupValues?.get(1).orEmpty()

        val rpcUrlBuilder = StringBuilder("https://gemini.google.com/_/BardChatUi/data/batchexecute?rpcids=ujx1Bf")
        rpcUrlBuilder.append("&source-path=%2Fshare%2F").append(URLEncoder.encode(shareId, "UTF-8"))
        if (bl.isNotBlank()) rpcUrlBuilder.append("&bl=").append(URLEncoder.encode(bl, "UTF-8"))
        if (fsid.isNotBlank()) rpcUrlBuilder.append("&f.sid=").append(URLEncoder.encode(fsid, "UTF-8"))
        rpcUrlBuilder.append("&hl=hi&rt=c")

        val fReq = "[[[\"ujx1Bf\",\"[null,\\\"$shareId\\\"]\",null,\"generic\"]]]"
        val rpcUrl = rpcUrlBuilder.toString()

        repeat(2) { attempt ->
            try {
                val rpcReq = Request.Builder()
                    .url(rpcUrl)
                    .header("User-Agent", MOBILE_CHROME_UA)
                    .header("Accept-Language", "hi-IN,hi;q=0.9,en-US;q=0.8,en;q=0.7")
                    .header("Origin", "https://gemini.google.com")
                    .header("Referer", resolvedUrl)
                    .header("Cache-Control", "no-cache, no-store, max-age=0")
                    .header("Pragma", "no-cache")
                    .header("Cookie", "CONSENT=YES+cb; SOCS=CAESEwgDEgk0ODE3Nzk3MjQaAmhpIAEaBgiA_LyaBg")
                    .post(FormBody.Builder().add("f.req", fReq).build())
                    .build()

                val extracted = shareHttpClient.newCall(rpcReq).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        Log.w(TAG, "Gemini ujx1Bf RPC HTTP ${resp.code} (attempt ${attempt + 1})")
                        return@use ""
                    }
                    val rpcBody = resp.body?.string().orEmpty()
                    val allTurns = extractAssistantTurnsFromBatchExecute(rpcBody)
                    if (allTurns.isEmpty()) return@use ""
                    val boundedTurns = selectLatestQaTurns(allTurns)
                    if (boundedTurns.isEmpty()) "" else boundedTurns.joinToString("\n\n")
                }
                if (extracted.isNotBlank()) return extracted
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Gemini ujx1Bf RPC attempt ${attempt + 1} failed: ${e.message}")
            }
        }
        return ""
    }

    private suspend fun fetchShareTextViaOkHttp(cleanUrl: String): Pair<String, String> =
        withContext(Dispatchers.IO) {
            try {
                val req = Request.Builder()
                    .url(cleanUrl)
                    .header("User-Agent", MOBILE_CHROME_UA)
                    .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                    .header("Accept-Language", "hi-IN,hi;q=0.9,en-US;q=0.8,en;q=0.7")
                    .header("Cache-Control", "no-cache, no-store, max-age=0")
                    .header("Pragma", "no-cache")
                    .header("Cookie", "CONSENT=YES+cb; SOCS=CAESEwgDEgk0ODE3Nzk3MjQaAmhpIAEaBgiA_LyaBg")
                    .build()
                val (resolved, html) = shareHttpClient.newCall(req).execute().use { resp ->
                    val resolvedUrl = resp.request.url.toString()
                    if (!resp.isSuccessful) {
                        Log.w(TAG, "OkHttp status ${resp.code} for $cleanUrl")
                        return@use resolvedUrl to ""
                    }
                    resolvedUrl to resp.body?.string().orEmpty()
                }
                if (html.isBlank()) return@withContext "" to resolved

                // Layer 1 (primary): Public Gemini Share batchexecute RPC (`ujx1Bf`)
                val rpcText = runCatching { fetchShareTurnsViaBatchExecute(resolved, html) }
                    .onFailure { Log.w(TAG, "Gemini batchexecute fetch failed: ${it.message}") }
                    .getOrDefault("")
                if (rpcText.isNotBlank() && hasMeaningfulCurrentAffairsText(rpcText)) {
                    return@withContext rpcText to resolved
                }

                // Layer 2: Embedded SSR / AF_initDataCallback HTML text
                val extracted = extractTextFromGeminiHtml(html)
                extracted to resolved
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "OkHttp fetch for Gemini Share URL failed: ${e.message}")
                "" to cleanUrl
            }
        }

    /**
     * Fetches current affairs text from the connected Google Gemini Share URL:
     * 1) Fast OkHttp SSR / `AF_initDataCallback` extraction (~1s, zero renderer overhead).
     * 2) On real devices (or manual tap), sized offscreen WebView (`1080x2400`) with persistent
     *    cookies, software rendering, and `onRenderProcessGone` crash safety.
     * 3) Returns `NeedsInteractiveBrowser` if Google requires consent/login so the UI can open
     *    the built-in 1-tap Gemini Chat Import sheet seamlessly.
     */
    @SuppressLint("SetJavaScriptEnabled")
    suspend fun fetchFromGeminiShareUrl(
        context: Context,
        shareUrl: String,
        timeoutMs: Long = 22_000L,
        allowWebViewFallback: Boolean = !isRunningOnEmulator()
    ): GeminiFetchResult {
        val cleanUrl = extractGeminiShareUrl(shareUrl)
            ?: return GeminiFetchResult.Failure("कृपया मान्य Gemini शेयर लिंक डालें (https://share.gemini.google/...)।")

        val (httpText, resolvedUrl) = fetchShareTextViaOkHttp(cleanUrl)
        if (httpText.isNotBlank()) {
            Log.d(TAG, "Extracted ${httpText.length} chars via OkHttp from $resolvedUrl")
            return GeminiFetchResult.Success(httpText, resolvedUrl)
        }

        if (!allowWebViewFallback) {
            return GeminiFetchResult.NeedsInteractiveBrowser(
                url = cleanUrl,
                reasonHi = "चैट को एक बार ऐप में खोलकर प्रश्न इम्पोर्ट करें।"
            )
        }

        return try {
            withTimeout(timeoutMs) {
                withContext(Dispatchers.Main) {
                    var webView: WebView? = null
                    try {
                        val wv = WebView(context.applicationContext)
                        webView = wv
                        wv.setLayerType(View.LAYER_TYPE_SOFTWARE, null)
                        // Non-zero layout bounds ensure Angular/WIZ SPA virtual message list renders!
                        wv.layout(0, 0, 1080, 2400)

                        runCatching {
                            CookieManager.getInstance().setAcceptCookie(true)
                            CookieManager.getInstance().setAcceptThirdPartyCookies(wv, true)
                        }

                        var pageFinished = false
                        var rendererGone = false
                        var lastHttpError: String? = null
                        var currentUrl = cleanUrl

                        wv.settings.apply {
                            javaScriptEnabled = true
                            domStorageEnabled = true
                            loadsImagesAutomatically = false
                            blockNetworkImage = true
                            cacheMode = WebSettings.LOAD_DEFAULT
                            userAgentString = MOBILE_CHROME_UA
                        }

                        wv.webViewClient = object : WebViewClient() {
                            override fun onPageFinished(view: WebView?, url: String?) {
                                pageFinished = true
                                if (!url.isNullOrBlank()) currentUrl = url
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
                                Log.w(TAG, "Offscreen WebView renderer exited cleanly")
                                rendererGone = true
                                runCatching { view?.destroy() }
                                if (webView === view) webView = null
                                return true
                            }
                        }

                        wv.loadUrl(cleanUrl)

                        var bestText = ""
                        var stablePolls = 0
                        val maxPolls = 26

                        for (attempt in 0 until maxPolls) {
                            delay(650L)
                            if (rendererGone || webView == null) break
                            if (attempt < 2 && !pageFinished) continue

                            val jsText = evalGeminiDomText(wv)
                            val stripped = stripGeminiChromeLines(jsText)

                            if (stripped.length > bestText.length) {
                                bestText = stripped
                                stablePolls = 0
                            } else if (stripped.isNotBlank() && stripped.length == bestText.length) {
                                stablePolls++
                            }

                            val hasQa = hasMeaningfulCurrentAffairsText(bestText)
                            if (hasQa && (stablePolls >= 3 || (bestText.length >= 6000 && stablePolls >= 2))) {
                                break
                            }
                            if (pageFinished && attempt >= 16 && stablePolls >= 4 && bestText.length >= 160) {
                                break
                            }
                        }

                        if (hasMeaningfulCurrentAffairsText(bestText)) {
                            GeminiFetchResult.Success(bestText, currentUrl)
                        } else {
                            val lower = bestText.lowercase()
                            when {
                                !lastHttpError.isNullOrBlank() ->
                                    GeminiFetchResult.Failure("Gemini शेयर लिंक लोड नहीं हुआ ($lastHttpError)। इंटरनेट जांचें।")
                                rendererGone ->
                                    GeminiFetchResult.NeedsInteractiveBrowser(
                                        url = cleanUrl,
                                        reasonHi = "'चैट से लाइव लाएं' दबाकर सीधे इस Gemini चैट से प्रश्न इम्पोर्ट करें।"
                                    )
                                "sign in" in lower || "साइन इन" in lower || "accounts.google.com" in currentUrl ->
                                    GeminiFetchResult.NeedsInteractiveBrowser(
                                        url = cleanUrl,
                                        reasonHi = "यह Gemini चैट देखने के लिए एक बार ऐप के अंदर 'चैट से लाइव लाएं' खोलें या Gemini में पब्लिक लिंक बनाएं।"
                                    )
                                else ->
                                    GeminiFetchResult.NeedsInteractiveBrowser(
                                        url = cleanUrl,
                                        reasonHi = "बैकग्राउंड में चैट पूरी तरह लोड नहीं हुई। 'चैट से लाइव लाएं' दबाकर 1 टैप में प्रश्न इम्पोर्ट करें।"
                                    )
                            }
                        }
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
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "WebView extraction fallback error: ${e.message}")
            GeminiFetchResult.NeedsInteractiveBrowser(
                url = cleanUrl,
                reasonHi = "Gemini चैट लोड होने में समय लगा। 'चैट से लाइव लाएं' दबाकर सीधे इम्पोर्ट करें।"
            )
        }
    }

    suspend fun evalGeminiDomText(webView: WebView): String =
        suspendCancellableCoroutine { cont ->
            try {
                webView.evaluateJavascript(GEMINI_DOM_EXTRACTION_JS) { raw ->
                    if (!cont.isActive) return@evaluateJavascript
                    cont.resume(decodeJsString(raw))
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

    internal fun hasMeaningfulCurrentAffairsText(text: String): Boolean {
        if (text.length < 90) return false
        if (isGeminiLandingBoilerplate(text)) return false
        if (isGeminiMetaChatter(text)) return false
        val hasDevanagari = DEVANAGARI_REGEX.containsMatchIn(text)
        if (!hasDevanagari) return false

        val plainText = text.replace("**", "")
        val hasExplicitQaLabel = Regex("(?m)^[\\t *•▪▸🔹🔸\\-]*(?:प्रश्न|उत्तर|विवरण|व्याख्या)\\s*[:：\\-]").containsMatchIn(plainText) ||
            Regex("(?:प्रश्न|उत्तर)\\s*[:：]").containsMatchIn(plainText)
        if (hasExplicitQaLabel) return true

        val hasCurrentAffairsTopic = text.contains("करंट अफेयर") ||
            text.contains("करेंट अफेयर") ||
            text.contains("राजस्थान करंट") ||
            text.contains("राजस्थान करेंट") ||
            text.contains("राष्ट्रीय एवं") ||
            text.contains("समसामयिक") ||
            text.contains("Current Affairs", ignoreCase = true)
        val hasStructuredItems = Regex("(?m)^\\s*(?:Q\\.?\\s*\\d+|\\d+[.)])\\s+.{12,}").containsMatchIn(text)
        return hasCurrentAffairsTopic && hasStructuredItems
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
                    lower.startsWith("published using google gemini") ||
                    lower.startsWith("gemini से गलतियाँ हो सकती हैं") ||
                    lower.startsWith("gemini गलतियां कर सकता है") ||
                    lower.startsWith("before you continue to google")
                ) {
                    return@filter false
                }
                true
            }
            .joinToString("\n")
            .replace(Regex("\n{3,}"), "\n\n")
            .trim()
    }

    private val YOUTUBE_URL_IN_TEXT_REGEX = Regex(
        pattern = "https?://(?:www\\.|m\\.)?(?:youtube\\.com/(?:watch\\?[^\\s)\\]<>\"']+|live/[A-Za-z0-9_\\-]{6,}|shorts/[A-Za-z0-9_\\-]{6,}|embed/[A-Za-z0-9_\\-]{6,})|youtu\\.be/[A-Za-z0-9_\\-]{6,})",
        option = RegexOption.IGNORE_CASE
    )

    private val GENERIC_HTTP_URL_REGEX = Regex(
        pattern = "https?://[^\\s)\\]<>\"']+",
        option = RegexOption.IGNORE_CASE
    )

    /**
     * Extracts the class video URL (YouTube watch/live/youtu.be, or an explicit class link)
     * from a Gemini transcript line while ignoring Gemini share URLs.
     */
    internal fun extractClassLinkFromLine(rawLine: String): String? {
        val ytMatch = YOUTUBE_URL_IN_TEXT_REGEX.find(rawLine)?.value
        if (!ytMatch.isNullOrBlank()) {
            val cleaned = ytMatch.trimEnd('.', ',', ';', ')', ']', '*', '"', '\'')
            return SyncAndVersionEngine.normalizeYouTubeWatchUrl(cleaned)
        }
        val lower = rawLine.lowercase()
        val isExplicitLinkLine = lower.contains("वीडियो लिंक") ||
            lower.contains("क्लास लिंक") ||
            lower.contains("video link") ||
            lower.contains("class link")
        if (isExplicitLinkLine) {
            val generic = GENERIC_HTTP_URL_REGEX.find(rawLine)?.value
                ?.trimEnd('.', ',', ';', ')', ']', '*', '"', '\'')
            if (!generic.isNullOrBlank() && !isGeminiShareUrl(generic)) {
                return generic
            }
        }
        return null
    }

    /**
     * Parses a Gemini chat transcript (containing Rajasthan and/or National & International
     * Current Affairs, optionally across multiple dated turns) into clean category+date batches
     * while capturing each class's hidden video URL for clipboard copy.
     */
    fun parseGeminiChatIntoCategoryRecords(
        rawText: String,
        fallbackDate: String = SyncAndVersionEngine.todayDateIst()
    ): List<ParsedGeminiBatch> {
        val cleaned = stripGeminiChromeLines(rawText)
            .replace("___", "")
            .replace("---", "")
            .replace("###", "")
            .replace("##", "")
            .trim()
        if (cleaned.isBlank()) return emptyList()

        val fallbackYear = fallbackDate.substringBefore("-").toIntOrNull()
            ?: Calendar.getInstance(TimeZone.getTimeZone("Asia/Kolkata")).get(Calendar.YEAR)

        val buckets = linkedMapOf<Pair<String, CurrentAffairCategory?>, StringBuilder>()
        val classLinksByKey = linkedMapOf<Pair<String, CurrentAffairCategory>, String>()
        var currentDate = ""
        var hasSeenExplicitDate = false
        var currentCategory: CurrentAffairCategory? = null

        for (rawLine in cleaned.lines()) {
            val line = rawLine.trim()
            if (line.isEmpty()) {
                buckets.getOrPut(currentDate to currentCategory) { StringBuilder() }.append('\n')
                continue
            }

            val plainLine = line.replace("**", "").trim()
            if (isPromptEchoLine(plainLine)) continue
            if (isNoClassStatusLine(plainLine)) {
                // Do not let a "no Rajasthan class today / upcoming tomorrow" notice shift dates
                // or keep Rajasthan sticky for subsequent National Revision Q&As.
                if (currentCategory == CurrentAffairCategory.RAJASTHAN) {
                    currentCategory = null
                }
                continue
            }

            // Update date from turn-intro / section / class-metadata lines (never from embedded link sentences)
            if (plainLine.length <= 240 &&
                !plainLine.contains("http://", ignoreCase = true) &&
                !plainLine.contains("https://", ignoreCase = true)
            ) {
                val headingDate = SyncAndVersionEngine.extractDateFromTitle(plainLine, fallbackYear)
                if (headingDate != null && isLikelyHeaderLine(plainLine)) {
                    currentDate = headingDate
                    hasSeenExplicitDate = true
                }
            }

            // Detect class metadata lines like `* **क्लास:** *12 December 2026 Rajasthan Current Affairs*`
            val strippedMetaLine = plainLine.replace(Regex("^[•▪▸🔹🔸📌✅⭐\\-*]+\\s*"), "").trim()
            if (strippedMetaLine.startsWith("क्लास:") || strippedMetaLine.startsWith("क्लास :")) {
                SyncAndVersionEngine.extractDateFromTitle(strippedMetaLine, fallbackYear)?.let {
                    currentDate = it
                    hasSeenExplicitDate = true
                }
                if (currentCategory == null) {
                    val hasRaj = RAJASTHAN_SECTION_REGEX.containsMatchIn(strippedMetaLine)
                    val hasNat = NATIONAL_SECTION_REGEX.containsMatchIn(strippedMetaLine)
                    if (hasRaj && !hasNat) currentCategory = CurrentAffairCategory.RAJASTHAN
                    else if (hasNat && !hasRaj) currentCategory = CurrentAffairCategory.NATIONAL_INTERNATIONAL
                }
            }

            // Check if a heading switches section between Rajasthan and National/International
            val detectedSection = detectSectionHeading(plainLine)
            if (detectedSection != null) {
                currentCategory = detectedSection
                SyncAndVersionEngine.extractDateFromTitle(plainLine, fallbackYear)?.let {
                    currentDate = it
                    hasSeenExplicitDate = true
                }
                val linkDate = currentDate.ifBlank { fallbackDate }
                // Also capture a class URL if Gemini placed it inline on the same heading line
                extractClassLinkFromLine(line)?.let { link ->
                    classLinksByKey[linkDate to detectedSection] = link
                }
                continue
            }

            // Capture any class video link (YouTube or explicit class link) under the active (date, category)
            val classLink = extractClassLinkFromLine(line)
            if (classLink != null) {
                val plainLower = plainLine.lowercase()
                val parsedLineDate = SyncAndVersionEngine.extractDateFromTitle(plainLine, fallbackYear)
                val activeOrFallbackDate = currentDate.ifBlank { fallbackDate }
                val isRangeRevisionLabel = ("रिवीजन" in plainLower || "revision" in plainLower || "साप्ताहिक" in plainLower) &&
                    parsedLineDate != null && parsedLineDate < activeOrFallbackDate
                val lineDate = if (parsedLineDate != null && !isRangeRevisionLabel) {
                    hasSeenExplicitDate = true
                    parsedLineDate
                } else {
                    activeOrFallbackDate
                }
                val hasRajLinkHint = RAJASTHAN_SECTION_REGEX.containsMatchIn(plainLine) ||
                    "नरेंद्र सर" in plainLower || "narendra sir" in plainLower || "rajasthan" in plainLower
                val hasNatLinkHint = NATIONAL_SECTION_REGEX.containsMatchIn(plainLine) ||
                    "kumar gaurav" in plainLower || "कुमार गौरव" in plainLower ||
                    "फूल पत्ती" in plainLower || "current affairs revision" in plainLower
                val inlineCat = when {
                    hasRajLinkHint && !hasNatLinkHint -> CurrentAffairCategory.RAJASTHAN
                    hasNatLinkHint && !hasRajLinkHint -> CurrentAffairCategory.NATIONAL_INTERNATIONAL
                    else -> currentCategory
                }
                if (inlineCat != null) {
                    classLinksByKey[lineDate to inlineCat] = classLink
                }
            }

            buckets.getOrPut(currentDate to currentCategory) { StringBuilder() }
                .appendLine(line)
        }

        val combinedByDateAndCat = linkedMapOf<Pair<String, CurrentAffairCategory>, MutableList<QaItem>>()

        for ((key, builder) in buckets) {
            val (rawBucketDate, explicitCat) = key
            // In multi-day Gemini chats containing explicit dates, ignore undated onboarding/preamble text
            // so setup replies ("एक तय समय चुनें") can NEVER accidentally inherit today's fallbackDate.
            if (rawBucketDate.isBlank() && hasSeenExplicitDate) continue
            val date = rawBucketDate.ifBlank { fallbackDate }

            val sectionText = builder.toString().trim()
            if (sectionText.length < 25) continue

            val items = parseFlexibleHindiQaBlocks(sectionText)
                .filterNot { SyncAndVersionEngine.isCorruptedNonCurrentAffairsItem(it) }
            if (items.isEmpty()) continue

            if (explicitCat != null) {
                combinedByDateAndCat.getOrPut(date to explicitCat) { mutableListOf() }.addAll(items)
            } else {
                for (item in items) {
                    val guessed = classifySingleItem(item)
                    val safeGuessed = if (
                        guessed == CurrentAffairCategory.RAJASTHAN &&
                        !SyncAndVersionEngine.isCategoryScheduledOnDate(CurrentAffairCategory.RAJASTHAN, date)
                    ) {
                        CurrentAffairCategory.NATIONAL_INTERNATIONAL
                    } else {
                        guessed
                    }
                    combinedByDateAndCat.getOrPut(date to safeGuessed) { mutableListOf() }.add(item)
                }
            }
        }

        val recentAllowed = SyncAndVersionEngine.recentDatesIst(days = 5).toSet() + fallbackDate
        val results = combinedByDateAndCat.entries
            .mapNotNull { (key, rawItems) ->
                val (date, category) = key
                val deduped = deduplicateAndRenumber(rawItems)
                val classLink = classLinksByKey[date to category].orEmpty()
                if (deduped.isEmpty()) null else ParsedGeminiBatch(date, category, deduped, classLink)
            }
            .sortedByDescending { it.date }

        val withinWindow = results.filter { it.date in recentAllowed }
        return if (withinWindow.isNotEmpty()) withinWindow else results.take(4)
    }

    private fun isLikelyHeaderLine(line: String): Boolean {
        val clean = line.trim().replace(Regex("^[•▪▸🔹🔸📌✅⭐\\-*]+\\s*"), "").trim()
        if (clean.startsWith("प्रश्न") || clean.startsWith("उत्तर") || clean.startsWith("विवरण") || clean.startsWith("व्याख्या")) {
            return false
        }
        if (clean.endsWith("?")) return false
        val hasCaKeyword = clean.contains("करंट") ||
            clean.contains("करेंट") ||
            clean.contains("अफेयर") ||
            clean.contains("समसामयिक") ||
            clean.contains("क्लास") ||
            clean.contains("Utkarsh", ignoreCase = true) ||
            clean.contains("Current Affairs", ignoreCase = true) ||
            clean.startsWith("तारीख") ||
            clean.startsWith("दिनांक")
        // Allow intro sentences ending with Devanagari danda (।) when they explicitly announce
        // a dated Current Affairs class/batch (e.g. "आज 13 दिसंबर 2026 के करंट अफेयर्स के प्रश्न-उत्तर तैयार हैं।")
        if (hasCaKeyword) {
            val isNumberedQuestionItem = Regex("^\\d{1,2}[.)]\\s+").containsMatchIn(clean) &&
                !RAJASTHAN_SECTION_REGEX.containsMatchIn(clean) &&
                !NATIONAL_SECTION_REGEX.containsMatchIn(clean)
            return !isNumberedQuestionItem
        }
        if (clean.contains("।")) return false
        // Bare date heading like `12 दिसंबर 2026` or `12 Dec 2026`
        return clean.length <= 32 && !Regex("^\\d{1,2}[.)]\\s+").containsMatchIn(clean)
    }

    private fun isPromptEchoLine(line: String): Boolean {
        val lower = line.lowercase()
        if (line.length > 140) return false
        return (lower.contains("बना कर दो") ||
            lower.contains("बनाकर दो") ||
            lower.contains("लिख कर दो") ||
            lower.contains("20 मिनट के बाद चर्चा") ||
            lower.startsWith("you said") ||
            lower.startsWith("आपने कहा")) && !line.startsWith("प्रश्न")
    }

    private fun isNoClassStatusLine(plainLine: String): Boolean {
        if (plainLine.startsWith("प्रश्न") || plainLine.startsWith("उत्तर") || plainLine.startsWith("विवरण")) {
            return false
        }
        val lower = plainLine.lowercase()
        val hasNotUploaded = ("अपलोड नहीं हुई" in lower) ||
            ("कोई नई दैनिक" in lower) ||
            ("क्लास नहीं होती" in lower) ||
            ("प्रोसेसिंग चरण में है" in lower) ||
            ("लाइव/प्रोसेसिंग चरण" in lower) ||
            ("अभी लाइव/प्रोसेसिंग" in lower) ||
            ("अगली नियमित क्लास" in lower) ||
            ("क्लास उपलब्ध होगी, उसके प्रश्न-उत्तर" in lower)
        return hasNotUploaded
    }

    private fun detectSectionHeading(line: String): CurrentAffairCategory? {
        val trimmed = line.trim()
        val isBulletPrefixed = trimmed.startsWith("*") || trimmed.startsWith("-") || trimmed.startsWith("•")
        val clean = trimmed
            .replace(Regex("^[\\p{So}\\p{Sk}#:*•\\-]+\\s*"), "")
            .trim('#', '*', '-', '•', ':', ' ')
        if (clean.isEmpty() || clean.length > 160) return null
        if (clean.startsWith("प्रश्न") || clean.startsWith("उत्तर") || clean.startsWith("विवरण") || clean.startsWith("व्याख्या")) return null
        if (clean.endsWith("?") || clean.contains("।")) return null

        // For bullet-prefixed lines, only treat as a section switch when it's clearly a class summary header
        // (e.g. `* **राजस्थान करेंट अफेयर्स (`Rajasthan Utkarsh` — 12 दिसंबर 2026):**`), not a Q&A detail bullet
        if (isBulletPrefixed) {
            val looksLikeClassHeader = clean.contains("Utkarsh", ignoreCase = true) ||
                clean.endsWith(":") ||
                trimmed.endsWith(":") ||
                trimmed.endsWith(":**") ||
                SyncAndVersionEngine.extractDateFromTitle(clean) != null
            if (!looksLikeClassHeader) return null
        }

        val hasRaj = RAJASTHAN_SECTION_REGEX.containsMatchIn(clean)
        val hasNat = NATIONAL_SECTION_REGEX.containsMatchIn(clean)
        val lowerClean = clean.lowercase()
        val isRevisionHeading = !hasRaj && (
            "रिवीजन क्लास" in lowerClean ||
                "महारिवीजन" in lowerClean ||
                ("रिवीजन" in lowerClean && ("प्रमुख प्रश्न" in lowerClean || "भाग" in lowerClean)) ||
                "kumar gaurav" in lowerClean ||
                "कुमार गौरव" in lowerClean ||
                "फूल पत्ती" in lowerClean
            )
        return when {
            hasRaj && !hasNat -> CurrentAffairCategory.RAJASTHAN
            (hasNat || isRevisionHeading) && !hasRaj -> CurrentAffairCategory.NATIONAL_INTERNATIONAL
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
     * Parses Gemini's Hindi Current Affairs output across ALL common response structures:
     * 1) Strict 4-line (`1. शीर्षक` / `प्रश्न:` / `उत्तर:` / `विवरण:`)
     * 2) Q&A / MCQ blocks (`प्रश्न 1: ...?` + optional `(A)-(D)` options + `उत्तर:` + multi-line `व्याख्या/मुख्य बिंदु`)
     * 3) Markdown table rows (`| 1 | प्रश्न | उत्तर | विवरण |`)
     * 4) Numbered or bulleted headline+detail facts (`1. शीर्षक: विवरण...` or `• शीर्षक: विवरण...`)
     */
    internal fun parseFlexibleHindiQaBlocks(rawText: String): List<QaItem> {
        val now = System.currentTimeMillis()

        // 0. Check Markdown table rows if present
        val tableItems = parseMarkdownTableRows(rawText, now)
        if (tableItems.size >= 2) return tableItems

        // Normalize common Hindi/English Q&A markers while preserving inline **bold** emphasis for notes
        val normalized = rawText
            .replace(Regex("\\[([^\\]]+)]\\(https?://[^)]+\\)"), "$1")
            .replace(Regex("(?m)^\\s*[*•▪▸🔹🔸📌✅⭐➤➔\\-]+\\s*(?:\\*\\*)?(?:क्लास|वीडियो\\s*लिंक)(?:\\*\\*)?\\s*[:：].*$"), "")
            .replace(Regex("(?m)^[ \\t]*\\*\\*(\\d{1,2}[.)]\\s+[^\\n]+?)\\*\\*[ \\t]*$"), "$1")
            .replace(Regex("(?m)^\\s*[•▪▸🔹🔸📌✅⭐➤➔]\\s*"), "")
            .replace(Regex("(?m)^\\s*[-*]\\s+(?:\\*\\*)?(?=(?:प्रश्न|उत्तर|सही\\s*उत्तर|विवरण|व्याख्या|विस्तृत\\s*विवरण|प्रमुख\\s*तथ्य|मुख्य\\s*बिंदु|महत्वपूर्ण\\s*तथ्य|तथ्य|विशेष\\s*तथ्य|नोट))"), "")
            .replace(Regex("(?i)(?:^|\\n)[ \\t]*(?:\\*\\*)?(?:प्र\\.?\\s*\\d+|प्रश्न\\s*\\d+|सवाल\\s*\\d+|Q\\.?\\s*\\d+)[ \\t]*[:.\\-)][ \\t]*(?:\\*\\*)?[ \\t]*")) { match ->
                val num = Regex("\\d+").find(match.value)?.value ?: ""
                "\n\n$num. महत्वपूर्ण प्रश्न\nप्रश्न: "
            }
            .replace(Regex("(?m)^[ \\t]*(?:\\*\\*)?(?:सही\\s*उत्तर|उत्तर|उ\\.|Ans(?:wer)?)[ \\t]*[:：\\-][ \\t]*(?:\\*\\*)?[ \\t]*", RegexOption.IGNORE_CASE), "उत्तर: ")
            .replace(Regex("(?m)^[ \\t]*(?:\\*\\*)?(?:विवरण|व्याख्या|विस्तृत\\s*विवरण|मुख्य\\s*बिंदु|प्रमुख\\s*तथ्य|महत्वपूर्ण\\s*तथ्य|तथ्य|विशेष\\s*तथ्य|नोट|Explanation|Details?|Key\\s*Points?)[ \\t]*[:：\\-][ \\t]*(?:\\*\\*)?[ \\t]*", RegexOption.IGNORE_CASE), "विवरण: ")
            .replace(Regex("(?m)^[ \\t]*(?:\\*\\*)?(?:प्रश्न|सवाल|Question)[ \\t]*[:：\\-][ \\t]*(?:\\*\\*)?[ \\t]*", RegexOption.IGNORE_CASE), "प्रश्न: ")
            .trim()

        // Ensure numbered items always start a new block
        val spaced = normalized.replace(
            Regex("(?m)(?<!\\n)\\n(\\d{1,2}[.)]\\s+[^\\n]+)")
        ) { "\n\n${it.groupValues[1]}" }

        // 1. Parse Q&A blocks that have explicit `प्रश्न:` / `उत्तर:` (even with MCQ options or multi-bullet details)
        val qaByMarkers = parseMarkerDrivenQaBlocks(spaced, now)
            .filterNot { SyncAndVersionEngine.isCorruptedNonCurrentAffairsItem(it) }
        if (qaByMarkers.isNotEmpty()) {
            return qaByMarkers
        }

        // 2. Strict 4-line parser fallback (reject Hinglish/technical noise)
        val strictParsed = SyncAndVersionEngine.parseFourLineBlocks(spaced)
            .filter { item ->
                item.question.length >= 10 &&
                    item.answer.isNotBlank() &&
                    item.answer != "विवरण देखें" &&
                    !SyncAndVersionEngine.isCorruptedNonCurrentAffairsItem(item)
            }
        if (strictParsed.isNotEmpty()) {
            return strictParsed.mapIndexed { idx, item ->
                item.copy(title = cleanTitleFromItem(item.title, item.question, idx + 1))
            }
        }

        // 3. Numbered headline + body chunks (`1. शीर्षक...`), skipping intro video/channel summary blocks
        val numberedChunks = spaced.split(Regex("(?m)(?=^\\d{1,2}[.)]\\s+)"))
            .map { it.trim() }
            .filter { chunk ->
                chunk.length >= 30 &&
                    Regex("^\\d{1,2}[.)]\\s+").containsMatchIn(chunk) &&
                    !chunk.contains("youtube.com", ignoreCase = true) &&
                    !chunk.contains("वीडियो लिंक") &&
                    !chunk.contains("Utkarsh Classes", ignoreCase = true) &&
                    !chunk.contains("Utkarsh Rajasthan", ignoreCase = true)
            }

        if (numberedChunks.isNotEmpty()) {
            val items = mutableListOf<QaItem>()
            for (chunk in numberedChunks) {
                val lines = chunk.lines().map { it.trim() }.filter { it.isNotEmpty() }
                if (lines.isEmpty()) continue
                val first = lines.first().replace(Regex("^\\d{1,2}[.)]\\s*"), "").trim()
                val rest = lines.drop(1)

                val item = buildQaFromHeadlineAndRest(first, rest, items.size + 1, now)
                if (item != null && !SyncAndVersionEngine.isCorruptedNonCurrentAffairsItem(item)) {
                    items.add(item)
                }
            }
            if (items.isNotEmpty()) return items
        }

        // 4. Bullet / Colon one-liner topic fallback (`* शीर्षक: तथ्य...`)
        val bulletLines = rawText.lines()
            .map { it.trim().replace(Regex("^[•▪▸🔹🔸📌✅⭐\\-*]+\\s*"), "").trim() }
            .filter { line ->
                line.length >= 35 &&
                    (":" in line || "—" in line || " - " in line) &&
                    !line.startsWith("क्लास:") &&
                    !line.startsWith("वीडियो लिंक:") &&
                    !line.contains("http://", ignoreCase = true) &&
                    !line.contains("https://", ignoreCase = true) &&
                    !line.contains("Utkarsh Classes", ignoreCase = true)
            }

        if (bulletLines.isNotEmpty()) {
            val items = mutableListOf<QaItem>()
            for (line in bulletLines) {
                val sepIdx = listOf(line.indexOf(':'), line.indexOf('—'), line.indexOf(" - "))
                    .filter { it in 5..90 }
                    .minOrNull() ?: continue
                val head = line.substring(0, sepIdx).replace("**", "").trim()
                val body = line.substring(sepIdx + 1).replace("**", "").trim().trimStart('-', '—', ':', ' ')
                if (head.length < 5 || body.length < 15) continue
                val num = items.size + 1
                val candidate = QaItem(
                    id = "gem_b_${now}_$num",
                    title = "$num. ${head.take(80)}",
                    question = if (head.endsWith("?")) head else "$head के संबंध में प्रमुख करंट अफेयर तथ्य क्या है?",
                    answer = body.substringBefore("।").ifBlank { body }.take(260),
                    detail = body.take(3500)
                )
                if (!SyncAndVersionEngine.isCorruptedNonCurrentAffairsItem(candidate)) {
                    items.add(candidate)
                }
            }
            if (items.isNotEmpty()) return items
        }

        return emptyList()
    }

    /**
     * Stateful line-by-line parser for Gemini Hindi Q&A blocks. Handles blank lines inside
     * multi-bullet `विवरण:` lists, optional MCQ `(A)-(D)` lines, and skips non-Q&A intro text.
     */
    private fun parseMarkerDrivenQaBlocks(spaced: String, now: Long): List<QaItem> {
        val items = mutableListOf<QaItem>()
        val mcqOptionRegex = Regex("^[(（]?[A-Da-dकखगघ1-4][)）.]\\s+.+")
        val numberedHeadlineRegex = Regex("^\\d{1,2}[.)]\\s+(.+)")

        var titleLine = ""
        var questionText = ""
        var answerText = ""
        val detailLines = mutableListOf<String>()
        var inDetailSection = false

        fun flushCurrent() {
            val cleanAns = answerText.replace("**", "").trim()
            if (questionText.length >= 8 && cleanAns.isNotBlank()) {
                val num = items.size + 1
                val finalTitle = cleanTitleFromItem(titleLine.replace("**", ""), questionText.replace("**", ""), num)
                val finalDetail = detailLines
                    .filter { it.isNotBlank() }
                    .joinToString("\n")
                    .trim()
                    .ifBlank { "$questionText — सही उत्तर: $cleanAns" }
                items.add(
                    QaItem(
                        id = "gem_${now}_$num",
                        title = finalTitle.take(260),
                        question = questionText.take(1000),
                        answer = cleanAns.take(500),
                        detail = finalDetail.take(3500)
                    )
                )
            }
            titleLine = ""
            questionText = ""
            answerText = ""
            detailLines.clear()
            inDetailSection = false
        }

        for (rawLine in spaced.lines()) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue
            if (line.contains("http://", ignoreCase = true) || line.contains("https://", ignoreCase = true)) {
                continue
            }

            val isNumberedHeading = numberedHeadlineRegex.matches(line) &&
                !line.startsWith("प्रश्न:") &&
                !line.startsWith("उत्तर:") &&
                !line.startsWith("विवरण:")

            when {
                isNumberedHeading -> {
                    if (answerText.isNotBlank()) {
                        flushCurrent()
                    }
                    titleLine = line
                    questionText = ""
                    inDetailSection = false
                }
                line.startsWith("प्रश्न:") -> {
                    if (answerText.isNotBlank()) {
                        flushCurrent()
                    }
                    inDetailSection = false
                    questionText = line.removePrefix("प्रश्न:").trim()
                }
                line.startsWith("उत्तर:") -> {
                    if (questionText.isBlank() && titleLine.isNotBlank()) {
                        questionText = titleLine.replace(Regex("^\\d{1,2}[.)]\\s*"), "").trim()
                    }
                    inDetailSection = false
                    answerText = line.removePrefix("उत्तर:").trim()
                }
                line.startsWith("विवरण:") -> {
                    inDetailSection = true
                    val d = line.removePrefix("विवरण:").trim()
                    if (d.isNotBlank()) detailLines.add(cleanBulletLine(d))
                }
                inDetailSection -> {
                    val cleanedBullet = cleanBulletLine(line)
                    if (cleanedBullet.isNotBlank()) {
                        detailLines.add(if (rawLine.trimStart().startsWith("*") || rawLine.trimStart().startsWith("-")) "• $cleanedBullet" else cleanedBullet)
                    }
                }
                mcqOptionRegex.matches(line) -> {
                    // Skip raw MCQ options (A)-(D) to keep copyable notes concise
                }
                questionText.isNotBlank() && answerText.isBlank() && line.length <= 180 -> {
                    questionText = "$questionText $line".trim()
                }
                answerText.isNotBlank() -> {
                    val cleanedBullet = cleanBulletLine(line)
                    if (cleanedBullet.isNotBlank()) detailLines.add("• $cleanedBullet")
                }
            }
        }
        flushCurrent()
        return items
    }

    private fun cleanBulletLine(line: String): String {
        return line
            .replace(Regex("^[•▪▸🔹🔸📌✅⭐\\-]+\\s*"), "")
            .replace(Regex("^\\*\\s+"), "")
            .replace(Regex("(?<!\\*)\\*([^*\\n]{2,})\\*(?!\\*)"), "$1")
            .trim()
    }

    private fun buildQaFromHeadlineAndRest(
        first: String,
        rest: List<String>,
        num: Int,
        now: Long
    ): QaItem? {
        val cleanFirst = first.replace("**", "").trim()
        if (rest.isEmpty()) {
            // Single line `1. शीर्षक: विवरण`
            val sep = cleanFirst.indexOf(':').takeIf { it in 5..85 } ?: return null
            val head = cleanFirst.substring(0, sep).trim()
            val body = cleanFirst.substring(sep + 1).replace("**", "").trim()
            if (body.length < 15) return null
            return QaItem(
                id = "gem_n_${now}_$num",
                title = "$num. ${head.take(80)}",
                question = if (head.endsWith("?")) head else "$head के संबंध में प्रमुख तथ्य क्या हैं?",
                answer = body.substringBefore("।").ifBlank { body }.take(260),
                detail = body.take(3500)
            )
        }

        val ansLine = (rest.firstOrNull { it.startsWith("उत्तर:") }
            ?.removePrefix("उत्तर:")?.trim()
            ?: rest.first().removePrefix("विवरण:").trim().substringBefore("।").take(220))
            .replace("**", "")
            .trim()

        val detailText = rest
            .filterNot { it.startsWith("उत्तर:") }
            .joinToString(" ") { it.removePrefix("विवरण:").removePrefix("-").removePrefix("*").trim() }
            .trim()
            .ifBlank { rest.joinToString(" ") }

        if (cleanFirst.length < 8 || ansLine.isBlank()) return null
        return QaItem(
            id = "gem_n_${now}_$num",
            title = "$num. ${cleanFirst.take(80)}",
            question = if (cleanFirst.endsWith("?")) cleanFirst else "$cleanFirst के संबंध में प्रमुख तथ्य क्या हैं?",
            answer = ansLine.take(500),
            detail = detailText.take(3500)
        )
    }

    private fun parseMarkdownTableRows(rawText: String, now: Long): List<QaItem> {
        val items = mutableListOf<QaItem>()
        for (line in rawText.lines()) {
            val t = line.trim()
            if (!t.startsWith("|") || !t.endsWith("|")) continue
            if (t.contains("---")) continue
            val cols = t.trim('|').split("|").map { it.trim() }.filter { it.isNotBlank() }
            if (cols.size < 2) continue
            val firstLower = cols.first().lowercase()
            if ("प्रश्न" in firstLower || "क्र" in firstLower || "question" in firstLower || "शीर्षक" in firstLower) {
                continue
            }
            val shifted = if (cols.first().matches(Regex("^\\d+[.)]?$"))) cols.drop(1) else cols
            if (shifted.size < 2) continue
            val q = shifted[0]
            val a = shifted[1]
            val d = shifted.drop(2).joinToString(" ").ifBlank { "$q — $a" }
            if (q.length < 8 || a.isBlank()) continue
            val num = items.size + 1
            items.add(
                QaItem(
                    id = "gem_t_${now}_$num",
                    title = cleanTitleFromItem("", q, num),
                    question = q.take(1000),
                    answer = a.take(500),
                    detail = d.take(3500)
                )
            )
        }
        return items
    }

    private fun cleanTitleFromItem(title: String, question: String, index: Int): String {
        val stripped = title.replace(Regex("^\\d{1,2}[.)]\\s*"), "").trim()
        val best = if (stripped.isBlank() || stripped == "महत्वपूर्ण प्रश्न") {
            question.replace("?", "").trim().take(70)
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
            val strippedTitle = item.title.replace(Regex("^\\d{1,2}[.)]\\s*"), "").trim()
            result.add(item.copy(title = "$idx. $strippedTitle"))
        }
        return result
    }
}
