package terminal

import com.example.data.remote.AShareMarketApi
import com.example.data.remote.PremarketDataSource
import com.example.domain.model.KlineBar
import com.example.domain.premarket.BriefingEventSource
import com.example.domain.premarket.IndustryCatalogItem
import com.example.domain.premarket.MacroTheme
import com.example.domain.premarket.ParsedBriefingEvent
import com.example.domain.premarket.TreasuryYieldPoint
import com.google.gson.JsonParser
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.time.Instant

class MarketServiceTest {
    @get:Rule val temp = TemporaryFolder()

    private val sampledAt = Instant.parse("2026-11-27T01:30:00Z").toEpochMilli()

    @Test fun quoteTimeComesFromTheStrictShanghaiSourceDate() {
        assertEquals(sampledAt, AShareMarketApi.parseTencentQuoteTime("20261127093000"))
        assertNull(AShareMarketApi.parseTencentQuoteTime("093000"))
        assertNull(AShareMarketApi.parseTencentQuoteTime("20261131093000"))
    }

    @Test fun failedFetchReturnsPersistedCacheWithOriginalTimestamp() = runBlocking {
        val path = temp.root.toPath().resolve("market.db")
        Store(path).use { db ->
            MarketCache(db) { sampledAt }.fetch("indices", "core") { listOf(133.0) }
        }
        Store(path).use { db ->
            val cache = MarketCache(db) { sampledAt + 60_000L }
            val result = cache.fetch<List<Double>>("indices", "core") { error("source timeout") }
            assertEquals(133.0, result.payload.asJsonArray.single().asDouble, 0.0)
            assertEquals(sampledAt, result.asOf)
            assertTrue(result.stale)
            assertTrue(cache.status().single().usedCachedFallback)
        }
    }

    @Test fun quotesFallBackPerSymbolAndKeepTheSourceObservationTime() = runBlocking {
        val source = AShareMarketApi().parseTencentQuotes(quoteBody(), emptySet()).single()
        val otherSymbol = "sz000001"
        Store(temp.root.toPath().resolve("quote-cache.db")).use { db ->
            var now = sampledAt + 5_000
            val cache = MarketCache(db) { now }
            cache.saveVerifiedQuotes(mapOf(source.symbol to source), now)
            now = sampledAt + 25_000
            val result = cache.fetchQuotes("quotes", listOf(source.symbol, otherSymbol), orderedList = false) {
                mapOf(otherSymbol to source.copy(symbol = otherSymbol, observedAtMillis = sampledAt + 15_000))
            }
            assertEquals(setOf(source.symbol, otherSymbol), result.payload.asJsonObject.keySet())
            assertEquals(sampledAt, result.asOf)
            assertTrue(result.stale)
        }
    }

    @Test fun aFutureDatedQuoteDoesNotPoisonTheLastGoodCache() = runBlocking {
        val source = AShareMarketApi().parseTencentQuotes(quoteBody(), emptySet()).single()
        Store(temp.root.toPath().resolve("future-quote.db")).use { db ->
            var now = sampledAt
            val cache = MarketCache(db) { now }
            val future = cache.fetchQuotes("quotes", listOf(source.symbol), orderedList = false) {
                mapOf(source.symbol to source.copy(observedAtMillis = now + 86_400_000))
            }
            assertNull(future.asOf)
            assertTrue(future.stale)
            now += 15_000
            cache.fetchQuotes("quotes", listOf(source.symbol), orderedList = false) { mapOf(source.symbol to source) }
            now += 15_000
            val fallback = cache.fetchQuotes("quotes", listOf(source.symbol), orderedList = false) { error("source timeout") }
            assertEquals(sampledAt, fallback.asOf)
        }
    }

    @Test fun alertsRejectOldAndUnverifiedPricesAndRerunsOfOneSample() = runBlocking {
        val path = temp.root.toPath().resolve("alerts.db")
        Store(path).use { db ->
            db.saveAlert(JsonParser.parseString("""{"symbol":"sh600519","name":"贵州茅台","alertType":"SELL_ABOVE","thresholdValue":12,"triggerOnce":false,"cooldownMinutes":1}""").asJsonObject)
            var quoteTime: Long? = null
            var now = sampledAt + 360_000L
            val quoteSource = AShareMarketApi().parseTencentQuotes(quoteBody(), emptySet()).single()
            val market = MarketService(db, clock = { now }, alertQuotes = {
                Result.success(mapOf(quoteSource.symbol to quoteSource.copy(observedAtMillis = quoteTime)))
            })
            market.runJob("alerts")
            quoteTime = sampledAt
            market.runJob("alerts")
            assertEquals(0, db.messages(null).unreadCount)
            now = sampledAt + 60_000L
            market.runJob("alerts")
            now = sampledAt + 180_000L
            market.runJob("alerts")
            assertEquals(1, db.messages(null).unreadCount)
            assertEquals(1, db.state().alertLogs.size)
            quoteTime = now - 5_000
            market.runJob("alerts")
            assertEquals(2, db.messages(null).unreadCount)
        }
    }

