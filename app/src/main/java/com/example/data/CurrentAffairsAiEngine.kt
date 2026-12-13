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
            नियम:
            1. दिए गए YouTube क्लास के टाइटल, विवरण और हिंदी ट्रांसक्रिप्ट से ही प्रमुख करंट अफेयर प्रश्न-उत्तर तैयार करें।
            2. प्रत्येक प्रश्न के लिए संक्षिप्त शीर्षक, स्पष्ट प्रश्न, सटीक उत्तर, और 2 से 4 छोटे-स्पष्ट बुलेट मुख्य बिंदु (keyPoints) लिखें।
            3. मुख्य बिंदुओं में सबसे महत्वपूर्ण नाम, स्थान, तारीख, योजना या पुरस्कार को **डबल स्टार बोल्ड** (जैसे **जयपुर**, **10 दिसंबर 2026**) में उभारें ताकि नोट्स पढ़ने में आकर्षक लगें।
            4. कोई भी YouTube लिंक, चैनल प्रमोशन, बैच विज्ञापन या अनावश्यक बातचीत शामिल न करें।
            5. केवल शुद्ध और सटीक हिंदी (आवश्यक अंग्रेजी संक्षिप्ताक्षर कोष्ठक में) का उपयोग करें।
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
                "राष्ट्रीय एवं अंतर्राष्ट्रीय करंट अफेयर (भारत व विश्व के प्रमुख समाचार, सम्मेलन, सूचकांक, पुरस्कार, खेल, विज्ञान और नियुक्तियां)"
        }

        val transcriptBlock = videoContext.transcriptText
            .trim()
            .take(14_000)
        val descriptionBlock = videoContext.description
            .trim()
            .take(2_500)

        val userPrompt = buildString {
            appendLine("तारीख: $date")
            appendLine("श्रेणी: $categoryScope")
            appendLine("क्लास शीर्षक: ${videoContext.title}")
            if (videoContext.authorName.isNotBlank()) {
                appendLine("चैनल: ${videoContext.authorName}")
            }
            if (descriptionBlock.isNotBlank()) {
                appendLine()
                appendLine("--- वीडियो विवरण ---")
                appendLine(descriptionBlock)
            }
            if (transcriptBlock.isNotBlank()) {
                appendLine()
                appendLine("--- क्लास हिंदी ट्रांसक्रिप्ट ---")
                appendLine(transcriptBlock)
            }
            appendLine()
            appendLine("निर्देश: ऊपर दी गई क्लास से 6 से 10 सबसे महत्वपूर्ण परीक्षा-उपयोगी हिंदी करंट अफेयर प्रश्न-उत्तर और बोल्ड मुख्य बिंदु तैयार करें।")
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
    }

    /**
     * End-to-end 100% automatic discovery + transcript extraction + Firebase AI Q&A generation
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

            val videoContext = SyncAndVersionEngine.fetchYouTubeVideoContext(
                videoUrl = candidate.videoUrl,
                includeTranscript = true
            )
            val effectiveContext = videoContext.copy(
                title = videoContext.title.ifBlank { candidate.title }
            )
            if (effectiveContext.transcriptText.length < 60 && effectiveContext.description.length < 40 && effectiveContext.title.isBlank()) {
                return AutoSyncCategoryResult.Failure(
                    date = targetDate,
                    category = category,
                    errorMessageHi = "${category.labelHi}: आज की क्लास का हिंदी ट्रांसक्रिप्ट अभी उपलब्ध नहीं है, थोड़ी देर में पुनः प्रयास करें।"
                )
            }

            val items = generateStructuredNotesFromVideo(
                videoContext = effectiveContext,
                date = targetDate,
                category = category
            )
            if (items.isEmpty()) {
                AutoSyncCategoryResult.Failure(
                    date = targetDate,
                    category = category,
                    errorMessageHi = "${category.labelHi}: Gemini AI से प्रश्न-उत्तर खाली प्राप्त हुए, कृपया पुनः प्रयास करें।"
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
