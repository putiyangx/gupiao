package com.example

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.AppDatabase
import com.example.data.local.HoldingEntity
import com.example.data.local.SettingsDataStore
import com.example.data.remote.PremarketDataSource
import com.example.data.repository.BriefingNotificationResult
import com.example.data.repository.PremarketBriefingRepository
import com.example.domain.model.KlineBar
import com.example.domain.premarket.BriefingEventSource
import com.example.domain.premarket.DataFreshnessStatus
import com.example.domain.premarket.IndustryCatalogItem
import com.example.domain.premarket.MacroTheme
import com.example.domain.premarket.OverseasSeriesId
import com.example.domain.premarket.ParsedBriefingEvent
import com.example.domain.premarket.TreasuryYieldPoint
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Calendar
import java.util.TimeZone

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PremarketRepositoryAndMigrationTest {

    private lateinit var context: Context
    private val openDbs = mutableListOf<AppDatabase>()

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
    }

    @After
    fun tearDown() {
        openDbs.forEach { runCatching { it.close() } }
        openDbs.clear()
    }

    private fun createInMemoryDb(): AppDatabase {
        return Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
            .also { openDbs.add(it) }
    }

    private fun epochAt(
        zoneId: String,
        year: Int,
        month: Int,
        day: Int,
        hour: Int,
        minute: Int,
    ): Long {
        val cal = Calendar.getInstance(TimeZone.getTimeZone(zoneId)).apply {
            clear()
            set(Calendar.YEAR, year)
            set(Calendar.MONTH, month - 1)
            set(Calendar.DAY_OF_MONTH, day)
            set(Calendar.HOUR_OF_DAY, hour)
            set(Calendar.MINUTE, minute)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        return cal.timeInMillis
    }

    private fun bar(date: String, close: Double): KlineBar = KlineBar(
        date = date,
        open = close,
        close = close,
        high = close,
        low = close,
        volume = 1000.0,
        turnover = 10000.0,
        changePct = 0.0
    )

    private class FakePremarketDataSource : PremarketDataSource {
        var throwAll: Boolean = false
        var failBenchmark: Boolean = false
        var catalog: List<IndustryCatalogItem> = listOf(
            IndustryCatalogItem("BK0477", "酿酒行业"),
            IndustryCatalogItem("BK0475", "半导体")
        )
        var klinesBySecid: MutableMap<String, List<KlineBar>> = mutableMapOf()
        var stockKlinesBySymbol: MutableMap<String, List<KlineBar>> = mutableMapOf()
        var treasuryByMonth: MutableMap<Pair<Int, Int>, List<TreasuryYieldPoint>> = mutableMapOf()
        val treasuryRequestedMonths = mutableListOf<Pair<Int, Int>>()
        var nvidiaEvents: List<ParsedBriefingEvent> = emptyList()
        var bisEvents: List<ParsedBriefingEvent> = emptyList()
        var fedEvents: List<ParsedBriefingEvent> = emptyList()
        var eiaEvents: List<ParsedBriefingEvent> = emptyList()

        override suspend fun fetchEastmoneyIndustryCatalog(): List<IndustryCatalogItem> {
            if (throwAll) throw IllegalStateException("catalog down")
            return catalog
        }

        override suspend fun fetchDirectDailyKline(secid: String, count: Int): List<KlineBar> {
            if (throwAll || (failBenchmark && secid == "1.000001")) {
                throw IllegalStateException("kline down: $secid")
            }
            return klinesBySecid[secid].orEmpty()
        }

        override suspend fun fetchStockForwardDailyKline(symbol: String, count: Int): List<KlineBar> {
            if (throwAll) throw IllegalStateException("stock kline down: $symbol")
            return stockKlinesBySymbol[symbol].orEmpty()
        }

        override suspend fun fetchTreasuryYieldCurve(year: Int, month: Int): List<TreasuryYieldPoint> {
            treasuryRequestedMonths.add(year to month)
            if (throwAll) throw IllegalStateException("treasury down")
            return treasuryByMonth[year to month].orEmpty()
        }

        override suspend fun fetchNvidiaExecutiveEvents(): List<ParsedBriefingEvent> {
            if (throwAll) throw IllegalStateException("nv rss down")
            return nvidiaEvents
        }

        override suspend fun fetchBisComputingEvents(): List<ParsedBriefingEvent> {
            if (throwAll) throw IllegalStateException("bis json down")
            return bisEvents
        }

        override suspend fun fetchFedFomcEvents(): List<ParsedBriefingEvent> {
            if (throwAll) throw IllegalStateException("fed rss down")
            return fedEvents
        }

        override suspend fun fetchEiaEnergyEvents(): List<ParsedBriefingEvent> {
            if (throwAll) throw IllegalStateException("eia rss down")
            return eiaEvents
        }
    }

    @Test
    fun migrationV2ToV3_preservesExistingTablesAndSupportsPremarketTables() = runTest {
        val dbName = "test_v2_to_v3_migration.db"
        context.deleteDatabase(dbName)

        val v2Helper = object : SQLiteOpenHelper(context, dbName, null, 2) {
            override fun onCreate(db: SQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS watchlist (
                        symbol TEXT NOT NULL PRIMARY KEY,
                        code TEXT NOT NULL,
                        name TEXT NOT NULL,
                        market TEXT NOT NULL,
                        sector TEXT NOT NULL,
                        addedAt INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS holdings (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        symbol TEXT NOT NULL,
                        code TEXT NOT NULL,
                        name TEXT NOT NULL,
                        shares INTEGER NOT NULL,
                        costPrice REAL NOT NULL,
                        targetTakeProfit REAL,
                        targetStopLoss REAL,
                        notes TEXT NOT NULL,
                        updatedAt INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS alerts (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        symbol TEXT NOT NULL,
                        code TEXT NOT NULL,
                        name TEXT NOT NULL,
                        alertType TEXT NOT NULL,
                        thresholdValue REAL NOT NULL,
                        isEnabled INTEGER NOT NULL,
                        triggerOnce INTEGER NOT NULL DEFAULT 1,
                        cooldownMinutes INTEGER NOT NULL,
                        lastTriggeredAt INTEGER NOT NULL,
                        createdAt INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS alert_logs (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        alertId INTEGER NOT NULL,
                        symbol TEXT NOT NULL,
                        name TEXT NOT NULL,
                        alertType TEXT NOT NULL,
                        triggerPrice REAL NOT NULL,
                        message TEXT NOT NULL,
                        triggeredAt INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
            }

            override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
        }

        v2Helper.writableDatabase.use { sqlDb ->
            sqlDb.execSQL(
                "INSERT INTO watchlist VALUES ('sh600519','600519','贵州茅台','SH','白酒',1000)"
            )
            sqlDb.execSQL(
                "INSERT INTO holdings (symbol,code,name,shares,costPrice,targetTakeProfit,targetStopLoss,notes,updatedAt) " +
                    "VALUES ('sh600519','600519','贵州茅台',100,1500.0,1700.0,1400.0,'lot1',2000)"
            )
            sqlDb.execSQL(
                "INSERT INTO holdings (symbol,code,name,shares,costPrice,targetTakeProfit,targetStopLoss,notes,updatedAt) " +
                    "VALUES ('sh600519','600519','贵州茅台',200,1520.0,NULL,NULL,'lot2',3000)"
            )
            sqlDb.execSQL(
                "INSERT INTO alerts (symbol,code,name,alertType,thresholdValue,isEnabled,triggerOnce,cooldownMinutes,lastTriggeredAt,createdAt) " +
                    "VALUES ('sh600519','600519','贵州茅台','PRICE_ABOVE',1680.0,1,1,30,0,4000)"
            )
            sqlDb.execSQL(
                "INSERT INTO alert_logs (alertId,symbol,name,alertType,triggerPrice,message,triggeredAt) " +
                    "VALUES (1,'sh600519','贵州茅台','PRICE_ABOVE',1681.0,'old log',5000)"
            )
        }
        v2Helper.close()

        val migratedDb = Room.databaseBuilder(context, AppDatabase::class.java, dbName)
            .addMigrations(AppDatabase.MIGRATION_1_2, AppDatabase.MIGRATION_2_3)
            .allowMainThreadQueries()
            .build()
            .also { openDbs.add(it) }

        val stockDao = migratedDb.stockDao()
        val premarketDao = migratedDb.premarketDao()

        assertEquals(1, stockDao.getWatchlistOnce().size)
        assertEquals(2, stockDao.getHoldingsOnce().size)
        assertEquals(300, stockDao.getHoldingsOnce().sumOf { it.shares })
        assertEquals(1, stockDao.getEnabledAlertsOnce().size)
        assertEquals(1, stockDao.observeAlertLogs().first().size)

        val repo = PremarketBriefingRepository(stockDao, premarketDao, FakePremarketDataSource())
        repo.setHoldingThemes("sh600519", setOf(MacroTheme.CHIP_COMPUTE))
        val tag = premarketDao.getHoldingTagBySymbol("sh600519")
        assertNotNull(tag)
        assertNull(tag!!.industryBkCode)
        assertEquals("CHIP_COMPUTE", tag.themesCsv)

        migratedDb.close()
        openDbs.remove(migratedDb)
        context.deleteDatabase(dbName)
    }

    @Test
    fun settingsDataStore_premarketNotifyDefaultsFalseAndUpdates() = runTest {
        val store = SettingsDataStore(context)
        val initial = store.preferencesFlow.first()
        assertFalse(initial.premarketBriefingNotifyEnabled)

        store.setPremarketBriefingNotifyEnabled(true)
        assertTrue(store.preferencesFlow.first().premarketBriefingNotifyEnabled)

        store.setPremarketBriefingNotifyEnabled(false)
        assertFalse(store.preferencesFlow.first().premarketBriefingNotifyEnabled)
    }

    @Test
    fun holdingsDeduplication_noPrefilledIndustry_andIndustrySelectClear() = runTest {
        val db = createInMemoryDb()
        val stockDao = db.stockDao()
        val fakeRemote = FakePremarketDataSource()
        val repo = PremarketBriefingRepository(stockDao, db.premarketDao(), fakeRemote)

        stockDao.upsertHolding(HoldingEntity(symbol = "600519", code = "600519", name = "贵州茅台", shares = 100, costPrice = 1500.0))
        stockDao.upsertHolding(HoldingEntity(symbol = "sh600519", code = "600519", name = "贵州茅台", shares = 200, costPrice = 1510.0))
        stockDao.upsertHolding(HoldingEntity(symbol = "sz300750", code = "300750", name = "宁德时代", shares = 300, costPrice = 200.0))

        val dates = listOf("2026-11-09", "2026-11-10", "2026-11-11", "2026-11-12", "2026-11-13", "2026-11-16")
        fakeRemote.klinesBySecid["1.000001"] = dates.map { bar(it, 3300.0) }
        fakeRemote.stockKlinesBySymbol["sh600519"] = listOf(
            bar("2026-11-09", 100.0),
            bar("2026-11-10", 101.0),
            bar("2026-11-11", 102.0),
            bar("2026-11-12", 103.0),
            bar("2026-11-13", 104.0),
            bar("2026-11-16", 110.0) // +10%
        )
        fakeRemote.stockKlinesBySymbol["sz300750"] = dates.map { bar(it, 200.0) } // 0%
        fakeRemote.klinesBySecid["90.BK0477"] = listOf(
            bar("2026-11-09", 100.0),
            bar("2026-11-10", 100.5),
            bar("2026-11-11", 101.0),
            bar("2026-11-12", 101.5),
            bar("2026-11-13", 102.0),
            bar("2026-11-16", 103.0) // +3%
        )

        val now = epochAt("Asia/Shanghai", 2026, 11, 17, 8, 30)
        val firstSnap = repo.refreshBriefing(nowMillis = now).snapshot

        // Deduplicated from 3 lots to 2 unique symbols, with NO pre-filled industry
        assertEquals(2, firstSnap.holdingsCountDeduplicated)
        val catl = firstSnap.holdingComparisons.first { it.config.symbol == "sz300750" }
        val moutaiNoInd = firstSnap.holdingComparisons.first { it.config.symbol == "sh600519" }
        assertEquals(300, moutaiNoInd.config.totalShares)
        assertNull(moutaiNoInd.config.industryBkCode)
        assertNull(catl.config.industryBkCode)
        // Still computes aligned stock 5-day return when industry is unset
        assertEquals(10.0, moutaiNoInd.comparison.stockReturnPct!!, 0.001)
        assertNull(moutaiNoInd.comparison.industryReturnPct)
        assertNull(moutaiNoInd.comparison.excessPctPoints)

        // Manually pick primary industry for sh600519 -> shared across both lots
        repo.setHoldingPrimaryIndustry("600519", "BK0477", "酿酒行业", nowMillis = now)
        val secondSnap = repo.refreshBriefing(nowMillis = now).snapshot
        val moutaiWithInd = secondSnap.holdingComparisons.first { it.config.symbol == "sh600519" }
        assertEquals("BK0477", moutaiWithInd.config.industryBkCode)
        assertEquals("酿酒行业", moutaiWithInd.config.industryName)
        assertEquals(10.0, moutaiWithInd.comparison.stockReturnPct!!, 0.001)
        assertEquals(3.0, moutaiWithInd.comparison.industryReturnPct!!, 0.001)
        assertEquals(7.0, moutaiWithInd.comparison.excessPctPoints!!, 0.001)

        // Clear primary industry
        repo.setHoldingPrimaryIndustry("sh600519", null, null, nowMillis = now)
        val clearedSnap = repo.loadCachedSnapshot(nowMillis = now)
        assertNull(clearedSnap.holdingComparisons.first { it.config.symbol == "sh600519" }.config.industryBkCode)
    }

    @Test
    fun treasuryCrossMonthFallback_fetchesPreviousMonthAndComputesBasisPoints() = runTest {
        val db = createInMemoryDb()
        val fakeRemote = FakePremarketDataSource()
        fakeRemote.treasuryByMonth[2026 to 11] = listOf(TreasuryYieldPoint("2026-11-02", 4.22))
        fakeRemote.treasuryByMonth[2026 to 10] = listOf(
            TreasuryYieldPoint("2026-10-29", 4.10),
            TreasuryYieldPoint("2026-10-30", 4.12)
        )
        val repo = PremarketBriefingRepository(db.stockDao(), db.premarketDao(), fakeRemote)

        val earlyNovNy = epochAt("America/New_York", 2026, 11, 2, 18, 0)
        val snap = repo.refreshBriefing(nowMillis = earlyNovNy).snapshot

        assertTrue((2026 to 11) in fakeRemote.treasuryRequestedMonths)
        assertTrue((2026 to 10) in fakeRemote.treasuryRequestedMonths)
        assertEquals("2026-11-02", snap.treasuryYield.observationDate)
        assertEquals("2026-10-30", snap.treasuryYield.prevObservationDate)
        assertEquals(10, snap.treasuryYield.changeBps)
        assertEquals(DataFreshnessStatus.FRESH, snap.treasuryYield.freshnessStatus)
    }

    @Test
    fun partialFailure_preservesCachedSnapshotWithOldCacheFlag_andDeduplicatesEvents() = runTest {
        val db = createInMemoryDb()
        db.stockDao().upsertHolding(
            HoldingEntity(symbol = "sh688981", code = "688981", name = "中芯国际", shares = 500, costPrice = 80.0)
        )
        val fakeRemote = FakePremarketDataSource()
        val dates = listOf("2026-11-09", "2026-11-10", "2026-11-11", "2026-11-12", "2026-11-13", "2026-11-16")
        fakeRemote.klinesBySecid["1.000001"] = dates.map { bar(it, 3300.0) }
        fakeRemote.stockKlinesBySymbol["sh688981"] = dates.map { bar(it, 85.0) }
        fakeRemote.klinesBySecid[OverseasSeriesId.NVDA.secid] = listOf(bar("2026-11-13", 140.0), bar("2026-11-16", 147.0))
        fakeRemote.treasuryByMonth[2026 to 11] = listOf(
            TreasuryYieldPoint("2026-11-13", 4.12),
            TreasuryYieldPoint("2026-11-16", 4.22)
        )

        val now = epochAt("Asia/Shanghai", 2026, 11, 17, 8, 15)
        val event1 = ParsedBriefingEvent(
            dedupeKey = "FEDERAL_REGISTER_BIS:2026-24101",
            source = BriefingEventSource.FEDERAL_REGISTER_BIS,
            title = "BIS Advanced Computing Rule",
            publishedDate = "2026-11-16",
            publishedAtMillis = now - 3_600_000L,
            publishedDisplay = "2026-11-16",
            docTypeLabel = "published · Rule · 2026-11-16",
            canonicalUrl = "https://www.federalregister.gov/d/2026-24101",
            themes = setOf(MacroTheme.CHIP_COMPUTE)
        )
        fakeRemote.bisEvents = listOf(event1)

        val repo = PremarketBriefingRepository(db.stockDao(), db.premarketDao(), fakeRemote)
        repo.setHoldingThemes("sh688981", setOf(MacroTheme.CHIP_COMPUTE), nowMillis = now)

        val success1 = repo.refreshBriefing(nowMillis = now).snapshot
        assertEquals(1, success1.matchedBriefingItems.size)
        val nvda1 = success1.overseasSeries.first { it.seriesKey == OverseasSeriesId.NVDA.key }
        assertEquals(DataFreshnessStatus.FRESH, nvda1.freshnessStatus)

        // Repeat refresh with identical official event -> still 1 persisted event (deduplicated)
        repo.refreshBriefing(nowMillis = now + 60_000L)
        assertEquals(1, db.premarketDao().getBriefingEventsOnce().size)

        // Upstream outage on third refresh -> must keep cached snapshot marked CACHE_FALLBACK and preserve lastSuccessAtMillis
        fakeRemote.throwAll = true
        val fallbackSnap = repo.refreshBriefing(nowMillis = now + 120_000L).snapshot

        val nvdaFallback = fallbackSnap.overseasSeries.first { it.seriesKey == OverseasSeriesId.NVDA.key }
        assertEquals(DataFreshnessStatus.CACHE_FALLBACK, nvdaFallback.freshnessStatus)
        assertTrue(nvdaFallback.isFromCache)
        assertEquals("2026-11-16", nvdaFallback.observationDate)
        assertEquals(DataFreshnessStatus.CACHE_FALLBACK, fallbackSnap.treasuryYield.freshnessStatus)
        assertTrue(fallbackSnap.treasuryYield.isFromCache)
        assertEquals(1, fallbackSnap.matchedBriefingItems.size)

        val bisStatus = fallbackSnap.sourceStatuses.first { it.sourceKey == "event_FEDERAL_REGISTER_BIS" }
        assertEquals(now + 60_000L, bisStatus.lastSuccessAtMillis)
        assertNotNull(bisStatus.lastErrorMessage)
        assertTrue(bisStatus.usedCachedFallback)
    }

    @Test
    fun notificationGating_permissionOffPreservesQuota_maxOnePerDay_andExcludesManualOldUnmatched() = runTest {
        val db = createInMemoryDb()
        val stockDao = db.stockDao()
        val premarketDao = db.premarketDao()
        val repo = PremarketBriefingRepository(stockDao, premarketDao, FakePremarketDataSource())

        stockDao.upsertHolding(HoldingEntity(symbol = "sh688981", code = "688981", name = "中芯国际", shares = 200, costPrice = 80.0))
        repo.setHoldingThemes("sh688981", setOf(MacroTheme.CHIP_COMPUTE))

        val inWindowTime = epochAt("Asia/Shanghai", 2026, 11, 17, 8, 15)
        val outWindowTime = epochAt("Asia/Shanghai", 2026, 11, 17, 9, 35)
        val holdings = listOf(
            repo.loadCachedSnapshot(inWindowTime).holdingComparisons.first().config
        )

        // Add a manual event (display-only, must NEVER trigger notifications)
        val manualResult = repo.addManualEvent(
            title = "手动记录半导体会议",
            dateIso = "2026-11-17",
            httpsUrl = "https://example.com/note",
            themes = setOf(MacroTheme.CHIP_COMPUTE),
            nowMillis = inWindowTime
        )
        assertTrue(manualResult.isSuccess)
        val manualEvent = manualResult.getOrThrow()

        val unmatchedOfficial = ParsedBriefingEvent(
            dedupeKey = "fed:1",
            source = BriefingEventSource.FED_FOMC_RSS,
            title = "Federal Reserve issues FOMC statement",
            publishedDate = "2026-11-17",
            publishedAtMillis = inWindowTime - 1_000_000L,
            publishedDisplay = "2026-11-17",
            docTypeLabel = null,
            canonicalUrl = "https://www.federalreserve.gov/a.htm",
            themes = setOf(MacroTheme.US_RATES)
        )
        val oldMatchedOfficial = ParsedBriefingEvent(
            dedupeKey = "bis:old",
            source = BriefingEventSource.FEDERAL_REGISTER_BIS,
            title = "Old BIS Notice",
            publishedDate = "2026-11-10",
            publishedAtMillis = inWindowTime - 80L * 3_600_000L,
            publishedDisplay = "2026-11-10",
            docTypeLabel = null,
            canonicalUrl = "https://www.federalregister.gov/d/old",
            themes = setOf(MacroTheme.CHIP_COMPUTE)
        )
        val freshMatchedOfficial = ParsedBriefingEvent(
            dedupeKey = "bis:fresh",
            source = BriefingEventSource.FEDERAL_REGISTER_BIS,
            title = "New BIS Advanced Computing Rule",
            publishedDate = "2026-11-17",
            publishedAtMillis = inWindowTime - 3_600_000L,
            publishedDisplay = "2026-11-17",
            docTypeLabel = "published · Rule · 2026-11-17",
            canonicalUrl = "https://www.federalregister.gov/d/fresh",
            themes = setOf(MacroTheme.CHIP_COMPUTE)
        )

        val posted = mutableListOf<Pair<String, String>>()

        // 1. Disabled switch -> Disabled
        assertEquals(
            BriefingNotificationResult.Disabled,
            repo.maybeNotifyInBriefingWindow(
                freshOfficialEvents = listOf(freshMatchedOfficial),
                holdings = holdings,
                notifyEnabled = false,
                hasPermission = true,
                nowMillis = inWindowTime
            ) { t, m -> posted.add(t to m) }
        )

        // 2. Outside 07:30-09:30 Beijing window -> OutsideWindow
        assertEquals(
            BriefingNotificationResult.OutsideWindow,
            repo.maybeNotifyInBriefingWindow(
                freshOfficialEvents = listOf(freshMatchedOfficial),
                holdings = holdings,
                notifyEnabled = true,
                hasPermission = true,
                nowMillis = outWindowTime
            ) { t, m -> posted.add(t to m) }
        )

        // 3. Manual / Unmatched / >72h events -> NoEligibleEvents
        assertEquals(
            BriefingNotificationResult.NoEligibleEvents,
            repo.maybeNotifyInBriefingWindow(
                freshOfficialEvents = listOf(manualEvent, unmatchedOfficial, oldMatchedOfficial),
                holdings = holdings,
                notifyEnabled = true,
                hasPermission = true,
                nowMillis = inWindowTime
            ) { t, m -> posted.add(t to m) }
        )

        // 4. Permission OFF -> PermissionDenied, MUST NOT write receipt or notified event keys
        assertEquals(
            BriefingNotificationResult.PermissionDenied,
            repo.maybeNotifyInBriefingWindow(
                freshOfficialEvents = listOf(freshMatchedOfficial),
                holdings = holdings,
                notifyEnabled = true,
                hasPermission = false,
                nowMillis = inWindowTime
            ) { t, m -> posted.add(t to m) }
        )
        assertNull(premarketDao.getReceiptForDate("2026-11-17"))
        assertTrue(premarketDao.getAllNotifiedEventKeys().isEmpty())

        // 5. Permission ON -> Sent once
        val sent = repo.maybeNotifyInBriefingWindow(
            freshOfficialEvents = listOf(freshMatchedOfficial),
            holdings = holdings,
            notifyEnabled = true,
            hasPermission = true,
            nowMillis = inWindowTime
        ) { t, m -> posted.add(t to m) }
        assertTrue(sent is BriefingNotificationResult.Sent)
        assertEquals(1, posted.size)
        assertNotNull(premarketDao.getReceiptForDate("2026-11-17"))
        assertEquals(listOf("bis:fresh"), premarketDao.getAllNotifiedEventKeys())

        // 6. Second attempt same Beijing date -> AlreadySentToday (max 1 per Beijing date)
        val secondFresh = freshMatchedOfficial.copy(
            dedupeKey = "nv:exec",
            source = BriefingEventSource.NVIDIA_RSS,
            title = "NVIDIA CEO Change"
        )
        val secondAttempt = repo.maybeNotifyInBriefingWindow(
            freshOfficialEvents = listOf(secondFresh),
            holdings = holdings,
            notifyEnabled = true,
            hasPermission = true,
            nowMillis = inWindowTime + 1_800_000L
        ) { t, m -> posted.add(t to m) }
        assertEquals(BriefingNotificationResult.AlreadySentToday, secondAttempt)
        assertEquals(1, posted.size)
    }
}
