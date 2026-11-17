package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface StockDao {
    // Watchlist
    @Query("SELECT * FROM watchlist ORDER BY addedAt DESC")
    fun observeWatchlist(): Flow<List<WatchlistEntity>>

    @Query("SELECT * FROM watchlist ORDER BY addedAt DESC")
    suspend fun getWatchlistOnce(): List<WatchlistEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertWatchlist(item: WatchlistEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertWatchlistAll(items: List<WatchlistEntity>)

    @Query("DELETE FROM watchlist WHERE symbol = :symbol")
    suspend fun deleteFromWatchlist(symbol: String)

    // Holdings
    @Query("SELECT * FROM holdings ORDER BY updatedAt DESC")
    fun observeHoldings(): Flow<List<HoldingEntity>>

    @Query("SELECT * FROM holdings ORDER BY updatedAt DESC")
    suspend fun getHoldingsOnce(): List<HoldingEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertHolding(item: HoldingEntity): Long

    @Query("DELETE FROM holdings WHERE id = :id")
    suspend fun deleteHoldingById(id: Long)

    // Alerts
    @Query("SELECT * FROM alerts ORDER BY createdAt DESC")
    fun observeAlerts(): Flow<List<AlertRuleEntity>>

    @Query("SELECT * FROM alerts WHERE isEnabled = 1")
    suspend fun getEnabledAlertsOnce(): List<AlertRuleEntity>

    @Query("SELECT * FROM alerts WHERE symbol = :symbol AND alertType = :alertType LIMIT 1")
    suspend fun findAlertBySymbolAndType(symbol: String, alertType: String): AlertRuleEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAlert(alert: AlertRuleEntity): Long

    @Update
    suspend fun updateAlert(alert: AlertRuleEntity)

    @Query("UPDATE alerts SET isEnabled = :enabled WHERE id = :id")
    suspend fun setAlertEnabled(id: Long, enabled: Boolean)

    @Query("UPDATE alerts SET lastTriggeredAt = :triggeredAt WHERE id = :id")
    suspend fun updateAlertTriggeredAt(id: Long, triggeredAt: Long)

    @Query("DELETE FROM alerts WHERE id = :id")
    suspend fun deleteAlertById(id: Long)

    // Alert Logs
    @Query("SELECT * FROM alert_logs ORDER BY triggeredAt DESC LIMIT 100")
    fun observeAlertLogs(): Flow<List<AlertLogEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAlertLog(log: AlertLogEntity)

    @Query("DELETE FROM alert_logs")
    suspend fun clearAlertLogs()
}
