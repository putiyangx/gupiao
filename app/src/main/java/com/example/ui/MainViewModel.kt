package com.example.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.alerts.AlertCheckWorker
import com.example.alerts.AlertEvaluatorEngine
import com.example.alerts.NotificationHelper
import com.example.alerts.PremarketBriefingWorker
import com.example.alerts.TriggeredAlertEvent
import com.example.data.local.AlertLogEntity
import com.example.data.local.AlertRuleEntity
import com.example.data.local.AppDatabase
import com.example.data.local.HoldingEntity
import com.example.data.local.SettingsDataStore
import com.example.data.local.UserPreferences
import com.example.data.local.WatchlistEntity
import com.example.data.repository.AiStrategyRepository
import com.example.data.repository.BriefingNotificationResult
import com.example.data.repository.MarketDataRepository
import com.example.data.repository.PlaceholderAiStrategyRepository
import com.example.data.repository.PortfolioRepository
import com.example.data.repository.PremarketBriefingRepository
import com.example.domain.indicators.TechnicalIndicatorCalculator
import com.example.domain.model.AShareMarket
import com.example.domain.model.AShareSessionStatus
import com.example.domain.model.AShareTradingSessionHelper
import com.example.domain.model.AiStrategyAdvice
import com.example.domain.model.AlertType
import com.example.domain.model.HoldingWithQuote
import com.example.domain.model.KlineBar
import com.example.domain.model.KlinePeriod
import com.example.domain.model.MinutePoint
import com.example.domain.model.PortfolioBriefing
import com.example.domain.model.PortfolioSummary
import com.example.domain.model.ReplayKlineDataset
import com.example.domain.model.ScreenerPreset
import com.example.domain.model.StockNewsItem
import com.example.domain.model.StockQuote
import com.example.domain.model.StockSearchResult
import com.example.domain.model.TechnicalIndicators
import com.example.domain.premarket.IndustryCatalogItem
import com.example.domain.premarket.MacroTheme
import com.example.domain.premarket.PremarketBriefingSnapshot
import com.example.domain.replay.HistoricalReplayEngine
import com.example.domain.replay.ReplaySessionState
import com.example.domain.replay.ReplaySetupValidation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class NewsFilter(val label: String) {
    ALL("全部自选/持仓"),
    HOLDINGS_ONLY("仅看持仓"),
    NOTICES_ONLY("公司公告")
}

sealed interface AsyncUiState<out T> {
    data object Idle : AsyncUiState<Nothing>
    data object Loading : AsyncUiState<Nothing>
    data class Success<T>(val data: T) : AsyncUiState<T>
    data class Error(val message: String) : AsyncUiState<Nothing>
}

data class StockDetailUiState(
    val symbol: String = "",
    val fallbackName: String = "",
    val quote: StockQuote? = null,
    val period: KlinePeriod = KlinePeriod.DAY,
    val minutePoints: List<MinutePoint> = emptyList(),
    val klineBars: List<KlineBar> = emptyList(),
    val indicators: TechnicalIndicators? = null,
    val isChartLoading: Boolean = false,
    val chartError: String? = null,
    val stockNews: List<StockNewsItem> = emptyList(),
    val isNewsLoading: Boolean = false,
    val aiStrategyState: AsyncUiState<AiStrategyAdvice> = AsyncUiState.Idle,
)

data class ReplayUiState(
    val symbol: String = "",
    val code: String = "",
    val stockName: String = "",
    val isLoading: Boolean = false,
    val errorMessage: String? = null,
    val dataset: ReplayKlineDataset? = null,
    val session: ReplaySessionState? = null,
    val setupErrorMessage: String? = null,
)

