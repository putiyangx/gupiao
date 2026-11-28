package terminal

import com.example.data.local.BriefingSourceStatusEntity
import com.example.domain.model.AShareTradingSessionHelper
import com.example.domain.model.StockQuote
import com.google.gson.JsonElement
import com.google.gson.JsonParser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.sql.Connection
import java.sql.ResultSet
import java.util.concurrent.ConcurrentHashMap

internal data class MarketResponse(val payload: JsonElement, val asOf: Long?, val stale: Boolean)
internal class MarketUnavailable(message: String) : RuntimeException(message)

internal class MarketCache(private val store: Store, private val now: () -> Long) {
    private data class Sample(val payload: JsonElement, val collectedAt: Long, val asOf: Long?)
    private val locks = ConcurrentHashMap<String, Mutex>()

    init {
        store.write { c ->
            c.execute("""
                CREATE TABLE IF NOT EXISTS market_cache(
                    source TEXT NOT NULL, queryKey TEXT NOT NULL, payload TEXT NOT NULL,
                    collectedAt INTEGER NOT NULL, asOf INTEGER,
                    PRIMARY KEY(source, queryKey))
            """)
            c.execute("""
                CREATE TABLE IF NOT EXISTS market_source_status(
                    source TEXT PRIMARY KEY, lastSuccess INTEGER, lastAttempt INTEGER NOT NULL,
                    lastError TEXT, usedCache INTEGER NOT NULL)
            """)
        }
    }

    suspend fun <T : Any> fetch(
        source: String,
        key: String,
        maxAgeMillis: Long = 0L,
        upstream: suspend () -> T,
    ): MarketResponse = locks.computeIfAbsent(source) { Mutex() }.withLock {
        val cached = store.read { it.sample(source, key) }
        if (cached != null && now() - cached.collectedAt in 0 until maxAgeMillis) {
            return@withLock MarketResponse(cached.payload, cached.asOf, false)
        }
        try {
            val value = withTimeoutOrNull(35_000L) { upstream() } ?: throw MarketUnavailable("数据源响应超时")
            val payload = gson.toJsonTree(value)
            val fetched = now()
            store.write { c ->
                c.saveSample(source, key, Sample(payload, fetched, fetched))
                c.prune(source)
                c.record(source, fetched, null, false)
            }
            MarketResponse(payload, fetched, false)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            recordResult(source, error.message ?: "数据源不可用", cached != null)
            if (cached == null) throw MarketUnavailable("数据源不可用")
            MarketResponse(cached.payload, cached.asOf, true)
        }
    }

    suspend fun fetchQuotes(
        source: String,
        symbols: List<String>,
        orderedList: Boolean,
        upstream: suspend () -> Map<String, StockQuote>,
    ): MarketResponse = locks.computeIfAbsent(source) { Mutex() }.withLock {
        if (symbols.isEmpty()) return@withLock MarketResponse(gson.toJsonTree(emptyMap<String, StockQuote>()), null, false)
        val cached = store.read { c -> symbols.mapNotNull { sym -> c.sample(source, sym)?.let { sym to it } }.toMap() }
        val cachedRecently = cached.size == symbols.size && cached.values.all { now() - it.collectedAt in 0 until 10_000L }
        if (cachedRecently) return@withLock quoteResponse(cached, orderedList, stale = false)

        val latest = try {
            val quotes = withTimeoutOrNull(35_000L) { upstream() } ?: throw MarketUnavailable("报价数据源响应超时")
            quotes.filterKeys { it in symbols }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            recordResult(source, error.message ?: "报价数据源不可用", cached.isNotEmpty())
            if (cached.isEmpty()) throw MarketUnavailable("报价数据源不可用")
            return@withLock quoteResponse(cached, orderedList, stale = true)
        }

        val fetched = now()
        val samples = quoteSamples(latest, fetched).filter { (key, sample) ->
            val previous = cached[key]?.asOf
            sample.asOf == null || previous == null || sample.asOf >= previous
        }
        val missing = symbols.filterNot(samples::containsKey)
        val usesCache = missing.any(cached::containsKey)
        val error = if (missing.isEmpty()) null else "缺少 ${missing.size} 个报价"
        store.write { c ->
            samples.forEach { (symbol, sample) -> c.saveSample(source, symbol, sample) }
            c.prune(source)
            c.record(source, fetched, error, usesCache)
        }
        val combined = symbols.mapNotNull { sym -> (samples[sym] ?: cached[sym])?.let { sym to it } }.toMap()
        if (combined.isEmpty()) throw MarketUnavailable("报价数据源不可用")
        quoteResponse(combined, orderedList, stale = missing.isNotEmpty())
    }

