package com.example.alerts

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.example.data.local.AppDatabase
import com.example.data.local.SettingsDataStore
import com.example.data.remote.PremarketRemoteClient
import com.example.data.repository.PremarketBriefingRepository
import com.example.domain.premarket.PremarketCutoffAndAlignment
import kotlinx.coroutines.flow.first
import java.util.concurrent.TimeUnit

class PremarketBriefingWorker(
    appContext: Context,
    workerParams: WorkerParameters,
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result {
        val prefs = SettingsDataStore(applicationContext).preferencesFlow.first()
        if (!prefs.premarketBriefingNotifyEnabled) {
            return Result.success()
        }

        val nowMillis = System.currentTimeMillis()
        if (!PremarketCutoffAndAlignment.isBeijingBriefingWindow(nowMillis)) {
            return Result.success()
        }

        val db = AppDatabase.getInstance(applicationContext)
        val repository = PremarketBriefingRepository(
            stockDao = db.stockDao(),
            premarketDao = db.premarketDao(),
            remote = PremarketRemoteClient()
        )
        val refreshResult = repository.refreshBriefing(
            forceCatalogRefresh = false,
            nowMillis = nowMillis
        )
        val holdings = refreshResult.snapshot.holdingComparisons.map { it.config }

        repository.maybeNotifyInBriefingWindow(
            freshOfficialEvents = refreshResult.freshOfficialEvents,
            holdings = holdings,
            notifyEnabled = prefs.premarketBriefingNotifyEnabled,
            hasPermission = NotificationHelper.hasNotificationPermission(applicationContext),
            nowMillis = nowMillis
        ) { title, message ->
            NotificationHelper.postPremarketBriefing(applicationContext, title, message)
        }

        return Result.success()
    }

    companion object {
        const val UNIQUE_WORK_NAME = "a_share_premarket_briefing_monitor"

        fun scheduleOrUpdate(context: Context, enabled: Boolean) {
            val manager = WorkManager.getInstance(context.applicationContext)
            if (!enabled) {
                manager.cancelUniqueWork(UNIQUE_WORK_NAME)
                return
            }
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()
            val request = PeriodicWorkRequestBuilder<PremarketBriefingWorker>(
                30, TimeUnit.MINUTES
            )
                .setConstraints(constraints)
                .build()
            manager.enqueueUniquePeriodicWork(
                UNIQUE_WORK_NAME,
                ExistingPeriodicWorkPolicy.UPDATE,
                request
            )
        }
    }
}