    @Test fun briefingJobOnlyEnqueuesFreshOfficialEventsForTaggedHoldings() = runBlocking {
        val now = Instant.parse("2026-11-27T00:00:00Z").toEpochMilli()
        val relevant = event("matched", "持仓关联事件", setOf(MacroTheme.US_RATES), now - 60_000)
        val otherTheme = event("other", "未关联主题事件", setOf(MacroTheme.FUEL_COST), now - 60_000)
        val old = event("old", "过期事件", setOf(MacroTheme.US_RATES), now - 80 * 3_600_000L)
        val manual = event("manual", "手工事件", setOf(MacroTheme.US_RATES), now - 60_000).copy(isManual = true)
        Store(temp.root.toPath().resolve("briefing-jobs.db")).use { db ->
            db.saveHolding(JsonParser.parseString("""{"symbol":"sh600519","name":"贵州茅台","shares":100,"costPrice":10}""").asJsonObject)
            val market = MarketService(db, clock = { now }, briefingRemote = feed(listOf(relevant, otherTheme, old, manual)))
            market.toggleTheme("sh600519", MacroTheme.US_RATES)
            market.runJob("briefing")
            assertEquals(0, db.messages(null).unreadCount)
            db.updateSettings(JsonParser.parseString("""{"premarketBriefingNotifyEnabled":true}""").asJsonObject)
            market.runJob("briefing")
            market.runJob("briefing")
            val inbox = db.messages(null)
            assertEquals(1, inbox.unreadCount)
            assertTrue(inbox.items.single().body.contains("1 条新官方事件"))
            assertTrue(inbox.items.single().body.contains("持仓关联事件"))
        }
    }

    @Test fun briefingTagsAndEventReceiptsSurviveRestartAndDeduplicate() = runBlocking {
        val path = temp.root.toPath().resolve("briefing.db")
        Store(path).use { db ->
            val briefing = JdbcPremarketDao(db)
            briefing.updatePrimaryIndustryAtomic("sh600519", "BK0001", "行业", 12)
            briefing.toggleThemeAtomic("sh600519", MacroTheme.US_RATES, 13)
            assertEquals(listOf("official-a"), briefing.tryClaimDailyNotification("2026-11-27", listOf("official-a"), "简报", sampledAt))
        }
        Store(path).use { db ->
            val briefing = JdbcPremarketDao(db)
            val tag = briefing.getHoldingTagBySymbol("sh600519")!!
            assertEquals("BK0001", tag.industryBkCode)
            assertEquals("US_RATES", tag.themesCsv)
            assertTrue(briefing.tryClaimDailyNotification("2026-11-27", listOf("official-b"), "简报", sampledAt).isEmpty())
            assertTrue(briefing.tryClaimDailyNotification("2026-11-30", listOf("official-a"), "简报", sampledAt).isEmpty())
            assertEquals(1, db.messages(null).unreadCount)
        }
    }

    @Test fun manualEventEditsPreserveOriginalOnInvalidOrDuplicateReplacement() = runBlocking {
        Store(temp.root.toPath().resolve("events.db")).use { db ->
            val market = MarketService(db)
            val themes = setOf(MacroTheme.US_RATES)
            val original = market.manualEvent("旧事件", "2026-11-27", "https://example.com/old", themes)
            val other = market.manualEvent("另一个事件", "2026-11-27", "https://example.com/other", themes)
            assertTrue(runCatching {
                market.editManualEvent(original.dedupeKey, "另一个事件", "2026-11-27", "https://example.com/new", themes)
            }.exceptionOrNull() is Conflict)
            assertTrue(runCatching {
                market.editManualEvent(original.dedupeKey, "新事件", "2026-11-31", "https://example.com/new", themes)
            }.exceptionOrNull() is IllegalArgumentException)
            assertEquals(setOf(original.dedupeKey, other.dedupeKey), market.events().map { it.dedupeKey }.toSet())
            market.editManualEvent(original.dedupeKey, "新事件", "2026-11-27", "https://example.com/new", themes)
            assertEquals(setOf("另一个事件", "新事件"), market.events().map { it.title }.toSet())
        }
    }

    private fun quoteBody(): String {
        val fields = MutableList(38) { "0" }
        fields[1] = "贵州茅台"
        fields[2] = "600519"
        fields[3] = "13"
        fields[4] = "12"
        fields[30] = "20261127093000"
        return "v_sh600519=\"${fields.joinToString("~")}\";"
    }

    private fun event(key: String, title: String, themes: Set<MacroTheme>, publishedAt: Long) =
        ParsedBriefingEvent(key, BriefingEventSource.FED_FOMC_RSS, title, "2026-11-27", publishedAt,
            "2026-11-27", null, "https://example.com/$key", themes)

    private fun feed(events: List<ParsedBriefingEvent>) = object : PremarketDataSource {
        override suspend fun fetchEastmoneyIndustryCatalog() = emptyList<IndustryCatalogItem>()
        override suspend fun fetchDirectDailyKline(secid: String, count: Int) = emptyList<KlineBar>()
        override suspend fun fetchStockForwardDailyKline(symbol: String, count: Int) = emptyList<KlineBar>()
        override suspend fun fetchTreasuryYieldCurve(year: Int, month: Int) = emptyList<TreasuryYieldPoint>()
        override suspend fun fetchNvidiaExecutiveEvents() = emptyList<ParsedBriefingEvent>()
        override suspend fun fetchBisComputingEvents() = emptyList<ParsedBriefingEvent>()
        override suspend fun fetchFedFomcEvents() = events
        override suspend fun fetchEiaEnergyEvents() = emptyList<ParsedBriefingEvent>()
    }
}
