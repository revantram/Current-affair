package com.example.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "daily_records")
data class DailyRecordEntity(
    @PrimaryKey val id: String,
    val date: String,
    val category: String,
    val videoId: String,
    val videoUrl: String,
    val itemsJson: String,
    val createdAtMillis: Long,
    val updatedAtMillis: Long
)

@Entity(tableName = "pinned_items")
data class PinnedItemEntity(
    @PrimaryKey val id: String,
    val itemId: String,
    val date: String,
    val category: String,
    val title: String,
    val question: String,
    val answer: String,
    val detail: String,
    val videoUrl: String,
    val createdAtMillis: Long
)

@Entity(tableName = "copy_history")
data class CopyHistoryEntity(
    @PrimaryKey val id: String,
    val date: String,
    val category: String,
    val preview: String,
    val fullText: String,
    val createdAtMillis: Long
)

@Dao
interface CurrentAffairsDao {
    @Query("SELECT * FROM daily_records ORDER BY date DESC")
    fun observeDailyRecords(): Flow<List<DailyRecordEntity>>

    @Query("SELECT * FROM daily_records WHERE id = :id LIMIT 1")
    suspend fun getDailyRecordById(id: String): DailyRecordEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertDailyRecord(entity: DailyRecordEntity)

    @Query("DELETE FROM daily_records WHERE id = :id")
    suspend fun deleteDailyRecord(id: String)

    @Query("SELECT * FROM pinned_items ORDER BY createdAtMillis DESC")
    fun observePinnedItems(): Flow<List<PinnedItemEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertPinnedItem(entity: PinnedItemEntity)

    @Query("DELETE FROM pinned_items WHERE id = :id")
    suspend fun deletePinnedItem(id: String)

    @Query("SELECT * FROM copy_history ORDER BY createdAtMillis DESC")
    fun observeCopyHistory(): Flow<List<CopyHistoryEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertCopyHistory(entity: CopyHistoryEntity)

    @Query("DELETE FROM copy_history WHERE id = :id")
    suspend fun deleteCopyHistory(id: String)
}

@Database(
    entities = [DailyRecordEntity::class, PinnedItemEntity::class, CopyHistoryEntity::class],
    version = 1,
    exportSchema = false
)
abstract class CurrentAffairsDatabase : RoomDatabase() {
    abstract fun currentAffairsDao(): CurrentAffairsDao

    companion object {
        @Volatile
        private var INSTANCE: CurrentAffairsDatabase? = null

        fun getInstance(context: Context): CurrentAffairsDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    CurrentAffairsDatabase::class.java,
                    "current_affairs_local.db"
                ).build().also { INSTANCE = it }
            }
        }
    }
}
