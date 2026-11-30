package com.example.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.example.alerts.AlertCheckWorker
import com.example.alerts.PremarketBriefingWorker
import com.example.data.local.AlertLogEntity
import com.example.data.local.AlertRuleEntity
import com.example.data.local.HoldingEntity
import com.example.data.local.SettingsDataStore
import com.example.data.local.UserPreferences
import com.example.data.local.WatchlistEntity
import com.example.data.repository.AiStrategyRepository
import com.example.data.repository.PlaceholderAiStrategyRepository
import com.example.BuildConfig
import com.example.data.server.AccountSnapshot
import com.example.data.server.INBOX_PAGE_SIZE
import com.example.data.server.InboxPage
import com.example.data.server.ServerApi
import com.example.data.server.ServerMessage
import com.example.data.server.ServerRead
import com.example.data.server.ServerResponseException
import com.example.data.server.ServerSession
import com.example.data.server.ServerSessionStore
import com.example.data.server.ServerSettings
import com.example.data.server.serverEndpoint
import com.example.data.server.serverResult
import com.example.domain.indicators.TechnicalIndicatorCalculator
import com.example.domain.journal.JournalSnapshot
import com.example.domain.journal.TradeFeeInput
import com.example.domain.journal.TradeFillInput
import com.example.domain.journal.TradePlanInput
import com.example.domain.journal.TradeReviewInput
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
import com.example.domain.starter.StarterAssessment
import com.example.domain.starter.StarterCheckInput
import com.example.domain.starter.StarterRules
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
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
    val chartCacheLabel: String? = null,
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
    val cacheLabel: String? = null,
)

data class PremarketBriefingUiState(
    val isLoading: Boolean = false,
    val isRefreshing: Boolean = false,
    val errorMessage: String? = null,
    val snapshot: PremarketBriefingSnapshot? = null,
    val industryCatalog: List<IndustryCatalogItem> = emptyList(),
    val manualEventError: String? = null,
)

internal data class ServerAccountUiState(
    val checking: Boolean = true,
    val endpoint: String = BuildConfig.STOCK_SERVER_URL,
    val username: String = "",
    val scopeId: String? = null,
    val error: String? = null,
)

internal data class InboxUiState(
    val page: InboxPage = InboxPage(),
    val canLoadOlder: Boolean = false,
    val loadingOlder: Boolean = false,
    val error: String? = null,
)

internal data class JournalCoachUiState(
    val mode: String = "PAPER",
    val snapshot: JournalSnapshot? = null,
    val staleAt: Long? = null,
    val loading: Boolean = true,
    val writing: Boolean = false,
    val readError: String? = null,
    val writeError: String? = null,
    val completedWrites: Long = 0L,
    val confirmedJournalRequests: Set<String> = emptySet(),
) {
    val canWrite: Boolean
        get() = !writing && !loading && snapshot != null && staleAt == null && readError == null
}

internal data class StarterRulesUiState(
    val ticket: StarterCheckTicket? = null,
    val loading: Boolean = false,
    val assessment: StarterAssessment? = null,
    val error: String? = null,
)

