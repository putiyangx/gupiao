package com.example.alerts

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkManager
import androidx.work.WorkerParameters

// WorkManager may instantiate this class before the app opens after an upgrade.
class PremarketBriefingWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork() = Result.success()

    companion object {
        const val UNIQUE_WORK_NAME = "a_share_premarket_briefing_monitor"

        fun cancelLegacyWork(context: Context) {
            WorkManager.getInstance(context).cancelUniqueWork(UNIQUE_WORK_NAME)
        }
    }
}
