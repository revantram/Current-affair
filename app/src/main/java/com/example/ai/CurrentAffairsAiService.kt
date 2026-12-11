package com.example.ai

import android.util.Log
import com.example.data.CurrentAffairCategory
import com.example.data.QaItem
import com.example.data.YouTubeVideoContext
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.Content
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

private const val TAG = "CurrentAffairsAI"
private const val PRIMARY_TIMEOUT_MS = 20_000L
private const val FALLBACK_TIMEOUT_MS = 22_000L
private const val VIDEO_SINGLE_ATTEMPT_TIMEOUT_MS = 22_000L
private const val TOTAL_EXTRACTION_BUDGET_MS = 45_000L

private val TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:429|503|504)\\b")
private val NON_TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:400|401|403)\\b")
private val TRANSIENT_SERVER_ERROR_PHRASES = listOf(
    "unavailable",
    "overloaded",
    "high demand",
    "resource exhausted",
    "resource_exhausted",
    "quota",
    "rate limit",
    "too many requests",
    "deadline exceeded",
)

class CurrentAffairsAiService {

    private val restClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .writeTimeout(10, TimeUnit.SECONDS)
            .callTimeout(28, TimeUnit.SECONDS)
            .build()
    }

    private val qaListSchema = Schema.obj(
        properties = mapOf(
            "items" to Schema.array(
                items = Schema.obj(
                    properties = mapOf(
                        "title" to Schema.string(description = "संक्षिप्त क्रमांकित हिंदी शीर्षक, जैसे '1. प्रवासी राजस्थानी दिवस 2026'"),
                        "question" to Schema.string(description = "परीक्षा उपयोगी सटीक हिंदी प्रश्न (बिना किसी टाइमस्टैम्प के)"),
                        "answer" to Schema.string(description = "संक्षिप्त और सटीक हिंदी उत्तर"),
                        "detail" to Schema.string(description = "तथ्यों सहित विस्तृत हिंदी विवरण (बिना किसी वीडियो टाइमस्टैम्प के)")
                    )
                ),
                description = "4-लाइन हिंदी करंट अफेयर प्रश्नों की सूची"
            )
        )
    )

    private fun structuredConfig(level: ThinkingLevel) = generationConfig {
        responseMimeType = "application/json"
        responseSchema = qaListSchema
        maxOutputTokens = 8192
        thinkingConfig = thinkingConfig {
            thinkingLevel = level
        }
    }

    private fun textConfig(level: ThinkingLevel) = generationConfig {
        maxOutputTokens = 2048
        thinkingConfig = thinkingConfig {
            thinkingLevel = level
        }
    }

    private val primaryStructuredModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-4-hydrogen",
            generationConfig = structuredConfig(ThinkingLevel.LOW),
            systemInstruction = content {
                text(
                    "तुम एक विशेषज्ञ हिंदी प्रतियोगी परीक्षा करंट अफेयर्स संपादक हो। " +
                        "दिए गए वीडियो, ट्रांसक्रिप्ट या कच्चे नोट्स से सख्त 4-लाइन हिंदी प्रारूप " +
                        "(संक्षिप्त क्रमांकित शीर्षक, प्रश्न, उत्तर, विस्तृत विवरण) में परीक्षा-उपयोगी प्रश्न तैयार करो। " +
                        "किसी भी वीडियो टाइमस्टैम्प (जैसे 05:20) का उपयोग बिल्कुल न करो।"
                )
            }
        )
    }

    private val fallbackStructuredModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.5-flash-lite",
            generationConfig = structuredConfig(ThinkingLevel.MINIMAL),
            systemInstruction = content {
                text(
                    "तुम एक विशेषज्ञ हिंदी प्रतियोगी परीक्षा करंट अफेयर्स संपादक हो। " +
                        "दिए गए वीडियो, ट्रांसक्रिप्ट या कच्चे नोट्स से सख्त 4-लाइन हिंदी प्रारूप " +
                        "(संक्षिप्त क्रमांकित शीर्षक, प्रश्न, उत्तर, विस्तृत विवरण) में परीक्षा-उपयोगी प्रश्न तैयार करो। " +
                        "किसी भी वीडियो टाइमस्टैम्प का उपयोग न करो।"
                )
            }
        )
    }

    private val primaryRevisionModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-4-hydrogen",
            generationConfig = textConfig(ThinkingLevel.LOW),
            systemInstruction = content {
                text(
                    "तुम राजस्थान एवं राष्ट्रीय/अंतर्राष्ट्रीय प्रतियोगी परीक्षाओं (RAS, RPSC, SSC, UPSC) के त्वरित रिविजन शिक्षक हो। " +
                        "हमेशा स्पष्ट, संक्षिप्त और परीक्षा-उपयोगी हिंदी में उत्तर दो। कोई टाइमस्टैम्प मत लिखो।"
                )
            }
        )
    }

    private val fallbackRevisionModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.5-flash-lite",
            generationConfig = textConfig(ThinkingLevel.MINIMAL),
            systemInstruction = content {
                text(
                    "तुम राजस्थान एवं राष्ट्रीय/अंतर्राष्ट्रीय प्रतियोगी परीक्षाओं (RAS, RPSC, SSC, UPSC) के त्वरित रिविजन शिक्षक हो। " +
                        "हमेशा स्पष्ट, संक्षिप्त और परीक्षा-उपयोगी हिंदी में उत्तर दो। कोई टाइमस्टैम्प मत लिखो।"
                )
            }
        )
    }

    private fun isTransientAiFailure(e: Exception): Boolean {
        if (e is RequestTimeoutException || e is QuotaExceededException) {
            return true
        }
        if (e is ServerException) {
            val message = e.message.orEmpty().lowercase()
            if ("app check" in message || NON_TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message)) {
                return false
            }
            return TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message) ||
                TRANSIENT_SERVER_ERROR_PHRASES.any { phrase -> phrase in message }
        }
        return false
    }

    private suspend fun <T> runWithFallback(
        primary: GenerativeModel,
        fallback: GenerativeModel,
        primaryTimeoutMs: Long = PRIMARY_TIMEOUT_MS,
        fallbackTimeoutMs: Long = FALLBACK_TIMEOUT_MS,
        block: suspend (GenerativeModel) -> T
    ): T {
        try {
            return withTimeout(primaryTimeoutMs) { block(primary) }
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "Primary model timed out after ${primaryTimeoutMs}ms; falling back", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isTransientAiFailure(e)) {
                throw e
            }
            Log.w(TAG, "Primary model hit transient error; falling back", e)
        }
        return withTimeout(fallbackTimeoutMs) { block(fallback) }
    }

    private fun parseStructuredQaJson(jsonString: String): List<QaItem> {
        val cleaned = jsonString.trim()
            .removePrefix("```json")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()
        if (cleaned.isBlank()) {
            throw IllegalStateException("Gemini से खाली उत्तर प्राप्त हुआ। कृपया पुनः प्रयास करें।")
        }
        val root = JSONObject(cleaned)
        val arr = root.getJSONArray("items")
        val now = System.currentTimeMillis()
        val result = mutableListOf<QaItem>()
        for (i in 0 until arr.length()) {
            val obj = arr.getJSONObject(i)
            val titleRaw = obj.optString("title").trim()
            val numberedTitle = if (titleRaw.matches(Regex("^\\d+\\..*"))) {
                titleRaw
            } else {
                "${i + 1}. $titleRaw"
            }
            val question = obj.optString("question").trim()
            val answer = obj.optString("answer").trim()
            val detail = obj.optString("detail").trim()
            if (question.isNotBlank() && answer.isNotBlank()) {
                result.add(
                    QaItem(
                        id = "ai_${now}_${i + 1}",
                        title = numberedTitle.take(300),
                        question = question.take(1000),
                        answer = answer.take(500),
                        detail = detail.take(4000)
                    )
                )
            }
        }
        return result
    }

    private suspend fun streamStructuredContent(
        requestContent: Content,
        primaryTimeoutMs: Long = PRIMARY_TIMEOUT_MS,
        fallbackTimeoutMs: Long = FALLBACK_TIMEOUT_MS
    ): List<QaItem> {
        val jsonString = runWithFallback(
            primary = primaryStructuredModel,
            fallback = fallbackStructuredModel,
            primaryTimeoutMs = primaryTimeoutMs,
            fallbackTimeoutMs = fallbackTimeoutMs
        ) { model ->
            val buffer = StringBuilder()
            model.generateContentStream(requestContent).collect { chunk ->
                val delta = chunk.text
                if (!delta.isNullOrEmpty()) {
                    buffer.append(delta)
                }
            }
            buffer.toString()
        }
        return parseStructuredQaJson(jsonString)
    }

    /**
     * Optional end-user Gemini API key fallback (only used when user explicitly enters their own key
     * in Settings). Supports direct YouTube URL analysis (`file_data.file_uri`) + structured JSON output.
     */
    private suspend fun callUserKeyGeminiStructured(
        apiKey: String,
        promptText: String,
        youtubeWatchUrl: String? = null
    ): List<QaItem> = withContext(Dispatchers.IO) {
        val models = listOf("gemini-3.5-flash-lite", "gemini-4-hydrogen")
        var lastError: Exception? = null

        for (model in models) {
            try {
                val parts = JSONArray()
                if (!youtubeWatchUrl.isNullOrBlank()) {
                    parts.put(
                        JSONObject().put(
                            "file_data",
                            JSONObject().put("file_uri", youtubeWatchUrl)
                        )
                    )
                }
                parts.put(JSONObject().put("text", promptText))

                val schemaObj = JSONObject()
                    .put("type", "OBJECT")
                    .put(
                        "properties",
                        JSONObject().put(
                            "items",
                            JSONObject()
                                .put("type", "ARRAY")
                                .put(
                                    "items",
                                    JSONObject()
                                        .put("type", "OBJECT")
                                        .put(
                                            "properties",
                                            JSONObject()
                                                .put("title", JSONObject().put("type", "STRING"))
                                                .put("question", JSONObject().put("type", "STRING"))
                                                .put("answer", JSONObject().put("type", "STRING"))
                                                .put("detail", JSONObject().put("type", "STRING"))
                                        )
                                        .put("required", JSONArray(listOf("title", "question", "answer", "detail")))
                                )
                        )
                    )
                    .put("required", JSONArray(listOf("items")))

                val payload = JSONObject()
                    .put(
                        "system_instruction",
                        JSONObject().put(
                            "parts",
                            JSONArray().put(
                                JSONObject().put(
                                    "text",
                                    "तुम एक विशेषज्ञ हिंदी प्रतियोगी परीक्षा करंट अफेयर्स संपादक हो। " +
                                        "सख्त 4-लाइन हिंदी प्रारूप (संक्षिप्त क्रमांकित शीर्षक, प्रश्न, उत्तर, विस्तृत विवरण) में " +
                                        "बिना किसी टाइमस्टैम्प के परीक्षा-उपयोगी प्रश्न तैयार करो।"
                                )
                            )
                        )
                    )
                    .put(
                        "contents",
                        JSONArray().put(JSONObject().put("role", "user").put("parts", parts))
                    )
                    .put(
                        "generationConfig",
                        JSONObject()
                            .put("responseMimeType", "application/json")
                            .put("responseSchema", schemaObj)
                            .put("maxOutputTokens", 8192)
                    )

                val req = Request.Builder()
                    .url("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent")
                    .header("x-goog-api-key", apiKey.trim())
                    .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                    .build()

                restClient.newCall(req).execute().use { resp ->
                    val bodyStr = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) {
                        throw IllegalStateException("Gemini API HTTP ${resp.code}: ${bodyStr.take(240)}")
                    }
                    val root = JSONObject(bodyStr)
                    val textOut = root.optJSONArray("candidates")
                        ?.optJSONObject(0)
                        ?.optJSONObject("content")
                        ?.optJSONArray("parts")
                        ?.optJSONObject(0)
                        ?.optString("text")
                        .orEmpty()
                    val parsed = parseStructuredQaJson(textOut)
                    if (parsed.isNotEmpty()) return@withContext parsed
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                lastError = e
                Log.w(TAG, "User-key Gemini REST call failed on $model: ${e.message}")
            }
        }
        throw (lastError ?: IllegalStateException("Gemini API से कोई प्रश्न नहीं मिला।"))
    }

    suspend fun formatNotesToFourLinePattern(
        rawInput: String,
        date: String,
        category: CurrentAffairCategory,
        optionalUserApiKey: String = ""
    ): List<QaItem> {
        val promptText = buildString {
            appendLine("तारीख: $date")
            appendLine("श्रेणी: ${category.labelHi}")
            appendLine("नीचे दिए गए कच्चे नोट्स या समाचार को सख्त 4-लाइन हिंदी करंट अफेयर प्रश्नों (बिना किसी टाइमस्टैम्प के) में व्यवस्थित करो:")
            appendLine()
            appendLine(rawInput.trim())
        }
        if (optionalUserApiKey.isNotBlank()) {
            return try {
                withTimeout(TOTAL_EXTRACTION_BUDGET_MS) {
                    callUserKeyGeminiStructured(optionalUserApiKey, promptText)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "User-key formatting failed; falling back to Firebase AI Logic", e)
                streamStructuredContent(content { text(promptText) })
            }
        }
        return streamStructuredContent(content { text(promptText) })
    }

    private suspend fun streamSingleModelStructured(
        model: GenerativeModel,
        requestContent: Content,
        timeoutMs: Long
    ): List<QaItem> {
        val jsonString = withTimeout(timeoutMs) {
            val buffer = StringBuilder()
            model.generateContentStream(requestContent).collect { chunk ->
                val delta = chunk.text
                if (!delta.isNullOrEmpty()) {
                    buffer.append(delta)
                }
            }
            buffer.toString()
        }
        return parseStructuredQaJson(jsonString)
    }

    suspend fun extractFourLineNotesFromYouTube(
        videoContext: YouTubeVideoContext,
        date: String,
        category: CurrentAffairCategory,
        optionalUserApiKey: String = ""
    ): List<QaItem> = withTimeout(TOTAL_EXTRACTION_BUDGET_MS) {
        val hasTranscript = videoContext.transcriptText.length >= 120
        val contextMetaBlock = buildString {
            appendLine("तारीख: $date")
            appendLine("श्रेणी: ${category.labelHi}")
            appendLine("YouTube लिंक: ${videoContext.watchUrl}")
            if (videoContext.title.isNotBlank()) {
                appendLine("वीडियो शीर्षक: ${videoContext.title}")
            }
            if (videoContext.authorName.isNotBlank()) {
                appendLine("चैनल: ${videoContext.authorName}")
            }
            if (videoContext.description.isNotBlank()) {
                appendLine("विवरण:")
                appendLine(videoContext.description.take(3000))
            }
            if (videoContext.transcriptText.isNotBlank()) {
                appendLine("कैप्शन/ट्रांसक्रिप्ट:")
                appendLine(videoContext.transcriptText.take(14000))
            }
            appendLine()
            appendLine(
                "इस दैनिक करंट अफेयर्स क्लास से मुख्य परीक्षा-उपयोगी प्रश्नों (लगभग 6 से 10 प्रश्न) को " +
                    "सख्त 4-लाइन हिंदी प्रारूप (1. संक्षिप्त शीर्षक, प्रश्न, उत्तर, विस्तृत विवरण) में निकालो। " +
                    "वीडियो के किसी भी टाइमस्टैम्प (जैसे 12:30) का उपयोग बिल्कुल न करो।"
            )
        }

        // If user explicitly configured their own Gemini API key in Settings, run it FIRST
        // for fast direct extraction (~5-15s) instead of waiting on App Check first.
        if (optionalUserApiKey.isNotBlank()) {
            val userKeyErr: Exception? = try {
                return@withTimeout callUserKeyGeminiStructured(
                    apiKey = optionalUserApiKey,
                    promptText = contextMetaBlock,
                    youtubeWatchUrl = if (hasTranscript) null else videoContext.watchUrl
                )
            } catch (e: CancellationException) {
                throw e
            } catch (restErr: Exception) {
                if (!hasTranscript && (videoContext.description.length >= 60 || videoContext.title.isNotBlank())) {
                    try {
                        return@withTimeout callUserKeyGeminiStructured(
                            apiKey = optionalUserApiKey,
                            promptText = contextMetaBlock,
                            youtubeWatchUrl = null
                        )
                    } catch (e: CancellationException) {
                        throw e
                    } catch (fallbackErr: Exception) {
                        fallbackErr
                    }
                } else {
                    restErr
                }
            }
            Log.w(TAG, "User-key extraction failed; trying Firebase AI Logic: ${userKeyErr?.message}")
        }

        // Primary Keyless Engine: Firebase AI Logic (`Firebase.ai`)
        // Fast Path (~5-12s): When real YouTube captions/transcript were fetched, send text directly
        if (hasTranscript) {
            return@withTimeout streamStructuredContent(
                requestContent = content { text(contextMetaBlock) },
                primaryTimeoutMs = PRIMARY_TIMEOUT_MS,
                fallbackTimeoutMs = FALLBACK_TIMEOUT_MS
            )
        }

        // No-Caption Path: Single fast attempt via gemini-3.5-flash-lite with strict 22s cap
        val videoRequest = content {
            fileData(uri = videoContext.watchUrl, mimeType = "video/mp4")
            text(contextMetaBlock)
        }
        try {
            return@withTimeout streamSingleModelStructured(
                model = fallbackStructuredModel,
                requestContent = videoRequest,
                timeoutMs = VIDEO_SINGLE_ATTEMPT_TIMEOUT_MS
            )
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            if (videoContext.description.length >= 60) {
                Log.w(TAG, "Direct YouTube video analysis timed out; extracting from video description")
                return@withTimeout streamSingleModelStructured(
                    model = fallbackStructuredModel,
                    requestContent = content { text(contextMetaBlock) },
                    timeoutMs = 15_000L
                )
            }
            throw e
        } catch (e: CancellationException) {
            throw e
        } catch (videoErr: Exception) {
            if (videoContext.description.length >= 60 && !isAppCheckFailure(videoErr)) {
                Log.w(TAG, "Direct YouTube video analysis failed; extracting from video description", videoErr)
                return@withTimeout streamSingleModelStructured(
                    model = fallbackStructuredModel,
                    requestContent = content { text(contextMetaBlock) },
                    timeoutMs = 15_000L
                )
            }
            throw videoErr
        }
    }

    suspend fun streamQuickRevision(
        date: String,
        category: CurrentAffairCategory,
        items: List<QaItem>,
        onChunk: (String) -> Unit
    ): String {
        val contextBlock = items.joinToString("\n\n") { item ->
            "${item.title}\nप्रश्न: ${item.question}\nउत्तर: ${item.answer}\nविवरण: ${item.detail}"
        }
        val prompt = """
            तारीख: $date (${category.labelHi})
            नीचे दिए गए करंट अफेयर्स के आधार पर परीक्षा के लिए एक छोटा और उच्च-प्रभाव 'त्वरित रिविजन कैप्सूल' तैयार करो:
            1) सबसे महत्वपूर्ण वन-लाइनर मुख्य बिंदु (बुलेट्स में)
            2) 3 संभावित परीक्षा-स्तरीय त्वरित अभ्यास प्रश्न (उत्तर सहित)

            डेटा:
            $contextBlock
        """.trimIndent()

        return runWithFallback(
            primary = primaryRevisionModel,
            fallback = fallbackRevisionModel
        ) { model ->
            val accumulated = StringBuilder()
            model.generateContentStream(prompt).collect { chunk ->
                val delta = chunk.text
                if (!delta.isNullOrEmpty()) {
                    accumulated.append(delta)
                    onChunk(accumulated.toString())
                }
            }
            accumulated.toString()
        }
    }

    companion object {
        private fun collectErrorChain(error: Throwable): List<Throwable> {
            val list = mutableListOf<Throwable>()
            var cur: Throwable? = error
            var guard = 0
            while (cur != null && guard < 8) {
                list.add(cur)
                cur = cur.cause
                guard++
            }
            return list
        }

        fun isAppCheckFailure(error: Throwable): Boolean {
            val chainText = collectErrorChain(error).joinToString(" | ") { t ->
                "${t::class.simpleName.orEmpty()} ${t.message.orEmpty()}"
            }.lowercase()
            return "app check" in chainText ||
                "appcheck" in chainText ||
                "recaptcha" in chainText ||
                "attestation" in chainText ||
                "403" in chainText ||
                "permission_denied" in chainText
        }

        fun toFriendlyHindiError(error: Throwable): String {
            val chain = collectErrorChain(error)
            val fullLower = chain.joinToString(" | ") { t ->
                "${t::class.simpleName.orEmpty()}: ${t.message.orEmpty()}"
            }.lowercase()
            val innerDetail = chain.drop(1)
                .mapNotNull { it.message?.trim()?.takeIf(String::isNotBlank) }
                .firstOrNull { !it.equals("Something unexpected happened.", ignoreCase = true) }

            return when {
                error is TimeoutCancellationException ||
                    "timeout" in fullLower ||
                    "timed out" in fullLower ||
                    "deadline" in fullLower ->
                    "YouTube वीडियो विश्लेषण में समय समाप्त हो गया (45 सेकंड)। कृपया पुनः प्रयास करें।"
                isAppCheckFailure(error) ->
                    "Firebase App Check अस्वीकृत हुआ। सेटिंग्स में अपना फ्री Gemini API Key डालकर 15 सेकंड में सीधे नोट्स निकालें।"
                "401" in fullLower || "api key not valid" in fullLower || "api_key_invalid" in fullLower ->
                    "आपका Gemini API Key अमान्य है। कृपया सेटिंग्स में सही Key जांचें।"
                "429" in fullLower || "quota" in fullLower || "resource_exhausted" in fullLower ->
                    "Gemini कोटा अभी व्यस्त है। कुछ सेकंड बाद पुनः प्रयास करें।"
                "unable to resolve host" in fullLower ||
                    "unknownhost" in fullLower ||
                    "connectexception" in fullLower ||
                    "failed to connect" in fullLower ||
                    "network" in fullLower ->
                    "इंटरनेट कनेक्शन उपलब्ध नहीं है। नेटवर्क जांच कर पुनः प्रयास करें।"
                error.message.equals("Something unexpected happened.", ignoreCase = true) && !innerDetail.isNullOrBlank() ->
                    "YouTube से नोट्स निकालने में समस्या आई (${innerDetail.take(110)})। सेटिंग्स में Gemini API Key डालकर भी तुरंत निकाल सकते हैं।"
                error.message.equals("Something unexpected happened.", ignoreCase = true) ->
                    "YouTube वीडियो सीधा प्रोसेस नहीं हो सका। सेटिंग्स में अपना फ्री Gemini API Key डालकर पुनः प्रयास करें।"
                else ->
                    error.localizedMessage ?: "YouTube वीडियो से प्रश्न निकालने में त्रुटि आई।"
            }
        }
    }
}
