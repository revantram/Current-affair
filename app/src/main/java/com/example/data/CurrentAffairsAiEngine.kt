package com.example.data

import android.util.Log
import com.example.BuildConfig
import com.example.EXPECTED_PROVISIONED_SHA1
import com.example.activeAppCheckMode
import com.example.firstRealAppCheckCause
import com.example.installedApkSha1
import com.example.installedApkSha256
import com.example.lastAppCheckFailureCause
import com.example.warmUpAppCheckToken
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.Tool
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import com.squareup.moshi.JsonClass
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

private const val AI_TAG = "CurrentAffairsAI"
private const val PRIMARY_TIMEOUT_MS = 60_000L
private const val FALLBACK_TIMEOUT_MS = 75_000L
private const val VIDEO_PRIMARY_TIMEOUT_MS = 70_000L
private const val VIDEO_FALLBACK_TIMEOUT_MS = 75_000L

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
        val errorMessageHi: String,
        val discoveredVideoUrl: String = "",
        val discoveredVideoTitle: String = "",
        val isRevisionClass: Boolean = false,
        val isAppCheckError: Boolean = false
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
                description = "क्लास में पढ़ाए गए सभी प्रमुख करंट अफेयर प्रश्न-उत्तर (रिवीजन/महारिवीजन क्लास में एक भी प्रश्न न छोड़ें)"
            )
        )
    )

    private val systemPrompt = content {
        text(
            """
            आप राजस्थान (RPSC/RAS/REET/Patwar) और राष्ट्रीय-अंतर्राष्ट्रीय (SSC/UPSC/Railway) प्रतियोगी परीक्षाओं के विशेषज्ञ हिंदी करंट अफेयर शिक्षक हैं।
            कठोर नियम (तथ्य-आधारित एवं परीक्षा-उपयोगी पैटर्न):
            1. केवल दिए गए क्लास ट्रांसक्रिप्ट या यूट्यूब क्लास वीडियो में वास्तव में पढ़ाए गए करंट अफेयर प्रश्नों और तथ्यों से ही प्रश्न-उत्तर तैयार करें।
            2. अपनी कल्पना या अनुमान से कोई भी तारीख, नाम, गाँव, जिला, पुरस्कार, योजना या आंकड़ा बिल्कुल न बनाएं। यदि वीडियो/ट्रांसक्रिप्ट में कोई तथ्य या स्थानीय नाम अस्पष्ट हो तो उसे छोड़ दें या अपनी तरफ से न जोड़ें।
            3. प्रत्येक प्रश्न का आउटपुट सटीक पैटर्न में रखें: संक्षिप्त शीर्षक, स्पष्ट प्रश्न, अति-संक्षिप्त उत्तर (केवल 1 से 5 शब्द — जैसे केवल नाम, स्थान, तिथि या संख्या, ताकि उससे आसानी से MCQ बन सके; अतिरिक्त जानकारी उत्तर में न लिखें बल्कि प्रश्न या मुख्य बिंदुओं/विवरण में डालें), और 2 से 3 संक्षिप्त मुख्य बिंदु (keyPoints — जैसे **थीम 2026**, **मुख्य तथ्य**, **अतिरिक्त परीक्षा तथ्य**)।
            4. मुख्य बिंदुओं में प्रमुख नाम, स्थान, तारीख, पुरस्कार व आंकड़ों को **डबल स्टार बोल्ड** (जैसे **जयपुर**, **14 दिसंबर 2026**) में उभारें।
            5. कोई भी टाइमस्टैम्प (00:00), YouTube लिंक, चैनल प्रमोशन, कोर्स/बैच विज्ञापन, या तकनीकी शब्द शामिल न करें। केवल शुद्ध देवनागरी हिंदी का प्रयोग करें।
            """.trimIndent()
        )
    }

    private fun buildConfig(level: ThinkingLevel) = generationConfig {
        responseMimeType = "application/json"
        responseSchema = qaBatchSchema
        maxOutputTokens = 12288
        temperature = 0.0f
        thinkingConfig = thinkingConfig {
            thinkingLevel = level
        }
    }

    private fun buildPlainConfig() = generationConfig {
        responseMimeType = "application/json"
        responseSchema = qaBatchSchema
        maxOutputTokens = 12288
        temperature = 0.0f
    }

    private fun buildSearchConfig(level: ThinkingLevel) = generationConfig {
        maxOutputTokens = 12288
        temperature = 0.0f
        thinkingConfig = thinkingConfig {
            thinkingLevel = level
        }
    }

    private fun buildPlainSearchConfig() = generationConfig {
        maxOutputTokens = 12288
        temperature = 0.0f
    }

    // Lazily initialized so FirebaseApp and App Check finish setup before first AI call.
    data class LiveSyncProgress(
        val title: String,
        val message: String,
        val currentStep: Int = 0,
        val totalSteps: Int = 0
    )

    private val _liveProgress = MutableStateFlow<LiveSyncProgress?>(null)
    val liveProgress: StateFlow<LiveSyncProgress?> = _liveProgress.asStateFlow()

    private fun updateLiveProgress(
        title: String = "Gemini AI लाइव प्रोग्रेस",
        message: String,
        currentStep: Int = _liveProgress.value?.currentStep ?: 0,
        totalSteps: Int = _liveProgress.value?.totalSteps ?: 0
    ) {
        _liveProgress.value = LiveSyncProgress(
            title = title,
            message = message,
            currentStep = currentStep,
            totalSteps = totalSteps
        )
    }

    private fun clearLiveProgress() {
        _liveProgress.value = null
    }

    private val primaryModel: GenerativeModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-4-hydrogen",
            generationConfig = buildConfig(ThinkingLevel.LOW),
            systemInstruction = systemPrompt
        )
    }

    private val fallbackModel: GenerativeModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.8-flash",
            generationConfig = buildPlainConfig(),
            systemInstruction = systemPrompt
        )
    }

    private val flash3PreviewModel: GenerativeModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3-flash-preview",
            generationConfig = buildPlainConfig(),
            systemInstruction = systemPrompt
        )
    }

    private val flash31LitePreviewModel: GenerativeModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.1-flash-lite-preview",
            generationConfig = buildPlainConfig(),
            systemInstruction = systemPrompt
        )
    }

    private val flash35LiteModel: GenerativeModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.5-flash-lite",
            generationConfig = buildConfig(ThinkingLevel.MINIMAL),
            systemInstruction = systemPrompt
        )
    }

    private val flash25Model: GenerativeModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-2.5-flash",
            generationConfig = buildPlainConfig(),
            systemInstruction = systemPrompt
        )
    }

    private val flash25LiteModel: GenerativeModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-2.5-flash-lite",
            generationConfig = buildPlainConfig(),
            systemInstruction = systemPrompt
        )
    }

    private val extraStructuredFallbacks: List<GenerativeModel> by lazy {
        listOf(flash25Model, flash3PreviewModel, flash31LitePreviewModel, flash35LiteModel, flash25LiteModel)
    }

    // Google Search grounded models used as Path C if YouTube blocks timedtext captions AND
    // direct YouTube fileData hits a long-video token limit or unsupported-URI error.
    private val primarySearchModel: GenerativeModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-4-hydrogen",
            generationConfig = buildSearchConfig(ThinkingLevel.LOW),
            systemInstruction = systemPrompt,
            tools = listOf(Tool.googleSearch())
        )
    }

    private val fallbackSearchModel: GenerativeModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.8-flash",
            generationConfig = buildPlainSearchConfig(),
            systemInstruction = systemPrompt,
            tools = listOf(Tool.googleSearch())
        )
    }

    private val flash3PreviewSearchModel: GenerativeModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3-flash-preview",
            generationConfig = buildPlainSearchConfig(),
            systemInstruction = systemPrompt,
            tools = listOf(Tool.googleSearch())
        )
    }

    private val flash31LitePreviewSearchModel: GenerativeModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.1-flash-lite-preview",
            generationConfig = buildPlainSearchConfig(),
            systemInstruction = systemPrompt,
            tools = listOf(Tool.googleSearch())
        )
    }

    private val flash35LiteSearchModel: GenerativeModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.5-flash-lite",
            generationConfig = buildSearchConfig(ThinkingLevel.MINIMAL),
            systemInstruction = systemPrompt,
            tools = listOf(Tool.googleSearch())
        )
    }

    private val flash25SearchModel: GenerativeModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-2.5-flash",
            generationConfig = buildPlainSearchConfig(),
            systemInstruction = systemPrompt,
            tools = listOf(Tool.googleSearch())
        )
    }

    private val flash25LiteSearchModel: GenerativeModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-2.5-flash-lite",
            generationConfig = buildPlainSearchConfig(),
            systemInstruction = systemPrompt,
            tools = listOf(Tool.googleSearch())
        )
    }

    private val extraSearchFallbacks: List<GenerativeModel> by lazy {
        listOf(flash25SearchModel, flash3PreviewSearchModel, flash31LitePreviewSearchModel, flash35LiteSearchModel, flash25LiteSearchModel)
    }

    private fun isAppCheckFailure(e: Throwable): Boolean {
        val msg = e.message.orEmpty().lowercase()
        return "app check" in msg ||
            "appcheck" in msg ||
            "403" in msg && ("token" in msg || "attestation" in msg || "permission" in msg)
    }

    private fun hasTransientNetworkCause(e: Throwable?): Boolean {
        var cur: Throwable? = e
        var depth = 0
        while (cur != null && depth < 8) {
            if (cur is java.net.UnknownHostException ||
                cur is java.net.SocketTimeoutException ||
                cur is java.net.ConnectException ||
                cur is javax.net.ssl.SSLException ||
                cur is java.io.IOException
            ) {
                return true
            }
            val msg = cur.message.orEmpty().lowercase()
            if ("unable to resolve host" in msg ||
                "no address associated with hostname" in msg ||
                "failed to connect" in msg ||
                "connection reset" in msg ||
                "network is unreachable" in msg ||
                "timed out" in msg
            ) {
                return true
            }
            cur = cur.cause
            depth++
        }
        return false
    }

    private fun isTransientAiFailure(e: Exception): Boolean {
        if (e is RequestTimeoutException || e is QuotaExceededException || hasTransientNetworkCause(e)) {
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

    private suspend fun warmUpFirebaseAiDns() {
        withContext(Dispatchers.IO) {
            val ok = runCatching {
                java.net.InetAddress.getAllByName("firebasevertexai.googleapis.com").isNotEmpty()
            }.getOrDefault(false)
            if (!ok) {
                delay(800L)
                runCatching {
                    java.net.InetAddress.getAllByName("firebasevertexai.googleapis.com")
                }
            }
        }
    }

    private fun isQuotaFailure(e: Throwable): Boolean {
        if (e is QuotaExceededException) return true
        val msg = e.message.orEmpty().lowercase()
        return "429" in msg || "quota" in msg || "rate limit" in msg || "resource exhausted" in msg || "resource_exhausted" in msg
    }

    private suspend fun <T> runWithFallback(
        primary: GenerativeModel = primaryModel,
        fallback: GenerativeModel = fallbackModel,
        extraFallbacks: List<GenerativeModel> = extraStructuredFallbacks,
        primaryTimeoutMs: Long = PRIMARY_TIMEOUT_MS,
        fallbackTimeoutMs: Long = FALLBACK_TIMEOUT_MS,
        allowRateLimitWait: Boolean = true,
        block: suspend (GenerativeModel) -> T
    ): T {
        warmUpFirebaseAiDns()
        val appCheckErr = warmUpAppCheckToken(forceRefresh = false)
        if (appCheckErr != null) {
            Log.w(AI_TAG, "App Check warmup failed ($appCheckErr); proceeding with Firebase AI call.")
        }
        val modelsToTry = buildList {
            add(primary)
            add(fallback)
            addAll(extraFallbacks)
        }
        var lastErr: Exception? = null
        var firstShortRetrySeconds: Double? = null

        for ((idx, model) in modelsToTry.withIndex()) {
            val timeoutMs = if (idx == 0) primaryTimeoutMs else fallbackTimeoutMs
            val maxAttemptsForModel = if (idx == 0) 2 else 1
            for (attempt in 0 until maxAttemptsForModel) {
                try {
                    return withTimeout(timeoutMs) { block(model) }
                } catch (e: TimeoutCancellationException) {
                    currentCoroutineContext().ensureActive()
                    lastErr = e
                    Log.w(AI_TAG, "Model #${idx + 1} timed out after ${timeoutMs}ms; trying next model", e)
                    break
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (isAppCheckFailure(e)) throw e
                    lastErr = e
                    if (attempt == 0 && maxAttemptsForModel > 1 && hasTransientNetworkCause(e)) {
                        Log.w(AI_TAG, "Model #${idx + 1} hit transient DNS/network error; retrying after warmup", e)
                        updateLiveProgress(message = "नेटवर्क / DNS जांचकर पुनः प्रयास किया जा रहा है...")
                        delay(2_200L)
                        warmUpFirebaseAiDns()
                        continue
                    }
                    val msgLower = e.message.orEmpty().lowercase()
                    val isModelOrFeatureError = "404" in msgLower ||
                        "not found" in msgLower ||
                        "no longer available" in msgLower ||
                        "not supported" in msgLower ||
                        "unsupported" in msgLower ||
                        "invalid argument" in msgLower ||
                        ("400" in msgLower && idx < modelsToTry.lastIndex)
                    val canAdvance = isTransientAiFailure(e) || isQuotaFailure(e) || isModelOrFeatureError
                    if (!canAdvance) {
                        throw e
                    }
                    if (isQuotaFailure(e) && firstShortRetrySeconds == null && "limit: 0" !in msgLower) {
                        val parsedSec = Regex("""retry in ([0-9]+(?:\.[0-9]+)?)s""", RegexOption.IGNORE_CASE)
                            .find(e.message.orEmpty())
                            ?.groupValues?.getOrNull(1)?.toDoubleOrNull()
                        if (parsedSec != null && parsedSec <= 25.0) {
                            firstShortRetrySeconds = parsedSec
                        }
                    }
                    Log.w(AI_TAG, "Model #${idx + 1} failed (${e.message}); trying next fallback model")
                    break
                }
            }
        }

        // Only wait & retry if a model gave an explicit short per-minute retry window (never freeze 35s on daily quota!)
        val retrySec = if (allowRateLimitWait) firstShortRetrySeconds else null
        if (retrySec != null) {
            val waitMs = ((retrySec + 1.5) * 1000.0).toLong().coerceIn(4_000L, 28_000L)
            Log.w(AI_TAG, "All models hit short rate-limit; waiting ${waitMs}ms before final retry")
            updateLiveProgress(message = "कोटा लिमिट के कारण ${waitMs / 1000} सेकंड बाद पुनः प्रयास किया जा रहा है...")
            delay(waitMs)
            return withTimeout(fallbackTimeoutMs) { block(fallback) }
        }

        throw (lastErr ?: IllegalStateException("Gemini AI के सभी उपलब्ध मॉडल इस समय अनुपलब्ध हैं"))
    }

    private fun formatAiErrorDiagnostic(rawMsg: String): String {
        val lower = rawMsg.lowercase()
        val isAppCheck = "app check" in lower || "403" in lower || "attestation" in lower || "too many attempts" in lower
        if (!isAppCheck) return ""
        val realCause = (firstRealAppCheckCause ?: lastAppCheckFailureCause)?.takeIf { it.isNotBlank() }
        val shaTag = installedApkSha1.trim().takeIf { it.isNotBlank() }?.let { sha ->
            if (sha.equals(EXPECTED_PROVISIONED_SHA1, ignoreCase = true)) "SHA1:MATCH" else "SHA1:$sha"
        }
        val parts = listOfNotNull(activeAppCheckMode, "v${BuildConfig.VERSION_NAME}", shaTag, realCause)
        return " [${parts.joinToString(" • ")}]"
    }

    private fun buildFriendlyAiErrorMessage(
        category: CurrentAffairCategory,
        e: Exception
    ): String {
        val baseMsg = e.localizedMessage ?: "Gemini AI सिंक में त्रुटि आई"
        val causeMsg = e.cause?.localizedMessage?.takeIf { it.isNotBlank() && it != baseMsg }
        val rawMsg = if (causeMsg != null && "something unexpected happened" in baseMsg.lowercase()) {
            "$baseMsg ($causeMsg)"
        } else {
            baseMsg
        }
        val isDnsOrNetwork = hasTransientNetworkCause(e) ||
            "unable to resolve host" in rawMsg.lowercase() ||
            "no address associated with hostname" in rawMsg.lowercase()
        val isAppCheck = isAppCheckFailure(e) || "app check" in rawMsg.lowercase() || "too many attempts" in rawMsg.lowercase()
        if (isDnsOrNetwork && !isAppCheck) {
            return "${category.labelHi}: नेटवर्क / DNS त्रुटि — मोबाइल डेटा या Wi-Fi 'firebasevertexai.googleapis.com' से जुड़ नहीं पाया (यदि फोन में Private DNS या Ad-blocker चालू है तो बंद करके 'पुनः प्रयास करें' दबाएं, या 'YouTube लिंक / नोट्स' से जोड़ें)। ($rawMsg)"
        }
        if (!isAppCheck && isQuotaFailure(e)) {
            return "${category.labelHi}: आज का Gemini AI फ्री कोटा समाप्त हो गया है — कृपया नीचे 'Gemini ऐप में खोलें' दबाकर 1 टैप में प्रश्न बनाएं, या कुछ देर बाद 'पुनः प्रयास करें' दबाएं।"
        }
        if (!isAppCheck) {
            return "${category.labelHi}: $rawMsg"
        }
        val realCause = (firstRealAppCheckCause ?: lastAppCheckFailureCause)?.takeIf { it.isNotBlank() }.orEmpty()
        val runtimeSha1 = installedApkSha1.trim()
        val runtimeSha256 = installedApkSha256.trim()
        return if (runtimeSha1.isNotBlank() && !runtimeSha1.equals(EXPECTED_PROVISIONED_SHA1, ignoreCase = true)) {
            val sha256Note = runtimeSha256.takeIf { it.isNotBlank() }?.let { " | SHA-256: $it" }.orEmpty()
            "${category.labelHi}: Firebase App Check विफल — इस APK की असली key Firebase से अलग है। Firebase में जोड़ें: SHA-1: $runtimeSha1$sha256Note [$activeAppCheckMode • v${BuildConfig.VERSION_NAME}]"
        } else {
            val detail = realCause.takeIf { it.isNotBlank() }?.let { " ($it)" }.orEmpty()
            val shaStatus = if (runtimeSha1.isNotBlank()) "SHA1:MATCH" else "SHA1:UNKNOWN"
            "${category.labelHi}: Firebase App Check विफल$detail — तब तक 'Gemini ऐप में खोलें' से 1 टैप में प्रश्न तैयार करें। [$activeAppCheckMode • $shaStatus • v${BuildConfig.VERSION_NAME}]"
        }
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
        val cleanedJson = jsonString.trim()
            .removePrefix("```json")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()
            .let { raw ->
                val firstBrace = raw.indexOf('{')
                val lastBrace = raw.lastIndexOf('}')
                if (firstBrace >= 0 && lastBrace > firstBrace) {
                    raw.substring(firstBrace, lastBrace + 1)
                } else {
                    raw
                }
            }
        if (cleanedJson.isBlank()) return emptyList()
        val adapter = moshi.adapter(AiQaBatchPayload::class.java)
        val payload = runCatching { adapter.fromJson(cleanedJson) }.getOrNull() ?: return emptyList()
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

    internal fun promptInstructionForCategory(
        category: CurrentAffairCategory,
        isRevisionClass: Boolean = false
    ): String {
        if (isRevisionClass) {
            return "यह एक रिवीजन / महारिवीजन क्लास है। इस पूरी क्लास में शुरुआत से अंत तक जितने भी करंट अफेयर्स प्रश्न बताए गए हैं, उन सभी प्रश्नों को बिना एक भी प्रश्न छोड़े सटीक उत्तर और संक्षिप्त मुख्य बिंदुओं (डिटेल) के साथ क्रमवार सूची बनाकर दो।"
        }
        return when (category) {
            CurrentAffairCategory.NATIONAL_INTERNATIONAL ->
                "इस वीडियो में 20 मिनट के बाद चर्चा किए गए प्रमुख करंट अफेयर्स प्रश्नों को पूरी डिटेल के साथ बना कर दो।"
            CurrentAffairCategory.RAJASTHAN ->
                "इस क्लास में दिए गए सभी करंट अफेयर्स प्रश्नों की सूची दो थोड़ी डिटेल में।"
        }
    }

    /**
     * Builds the exact ready-to-paste YouTube class link + Hindi prompt for 1-tap backup in the
     * official Google Gemini app whenever a device hits an offline/network or App Check block.
     */
    fun buildPromptWithVideoLink(
        videoUrl: String,
        category: CurrentAffairCategory,
        isRevisionClass: Boolean = false
    ): String {
        val cleanUrl = SyncAndVersionEngine.extractCopyableClassLink(videoUrl)
        val prompt = promptInstructionForCategory(category, isRevisionClass = isRevisionClass)
        return if (cleanUrl.isNotBlank()) {
            "$cleanUrl\n\n$prompt"
        } else {
            val channelHint = when (category) {
                CurrentAffairCategory.RAJASTHAN -> "Utkarsh Rajasthan Exams (${category.channelHandle}) की आज की राजस्थान करंट अफेयर क्लास"
                CurrentAffairCategory.NATIONAL_INTERNATIONAL -> "Utkarsh Classes Jodhpur (${category.channelHandle}) की आज की करंट अफेयर क्लास"
            }
            "$channelHint\n\n$prompt"
        }
    }

    internal fun resolveTranscriptStartOffsetMs(
        category: CurrentAffairCategory,
        classTitle: String
    ): Long {
        if (SyncAndVersionEngine.isRevisionOrMahaRevisionClass(classTitle)) {
            return 0L
        }
        return if (category == CurrentAffairCategory.NATIONAL_INTERNATIONAL) {
            NATIONAL_START_OFFSET_MS
        } else {
            0L
        }
    }

    /**
     * Generates structured Hindi Current Affairs Q&As for a discovered YouTube class using Firebase AI Logic.
     */
    suspend fun generateStructuredNotesFromVideo(
        videoContext: YouTubeVideoContext,
        date: String,
        category: CurrentAffairCategory,
        isRevisionClass: Boolean = SyncAndVersionEngine.isRevisionOrMahaRevisionClass(videoContext.title)
    ): List<QaItem> {
        val categoryScope = when {
            isRevisionClass && category == CurrentAffairCategory.RAJASTHAN ->
                "राजस्थान करंट अफेयर (रिवीजन / महारिवीजन क्लास — सभी पढ़ाए गए प्रश्न शामिल करें)"
            isRevisionClass && category == CurrentAffairCategory.NATIONAL_INTERNATIONAL ->
                "राष्ट्रीय एवं अंतर्राष्ट्रीय करंट अफेयर (रिवीजन / महारिवीजन क्लास — शुरुआत से अंत तक सभी पढ़ाए गए प्रश्न शामिल करें)"
            category == CurrentAffairCategory.RAJASTHAN ->
                "राजस्थान करंट अफेयर (केवल राजस्थान राज्य से संबंधित प्रमुख घटनाएं, योजनाएं, नियुक्तियां, पुरस्कार, खेल और समाचार)"
            else ->
                "राष्ट्रीय एवं अंतर्राष्ट्रीय करंट अफेयर (20 मिनट के बाद पढ़ाए गए भारत व विश्व के प्रमुख करंट अफेयर प्रश्न)"
        }

        val transcriptLimit = if (isRevisionClass) 52_000 else 28_000
        val transcriptBlock = videoContext.transcriptText
            .trim()
            .take(transcriptLimit)

        val chunks = splitTranscriptIntoChunks(transcriptBlock, maxChunkChars = 18_000)
        val allItems = mutableListOf<QaItem>()

        try {
            chunks.forEachIndexed { index, chunkText ->
                if (index > 0) {
                    Log.i(AI_TAG, "Waiting 10s before processing transcript chunk ${index + 1}/${chunks.size} to respect TPM quota")
                    updateLiveProgress(
                        title = "${category.labelHi} — लाइव प्रोग्रेस",
                        message = "कोटा सुरक्षित रखने के लिए अगले भाग (${index + 1}/${chunks.size}) से पहले 10 सेकंड प्रतीक्षा...",
                        currentStep = index,
                        totalSteps = chunks.size
                    )
                    delay(10_000L)
                }
                updateLiveProgress(
                    title = "${category.labelHi} — लाइव प्रोग्रेस",
                    message = if (chunks.size > 1) {
                        "भाग ${index + 1} / ${chunks.size} से प्रश्न-उत्तर और नोट्स तैयार हो रहे हैं..."
                    } else {
                        "Gemini AI से प्रश्न-उत्तर और नोट्स तैयार हो रहे हैं..."
                    },
                    currentStep = index + 1,
                    totalSteps = chunks.size
                )
            val userPrompt = buildString {
                appendLine("तारीख: $date")
                appendLine("श्रेणी: $categoryScope")
                appendLine("क्लास शीर्षक: ${videoContext.title}")
                if (videoContext.authorName.isNotBlank()) {
                    appendLine("चैनल: ${videoContext.authorName}")
                }
                if (chunks.size > 1) {
                    appendLine("भाग: ${index + 1} / ${chunks.size}")
                }
                appendLine()
                appendLine("मुख्य कार्य:")
                appendLine(promptInstructionForCategory(category, isRevisionClass = isRevisionClass))
                appendLine()
                appendLine("--- क्लास हिंदी ट्रांसक्रिप्ट (केवल इसी से तथ्य लें) ---")
                appendLine(chunkText)
                appendLine()
                if (isRevisionClass) {
                    appendLine("महत्वपूर्ण: चूंकि यह रिवीजन/महारिवीजन क्लास है, इसलिए ट्रांसक्रिप्ट में पढ़ाए गए प्रत्येक प्रश्न को शामिल करें (चाहे संख्या 15, 25 या उससे अधिक हो)। कोई अनुमानित या काल्पनिक तथ्य न जोड़ें।")
                } else {
                    appendLine("महत्वपूर्ण: केवल ऊपर दिए गए ट्रांसक्रिप्ट में पढ़ाए गए वास्तविक करंट अफेयर प्रश्न-उत्तर और बोल्ड मुख्य बिंदु ही बनाएं। कोई अनुमानित या काल्पनिक तथ्य न जोड़ें।")
                }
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

            allItems += parseStructuredQaJson(jsonString, date, category)
            }
        } finally {
            clearLiveProgress()
        }

        return allItems
            .distinctBy { it.question.trim().lowercase() }
            .filterNot { SyncAndVersionEngine.isCorruptedNonCurrentAffairsItem(it) }
    }

    private fun splitTranscriptIntoChunks(text: String, maxChunkChars: Int = 10_000): List<String> {
        if (text.length <= maxChunkChars) return listOf(text)
        val chunks = mutableListOf<String>()
        var start = 0
        while (start < text.length) {
            val rawEnd = (start + maxChunkChars).coerceAtMost(text.length)
            val end = if (rawEnd < text.length) {
                val breakIdx = text.lastIndexOf('\n', rawEnd).takeIf { it > start + maxChunkChars / 2 }
                    ?: text.lastIndexOf(' ', rawEnd).takeIf { it > start + maxChunkChars / 2 }
                    ?: rawEnd
                breakIdx
            } else {
                rawEnd
            }
            val piece = text.substring(start, end).trim()
            if (piece.isNotEmpty()) {
                chunks.add(piece)
            }
            start = if (end <= start) rawEnd else end
        }
        return chunks.ifEmpty { listOf(text) }
    }

    /**
     * Direct YouTube Video Understanding fallback via Firebase AI Logic `fileData` (`video/mp4`).
     * Used automatically whenever YouTube blocks unauthenticated timedtext captions so Gemini
     * directly reads the public Utkarsh YouTube class video with the user's exact Hindi prompt.
     */
    suspend fun generateStructuredNotesFromYouTubeUrl(
        videoContext: YouTubeVideoContext,
        date: String,
        category: CurrentAffairCategory,
        isRevisionClass: Boolean = SyncAndVersionEngine.isRevisionOrMahaRevisionClass(videoContext.title)
    ): List<QaItem> {
        val watchUrl = SyncAndVersionEngine.normalizeYouTubeWatchUrl(
            videoContext.watchUrl.ifBlank { videoContext.originalUrl }
        )
        if (!SyncAndVersionEngine.isYouTubeUrl(watchUrl)) return emptyList()

        val categoryScope = when {
            isRevisionClass && category == CurrentAffairCategory.RAJASTHAN ->
                "राजस्थान करंट अफेयर (रिवीजन / महारिवीजन क्लास — शुरुआत से अंत तक सभी प्रश्न शामिल करें)"
            isRevisionClass && category == CurrentAffairCategory.NATIONAL_INTERNATIONAL ->
                "राष्ट्रीय एवं अंतर्राष्ट्रीय करंट अफेयर (रिवीजन / महारिवीजन क्लास — शुरुआत से अंत तक सभी प्रश्न शामिल करें)"
            category == CurrentAffairCategory.RAJASTHAN ->
                "राजस्थान करंट अफेयर (क्लास में पढ़ाए गए राजस्थान के सभी प्रमुख करंट अफेयर प्रश्न)"
            else ->
                "राष्ट्रीय एवं अंतर्राष्ट्रीय करंट अफेयर (वीडियो में ठीक 20 मिनट के बाद चर्चा किए गए प्रमुख प्रश्न)"
        }

        val directVideoPrompt = buildString {
            appendLine("तारीख: $date")
            appendLine("श्रेणी: $categoryScope")
            if (videoContext.title.isNotBlank()) {
                appendLine("क्लास शीर्षक: ${videoContext.title}")
            }
            if (videoContext.authorName.isNotBlank()) {
                appendLine("चैनल: ${videoContext.authorName}")
            }
            appendLine()
            appendLine("मुख्य कार्य:")
            appendLine(promptInstructionForCategory(category, isRevisionClass = isRevisionClass))
            appendLine()
            when {
                isRevisionClass -> appendLine(
                    "महत्वपूर्ण: यह रिवीजन / महारिवीजन क्लास है। वीडियो में 00:00 से अंत तक पढ़ाए गए सभी करंट अफेयर्स प्रश्नों को बिना एक भी प्रश्न छोड़े शामिल करें। केवल वीडियो में वास्तव में पढ़ाए गए तथ्य ही लिखें।"
                )
                category == CurrentAffairCategory.NATIONAL_INTERNATIONAL -> appendLine(
                    "महत्वपूर्ण: वीडियो के शुरुआती 20 मिनट (00:00 से 20:00) का परिचय व पुराना रिवीजन छोड़कर, ठीक 20:00 के बाद पढ़ाए गए आज के सभी प्रमुख करंट अफेयर्स प्रश्नों को पूरी डिटेल के साथ बना कर दो। केवल वीडियो में पढ़ाए गए वास्तविक तथ्य ही लिखें।"
                )
                else -> appendLine(
                    "महत्वपूर्ण: इस राजस्थान करंट अफेयर क्लास वीडियो में शुरुआत से अंत तक पढ़ाए गए सभी प्रमुख प्रश्नों की सूची थोड़ी डिटेल में बना कर दो। केवल वीडियो में पढ़ाए गए वास्तविक तथ्य ही लिखें।"
                )
            }
        }

        val requestContent = content {
            fileData(uri = watchUrl, mimeType = "video/mp4")
            text(directVideoPrompt)
        }

        val jsonString = runWithFallback(
            primaryTimeoutMs = VIDEO_PRIMARY_TIMEOUT_MS,
            fallbackTimeoutMs = VIDEO_FALLBACK_TIMEOUT_MS,
            allowRateLimitWait = false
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

        return parseStructuredQaJson(jsonString, date, category)
            .filterNot { SyncAndVersionEngine.isCorruptedNonCurrentAffairsItem(it) }
    }

    /**
     * Path C: Grounded Google Search fallback via Firebase AI Logic (`Tool.googleSearch()`).
     * Used ONLY when YouTube blocks timedtext captions AND direct `fileData` fails (e.g., 2-hour
     * Maha-Revision video exceeding video token budget or unsupported YouTube URI HTTP 400).
     * Never called on App Check errors and never fabricates unverified facts.
     */
    suspend fun generateGroundedNotesWithSearch(
        videoContext: YouTubeVideoContext,
        date: String,
        category: CurrentAffairCategory,
        isRevisionClass: Boolean = SyncAndVersionEngine.isRevisionOrMahaRevisionClass(videoContext.title)
    ): List<QaItem> {
        val watchUrl = SyncAndVersionEngine.normalizeYouTubeWatchUrl(
            videoContext.watchUrl.ifBlank { videoContext.originalUrl }
        )
        val descSnippet = videoContext.description
            .replace(Regex("https?://\\S+"), "")
            .replace(Regex("\\s+"), " ")
            .trim()
            .take(1500)

        val searchPrompt = buildString {
            appendLine("तारीख: $date")
            appendLine("श्रेणी: ${category.labelHi}")
            if (videoContext.title.isNotBlank()) {
                appendLine("यूट्यूब क्लास शीर्षक: ${videoContext.title}")
            }
            if (videoContext.authorName.isNotBlank()) {
                appendLine("चैनल: ${videoContext.authorName}")
            }
            if (watchUrl.isNotBlank()) {
                appendLine("क्लास लिंक: $watchUrl")
            }
            if (descSnippet.isNotBlank()) {
                appendLine("क्लास विवरण: $descSnippet")
            }
            appendLine()
            appendLine("मुख्य कार्य:")
            appendLine(promptInstructionForCategory(category, isRevisionClass = isRevisionClass))
            appendLine()
            appendLine("Google Search का उपयोग करके उपरोक्त तारीख ($date) और इस Utkarsh क्लास (${videoContext.title}) के सत्यापित, वास्तविक करंट अफेयर्स प्रश्न-उत्तर ही लिखें। कोई भी काल्पनिक या असत्यापित तथ्य न लिखें।")
            appendLine("आउटपुट केवल नीचे दिए गए 4-लाइन हिंदी फ़ॉर्मेट में दें (बिना किसी अतिरिक्त भूमिका या लिंक के):")
            appendLine("1. संक्षिप्त हिंदी शीर्षक")
            appendLine("प्रश्न: स्पष्ट प्रतियोगी परीक्षा प्रश्न?")
            appendLine("उत्तर: सटीक संक्षिप्त उत्तर")
            appendLine("विवरण: • **प्रमुख तथ्य 1** • **प्रमुख तथ्य 2**")
        }

        updateLiveProgress(
            title = "${category.labelHi} — लाइव प्रोग्रेस",
            message = "Google Search से ${date} की क्लास के सत्यापित प्रश्न खोजे जा रहे हैं..."
        )
        val rawResponse = try {
            runWithFallback(
                primary = primarySearchModel,
                fallback = fallbackSearchModel,
                extraFallbacks = extraSearchFallbacks,
                primaryTimeoutMs = 45_000L,
                fallbackTimeoutMs = 45_000L
            ) { model ->
                val buffer = StringBuilder()
                model.generateContentStream(searchPrompt).collect { chunk ->
                    val delta = chunk.text
                    if (!delta.isNullOrEmpty()) {
                        buffer.append(delta)
                    }
                }
                buffer.toString()
            }
        } finally {
            clearLiveProgress()
        }

        return GeminiShareSyncEngine.parseFlexibleHindiQaBlocks(rawResponse)
            .filterNot { SyncAndVersionEngine.isCorruptedNonCurrentAffairsItem(it) }
            .mapIndexed { idx, item ->
                val num = idx + 1
                val cleanTitle = item.title.replace(Regex("^\\d{1,2}[.)]\\s*"), "").trim()
                item.copy(
                    id = "ai_${date}_${category.wireValue}_$num",
                    title = "$num. ${cleanTitle.ifBlank { item.question.take(70) }}"
                )
            }
    }

    /**
     * Executes our 3-tier grounded Gemini AI pipeline for a discovered YouTube class:
     * Path A: Fast timestamped Hindi transcript (20-min offset for regular National; 00:00 for Rajasthan & Revision)
     * Path B: Direct YouTube video understanding via `fileData(uri = watchUrl, mimeType = "video/mp4")`
     * Path C: Google Search grounded Gemini AI (`Tool.googleSearch()`) if Path A/B fail or time out
     * Always propagates App Check & parent job Cancellation errors transparently.
     */
    private suspend fun extractGroundedQaItemsForVideo(
        videoContext: YouTubeVideoContext,
        date: String,
        category: CurrentAffairCategory,
        isRevisionClass: Boolean
    ): List<QaItem> {
        var items: List<QaItem> = emptyList()
        var lastError: Exception? = null

        // Path A (Fastest — ~5-15s): Timestamped Hindi transcript when available
        if (videoContext.transcriptText.length >= 250) {
            Log.i(
                AI_TAG,
                "Running Path A (Transcript ${videoContext.transcriptText.length} chars) for ${videoContext.videoId}"
            )
            try {
                items = generateStructuredNotesFromVideo(
                    videoContext = videoContext,
                    date = date,
                    category = category,
                    isRevisionClass = isRevisionClass
                )
            } catch (e: TimeoutCancellationException) {
                currentCoroutineContext().ensureActive()
                lastError = e
                Log.w(AI_TAG, "Path A transcript AI timed out; trying video/search fallback", e)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (isAppCheckFailure(e)) throw e
                lastError = e
                Log.w(AI_TAG, "Path A transcript AI failed (${e.message}); trying video/search fallback", e)
            }
        }

        // Path B (Multimodal video): Direct YouTube `fileData` when captions are missing or Path A failed
        if (!SyncAndVersionEngine.isValidCurrentAffairsItems(items)) {
            updateLiveProgress(
                title = "${category.labelHi} — लाइव प्रोग्रेस",
                message = "YouTube वीडियो से सीधे प्रश्न-उत्तर तैयार किए जा रहे हैं..."
            )
            try {
                items = generateStructuredNotesFromYouTubeUrl(
                    videoContext = videoContext,
                    date = date,
                    category = category,
                    isRevisionClass = isRevisionClass
                )
            } catch (e: TimeoutCancellationException) {
                currentCoroutineContext().ensureActive()
                lastError = e
                Log.w(AI_TAG, "Path B direct YouTube video AI timed out; trying Google Search fallback", e)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (isAppCheckFailure(e)) throw e
                lastError = e
                Log.w(AI_TAG, "Path B direct YouTube fileData failed (${e.message}); trying Google Search fallback", e)
            } finally {
                clearLiveProgress()
            }
        }

        // Path C (Grounded Google Search): Used whenever YouTube captions & direct video both failed/timed out
        if (!SyncAndVersionEngine.isValidCurrentAffairsItems(items)) {
            Log.i(AI_TAG, "Running Path C (Google Search grounded Gemini AI) for ${videoContext.videoId}")
            try {
                items = generateGroundedNotesWithSearch(
                    videoContext = videoContext,
                    date = date,
                    category = category,
                    isRevisionClass = isRevisionClass
                )
            } catch (e: TimeoutCancellationException) {
                currentCoroutineContext().ensureActive()
                lastError = e
                Log.w(AI_TAG, "Path C Google Search fallback timed out", e)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (isAppCheckFailure(e)) throw e
                lastError = e
                Log.w(AI_TAG, "Path C Google Search fallback failed (${e.message})", e)
            }
        }

        if (!SyncAndVersionEngine.isValidCurrentAffairsItems(items)) {
            throw (lastError ?: IllegalStateException(
                "YouTube वीडियो से ट्रांसक्रिप्ट या सीधा डेटा नहीं मिल सका। गलत प्रश्न सेव न हों इसके लिए ऑटो-सिंक रोका गया — कृपया 'YouTube लिंक / नोट्स' से नोट्स पेस्ट करें।"
            ))
        }
        if (items.isNotEmpty()) {
            items = verifyQaItemsWithGemini(
                items = items,
                videoContext = videoContext,
                date = date,
                category = category
            )
        }
        return items
    }

    /**
     * Second-pass fact-verification using Google Search grounded Gemini so any auto-caption
     * misspellings (e.g. local village/district/person names) are cross-checked and corrected.
     * Falls back safely to the original [items] if the verification call fails or times out.
     */
    private suspend fun verifyQaItemsWithGemini(
        items: List<QaItem>,
        videoContext: YouTubeVideoContext,
        date: String,
        category: CurrentAffairCategory
    ): List<QaItem> {
        val watchUrl = SyncAndVersionEngine.normalizeYouTubeWatchUrl(
            videoContext.watchUrl.ifBlank { videoContext.originalUrl }
        )
        val draftJson = buildString {
            items.forEachIndexed { idx, item ->
                appendLine("${idx + 1}. शीर्षक: ${item.title}")
                appendLine("प्रश्न: ${item.question}")
                appendLine("उत्तर: ${item.answer}")
                if (item.detail.isNotBlank()) {
                    appendLine("मुख्य बिंदु: ${item.detail}")
                }
                appendLine()
            }
        }
        updateLiveProgress(
            title = "${category.labelHi} — सत्यापन",
            message = "Google Search से सभी प्रश्नों के गाँव, जिला, नाम व तथ्यों का सत्यापन हो रहा है..."
        )
        val verifyPrompt = buildString {
            appendLine("तारीख: $date | श्रेणी: ${category.labelHi}")
            appendLine("महत्वपूर्ण निर्देश: प्रत्येक प्रश्न में दिए गए गाँव, तहसील, जिला, व्यक्ति का नाम, पुरस्कार और तारीख को Google Search से अवश्य सत्यापित करें। यदि कोई गाँव गलत जिले से जुड़ा हो (जैसे लाम्पोलाई को जैसलमेर की जगह सही जिला नागौर), तो उसे सही करके ही लिखें।")
            if (watchUrl.isNotBlank()) {
                appendLine("YouTube क्लास लिंक: $watchUrl")
            }
            appendLine("नीचे दिए गए करंट अफेयर प्रश्न-उत्तरों के सभी तथ्यों (व्यक्ति का नाम, गाँव, जिला, स्थान, पुरस्कार, तारीख और आंकड़े) को Google Search से क्रॉस-चेक करें।")
            appendLine("यदि कोई गाँव/जिला/नाम YouTube ऑटो-कैप्शन त्रुटि के कारण गलत हो, तो उसे सही करें; अन्यथा ज्यों का त्यों रखें।")
            appendLine("आउटपुट केवल उसी JSON स्कीमा में दें।")
            appendLine()
            append(draftJson)
        }
        return try {
            val response = runWithFallback(
                primary = primarySearchModel,
                fallback = fallbackSearchModel,
                extraFallbacks = extraSearchFallbacks,
                primaryTimeoutMs = 35_000L,
                fallbackTimeoutMs = 35_000L
            ) { model ->
                model.generateContent(verifyPrompt)
            }
            val verified = parseStructuredQaJson(
                jsonString = response.text.orEmpty(),
                date = date,
                category = category
            )
            if (verified.isNotEmpty()) verified else items
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(AI_TAG, "Second-pass fact verification timed out; keeping generated draft items")
            items
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(AI_TAG, "Second-pass fact verification skipped: ${e.localizedMessage}")
            items
        } finally {
            clearLiveProgress()
        }
    }

    /**
     * End-to-end 100% automatic discovery + timestamped transcript extraction + direct YouTube video
     * understanding + Google Search grounded Firebase AI Q&A generation for a single category & date.
     */
    suspend fun syncDailyClassAutomatically(
        targetDate: String,
        category: CurrentAffairCategory
    ): AutoSyncCategoryResult = withContext(Dispatchers.IO) {
        updateLiveProgress(
            title = "${category.labelHi} — लाइव प्रोग्रेस",
            message = "YouTube पर आज की क्लास खोजी जा रही है..."
        )
        if (!SyncAndVersionEngine.isCategoryScheduledOnDate(category, targetDate)) {
            return@withContext AutoSyncCategoryResult.NoClassFound(
                date = targetDate,
                category = category,
                messageHi = "रविवार ($targetDate) को राजस्थान करंट अफेयर की क्लास नहीं होती है।"
            )
        }
        val todayIst = SyncAndVersionEngine.todayDateIst()
        if (targetDate > todayIst) {
            return@withContext AutoSyncCategoryResult.NoClassFound(
                date = targetDate,
                category = category,
                messageHi = "$targetDate भविष्य की तारीख है — अभी इसकी क्लास उपलब्ध नहीं है।"
            )
        }
        if (!SyncAndVersionEngine.isCategoryEligibleToSyncNow(category, targetDate)) {
            return@withContext AutoSyncCategoryResult.NoClassFound(
                date = targetDate,
                category = category,
                messageHi = "${category.labelHi} की क्लास ${category.classTimeLabelHi} चलती है — ${category.syncTimeLabelHi} ऑटो-सिंक होगी।"
            )
        }
        var discoveredUrl = ""
        var discoveredTitle = ""
        var discoveredRevision = false
        try {
            val (appCheckErr, discoveryResult) = coroutineScope {
                val appCheckDeferred = async { warmUpAppCheckToken(forceRefresh = false) }
                val discoveryDeferred = async {
                    SyncAndVersionEngine.discoverCompletedDailyClasses(
                        category = category,
                        allowedDates = setOf(targetDate),
                        maxWatchChecks = 4
                    )
                }
                appCheckDeferred.await() to discoveryDeferred.await()
            }

            val (matched, _) = discoveryResult
            val candidate = matched.firstOrNull { it.publishedDateIst == targetDate }
                ?: matched.firstOrNull()

            if (candidate != null) {
                discoveredUrl = candidate.videoUrl
                discoveredTitle = candidate.title
                discoveredRevision = SyncAndVersionEngine.isRevisionOrMahaRevisionClass(candidate.title)
            }

            if (appCheckErr != null) {
                Log.w(AI_TAG, "App Check warmup failed ($appCheckErr); proceeding with Firebase AI call.")
            }

            if (candidate == null) {
                val isSundayRevision = category == CurrentAffairCategory.NATIONAL_INTERNATIONAL &&
                    SyncAndVersionEngine.isSundayDate(targetDate)
                val fallbackChannelTitle = when {
                    isSundayRevision ->
                        "${SyncAndVersionEngine.formatDateForYouTubeSearch(targetDate)} Sunday Weekly Current Affairs Revision | Kumar Gaurav Sir | Utkarsh Classes"
                    category == CurrentAffairCategory.NATIONAL_INTERNATIONAL ->
                        "${SyncAndVersionEngine.formatDateForYouTubeSearch(targetDate)} Daily Current Affairs | Kumar Gaurav Sir | Utkarsh Classes"
                    else ->
                        "${SyncAndVersionEngine.formatDateForYouTubeSearch(targetDate)} Rajasthan Current Affairs | Narendra Sir | Utkarsh Rajasthan Exams"
                }
                val syntheticCtx = YouTubeVideoContext(
                    videoId = "search_${targetDate}_${category.wireValue}",
                    watchUrl = category.sourceUrl,
                    originalUrl = category.sourceUrl,
                    title = fallbackChannelTitle,
                    authorName = category.channelHandle,
                    broadcastDateIst = targetDate
                )
                Log.i(
                    AI_TAG,
                    "No direct YouTube candidate discovered for $category ($targetDate); using Google Search grounded Gemini AI"
                )
                val groundedItems = generateGroundedNotesWithSearch(
                    videoContext = syntheticCtx,
                    date = targetDate,
                    category = category,
                    isRevisionClass = isSundayRevision
                )
                return@withContext if (SyncAndVersionEngine.isValidCurrentAffairsItems(groundedItems)) {
                    AutoSyncCategoryResult.Synced(
                        date = targetDate,
                        category = category,
                        videoUrl = "",
                        videoTitle = fallbackChannelTitle,
                        items = groundedItems
                    )
                } else {
                    AutoSyncCategoryResult.NoClassFound(
                        date = targetDate,
                        category = category,
                        messageHi = "$targetDate को ${category.labelHi} की क्लास के सत्यापित प्रश्न अभी उपलब्ध नहीं मिले — कृपया थोड़ी देर बाद पुनः प्रयास करें।"
                    )
                }
            }

            // Regular National & International class starts today's new Q&As after 20 minutes;
            // Revision / Maha-Revision classes and Rajasthan classes start from 00:00 so ALL questions are included.
            val isRevisionClass = SyncAndVersionEngine.isRevisionOrMahaRevisionClass(candidate.title)
            val minStartMs = resolveTranscriptStartOffsetMs(category, candidate.title)

            val videoContext = SyncAndVersionEngine.fetchYouTubeVideoContext(
                videoUrl = candidate.videoUrl,
                includeTranscript = true,
                minStartMs = minStartMs
            )
            var effectiveContext = videoContext.copy(
                title = videoContext.title.ifBlank { candidate.title }
            )
            val finalIsRevision = isRevisionClass ||
                SyncAndVersionEngine.isRevisionOrMahaRevisionClass(effectiveContext.title)
            discoveredRevision = finalIsRevision
            discoveredUrl = effectiveContext.watchUrl.ifBlank { candidate.videoUrl }
            discoveredTitle = effectiveContext.title

            if (finalIsRevision && minStartMs > 0L) {
                val fullContext = SyncAndVersionEngine.fetchYouTubeVideoContext(
                    videoUrl = candidate.videoUrl,
                    includeTranscript = true,
                    minStartMs = 0L
                )
                effectiveContext = fullContext.copy(
                    title = fullContext.title.ifBlank { effectiveContext.title }
                )
            }

            val items = extractGroundedQaItemsForVideo(
                videoContext = effectiveContext,
                date = targetDate,
                category = category,
                isRevisionClass = finalIsRevision
            )

            if (!SyncAndVersionEngine.isValidCurrentAffairsItems(items)) {
                AutoSyncCategoryResult.Failure(
                    date = targetDate,
                    category = category,
                    errorMessageHi = "${category.labelHi}: आज की क्लास (${effectiveContext.title.take(60)}) से सत्यापित हिंदी प्रश्न-उत्तर अभी प्राप्त नहीं हो सके — कृपया थोड़ी देर बाद पुनः प्रयास करें।",
                    discoveredVideoUrl = discoveredUrl,
                    discoveredVideoTitle = discoveredTitle,
                    isRevisionClass = finalIsRevision
                )
            } else {
                AutoSyncCategoryResult.Synced(
                    date = targetDate,
                    category = category,
                    videoUrl = discoveredUrl,
                    videoTitle = effectiveContext.title,
                    items = items
                )
            }
        } catch (e: TimeoutCancellationException) {
            Log.e(AI_TAG, "Gemini AI sync timed out for $category ($targetDate)", e)
            AutoSyncCategoryResult.Failure(
                date = targetDate,
                category = category,
                errorMessageHi = "${category.labelHi}: Gemini AI का समय समाप्त हो गया (Timeout)। इंटरनेट जांचकर पुनः प्रयास करें।",
                discoveredVideoUrl = discoveredUrl,
                discoveredVideoTitle = discoveredTitle,
                isRevisionClass = discoveredRevision
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(AI_TAG, "Automatic Firebase AI sync failed for $category ($targetDate) [mode=$activeAppCheckMode]", e)
            val baseMsg = e.localizedMessage ?: "Gemini AI सिंक में त्रुटि आई"
        val causeMsg = e.cause?.localizedMessage?.takeIf { it.isNotBlank() && it != baseMsg }
        val rawMsg = if (causeMsg != null && "something unexpected happened" in baseMsg.lowercase()) {
            "$baseMsg ($causeMsg)"
        } else {
            baseMsg
        }
            AutoSyncCategoryResult.Failure(
                date = targetDate,
                category = category,
                errorMessageHi = buildFriendlyAiErrorMessage(category, e),
                discoveredVideoUrl = discoveredUrl,
                discoveredVideoTitle = discoveredTitle,
                isRevisionClass = discoveredRevision,
                isAppCheckError = isAppCheckFailure(e) || "app check" in rawMsg.lowercase()
            )
        }
    }

    internal fun resolveCategoryFromVideoMeta(
        title: String,
        authorName: String,
        fallbackCategory: CurrentAffairCategory
    ): CurrentAffairCategory {
        val combined = "$title $authorName".lowercase()
        return when {
            "राजस्थान" in combined ||
                "rajasthan" in combined ||
                "नरेंद्र सर" in combined ||
                "narendra sir" in combined -> CurrentAffairCategory.RAJASTHAN
            "फूल पत्ती" in combined ||
                "phool patti" in combined ||
                "कुमार गौरव" in combined ||
                "kumar gaurav" in combined ||
                "राष्ट्रीय" in combined ||
                "अंतर्राष्ट्रीय" in combined -> CurrentAffairCategory.NATIONAL_INTERNATIONAL
            else -> fallbackCategory
        }
    }

    /**
     * Takes ANY direct YouTube class link (shared from YouTube app or pasted in the app),
     * auto-detects its category/date/revision status, and extracts structured bold Hindi Q&As
     * directly via Firebase AI Logic (`Firebase.ai` transcript + native YouTube `fileData` video understanding).
     */
    suspend fun syncFromYouTubeLink(
        youtubeUrl: String,
        fallbackDate: String,
        fallbackCategory: CurrentAffairCategory
    ): AutoSyncCategoryResult = withContext(Dispatchers.IO) {
        val watchUrl = SyncAndVersionEngine.extractYouTubeWatchUrl(youtubeUrl)
            ?: return@withContext AutoSyncCategoryResult.Failure(
                date = fallbackDate,
                category = fallbackCategory,
                errorMessageHi = "मान्य YouTube वीडियो लिंक नहीं मिला।"
            )

        try {
            // Step 1: Lightweight metadata lookup to detect title, channel, date, and Revision/Maha-Revision status
            val metaCtx = SyncAndVersionEngine.fetchYouTubeVideoContext(
                videoUrl = watchUrl,
                includeTranscript = false
            )
            val resolvedCategory = resolveCategoryFromVideoMeta(
                title = metaCtx.title,
                authorName = metaCtx.authorName,
                fallbackCategory = fallbackCategory
            )
            val resolvedDate = SyncAndVersionEngine.resolveBestClassDate(
                title = metaCtx.title,
                watchBroadcastDateIst = metaCtx.broadcastDateIst,
                rssPublishedDateIst = ""
            ).ifBlank { fallbackDate }

            val isRevisionClass = SyncAndVersionEngine.isRevisionOrMahaRevisionClass(metaCtx.title)
            val minStartMs = resolveTranscriptStartOffsetMs(resolvedCategory, metaCtx.title)

            // Step 2: Fetch transcript with exact 20-min offset (or 00:00 for Rajasthan / Revision classes)
            val fullCtx = SyncAndVersionEngine.fetchYouTubeVideoContext(
                videoUrl = watchUrl,
                includeTranscript = true,
                minStartMs = minStartMs
            )
            val effectiveContext = fullCtx.copy(
                title = fullCtx.title.ifBlank { metaCtx.title },
                authorName = fullCtx.authorName.ifBlank { metaCtx.authorName },
                broadcastDateIst = fullCtx.broadcastDateIst.ifBlank { metaCtx.broadcastDateIst }
            )
            val finalIsRevision = isRevisionClass ||
                SyncAndVersionEngine.isRevisionOrMahaRevisionClass(effectiveContext.title)

            val items = extractGroundedQaItemsForVideo(
                videoContext = effectiveContext,
                date = resolvedDate,
                category = resolvedCategory,
                isRevisionClass = finalIsRevision
            )

            if (!SyncAndVersionEngine.isValidCurrentAffairsItems(items)) {
                AutoSyncCategoryResult.Failure(
                    date = resolvedDate,
                    category = resolvedCategory,
                    errorMessageHi = "${resolvedCategory.labelHi}: इस YouTube वीडियो से सत्यापित हिंदी करंट अफेयर प्रश्न नहीं बन सके — कृपया पुनः प्रयास करें।",
                    discoveredVideoUrl = watchUrl,
                    discoveredVideoTitle = effectiveContext.title,
                    isRevisionClass = finalIsRevision
                )
            } else {
                AutoSyncCategoryResult.Synced(
                    date = resolvedDate,
                    category = resolvedCategory,
                    videoUrl = watchUrl,
                    videoTitle = effectiveContext.title,
                    items = items
                )
            }
        } catch (e: TimeoutCancellationException) {
            Log.e(AI_TAG, "Direct YouTube link Gemini sync timed out for $watchUrl", e)
            AutoSyncCategoryResult.Failure(
                date = fallbackDate,
                category = fallbackCategory,
                errorMessageHi = "YouTube वीडियो विश्लेषण का समय समाप्त हो गया (Timeout)। इंटरनेट जांचकर पुनः प्रयास करें।",
                discoveredVideoUrl = watchUrl
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(AI_TAG, "Direct YouTube link Gemini sync failed for $watchUrl [mode=$activeAppCheckMode]", e)
            val rawMsg = e.localizedMessage ?: "अज्ञात त्रुटि"
            AutoSyncCategoryResult.Failure(
                date = fallbackDate,
                category = fallbackCategory,
                errorMessageHi = buildFriendlyAiErrorMessage(fallbackCategory, e),
                discoveredVideoUrl = watchUrl,
                isAppCheckError = isAppCheckFailure(e) || "app check" in rawMsg.lowercase()
            )
        }
    }
}
