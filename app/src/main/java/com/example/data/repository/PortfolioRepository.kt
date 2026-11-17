package com.example.data.repository

import com.example.data.local.AlertLogEntity
import com.example.data.local.AlertRuleEntity
import com.example.data.local.HoldingEntity
import com.example.data.local.StockDao
import com.example.data.local.WatchlistEntity
import com.example.domain.model.AShareMarket
import com.example.domain.model.AlertType
import kotlinx.coroutines.flow.Flow

class PortfolioRepository(private val dao: StockDao) {

    val watchlistFlow: Flow<List<WatchlistEntity>> = dao.observeWatchlist()
    val holdingsFlow: Flow<List<HoldingEntity>> = dao.observeHoldings()
    val alertsFlow: Flow<List<AlertRuleEntity>> = dao.observeAlerts()
    val alertLogsFlow: Flow<List<AlertLogEntity>> = dao.observeAlertLogs()

    suspend fun getWatchlistOnce(): List<WatchlistEntity> = dao.getWatchlistOnce()

    suspend fun getHoldingsOnce(): List<HoldingEntity> = dao.getHoldingsOnce()

    suspend fun getEnabledAlertsOnce(): List<AlertRuleEntity> = dao.getEnabledAlertsOnce()

    suspend fun addToWatchlist(
        symbol: String,
        code: String,
        name: String,
        sector: String = "A股自选",
    ) {
        val market = AShareMarket.fromCode(code).name
        dao.upsertWatchlist(
            WatchlistEntity(
                symbol = AShareMarket.toSymbol(symbol),
                code = code,
                name = name,
                market = market,
                sector = sector,
                addedAt = System.currentTimeMillis()
            )
        )
    }

    suspend fun removeFromWatchlist(symbol: String) {
        dao.deleteFromWatchlist(AShareMarket.toSymbol(symbol))
    }

    suspend fun saveHolding(
        id: Long = 0L,
        symbol: String,
        code: String,
        name: String,
        shares: Int,
        costPrice: Double,
        targetTakeProfit: Double?,
        targetStopLoss: Double?,
        notes: String = "",
    ): Long {
        return dao.upsertHolding(
            HoldingEntity(
                id = id,
                symbol = AShareMarket.toSymbol(symbol),
                code = code,
                name = name,
                shares = shares,
                costPrice = costPrice,
                targetTakeProfit = targetTakeProfit,
                targetStopLoss = targetStopLoss,
                notes = notes,
                updatedAt = System.currentTimeMillis()
            )
        )
    }

    suspend fun deleteHolding(id: Long) {
        dao.deleteHoldingById(id)
    }

    suspend fun saveAlertRule(
        id: Long = 0L,
        symbol: String,
        code: String,
        name: String,
        alertType: AlertType,
        thresholdValue: Double,
        triggerOnce: Boolean = true,
        cooldownMinutes: Int = 30,
    ): Long {
        return dao.upsertAlert(
            AlertRuleEntity(
                id = id,
                symbol = AShareMarket.toSymbol(symbol),
                code = code,
                name = name,
                alertType = alertType.name,
                thresholdValue = thresholdValue,
                isEnabled = true,
                triggerOnce = triggerOnce,
                cooldownMinutes = cooldownMinutes,
                lastTriggeredAt = 0L,
                createdAt = System.currentTimeMillis()
            )
        )
    }

    suspend fun upsertAlertBySymbolAndType(
        symbol: String,
        code: String,
        name: String,
        alertType: AlertType,
        thresholdValue: Double,
        triggerOnce: Boolean = true,
    ): Long {
        val cleanSym = AShareMarket.toSymbol(symbol)
        val existing = dao.findAlertBySymbolAndType(cleanSym, alertType.name)
        return dao.upsertAlert(
            AlertRuleEntity(
                id = existing?.id ?: 0L,
                symbol = cleanSym,
                code = code,
                name = name,
                alertType = alertType.name,
                thresholdValue = thresholdValue,
                isEnabled = true,
                triggerOnce = triggerOnce,
                cooldownMinutes = existing?.cooldownMinutes ?: 30,
                lastTriggeredAt = 0L,
                createdAt = System.currentTimeMillis()
            )
        )
    }

    suspend fun toggleAlertEnabled(id: Long, enabled: Boolean) {
        dao.setAlertEnabled(id, enabled)
    }

    suspend fun deleteAlert(id: Long) {
        dao.deleteAlertById(id)
    }

    suspend fun recordAlertTrigger(
        alertId: Long,
        symbol: String,
        name: String,
        alertType: AlertType,
        triggerPrice: Double,
        message: String,
        triggeredAt: Long = System.currentTimeMillis(),
    ) {
        if (alertId > 0L) {
            dao.updateAlertTriggeredAt(alertId, triggeredAt)
        }
        dao.insertAlertLog(
            AlertLogEntity(
                alertId = alertId,
                symbol = symbol,
                name = name,
                alertType = alertType.name,
                triggerPrice = triggerPrice,
                message = message,
                triggeredAt = triggeredAt
            )
        )
    }

    suspend fun clearAlertLogs() {
        dao.clearAlertLogs()
    }
}
