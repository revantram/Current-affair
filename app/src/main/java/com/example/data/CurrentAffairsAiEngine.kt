package com.example.data

import android.util.Log
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import com.squareup.moshi.JsonClass
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeout

private const val AI_TAG = "CurrentAffairsAI"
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
    "deadline exceeded"
)

sealed interface AutoSyncCategoryResult {
    data class Synced(
        val date: String,
        val category: CurrentAffairCategory,
        val videoUrl: String,
        val videoTitle: String,
        val items: List<QaItem>
    ) : AutoSyncCategoryResult

    data class NoClassFound(
        val date: String,
        val category: CurrentAffairCategory,
        val messageHi: String
    ) : AutoSyncCategoryResult

    data class Failure(
        val date: String,
        val category: CurrentAffairCategory,
        val errorMessageHi: String
    ) : AutoSyncCategoryResult
}

@JsonClass(generateAdapter = true)
internal data class AiQaItemPayload(
    val title: String = "",
    val question: String = "",
    val answer: String = "",
    val keyPoints: List<String> = emptyList()
)

@JsonClass(generateAdapter = true)
internal data class AiQaBatchPayload(
    val items: List<AiQaItemPayload> = emptyList()
)

/**
 * Fully automatic daily Current Affairs Q&A engine powered by Firebase AI Logic (`Firebase.ai`).
 * Discovers today's completed Utkarsh Classes / Utkarsh Rajasthan Exams video, extracts its Hindi
 * transcript & metadata, and generates structured bold Hindi study notes using Gemini 4 Hydrogen
 * (`ThinkingLevel.LOW`) with automatic failover to Gemini 3.5 Flash-Lite (`ThinkingLevel.MINIMAL`).
 */
object CurrentAffairsAiEngine {

    private val qaItemSchema: Schema = Schema.obj(
        properties = mapOf(
            "title" to Schema.string(description = "संक्षिप्त और स्पष्ट हिंदी शीर्षक (बिना क्रमांक के)"),
            "question" to Schema.string(description = "प्रतियोगी परीक्षा के स्तर का स्पष्ट हिंदी प्रश्न"),
            "answer" to Schema.string(description = "सटीक और संक्षिप्त हिंदी उत्तर"),
            "keyPoints" to Schema.array(
                items = Schema.string(
                    description = "एक संक्षिप्त मुख्य बिंदु; महत्वपूर्ण नाम, स्थान, तारीख या पुरस्कार को **bold** में लिखें"
                ),
                description = "2 से 4 परीक्षा-उपयोगी मुख्य बिंदु"
            )
        )
    )

    private val qaBatchSchema: Schema = Schema.obj(
        properties = mapOf(
            "items" to Schema.array(
                items = qaItemSchema,
                description = "क्लास में पढ़ाए गए 5 से 10 प्रमुख करंट अफेयर प्रश्न-उत्तर"
            )
        )
    )

    private val systemPrompt = content {
        text(
            """
            आप राजस्थान (RPSC/RAS/REET/Patwar) और राष्ट्रीय-अंतर्राष्ट्रीय (SSC/UPSC/Railway) प्रतियोगी परीक्षाओं के विशेषज्ञ हिंदी करंट अफेयर शिक्षक हैं।
            कठोर नियम (तथ्य-आधारित):
            1. केवल नीचे दिए गए क्लास ट्रांसक्रिप्ट में वास्तव में पढ़ाए गए करंट अफेयर प्रश्नों और तथ्यों से ही प्रश्न-उत्तर तैयार करें।
            2. अपनी कल्पना या अनुमान से कोई भी तारीख, नाम, पुरस्कार, योजना या आंकड़ा बिल्कुल न बनाएं। यदि ट्रांसक्रिप्ट में कोई तथ्य स्पष्ट न हो तो उसे छोड़ दें।
            3. प्रत्येक प्रश्न के लिए संक्षिप्त हिंदी शीर्षक, स्पष्ट परीक्षा-स्तरीय प्रश्न, सटीक उत्तर, और 2 से 4 परीक्षा-उपयोगी बुलेट मुख्य बिंदु (keyPoints) लिखें।
            4. मुख्य बिंदुओं में प्रमुख नाम, स्थान, तारीख, योजना या पुरस्कार को **डबल स्टार बोल्ड** (जैसे **जयपुर**, **13 दिसंबर 2026**) में उभारें।
            5. कोई भी YouTube लिंक, चैनल प्रमोशन, कोर्स/बैच विज्ञापन, या तकनीकी/कोडिंग शब्द शामिल न करें। केवल शुद्ध देवनागरी हिंदी का प्रयोग करें।
            """.trimIndent()
        )
    }

    private fun buildConfig(level: ThinkingLevel) = generationConfig {
        responseMimeType = "application/json"
        responseSchema = qaBatchSchema
        maxOutputTokens = 8192
        temperature = 0.25f
        thinkingConfig = thinkingConfig {
            thinkingLevel = level
        }
    }

