package com.example.ai

import android.util.Log
import com.example.data.CurrentAffairCategory
import com.example.data.QaItem
import com.example.data.SyncAndVersionEngine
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
import com.google.firebase.ai.type.Tool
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
private const val TOTAL_EXTRACTION_BUDGET_MS = 70_000L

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
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(55, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .callTimeout(58, TimeUnit.SECONDS)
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
                        "दिए गए YouTube वीडियो लिंक या कच्चे नोट्स से केवल वास्तविक समसामयिक (करंट अफेयर्स) घटनाओं पर आधारित " +
                        "परीक्षा-उपयोगी प्रश्न सख्त 4-लाइन हिंदी प्रारूप (संक्षिप्त क्रमांकित शीर्षक, प्रश्न, उत्तर, विस्तृत विवरण) में तैयार करो। " +
                        "कोचिंग बैच, ऐप, ई-बुक, टेस्ट लिंक, चैनल प्रचार या एपिसोड नंबर से कोई प्रश्न बिल्कुल न बनाओ। " +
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
                        "दिए गए YouTube वीडियो लिंक या कच्चे नोट्स से केवल वास्तविक समसामयिक (करंट अफेयर्स) घटनाओं पर आधारित " +
                        "परीक्षा-उपयोगी प्रश्न सख्त 4-लाइन हिंदी प्रारूप (संक्षिप्त क्रमांकित शीर्षक, प्रश्न, उत्तर, विस्तृत विवरण) में तैयार करो। " +
                        "कोचिंग बैच, ऐप, ई-बुक, टेस्ट लिंक, चैनल प्रचार या एपिसोड नंबर से कोई प्रश्न न बनाओ। " +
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

    private fun groundedConfig(level: ThinkingLevel) = generationConfig {
        maxOutputTokens = 6144
        thinkingConfig = thinkingConfig {
            thinkingLevel = level
        }
    }

    // Grounded Google Search + URL Context models handle 1.5–2 hour YouTube classes reliably
    // without hitting the 1M video-frame token limit or falling back to promo descriptions.
    private val primaryGroundedModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-4-hydrogen",
            tools = listOf(Tool.googleSearch(), Tool.urlContext()),
            generationConfig = groundedConfig(ThinkingLevel.LOW),
            systemInstruction = content {
                text(
                    "तुम एक विशेषज्ञ हिंदी प्रतियोगी परीक्षा करंट अफेयर्स संपादक हो। " +
                        "केवल वास्तविक समसामयिक (करंट अफेयर्स) घटनाओं पर आधारित 8 से 10 परीक्षा-उपयोगी प्रश्न " +
                        "सख्त 4-लाइन हिंदी प्रारूप में लिखो। प्रत्येक प्रश्न के बीच एक खाली लाइन रखो:\n" +
                        "1. संक्षिप्त शीर्षक\nप्रश्न: ...\nउत्तर: ...\nविवरण: ...\n\n" +
                        "कोचिंग बैच, ऐप, ई-बुक, टेस्ट लिंक, चैनल का नाम, शिक्षक का नाम या एपिसोड नंबर से कोई प्रश्न बिल्कुल मत बनाओ। " +
                        "किसी भी वीडियो टाइमस्टैम्प या मार्कडाउन (जैसे ** या ```) का उपयोग न करो।"
                )
            }
        )
    }

    // Primary search-only fallback in case urlContext stalls or rejects a YouTube watch page
    private val searchOnlyPrimaryModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-4-hydrogen",
            tools = listOf(Tool.googleSearch()),
            generationConfig = groundedConfig(ThinkingLevel.LOW),
            systemInstruction = content {
                text(
                    "तुम एक विशेषज्ञ हिंदी प्रतियोगी परीक्षा करंट अफेयर्स संपादक हो। " +
                        "केवल वास्तविक समसामयिक (करंट अफेयर्स) घटनाओं पर आधारित 8 से 10 परीक्षा-उपयोगी प्रश्न " +
                        "सख्त 4-लाइन हिंदी प्रारूप में लिखो। प्रत्येक प्रश्न के बीच एक खाली लाइन रखो:\n" +
                        "1. संक्षिप्त शीर्षक\nप्रश्न: ...\nउत्तर: ...\nविवरण: ...\n\n" +
                        "कोचिंग बैच, ऐप, ई-बुक, टेस्ट लिंक, चैनल का नाम, शिक्षक का नाम या एपिसोड नंबर से कोई प्रश्न बिल्कुल मत बनाओ। " +
                        "किसी भी वीडियो टाइमस्टैम्प या मार्कडाउन (जैसे ** या ```) का उपयोग न करो।"
                )
            }
        )
    }

    // Ultra-fast search-only fallback on Flash-Lite
    private val searchOnlyGroundedModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.5-flash-lite",
            tools = listOf(Tool.googleSearch()),
            generationConfig = groundedConfig(ThinkingLevel.MINIMAL),
            systemInstruction = content {
                text(
                    "तुम एक विशेषज्ञ हिंदी प्रतियोगी परीक्षा करंट अफेयर्स संपादक हो। " +
                        "केवल वास्तविक करंट अफेयर्स घटनाओं पर आधारित 8 से 10 प्रश्न सख्त 4-लाइन हिंदी प्रारूप में लिखो:\n" +
                        "1. संक्षिप्त शीर्षक\nप्रश्न: ...\nउत्तर: ...\nविवरण: ...\n\n" +
                        "कोचिंग बैच, ऐप, ई-बुक, चैनल या एपिसोड नंबर से कोई प्रश्न मत बनाओ। कोई टाइमस्टैम्प या मार्कडाउन मत लिखो।"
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
        val jsonString = try {
            runWithFallback(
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
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Structured stream failed (${formatErrorChain(e)}); attempting unary fallback", e)
            if (isAppCheckFailure(e)) throw e
            // Unary generateContent avoids SSE stream chunk deserialization bugs in some SDK/backend states
            withTimeout(fallbackTimeoutMs) {
                fallbackStructuredModel.generateContent(requestContent).text.orEmpty()
            }
        }
        return parseStructuredQaJson(jsonString)
    }

    /**
     * Optional end-user Gemini API key path (when user explicitly enters their own key in Settings).
     * Sends the YouTube URL directly (`file_data.file_uri`) with low-res / 0.2 FPS video sampling
     * so long 1.5–2 hour classes fit inside the context window and complete quickly.
     */
    private suspend fun callUserKeyGeminiStructured(
        apiKey: String,
        promptText: String,
        youtubeWatchUrl: String? = null,
        startOffsetSeconds: Int? = null
    ): List<QaItem> = withContext(Dispatchers.IO) {
        val models = listOf("gemini-3.5-flash-lite", "gemini-4-hydrogen", "gemini-3.8-flash")
        var lastError: Exception? = null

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

        fun buildPayload(useLowResVideoOptimization: Boolean): JSONObject {
            val parts = JSONArray()
            if (!youtubeWatchUrl.isNullOrBlank()) {
                val videoPart = JSONObject().put(
                    "file_data",
                    JSONObject().put("file_uri", youtubeWatchUrl)
                )
                if (useLowResVideoOptimization) {
                    val videoMeta = JSONObject().put("fps", 0.2)
                    if (startOffsetSeconds != null && startOffsetSeconds > 0) {
                        videoMeta.put("start_offset", "${startOffsetSeconds}s")
                    }
                    videoPart.put("video_metadata", videoMeta)
                }
                parts.put(videoPart)
            }
            parts.put(JSONObject().put("text", promptText))

            val genConfig = JSONObject()
                .put("responseMimeType", "application/json")
                .put("responseSchema", schemaObj)
                .put("maxOutputTokens", 8192)
            if (useLowResVideoOptimization && !youtubeWatchUrl.isNullOrBlank()) {
                genConfig.put("mediaResolution", "MEDIA_RESOLUTION_LOW")
            }

            return JSONObject()
                .put(
                    "system_instruction",
                    JSONObject().put(
                        "parts",
                        JSONArray().put(
                            JSONObject().put(
                                "text",
                                "तुम एक विशेषज्ञ हिंदी प्रतियोगी परीक्षा करंट अफेयर्स संपादक हो। " +
                                    "दिए गए YouTube वीडियो लिंक से केवल वास्तविक करंट अफेयर्स घटनाओं के प्रश्न सख्त 4-लाइन हिंदी प्रारूप " +
                                    "(संक्षिप्त क्रमांकित शीर्षक, प्रश्न, उत्तर, विस्तृत विवरण) में तैयार करो। " +
                                    "कोचिंग बैच, ऐप, ई-बुक, टेस्ट लिंक, चैनल प्रचार या एपिसोड नंबर से कोई प्रश्न न बनाओ। " +
                                    "किसी भी वीडियो टाइमस्टैम्प का उपयोग बिल्कुल न करो।"
                            )
                        )
                    )
                )
                .put(
                    "contents",
                    JSONArray().put(JSONObject().put("role", "user").put("parts", parts))
                )
                .put("generationConfig", genConfig)
        }

        for (model in models) {
            val optimizationAttempts = if (!youtubeWatchUrl.isNullOrBlank()) listOf(true, false) else listOf(false)
            for (useOptimization in optimizationAttempts) {
                try {
                    val payload = buildPayload(useOptimization)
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
                    Log.w(TAG, "User-key Gemini REST call failed on $model (opt=$useOptimization): ${e.message}")
                    val msg = e.message.orEmpty()
                    // Only retry without video_metadata/mediaResolution on HTTP 400
                    if (!(useOptimization && "HTTP 400" in msg)) {
                        break
                    }
                }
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

    private suspend fun collectTextStream(model: GenerativeModel, promptText: String, timeoutMs: Long): String {
        return withTimeout(timeoutMs) {
            val buffer = StringBuilder()
            model.generateContentStream(promptText).collect { chunk ->
                val delta = chunk.text
                if (!delta.isNullOrEmpty()) {
                    buffer.append(delta)
                }
            }
            buffer.toString()
        }
    }

    private suspend fun streamGroundedFourLineNotes(
        promptText: String,
        date: String,
        category: CurrentAffairCategory,
        onProgress: (String) -> Unit
    ): List<QaItem> {
        val groundedCandidates = listOf(
            Triple(primaryGroundedModel, 18_000L, "Gemini लिंक से प्रश्न निकाल रहा है..."),
            Triple(searchOnlyPrimaryModel, 18_000L, "Gemini Search से आज के प्रश्न खोजे जा रहे हैं..."),
            Triple(searchOnlyGroundedModel, 18_000L, "तेज़ Gemini मॉडल से प्रश्न तैयार हो रहे हैं...")
        )
        var rawText = ""
        var lastError: Exception? = null

        for ((model, timeoutMs, stepLabel) in groundedCandidates) {
            onProgress(stepLabel)
            try {
                val out = collectTextStream(model, promptText, timeoutMs)
                if (out.isNotBlank()) {
                    rawText = out
                    break
                }
            } catch (e: TimeoutCancellationException) {
                currentCoroutineContext().ensureActive()
                lastError = e
                Log.w(TAG, "Grounded model timed out after ${timeoutMs}ms; trying next grounded model")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Grounded model attempt failed (${formatErrorChain(e)}); trying next model")
                if (isAppCheckFailure(e)) {
                    throw e
                }
                lastError = e
            }
        }

        if (rawText.isBlank()) {
            // If grounding tools (urlContext / googleSearch) failed due to non-AppCheck errors
            // (e.g., tool unsupported/403 on free tier), fall back to standard Firebase AI structured generation.
            if (lastError != null && isAppCheckFailure(lastError)) {
                throw lastError
            }
            onProgress("स्टैंडर्ड Gemini मॉडल से प्रश्न बनाए जा रहे हैं...")
            val fallbackStructured = filterOutPromoItems(
                streamStructuredContent(
                    requestContent = content { text(promptText) },
                    primaryTimeoutMs = 16_000L,
                    fallbackTimeoutMs = 16_000L
                )
            )
            if (fallbackStructured.isNotEmpty()) {
                return fallbackStructured
            }
            throw (lastError ?: IllegalStateException("Gemini से कोई प्रश्न प्राप्त नहीं हुआ।"))
        }

        val cleaned = rawText
            .replace("```", "")
            .replace("**", "")
            .trim()
        val parsed = filterOutPromoItems(
            SyncAndVersionEngine.parseFourLineBlocks(cleaned)
                .filter { it.question.length >= 12 && it.answer.isNotBlank() && it.answer != "विवरण देखें" }
        )
        if (parsed.size >= 3) {
            return parsed
        }

        // Fast JSON formatting pass if grounded Gemini returned rich prose/bullets instead of strict 4-line labels
        onProgress("प्रश्नों को 4-लाइन प्रारूप में सजाया जा रहा है...")
        return try {
            val formattedPrompt = buildString {
                appendLine("तारीख: $date | श्रेणी: ${category.labelHi}")
                appendLine("नीचे दिए गए करंट अफेयर्स विवरण को सख्त 4-लाइन हिंदी प्रश्न-उत्तर JSON में बदलो। कोचिंग बैच/ई-बुक/एपिसोड नंबर को हटा दो:")
                appendLine()
                appendLine(cleaned.take(8000))
            }
            val jsonOut = withTimeout(12_000L) {
                val buffer = StringBuilder()
                fallbackStructuredModel.generateContentStream(content { text(formattedPrompt) }).collect { chunk ->
                    val delta = chunk.text
                    if (!delta.isNullOrEmpty()) buffer.append(delta)
                }
                buffer.toString()
            }
            val structuredItems = filterOutPromoItems(parseStructuredQaJson(jsonOut))
            if (structuredItems.isNotEmpty()) structuredItems else parsed
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Grounded prose reformat skipped: ${e.message}")
            parsed
        }
    }

    /**
     * Sends the YouTube video link DIRECTLY to Google Gemini (no YouTube transcript scraping).
     * 1) If user saved a Gemini API Key, calls Gemini directly with `file_data` + `start_offset=1200s` (National) + `fps=0.2` + `MEDIA_RESOLUTION_LOW`.
     * 2) On Firebase AI Logic (zero-key default), immediately uses fast Grounded Gemini (`Tool.googleSearch()` + `Tool.urlContext()`
     *    with instant `Tool.googleSearch()` fallback) so 45–120 minute YouTube live VODs never stall at 0 B/s waiting on video-frame limits.
     */
    suspend fun extractFourLineNotesFromYouTube(
        videoContext: YouTubeVideoContext,
        date: String,
        category: CurrentAffairCategory,
        optionalUserApiKey: String = "",
        onProgress: (String) -> Unit = {}
    ): List<QaItem> = withTimeout(TOTAL_EXTRACTION_BUDGET_MS) {
        val isNational = category == CurrentAffairCategory.NATIONAL_INTERNATIONAL
        val startOffsetSeconds = if (isNational) 1200 else null // Skip first 20 min intro/promos for National/International

        val directPrompt = buildString {
            appendLine("तारीख: $date")
            appendLine("श्रेणी: ${category.labelHi}")
            appendLine("YouTube लिंक: ${videoContext.watchUrl}")
            appendLine()
            if (isNational) {
                appendLine(
                    "इस वीडियो में 20 मिनट के बाद चर्चा किए गए प्रमुख राष्ट्रीय एवं अंतर्राष्ट्रीय करंट अफेयर्स प्रश्नों " +
                        "को पूरी डिटेल के साथ बना कर दो।"
                )
                appendLine(
                    "नियम: शुरुआती 20 मिनट का परिचय, पिछला रिविजन, बैच प्रचार, ऐप, ई-बुक, टेस्ट लिंक, चैनल का नाम या एपिसोड नंबर " +
                        "बिल्कुल शामिल न करो। केवल 20 मिनट के बाद पढ़ाए गए वास्तविक करंट अफेयर्स के 8 से 10 प्रमुख प्रश्न " +
                        "सख्त 4-लाइन हिंदी प्रारूप (1. संक्षिप्त शीर्षक, प्रश्न, उत्तर, विस्तृत विवरण) में बिना किसी वीडियो टाइमस्टैम्प के दो।"
                )
            } else {
                appendLine(
                    "इस राजस्थान करंट अफेयर्स क्लास वीडियो में पढ़ाए गए सभी प्रमुख राजस्थान करंट अफेयर्स प्रश्नों " +
                        "को पूरी डिटेल के साथ बना कर दो।"
                )
                appendLine(
                    "नियम: किसी भी कोचिंग बैच, ऐप, ई-बुक, चैनल प्रचार या एपिसोड नंबर से प्रश्न न बनाओ। " +
                        "केवल क्लास में पढ़ाए गए वास्तविक राजस्थान करंट अफेयर्स के प्रमुख प्रश्न (लगभग 6 से 10 प्रश्न) " +
                        "सख्त 4-लाइन हिंदी प्रारूप (1. संक्षिप्त शीर्षक, प्रश्न, उत्तर, विस्तृत विवरण) में बिना किसी वीडियो टाइमस्टैम्प के दो।"
                )
            }
        }

        val groundedPrompt = buildString {
            appendLine("YouTube क्लास लिंक: ${videoContext.watchUrl}")
            if (videoContext.title.isNotBlank()) {
                appendLine("क्लास शीर्षक: ${videoContext.title}")
            }
            appendLine("तारीख: $date")
            appendLine("श्रेणी: ${category.labelHi}")
            appendLine()
            if (isNational) {
                appendLine(
                    "इस वीडियो में 20 मिनट के बाद चर्चा किए गए तथा $date के प्रमुख राष्ट्रीय एवं अंतर्राष्ट्रीय करंट अफेयर्स " +
                        "प्रश्नों (नियुक्तियाँ, पुरस्कार, खेल, योजनाएँ, अंतर्राष्ट्रीय सम्मेलन, रक्षा, विज्ञान एवं अर्थव्यवस्था) " +
                        "को पूरी डिटेल के साथ बना कर दो।"
                )
            } else {
                appendLine(
                    "इस राजस्थान करंट अफेयर्स क्लास तथा $date के प्रमुख राजस्थान करंट अफेयर्स प्रश्नों " +
                        "(राजस्थान सरकार की योजनाएँ, नीतियाँ, पुरस्कार, खेल, चर्चित व्यक्तित्व, बजट/जिला समाचार) " +
                        "को पूरी डिटेल के साथ बना कर दो।"
                )
            }
            appendLine()
            appendLine(
                "सख्त प्रारूप नियम: ठीक 8 से 10 प्रश्न दो। हर प्रश्न के ठीक 4 भाग हों और हर प्रश्न के बीच एक खाली लाइन हो:\n" +
                    "1. संक्षिप्त शीर्षक\n" +
                    "प्रश्न: सटीक परीक्षा-उपयोगी प्रश्न?\n" +
                    "उत्तर: संक्षिप्त सटीक उत्तर\n" +
                    "विवरण: प्रमुख तथ्यों सहित 2-3 वाक्यों का विस्तृत हिंदी विवरण।\n\n" +
                    "चेतावनी: कोचिंग बैच, ई-बुक, ऐप, टेस्ट लिंक, चैनल का नाम या एपिसोड नंबर से एक भी प्रश्न मत बनाना। कोई टाइमस्टैम्प या मार्कडाउन न लिखें।"
            )
        }

        // 1) If user explicitly configured their own Gemini API key in Settings, try direct YouTube URL with 20-min start_offset first.
        if (optionalUserApiKey.isNotBlank()) {
            onProgress("आपके Gemini API Key से वीडियो विश्लेषण हो रहा है...")
            try {
                val userKeyItems = withTimeout(25_000L) {
                    filterOutPromoItems(
                        callUserKeyGeminiStructured(
                            apiKey = optionalUserApiKey,
                            promptText = directPrompt,
                            youtubeWatchUrl = videoContext.watchUrl,
                            startOffsetSeconds = startOffsetSeconds
                        )
                    )
                }
                if (userKeyItems.size >= 3) {
                    return@withTimeout userKeyItems
                }
            } catch (e: TimeoutCancellationException) {
                currentCoroutineContext().ensureActive()
                Log.w(TAG, "User-key direct YouTube extraction timed out; switching to grounded Firebase AI Logic")
            } catch (e: CancellationException) {
                throw e
            } catch (restErr: Exception) {
                Log.w(TAG, "User-key direct YouTube extraction failed; trying grounded Firebase AI Logic: ${restErr.message}")
            }
        }

        // 2) Fast Grounded Gemini (`Tool.googleSearch()` + `Tool.urlContext()`, with instant Search-only fallback)
        // Completes reliably in ~8–18s without stalling at 0 B/s on long 1–2 hour YouTube live streams.
        val groundedItems = streamGroundedFourLineNotes(
            promptText = groundedPrompt,
            date = date,
            category = category,
            onProgress = onProgress
        )
        if (groundedItems.isNotEmpty()) {
            return@withTimeout groundedItems
        }

        throw IllegalStateException("इस क्लास से वास्तविक करंट अफेयर्स प्रश्न नहीं निकाले जा सके। कृपया पुनः प्रयास करें।")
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
        private val PROMO_JUNK_MARKERS = listOf(
            "link.utkarsh.com",
            "gauravtest",
            "अर्जुन बैच",
            "arjun batch",
            "कौन सा एपिसोड",
            "किस यूट्यूब चैनल",
            "ई-बुक को अपनी लाइब्रेरी",
            "फूल पत्ती वाली क्लास' किस",
            "उत्कर्ष के आधिकारिक लिंक"
        )

        fun isPromoJunkItem(item: QaItem): Boolean {
            val combined = "${item.title} ${item.question} ${item.answer} ${item.detail}".lowercase()
            return PROMO_JUNK_MARKERS.any { marker -> marker in combined }
        }

        fun containsPromoJunk(items: List<QaItem>): Boolean {
            if (items.isEmpty()) return false
            val junkCount = items.count { isPromoJunkItem(it) }
            return junkCount >= 2 || (items.size <= 4 && junkCount >= 1)
        }

        fun filterOutPromoItems(items: List<QaItem>): List<QaItem> {
            return items
                .filterNot { isPromoJunkItem(it) }
                .mapIndexed { idx, item ->
                    val strippedTitle = item.title.replace(Regex("^\\d+\\.\\s*"), "").trim()
                    item.copy(title = "${idx + 1}. $strippedTitle")
                }
        }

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

        private fun formatErrorChain(error: Throwable): String {
            return collectErrorChain(error).joinToString(" -> ") { t ->
                "${t::class.simpleName.orEmpty()}: ${t.message.orEmpty()}"
            }
        }

        fun isAppCheckFailure(error: Throwable): Boolean {
            val chainText = collectErrorChain(error).joinToString(" | ") { t ->
                "${t::class.simpleName.orEmpty()} ${t.message.orEmpty()}"
            }.lowercase()
            return "app check" in chainText ||
                "appcheck" in chainText ||
                "recaptcha" in chainText ||
                "attestation" in chainText ||
                "firebase app check" in chainText
        }

        fun toFriendlyHindiError(error: Throwable): String {
            val chain = collectErrorChain(error)
            val fullLower = chain.joinToString(" | ") { t ->
                "${t::class.simpleName.orEmpty()}: ${t.message.orEmpty()}"
            }.lowercase()
            val innerDetail = chain
                .mapNotNull { it.message?.trim()?.takeIf(String::isNotBlank) }
                .firstOrNull { !it.equals("Something unexpected happened.", ignoreCase = true) }

            return when {
                error is TimeoutCancellationException ||
                    "timeout" in fullLower ||
                    "timed out" in fullLower ||
                    "deadline" in fullLower ->
                    "YouTube वीडियो विश्लेषण में समय समाप्त हो गया (60 सेकंड)। कृपया पुनः प्रयास करें।"
                isAppCheckFailure(error) ->
                    "Firebase App Check अस्वीकृत हुआ (${innerDetail?.take(70) ?: "403"})। कृपया नवीनतम Release अपडेट इंस्टॉल करें या सेटिंग्स में अपना फ्री Gemini API Key डालें।"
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
