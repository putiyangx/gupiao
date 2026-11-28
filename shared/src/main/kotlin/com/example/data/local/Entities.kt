package com.example.data.local

import androidx.room.Entity
import androidx.room.Index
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

@Entity(tableName = "holding_briefing_tags")
data class HoldingBriefingTagEntity(
    @PrimaryKey val symbol: String,
    val industryBkCode: String? = null,
    val industryName: String? = null,
    val themesCsv: String = "",
    val updatedAt: Long = System.currentTimeMillis(),
)

@Entity(tableName = "cached_industry_catalog")
data class CachedIndustryEntity(
    @PrimaryKey val bkCode: String,
    val name: String,
    val updatedAt: Long = System.currentTimeMillis(),
)

@Entity(tableName = "cached_series_snapshot")
data class CachedSeriesSnapshotEntity(
    @PrimaryKey val seriesKey: String,
    val displayName: String,
    val sourceLabel: String,
    val observationDate: String,
    val prevObservationDate: String? = null,
    val latestValue: Double? = null,
    val prevValue: Double? = null,
    val changeValue: Double? = null,
    val unitLabel: String,
    val payloadJson: String,
    val fetchedAt: Long = System.currentTimeMillis(),
)

@Entity(
    tableName = "briefing_events",
    indices = [
        Index(value = ["publishedAtMillis"]),
        Index(value = ["sourceKey"])
    ]
)
data class BriefingEventEntity(
    @PrimaryKey val dedupeKey: String,
    val sourceKey: String,
    val sourceLabel: String,
    val categoryLabel: String,
    val title: String,
    val publishedDate: String,
    val publishedAtMillis: Long,
    val publishedDisplay: String,
    val docTypeLabel: String? = null,
    val canonicalUrl: String,
    val themesCsv: String,
    val isManual: Boolean = false,
    val fetchedAt: Long = System.currentTimeMillis(),
)

@Entity(tableName = "notified_briefing_events")
data class NotifiedBriefingEventEntity(
    @PrimaryKey val dedupeKey: String,
    val notifiedAtMillis: Long,
)

@Entity(tableName = "briefing_notification_receipts")
data class BriefingNotificationReceiptEntity(
    @PrimaryKey val beijingDate: String,
    val sentAtMillis: Long,
    val eventKeysCsv: String,
    val summaryText: String,
)

@Entity(tableName = "briefing_source_status")
data class BriefingSourceStatusEntity(
    @PrimaryKey val sourceKey: String,
    val displayName: String,
    val lastSuccessAtMillis: Long? = null,
    val lastAttemptAtMillis: Long,
    val lastErrorMessage: String? = null,
    val usedCachedFallback: Boolean = false,
)
