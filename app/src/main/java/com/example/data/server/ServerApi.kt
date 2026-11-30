package com.example.data.server

import com.example.data.local.AlertRuleEntity
import com.example.data.local.HoldingEntity
import com.example.data.local.WatchlistEntity
import com.example.domain.journal.JournalSnapshot
import com.example.domain.journal.TradeFeeInput
import com.example.domain.journal.TradeFillInput
import com.example.domain.journal.TradePlanInput
import com.example.domain.journal.TradeReviewInput
import com.example.domain.lab.LabRun
import com.example.domain.lab.LabSnapshot
import com.example.domain.model.KlineBar
import com.example.domain.model.KlinePeriod
import com.example.domain.model.MinutePoint
import com.example.domain.model.ReplayKlineDataset
import com.example.domain.model.ScreenerPreset
import com.example.domain.model.StockNewsItem
import com.example.domain.model.StockQuote
import com.example.domain.model.StockSearchResult
import com.example.domain.premarket.IndustryCatalogItem
import com.example.domain.premarket.MacroTheme
import com.example.domain.premarket.PremarketBriefingSnapshot
import com.example.domain.starter.StarterAssessment
import com.example.domain.starter.StarterCheckInput
import com.example.domain.system.TradingSystemSnapshot
import com.squareup.moshi.JsonAdapter
import com.squareup.moshi.Types
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