class MainViewModel(
    application: Application,
    private val savedState: SavedStateHandle,
) : AndroidViewModel(application) {

    private val settingsStore = SettingsDataStore(application)
    private val sessionStore = ServerSessionStore(application)
    private val aiRepo: AiStrategyRepository = PlaceholderAiStrategyRepository()
    private var accountSession: ServerSession? = null
    private var accountApi: ServerApi? = null
    private var accountScope: CoroutineScope? = null
    private val serverApi: ServerApi get() = checkNotNull(accountApi)
    private var foreground = false
    private var foregroundJob: Job? = null
    private val stateLock = Mutex()
    private val marketLock = Mutex()
    private val inboxLock = Mutex()

    private val _serverAccount = MutableStateFlow(ServerAccountUiState())
    internal val serverAccount = _serverAccount.asStateFlow()
    private val _connectionProblem = MutableStateFlow<String?>(null)
    val connectionProblem = _connectionProblem.asStateFlow()
    private val _inbox = MutableStateFlow(InboxUiState())
    internal val inbox = _inbox.asStateFlow()
    private val _journalCoach = MutableStateFlow(JournalCoachUiState())
    internal val journalCoach = _journalCoach.asStateFlow()
    private var journalReadJob: Job? = null
    private var journalWriteJob: Job? = null
    private var journalEpoch = 0L
    private var journalDrafts: JournalDraftStorage? = null

    internal val tradingSystem = TradingSystemController(savedState)

    private val _starterRules = MutableStateFlow(StarterRulesUiState())
    internal val starterRules = _starterRules.asStateFlow()
    private val starterCheckGate = StarterCheckGate()
    private var starterCheckJob: Job? = null

    private val accountSnapshot = MutableStateFlow<AccountSnapshot?>(null)

    val preferences: StateFlow<UserPreferences> = combine(
        settingsStore.preferencesFlow, accountSnapshot
    ) { local, account ->
        val remote = account?.settings ?: ServerSettings()
        local.copy(
            tradingHoursOnlyAlerts = remote.tradingHoursOnlyAlerts,
            backgroundPushEnabled = remote.backgroundPushEnabled,
            premarketBriefingNotifyEnabled = remote.premarketBriefingNotifyEnabled,
        )
    }.stateIn(viewModelScope, SharingStarted.Eagerly, UserPreferences())

    val watchlist: StateFlow<List<WatchlistEntity>> = accountSnapshot.map { it?.watchlist.orEmpty() }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val holdingsRaw: StateFlow<List<HoldingEntity>> = accountSnapshot.map { it?.holdings.orEmpty() }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val alerts: StateFlow<List<AlertRuleEntity>> = accountSnapshot.map { it?.alerts.orEmpty() }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val alertLogs: StateFlow<List<AlertLogEntity>> = accountSnapshot.map { it?.alertLogs.orEmpty() }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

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
    private var screenerJob: Job? = null
    private var newsJob: Job? = null
    private var detailLoadJob: Job? = null
    private var detailNewsJob: Job? = null
    private var replayLoadJob: Job? = null
    private var premarketRefreshJob: Job? = null
    private var premarketRefreshSeq: Long = 0L
    private var replayRequestSeq: Long = 0L
    private val timeFormat = SimpleDateFormat("HH:mm:ss", Locale.CHINA)
    private val dateTimeFormat = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.CHINA)

    init {
        AlertCheckWorker.cancelLegacyWork(application)
        PremarketBriefingWorker.cancelLegacyWork(application)
        viewModelScope.launch {
            val previous = withContext(Dispatchers.IO) {
                sessionStore.load()?.takeIf { serverEndpoint(it.endpoint, BuildConfig.DEBUG) != null }
                    ?: run {
                        sessionStore.clearCredentials()
                        sessionStore.clearOrphanedSnapshots()
                        null
                    }
            }
            if (previous == null) {
                clearSavedJournalDrafts()
                _serverAccount.update { it.copy(checking = false) }
            } else {
                activateSession(previous)
            }
        }
    }

    internal fun signIn(endpoint: String, username: String, password: String) {
        if (_serverAccount.value.checking || accountSession != null) return
        val target = serverEndpoint(endpoint, BuildConfig.DEBUG)
        if (target == null || username.isBlank() || password.isEmpty()) {
            _serverAccount.update { it.copy(error = "请输入有效的服务器地址、账号和密码") }
            return
        }
        _serverAccount.value = ServerAccountUiState(
            checking = true, endpoint = target.toString(), username = username.trim()
        )
        viewModelScope.launch {
            serverResult {
                val session = ServerApi.login(target, username.trim(), password)
                withContext(Dispatchers.IO) { sessionStore.save(session) }
                session
            }.onSuccess(::activateSession).onFailure { error ->
                _serverAccount.update {
                    it.copy(
                        checking = false,
                        error = if (error is ServerResponseException && error.status == 401) {
                            "账号或密码错误"
                        } else {
                            "登录失败：${error.localizedMessage ?: "无法连接服务器"}"
                        }
                    )
                }
            }
        }
    }

    private fun activateSession(session: ServerSession) {
        val endpoint = serverEndpoint(session.endpoint, BuildConfig.DEBUG) ?: return
        val api = ServerApi(endpoint, session.token, sessionStore.cacheFor(session)) {
            if (accountSession?.scopeId == session.scopeId) endSession(expired = true)
        }
        clearSavedJournalDrafts(keepScopeId = session.scopeId)
        val drafts = JournalDraftStorage(session.scopeId, { savedState.get<ArrayList<String>>(it) }, savedState::keys) { key, value ->
            if (value == null) savedState.remove<ArrayList<String>>(key) else savedState[key] = value
        }
        journalDrafts = drafts
        _journalCoach.value = JournalCoachUiState(
            mode = drafts.mode(),
            completedWrites = drafts.completedWrites(),
            confirmedJournalRequests = drafts.confirmedRequests(),
        )
        accountSession = session
        accountApi = api
        accountScope = CoroutineScope(
            viewModelScope.coroutineContext + SupervisorJob(viewModelScope.coroutineContext[Job])
        )
        tradingSystem.clearSavedDrafts(keepScopeId = session.scopeId)
        attachTradingSystem()
        _serverAccount.value = ServerAccountUiState(
            checking = false, endpoint = session.endpoint, username = session.username, scopeId = session.scopeId
        )
        launchAccount {
            api.cachedState()?.takeIf { accountSnapshot.value == null }?.let(::applyAccountSnapshot)
        }
        startForegroundRefresh()
    }

    internal fun signOut() = endSession(expired = false)

    private fun endSession(expired: Boolean) {
        val oldApi = accountApi ?: return
        accountScope?.cancel()
        accountScope = null
        accountApi = null
        accountSession = null
        foregroundJob = null
        sessionStore.clearCredentials()
        clearAccountUi()
        _serverAccount.update {
            it.copy(
                checking = false,
                scopeId = null,
                error = if (expired) "会话已失效，请重新登录" else null,
            )
        }
        viewModelScope.launch {
            withContext(Dispatchers.IO) { oldApi.clearCache() }
            if (!expired) serverResult { oldApi.logout() }
        }
    }

    private fun clearAccountUi() {
        accountSnapshot.value = null
        _connectionProblem.value = null
        _inbox.value = InboxUiState()
        journalReadJob?.cancel()
        journalWriteJob?.cancel()
        journalReadJob = null
        journalWriteJob = null
        journalEpoch++
        journalDrafts = null
        tradingSystem.reset()
        tradingSystem.clearSavedDrafts()
        invalidateStarterCheck()
        clearSavedJournalDrafts()
        _journalCoach.value = JournalCoachUiState()
        _indices.value = emptyList()
        _quotesMap.value = emptyMap()
        _priceDirections.value = emptyMap()
        _lastSyncLabel.value = "连接行情中..."
        _marketError.value = null
        _isRefreshing.value = false
        _screenerPreset.value = ScreenerPreset.HOT_GAINERS
        _screenerQuotes.value = emptyList()
        _isScreenerLoading.value = false
        clearSearch()
        _newsFilter.value = NewsFilter.ALL
        _newsItems.value = emptyList()
        _isNewsLoading.value = false
        _portfolioBriefing.value = AsyncUiState.Idle
        _detailState.value = StockDetailUiState()
        clearHistoricalReplay()
        premarketRefreshSeq++
        _premarketState.value = PremarketBriefingUiState()
        _actionFeedbackMessage.value = null
    }

    private fun launchAccount(block: suspend CoroutineScope.() -> Unit) {
        accountScope?.launch(block = block)
    }

    internal fun setForeground(active: Boolean) {
        if (foreground == active) return
        foreground = active
        if (active) {
            startForegroundRefresh()
        } else {
            foregroundJob?.cancel()
            foregroundJob = null
        }
    }

    private fun startForegroundRefresh() {
        if (!foreground || foregroundJob?.isActive == true) return
        val refreshInitialViews = accountSnapshot.value == null || _screenerQuotes.value.isEmpty()
        foregroundJob = accountScope?.launch {
            launch {
                while (isActive) {
                    refreshInbox()
                    delay(10_000L)
                }
            }
            launch {
                var firstRefresh = true
                while (isActive) {
                    refreshAccount()
                    if (firstRefresh && refreshInitialViews) {
                        loadScreener()
                        refreshAggregatedNews()
                    }
                    refreshMarketQuotes()
                    firstRefresh = false
                    delay(preferences.value.refreshIntervalSeconds.coerceIn(5, 60) * 1000L)
                }
            }
        }
    }

    fun refreshNow() = launchAccount {
        coroutineScope {
            launch { refreshInbox() }
            launch {
                refreshAccount()
                refreshMarketQuotes()
            }
        }
    }

    private suspend fun refreshAccount() = stateLock.withLock { refreshAccountLocked() }

    private suspend fun refreshAccountLocked() {
        serverResult { serverApi.getState() }
            .onSuccess(::applyAccountSnapshot)
            .onFailure {
                _connectionProblem.value = if (accountSnapshot.value != null) {
                    "服务器连接不可用 · 正在查看上次同步的数据"
                } else {
                    "服务器连接不可用 · 请检查连接后重试"
                }
            }
    }

    private fun applyAccountSnapshot(read: ServerRead<AccountSnapshot>) {
        accountSnapshot.value = read.value
        _connectionProblem.value =
            if (read.fromDeviceCache) "离线数据 · 同步于 ${dateTimeFormat.format(Date(read.asOf))}" else null
    }

    private fun cacheLabel(read: ServerRead<*>): String? =
        if (read.isStale) "缓存数据 · ${dateTimeFormat.format(Date(read.asOf))}" else null

    private suspend fun refreshMarketQuotes() = marketLock.withLock {
        _isRefreshing.value = true
        _sessionStatus.value = AShareTradingSessionHelper.getSessionStatus()
        try {
            val snapshot = accountSnapshot.value
            val watchSyms = snapshot?.watchlist.orEmpty().map { it.symbol }
            val holdSyms = snapshot?.holdings.orEmpty().map { it.symbol }
            val alertSyms = snapshot?.alerts.orEmpty().filter { it.isEnabled }.map { it.symbol }
            val detailSym = _detailState.value.symbol.takeIf { it.isNotBlank() }
            val symbols = (watchSyms + holdSyms + alertSyms + listOfNotNull(detailSym)).distinct()
            val api = serverApi
            val reads = mutableListOf<ServerRead<*>>()
            var error: Throwable? = null
            api.fetchCoreIndices().onSuccess { read ->
                reads += read
                if (read.value.isNotEmpty()) _indices.value = read.value
            }.onFailure { error = it }
            for (batch in symbols.chunked(400)) {
                api.fetchBatchQuotes(batch).onSuccess { read ->
                    reads += read
                    val freshMap = read.value
                    val oldMap = _quotesMap.value
                    val directions = freshMap.mapValues { (symbol, quote) ->
                        oldMap[symbol]?.let { quote.price.compareTo(it.price) } ?: 0
                    }
                    _priceDirections.value = _priceDirections.value + directions
                    _quotesMap.value = oldMap + freshMap
                    freshMap[_detailState.value.symbol]?.let { quote ->
                        _detailState.update { it.copy(quote = quote) }
                    }
                }.onFailure { error = it }
            }
            _marketError.value = error?.let { "行情请求异常：${it.localizedMessage ?: "网络不可用"}" }
            if (reads.isNotEmpty()) {
                val stale = reads.filter { it.isStale }
                val asOf = (stale.ifEmpty { reads }).minOf { it.asOf }
                val prefix = if (stale.isEmpty()) "更新" else "缓存"
                _lastSyncLabel.value = "$prefix ${timeFormat.format(Date(asOf))}"
            }
        } finally {
            _isRefreshing.value = false
        }
    }

    private suspend fun refreshInbox() = inboxLock.withLock { refreshInboxLocked() }

    private suspend fun refreshInboxLocked() {
        val current = _inbox.value
        serverResult { serverApi.getInbox() }.onSuccess { read ->
            if (read.fromDeviceCache) {
                val cached = if (current.page.items.isEmpty()) read.value else current.page
                _inbox.value = current.copy(
                    page = cached,
                    error = "正在查看上次同步的消息",
                )
                return
            }
            serverResult {
                read.value.refreshExpandedRange(current.page, current.canLoadOlder) { before ->
                    serverApi.getInbox(before).value
                }
            }.onSuccess { refreshed ->
                _inbox.value = current.copy(page = refreshed.page, canLoadOlder = refreshed.canLoadOlder, error = null)
            }.onFailure {
                _inbox.value = current.copy(error = "无法同步更早的消息，请重试")
            }
        }.onFailure {
            _inbox.update { it.copy(error = "无法刷新消息，请重试") }
        }
    }

    internal fun reloadInbox() = launchAccount { refreshInbox() }

    internal fun loadOlderMessages() = launchAccount {
        inboxLock.withLock {
            val current = _inbox.value
            if (!current.canLoadOlder) return@withLock
            val before = current.page.items.lastOrNull()?.id ?: return@withLock
            _inbox.update { it.copy(loadingOlder = true, error = null) }
            serverResult { serverApi.getInbox(before) }.onSuccess { read ->
                _inbox.update {
                    it.copy(
                        page = it.page.appendOlder(read.value),
                        canLoadOlder = read.value.items.count { message -> message.id < before } == INBOX_PAGE_SIZE,
                    )
                }
            }.onFailure {
                _inbox.update { it.copy(error = "无法加载更早的消息，请重试") }
            }
            _inbox.update { it.copy(loadingOlder = false) }
        }
    }

    internal fun openMessage(message: ServerMessage) {
        if (message.readAt != null) return
        changeInbox({
            if (_inbox.value.page.items.any { it.id == message.id && it.readAt == null }) {
                readMessage(message.id)
            }
        }) { it.id == message.id }
    }

    internal fun markMessagesRead(throughId: Long) =
        changeInbox({ readAllMessages(throughId) }) { it.id <= throughId }

    private fun changeInbox(
        write: suspend ServerApi.() -> Unit,
        markRead: ((ServerMessage) -> Boolean)? = null,
    ) = launchAccount {
        inboxLock.withLock {
            serverResult { serverApi.write() }.onSuccess {
                if (markRead != null) {
                    val now = System.currentTimeMillis()
                    _inbox.update { current ->
                        val items = current.page.items
                        val readCount = items.count { it.readAt == null && markRead(it) }
                        current.copy(page = current.page.copy(
                            items = items.map { if (it.readAt == null && markRead(it)) it.copy(readAt = now) else it },
                            unreadCount = (current.page.unreadCount - readCount).coerceAtLeast(0),
                        ))
                    }
                } else {
                    _actionFeedbackMessage.value = "测试消息已发送到消息收件箱"
                }
                refreshInboxLocked()
            }.onFailure { showServerError(it) }
        }
    }

    private fun showServerError(error: Throwable) {
        if (error is ServerResponseException && error.status == 401) return
        _actionFeedbackMessage.value = error.localizedMessage?.let { "服务器操作失败：$it" } ?: "服务器操作失败"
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
        searchJob = accountScope?.launch {
            delay(280L)
            _isSearching.value = true
            serverApi.searchStocks(query)
                .onSuccess { _searchResults.value = it.value }
                .onFailure { _searchResults.value = emptyList() }
            _isSearching.value = false
        }
    }

    fun clearSearch() {
        searchJob?.cancel()
        _searchQuery.value = ""
        _searchResults.value = emptyList()
        _isSearching.value = false
    }

    fun selectScreenerPreset(preset: ScreenerPreset) {
        _screenerPreset.value = preset
        loadScreener(preset)
    }

    fun loadScreener(preset: ScreenerPreset = _screenerPreset.value) {
        screenerJob?.cancel()
        screenerJob = accountScope?.launch {
            _isScreenerLoading.value = true
            serverApi.fetchMarketRank(preset)
                .onSuccess { read ->
                    val list = read.value
                    _screenerQuotes.value = list
                    _quotesMap.update { quotes ->
                        if (read.isStale) list.associateBy { it.symbol } + quotes
                        else quotes + list.associateBy { it.symbol }
                    }
                }
            _isScreenerLoading.value = false
        }
    }

    fun addToWatchlist(symbol: String, code: String, name: String, sector: String = "A股自选") {
        updateAccount(refreshMarket = true, refreshNews = true) {
            saveWatchlist(WatchlistEntity(
                symbol = AShareMarket.toSymbol(symbol),
                code = code,
                name = name,
                market = AShareMarket.fromCode(code).name,
                sector = sector,
            ))
        }
    }

    fun removeFromWatchlist(symbol: String) {
        updateAccount(refreshMarket = true, refreshNews = true) {
            removeFromWatchlist(AShareMarket.toSymbol(symbol))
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
        updateAccount(refreshMarket = true, refreshNews = true, refreshBriefing = true) {
            saveHolding(
                HoldingEntity(id, AShareMarket.toSymbol(symbol), code, name, shares, costPrice,
                    targetTakeProfit, targetStopLoss, notes),
                createAutoAlerts,
            )
        }
    }

    fun deleteHolding(id: Long) {
        updateAccount(refreshMarket = true, refreshNews = true, refreshBriefing = true) { deleteHolding(id) }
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
        updateAccount(refreshMarket = true) {
            saveAlert(AlertRuleEntity(
                symbol = AShareMarket.toSymbol(symbol), code = code, name = name,
                alertType = alertType.name, thresholdValue = thresholdValue,
                triggerOnce = triggerOnce, cooldownMinutes = cooldownMinutes,
            ))
        }
    }

    fun createAlertsFromAiStrategy(advice: AiStrategyAdvice) {
        val symbol = AShareMarket.toSymbol(advice.symbol)
        val code = AShareMarket.extractCode(symbol)
        val levels = listOf(
            AlertType.BUY_BELOW to advice.suggestedBuyPrice,
            AlertType.SELL_ABOVE to advice.suggestedTakeProfitPrice,
            AlertType.STOP_LOSS to advice.suggestedStopLossPrice,
        )
        updateAccount(refreshMarket = true) {
            var createdCount = 0
            for ((type, price) in levels) {
                if (price == null || price <= 0.0) continue
                saveAlert(AlertRuleEntity(
                    symbol = symbol, code = code, name = advice.stockName,
                    alertType = type.name, thresholdValue = price, triggerOnce = true,
                ), upsertBySymbolAndType = true)
                createdCount++
            }
            if (createdCount > 0) {
                _actionFeedbackMessage.value = "已为 ${advice.stockName} 生成 $createdCount 条单次预警线"
            }
        }
    }

    fun toggleAlertEnabled(id: Long, enabled: Boolean) {
        updateAccount { toggleAlert(id, enabled) }
    }

    fun deleteAlert(id: Long) {
        updateAccount { deleteAlert(id) }
    }

    fun clearAlertLogs() {
        updateAccount { clearAlertLogs() }
    }

    fun sendTestMessage() = changeInbox(write = { sendTestMessage() })

    private fun updateAccount(
        refreshMarket: Boolean = false,
        refreshNews: Boolean = false,
        refreshBriefing: Boolean = false,
        write: suspend ServerApi.() -> Unit,
    ) = launchAccount {
        val saved = stateLock.withLock {
            val result = serverResult { serverApi.write() }
            result.onFailure(::showServerError)
            refreshAccountLocked()
            result.isSuccess
        }
        if (saved) {
            if (refreshNews) refreshAggregatedNews()
            if (refreshBriefing && _premarketState.value.snapshot != null) openPremarketBriefing()
            if (refreshMarket) refreshMarketQuotes()
        }
    }

    fun setNewsFilter(filter: NewsFilter) {
        _newsFilter.value = filter
    }

    fun refreshAggregatedNews() {
        newsJob?.cancel()
        newsJob = accountScope?.launch {
            _isNewsLoading.value = true
            serverApi.fetchNews()
                .onSuccess { read ->
                    val list = read.value
                    _newsItems.value = list
                    generateBriefing(list)
                }
            _isNewsLoading.value = false
        }
    }

    private suspend fun generateBriefing(news: List<StockNewsItem>) {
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
        loadDetailData(cleanSym, KlinePeriod.DAY)
        detailNewsJob?.cancel()
        detailNewsJob = accountScope?.launch {
            val name = cachedQuote?.name ?: fallbackName
            serverApi.fetchNews(cleanSym, name.takeIf { it.isNotBlank() })
                .onSuccess { read ->
                    _detailState.update { it.copy(stockNews = read.value) }
                }
            _detailState.update { it.copy(isNewsLoading = false) }
        }
    }

    fun changeDetailPeriod(period: KlinePeriod) {
        val sym = _detailState.value.symbol
        if (sym.isBlank()) return
        _detailState.update { it.copy(period = period, isChartLoading = true, chartError = null, chartCacheLabel = null) }
        loadDetailData(sym, period)
    }

    private fun loadDetailData(symbol: String, period: KlinePeriod) {
        detailLoadJob?.cancel()
        detailLoadJob = accountScope?.launch {
            // Ensure quote is fresh
            if (_detailState.value.quote == null) {
                serverApi.fetchBatchQuotes(listOf(symbol)).onSuccess { read ->
                    read.value[symbol]?.let { q ->
                        _quotesMap.update { it + (symbol to q) }
                        _detailState.update { it.copy(quote = q, fallbackName = q.name) }
                    }
                }
            }

            if (period == KlinePeriod.MINUTE) {
                serverApi.fetchMinuteChart(symbol)
                    .onSuccess { read ->
                        val pts = read.value
                        _detailState.update {
                            it.copy(
                                minutePoints = pts,
                                isChartLoading = false,
                                chartCacheLabel = cacheLabel(read),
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
                serverApi.fetchKline(symbol, period, 90)
                    .onSuccess { read ->
                        val bars = read.value
                        val indicators = TechnicalIndicatorCalculator.calculateIndicators(bars)
                        _detailState.update {
                            it.copy(
                                klineBars = bars,
                                indicators = indicators,
                                isChartLoading = false,
                                chartCacheLabel = cacheLabel(read),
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

        }
    }

    fun generateDetailAiStrategy() {
        val state = _detailState.value
        val quote = state.quote ?: return
        launchAccount {
            _detailState.update { it.copy(aiStrategyState = AsyncUiState.Loading) }
            val indicators = state.indicators ?: run {
                val daily = serverApi.fetchKline(quote.symbol, KlinePeriod.DAY, 60).getOrNull()?.value.orEmpty()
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
        updateAccount { updateSetting("backgroundPushEnabled", enabled) }
    }

    fun setTradingHoursOnlyAlerts(enabled: Boolean) {
        updateAccount { updateSetting("tradingHoursOnlyAlerts", enabled) }
    }

    fun setPremarketBriefingNotifyEnabled(enabled: Boolean) {
        updateAccount { updateSetting("premarketBriefingNotifyEnabled", enabled) }
    }

    fun openPremarketBriefing() = loadPremarketBriefing(refresh = false)

    fun refreshPremarketBriefing(forceCatalogRefresh: Boolean = false) =
        loadPremarketBriefing(refresh = true, forceCatalogRefresh = forceCatalogRefresh)

    private fun loadPremarketBriefing(refresh: Boolean, forceCatalogRefresh: Boolean = false) {
        premarketRefreshJob?.cancel()
        val reqSeq = ++premarketRefreshSeq
        premarketRefreshJob = accountScope?.launch {
            _premarketState.update {
                it.copy(isLoading = it.snapshot == null, isRefreshing = refresh, errorMessage = null)
            }
            coroutineScope {
                val snapshotJob = launch {
                    serverResult {
                        if (refresh) serverApi.refreshBriefing(forceCatalogRefresh) else serverApi.getBriefing()
                    }.onSuccess { response ->
                        if (reqSeq == premarketRefreshSeq) {
                            _premarketState.update {
                                it.copy(
                                    snapshot = response.value,
                                    errorMessage = if (response.fromDeviceCache) "离线数据 · 正在查看上次同步的简报" else null,
                                )
                            }
                        }
                    }.onFailure { error ->
                        if (reqSeq == premarketRefreshSeq) {
                            _premarketState.update { it.copy(errorMessage = error.localizedMessage ?: "盘前简报加载失败") }
                        }
                    }
                }
                launch {
                    if (refresh) snapshotJob.join()
                    serverResult { serverApi.getIndustryCatalog() }.onSuccess { catalog ->
                        if (reqSeq == premarketRefreshSeq) {
                            _premarketState.update { it.copy(industryCatalog = catalog.value) }
                        }
                    }
                }
            }
            _premarketState.update { it.copy(isLoading = false, isRefreshing = false) }
        }
    }

    fun setHoldingPremarketIndustry(symbol: String, bkCode: String?, industryName: String?) {
        changeBriefing { setHoldingIndustry(symbol, bkCode, industryName) }
    }

    fun toggleHoldingPremarketTheme(symbol: String, theme: MacroTheme) {
        changeBriefing { toggleHoldingTheme(symbol, theme) }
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
    ) = launchAccount {
        serverResult { serverApi.addManualEvent(title, dateIso, httpsUrl, themes) }
            .onSuccess {
                clearManualBriefingEventError()
                _actionFeedbackMessage.value = "已保存手动事件"
                onSuccess()
                openPremarketBriefing()
            }.onFailure { error ->
                if (error !is ServerResponseException || error.status != 401) {
                    _premarketState.update { it.copy(manualEventError = error.localizedMessage ?: "保存失败，请检查输入") }
                }
            }
    }

    fun deleteManualBriefingEvent(dedupeKey: String) {
        changeBriefing { deleteManualEvent(dedupeKey) }
    }

    private fun changeBriefing(write: suspend ServerApi.() -> Unit) = launchAccount {
        serverResult { serverApi.write() }.onSuccess { openPremarketBriefing() }.onFailure(::showServerError)
    }

    internal fun selectJournalMode(mode: String) {
        if (mode !in setOf("PAPER", "LIVE") || mode == _journalCoach.value.mode) return
        invalidateStarterCheck()
        journalEpoch++
        journalReadJob?.cancel()
        journalWriteJob?.cancel()
        journalReadJob = null
        journalWriteJob = null
        journalDrafts?.selectMode(mode)
        val previous = _journalCoach.value
        _journalCoach.value = JournalCoachUiState(
            mode = mode,
            completedWrites = previous.completedWrites,
            confirmedJournalRequests = previous.confirmedJournalRequests,
        )
        attachTradingSystem()
        refreshJournal()
    }

    private fun attachTradingSystem() {
        val session = accountSession ?: return
        val api = accountApi ?: return
        val scope = accountScope ?: return
        tradingSystem.attach(session.scopeId, _journalCoach.value.mode, api, scope)
    }

    internal fun invalidateStarterCheck() {
        starterCheckGate.invalidate()
        starterCheckJob?.cancel()
        starterCheckJob = null
        _starterRules.value = StarterRulesUiState()
    }

    internal fun checkStarterRules(input: StarterCheckInput) {
        val scope = accountScope ?: return
        val api = accountApi ?: return
        val session = accountSession ?: return
        val mode = _journalCoach.value.mode
        if (mode != "PAPER") return
        val ticket = starterCheckGate.start(session.scopeId, mode, input) ?: return
        starterCheckJob?.cancel()
        _starterRules.value = StarterRulesUiState(ticket = ticket, loading = true)
        starterCheckJob = scope.launch {
            val result = serverResult { api.checkStarterRules(input) }
            if (!starterCheckGate.isCurrent(ticket, accountSession?.scopeId, _journalCoach.value.mode, input)) {
                return@launch
            }
            _starterRules.value = result.fold(
                onSuccess = { StarterRulesUiState(ticket = ticket, assessment = it) },
                onFailure = {
                    StarterRulesUiState(
                        ticket = ticket,
                        error = (it as? ServerResponseException)?.message ?: "暂时无法取得当前检查数据，请重试。",
                    )
                },
            )
        }
    }

    internal fun starterPlanFor(ticket: StarterCheckTicket, input: StarterCheckInput): TradePlanInput? {
        if (!input.hasExplicitStarterPlanInputs() ||
            !starterCheckGate.isCurrent(ticket, accountSession?.scopeId, _journalCoach.value.mode, input)
        ) {
            return null
        }
        val state = _starterRules.value.takeIf { it.ticket == ticket } ?: return null
        val assessment = state.assessment?.takeIf {
            it.status == "READY" && it.symbol == input.symbol && it.version == StarterRules.definition().version &&
                isStarterAssessmentFresh(it.checkedAt, it.expiresAt, System.currentTimeMillis())
        } ?: return null
        return assessment.planDraft?.takeIf {
            it.mode == "PAPER" && it.clientId.isEmpty() && it.symbol == input.symbol
        }
    }

    internal fun refreshJournal() = loadJournal()

    private fun loadJournal(requireNetwork: Boolean = false, savedWrite: Boolean = false) {
        val scope = accountScope ?: return
        val api = accountApi ?: return
        val drafts = journalDrafts ?: return
        val before = _journalCoach.value
        if (before.writing) return
        val epoch = journalEpoch
        journalReadJob?.cancel()
        _journalCoach.update { it.copy(loading = true, readError = null) }
        journalReadJob = scope.launch {
            val result = serverResult { api.getJournal(before.mode, allowDeviceCache = !requireNetwork) }
            if (epoch != journalEpoch) return@launch
            result.onSuccess { read ->
                if (read.value.mode != before.mode) {
                    _journalCoach.update { it.copy(loading = false, readError = "服务器返回了其他记录模式，请刷新。") }
                } else {
                    val isStale = read.isStale || read.fromDeviceCache
                    val recordedIds = if (isStale) emptySet() else buildSet {
                        for (plan in read.value.plans) {
                            add(plan.input.clientId)
                            for (fill in plan.fills) {
                                add(fill.input.clientId)
                                fill.feeChanges.forEach { add(it.clientId) }
                            }
                        }
                    }
                    val confirmed = drafts.reconcileRecordedRequests(recordedIds, authoritative = !isStale)
                    _journalCoach.update {
                        it.copy(
                            snapshot = read.value,
                            staleAt = read.asOf.takeIf { isStale },
                            loading = false,
                            confirmedJournalRequests = confirmed,
                        )
                    }
                }
            }.onFailure {
                val message = when {
                    savedWrite -> "记录已保存，暂时无法读取更新后的记录。请刷新后继续。"
                    requireNetwork -> "暂时无法读取最新记录，请刷新后继续。"
                    else -> "无法连接服务器读取交易记录，请重试。"
                }
                _journalCoach.update { it.copy(loading = false, readError = message) }
            }
        }
    }

    internal fun clearJournalWriteError() {
        _journalCoach.update { it.copy(writeError = null) }
    }

    internal fun journalReviewDraft(planId: Long): JournalReviewDraft? = journalDrafts?.review(planId)

    internal fun saveJournalReviewDraft(planId: Long, draft: JournalReviewDraft) {
        journalDrafts?.saveReview(planId, draft)
    }

    private fun clearSavedJournalDrafts(keepScopeId: String? = null) {
        val keepPrefix = keepScopeId?.let { JournalDraftStorage.accountPrefix(it) }
        savedState.keys().filter {
            it.startsWith(JournalDraftStorage.PREFIX) && (keepPrefix == null || !it.startsWith(keepPrefix))
        }.forEach { savedState.remove<ArrayList<String>>(it) }
    }

    internal fun createJournalPlan(draftId: String, input: TradePlanInput): String? {
        if (input.mode != _journalCoach.value.mode) return null
        val payload = input.copy(clientId = "")
        return sendJournalRequest("plan:${input.mode}:$draftId", ServerApi.encodeJournalRequest(payload)) { id ->
            this.createJournalPlan(payload.copy(clientId = id))
        }
    }

    internal fun addJournalFill(draftId: String, planId: Long, input: TradeFillInput): String? {
        val payload = input.copy(clientId = "")
        return sendJournalRequest("fill:$planId:$draftId", ServerApi.encodeJournalRequest(payload)) { id ->
            this.addJournalFill(planId, payload.copy(clientId = id))
        }
    }

    internal fun updateJournalFees(draftId: String, planId: Long, fillId: Long, input: TradeFeeInput): String? {
        val payload = input.copy(clientId = "")
        return sendJournalRequest("fee:$planId:$fillId:$draftId", ServerApi.encodeJournalRequest(payload)) { id ->
            this.setJournalFees(planId, fillId, payload.copy(clientId = id))
        }
    }

    private fun sendJournalRequest(
        requestKey: String,
        payload: String,
        write: suspend ServerApi.(String) -> Unit,
    ): String? {
        if (!_journalCoach.value.canWrite) return null
        val drafts = journalDrafts ?: return null
        val requestId = drafts.requestId(requestKey, payload)
        mutateJournal(
            afterSaved = { drafts.clearRequest(requestKey, requestId) },
        ) { write(this, requestId) }
        return requestId
    }

    internal fun voidJournalFill(planId: Long, fillId: Long, reason: String) = mutateJournal {
        this.voidJournalFill(planId, fillId, reason)
    }

    internal fun saveJournalReview(planId: Long, input: TradeReviewInput) = mutateJournal(
        afterSaved = { journalDrafts?.clearReview(planId) },
    ) {
        this.saveJournalReview(planId, input)
    }

    internal fun cancelJournalPlan(planId: Long) = mutateJournal { this.cancelJournalPlan(planId) }

    internal fun setJournalExclusion(planId: Long, reason: String) = mutateJournal {
        this.setJournalExclusion(planId, reason)
    }

    private fun mutateJournal(
        afterSaved: () -> Unit = {},
        write: suspend ServerApi.() -> Unit,
    ) {
        val scope = accountScope ?: return
        val api = accountApi ?: return
        val drafts = journalDrafts ?: return
        if (!_journalCoach.value.canWrite) return
        val epoch = journalEpoch
        _journalCoach.update { it.copy(writing = true, writeError = null) }
        journalWriteJob = scope.launch {
            val result = serverResult { api.write() }
            if (epoch != journalEpoch) return@launch
            result.onSuccess {
                afterSaved()
                if (_journalCoach.value.mode == "PAPER") invalidateStarterCheck()
                val completed = drafts.completeWrite()
                _journalCoach.update { it.copy(writing = false, completedWrites = completed) }
                loadJournal(requireNetwork = true, savedWrite = true)
            }.onFailure { error ->
                val conflict = error is ServerResponseException && error.status == 409
                val message = when (error) {
                    is ServerResponseException -> error.message ?: "服务器拒绝了这次保存，请核对记录。"
                    else -> "暂时无法确认保存结果。草稿已保留，可重试。"
                }
                _journalCoach.update { it.copy(writing = false, writeError = message) }
                if (conflict) loadJournal(requireNetwork = true)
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
        replayLoadJob = accountScope?.launch {
            val result = serverApi.fetchReplayForwardDailyKline(symbol)
            // Discard stale async results if symbol changed, restarted, or left replay
            if (reqSeq != replayRequestSeq || _replayState.value.symbol != symbol) return@launch
            result.onSuccess { read ->
                _replayState.update {
                    it.copy(
                        isLoading = false,
                        errorMessage = null,
                        dataset = read.value,
                        cacheLabel = cacheLabel(read),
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
