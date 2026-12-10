package com.example.data

import android.content.Context
import com.example.R
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await

const val FIVE_DAYS_MILLIS: Long = 5L * 24L * 60L * 60L * 1000L

class CurrentAffairsRepository(
    private val db: FirebaseFirestore,
    private val auth: FirebaseAuth = Firebase.auth
) {
    constructor(context: Context) : this(
        FirebaseFirestore.getInstance(
            context.applicationContext.getString(R.string.firestore_database_id)
        )
    )

    private fun requireUserId(expectedUserId: String? = null): String {
        val uid = auth.currentUser?.uid
            ?: throw IllegalStateException("User must be signed in with Google before accessing Firestore.")
        if (expectedUserId != null) {
            check(uid == expectedUserId) { "Signed-in user changed; refusing cross-user access." }
        }
        return uid
    }

    fun observeDailyRecords(userId: String): Flow<List<DailyRecord>> = flow {
        val uid = requireUserId(userId)
        val path = "users/$uid/daily_records"
        emitAll(
            db.collection("users").document(uid).collection("daily_records")
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        DailyRecord::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val exceptionToLog = firestoreError ?: (error as? Exception)
                    if (exceptionToLog != null && auth.currentUser?.uid == uid) {
                        handleFirestoreError(exceptionToLog, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    fun observePinnedItems(userId: String): Flow<List<PinnedItem>> = flow {
        val uid = requireUserId(userId)
        val path = "users/$uid/pinned_items"
        emitAll(
            db.collection("users").document(uid).collection("pinned_items")
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        PinnedItem::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    ).sortedByDescending { it.createdAt?.toDate()?.time ?: 0L }
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val exceptionToLog = firestoreError ?: (error as? Exception)
                    if (exceptionToLog != null && auth.currentUser?.uid == uid) {
                        handleFirestoreError(exceptionToLog, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    fun observeCopyHistory(userId: String): Flow<List<CopyHistoryEntry>> = flow {
        val uid = requireUserId(userId)
        val path = "users/$uid/copy_history"
        emitAll(
            db.collection("users").document(uid).collection("copy_history")
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        CopyHistoryEntry::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    ).sortedByDescending { it.createdAt?.toDate()?.time ?: 0L }
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val exceptionToLog = firestoreError ?: (error as? Exception)
                    if (exceptionToLog != null && auth.currentUser?.uid == uid) {
                        handleFirestoreError(exceptionToLog, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    fun observePreferences(userId: String): Flow<UserPreferences?> = flow {
        val uid = requireUserId(userId)
        val path = "users/$uid/settings/preferences"
        emitAll(
            db.collection("users").document(uid).collection("settings").document("preferences")
                .snapshots()
                .map { snapshot ->
                    if (snapshot.exists()) {
                        snapshot.toObject(
                            UserPreferences::class.java,
                            DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                        )
                    } else {
                        null
                    }
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val exceptionToLog = firestoreError ?: (error as? Exception)
                    if (exceptionToLog != null && auth.currentUser?.uid == uid) {
                        handleFirestoreError(exceptionToLog, OperationType.GET, path)
                    }
                    throw error
                }
        )
    }

    suspend fun saveDailyRecord(
        userId: String,
        date: String,
        category: CurrentAffairCategory,
        videoId: String,
        videoUrl: String,
        items: List<QaItem>
    ): Result<Unit> {
        val docId = "${date}_${category.wireValue}"
        val path = "users/$userId/daily_records/$docId"
        return try {
            val uid = requireUserId(userId)
            require(date.matches(Regex("^\\d{4}-\\d{2}-\\d{2}$"))) { "Invalid date format" }
            val cleanUrl = videoUrl.trim().take(500).ifBlank { category.sourceUrl }
            val cleanVideoId = videoId.trim().take(200).ifBlank { cleanUrl.take(200) }
            val boundedItems = items.take(50).map { it.toFirestoreMap() }

            val docRef = db.collection("users").document(uid)
                .collection("daily_records").document(docId)
            val existing = docRef.get().await()

            if (existing.exists()) {
                docRef.update(
                    mapOf(
                        "videoId" to cleanVideoId,
                        "videoUrl" to cleanUrl,
                        "items" to boundedItems,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            } else {
                docRef.set(
                    mapOf(
                        "userId" to uid,
                        "date" to date,
                        "category" to category.wireValue,
                        "videoId" to cleanVideoId,
                        "videoUrl" to cleanUrl,
                        "items" to boundedItems,
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    suspend fun seedInitial10DecIfMissing(userId: String): Result<Unit> {
        val docId = "${SeedData.SEED_DATE}_${CurrentAffairCategory.RAJASTHAN.wireValue}"
        val path = "users/$userId/daily_records/$docId"
        return try {
            val uid = requireUserId(userId)
            val docRef = db.collection("users").document(uid)
                .collection("daily_records").document(docId)
            val snap = docRef.get().await()
            if (!snap.exists()) {
                saveDailyRecord(
                    userId = uid,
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
            handleFirestoreError(e, OperationType.GET, path)
            Result.failure(e)
        }
    }

    suspend fun deleteDailyRecord(userId: String, recordId: String): Result<Unit> {
        val path = "users/$userId/daily_records/$recordId"
        return try {
            val uid = requireUserId(userId)
            require(recordId.matches(Regex("^[a-zA-Z0-9_\\-]+$"))) { "Invalid record ID" }
            db.collection("users").document(uid)
                .collection("daily_records").document(recordId)
                .delete()
                .await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, path)
            Result.failure(e)
        }
    }

    suspend fun pinItem(
        userId: String,
        item: QaItem,
        date: String,
        category: CurrentAffairCategory,
        videoUrl: String
    ): Result<Unit> {
        val safeDocId = item.id.replace(Regex("[^a-zA-Z0-9_\\-]"), "_").take(120)
            .ifBlank { "pin_${System.currentTimeMillis()}" }
        val path = "users/$userId/pinned_items/$safeDocId"
        return try {
            val uid = requireUserId(userId)
            val payload = mutableMapOf<String, Any?>(
                "userId" to uid,
                "itemId" to safeDocId,
                "date" to date,
                "category" to category.wireValue,
                "title" to item.title.take(300).ifBlank { "करंट अफेयर प्रश्न" },
                "question" to item.question.take(1000).ifBlank { "-" },
                "answer" to item.answer.take(500).ifBlank { "-" },
                "detail" to item.detail.take(4000),
                "videoUrl" to videoUrl.take(500).takeIf { it.isNotBlank() },
                "createdAt" to FieldValue.serverTimestamp()
            ).filterValues { it != null }

            db.collection("users").document(uid)
                .collection("pinned_items").document(safeDocId)
                .set(payload)
                .await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    suspend fun unpinItem(userId: String, pinDocId: String): Result<Unit> {
        val path = "users/$userId/pinned_items/$pinDocId"
        return try {
            val uid = requireUserId(userId)
            require(pinDocId.matches(Regex("^[a-zA-Z0-9_\\-]+$"))) { "Invalid pin ID" }
            db.collection("users").document(uid)
                .collection("pinned_items").document(pinDocId)
                .delete()
                .await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, path)
            Result.failure(e)
        }
    }

    suspend fun addCopyHistory(
        userId: String,
        date: String,
        category: CurrentAffairCategory,
        fullText: String
    ): Result<Unit> {
        val docId = "cp_${System.currentTimeMillis()}"
        val path = "users/$userId/copy_history/$docId"
        return try {
            val uid = requireUserId(userId)
            val trimmed = fullText.trim().take(20000)
            require(trimmed.isNotEmpty()) { "Copy text cannot be empty" }
            val preview = if (trimmed.length > 90) {
                trimmed.take(90).replace("\n", " ") + "..."
            } else {
                trimmed.replace("\n", " ")
            }
            val payload = mapOf(
                "userId" to uid,
                "date" to date,
                "category" to category.wireValue,
                "preview" to preview.take(200),
                "fullText" to trimmed,
                "createdAt" to FieldValue.serverTimestamp()
            )
            db.collection("users").document(uid)
                .collection("copy_history").document(docId)
                .set(payload)
                .await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    suspend fun deleteCopyHistory(userId: String, historyId: String): Result<Unit> {
        val path = "users/$userId/copy_history/$historyId"
        return try {
            val uid = requireUserId(userId)
            require(historyId.matches(Regex("^[a-zA-Z0-9_\\-]+$"))) { "Invalid history ID" }
            db.collection("users").document(uid)
                .collection("copy_history").document(historyId)
                .delete()
                .await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, path)
            Result.failure(e)
        }
    }

    suspend fun savePreferences(
        userId: String,
        backgroundTheme: AppBackgroundTheme,
        fontSize: AppFontSize,
        lastSyncDate: String? = null
    ): Result<Unit> {
        val path = "users/$userId/settings/preferences"
        return try {
            val uid = requireUserId(userId)
            val docRef = db.collection("users").document(uid)
                .collection("settings").document("preferences")
            val existing = docRef.get().await()

            if (existing.exists()) {
                val updates = mutableMapOf<String, Any?>(
                    "backgroundTheme" to backgroundTheme.wireValue,
                    "fontSize" to fontSize.wireValue,
                    "lastSyncDate" to lastSyncDate?.take(20),
                    "updatedAt" to FieldValue.serverTimestamp()
                ).filterValues { it != null }
                docRef.update(updates).await()
            } else {
                val payload = mutableMapOf<String, Any?>(
                    "userId" to uid,
                    "backgroundTheme" to backgroundTheme.wireValue,
                    "fontSize" to fontSize.wireValue,
                    "lastSyncDate" to lastSyncDate?.take(20),
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                ).filterValues { it != null }
                docRef.set(payload).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }
}