    // Lazily initialized so FirebaseApp and App Check finish setup before first AI call.
    private val primaryModel: GenerativeModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-4-hydrogen",
            generationConfig = buildConfig(ThinkingLevel.LOW),
            systemInstruction = systemPrompt
        )
    }

    private val fallbackModel: GenerativeModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.5-flash-lite",
            generationConfig = buildConfig(ThinkingLevel.MINIMAL),
            systemInstruction = systemPrompt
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
        block: suspend (GenerativeModel) -> T
    ): T {
        try {
            return withTimeout(PRIMARY_TIMEOUT_MS) { block(primaryModel) }
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(AI_TAG, "Primary model timed out after ${PRIMARY_TIMEOUT_MS}ms; falling back", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isTransientAiFailure(e)) {
                throw e
            }
            Log.w(AI_TAG, "Primary model hit transient error; falling back", e)
        }
        return withTimeout(FALLBACK_TIMEOUT_MS) { block(fallbackModel) }
    }

    private val moshi: Moshi by lazy {
        Moshi.Builder()
            .addLast(KotlinJsonAdapterFactory())
            .build()
    }

    /**
     * Parses strict JSON returned by `responseSchema` directly via Moshi (no fence stripping).
     */
    internal fun parseStructuredQaJson(
        jsonString: String,
        date: String,
        category: CurrentAffairCategory
    ): List<QaItem> {
        if (jsonString.isBlank()) return emptyList()
        val adapter = moshi.adapter(AiQaBatchPayload::class.java)
        val payload = adapter.fromJson(jsonString) ?: return emptyList()
        val result = mutableListOf<QaItem>()
        for (item in payload.items) {
            val rawTitle = item.title.trim()
                .replace(Regex("^\\d{1,2}[.)]\\s*"), "")
                .replace("**", "")
            val question = item.question.trim()
            val answer = item.answer.trim().replace("**", "")
            if (question.length < 8 || answer.isBlank()) continue

            val detailLines = item.keyPoints.mapNotNull { rawPt ->
                val pt = rawPt.trim().replace(Regex("^[•▪▸\\-*]+\\s*"), "")
                if (pt.isNotBlank()) "• $pt" else null
            }
            val num = result.size + 1
            val finalTitle = "$num. ${rawTitle.ifBlank { question.replace("?", "").take(70) }}"
            val finalDetail = detailLines.joinToString("\n").ifBlank { "• सही उत्तर: **$answer**" }

            result.add(
                QaItem(
                    id = "ai_${date}_${category.wireValue}_$num",
                    title = finalTitle.take(260),
                    question = question.take(1000),
                    answer = answer.take(500),
                    detail = finalDetail.take(3500)
                )
            )
        }
        return result
    }

    private const val NATIONAL_START_OFFSET_MS = 20L * 60L * 1000L

    internal fun promptInstructionForCategory(category: CurrentAffairCategory): String {
        return when (category) {
            CurrentAffairCategory.NATIONAL_INTERNATIONAL ->
                "इस वीडियो में 20 मिनट के बाद चर्चा किए गए प्रमुख करंट अफेयर्स प्रश्नों को पूरी डिटेल के साथ बना कर दो।"
            CurrentAffairCategory.RAJASTHAN ->
                "इस क्लास में दिए गए सभी करंट अफेयर्स प्रश्नों की सूची दो थोड़ी डिटेल में।"
        }
    }

    /**
     * Generates structured Hindi Current Affairs Q&As for a discovered YouTube class using Firebase AI Logic.
     */
    suspend fun generateStructuredNotesFromVideo(
        videoContext: YouTubeVideoContext,
        date: String,
        category: CurrentAffairCategory
    ): List<QaItem> {
        val categoryScope = when (category) {
            CurrentAffairCategory.RAJASTHAN ->
                "राजस्थान करंट अफेयर (केवल राजस्थान राज्य से संबंधित प्रमुख घटनाएं, योजनाएं, नियुक्तियां, पुरस्कार, खेल और समाचार)"
            CurrentAffairCategory.NATIONAL_INTERNATIONAL ->
                "राष्ट्रीय एवं अंतर्राष्ट्रीय करंट अफेयर (20 मिनट के बाद पढ़ाए गए भारत व विश्व के प्रमुख करंट अफेयर प्रश्न)"
        }

        val transcriptBlock = videoContext.transcriptText
            .trim()
            .take(28_000)

        val userPrompt = buildString {
            appendLine("तारीख: $date")
            appendLine("श्रेणी: $categoryScope")
            appendLine("क्लास शीर्षक: ${videoContext.title}")
            if (videoContext.authorName.isNotBlank()) {
                appendLine("चैनल: ${videoContext.authorName}")
            }
            appendLine()
            appendLine("मुख्य कार्य:")
            appendLine(promptInstructionForCategory(category))
            appendLine()
            appendLine("--- क्लास हिंदी ट्रांसक्रिप्ट (केवल इसी से तथ्य लें) ---")
            appendLine(transcriptBlock)
            appendLine()
            appendLine("महत्वपूर्ण: केवल ऊपर दिए गए ट्रांसक्रिप्ट में पढ़ाए गए वास्तविक करंट अफेयर प्रश्न-उत्तर और बोल्ड मुख्य बिंदु ही बनाएं। कोई अनुमानित या काल्पनिक तथ्य न जोड़ें।")
        }

        val jsonString = runWithFallback { model ->
            val buffer = StringBuilder()
            model.generateContentStream(userPrompt).collect { chunk ->
                val delta = chunk.text
                if (!delta.isNullOrEmpty()) {
                    buffer.append(delta)
                }
            }
            buffer.toString()
        }

        return parseStructuredQaJson(jsonString, date, category)
            .filterNot { SyncAndVersionEngine.isCorruptedNonCurrentAffairsItem(it) }
    }

    /**
     * End-to-end 100% automatic discovery + timestamped transcript extraction + Firebase AI Q&A generation
     * for a single category and target date (defaults to today IST).
     */
    suspend fun syncDailyClassAutomatically(
        targetDate: String,
        category: CurrentAffairCategory
    ): AutoSyncCategoryResult {
        return try {
            val (matched, _) = SyncAndVersionEngine.discoverCompletedDailyClasses(
                category = category,
                allowedDates = setOf(targetDate),
                maxWatchChecks = 10
            )
            val candidate = matched.firstOrNull { it.publishedDateIst == targetDate }
                ?: matched.firstOrNull()
                ?: return AutoSyncCategoryResult.NoClassFound(
                    date = targetDate,
                    category = category,
                    messageHi = "$targetDate को ${category.labelHi} की कोई पूर्ण दैनिक क्लास अभी YouTube पर उपलब्ध नहीं मिली।"
                )

            // National & International daily Phool Patti class starts today's new Q&As after 20 minutes
            val minStartMs = if (category == CurrentAffairCategory.NATIONAL_INTERNATIONAL) {
                NATIONAL_START_OFFSET_MS
            } else {
                0L
            }

            val videoContext = SyncAndVersionEngine.fetchYouTubeVideoContext(
                videoUrl = candidate.videoUrl,
                includeTranscript = true,
                minStartMs = minStartMs
            )
            val effectiveContext = videoContext.copy(
                title = videoContext.title.ifBlank { candidate.title }
            )

            // Strict zero-hallucination gate: NEVER generate Q&As from only a video title without real class transcript!
            if (effectiveContext.transcriptText.length < 250) {
                return AutoSyncCategoryResult.Failure(
                    date = targetDate,
                    category = category,
                    errorMessageHi = "${category.labelHi}: आज की क्लास (${effectiveContext.title.take(60)}) का हिंदी ट्रांसक्रिप्ट अभी YouTube पर उपलब्ध नहीं हुआ है। बिना सटीक तथ्य के प्रश्न नहीं बनाए गए — थोड़ी देर बाद पुनः प्रयास करें।"
                )
            }

            val items = generateStructuredNotesFromVideo(
                videoContext = effectiveContext,
                date = targetDate,
                category = category
            )
            if (!SyncAndVersionEngine.isValidCurrentAffairsItems(items)) {
                AutoSyncCategoryResult.Failure(
                    date = targetDate,
                    category = category,
                    errorMessageHi = "${category.labelHi}: आज की क्लास के ट्रांसक्रिप्ट से सत्यापित हिंदी प्रश्न-उत्तर नहीं बन सके, कृपया थोड़ी देर में पुनः प्रयास करें।"
                )
            } else {
                AutoSyncCategoryResult.Synced(
                    date = targetDate,
                    category = category,
                    videoUrl = effectiveContext.watchUrl.ifBlank { candidate.videoUrl },
                    videoTitle = effectiveContext.title,
                    items = items
                )
            }
        } catch (e: TimeoutCancellationException) {
            Log.e(AI_TAG, "Gemini AI sync timed out for $category ($targetDate)", e)
            AutoSyncCategoryResult.Failure(
                date = targetDate,
                category = category,
                errorMessageHi = "${category.labelHi}: Gemini AI का समय समाप्त हो गया (Timeout)। इंटरनेट जांचकर पुनः प्रयास करें।"
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(AI_TAG, "Automatic Firebase AI sync failed for $category ($targetDate)", e)
            AutoSyncCategoryResult.Failure(
                date = targetDate,
                category = category,
                errorMessageHi = "${category.labelHi}: ${e.localizedMessage ?: "Gemini AI सिंक में त्रुटि आई"}"
            )
        }
    }
}