internal class ServerApi(
    private val endpoint: HttpUrl,
    private val token: String? = null,
    private val cache: ServerSnapshotCache? = null,
    private val onSessionExpired: () -> Unit = {},
) {
    fun clearCache() = cache?.clear()

    suspend fun logout() {
        write("POST", "auth/logout")
    }

    suspend fun cachedState(): ServerRead<AccountSnapshot>? =
        readCached(url("state"), stateAdapter)

    suspend fun getState(): ServerRead<AccountSnapshot> = get("state", stateAdapter)

    suspend fun saveWatchlist(item: WatchlistEntity) =
        write("POST", "watchlist", entityBody(item))

    suspend fun removeFromWatchlist(symbol: String) = write("DELETE", "watchlist/$symbol")

    suspend fun saveHolding(item: HoldingEntity, createAutoAlerts: Boolean) =
        write("POST", "holdings", entityBody(item) + ("createAutoAlerts" to createAutoAlerts))

    suspend fun deleteHolding(id: Long) = write("DELETE", "holdings/$id")

    suspend fun saveAlert(item: AlertRuleEntity, upsertBySymbolAndType: Boolean = false) =
        write("POST", "alerts", entityBody(item) + ("upsertBySymbolAndType" to upsertBySymbolAndType))

    suspend fun toggleAlert(id: Long, enabled: Boolean) =
        write("PATCH", "alerts/$id", mapOf("isEnabled" to enabled))

    suspend fun deleteAlert(id: Long) = write("DELETE", "alerts/$id")

    suspend fun clearAlertLogs() = write("DELETE", "alert-logs")

    suspend fun updateSetting(key: String, enabled: Boolean) =
        write("PATCH", "settings", mapOf(key to enabled))

    suspend fun getInbox(before: Long? = null): ServerRead<InboxPage> =
        get("messages", inboxAdapter, mapOf("before" to before?.toString()), cacheable = before == null)

    suspend fun readMessage(id: Long) = write("POST", "messages/$id/read")

    suspend fun readAllMessages(throughId: Long) =
        write("POST", "messages/read-all", mapOf("throughId" to throughId))

    suspend fun sendTestMessage() = write("POST", "messages/test")

    suspend fun getJournal(mode: String, allowDeviceCache: Boolean = true): ServerRead<JournalSnapshot> =
        get("journal", journalAdapter, mapOf("mode" to mode), allowDeviceCache = allowDeviceCache)

    suspend fun getTradingSystem(mode: String, from: Long?, to: Long?): TradingSystemSnapshot =
        get(
            "system", tradingSystemAdapter,
            mapOf("mode" to mode, "from" to from?.toString(), "to" to to?.toString()),
            cacheable = false,
        ).requireCurrent()

    suspend fun getTradingLab(): LabSnapshot =
        get("lab", labAdapter, cacheable = false).requireCurrent()

    suspend fun runTradingLab(json: String): LabRun {
        val response = request("POST", url("lab/run"), jsonBody = json).requireCurrent()
        return withContext(Dispatchers.IO) { labRunAdapter.read(response) }
    }

    suspend fun saveTradingSystem(record: String, json: String) {
        request("POST", url("system/$record"), jsonBody = json).requireCurrent()
    }

    private fun <T> ServerRead<T>.requireCurrent(): T {
        if (isStale || fromDeviceCache) throw IOException("交易系统需要当前服务器数据，请刷新。")
        return value
    }

    suspend fun checkStarterRules(input: StarterCheckInput): StarterAssessment {
        val response = request("POST", url("starter/check"), jsonBody = starterInputAdapter.toJson(input))
        if (response.isStale) throw IOException("规则检查需要当前网络数据，请重试。")
        return withContext(Dispatchers.IO) { starterAssessmentAdapter.read(response.value) }
    }

    suspend fun createJournalPlan(input: TradePlanInput) =
        writeJournal("journal/plans", input)

    suspend fun addJournalFill(planId: Long, input: TradeFillInput) =
        writeJournal("journal/plans/$planId/fills", input)

    suspend fun voidJournalFill(planId: Long, fillId: Long, reason: String) =
        write("POST", "journal/plans/$planId/fills/$fillId/void", mapOf("reason" to reason))

    suspend fun setJournalFees(planId: Long, fillId: Long, input: TradeFeeInput) =
        writeJournal("journal/plans/$planId/fills/$fillId/fees", input)

    suspend fun saveJournalReview(planId: Long, input: TradeReviewInput) =
        writeJournal("journal/plans/$planId/review", input)

    suspend fun cancelJournalPlan(planId: Long) =
        write("POST", "journal/plans/$planId/cancel")

    suspend fun setJournalExclusion(planId: Long, reason: String) =
        write("POST", "journal/plans/$planId/exclusion", mapOf("reason" to reason))

    suspend fun fetchCoreIndices() = marketRead("market/indices", stocksAdapter)

    suspend fun fetchBatchQuotes(symbols: List<String>) =
        marketRead("market/quotes", quotesAdapter, mapOf("symbols" to symbols.distinct().sorted().joinToString(",")))

    suspend fun fetchMinuteChart(symbol: String) =
        marketRead("market/minute", minuteAdapter, mapOf("symbol" to symbol))

    suspend fun fetchKline(symbol: String, period: KlinePeriod, count: Int = 90) =
        marketRead("market/kline", klineAdapter, mapOf("symbol" to symbol, "period" to period.name, "count" to "$count"))

    suspend fun fetchReplayForwardDailyKline(symbol: String) =
        marketRead("market/replay", replayAdapter, mapOf("symbol" to symbol))

    suspend fun searchStocks(query: String) =
        marketRead("market/search", searchAdapter, mapOf("q" to query), cacheable = false)

    suspend fun fetchMarketRank(preset: ScreenerPreset) =
        marketRead("market/screener", stocksAdapter, mapOf("preset" to preset.name))

    suspend fun fetchNews(symbol: String? = null, name: String? = null) =
        marketRead("market/news", newsAdapter, mapOf("symbol" to symbol, "name" to name))

    suspend fun getBriefing() = get("briefing", briefingAdapter)

    suspend fun getIndustryCatalog() = get("briefing/industries", industriesAdapter)

    suspend fun refreshBriefing(forceCatalogRefresh: Boolean): ServerRead<PremarketBriefingSnapshot> {
        val response = request(
            "POST", url("briefing/refresh"), mapOf("forceCatalogRefresh" to forceCatalogRefresh)
        )
        return decodeAndCache(url("briefing"), response, briefingAdapter, cacheable = true)
    }

    suspend fun setHoldingIndustry(symbol: String, bkCode: String?, industryName: String?) =
        write("POST", "briefing/industry", mapOf("symbol" to symbol, "bkCode" to bkCode, "industryName" to industryName))

    suspend fun toggleHoldingTheme(symbol: String, theme: MacroTheme) =
        write("POST", "briefing/theme", mapOf("symbol" to symbol, "theme" to theme.name))

    suspend fun addManualEvent(title: String, dateIso: String, httpsUrl: String, themes: Set<MacroTheme>) =
        write("POST", "briefing/event", mapOf("title" to title, "dateIso" to dateIso, "httpsUrl" to httpsUrl,
            "themes" to themes.map(MacroTheme::name)))

    suspend fun deleteManualEvent(key: String) =
        write("DELETE", "briefing/event", query = mapOf("key" to key))

    private suspend fun <T> marketRead(
        path: String,
        adapter: JsonAdapter<T>,
        query: Map<String, String?> = emptyMap(),
        cacheable: Boolean = true,
    ): Result<ServerRead<T>> = serverResult { get(path, adapter, query, cacheable) }

    private suspend fun <T> get(
        path: String,
        adapter: JsonAdapter<T>,
        query: Map<String, String?> = emptyMap(),
        cacheable: Boolean = true,
        allowDeviceCache: Boolean = cacheable,
    ): ServerRead<T> {
        val target = url(path, query)
        return try {
            decodeAndCache(target, request("GET", target), adapter, cacheable)
        } catch (error: IOException) {
            if (error is ServerResponseException && error.status < 500 && error.status != 429) throw error
            if (allowDeviceCache) readCached(target, adapter)?.let { return it }
            throw error
        }
    }

    private suspend fun <T> readCached(target: HttpUrl, adapter: JsonAdapter<T>): ServerRead<T>? =
        withContext(Dispatchers.IO) {
            val data = cache?.read(target.cacheKey()) ?: return@withContext null
            try {
                adapter.fromJson(data.value)?.let {
                    ServerRead(it, data.asOf, isStale = true, fromDeviceCache = true)
                }
            } catch (_: Exception) {
                null
            }
        }

    private suspend fun <T> decodeAndCache(
        target: HttpUrl,
        response: ServerRead<String>,
        adapter: JsonAdapter<T>,
        cacheable: Boolean,
    ): ServerRead<T> = withContext(Dispatchers.IO) {
        val decoded = adapter.read(response.value)
        if (cacheable) cache?.write(target.cacheKey(), response)
        ServerRead(decoded, response.asOf, response.isStale)
    }

    private suspend fun write(
        method: String,
        path: String,
        body: Map<String, Any?>? = null,
        query: Map<String, String?> = emptyMap(),
    ) {
        request(method, url(path, query), body)
    }

    private suspend inline fun <reified T> writeJournal(path: String, input: T) {
        request("POST", url(path), jsonBody = encodeJournalRequest(input))
    }

    private fun url(path: String, query: Map<String, String?> = emptyMap()): HttpUrl =
        endpoint.newBuilder().addPathSegments("api/v1")
            .apply {
                path.split('/').forEach(::addPathSegment)
                query.forEach { (key, value) -> if (value != null) addQueryParameter(key, value) }
            }.build()

    private fun HttpUrl.cacheKey() = encodedPath + (encodedQuery?.let { "?$it" } ?: "")

    private suspend fun request(
        method: String,
        target: HttpUrl,
        body: Map<String, Any?>? = null,
        jsonBody: String? = null,
    ): ServerRead<String> {
        val encoded = when {
            jsonBody != null -> jsonBody.toRequestBody(JSON)
            body != null -> objectAdapter.toJson(body).toRequestBody(JSON)
            method == "POST" || method == "PATCH" -> "{}".toRequestBody(JSON)
            else -> null
        }
        val request = Request.Builder().url(target).method(method, encoded)
            .header("Accept", "application/json")
            .apply { token?.let { header("Authorization", "Bearer $it") } }
            .build()
        return try {
            client.newCall(request).awaitJson()
        } catch (error: ServerResponseException) {
            if (error.status == 401 && token != null) {
                onSessionExpired()
                currentCoroutineContext().ensureActive()
            }
            throw error
        }
    }

    companion object {
        private data class LoginResponse(val token: String)
        private data class ErrorResponse(val error: String)

        private val JSON = "application/json; charset=utf-8".toMediaType()
        private val client = OkHttpClient.Builder()
            .followRedirects(false)
            .followSslRedirects(false)
            .retryOnConnectionFailure(false)
            .connectTimeout(8, TimeUnit.SECONDS)
            .callTimeout(45, TimeUnit.SECONDS)
            .readTimeout(42, TimeUnit.SECONDS)
            .build()
        private val objectAdapter = serverMoshi.adapter(Any::class.java).serializeNulls()
        private val loginAdapter = serverMoshi.adapter(LoginResponse::class.java)
        private val errorAdapter = serverMoshi.adapter(ErrorResponse::class.java)
        private val stateAdapter = serverMoshi.adapter(AccountSnapshot::class.java)
        private val journalAdapter = serverMoshi.adapter(JournalSnapshot::class.java)
        private val tradingSystemAdapter = serverMoshi.adapter(TradingSystemSnapshot::class.java)
        private val labAdapter = serverMoshi.adapter(LabSnapshot::class.java)
        private val labRunAdapter = serverMoshi.adapter(LabRun::class.java)
        private val starterInputAdapter = serverMoshi.adapter(StarterCheckInput::class.java)
        private val starterAssessmentAdapter = serverMoshi.adapter(StarterAssessment::class.java)
        private val inboxAdapter = serverMoshi.adapter(InboxPage::class.java)
        private val stocksAdapter = listAdapter<StockQuote>()
        private val quotesAdapter = serverMoshi.adapter<Map<String, StockQuote>>(
            Types.newParameterizedType(Map::class.java, String::class.java, StockQuote::class.java)
        )
        private val minuteAdapter = listAdapter<MinutePoint>()
        private val klineAdapter = listAdapter<KlineBar>()
        private val replayAdapter = serverMoshi.adapter(ReplayKlineDataset::class.java)
        private val searchAdapter = listAdapter<StockSearchResult>()
        private val newsAdapter = listAdapter<StockNewsItem>()
        private val briefingAdapter = serverMoshi.adapter(PremarketBriefingSnapshot::class.java)
        private val industriesAdapter = listAdapter<IndustryCatalogItem>()

        suspend fun login(endpoint: HttpUrl, username: String, password: String): ServerSession {
            val api = ServerApi(endpoint)
            val response = api.request("POST", api.url("auth/login"), mapOf("username" to username, "password" to password))
            val token = loginAdapter.read(response.value).token
            if (token.isBlank()) throw IOException("服务器未返回有效会话")
            return ServerSession(endpoint.toString(), username, token, UUID.randomUUID().toString())
        }

        private inline fun <reified T> listAdapter(): JsonAdapter<List<T>> =
            serverMoshi.adapter(Types.newParameterizedType(List::class.java, T::class.java))

        internal inline fun <reified T> encodeJournalRequest(input: T): String =
            serverMoshi.adapter(T::class.java).serializeNulls().toJson(input)

        private inline fun <reified T> entityBody(value: T): Map<String, Any?> {
            @Suppress("UNCHECKED_CAST")
            return serverMoshi.adapter(T::class.java).serializeNulls().toJsonValue(value) as Map<String, Any?>
        }

        private fun <T> JsonAdapter<T>.read(json: String): T =
            fromJson(json) ?: throw IOException("服务器返回空数据")

        private suspend fun Call.awaitJson(): ServerRead<String> = suspendCancellableCoroutine { continuation ->
            continuation.invokeOnCancellation { cancel() }
            enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) = continuation.resumeWithException(e)

                override fun onResponse(call: Call, response: Response) {
                    try {
                        response.use {
                            val json = it.body?.string().orEmpty()
                            if (!it.isSuccessful) {
                                val error = runCatching { errorAdapter.fromJson(json)?.error }.getOrNull()
                                throw ServerResponseException(it.code, error ?: "服务器请求失败（${it.code}）")
                            }
                            continuation.resume(ServerRead(
                                value = json,
                                asOf = it.header("X-Data-As-Of")?.toLongOrNull() ?: System.currentTimeMillis(),
                                isStale = it.header("X-Data-Stale").equals("true", ignoreCase = true),
                            ))
                        }
                    } catch (error: Exception) {
                        continuation.resumeWithException(error)
                    }
                }
            })
        }
    }
}

internal inline fun <T> serverResult(block: () -> T): Result<T> = try {
    Result.success(block())
} catch (error: CancellationException) {
    throw error
} catch (error: Exception) {
    Result.failure(error)
}
