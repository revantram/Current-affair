package com.example.data

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.util.Log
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
 * Background JobScheduler service that automatically syncs the connected Google Gemini Share Chat
 * at 7:00 PM IST even when the app is closed, and retries every 30 minutes during the evening
 * if today's Current Affairs batch has not yet arrived.
 */
class DailyGeminiSyncJobService : JobService() {

    private var serviceScope: CoroutineScope? = null
    private var runningJob: Job? = null

    override fun onStartJob(params: JobParameters?): Boolean {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        serviceScope = scope
        runningJob = scope.launch {
            var syncedToday = false
            try {
                val prefs = LocalPreferencesStore(applicationContext)
                val shareUrl = prefs.geminiShareUrl.first().trim()
                if (GeminiShareSyncEngine.isGeminiShareUrl(shareUrl)) {
                    val result = GeminiShareSyncEngine.fetchFromGeminiShareUrl(
                        context = applicationContext,
                        shareUrl = shareUrl,
                        timeoutMs = 18_000L,
                        allowWebViewFallback = false
                    )
                    if (result is GeminiFetchResult.Success) {
                        val today = SyncAndVersionEngine.todayDateIst()
                        val batches = GeminiShareSyncEngine.parseGeminiChatIntoCategoryRecords(
                            rawText = result.rawText,
                            fallbackDate = today
                        )
                        if (batches.isNotEmpty()) {
                            val repo = CurrentAffairsRepository(applicationContext)
                            for (batch in batches) {
                                val classUrl = batch.classVideoUrl
                                val saveRes = repo.saveDailyRecord(
                                    date = batch.date,
                                    category = batch.category,
                                    videoId = SyncAndVersionEngine.extractYouTubeVideoId(classUrl)
                                        .ifBlank { "gemini_share_${batch.date}_${batch.category.wireValue}" },
                                    videoUrl = classUrl,
                                    items = batch.items
                                )
                                if (saveRes.isSuccess && batch.date == today) {
                                    syncedToday = true
                                }
                            }
                        }
                    }
                }
            } catch (e: Exception) {
                Log.w(SYNC_JOB_TAG, "Background 7 PM Gemini sync skipped: ${e.message}")
            } finally {
                // Schedule either an evening retry (30m) if after 7 PM and today is still missing,
                // or tomorrow's 7:00 PM IST sync.
                scheduleNextSync(
                    context = applicationContext,
                    retrySoonIfTodayMissing = !syncedToday && SyncAndVersionEngine.isAfterSevenPmIst()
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
