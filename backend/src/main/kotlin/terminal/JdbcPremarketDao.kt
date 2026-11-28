package terminal

import com.example.data.local.BriefingEventEntity
import com.example.data.local.BriefingNotificationReceiptEntity
import com.example.data.local.BriefingSourceStatusEntity
import com.example.data.local.CachedIndustryEntity
import com.example.data.local.CachedSeriesSnapshotEntity
import com.example.data.local.HoldingBriefingTagEntity
import com.example.data.local.NotifiedBriefingEventEntity
import com.example.data.local.PremarketDao
import com.example.domain.premarket.MacroTheme
import kotlinx.coroutines.flow.flow
import java.sql.Connection

internal class JdbcPremarketDao(private val store: Store) : PremarketDao {
    init {
        store.write { it.execute(
            """CREATE TABLE IF NOT EXISTS briefing_records(
                kind TEXT NOT NULL, recordKey TEXT NOT NULL, payload TEXT NOT NULL,
                PRIMARY KEY(kind, recordKey))"""
        ) }
    }

    private inline fun <reified T> Connection.one(kind: String, key: String): T? =
        query("SELECT payload FROM briefing_records WHERE kind=? AND recordKey=?", kind, key) {
            gson.fromJson(it.getString(1), T::class.java)
        }.singleOrNull()

    private inline fun <reified T> all(kind: String): List<T> = store.read { c ->
        c.query("SELECT payload FROM briefing_records WHERE kind=? ORDER BY recordKey", kind) {
            gson.fromJson(it.getString(1), T::class.java)
        }
    }

    private fun Connection.save(kind: String, key: String, value: Any) {
        execute("INSERT OR REPLACE INTO briefing_records VALUES(?,?,?)", kind, key, gson.toJson(value))
    }

    private fun Connection.remove(kind: String, key: String) {
        execute("DELETE FROM briefing_records WHERE kind=? AND recordKey=?", kind, key)
    }

    override fun observeHoldingTags() = flow { emit(getHoldingTagsOnce()) }
    override suspend fun getHoldingTagsOnce(): List<HoldingBriefingTagEntity> = all("tag")
    override suspend fun getHoldingTagBySymbol(symbol: String): HoldingBriefingTagEntity? =
        store.read { it.one("tag", symbol) }

    override suspend fun upsertHoldingTag(tag: HoldingBriefingTagEntity) {
        store.write { it.save("tag", tag.symbol, tag) }
    }

    private fun updateTag(symbol: String, update: (HoldingBriefingTagEntity) -> HoldingBriefingTagEntity) {
        store.write { c ->
            val tag = c.one<HoldingBriefingTagEntity>("tag", symbol) ?: HoldingBriefingTagEntity(symbol)
            c.save("tag", symbol, update(tag))
        }
    }

    override suspend fun updatePrimaryIndustryAtomic(
        symbol: String, bkCode: String?, industryName: String?, nowMillis: Long,
    ) = updateTag(symbol) { tag ->
        val code = bkCode?.trim()?.takeIf(String::isNotEmpty)
        tag.copy(
            industryBkCode = code,
            industryName = industryName?.trim()?.takeIf { code != null && it.isNotEmpty() },
            updatedAt = nowMillis,
        )
    }

    override suspend fun toggleThemeAtomic(symbol: String, theme: MacroTheme, nowMillis: Long) =
        updateTag(symbol) { tag ->
            val themes = MacroTheme.parseCsv(tag.themesCsv)
            val updated = if (theme in themes) themes - theme else themes + theme
            tag.copy(themesCsv = MacroTheme.toCsv(updated), updatedAt = nowMillis)
        }

    override suspend fun setThemesAtomic(symbol: String, themes: Set<MacroTheme>, nowMillis: Long) =
        updateTag(symbol) { it.copy(themesCsv = MacroTheme.toCsv(themes), updatedAt = nowMillis) }

    override fun observeIndustryCatalog() = flow { emit(getIndustryCatalogOnce()) }
    override suspend fun getIndustryCatalogOnce(): List<CachedIndustryEntity> =
        all<CachedIndustryEntity>("industry").sortedBy { it.name }

    override suspend fun insertIndustries(items: List<CachedIndustryEntity>) {
        store.write { c -> items.forEach { c.save("industry", it.bkCode, it) } }
    }

    override suspend fun clearIndustryCatalog() {
        store.write { it.execute("DELETE FROM briefing_records WHERE kind='industry'") }
    }

    override suspend fun replaceIndustryCatalog(items: List<CachedIndustryEntity>) {
        if (items.isEmpty()) return
        store.write { c ->
            c.execute("DELETE FROM briefing_records WHERE kind='industry'")
            items.forEach { c.save("industry", it.bkCode, it) }
        }
    }

    override suspend fun getAllSeriesSnapshotsOnce(): List<CachedSeriesSnapshotEntity> = all("series")
    override suspend fun getSeriesSnapshot(seriesKey: String): CachedSeriesSnapshotEntity? =
        store.read { it.one("series", seriesKey) }

    override suspend fun upsertSeriesSnapshot(snapshot: CachedSeriesSnapshotEntity) {
        store.write { it.save("series", snapshot.seriesKey, snapshot) }
    }

