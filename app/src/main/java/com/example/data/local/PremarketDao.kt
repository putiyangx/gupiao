package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

@Dao
interface PremarketDao {

    // Holding Briefing Tags (industry + macro themes, keyed by normalized symbol)
    @Query("SELECT * FROM holding_briefing_tags")
    fun observeHoldingTags(): Flow<List<HoldingBriefingTagEntity>>

    @Query("SELECT * FROM holding_briefing_tags")
    suspend fun getHoldingTagsOnce(): List<HoldingBriefingTagEntity>

    @Query("SELECT * FROM holding_briefing_tags WHERE symbol = :symbol LIMIT 1")
    suspend fun getHoldingTagBySymbol(symbol: String): HoldingBriefingTagEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertHoldingTag(tag: HoldingBriefingTagEntity)

    // Eastmoney Industry Catalog Cache
    @Query("SELECT * FROM cached_industry_catalog ORDER BY name ASC")
    fun observeIndustryCatalog(): Flow<List<CachedIndustryEntity>>

    @Query("SELECT * FROM cached_industry_catalog ORDER BY name ASC")
    suspend fun getIndustryCatalogOnce(): List<CachedIndustryEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertIndustries(items: List<CachedIndustryEntity>)

    @Query("DELETE FROM cached_industry_catalog")
    suspend fun clearIndustryCatalog()

    @Transaction
    suspend fun replaceIndustryCatalog(items: List<CachedIndustryEntity>) {
        if (items.isEmpty()) return
        clearIndustryCatalog()
        insertIndustries(items)
    }

    // Series Snapshots (A-share index, stocks, industries, overseas, US10Y)
    @Query("SELECT * FROM cached_series_snapshot")
    suspend fun getAllSeriesSnapshotsOnce(): List<CachedSeriesSnapshotEntity>

    @Query("SELECT * FROM cached_series_snapshot WHERE seriesKey = :seriesKey LIMIT 1")
    suspend fun getSeriesSnapshot(seriesKey: String): CachedSeriesSnapshotEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSeriesSnapshot(snapshot: CachedSeriesSnapshotEntity)

    // Persisted Briefing Events (deduplicated by primary key dedupeKey)
    @Query("SELECT * FROM briefing_events ORDER BY publishedAtMillis DESC")
    fun observeBriefingEvents(): Flow<List<BriefingEventEntity>>

    @Query("SELECT * FROM briefing_events ORDER BY publishedAtMillis DESC")
    suspend fun getBriefingEventsOnce(): List<BriefingEventEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertBriefingEvents(events: List<BriefingEventEntity>)

    @Query("DELETE FROM briefing_events WHERE dedupeKey = :dedupeKey AND isManual = 1")
    suspend fun deleteManualEvent(dedupeKey: String)

    // Source Status Tracking (preserving lastSuccessAtMillis on failures)
    @Query("SELECT * FROM briefing_source_status")
    suspend fun getAllSourceStatusesOnce(): List<BriefingSourceStatusEntity>

    @Query("SELECT * FROM briefing_source_status WHERE sourceKey = :sourceKey LIMIT 1")
    suspend fun getSourceStatus(sourceKey: String): BriefingSourceStatusEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSourceStatus(status: BriefingSourceStatusEntity)

    // Notification Dedupe & Daily Receipt (Atomic Guard)
    @Query("SELECT * FROM briefing_notification_receipts WHERE beijingDate = :beijingDate LIMIT 1")
    suspend fun getReceiptForDate(beijingDate: String): BriefingNotificationReceiptEntity?

    @Query("SELECT dedupeKey FROM notified_briefing_events")
    suspend fun getAllNotifiedEventKeys(): List<String>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertReceipt(receipt: BriefingNotificationReceiptEntity): Long

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertNotifiedEvents(items: List<NotifiedBriefingEventEntity>)

    @Transaction
    suspend fun tryClaimDailyNotification(
        beijingDate: String,
        candidateEventKeys: List<String>,
        summaryText: String,
        nowMillis: Long,
    ): List<String> {
        if (candidateEventKeys.isEmpty()) return emptyList()
        if (getReceiptForDate(beijingDate) != null) return emptyList()

        val alreadyNotified = getAllNotifiedEventKeys().toHashSet()
        val freshKeys = candidateEventKeys.distinct().filter { it !in alreadyNotified }
        if (freshKeys.isEmpty()) return emptyList()

        val rowId = insertReceipt(
            BriefingNotificationReceiptEntity(
                beijingDate = beijingDate,
                sentAtMillis = nowMillis,
                eventKeysCsv = freshKeys.joinToString(","),
                summaryText = summaryText
            )
        )
        if (rowId <= 0L) return emptyList()

        insertNotifiedEvents(
            freshKeys.map { key ->
                NotifiedBriefingEventEntity(
                    dedupeKey = key,
                    notifiedAtMillis = nowMillis
                )
            }
        )
        return freshKeys
    }
}
