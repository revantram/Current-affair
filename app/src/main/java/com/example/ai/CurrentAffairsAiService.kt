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
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeout
import org.json.JSONObject

private const val TAG = "CurrentAffairsAI"
private const val PRIMARY_TIMEOUT_MS = 25_000L
private const val FALLBACK_TIMEOUT_MS = 35_000L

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
        block: suspend (GenerativeModel) -> T
    ): T {
        try {
            return withTimeout(PRIMARY_TIMEOUT_MS) { block(primary) }
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "Primary model timed out after ${PRIMARY_TIMEOUT_MS}ms; falling back", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isTransientAiFailure(e)) {
                throw e
            }
            Log.w(TAG, "Primary model hit transient error; falling back", e)
        }
        return withTimeout(FALLBACK_TIMEOUT_MS) { block(fallback) }
    }

    private fun parseStructuredQaJson(jsonString: String): List<QaItem> {
        if (jsonString.isBlank()) {
            throw IllegalStateException("Gemini से खाली उत्तर प्राप्त हुआ। कृपया पुनः प्रयास करें।")
        }
        val root = JSONObject(jsonString)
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

    private suspend fun streamStructuredContent(requestContent: Content): List<QaItem> {
        val jsonString = runWithFallback(
            primary = primaryStructuredModel,
            fallback = fallbackStructuredModel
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

    suspend fun formatNotesToFourLinePattern(
        rawInput: String,
        date: String,
        category: CurrentAffairCategory
    ): List<QaItem> {
        val promptText = buildString {
            appendLine("तारीख: $date")
            appendLine("श्रेणी: ${category.labelHi}")
            appendLine("नीचे दिए गए कच्चे नोट्स या समाचार को सख्त 4-लाइन हिंदी करंट अफेयर प्रश्नों (बिना किसी टाइमस्टैम्प के) में व्यवस्थित करो:")
            appendLine()
            appendLine(rawInput.trim())
        }
        return streamStructuredContent(content { text(promptText) })
    }

    suspend fun extractFourLineNotesFromYouTube(
        videoContext: YouTubeVideoContext,
        date: String,
        category: CurrentAffairCategory
    ): List<QaItem> {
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
                appendLine(videoContext.description.take(2500))
            }
            if (videoContext.transcriptText.isNotBlank()) {
                appendLine("कैप्शन/ट्रांसक्रिप्ट:")
                appendLine(videoContext.transcriptText.take(10000))
            }
            appendLine()
            appendLine(
                "इस दैनिक करंट अफेयर्स क्लास वीडियो से मुख्य परीक्षा-उपयोगी प्रश्नों (लगभग 6 से 10 प्रश्न) को " +
                    "सख्त 4-लाइन हिंदी प्रारूप (1. संक्षिप्त शीर्षक, प्रश्न, उत्तर, विस्तृत विवरण) में निकालो। " +
                    "वीडियो के किसी भी टाइमस्टैम्प (जैसे 12:30) का उपयोग बिल्कुल न करो।"
            )
        }

        // Prefer direct YouTube video analysis via fileData + metadata context
        val videoRequest = content {
            fileData(uri = videoContext.watchUrl, mimeType = "video/mp4")
            text(contextMetaBlock)
        }

        return try {
            streamStructuredContent(videoRequest)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // If direct video URI ingestion fails (e.g., live stream still processing or restricted),
            // fall back to transcript/description extraction ONLY when real text context was fetched.
            val hasTextContext = videoContext.transcriptText.isNotBlank() ||
                videoContext.description.length > 60
            if (hasTextContext) {
                Log.w(TAG, "Direct YouTube video analysis failed; falling back to fetched transcript/description", e)
                streamStructuredContent(content { text(contextMetaBlock) })
            } else {
                throw e
            }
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
}
