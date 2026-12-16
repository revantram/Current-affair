package com.example.data

import android.content.Context
import com.squareup.moshi.Moshi
import com.squareup.moshi.Types
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

const val FIVE_DAYS_MILLIS: Long = 5L * 24L * 60L * 60L * 1000L

class CurrentAffairsRepository(
    private val dao: CurrentAffairsDao
) {
    constructor(context: Context) : this(
        CurrentAffairsDatabase.getInstance(context).currentAffairsDao()
    )

    private val moshi: Moshi = Moshi.Builder()
        .addLast(KotlinJsonAdapterFactory())
        .build()

    private val qaListType = Types.newParameterizedType(List::class.java, QaItem::class.java)
    private val qaListAdapter = moshi.adapter<List<QaItem>>(qaListType)

    private fun serializeItems(items: List<QaItem>): String {
        val bounded = items.take(120).map {
            QaItem(
                id = it.id.take(128),
                title = it.title.take(300),
                question = it.question.take(1000),
                answer = it.answer.take(500),
                detail = it.detail.take(4000)
            )
        }
        return qaListAdapter.toJson(bounded)
    }

    private fun deserializeItems(json: String): List<QaItem> {
        return try {
            qaListAdapter.fromJson(json).orEmpty()
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun observeDailyRecords(): Flow<List<DailyRecord>> =
        dao.observeDailyRecords().map { entities ->
            entities.map { entity ->
                DailyRecord(
                    id = entity.id,
                    date = entity.date,
                    category = entity.category,
                    videoId = entity.videoId,
                    videoUrl = entity.videoUrl,
                    items = deserializeItems(entity.itemsJson),
                    createdAtMillis = entity.createdAtMillis,
                    updatedAtMillis = entity.updatedAtMillis
                )
            }
        }

    fun observePinnedItems(): Flow<List<PinnedItem>> =
        dao.observePinnedItems().map { entities ->
            entities.map { entity ->
                PinnedItem(
                    id = entity.id,
                    itemId = entity.itemId,
                    date = entity.date,
                    category = entity.category,
                    title = entity.title,
                    question = entity.question,
                    answer = entity.answer,
                    detail = entity.detail,
                    videoUrl = entity.videoUrl,
                    createdAtMillis = entity.createdAtMillis
                )
            }
        }

    fun observeCopyHistory(): Flow<List<CopyHistoryEntry>> =
        dao.observeCopyHistory().map { entities ->
            entities.map { entity ->
                CopyHistoryEntry(
                    id = entity.id,
                    date = entity.date,
                    category = entity.category,
                    preview = entity.preview,
                    fullText = entity.fullText,
                    createdAtMillis = entity.createdAtMillis
                )
            }
        }

    suspend fun saveDailyRecord(
        date: String,
        category: CurrentAffairCategory,
        videoId: String,
        videoUrl: String,
        items: List<QaItem>
    ): Result<Unit> {
        val docId = "${date}_${category.wireValue}"
        return try {
            require(date.matches(Regex("^\\d{4}-\\d{2}-\\d{2}$"))) { "Invalid date format" }
            val cleanItems = items.filterNot { SyncAndVersionEngine.isCorruptedNonCurrentAffairsItem(it) }
            require(cleanItems.isNotEmpty()) { "केवल मान्य हिंदी करंट अफेयर प्रश्न-उत्तर ही सेव किए जा सकते हैं" }
            val now = System.currentTimeMillis()
            val existing = dao.getDailyRecordById(docId)
            val incomingLink = SyncAndVersionEngine.extractCopyableClassLink(videoUrl)
            val existingLink = existing?.videoUrl?.let { SyncAndVersionEngine.extractCopyableClassLink(it) }.orEmpty()
            val cleanUrl = incomingLink.ifBlank { existingLink }.take(500)
            val cleanVideoId = videoId.trim().take(200).ifBlank { cleanUrl.take(200).ifBlank { docId } }
            val entity = DailyRecordEntity(
                id = docId,
                date = date,
                category = category.wireValue,
                videoId = cleanVideoId,
                videoUrl = cleanUrl,
                itemsJson = serializeItems(cleanItems),
                createdAtMillis = existing?.createdAtMillis ?: now,
                updatedAtMillis = now
            )
            dao.upsertDailyRecord(entity)
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            android.util.Log.e("CurrentAffairsRepo", "saveDailyRecord failed", e)
            Result.failure(e)
        }
    }

    /**
     * Automatically removes any corrupted / non-factual Hinglish or technical-chat records
     * (for example, old Gemini share turns containing Python script instructions) so fresh
     * factual Current Affairs can be synced cleanly.
     */
    suspend fun purgeCorruptedRecords(): Int {
        return try {
            val all = dao.observeDailyRecords().first()
            var purged = 0
            for (entity in all) {
                val parsed = deserializeItems(entity.itemsJson)
                if (!SyncAndVersionEngine.isValidCurrentAffairsItems(parsed)) {
                    dao.deleteDailyRecord(entity.id)
                    purged++
                }
            }
            purged
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            android.util.Log.w("CurrentAffairsRepo", "purgeCorruptedRecords skipped: ${e.message}")
            0
        }
    }

    suspend fun seedInitial10DecIfMissing(): Result<Unit> {
        val docId = "${SeedData.SEED_DATE}_${CurrentAffairCategory.RAJASTHAN.wireValue}"
        return try {
            val existing = dao.getDailyRecordById(docId)
            if (existing == null) {
                saveDailyRecord(
                    date = SeedData.SEED_DATE,
                    category = CurrentAffairCategory.RAJASTHAN,
                    videoId = SeedData.SEED_VIDEO_ID,
                    videoUrl = SeedData.SEED_VIDEO_URL,
                    items = SeedData.rajasthan10Dec2026Items
                )
            } else {
                Result.success(Unit)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            android.util.Log.e("CurrentAffairsRepo", "seedInitial10DecIfMissing failed", e)
            Result.failure(e)
        }
    }

    suspend fun deleteDailyRecord(recordId: String): Result<Unit> {
        return try {
            dao.deleteDailyRecord(recordId)
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun pinItem(
        item: QaItem,
        date: String,
        category: CurrentAffairCategory,
        videoUrl: String
    ): Result<Unit> {
        val safeDocId = item.id.replace(Regex("[^a-zA-Z0-9_\\-]"), "_").take(120)
            .ifBlank { "pin_${System.currentTimeMillis()}" }
        return try {
            val entity = PinnedItemEntity(
                id = safeDocId,
                itemId = safeDocId,
                date = date,
                category = category.wireValue,
                title = item.title.take(300).ifBlank { "करंट अफेयर प्रश्न" },
                question = item.question.take(1000).ifBlank { "-" },
                answer = item.answer.take(500).ifBlank { "-" },
                detail = item.detail.take(4000),
                videoUrl = videoUrl.take(500),
                createdAtMillis = System.currentTimeMillis()
            )
            dao.upsertPinnedItem(entity)
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun unpinItem(pinDocId: String): Result<Unit> {
        return try {
            dao.deletePinnedItem(pinDocId)
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun upsertSyncedDailyRecord(record: DailyRecord): Result<Unit> {
        return try {
            if (!record.date.matches(Regex("^\\d{4}-\\d{2}-\\d{2}$"))) {
                return Result.failure(IllegalArgumentException("Invalid date format"))
            }
            val cleanItems = record.items.filterNot { SyncAndVersionEngine.isCorruptedNonCurrentAffairsItem(it) }
            if (cleanItems.isEmpty()) {
                return Result.failure(IllegalArgumentException("No valid items"))
            }
            val cat = record.categoryEnum()
            val docId = record.id.ifBlank { "${record.date}_${cat.wireValue}" }
            val existing = dao.getDailyRecordById(docId)
            if (existing != null && existing.updatedAtMillis > record.updatedAtMillis) {
                return Result.success(Unit)
            }
            val incomingLink = SyncAndVersionEngine.extractCopyableClassLink(record.videoUrl)
            val existingLink = existing?.videoUrl?.let { SyncAndVersionEngine.extractCopyableClassLink(it) }.orEmpty()
            val cleanUrl = incomingLink.ifBlank { existingLink }.take(500)
            val cleanVideoId = record.videoId.trim().take(200).ifBlank {
                SyncAndVersionEngine.extractYouTubeVideoId(cleanUrl).ifBlank { docId }
            }
            val now = System.currentTimeMillis()
            val entity = DailyRecordEntity(
                id = docId,
                date = record.date,
                category = cat.wireValue,
                videoId = cleanVideoId,
                videoUrl = cleanUrl,
                itemsJson = serializeItems(cleanItems),
                createdAtMillis = existing?.createdAtMillis ?: record.createdAtMillis.takeIf { it > 0L } ?: now,
                updatedAtMillis = record.updatedAtMillis.takeIf { it > 0L } ?: now
            )
            dao.upsertDailyRecord(entity)
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun upsertSyncedPinnedItem(pin: PinnedItem): Result<Unit> {
        val safeDocId = pin.id.replace(Regex("[^a-zA-Z0-9_\\-]"), "_").take(120)
            .ifBlank { "pin_${System.currentTimeMillis()}" }
        return try {
            val entity = PinnedItemEntity(
                id = safeDocId,
                itemId = pin.itemId.ifBlank { safeDocId },
                date = pin.date,
                category = pin.category,
                title = pin.title.take(300).ifBlank { "करंट अफेयर प्रश्न" },
                question = pin.question.take(1000).ifBlank { "-" },
                answer = pin.answer.take(500).ifBlank { "-" },
                detail = pin.detail.take(4000),
                videoUrl = pin.videoUrl.take(500),
                createdAtMillis = pin.createdAtMillis.takeIf { it > 0L } ?: System.currentTimeMillis()
            )
            dao.upsertPinnedItem(entity)
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun addCopyHistory(
        date: String,
        category: CurrentAffairCategory,
        fullText: String
    ): Result<Unit> {
        val docId = "cp_${System.currentTimeMillis()}"
        return try {
            val trimmed = fullText.trim().take(20000)
            require(trimmed.isNotEmpty()) { "Copy text cannot be empty" }
            val preview = SyncAndVersionEngine.buildHistoryPreviewWithoutLinks(trimmed)
            val entity = CopyHistoryEntity(
                id = docId,
                date = date,
                category = category.wireValue,
                preview = preview.take(200),
                fullText = trimmed,
                createdAtMillis = System.currentTimeMillis()
            )
            dao.insertCopyHistory(entity)
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun deleteCopyHistory(historyId: String): Result<Unit> {
        return try {
            dao.deleteCopyHistory(historyId)
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
}
