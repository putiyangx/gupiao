package com.example.data.repository

import com.example.data.remote.AShareMarketApi
import com.example.domain.indicators.TechnicalIndicatorCalculator
import com.example.domain.model.AShareMarket
import com.example.domain.model.KlineBar
import com.example.domain.model.KlinePeriod
import com.example.domain.model.MinutePoint
import com.example.domain.model.ReplayKlineDataset
import com.example.domain.model.ScreenerPreset
import com.example.domain.model.StockNewsItem
import com.example.domain.model.StockQuote
import com.example.domain.model.StockSearchResult
import com.example.domain.replay.HistoricalReplayEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay

class MarketDataRepository(
    private val api: AShareMarketApi = AShareMarketApi(),
) {
    suspend fun fetchCoreIndices(): Result<List<StockQuote>> = runCatching {
        val indexSet = AShareMarketApi.CORE_INDICES.toSet()
        val map = api.fetchQuotes(AShareMarketApi.CORE_INDICES, indexSymbols = indexSet)
        AShareMarketApi.CORE_INDICES.mapNotNull { map[it] }
    }

    suspend fun fetchBatchQuotes(symbols: List<String>): Result<Map<String, StockQuote>> = runCatching {
        if (symbols.isEmpty()) emptyMap() else api.fetchQuotes(symbols)
    }

    suspend fun fetchAlertQuotes(symbols: List<String>): Result<Map<String, StockQuote>> = runCatching {
        // The per-symbol display fallback does not provide an observation timestamp.
        api.fetchQuotes(symbols, allowSingleFallback = false)
    }

    suspend fun fetchMinuteChart(symbol: String): Result<List<MinutePoint>> = runCatching {
        api.fetchMinuteChart(symbol)
    }

    suspend fun fetchKline(symbol: String, period: KlinePeriod, count: Int = 90): Result<List<KlineBar>> = runCatching {
        api.fetchKline(symbol, period, count)
    }

    suspend fun fetchReplayForwardDailyKline(symbol: String): Result<ReplayKlineDataset> = runCatching {
        val raw = api.fetchReplayForwardDailyKline(symbol, count = 260)
        val clean = HistoricalReplayEngine.sanitizeDailyBars(raw.bars)
            .let { if (it.size > 250) it.takeLast(250) else it }
        val enriched = TechnicalIndicatorCalculator.enrichWithMovingAverages(clean)
        raw.copy(bars = enriched)
    }

    suspend fun searchStocks(query: String): Result<List<StockSearchResult>> = runCatching {
        api.searchStocks(query)
    }

    suspend fun fetchMarketRank(preset: ScreenerPreset): Result<List<StockQuote>> = runCatching {
        api.fetchMarketRank(preset)
    }

    suspend fun fetchNewsForStocks(
        stocks: List<Triple<String, String, String>>, // (symbol, code, name)
        failIfUnavailable: Boolean = false,
    ): Result<List<StockNewsItem>> = runCatching {
        if (stocks.isEmpty()) return@runCatching emptyList()
        val limited = stocks.distinctBy { it.first }.take(8)
        coroutineScope {
            val deferred = limited.mapIndexed { idx, (symbol, code, name) ->
                async {
                    if (idx > 0) delay(120L * idx)
                    runCatching { api.fetchStockNews(symbol, code, name) }.onFailure {
                        if (it is CancellationException) throw it
                    }
                }
            }
            val responses = deferred.awaitAll()
            if (failIfUnavailable && responses.all { it.isFailure }) responses.first().getOrThrow()
            responses.flatMap { it.getOrDefault(emptyList()) }
                .distinctBy { "${it.stockCode}_${it.title}" }
                .sortedByDescending { it.publishTime }
        }
    }

    suspend fun fetchSingleStockNews(symbol: String, stockName: String): Result<List<StockNewsItem>> = runCatching {
        val code = AShareMarket.extractCode(symbol)
        api.fetchStockNews(symbol, code, stockName)
    }
}
