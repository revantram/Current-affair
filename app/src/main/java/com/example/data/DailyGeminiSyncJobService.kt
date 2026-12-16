package com.example.data

import android.app.AlarmManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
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
private const val DAILY_GEMINI_IMMEDIATE_JOB_ID = 7002
private const val DAILY_SYNC_ALARM_REQUEST_CODE = 7101
private const val RETRY_MISSING_DELAY_MS = 15L * 60L * 1000L

/**
 * Background JobScheduler + Doze-safe AlarmManager service that automatically discovers today's
 * completed Utkarsh classes on two daily IST schedules:
 * - 8:05 AM IST (after 6:30–8:00 AM National & International class finishes)
 * - 7:05 PM IST (after 6:00–7:00 PM Rajasthan Current Affairs class finishes, Mon–Sat)
 * Generates structured Hindi Q&As using Firebase AI Logic (`Firebase.ai`), retrying every 15 minutes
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
            val prefs = LocalPreferencesStore(applicationContext)
            val nowIst = SyncAndVersionEngine.currentIstTimeLabel()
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
                var syncedQuestions = 0
                val syncedCategoryLabels = mutableListOf<String>()
                var lastFailureReason: String? = null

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
                                syncedQuestions += result.items.size
                                syncedCategoryLabels.add(result.category.labelHi)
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
                            lastFailureReason = result.messageHi
                            Log.i(SYNC_JOB_TAG, "Background sync: ${result.messageHi}")
                        }
                        is AutoSyncCategoryResult.Failure -> {
                            if (result.isAppCheckError) hitAppCheckError = true
                            lastFailureReason = result.errorMessageHi
                            Log.w(SYNC_JOB_TAG, "Background AI sync failed: ${result.errorMessageHi}")
                        }
                    }
                }

                if (eligibleCategories.any { it !in existingToday }) {
                    val shareUrl = prefs.geminiShareUrl.first()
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
                                        syncedQuestions += batch.items.size
                                        syncedCategoryLabels.add(batch.category.labelHi)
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

                val statusText = when {
                    syncedQuestions > 0 -> {
                        "सफल ($nowIst) — ${syncedCategoryLabels.distinct().joinToString(", ")} के $syncedQuestions प्रश्न बैकग्राउंड में तैयार ✓"
                    }
                    eligibleCategories.isEmpty() -> {
                        "प्रतीक्षारत ($nowIst) — क्लास समाप्त होने के समय ऑटो-सिंक चलेगा"
                    }
                    !hasEligibleMissingAfterRun -> {
                        "तैयार ($nowIst) — आज के सभी योग्य प्रश्न पहले से सेव हैं ✓"
                    }
                    else -> {
                        "अपूर्ण ($nowIst) — ${lastFailureReason ?: "आज की क्लास अभी उपलब्ध नहीं"} (15 मि. में पुनः प्रयास)"
                    }
                }
                prefs.saveLastBgSyncStatus(statusText)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(SYNC_JOB_TAG, "Background AI sync error: ${e.message}")
                hasEligibleMissingAfterRun = true
                runCatching {
                    prefs.saveLastBgSyncStatus(
                        "त्रुटि ($nowIst) — ${e.message ?: "नेटवर्क त्रुटि"} (15 मि. में पुनः प्रयास)"
                    )
                }
            } finally {
                // Retry in 15m if an already-eligible category is still missing; otherwise wait for
                // the next scheduled IST window (8:05 AM for National or 7:05 PM for Rajasthan).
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
        const val ACTION_DAILY_SYNC_ALARM = "com.example.action.DAILY_GEMINI_SYNC_ALARM"

        fun scheduleNextSync(
            context: Context,
            retrySoonIfTodayMissing: Boolean = false
        ) {
            val delayMs = if (retrySoonIfTodayMissing) {
                RETRY_MISSING_DELAY_MS
            } else {
                computeMillisUntilNextSyncWindowIst()
            }

            scheduleDozeWakeupAlarm(context, delayMs)

            try {
                val scheduler = context.getSystemService(Context.JOB_SCHEDULER_SERVICE) as? JobScheduler
                    ?: return
                val component = ComponentName(context, DailyGeminiSyncJobService::class.java)
                val jobInfo = JobInfo.Builder(DAILY_GEMINI_SYNC_JOB_ID, component)
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                    .setMinimumLatency(delayMs)
                    .setOverrideDeadline(delayMs + 10L * 60L * 1000L)
                    .setPersisted(true)
                    .build()
                scheduler.schedule(jobInfo)
            } catch (e: Exception) {
                Log.w(SYNC_JOB_TAG, "Could not schedule background sync job: ${e.message}")
            }
        }

        /**
         * Called by [DailySyncAlarmReceiver] at 8:05 AM IST, 7:05 PM IST, 15-minute retries,
         * or after reboot/APK update so background sync runs immediately even while the app is closed.
         */
        fun triggerImmediateBackgroundSync(context: Context) {
            try {
                val scheduler = context.getSystemService(Context.JOB_SCHEDULER_SERVICE) as? JobScheduler
                    ?: return
                val component = ComponentName(context, DailyGeminiSyncJobService::class.java)
                val scheduledExpedited = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    runCatching {
                        val expeditedJob = JobInfo.Builder(DAILY_GEMINI_IMMEDIATE_JOB_ID, component)
                            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                            .setExpedited(true)
                            .build()
                        scheduler.schedule(expeditedJob) == JobScheduler.RESULT_SUCCESS
                    }.getOrDefault(false)
                } else {
                    false
                }

                if (!scheduledExpedited) {
                    val fallbackJob = JobInfo.Builder(DAILY_GEMINI_IMMEDIATE_JOB_ID, component)
                        .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                        .setOverrideDeadline(5_000L)
                        .build()
                    scheduler.schedule(fallbackJob)
                }
            } catch (e: Exception) {
                Log.w(SYNC_JOB_TAG, "Could not trigger immediate background sync: ${e.message}")
            }
        }

        private fun scheduleDozeWakeupAlarm(context: Context, delayMs: Long) {
            try {
                val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager
                    ?: return
                val alarmIntent = Intent(context, DailySyncAlarmReceiver::class.java).apply {
                    action = ACTION_DAILY_SYNC_ALARM
                }
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE else 0
                val pendingIntent = PendingIntent.getBroadcast(
                    context,
                    DAILY_SYNC_ALARM_REQUEST_CODE,
                    alarmIntent,
                    flags
                )
                val triggerAtMillis = System.currentTimeMillis() + delayMs
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    alarmManager.setAndAllowWhileIdle(
                        AlarmManager.RTC_WAKEUP,
                        triggerAtMillis,
                        pendingIntent
                    )
                } else {
                    alarmManager.set(
                        AlarmManager.RTC_WAKEUP,
                        triggerAtMillis,
                        pendingIntent
                    )
                }
            } catch (e: Exception) {
                Log.w(SYNC_JOB_TAG, "Could not schedule Doze wakeup alarm: ${e.message}")
            }
        }

        /**
         * Returns a concise Hindi label describing the next automatic IST background sync window.
         */
        fun formatNextSyncWindowLabelIst(nowMillis: Long = System.currentTimeMillis()): String {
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

            val morningToday = candidateTime(0, 8, 5)
            val eveningToday = candidateTime(0, 19, 5)
            val isSundayToday = now.get(Calendar.DAY_OF_WEEK) == Calendar.SUNDAY

            return when {
                now.timeInMillis < morningToday -> "आज सुबह 8:05 AM IST (राष्ट्रीय)"
                !isSundayToday && now.timeInMillis < eveningToday -> "आज शाम 7:05 PM IST (राजस्थान)"
                else -> "कल सुबह 8:05 AM IST (राष्ट्रीय)"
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