    fun saveVerifiedQuotes(quotes: Map<String, StockQuote>, checkedAt: Long) {
        if (quotes.isEmpty()) return
        val samples = quoteSamples(quotes, checkedAt)
        store.write { c ->
            samples.forEach { (symbol, sample) -> c.saveSample("quotes", symbol, sample) }
            c.prune("quotes")
        }
    }

    private fun quoteSamples(quotes: Map<String, StockQuote>, fetched: Long): Map<String, Sample> =
        quotes.mapNotNull { (symbol, quote) ->
            if (!quote.price.isFinite() || quote.price <= 0.0) return@mapNotNull null
            val observed = quote.observedAtMillis?.takeIf { it in 1..fetched }
            val payload = runCatching { gson.toJsonTree(quote.copy(observedAtMillis = observed)) }.getOrNull()
                ?: return@mapNotNull null
            symbol to Sample(payload, fetched, observed)
        }.toMap()

    private fun quoteResponse(quotes: Map<String, Sample>, orderedList: Boolean, stale: Boolean): MarketResponse {
        val payload = quotes.mapValues { it.value.payload }
        val checkedAt = now()
        val samples = quotes.values.mapNotNull { it.asOf?.takeIf { stamp -> stamp <= checkedAt } }
        val asOf = samples.minOrNull()
        val unknownTime = samples.size != quotes.size
        return MarketResponse(
            gson.toJsonTree(if (orderedList) payload.values.toList() else payload),
            asOf, stale || unknownTime || (asOf != null &&
                AShareTradingSessionHelper.isTradingSession(checkedAt) &&
                checkedAt - asOf > MAX_ALERT_QUOTE_AGE),
        )
    }

    fun recordResult(source: String, error: String?, usedCache: Boolean = false) {
        store.write { it.record(source, now(), error, usedCache) }
    }

    private fun ResultSet.sample() = Sample(
        JsonParser.parseString(getString("payload")),
        getLong("collectedAt"),
        getObject("asOf")?.let { getLong("asOf") },
    )

    private fun Connection.sample(source: String, key: String): Sample? =
        query("SELECT payload,collectedAt,asOf FROM market_cache WHERE source=? AND queryKey=?", source, key) {
            it.sample()
        }.singleOrNull()

    private fun Connection.saveSample(source: String, key: String, sample: Sample) {
        execute("""INSERT INTO market_cache(source,queryKey,payload,collectedAt,asOf) VALUES(?,?,?,?,?)
            ON CONFLICT(source,queryKey) DO UPDATE SET payload=excluded.payload,
              collectedAt=excluded.collectedAt,asOf=excluded.asOf
            WHERE market_cache.asOf IS NULL OR excluded.asOf >= market_cache.asOf""",
            source, key, sample.payload.toString(), sample.collectedAt, sample.asOf)
    }

    private fun Connection.prune(source: String) {
        execute("""DELETE FROM market_cache WHERE source=? AND queryKey IN (
            SELECT queryKey FROM market_cache WHERE source=? ORDER BY collectedAt DESC,queryKey LIMIT -1 OFFSET 1000)""",
            source, source)
    }

    private fun Connection.record(source: String, stamp: Long, error: String?, cache: Boolean) {
        execute("""
            INSERT INTO market_source_status(source,lastSuccess,lastAttempt,lastError,usedCache) VALUES(?,?,?,?,?)
            ON CONFLICT(source) DO UPDATE SET
              lastSuccess=COALESCE(excluded.lastSuccess,market_source_status.lastSuccess),
              lastAttempt=excluded.lastAttempt,lastError=excluded.lastError,usedCache=excluded.usedCache
        """, source, stamp.takeIf { error == null }, stamp, error?.take(300), cache)
    }

    fun status(): List<BriefingSourceStatusEntity> = store.read { c ->
        c.query("SELECT * FROM market_source_status ORDER BY source") { r ->
            val source = r.getString("source")
            BriefingSourceStatusEntity(source, labels[source] ?: source,
                r.getObject("lastSuccess")?.let { r.getLong("lastSuccess") }, r.getLong("lastAttempt"),
                r.getString("lastError"), r.getBoolean("usedCache"))
        }
    }

    companion object {
        private val labels = mapOf(
            "indices" to "主要指数", "quotes" to "沪深京报价", "minute" to "分时行情", "kline" to "K线",
            "replay" to "历史复盘", "search" to "证券搜索", "screener" to "选股数据", "news" to "新闻和公告",
            "alertQuotes" to "告警报价", "alertKline" to "告警技术指标",
        )
    }
}
