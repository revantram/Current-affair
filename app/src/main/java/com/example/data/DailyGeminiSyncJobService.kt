package com.example.data

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.util.Log
import com.example.ensureAppCheckConfigured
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
 * Background JobScheduler service that automatically discovers today's completed Utkarsh classes
 * on two daily IST schedules:
 * - 8:05 AM IST (after 6:30–8:00 AM National & International class finishes)
 * - 7:05 PM IST (after 6:00–7:00 PM Rajasthan Current Affairs class finishes, Mon–Sat)
 * Generates structured Hindi Q&As using Firebase AI Logic (`Firebase.ai`), retrying every 30 minutes
 * if an eligible category is not yet available on YouTube.
 */
class DailyGeminiSyncJobService : JobService() {

    private var serviceScope: CoroutineScope? = null
    private var runningJob: Job? = null

    override fun onStartJob(params: JobParameters?): Boolean {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        serviceScope = scope
        runningJob = scope.launch {
            var hasEligibleMissingAfterRun = false
            try {
                ensureAppCheckConfigured(applicationContext)

                val today = SyncAndVersionEngine.todayDateIst()
                val repo = CurrentAffairsRepository(applicationContext)
                repo.purgeCorruptedRecords()
                val existingToday = repo.observeDailyRecords().first()
                    .filter { it.date == today && SyncAndVersionEngine.isValidCurrentAffairsItems(it.items) }
                    .map { it.categoryEnum() }
                    .toMutableSet()

                val eligibleCategories = listOf(
                    CurrentAffairCategory.NATIONAL_INTERNATIONAL,
                    CurrentAffairCategory.RAJASTHAN
                ).filter { SyncAndVersionEngine.isCategoryEligibleToSyncNow(it, today) }

                val missingEligible = eligibleCategories.filter { it !in existingToday }
                var hitAppCheckError = false

                for (category in missingEligible) {
                    if (hitAppCheckError) break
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
                            Log.i(SYNC_JOB_TAG, "Background sync: ${result.messageHi}")
                        }
                        is AutoSyncCategoryResult.Failure -> {
                            if (result.isAppCheckError) hitAppCheckError = true
                            Log.w(SYNC_JOB_TAG, "Background AI sync failed: ${result.errorMessageHi}")
                        }
                    }
                }

                if (eligibleCategories.any { it !in existingToday }) {
                    val shareUrl = LocalPreferencesStore(applicationContext).geminiShareUrl.first()
                    if (GeminiShareSyncEngine.isGeminiShareUrl(shareUrl)) {
                        val shareRes = GeminiShareSyncEngine.fetchFromGeminiShareUrl(
                            context = applicationContext,
                            shareUrl = shareUrl,
                            timeoutMs = 55_000L,
                            allowWebViewFallback = false
                        )
                        if (shareRes is GeminiFetchResult.Success) {
                            val batches = GeminiShareSyncEngine.parseGeminiChatIntoCategoryRecords(
                                rawText = shareRes.rawText,
                                fallbackDate = today
                            )
                            for (batch in batches) {
                                if (batch.date == today && batch.category in existingToday) continue
                                val saveRes = repo.saveDailyRecord(
                                    date = batch.date,
                                    category = batch.category,
                                    videoId = SyncAndVersionEngine.extractYouTubeVideoId(batch.classVideoUrl)
                                        .ifBlank { "gemini_share_${batch.date}_${batch.category.wireValue}" },
                                    videoUrl = batch.classVideoUrl,
                                    items = batch.items
                                )
                                if (saveRes.isSuccess) {
                                    if (batch.date == today) {
                                        existingToday.add(batch.category)
                                    }
                                    repo.addCopyHistory(
                                        date = batch.date,
                                        category = batch.category,
                                        fullText = SyncAndVersionEngine.formatFullExport(
                                            batch.date,
                                            batch.classVideoUrl,
                                            batch.items
                                        )
                                    )
                                }
                            }
                        }
                    }
                }

                hasEligibleMissingAfterRun = eligibleCategories.any { it !in existingToday }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(SYNC_JOB_TAG, "Background AI sync error: ${e.message}")
            } finally {
                // Retry in 30m if an already-eligible category is still missing; otherwise wait for
                // the next scheduled IST window (7:35 AM for National or 7:05 PM for Rajasthan).
                scheduleNextSync(
                    context = applicationContext,
                    retrySoonIfTodayMissing = hasEligibleMissingAfterRun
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
                    computeMillisUntilNextSyncWindowIst()
                }
                val component = ComponentName(context, DailyGeminiSyncJobService::class.java)
                val jobInfo = JobInfo.Builder(DAILY_GEMINI_SYNC_JOB_ID, component)
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                    .setMinimumLatency(delayMs)
                    .setOverrideDeadline(delayMs + 15L * 60L * 1000L)
                    .build()
                scheduler.schedule(jobInfo)
            } catch (e: Exception) {
                Log.w(SYNC_JOB_TAG, "Could not schedule background sync: ${e.message}")
            }
        }

        /**
         * Computes milliseconds until the next daily IST auto-sync window:
         * - 8:05 AM IST (National & International, right after 6:30–8:00 AM class ends)
         * - 7:05 PM IST (Rajasthan Current Affairs, right after 6:00–7:00 PM class ends)
         */
        internal fun computeMillisUntilNextSyncWindowIst(nowMillis: Long = System.currentTimeMillis()): Long {
            val tz = TimeZone.getTimeZone("Asia/Kolkata")
            val now = Calendar.getInstance(tz).apply { timeInMillis = nowMillis }

            fun candidateTime(dayOffset: Int, hour: Int, minute: Int): Long {
                return Calendar.getInstance(tz).apply {
                    timeInMillis = nowMillis
                    add(Calendar.DAY_OF_YEAR, dayOffset)
                    set(Calendar.HOUR_OF_DAY, hour)
                    set(Calendar.MINUTE, minute)
                    set(Calendar.SECOND, 15)
                    set(Calendar.MILLISECOND, 0)
                }.timeInMillis
            }

            val candidates = listOf(
                candidateTime(0, 8, 5),
                candidateTime(0, 19, 5),
                candidateTime(1, 8, 5)
            )
            val nextTarget = candidates.first { it > now.timeInMillis }
            return (nextTarget - now.timeInMillis).coerceAtLeast(60_000L)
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
