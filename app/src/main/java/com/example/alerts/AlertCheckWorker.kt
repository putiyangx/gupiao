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
import com.example.data.repository.MarketDataRepository
import com.example.data.repository.PortfolioRepository
import com.example.domain.model.AShareTradingSessionHelper
import kotlinx.coroutines.flow.first
import java.util.concurrent.TimeUnit

class AlertCheckWorker(
    appContext: Context,
    workerParams: WorkerParameters,
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result {
        val prefs = SettingsDataStore(applicationContext).preferencesFlow.first()
        if (!prefs.backgroundPushEnabled) return Result.success()
        if (prefs.tradingHoursOnlyAlerts && !AShareTradingSessionHelper.isTradingSession()) {
            return Result.success()
        }

        val db = AppDatabase.getInstance(applicationContext)
        val portfolioRepository = PortfolioRepository(db.stockDao())
        val enabledAlerts = portfolioRepository.getEnabledAlertsOnce()
        if (enabledAlerts.isEmpty()) return Result.success()

        val marketRepository = MarketDataRepository()
        val symbols = enabledAlerts.map { it.symbol }.distinct()
        val quotesResult = marketRepository.fetchBatchQuotes(symbols)
        val quotes = quotesResult.getOrElse { return Result.retry() }

        val engine = AlertEvaluatorEngine(
            context = applicationContext,
            portfolioRepository = portfolioRepository,
            marketDataRepository = marketRepository
        )
        engine.evaluate(
            quotes = quotes,
            fetchMissingTechnicals = true,
            tradingHoursOnly = prefs.tradingHoursOnlyAlerts
        )
        return Result.success()
    }

    companion object {
        private const val UNIQUE_WORK_NAME = "a_share_background_alert_monitor"

        fun scheduleOrUpdate(context: Context, enabled: Boolean) {
            val manager = WorkManager.getInstance(context.applicationContext)
            if (!enabled) {
                manager.cancelUniqueWork(UNIQUE_WORK_NAME)
                return
            }
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()
            val request = PeriodicWorkRequestBuilder<AlertCheckWorker>(
                15, TimeUnit.MINUTES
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
