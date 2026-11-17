package com.example.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "watchlist")
data class WatchlistEntity(
    @PrimaryKey val symbol: String,
    val code: String,
    val name: String,
    val market: String,
    val sector: String = "A股自选",
    val addedAt: Long = System.currentTimeMillis(),
)

@Entity(tableName = "holdings")
data class HoldingEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val symbol: String,
    val code: String,
    val name: String,
    val shares: Int,
    val costPrice: Double,
    val targetTakeProfit: Double? = null,
    val targetStopLoss: Double? = null,
    val notes: String = "",
    val updatedAt: Long = System.currentTimeMillis(),
)

@Entity(tableName = "alerts")
data class AlertRuleEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val symbol: String,
    val code: String,
    val name: String,
    val alertType: String,
    val thresholdValue: Double,
    val isEnabled: Boolean = true,
    val triggerOnce: Boolean = true,
    val cooldownMinutes: Int = 30,
    val lastTriggeredAt: Long = 0L,
    val createdAt: Long = System.currentTimeMillis(),
)

@Entity(tableName = "alert_logs")
data class AlertLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val alertId: Long,
    val symbol: String,
    val name: String,
    val alertType: String,
    val triggerPrice: Double,
    val message: String,
    val triggeredAt: Long = System.currentTimeMillis(),
)
