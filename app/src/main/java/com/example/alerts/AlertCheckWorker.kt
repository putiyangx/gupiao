package com.example.alerts

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkManager
import androidx.work.WorkerParameters

// WorkManager may instantiate this class before the app opens after an upgrade.
class AlertCheckWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork() = Result.success()

    companion object {
        fun cancelLegacyWork(context: Context) {
            WorkManager.getInstance(context).cancelUniqueWork("a_share_background_alert_monitor")
        }
    }
}
