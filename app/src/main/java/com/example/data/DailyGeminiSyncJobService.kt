package com.example.data

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.util.Log
import com.example.configureAppCheck
import com.google.firebase.FirebaseApp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.util.Calendar
import java.util.TimeZone

private const val SYNC_JOB_TAG = "DailyGeminiSyncJob"
private const val DAILY_GEMINI_SYNC_JOB_ID = 7001

/**
 * Background JobScheduler service that automatically discovers today's completed Utkarsh
 * Rajasthan & National/International YouTube classes at 7:00 PM IST and generates structured
 * Hindi Q&As using Firebase AI Logic (`Firebase.ai`), retrying every 30 minutes during the
 * evening if either category is not yet available.
 */
class DailyGeminiSyncJobService : JobService() {

    private var serviceScope: CoroutineScope? = null
    private var runningJob: Job? = null

    override fun onStartJob(params: JobParameters?): Boolean {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        serviceScope = scope
        runningJob = scope.launch {
            var bothCategoriesSavedToday = false
            try {
                if (FirebaseApp.getApps(applicationContext).isEmpty()) {
                    configureAppCheck(applicationContext, null)
                }

                val today = SyncAndVersionEngine.todayDateIst()
                val repo = CurrentAffairsRepository(applicationContext)
                repo.purgeCorruptedRecords()
                val existingToday = repo.observeDailyRecords().first()
                    .filter { it.date == today && it.items.isNotEmpty() }
                    .map { it.categoryEnum() }
                    .toMutableSet()

                val scheduledCategories = listOf(
                    CurrentAffairCategory.RAJASTHAN,
                    CurrentAffairCategory.NATIONAL_INTERNATIONAL
                ).filter { SyncAndVersionEngine.isCategoryScheduledOnDate(it, today) }

                val missingCategories = scheduledCategories.filter { it !in existingToday }

                for (category in missingCategories) {
                    val result = CurrentAffairsAiEngine.syncDailyClassAutomatically(
                        targetDate = today,
                        category = category
                    )
                    when (result) {
                        is AutoSyncCategoryResult.Synced -> {
                            val saveRes = repo.saveDailyRecord(
                                date = result.date,
                                category = result.category,
                                videoId = SyncAndVersionEngine.extractYouTubeVideoId(result.videoUrl)
                                    .ifBlank { "ai_auto_${result.date}_${result.category.wireValue}" },
                                videoUrl = result.videoUrl,
                                items = result.items
                            )
                            if (saveRes.isSuccess) {
                                existingToday.add(result.category)
                                repo.addCopyHistory(
                                    date = result.date,
                                    category = result.category,
                                    fullText = SyncAndVersionEngine.formatFullExport(
                                        result.date,
                                        result.videoUrl,
                                        result.items
                                    )
                                )
                            }
                        }
                        is AutoSyncCategoryResult.NoClassFound -> {
                            Log.i(SYNC_JOB_TAG, "Background 7 PM sync: ${result.messageHi}")
                        }
                        is AutoSyncCategoryResult.Failure -> {
                            Log.w(SYNC_JOB_TAG, "Background 7 PM AI sync failed: ${result.errorMessageHi}")
                        }
                    }
                }

                bothCategoriesSavedToday = scheduledCategories.all { it in existingToday }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(SYNC_JOB_TAG, "Background 7 PM AI sync error: ${e.message}")
            } finally {
                // Schedule either an evening retry (30m) if after 7 PM and today is still incomplete,
                // or tomorrow's 7:00 PM IST sync.
                scheduleNextSync(
                    context = applicationContext,
                    retrySoonIfTodayMissing = !bothCategoriesSavedToday && SyncAndVersionEngine.isAfterSevenPmIst()
                )
                jobFinished(params, false)
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters?): Boolean {
        runningJob?.cancel()
        serviceScope?.cancel()
        serviceScope = null
        return true
    }

    companion object {
        fun scheduleNextSync(
            context: Context,
            retrySoonIfTodayMissing: Boolean = false
        ) {
            try {
                val scheduler = context.getSystemService(Context.JOB_SCHEDULER_SERVICE) as? JobScheduler
                    ?: return
                val delayMs = if (retrySoonIfTodayMissing) {
                    30L * 60L * 1000L
                } else {
                    computeMillisUntilNextSevenPmIst()
                }
                val component = ComponentName(context, DailyGeminiSyncJobService::class.java)
                val jobInfo = JobInfo.Builder(DAILY_GEMINI_SYNC_JOB_ID, component)
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                    .setMinimumLatency(delayMs)
                    .setOverrideDeadline(delayMs + 15L * 60L * 1000L)
                    .build()
                scheduler.schedule(jobInfo)
            } catch (e: Exception) {
                Log.w(SYNC_JOB_TAG, "Could not schedule background 7 PM sync: ${e.message}")
            }
        }

        internal fun computeMillisUntilNextSevenPmIst(nowMillis: Long = System.currentTimeMillis()): Long {
            val tz = TimeZone.getTimeZone("Asia/Kolkata")
            val now = Calendar.getInstance(tz).apply { timeInMillis = nowMillis }
            val target = Calendar.getInstance(tz).apply {
                timeInMillis = nowMillis
                set(Calendar.HOUR_OF_DAY, 19)
                set(Calendar.MINUTE, 0)
                set(Calendar.SECOND, 15)
                set(Calendar.MILLISECOND, 0)
                if (timeInMillis <= now.timeInMillis) {
                    add(Calendar.DAY_OF_YEAR, 1)
                }
            }
            return (target.timeInMillis - now.timeInMillis).coerceAtLeast(60_000L)
        }
    }
}
