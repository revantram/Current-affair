package com.example.data

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log

private const val ALARM_TAG = "DailySyncAlarm"

/**
 * Receives Doze-tolerant AlarmManager wakeups (8:05 AM & 7:05 PM IST) plus device boot and
 * app-update broadcasts so background Current Affairs sync always fires on schedule even when
 * the user has not opened the app yet.
 */
class DailySyncAlarmReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        val appContext = context.applicationContext ?: context
        val action = intent?.action.orEmpty()
        Log.i(ALARM_TAG, "Received background trigger action=$action")

        when (action) {
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED -> {
                val today = SyncAndVersionEngine.todayDateIst()
                val hasEligibleWindowOpen =
                    SyncAndVersionEngine.isCategoryEligibleToSyncNow(
                        CurrentAffairCategory.NATIONAL_INTERNATIONAL,
                        today
                    ) || SyncAndVersionEngine.isCategoryEligibleToSyncNow(
                        CurrentAffairCategory.RAJASTHAN,
                        today
                    )
                if (hasEligibleWindowOpen) {
                    DailyGeminiSyncJobService.triggerImmediateBackgroundSync(appContext)
                }
                DailyGeminiSyncJobService.scheduleNextSync(
                    context = appContext,
                    retrySoonIfTodayMissing = false
                )
            }
            DailyGeminiSyncJobService.ACTION_DAILY_SYNC_ALARM -> {
                DailyGeminiSyncJobService.triggerImmediateBackgroundSync(appContext)
                DailyGeminiSyncJobService.scheduleNextSync(
                    context = appContext,
                    retrySoonIfTodayMissing = false
                )
            }
            else -> {
                DailyGeminiSyncJobService.scheduleNextSync(
                    context = appContext,
                    retrySoonIfTodayMissing = false
                )
            }
        }
    }
}