    override fun observeBriefingEvents() = flow { emit(getBriefingEventsOnce()) }
    override suspend fun getBriefingEventsOnce(): List<BriefingEventEntity> =
        all<BriefingEventEntity>("event").sortedByDescending { it.publishedAtMillis }

    override suspend fun upsertBriefingEvents(events: List<BriefingEventEntity>) {
        store.write { c -> events.forEach { c.save("event", it.dedupeKey, it) } }
    }

    override suspend fun deleteManualEvent(dedupeKey: String) {
        store.write { c ->
            if (c.one<BriefingEventEntity>("event", dedupeKey)?.isManual == true) c.remove("event", dedupeKey)
        }
    }

    override suspend fun replaceManualEvent(dedupeKey: String, replacement: BriefingEventEntity) {
        store.write { c ->
            if (c.one<BriefingEventEntity>("event", dedupeKey)?.isManual != true) throw Missing("手动事件不存在")
            if (dedupeKey != replacement.dedupeKey && c.one<BriefingEventEntity>("event", replacement.dedupeKey) != null) {
                throw Conflict("同名手动事件已存在")
            }
            c.save("event", replacement.dedupeKey, replacement)
            if (dedupeKey != replacement.dedupeKey) c.remove("event", dedupeKey)
        }
    }

    override suspend fun getAllSourceStatusesOnce(): List<BriefingSourceStatusEntity> = all("source")
    override suspend fun getSourceStatus(sourceKey: String): BriefingSourceStatusEntity? =
        store.read { it.one("source", sourceKey) }

    override suspend fun upsertSourceStatus(status: BriefingSourceStatusEntity) {
        store.write { it.save("source", status.sourceKey, status) }
    }

    override suspend fun getReceiptForDate(beijingDate: String): BriefingNotificationReceiptEntity? =
        store.read { it.one("receipt", beijingDate) }

    override suspend fun getAllNotifiedEventKeys(): List<String> =
        all<NotifiedBriefingEventEntity>("notified").map { it.dedupeKey }

    override suspend fun insertReceipt(receipt: BriefingNotificationReceiptEntity): Long =
        store.write { c ->
            c.execute("INSERT OR IGNORE INTO briefing_records VALUES('receipt',?,?)",
                receipt.beijingDate, gson.toJson(receipt)).toLong()
        }

    override suspend fun insertNotifiedEvents(items: List<NotifiedBriefingEventEntity>) {
        store.write { c ->
            items.forEach {
                c.execute("INSERT OR IGNORE INTO briefing_records VALUES('notified',?,?)", it.dedupeKey, gson.toJson(it))
            }
        }
    }

    override suspend fun tryClaimDailyNotification(
        beijingDate: String, candidateEventKeys: List<String>, summaryText: String, nowMillis: Long,
    ): List<String> = store.write { c ->
        if (c.one<BriefingNotificationReceiptEntity>("receipt", beijingDate) != null) return@write emptyList()
        val keys = candidateEventKeys.distinct().filter { c.one<NotifiedBriefingEventEntity>("notified", it) == null }
        if (keys.isEmpty()) return@write emptyList()

        c.save("receipt", beijingDate, BriefingNotificationReceiptEntity(beijingDate, nowMillis, keys.joinToString(","), summaryText))
        keys.forEach { c.save("notified", it, NotifiedBriefingEventEntity(it, nowMillis)) }
        store.addMessage(c, "briefing:$beijingDate", "BRIEFING", "A股盘前风险简报 · $beijingDate", summaryText, null, nowMillis)
        keys
    }

    override suspend fun deleteReceiptForClaim(beijingDate: String, claimTimestampMillis: Long) {
        store.write { it.removeReceiptForClaim(beijingDate, claimTimestampMillis) }
    }

    override suspend fun deleteNotifiedEventsForClaim(claimedKeys: List<String>, claimTimestampMillis: Long) {
        store.write { it.removeKeysForClaim(claimedKeys, claimTimestampMillis) }
    }

    override suspend fun rollbackFailedNotificationClaim(
        beijingDate: String, claimedKeys: List<String>, claimTimestampMillis: Long,
    ) {
        store.write { c ->
            c.removeReceiptForClaim(beijingDate, claimTimestampMillis)
            c.removeKeysForClaim(claimedKeys, claimTimestampMillis)
        }
    }

    private fun Connection.removeReceiptForClaim(beijingDate: String, claimTimestampMillis: Long) {
        if (one<BriefingNotificationReceiptEntity>("receipt", beijingDate)?.sentAtMillis == claimTimestampMillis) {
            remove("receipt", beijingDate)
            execute("DELETE FROM messages WHERE eventKey=? AND createdAt=?", "briefing:$beijingDate", claimTimestampMillis)
        }
    }

    private fun Connection.removeKeysForClaim(claimedKeys: List<String>, claimTimestampMillis: Long) {
        claimedKeys.forEach { key ->
            if (one<NotifiedBriefingEventEntity>("notified", key)?.notifiedAtMillis == claimTimestampMillis) {
                remove("notified", key)
            }
        }
    }
}
