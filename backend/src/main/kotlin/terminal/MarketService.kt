package terminal

import com.example.data.remote.AShareMarketApi
import com.example.data.remote.PremarketDataSource
import com.example.data.remote.PremarketRemoteClient
import com.example.data.repository.BriefingNotificationResult
import com.example.data.repository.MarketDataRepository
import com.example.data.repository.PremarketBriefingRepository
import com.example.domain.indicators.TechnicalIndicatorCalculator
import com.example.domain.model.AShareTradingSessionHelper
import com.example.domain.model.AlertConditions
import com.example.domain.model.AlertType
import com.example.domain.model.KlinePeriod
import com.example.domain.model.ScreenerPreset
import com.example.domain.model.StockQuote
import com.example.domain.model.TechnicalIndicators
import com.example.domain.premarket.MacroTheme
import com.example.domain.premarket.PremarketBriefingSnapshot
import com.example.domain.premarket.PremarketCutoffAndAlignment
import com.google.gson.JsonObject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import org.slf4j.LoggerFactory
import java.sql.ResultSet
import java.time.Instant
import java.time.ZoneId

internal const val MAX_ALERT_QUOTE_AGE = 5 * 60_000L
private val shanghai = ZoneId.of("Asia/Shanghai")

class MarketService(
    private val store: Store,
    private val market: MarketDataRepository = MarketDataRepository(AShareMarketApi(reportUnavailable = true)),
    private val clock: () -> Long = System::currentTimeMillis,
    private val alertQuotes: suspend (List<String>) -> Result<Map<String, StockQuote>> = market::fetchAlertQuotes,
    briefingRemote: PremarketDataSource = PremarketRemoteClient(),
) {
    private val logger = LoggerFactory.getLogger(MarketService::class.java)
    private val cache = MarketCache(store, clock)
    private val briefingDao = JdbcPremarketDao(store)
    private val briefing = PremarketBriefingRepository({ store.holdings() }, briefingDao, briefingRemote)
    private val jobLocks = mapOf("alerts" to Mutex(), "briefing" to Mutex())
    private val upstreamLimit = Semaphore(4)

    init {
        store.write { c ->
            c.execute("""
                CREATE TABLE IF NOT EXISTS market_job_runs(
                    id INTEGER PRIMARY KEY, name TEXT NOT NULL, state TEXT NOT NULL, startedAt INTEGER NOT NULL,
                    finishedAt INTEGER, detail TEXT NOT NULL, manual INTEGER NOT NULL)
            """)
            c.execute("CREATE INDEX IF NOT EXISTS market_job_runs_name ON market_job_runs(name,id)")
            c.execute("UPDATE market_job_runs SET state='interrupted', finishedAt=?, detail='进程停止，任务未完成' WHERE state='running'", clock())
        }
    }

    fun start(scope: CoroutineScope) {
        schedule(scope, "alerts", 30_000L, {
            alertsEnabled(store.settings(), clock()) && store.alerts().any { it.isEnabled }
        }) { checkAlerts() }
        schedule(scope, "briefing", 30 * 60_000L,
            { PremarketCutoffAndAlignment.isBeijingBriefingWindow(clock()) }) { collectBriefing(false) }
    }

    private fun schedule(
        scope: CoroutineScope,
        name: String,
        interval: Long,
        enabled: () -> Boolean,
        job: suspend () -> Outcome,
    ) {
        scope.launch(Dispatchers.IO) {
            while (isActive) {
                try {
                    if (enabled() && isDue(name, interval)) {
                        executeJob(name, manual = false) {
                            job()
                        }
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    logger.warn("Scheduler {} could not record a run", name, error)
                }
                delay(interval.coerceAtMost(60_000L))
            }
        }
    }

    private fun isDue(name: String, interval: Long): Boolean {
        val last = store.read { c ->
            c.query("SELECT startedAt FROM market_job_runs WHERE name=? AND manual=0 AND state!='running' ORDER BY id DESC LIMIT 1", name) {
                it.getLong(1)
            }.singleOrNull()
        }
        return last == null || clock() - last >= interval || clock() < last
    }

    private data class Run(
        val id: Long?,
        val name: String,
        val state: String,
        val startedAt: Long?,
        val finishedAt: Long?,
        val detail: String,
        val manual: Boolean,
    )

    private data class Outcome(val state: String, val detail: String, val snapshot: PremarketBriefingSnapshot? = null)

    suspend fun status(): JsonObject {
        val (recent, jobs) = store.read { c ->
            val samples = c.query("SELECT * FROM market_job_runs ORDER BY id DESC LIMIT 30", map = ::readRun)
            val latestByJob = jobLocks.keys.map { name ->
                c.query("SELECT * FROM market_job_runs WHERE name=? ORDER BY id DESC LIMIT 1", name, map = ::readRun)
                    .singleOrNull() ?: Run(null, name, "idle", null, null, "尚未运行", false)
            }
            samples to latestByJob
        }
        return JsonObject().apply {
            add("jobs", gson.toJsonTree(jobs))
            add("recentRuns", gson.toJsonTree(recent))
            add("sources", gson.toJsonTree(cache.status()))
            add("briefingSources", gson.toJsonTree(briefingDao.getAllSourceStatusesOnce()))
        }
    }

    private fun readRun(row: ResultSet) = Run(
        row.getLong("id"), row.getString("name"), row.getString("state"), row.getLong("startedAt"),
        row.getLong("finishedAt").takeUnless { row.wasNull() }, row.getString("detail"), row.getBoolean("manual"),
    )

    suspend fun runJob(name: String): JsonObject {
        require(name in jobLocks) { "未知任务" }
        val (run, _) = executeJob(name, manual = true) {
            when (name) {
                "alerts" -> checkAlerts()
                else -> collectBriefing(false)
            }
        }
        return gson.toJsonTree(run).asJsonObject
    }

    private suspend fun executeJob(name: String, manual: Boolean, job: suspend () -> Outcome): Pair<Run, Outcome> =
        jobLocks.getValue(name).withLock {
            val started = clock()
            val id = store.write { c ->
                c.execute("INSERT INTO market_job_runs(name,state,startedAt,detail,manual) VALUES(?,'running',?,'',?)",
                    name, started, manual)
                c.query("SELECT last_insert_rowid()") { it.getLong(1) }.single()
            }
            val outcome = try {
                job()
            } catch (cancelled: CancellationException) {
                finishRun(id, name, started, manual, Outcome("interrupted", "任务取消"))
                throw cancelled
            } catch (error: Exception) {
                logger.warn("Job {} failed", name, error)
                Outcome("failed", (error.message ?: "任务失败").take(300))
            }
            finishRun(id, name, started, manual, outcome) to outcome
        }

    private fun finishRun(id: Long, name: String, started: Long, manual: Boolean, outcome: Outcome): Run {
        val finished = clock()
        store.write { c ->
            c.execute("UPDATE market_job_runs SET state=?,finishedAt=?,detail=? WHERE id=?",
                outcome.state, finished, outcome.detail, id)
            c.execute("""DELETE FROM market_job_runs WHERE name=? AND id IN (
                SELECT id FROM market_job_runs WHERE name=? ORDER BY id DESC LIMIT -1 OFFSET 150)""", name, name)
        }
        return Run(id, name, outcome.state, started, finished, outcome.detail, manual)
    }

    private fun alertsEnabled(settings: JsonObject, now: Long): Boolean =
        settings.flag("backgroundPushEnabled", true) &&
            (!settings.flag("tradingHoursOnlyAlerts", true) || AShareTradingSessionHelper.isTradingSession(now))

    private suspend fun checkAlerts(): Outcome = coroutineScope {
        val settings = store.settings()
        val now = clock()
        if (!alertsEnabled(settings, now)) return@coroutineScope Outcome("skipped", "告警停用或当前不在交易时段")
        val tradingHoursOnly = settings.flag("tradingHoursOnlyAlerts", true)
        val rules = store.alerts().filter { rule ->
            rule.isEnabled && (rule.lastTriggeredAt == 0L ||
                now - rule.lastTriggeredAt >= rule.cooldownMinutes.coerceAtLeast(1) * 60_000L)
        }.mapNotNull { rule ->
            runCatching { AlertType.valueOf(rule.alertType) }.getOrNull()?.let { rule to it }
        }
        if (rules.isEmpty()) return@coroutineScope Outcome("skipped", "没有满足检查条件的规则")
        val symbols = rules.map { it.first.symbol }.distinct()
        val quotes = try {
            collectQuotes(symbols, alertQuotes)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            cache.recordResult("alertQuotes", error.message ?: "取得报价失败")
            return@coroutineScope Outcome("failed", "取得告警报价失败")
        }
        val checkedAt = clock()
        val verified = symbols.mapNotNull { symbol ->
            val quote = quotes[symbol]?.takeIf { isVerifiedSample(it, checkedAt, tradingHoursOnly) }
            quote?.let { symbol to it }
        }.toMap()
        val missingCount = symbols.size - verified.size
        cache.recordResult("alertQuotes", if (missingCount == 0) null else "${missingCount} 个报价缺失或未通过时效检查")
        if (verified.isEmpty()) return@coroutineScope Outcome("skipped", "没有时间可验证的最新报价")
        cache.saveVerifiedQuotes(verified, checkedAt)

        val technicals = rules.asSequence()
            .filter { (rule, type) -> rule.symbol in verified && AlertConditions.needsTechnicals(type) }
            .map { it.first.symbol }.distinct().associateWith { symbol ->
                async { upstreamLimit.withPermit { technicalAt(symbol, verified.getValue(symbol).observedAtMillis!!) } }
            }
        var triggered = 0
        for ((rule, type) in rules.sortedBy { AlertConditions.needsTechnicals(it.second) }) {
            val quote = verified[rule.symbol] ?: continue
            val indicators = technicals[rule.symbol]?.await()
            val message = AlertConditions.message(rule.thresholdValue, type, quote, indicators) ?: continue
            val triggerTime = clock()
            if (!isVerifiedSample(quote, triggerTime, tradingHoursOnly)) continue
            val title = "${type.shortBadge}提醒 · ${quote.name}(${quote.code})"
            val suffix = if (rule.triggerOnce) "（单次提醒已自动关闭）" else ""
            if (store.trigger(rule, quote.price, quote.observedAtMillis!!, title, message + suffix, triggerTime)) triggered++
        }
        val technicalFailures = technicals.values.count { it.await() == null }
        if (technicals.isNotEmpty()) cache.recordResult("alertKline",
            if (technicalFailures == 0) null else "$technicalFailures 个证券缺少当日技术指标")
        val state = if (missingCount == 0 && technicalFailures == 0) "ok" else "partial"
        Outcome(state, "通过时效检查 ${verified.size}/${symbols.size} 个报价，生成 $triggered 条告警")
    }

    private suspend fun collectQuotes(
        symbols: List<String>, fetcher: suspend (List<String>) -> Result<Map<String, StockQuote>>,
    ): Map<String, StockQuote> = coroutineScope {
        val batchResults = symbols.chunked(40).map { group -> async { upstreamLimit.withPermit { fetcher(group) } } }
            .map { it.await() }
        if (batchResults.isNotEmpty() && batchResults.all { it.isFailure }) batchResults.first().getOrThrow()
        batchResults.flatMap { result ->
            result.exceptionOrNull()?.let { if (it is CancellationException) throw it }
            result.getOrDefault(emptyMap()).entries
        }.associate { it.key to it.value }
    }

    private fun isVerifiedSample(quote: StockQuote, now: Long, tradingHoursOnly: Boolean): Boolean {
        val sample = quote.observedAtMillis ?: return false
        return quote.price.isFinite() && quote.price > 0 && now - sample in 0L..MAX_ALERT_QUOTE_AGE &&
            (!tradingHoursOnly ||
                (AShareTradingSessionHelper.isTradingSession(sample) && AShareTradingSessionHelper.isTradingSession(now)))
    }

    private suspend fun technicalAt(symbol: String, quoteTime: Long): TechnicalIndicators? {
        val result = market.fetchKline(symbol, KlinePeriod.DAY, 60)
        result.exceptionOrNull()?.let { if (it is CancellationException) throw it }
        val bars = result.getOrNull().orEmpty()
        val expected = Instant.ofEpochMilli(quoteTime).atZone(shanghai).toLocalDate().toString()
        if (bars.lastOrNull()?.date != expected) return null
        return TechnicalIndicatorCalculator.calculateIndicators(bars)
    }

    private suspend fun collectBriefing(forceCatalogRefresh: Boolean): Outcome {
        val startedAt = clock()
        val refreshed = briefing.refreshBriefing(forceCatalogRefresh, startedAt)
        val alreadyNotified = briefingDao.getAllNotifiedEventKeys().toHashSet()
        val notified = briefing.maybeNotifyInBriefingWindow(
            freshOfficialEvents = refreshed.freshOfficialEvents.filterNot { it.dedupeKey in alreadyNotified },
            holdings = briefing.getCurrentHoldingsConfig(),
            notifyEnabled = store.settings().flag("premarketBriefingNotifyEnabled", false),
            hasPermission = true,
            nowMillis = clock(),
        ) { _, _ -> true } // The JDBC DAO commits the inbox message when it claims the daily receipt.
        val failures = refreshed.snapshot.sourceStatuses.count {
            it.lastAttemptAtMillis == startedAt && it.lastErrorMessage != null
        }
        val successes = refreshed.snapshot.sourceStatuses.count {
            it.lastAttemptAtMillis == startedAt && it.lastErrorMessage == null
        }
        val state = when {
            failures == 0 -> "ok"
            successes == 0 -> "failed"
            else -> "partial"
        }
        val delivered = if (notified is BriefingNotificationResult.Sent) 1 else 0
        return Outcome(state, "更新 $successes 个来源，$failures 个来源失败，生成 $delivered 条站内简报", refreshed.snapshot)
    }

    suspend fun snapshot(): PremarketBriefingSnapshot = briefing.loadCachedSnapshot(clock())
    suspend fun industries() = briefing.getIndustryCatalogOnce()
    suspend fun events() = briefing.briefingEventsFlow.first()

    internal suspend fun refreshBriefing(forceCatalogRefresh: Boolean): MarketResponse {
        val (_, outcome) = executeJob("briefing", manual = true) { collectBriefing(forceCatalogRefresh) }
        val snapshot = outcome.snapshot ?: snapshot()
        return MarketResponse(gson.toJsonTree(snapshot), snapshot.lastRefreshedAtMillis, outcome.state != "ok")
    }

    internal suspend fun setIndustry(symbol: String, bkCode: String?, name: String?) =
        briefing.setHoldingPrimaryIndustry(symbol, bkCode, name, clock())

    internal suspend fun toggleTheme(symbol: String, theme: MacroTheme) =
        briefing.toggleHoldingTheme(symbol, theme, clock())

    internal suspend fun manualEvent(title: String, dateIso: String, url: String, themes: Set<MacroTheme>) =
        briefing.addManualEvent(title, dateIso, url, themes, clock()).getOrThrow()

    internal suspend fun editManualEvent(key: String, title: String, dateIso: String, url: String, themes: Set<MacroTheme>) =
        briefing.editManualEvent(key, title, dateIso, url, themes, clock())

    internal suspend fun deleteManualEvent(key: String) = briefing.deleteManualEvent(key)

    internal suspend fun indices() = cache.fetchQuotes("indices", AShareMarketApi.CORE_INDICES, true) {
        market.fetchCoreIndices().getOrThrow().associateBy { it.symbol }
    }

    internal suspend fun quotes(symbols: List<String>) = cache.fetchQuotes("quotes", symbols, false) {
        collectQuotes(symbols, market::fetchBatchQuotes)
    }

    internal suspend fun minute(symbol: String) = cache.fetch("minute", symbol, 30_000) {
        market.fetchMinuteChart(symbol).getOrThrow().also { check(it.isNotEmpty()) { "缺少分时行情" } }
    }

    internal suspend fun kline(symbol: String, period: KlinePeriod, count: Int) =
        cache.fetch("kline", "$symbol:${period.name}:$count", 60_000) {
            market.fetchKline(symbol, period, count).getOrThrow().also { check(it.isNotEmpty()) { "缺少 K 线数据" } }
        }

    internal suspend fun replay(symbol: String) = cache.fetch("replay", symbol, 300_000) {
        market.fetchReplayForwardDailyKline(symbol).getOrThrow().also { check(it.bars.isNotEmpty()) { "缺少历史行情" } }
    }

    internal suspend fun search(query: String) = cache.fetch("search", query, 300_000) {
        market.searchStocks(query).getOrThrow()
    }

    internal suspend fun screener(preset: ScreenerPreset) = cache.fetch("screener", preset.name, 60_000) {
        market.fetchMarketRank(preset).getOrThrow().also { check(it.isNotEmpty()) { "缺少行情排行" } }
    }

    internal suspend fun news(symbol: String?, name: String?) = if (symbol != null) {
        val stockName = name?.takeUnless { it.isBlank() } ?: newsStocks().firstOrNull { it.first == symbol }?.third.orEmpty()
        cache.fetch("news", "$symbol:$stockName", 180_000) {
            market.fetchSingleStockNews(symbol, stockName).getOrThrow()
        }
    } else {
        val stocks = newsStocks().take(8)
        cache.fetch("news", stocks.joinToString(",") { "${it.first}:${it.third}" }, 180_000) {
            market.fetchNewsForStocks(stocks, failIfUnavailable = true).getOrThrow()
        }
    }

    private fun newsStocks(): List<Triple<String, String, String>> {
        val holdings = store.holdings().map { Triple(it.symbol, it.code, it.name) }
        val watched = store.watchlist().map { Triple(it.symbol, it.code, it.name) }
        return (holdings + watched).distinctBy { it.first }
    }
}