data class PremarketBriefingUiState(
    val isLoading: Boolean = false,
    val isRefreshing: Boolean = false,
    val errorMessage: String? = null,
    val snapshot: PremarketBriefingSnapshot? = null,
    val industryCatalog: List<IndustryCatalogItem> = emptyList(),
    val manualEventError: String? = null,
    val lastNotificationHint: String? = null,
)

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val db = AppDatabase.getInstance(application)
    private val settingsStore = SettingsDataStore(application)
    private val portfolioRepo = PortfolioRepository(db.stockDao())
    private val premarketRepo = PremarketBriefingRepository(db.stockDao(), db.premarketDao())
    private val marketRepo = MarketDataRepository()
    private val aiRepo: AiStrategyRepository = PlaceholderAiStrategyRepository()
    private val alertEngine = AlertEvaluatorEngine(application, portfolioRepo, marketRepo)

    val preferences: StateFlow<UserPreferences> = settingsStore.preferencesFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), UserPreferences())

    val watchlist: StateFlow<List<WatchlistEntity>> = portfolioRepo.watchlistFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    val holdingsRaw: StateFlow<List<HoldingEntity>> = portfolioRepo.holdingsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    val alerts: StateFlow<List<AlertRuleEntity>> = portfolioRepo.alertsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    val alertLogs: StateFlow<List<AlertLogEntity>> = portfolioRepo.alertLogsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    private val _indices = MutableStateFlow<List<StockQuote>>(emptyList())
    val indices: StateFlow<List<StockQuote>> = _indices.asStateFlow()

    private val _quotesMap = MutableStateFlow<Map<String, StockQuote>>(emptyMap())
    val quotesMap: StateFlow<Map<String, StockQuote>> = _quotesMap.asStateFlow()

    private val _priceDirections = MutableStateFlow<Map<String, Int>>(emptyMap())
    val priceDirections: StateFlow<Map<String, Int>> = _priceDirections.asStateFlow()

    private val _lastSyncLabel = MutableStateFlow("连接行情中...")
    val lastSyncLabel: StateFlow<String> = _lastSyncLabel.asStateFlow()

    private val _marketError = MutableStateFlow<String?>(null)
    val marketError: StateFlow<String?> = _marketError.asStateFlow()

    private val _isRefreshing = MutableStateFlow(false)
    val isRefreshing: StateFlow<Boolean> = _isRefreshing.asStateFlow()

    private val _screenerPreset = MutableStateFlow(ScreenerPreset.HOT_GAINERS)
    val screenerPreset: StateFlow<ScreenerPreset> = _screenerPreset.asStateFlow()

    private val _screenerQuotes = MutableStateFlow<List<StockQuote>>(emptyList())
    val screenerQuotes: StateFlow<List<StockQuote>> = _screenerQuotes.asStateFlow()

    private val _isScreenerLoading = MutableStateFlow(false)
    val isScreenerLoading: StateFlow<Boolean> = _isScreenerLoading.asStateFlow()

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _searchResults = MutableStateFlow<List<StockSearchResult>>(emptyList())
    val searchResults: StateFlow<List<StockSearchResult>> = _searchResults.asStateFlow()

    private val _isSearching = MutableStateFlow(false)
    val isSearching: StateFlow<Boolean> = _isSearching.asStateFlow()

    private val _newsFilter = MutableStateFlow(NewsFilter.ALL)
    val newsFilter: StateFlow<NewsFilter> = _newsFilter.asStateFlow()

    private val _newsItems = MutableStateFlow<List<StockNewsItem>>(emptyList())
    val newsItems: StateFlow<List<StockNewsItem>> = _newsItems.asStateFlow()

    private val _isNewsLoading = MutableStateFlow(false)
    val isNewsLoading: StateFlow<Boolean> = _isNewsLoading.asStateFlow()

    private val _portfolioBriefing = MutableStateFlow<AsyncUiState<PortfolioBriefing>>(AsyncUiState.Idle)
    val portfolioBriefing: StateFlow<AsyncUiState<PortfolioBriefing>> = _portfolioBriefing.asStateFlow()

    private val _detailState = MutableStateFlow(StockDetailUiState())
    val detailState: StateFlow<StockDetailUiState> = _detailState.asStateFlow()

    private val _triggeredBanner = MutableStateFlow<TriggeredAlertEvent?>(null)
    val triggeredBanner: StateFlow<TriggeredAlertEvent?> = _triggeredBanner.asStateFlow()

    private val _sessionStatus = MutableStateFlow(AShareTradingSessionHelper.getSessionStatus())
    val sessionStatus: StateFlow<AShareSessionStatus> = _sessionStatus.asStateFlow()

    private val _actionFeedbackMessage = MutableStateFlow<String?>(null)
    val actionFeedbackMessage: StateFlow<String?> = _actionFeedbackMessage.asStateFlow()

    private val _replayState = MutableStateFlow(ReplayUiState())
    val replayState: StateFlow<ReplayUiState> = _replayState.asStateFlow()

    private val _premarketState = MutableStateFlow(PremarketBriefingUiState())
    val premarketState: StateFlow<PremarketBriefingUiState> = _premarketState.asStateFlow()

    val holdingsWithQuotes: StateFlow<List<HoldingWithQuote>> = combine(
        holdingsRaw,
        quotesMap
    ) { raw, quotes ->
        raw.map { h ->
            HoldingWithQuote(
                id = h.id,
                symbol = h.symbol,
                code = h.code,
                name = h.name,
                shares = h.shares,
                costPrice = h.costPrice,
                targetTakeProfit = h.targetTakeProfit,
                targetStopLoss = h.targetStopLoss,
                notes = h.notes,
                quote = quotes[h.symbol]
            )
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    val portfolioSummary: StateFlow<PortfolioSummary> = combine(holdingsWithQuotes) { arr ->
        val list = arr[0]
        val totalMv = list.sumOf { it.marketValue }
        val totalCost = list.sumOf { it.totalCost }
        val totalPnl = list.sumOf { it.totalPnl }
        val todayPnl = list.sumOf { it.todayPnl }
        val pct = if (totalCost > 0) (totalPnl / totalCost) * 100.0 else 0.0
        PortfolioSummary(
            totalMarketValue = totalMv,
            totalCost = totalCost,
            totalPnl = totalPnl,
            totalPnlPct = pct,
            todayPnl = todayPnl,
            holdingCount = list.size
        )
    }.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5000L),
        PortfolioSummary(0.0, 0.0, 0.0, 0.0, 0.0, 0)
    )

    private var searchJob: Job? = null
    private var detailLoadJob: Job? = null
    private var replayLoadJob: Job? = null
    private var premarketRefreshJob: Job? = null
    private var premarketRefreshSeq: Long = 0L
    private var premarketMutationSeq: Long = 0L
    private var hasInitializedPremarketSession = false
    private var replayRequestSeq: Long = 0L
    private val indicatorCache = mutableMapOf<String, TechnicalIndicators>()
    private val timeFormat = SimpleDateFormat("HH:mm:ss", Locale.CHINA)

    init {
        NotificationHelper.ensureChannels(application)
        viewModelScope.launch {
            val prefs = settingsStore.preferencesFlow.first()
            AlertCheckWorker.scheduleOrUpdate(application, prefs.backgroundPushEnabled)
            PremarketBriefingWorker.scheduleOrUpdate(application, prefs.premarketBriefingNotifyEnabled)
        }
        viewModelScope.launch {
            premarketRepo.industryCatalogFlow.collect { catalog ->
                _premarketState.update { it.copy(industryCatalog = catalog) }
            }
        }
        startPollingLoop()
        loadScreener(_screenerPreset.value)
        refreshAggregatedNews()
    }

    private fun startPollingLoop() {
        viewModelScope.launch {
            while (isActive) {
                refreshMarketQuotes()
                val intervalSec = preferences.value.refreshIntervalSeconds.coerceIn(5, 60)
                delay(intervalSec * 1000L)
            }
        }
    }

    fun refreshNow() {
        viewModelScope.launch {
            refreshMarketQuotes()
        }
    }

    private suspend fun refreshMarketQuotes() {
        _isRefreshing.value = true
        _sessionStatus.value = AShareTradingSessionHelper.getSessionStatus()
        try {
            val watchSyms = portfolioRepo.getWatchlistOnce().map { it.symbol }
            val holdSyms = portfolioRepo.getHoldingsOnce().map { it.symbol }
            val alertSyms = portfolioRepo.getEnabledAlertsOnce().map { it.symbol }
            val detailSym = _detailState.value.symbol.takeIf { it.isNotBlank() }

            val allSymbols = (watchSyms + holdSyms + alertSyms + listOfNotNull(detailSym)).distinct()

            val idxRes = marketRepo.fetchCoreIndices()
            idxRes.onSuccess { list ->
                if (list.isNotEmpty()) _indices.value = list
            }

            if (allSymbols.isNotEmpty()) {
                val quotesRes = marketRepo.fetchBatchQuotes(allSymbols)
                quotesRes.onSuccess { freshMap ->
                    val oldMap = _quotesMap.value
                    val dirs = mutableMapOf<String, Int>()
                    for ((sym, q) in freshMap) {
                        val prev = oldMap[sym]?.price
                        dirs[sym] = when {
                            prev == null || prev == q.price -> 0
                            q.price > prev -> 1
                            else -> -1
                        }
                    }
                    _priceDirections.value = dirs
                    _quotesMap.value = oldMap + freshMap
                    _marketError.value = null
                    _lastSyncLabel.value = "更新 ${timeFormat.format(Date())}"

                    // Keep StockDetail quote synchronized
                    val currentDetailSym = _detailState.value.symbol
                    if (currentDetailSym.isNotBlank()) {
                        freshMap[currentDetailSym]?.let { dq ->
                            _detailState.update { it.copy(quote = dq) }
                        }
                    }

                    // Evaluate buy/sell alerts against fresh quotes
                    val triggered = alertEngine.evaluate(
                        quotes = _quotesMap.value,
                        cachedIndicators = indicatorCache,
                        fetchMissingTechnicals = false,
                        tradingHoursOnly = preferences.value.tradingHoursOnlyAlerts
                    )
                    if (triggered.isNotEmpty()) {
                        _triggeredBanner.value = triggered.first()
                    }
                }.onFailure { err ->
                    _marketError.value = "行情请求异常：${err.localizedMessage ?: "网络不可用"}"
                }
            } else {
                _lastSyncLabel.value = "更新 ${timeFormat.format(Date())}"
            }
        } catch (e: CancellationException) {
            throw e
        } finally {
            _isRefreshing.value = false
        }
    }

    fun dismissTriggeredBanner() {
        _triggeredBanner.value = null
    }

    fun dismissActionFeedback() {
        _actionFeedbackMessage.value = null
    }

    fun onSearchQueryChanged(query: String) {
        _searchQuery.value = query
        searchJob?.cancel()
        if (query.isBlank()) {
            _searchResults.value = emptyList()
            _isSearching.value = false
            return
        }
        searchJob = viewModelScope.launch {
            delay(280L)
            _isSearching.value = true
            marketRepo.searchStocks(query)
                .onSuccess { _searchResults.value = it }
                .onFailure { _searchResults.value = emptyList() }
            _isSearching.value = false
        }
    }

    fun clearSearch() {
        _searchQuery.value = ""
        _searchResults.value = emptyList()
        _isSearching.value = false
    }

    fun selectScreenerPreset(preset: ScreenerPreset) {
        _screenerPreset.value = preset
        loadScreener(preset)
    }

    fun loadScreener(preset: ScreenerPreset = _screenerPreset.value) {
        viewModelScope.launch {
            _isScreenerLoading.value = true
            marketRepo.fetchMarketRank(preset)
                .onSuccess { list ->
                    _screenerQuotes.value = list
                    // Also seed into quotesMap for instant detail rendering
                    val merged = _quotesMap.value.toMutableMap()
                    list.forEach { merged[it.symbol] = it }
                    _quotesMap.value = merged
                }
            _isScreenerLoading.value = false
        }
    }

    fun addToWatchlist(symbol: String, code: String, name: String, sector: String = "A股自选") {
        viewModelScope.launch {
            portfolioRepo.addToWatchlist(symbol, code, name, sector)
            refreshMarketQuotes()
            refreshAggregatedNews()
        }
    }

    fun removeFromWatchlist(symbol: String) {
        viewModelScope.launch {
            portfolioRepo.removeFromWatchlist(symbol)
        }
    }

    fun saveHolding(
        id: Long = 0L,
        symbol: String,
        code: String,
        name: String,
        shares: Int,
        costPrice: Double,
        targetTakeProfit: Double?,
        targetStopLoss: Double?,
        notes: String = "",
        createAutoAlerts: Boolean = true,
    ) {
        viewModelScope.launch {
            val cleanSym = AShareMarket.toSymbol(symbol)
            portfolioRepo.saveHolding(
                id = id,
                symbol = cleanSym,
                code = code,
                name = name,
                shares = shares,
                costPrice = costPrice,
                targetTakeProfit = targetTakeProfit,
                targetStopLoss = targetStopLoss,
                notes = notes
            )
            if (createAutoAlerts) {
                if (targetTakeProfit != null && targetTakeProfit > 0.0) {
                    portfolioRepo.saveAlertRule(
                        symbol = cleanSym,
                        code = code,
                        name = name,
                        alertType = AlertType.SELL_ABOVE,
                        thresholdValue = targetTakeProfit
                    )
                }
                if (targetStopLoss != null && targetStopLoss > 0.0) {
                    portfolioRepo.saveAlertRule(
                        symbol = cleanSym,
                        code = code,
                        name = name,
                        alertType = AlertType.STOP_LOSS,
                        thresholdValue = targetStopLoss
                    )
                }
            }
            premarketMutationSeq++
            refreshMarketQuotes()
            refreshAggregatedNews()
            syncPremarketCachedSnapshotIfLoaded()
        }
    }

    fun deleteHolding(id: Long) {
        viewModelScope.launch {
            portfolioRepo.deleteHolding(id)
            premarketMutationSeq++
            syncPremarketCachedSnapshotIfLoaded()
        }
    }

    fun saveAlertRule(
        symbol: String,
        code: String,
        name: String,
        alertType: AlertType,
        thresholdValue: Double,
        triggerOnce: Boolean = true,
        cooldownMinutes: Int = 30,
    ) {
        viewModelScope.launch {
            portfolioRepo.saveAlertRule(
                symbol = symbol,
                code = code,
                name = name,
                alertType = alertType,
                thresholdValue = thresholdValue,
                triggerOnce = triggerOnce,
                cooldownMinutes = cooldownMinutes
            )
            refreshMarketQuotes()
        }
    }

    fun createAlertsFromAiStrategy(advice: AiStrategyAdvice) {
        viewModelScope.launch {
            val cleanSym = AShareMarket.toSymbol(advice.symbol)
            val code = AShareMarket.extractCode(cleanSym)
            var createdCount = 0

            advice.suggestedBuyPrice?.takeIf { it > 0.0 }?.let { buyPrice ->
                portfolioRepo.upsertAlertBySymbolAndType(
                    symbol = cleanSym,
                    code = code,
                    name = advice.stockName,
                    alertType = AlertType.BUY_BELOW,
                    thresholdValue = buyPrice,
                    triggerOnce = true
                )
                createdCount++
            }
            advice.suggestedTakeProfitPrice?.takeIf { it > 0.0 }?.let { tpPrice ->
                portfolioRepo.upsertAlertBySymbolAndType(
                    symbol = cleanSym,
                    code = code,
                    name = advice.stockName,
                    alertType = AlertType.SELL_ABOVE,
                    thresholdValue = tpPrice,
                    triggerOnce = true
                )
                createdCount++
            }
            advice.suggestedStopLossPrice?.takeIf { it > 0.0 }?.let { slPrice ->
                portfolioRepo.upsertAlertBySymbolAndType(
                    symbol = cleanSym,
                    code = code,
                    name = advice.stockName,
                    alertType = AlertType.STOP_LOSS,
                    thresholdValue = slPrice,
                    triggerOnce = true
                )
                createdCount++
            }

            if (createdCount > 0) {
                _actionFeedbackMessage.value =
                    "已为 ${advice.stockName} 一键生成 $createdCount 条单次预警线（买点/止盈/止损），已在图表中标出"
            }
        }
    }

    fun toggleAlertEnabled(id: Long, enabled: Boolean) {
        viewModelScope.launch {
            portfolioRepo.toggleAlertEnabled(id, enabled)
        }
    }

    fun deleteAlert(id: Long) {
        viewModelScope.launch {
            portfolioRepo.deleteAlert(id)
        }
    }

    fun clearAlertLogs() {
        viewModelScope.launch {
            portfolioRepo.clearAlertLogs()
        }
    }

    fun sendTestPushNotification() {
        viewModelScope.launch {
            val sampleQuote = _quotesMap.value.values.firstOrNull()
                ?: _indices.value.firstOrNull()
            val sym = sampleQuote?.symbol ?: "sh600519"
            val name = sampleQuote?.name ?: "贵州茅台"
            val code = sampleQuote?.code ?: "600519"
            val price = sampleQuote?.price ?: 1500.0
            val msg = "测试推送：$name($code) 当前参考价 ¥${String.format(Locale.CHINA, "%.2f", price)}，预警监控通道工作正常。"
            portfolioRepo.recordAlertTrigger(
                alertId = 0L,
                symbol = sym,
                name = name,
                alertType = AlertType.BUY_BELOW,
                triggerPrice = price,
                message = msg
            )
            NotificationHelper.postStockAlert(
                context = getApplication(),
                notificationId = (System.currentTimeMillis() % 100000).toInt(),
                symbol = sym,
                title = "系统推送测试 · $name",
                message = msg
            )
            _triggeredBanner.value = TriggeredAlertEvent(
                alertId = 0L,
                symbol = sym,
                name = name,
                alertType = AlertType.BUY_BELOW,
                title = "系统推送测试 · $name",
                message = msg,
                price = price
            )
        }
    }

    fun setNewsFilter(filter: NewsFilter) {
        _newsFilter.value = filter
    }

    fun refreshAggregatedNews() {
        viewModelScope.launch {
            _isNewsLoading.value = true
            val holdList = portfolioRepo.getHoldingsOnce().map { Triple(it.symbol, it.code, it.name) }
            val watchList = portfolioRepo.getWatchlistOnce().map { Triple(it.symbol, it.code, it.name) }
            val combined = (holdList + watchList).distinctBy { it.first }
            marketRepo.fetchNewsForStocks(combined)
                .onSuccess { list ->
                    _newsItems.value = list
                    generateBriefing(list)
                }
            _isNewsLoading.value = false
        }
    }

    private fun generateBriefing(news: List<StockNewsItem>) {
        viewModelScope.launch {
            _portfolioBriefing.value = AsyncUiState.Loading
            aiRepo.generatePortfolioBriefing(
                holdings = holdingsWithQuotes.value,
                watchlistQuotes = _quotesMap.value.values.toList(),
                recentNews = news
            ).onSuccess { briefing ->
                _portfolioBriefing.value = AsyncUiState.Success(briefing)
            }.onFailure { err ->
                _portfolioBriefing.value = AsyncUiState.Error(err.localizedMessage ?: "早报生成失败")
            }
        }
    }

    fun openStockDetail(symbol: String, fallbackName: String = "") {
        val cleanSym = AShareMarket.toSymbol(symbol)
        val cachedQuote = _quotesMap.value[cleanSym]
        _detailState.value = StockDetailUiState(
            symbol = cleanSym,
            fallbackName = fallbackName.ifBlank { cachedQuote?.name.orEmpty() },
            quote = cachedQuote,
            period = KlinePeriod.DAY,
            isChartLoading = true,
            isNewsLoading = true,
            aiStrategyState = AsyncUiState.Idle
        )
        loadDetailData(cleanSym, KlinePeriod.DAY, alsoLoadNews = true)
    }

    fun changeDetailPeriod(period: KlinePeriod) {
        val sym = _detailState.value.symbol
        if (sym.isBlank()) return
        _detailState.update { it.copy(period = period, isChartLoading = true, chartError = null) }
        loadDetailData(sym, period, alsoLoadNews = false)
    }

    private fun loadDetailData(symbol: String, period: KlinePeriod, alsoLoadNews: Boolean) {
        detailLoadJob?.cancel()
        detailLoadJob = viewModelScope.launch {
            // Ensure quote is fresh
            if (_detailState.value.quote == null) {
                marketRepo.fetchBatchQuotes(listOf(symbol)).onSuccess { map ->
                    map[symbol]?.let { q ->
                        _quotesMap.update { it + (symbol to q) }
                        _detailState.update { it.copy(quote = q, fallbackName = q.name) }
                    }
                }
            }

            if (period == KlinePeriod.MINUTE) {
                marketRepo.fetchMinuteChart(symbol)
                    .onSuccess { pts ->
                        _detailState.update {
                            it.copy(
                                minutePoints = pts,
                                isChartLoading = false,
                                chartError = if (pts.isEmpty()) "暂无分时数据（非交易时段或接口限流）" else null
                            )
                        }
                    }
                    .onFailure { err ->
                        _detailState.update {
                            it.copy(isChartLoading = false, chartError = err.localizedMessage ?: "分时加载失败")
                        }
                    }
            } else {
                marketRepo.fetchKline(symbol, period, 90)
                    .onSuccess { bars ->
                        val indicators = TechnicalIndicatorCalculator.calculateIndicators(bars)
                        if (period == KlinePeriod.DAY) {
                            indicatorCache[symbol] = indicators
                        }
                        _detailState.update {
                            it.copy(
                                klineBars = bars,
                                indicators = indicators,
                                isChartLoading = false,
                                chartError = if (bars.isEmpty()) "暂无K线数据" else null
                            )
                        }
                    }
                    .onFailure { err ->
                        _detailState.update {
                            it.copy(isChartLoading = false, chartError = err.localizedMessage ?: "K线加载失败")
                        }
                    }
            }

            if (alsoLoadNews) {
                val stockName = _detailState.value.quote?.name ?: _detailState.value.fallbackName
                marketRepo.fetchSingleStockNews(symbol, stockName)
                    .onSuccess { news ->
                        _detailState.update { it.copy(stockNews = news, isNewsLoading = false) }
                    }
                    .onFailure {
                        _detailState.update { it.copy(isNewsLoading = false) }
                    }
            }
        }
    }

    fun generateDetailAiStrategy() {
        val state = _detailState.value
        val quote = state.quote ?: return
        viewModelScope.launch {
            _detailState.update { it.copy(aiStrategyState = AsyncUiState.Loading) }
            val indicators = state.indicators ?: run {
                val daily = marketRepo.fetchKline(quote.symbol, KlinePeriod.DAY, 60).getOrDefault(emptyList())
                TechnicalIndicatorCalculator.calculateIndicators(daily)
            }
            val holding = holdingsWithQuotes.value.firstOrNull { it.symbol == quote.symbol }
            aiRepo.generateStockStrategy(
                quote = quote,
                indicators = indicators,
                holding = holding,
                recentNews = state.stockNews
            ).onSuccess { advice ->
                _detailState.update { it.copy(aiStrategyState = AsyncUiState.Success(advice)) }
            }.onFailure { err ->
                _detailState.update {
                    it.copy(aiStrategyState = AsyncUiState.Error(err.localizedMessage ?: "策略分析失败"))
                }
            }
        }
    }

    fun setRedUpGreenDown(enabled: Boolean) {
        viewModelScope.launch { settingsStore.setRedUpGreenDown(enabled) }
    }

    fun setRefreshIntervalSeconds(seconds: Int) {
        viewModelScope.launch { settingsStore.setRefreshIntervalSeconds(seconds) }
    }

    fun setBackgroundPushEnabled(enabled: Boolean) {
        viewModelScope.launch {
            settingsStore.setBackgroundPushEnabled(enabled)
            AlertCheckWorker.scheduleOrUpdate(getApplication(), enabled)
        }
    }

    fun setTradingHoursOnlyAlerts(enabled: Boolean) {
        viewModelScope.launch { settingsStore.setTradingHoursOnlyAlerts(enabled) }
    }

    fun setPremarketBriefingNotifyEnabled(enabled: Boolean) {
        viewModelScope.launch {
            settingsStore.setPremarketBriefingNotifyEnabled(enabled)
            PremarketBriefingWorker.scheduleOrUpdate(getApplication(), enabled)
            _premarketState.update {
                it.copy(
                    lastNotificationHint = if (enabled) {
                        "已开启盘前简报通知（仅交易日 07:30–09:30 检查官方新事件，每日最多 1 条）"
                    } else {
                        "已关闭盘前简报后台通知"
                    }
                )
            }
        }
    }

    // --- Premarket Risk Briefing Actions ---

    private suspend fun syncPremarketCachedSnapshotIfLoaded() {
        if (!hasInitializedPremarketSession && _premarketState.value.snapshot == null) return
        val cached = runCatching { premarketRepo.loadCachedSnapshot() }.getOrNull() ?: return
        _premarketState.update { it.copy(snapshot = cached) }
    }

    fun openPremarketBriefing() {
        viewModelScope.launch {
            val cached = runCatching { premarketRepo.loadCachedSnapshot() }.getOrNull()
            if (cached != null) {
                _premarketState.update {
                    it.copy(
                        snapshot = cached,
                        isLoading = false,
                        errorMessage = null
                    )
                }
            }
            if (!hasInitializedPremarketSession) {
                hasInitializedPremarketSession = true
                refreshPremarketBriefing(forceCatalogRefresh = false)
            }
        }
    }

    fun refreshPremarketBriefing(forceCatalogRefresh: Boolean = false) {
        premarketRefreshJob?.cancel()
        val reqSeq = ++premarketRefreshSeq
        premarketRefreshJob = viewModelScope.launch {
            val hasSnapshot = _premarketState.value.snapshot != null
            _premarketState.update {
                it.copy(
                    isLoading = !hasSnapshot,
                    isRefreshing = true,
                    errorMessage = null
                )
            }
            runCatching {
                premarketRepo.refreshBriefing(forceCatalogRefresh = forceCatalogRefresh)
            }.onSuccess { result ->
                if (reqSeq != premarketRefreshSeq) return@launch
                _premarketState.update {
                    it.copy(
                        isLoading = false,
                        isRefreshing = false,
                        errorMessage = null,
                        snapshot = result.snapshot
                    )
                }

                val notifyEnabled = preferences.value.premarketBriefingNotifyEnabled
                val canPost = NotificationHelper.canPostPremarketBriefing(getApplication())
                val latestHoldings = premarketRepo.getCurrentHoldingsConfig()
                val notifyOutcome = runCatching {
                    premarketRepo.maybeNotifyInBriefingWindow(
                        freshOfficialEvents = result.freshOfficialEvents,
                        holdings = latestHoldings,
                        notifyEnabled = notifyEnabled,
                        hasPermission = canPost
                    ) { title, message ->
                        NotificationHelper.postPremarketBriefing(getApplication(), title, message)
                    }
                }.getOrNull()

                if (reqSeq != premarketRefreshSeq) return@launch
                val hint = when (notifyOutcome) {
                    is BriefingNotificationResult.Sent -> "已发送今日盘前简报通知（${notifyOutcome.beijingDate}）"
                    BriefingNotificationResult.PermissionDenied -> "检测到匹配官方新事件，但系统通知或盘前简报渠道未开启"
                    BriefingNotificationResult.DeliveryFailed -> "检测到匹配官方新事件，但通知发送失败（已保留今日通知配额）"
                    else -> _premarketState.value.lastNotificationHint
                }
                _premarketState.update { it.copy(lastNotificationHint = hint) }
            }.onFailure { err ->
                if (err is CancellationException) throw err
                if (reqSeq != premarketRefreshSeq) return@launch
                _premarketState.update {
                    it.copy(
                        isLoading = false,
                        isRefreshing = false,
                        errorMessage = err.localizedMessage ?: "盘前简报刷新失败，请重试"
                    )
                }
            }
        }
    }

    fun setHoldingPremarketIndustry(symbol: String, bkCode: String?, industryName: String?) {
        viewModelScope.launch {
            premarketMutationSeq++
            premarketRepo.setHoldingPrimaryIndustry(symbol, bkCode, industryName)
            val cached = runCatching { premarketRepo.loadCachedSnapshot() }.getOrNull()
            if (cached != null) {
                _premarketState.update { it.copy(snapshot = cached) }
            }
            if (!bkCode.isNullOrBlank()) {
                refreshPremarketBriefing(forceCatalogRefresh = false)
            }
        }
    }

    fun toggleHoldingPremarketTheme(symbol: String, theme: MacroTheme) {
        viewModelScope.launch {
            premarketMutationSeq++
            premarketRepo.toggleHoldingTheme(symbol, theme)
            val cached = runCatching { premarketRepo.loadCachedSnapshot() }.getOrNull()
            if (cached != null) {
                _premarketState.update { it.copy(snapshot = cached) }
            }
        }
    }

    fun clearManualBriefingEventError() {
        _premarketState.update { it.copy(manualEventError = null) }
    }

    fun addManualBriefingEvent(
        title: String,
        dateIso: String,
        httpsUrl: String,
        themes: Set<MacroTheme>,
        onSuccess: () -> Unit,
    ) {
        viewModelScope.launch {
            premarketRepo.addManualEvent(
                title = title,
                dateIso = dateIso,
                httpsUrl = httpsUrl,
                themes = themes
            ).onSuccess {
                premarketMutationSeq++
                val cached = runCatching { premarketRepo.loadCachedSnapshot() }.getOrNull()
                _premarketState.update {
                    it.copy(
                        snapshot = cached ?: it.snapshot,
                        manualEventError = null
                    )
                }
                _actionFeedbackMessage.value = "已保存手动事件（仅在简报内展示，不纳入通知推送）"
                onSuccess()
            }.onFailure { err ->
                _premarketState.update {
                    it.copy(manualEventError = err.localizedMessage ?: "保存失败，请检查输入")
                }
            }
        }
    }

    fun deleteManualBriefingEvent(dedupeKey: String) {
        viewModelScope.launch {
            premarketMutationSeq++
            premarketRepo.deleteManualEvent(dedupeKey)
            val cached = runCatching { premarketRepo.loadCachedSnapshot() }.getOrNull()
            if (cached != null) {
                _premarketState.update { it.copy(snapshot = cached) }
            }
        }
    }

    // --- Isolated Historical Replay State (never reads/writes alerts or holdings) ---

    fun openHistoricalReplay(symbol: String, fallbackName: String = "") {
        val cleanSym = AShareMarket.toSymbol(symbol)
        val code = AShareMarket.extractCode(cleanSym)
        val resolvedName = fallbackName.ifBlank {
            _quotesMap.value[cleanSym]?.name ?: _detailState.value.quote?.name ?: code
        }
        replayLoadJob?.cancel()
        val reqSeq = ++replayRequestSeq
        _replayState.value = ReplayUiState(
            symbol = cleanSym,
            code = code,
            stockName = resolvedName,
            isLoading = true,
            errorMessage = null,
            dataset = null,
            session = null,
            setupErrorMessage = null
        )
        loadReplayBars(cleanSym, reqSeq)
    }

    fun retryHistoricalReplay() {
        val current = _replayState.value
        if (current.symbol.isBlank()) return
        replayLoadJob?.cancel()
        val reqSeq = ++replayRequestSeq
        _replayState.update {
            it.copy(
                isLoading = true,
                errorMessage = null,
                session = null,
                setupErrorMessage = null
            )
        }
        loadReplayBars(current.symbol, reqSeq)
    }

    private fun loadReplayBars(symbol: String, reqSeq: Long) {
        replayLoadJob = viewModelScope.launch {
            val result = marketRepo.fetchReplayForwardDailyKline(symbol)
            // Discard stale async results if symbol changed, restarted, or left replay
            if (reqSeq != replayRequestSeq || _replayState.value.symbol != symbol) return@launch
            result.onSuccess { dataset ->
                _replayState.update {
                    it.copy(
                        isLoading = false,
                        errorMessage = null,
                        dataset = dataset,
                        session = null,
                        setupErrorMessage = null
                    )
                }
            }.onFailure { err ->
                _replayState.update {
                    it.copy(
                        isLoading = false,
                        errorMessage = err.localizedMessage ?: "前复权日K线加载失败，请重试",
                        dataset = null,
                        session = null
                    )
                }
            }
        }
    }

    fun startHistoricalReplay(
        startIndex: Int,
        stopLossPrice: Double?,
        takeProfitPrice: Double?,
    ) {
        val current = _replayState.value
        val bars = current.dataset?.bars.orEmpty()
        when (val validation = HistoricalReplayEngine.startReplay(bars, startIndex, stopLossPrice, takeProfitPrice)) {
            is ReplaySetupValidation.Valid -> {
                _replayState.update {
                    it.copy(
                        session = validation.session,
                        setupErrorMessage = null
                    )
                }
            }
            is ReplaySetupValidation.Invalid -> {
                _replayState.update {
                    it.copy(setupErrorMessage = validation.message)
                }
            }
        }
    }

    fun advanceReplayNextDay() {
        _replayState.update { state ->
            val currentSession = state.session ?: return@update state
            state.copy(session = HistoricalReplayEngine.advanceNextDay(currentSession))
        }
    }

    fun restartHistoricalReplay() {
        _replayState.update {
            it.copy(
                session = null,
                setupErrorMessage = null
            )
        }
    }

    fun clearHistoricalReplay() {
        replayLoadJob?.cancel()
        replayRequestSeq++
        _replayState.value = ReplayUiState()
    }
}
