package com.example

import android.Manifest
import android.content.Intent
import android.graphics.Color as AndroidColor
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ShowChart
import androidx.compose.material.icons.automirrored.outlined.ShowChart
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Newspaper
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.AccountBalanceWallet
import androidx.compose.material.icons.outlined.Newspaper
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.example.alerts.NotificationHelper
import com.example.alerts.TriggeredAlertEvent
import com.example.domain.model.AShareMarket
import com.example.ui.MainViewModel
import com.example.ui.components.StockChoice
import com.example.ui.screens.AlertsScreen
import com.example.ui.screens.HistoricalReplayScreen
import com.example.ui.screens.HoldingsScreen
import com.example.ui.screens.NewsScreen
import com.example.ui.screens.PremarketBriefingScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.StockDetailScreen
import com.example.ui.screens.WatchlistScreenerScreen
import com.example.ui.theme.AShareTerminalTheme
import com.example.ui.theme.HairlineBorder
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.TerminalAmber
import com.example.ui.theme.TerminalAmberDim
import com.example.ui.theme.TerminalSlate
import com.example.ui.theme.TextSecondary

object TerminalRoutes {
    const val ROUTE_WATCHLIST = "watchlist"
    const val ROUTE_PORTFOLIO = "portfolio"
    const val ROUTE_ALERTS = "alerts"
    const val ROUTE_NEWS = "news"
    const val ROUTE_SETTINGS = "settings"
    const val ROUTE_DETAIL = "detail/{symbol}"
    const val ROUTE_REPLAY = "replay/{symbol}"
    const val ROUTE_PREMARKET_BRIEFING = "premarket_briefing"

    fun detailRoute(symbol: String): String = "detail/$symbol"
    fun replayRoute(symbol: String): String = "replay/$symbol"
}

private data class TopDestination(
    val route: String,
    val label: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
)

private val TOP_DESTINATIONS = listOf(
    TopDestination(
        route = TerminalRoutes.ROUTE_WATCHLIST,
        label = "自选",
        selectedIcon = Icons.AutoMirrored.Filled.ShowChart,
        unselectedIcon = Icons.AutoMirrored.Outlined.ShowChart
    ),
    TopDestination(
        route = TerminalRoutes.ROUTE_PORTFOLIO,
        label = "持仓",
        selectedIcon = Icons.Filled.AccountBalanceWallet,
        unselectedIcon = Icons.Outlined.AccountBalanceWallet
    ),
    TopDestination(
        route = TerminalRoutes.ROUTE_ALERTS,
        label = "提醒",
        selectedIcon = Icons.Filled.Notifications,
        unselectedIcon = Icons.Outlined.Notifications
    ),
    TopDestination(
        route = TerminalRoutes.ROUTE_NEWS,
        label = "资讯",
        selectedIcon = Icons.Filled.Newspaper,
        unselectedIcon = Icons.Outlined.Newspaper
    ),
    TopDestination(
        route = TerminalRoutes.ROUTE_SETTINGS,
        label = "设置",
        selectedIcon = Icons.Filled.Settings,
        unselectedIcon = Icons.Outlined.Settings
    )
)

class MainActivity : ComponentActivity() {

    private var pendingAlertSymbol by mutableStateOf<String?>(null)
    private var pendingOpenPremarketBriefing by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT)
        )
        pendingAlertSymbol = intent?.getStringExtra(NotificationHelper.EXTRA_ALERT_SYMBOL)
        pendingOpenPremarketBriefing =
            intent?.getBooleanExtra(NotificationHelper.EXTRA_OPEN_PREMARKET_BRIEFING, false) == true

        setContent {
            val viewModel: MainViewModel = viewModel()
            val prefs by viewModel.preferences.collectAsStateWithLifecycle()

            AShareTerminalTheme(redUpGreenDown = prefs.redUpGreenDown) {
                TerminalAppShell(
                    viewModel = viewModel,
                    deepLinkSymbol = pendingAlertSymbol,
                    onConsumeDeepLink = { pendingAlertSymbol = null },
                    openPremarketBriefing = pendingOpenPremarketBriefing,
                    onConsumePremarketBriefing = { pendingOpenPremarketBriefing = false }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        intent.getStringExtra(NotificationHelper.EXTRA_ALERT_SYMBOL)?.let { sym ->
            pendingAlertSymbol = sym
        }
        if (intent.getBooleanExtra(NotificationHelper.EXTRA_OPEN_PREMARKET_BRIEFING, false)) {
            pendingOpenPremarketBriefing = true
        }
    }
}

@Composable
private fun TerminalAppShell(
    viewModel: MainViewModel,
    deepLinkSymbol: String?,
    onConsumeDeepLink: () -> Unit,
    openPremarketBriefing: Boolean,
    onConsumePremarketBriefing: () -> Unit,
) {
    val context = LocalContext.current
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route

    val prefs by viewModel.preferences.collectAsStateWithLifecycle()
    val indices by viewModel.indices.collectAsStateWithLifecycle()
    val watchlist by viewModel.watchlist.collectAsStateWithLifecycle()
    val quotesMap by viewModel.quotesMap.collectAsStateWithLifecycle()
    val priceDirections by viewModel.priceDirections.collectAsStateWithLifecycle()
    val lastSyncLabel by viewModel.lastSyncLabel.collectAsStateWithLifecycle()
    val isRefreshing by viewModel.isRefreshing.collectAsStateWithLifecycle()
    val marketError by viewModel.marketError.collectAsStateWithLifecycle()
    val searchQuery by viewModel.searchQuery.collectAsStateWithLifecycle()
    val searchResults by viewModel.searchResults.collectAsStateWithLifecycle()
    val isSearching by viewModel.isSearching.collectAsStateWithLifecycle()
    val screenerPreset by viewModel.screenerPreset.collectAsStateWithLifecycle()
    val screenerQuotes by viewModel.screenerQuotes.collectAsStateWithLifecycle()
    val isScreenerLoading by viewModel.isScreenerLoading.collectAsStateWithLifecycle()
    val holdings by viewModel.holdingsWithQuotes.collectAsStateWithLifecycle()
    val portfolioSummary by viewModel.portfolioSummary.collectAsStateWithLifecycle()
    val alerts by viewModel.alerts.collectAsStateWithLifecycle()
    val alertLogs by viewModel.alertLogs.collectAsStateWithLifecycle()
    val newsFilter by viewModel.newsFilter.collectAsStateWithLifecycle()
    val newsItems by viewModel.newsItems.collectAsStateWithLifecycle()
    val isNewsLoading by viewModel.isNewsLoading.collectAsStateWithLifecycle()
    val portfolioBriefing by viewModel.portfolioBriefing.collectAsStateWithLifecycle()
    val detailState by viewModel.detailState.collectAsStateWithLifecycle()
    val replayState by viewModel.replayState.collectAsStateWithLifecycle()
    val premarketState by viewModel.premarketState.collectAsStateWithLifecycle()
    val triggeredBanner by viewModel.triggeredBanner.collectAsStateWithLifecycle()
    val sessionStatus by viewModel.sessionStatus.collectAsStateWithLifecycle()
    val actionFeedbackMessage by viewModel.actionFeedbackMessage.collectAsStateWithLifecycle()

    var hasNotifPermission by remember {
        mutableStateOf(NotificationHelper.hasNotificationPermission(context))
    }
    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasNotifPermission = granted || NotificationHelper.hasNotificationPermission(context)
    }
    val requestNotificationPermission: () -> Unit = {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            hasNotifPermission = true
        }
    }

    val openStockDetail: (String, String) -> Unit = { symbol, name ->
        viewModel.openStockDetail(symbol, name)
        navController.navigate(TerminalRoutes.detailRoute(symbol))
    }

    val openPremarketBriefingPage: () -> Unit = {
        viewModel.openPremarketBriefing()
        navController.navigate(TerminalRoutes.ROUTE_PREMARKET_BRIEFING) {
            launchSingleTop = true
        }
    }

    LaunchedEffect(deepLinkSymbol) {
        if (!deepLinkSymbol.isNullOrBlank()) {
            openStockDetail(deepLinkSymbol, "")
            onConsumeDeepLink()
        }
    }

    LaunchedEffect(openPremarketBriefing) {
        if (openPremarketBriefing) {
            openPremarketBriefingPage()
            onConsumePremarketBriefing()
        }
    }

    val stockChoices = remember(watchlist, holdings, quotesMap) {
        val map = linkedMapOf<String, StockChoice>()
        watchlist.forEach { w ->
            map[w.symbol] = StockChoice(w.symbol, w.code, w.name, quotesMap[w.symbol]?.price)
        }
        holdings.forEach { h ->
            map.putIfAbsent(h.symbol, StockChoice(h.symbol, h.code, h.name, h.quote?.price))
        }
        map.values.toList()
    }

    val isDetailRoute = currentRoute?.startsWith("detail/") == true ||
        currentRoute?.startsWith("replay/") == true ||
        currentRoute == TerminalRoutes.ROUTE_PREMARKET_BRIEFING
    val activeAlertCount = alerts.count { it.isEnabled }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(ObsidianBg)
    ) {
        val useRail = maxWidth >= 680.dp

        Row(modifier = Modifier.fillMaxSize()) {
            if (useRail && !isDetailRoute) {
                NavigationRail(
                    containerColor = TerminalSlate,
                    modifier = Modifier
                        .fillMaxHeight()
                        .statusBarsPadding()
                        .navigationBarsPadding()
                ) {
                    Spacer(Modifier.weight(0.2f))
                    TOP_DESTINATIONS.forEach { dest ->
                        val selected = currentRoute == dest.route
                        NavigationRailItem(
                            selected = selected,
                            onClick = {
                                navController.navigate(dest.route) {
                                    popUpTo(navController.graph.findStartDestination().id) {
                                        saveState = true
                                    }
                                    launchSingleTop = true
                                    restoreState = true
                                }
                            },
                            icon = {
                                NavIconWithBadge(
                                    dest = dest,
                                    selected = selected,
                                    alertCount = activeAlertCount
                                )
                            },
                            label = { Text(dest.label, style = MaterialTheme.typography.labelSmall) },
                            colors = NavigationRailItemDefaults.colors(
                                selectedIconColor = TerminalAmber,
                                selectedTextColor = TerminalAmber,
                                unselectedIconColor = TextSecondary,
                                unselectedTextColor = TextSecondary,
                                indicatorColor = TerminalAmberDim
                            ),
                            modifier = Modifier.testTag("nav_${dest.route}")
                        )
                    }
                    Spacer(Modifier.weight(1f))
                }
            }

            Scaffold(
                containerColor = ObsidianBg,
                contentWindowInsets = WindowInsets.safeDrawing,
                bottomBar = {
                    if (!useRail && !isDetailRoute) {
                        NavigationBar(
                            containerColor = TerminalSlate,
                            windowInsets = WindowInsets(0.dp),
                            modifier = Modifier.navigationBarsPadding()
                        ) {
                            TOP_DESTINATIONS.forEach { dest ->
                                val selected = currentRoute == dest.route
                                NavigationBarItem(
                                    selected = selected,
                                    onClick = {
                                        navController.navigate(dest.route) {
                                            popUpTo(navController.graph.findStartDestination().id) {
                                                saveState = true
                                            }
                                            launchSingleTop = true
                                            restoreState = true
                                        }
                                    },
                                    icon = {
                                        NavIconWithBadge(
                                            dest = dest,
                                            selected = selected,
                                            alertCount = activeAlertCount
                                        )
                                    },
                                    label = { Text(dest.label, style = MaterialTheme.typography.labelSmall) },
                                    colors = NavigationBarItemDefaults.colors(
                                        selectedIconColor = TerminalAmber,
                                        selectedTextColor = TerminalAmber,
                                        unselectedIconColor = TextSecondary,
                                        unselectedTextColor = TextSecondary,
                                        indicatorColor = TerminalAmberDim
                                    ),
                                    modifier = Modifier.testTag("nav_${dest.route}")
                                )
                            }
                        }
                    }
                },
                modifier = Modifier.weight(1f)
            ) { innerPadding ->
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                ) {
                    NavHost(
                        navController = navController,
                        startDestination = TerminalRoutes.ROUTE_WATCHLIST
                    ) {
                        composable(TerminalRoutes.ROUTE_WATCHLIST) {
                            WatchlistScreenerScreen(
                                indices = indices,
                                watchlist = watchlist,
                                quotesMap = quotesMap,
                                priceDirections = priceDirections,
                                alerts = alerts,
                                sessionStatus = sessionStatus,
                                lastSyncLabel = lastSyncLabel,
                                isRefreshing = isRefreshing,
                                marketError = marketError,
                                searchQuery = searchQuery,
                                searchResults = searchResults,
                                isSearching = isSearching,
                                screenerPreset = screenerPreset,
                                screenerQuotes = screenerQuotes,
                                isScreenerLoading = isScreenerLoading,
                                onSearchQueryChange = viewModel::onSearchQueryChanged,
                                onClearSearch = viewModel::clearSearch,
                                onRefreshClick = viewModel::refreshNow,
                                onSelectScreenerPreset = viewModel::selectScreenerPreset,
                                onAddWatchlist = { sym, code, name ->
                                    viewModel.addToWatchlist(sym, code, name)
                                },
                                onRemoveWatchlist = viewModel::removeFromWatchlist,
                                onOpenStockDetail = openStockDetail
                            )
                        }

                        composable(TerminalRoutes.ROUTE_PORTFOLIO) {
                            HoldingsScreen(
                                summary = portfolioSummary,
                                holdings = holdings,
                                watchlistChoices = stockChoices,
                                onSaveHolding = viewModel::saveHolding,
                                onDeleteHolding = viewModel::deleteHolding,
                                onOpenStockDetail = openStockDetail,
                                onOpenPremarketBriefing = openPremarketBriefingPage
                            )
                        }

                        composable(TerminalRoutes.ROUTE_ALERTS) {
                            AlertsScreen(
                                alerts = alerts,
                                alertLogs = alertLogs,
                                quotesMap = quotesMap,
                                availableChoices = stockChoices,
                                hasNotificationPermission = hasNotifPermission,
                                tradingHoursOnlyAlerts = prefs.tradingHoursOnlyAlerts,
                                onRequestNotificationPermission = requestNotificationPermission,
                                onSaveAlert = { sym, code, name, type, threshold, triggerOnce ->
                                    viewModel.saveAlertRule(sym, code, name, type, threshold, triggerOnce)
                                },
                                onToggleAlert = viewModel::toggleAlertEnabled,
                                onDeleteAlert = viewModel::deleteAlert,
                                onClearLogs = viewModel::clearAlertLogs,
                                onSendTestPush = {
                                    if (!hasNotifPermission) requestNotificationPermission()
                                    viewModel.sendTestPushNotification()
                                },
                                onOpenStockDetail = openStockDetail
                            )
                        }

                        composable(TerminalRoutes.ROUTE_NEWS) {
                            NewsScreen(
                                newsItems = newsItems,
                                holdingSymbols = holdings.map { it.symbol }.toSet(),
                                activeFilter = newsFilter,
                                isNewsLoading = isNewsLoading,
                                portfolioBriefingState = portfolioBriefing,
                                onSelectFilter = viewModel::setNewsFilter,
                                onRefreshNews = viewModel::refreshAggregatedNews,
                                onOpenStockDetail = openStockDetail,
                                onOpenPremarketBriefing = openPremarketBriefingPage
                            )
                        }

                        composable(TerminalRoutes.ROUTE_SETTINGS) {
                            SettingsScreen(
                                preferences = prefs,
                                sessionStatus = sessionStatus,
                                hasNotificationPermission = hasNotifPermission,
                                onSetRedUpGreenDown = viewModel::setRedUpGreenDown,
                                onSetRefreshInterval = viewModel::setRefreshIntervalSeconds,
                                onSetBackgroundPush = viewModel::setBackgroundPushEnabled,
                                onSetTradingHoursOnlyAlerts = viewModel::setTradingHoursOnlyAlerts,
                                onRequestNotificationPermission = requestNotificationPermission,
                                onSendTestPush = {
                                    if (!hasNotifPermission) requestNotificationPermission()
                                    viewModel.sendTestPushNotification()
                                },
                                onSetPremarketBriefingNotify = viewModel::setPremarketBriefingNotifyEnabled
                            )
                        }

                        composable(TerminalRoutes.ROUTE_PREMARKET_BRIEFING) {
                            LaunchedEffect(Unit) {
                                viewModel.openPremarketBriefing()
                            }
                            PremarketBriefingScreen(
                                state = premarketState,
                                notifyEnabled = prefs.premarketBriefingNotifyEnabled,
                                hasNotificationPermission = hasNotifPermission,
                                onBack = { navController.popBackStack() },
                                onRefresh = { forceCatalog -> viewModel.refreshPremarketBriefing(forceCatalog) },
                                onToggleNotifyEnabled = viewModel::setPremarketBriefingNotifyEnabled,
                                onRequestNotificationPermission = requestNotificationPermission,
                                onSelectHoldingIndustry = viewModel::setHoldingPremarketIndustry,
                                onToggleHoldingTheme = viewModel::toggleHoldingPremarketTheme,
                                onAddManualEvent = viewModel::addManualBriefingEvent,
                                onClearManualEventError = viewModel::clearManualBriefingEventError,
                                onDeleteManualEvent = viewModel::deleteManualBriefingEvent
                            )
                        }

                        composable(
                            route = TerminalRoutes.ROUTE_DETAIL,
                            arguments = listOf(navArgument("symbol") { type = NavType.StringType })
                        ) { entry ->
                            val symArg = entry.arguments?.getString("symbol").orEmpty()
                            LaunchedEffect(symArg) {
                                if (symArg.isNotBlank() && detailState.symbol != symArg) {
                                    viewModel.openStockDetail(symArg)
                                }
                            }
                            val currentSym = detailState.symbol.ifBlank { symArg }
                            val inWatch = watchlist.any { it.symbol == currentSym }
                            val currentHolding = holdings.firstOrNull { it.symbol == currentSym }
                            val stockAlerts = alerts.filter { it.symbol == currentSym }

                            StockDetailScreen(
                                state = detailState,
                                isInWatchlist = inWatch,
                                holding = currentHolding,
                                stockAlerts = stockAlerts,
                                onBack = { navController.popBackStack() },
                                onChangePeriod = viewModel::changeDetailPeriod,
                                onToggleWatchlist = {
                                    val q = detailState.quote
                                    if (inWatch) {
                                        viewModel.removeFromWatchlist(currentSym)
                                    } else if (q != null) {
                                        viewModel.addToWatchlist(q.symbol, q.code, q.name)
                                    }
                                },
                                onSaveHolding = viewModel::saveHolding,
                                onSaveAlert = { sym, code, name, type, threshold, triggerOnce ->
                                    viewModel.saveAlertRule(sym, code, name, type, threshold, triggerOnce)
                                },
                                onGenerateAiStrategy = viewModel::generateDetailAiStrategy,
                                onCreateAlertsFromAi = viewModel::createAlertsFromAiStrategy,
                                onOpenReplay = {
                                    val targetSym = detailState.symbol.ifBlank { currentSym }
                                    if (targetSym.isNotBlank()) {
                                        viewModel.openHistoricalReplay(
                                            symbol = targetSym,
                                            fallbackName = detailState.quote?.name ?: detailState.fallbackName
                                        )
                                        navController.navigate(TerminalRoutes.replayRoute(targetSym))
                                    }
                                }
                            )
                        }

                        composable(
                            route = TerminalRoutes.ROUTE_REPLAY,
                            arguments = listOf(navArgument("symbol") { type = NavType.StringType })
                        ) { entry ->
                            val symArg = entry.arguments?.getString("symbol").orEmpty()
                            LaunchedEffect(symArg) {
                                val cleanSym = AShareMarket.toSymbol(symArg)
                                if (symArg.isNotBlank() && replayState.symbol != cleanSym) {
                                    viewModel.openHistoricalReplay(cleanSym)
                                }
                            }
                            HistoricalReplayScreen(
                                state = replayState,
                                onBack = {
                                    viewModel.clearHistoricalReplay()
                                    navController.popBackStack()
                                },
                                onRetryLoad = viewModel::retryHistoricalReplay,
                                onStartReplay = viewModel::startHistoricalReplay,
                                onAdvanceNextDay = viewModel::advanceReplayNextDay,
                                onRestartReplay = viewModel::restartHistoricalReplay
                            )
                        }
                    }

                    // Live Alert Triggered Floating Banner
                    androidx.compose.animation.AnimatedVisibility(
                        visible = triggeredBanner != null,
                        enter = slideInVertically { -it },
                        exit = slideOutVertically { -it },
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .padding(horizontal = 12.dp, vertical = 8.dp)
                    ) {
                        triggeredBanner?.let { event ->
                            LiveAlertBanner(
                                event = event,
                                onClick = {
                                    viewModel.dismissTriggeredBanner()
                                    openStockDetail(event.symbol, event.name)
                                },
                                onDismiss = viewModel::dismissTriggeredBanner
                            )
                        }
                    }

                    // Action Feedback Toast Banner (e.g., AI Alerts Created)
                    LaunchedEffect(actionFeedbackMessage) {
                        if (actionFeedbackMessage != null) {
                            kotlinx.coroutines.delay(3000L)
                            viewModel.dismissActionFeedback()
                        }
                    }
                    androidx.compose.animation.AnimatedVisibility(
                        visible = actionFeedbackMessage != null,
                        enter = slideInVertically { it },
                        exit = slideOutVertically { it },
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(horizontal = 14.dp, vertical = 12.dp)
                    ) {
                        actionFeedbackMessage?.let { msg ->
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = TerminalSlate,
                                border = BorderStroke(1.dp, com.example.ui.theme.CyanSignal),
                                shadowElevation = 6.dp,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { viewModel.dismissActionFeedback() }
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = msg,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = com.example.ui.theme.TextPrimary,
                                        modifier = Modifier.weight(1f)
                                    )
                                    IconButton(
                                        onClick = viewModel::dismissActionFeedback,
                                        modifier = Modifier.size(28.dp)
                                    ) {
                                        Icon(Icons.Filled.Close, contentDescription = "关闭提示", tint = TextSecondary, modifier = Modifier.size(16.dp))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun NavIconWithBadge(dest: TopDestination, selected: Boolean, alertCount: Int) {
    val icon = if (selected) dest.selectedIcon else dest.unselectedIcon
    if (dest.route == TerminalRoutes.ROUTE_ALERTS && alertCount > 0) {
        BadgedBox(
            badge = {
                Badge(
                    containerColor = TerminalAmber,
                    contentColor = androidx.compose.ui.graphics.Color.White
                ) {
                    Text(
                        text = if (alertCount > 9) "9+" else "$alertCount",
                        style = MaterialTheme.typography.labelSmall
                    )
                }
            }
        ) {
            Icon(icon, contentDescription = dest.label)
        }
    } else {
        Icon(icon, contentDescription = dest.label)
    }
}

@Composable
private fun LiveAlertBanner(
    event: TriggeredAlertEvent,
    onClick: () -> Unit,
    onDismiss: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = TerminalSlate,
        border = BorderStroke(1.5.dp, TerminalAmber),
        shadowElevation = 8.dp,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Icon(
                imageVector = Icons.Filled.Notifications,
                contentDescription = "行情预警触发",
                tint = TerminalAmber,
                modifier = Modifier.size(20.dp)
            )
            Spacer(Modifier.width(8.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = event.title,
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                    color = TerminalAmber,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = event.message,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            IconButton(onClick = onDismiss) {
                Icon(Icons.Filled.Close, contentDescription = "关闭提醒横幅", tint = TextSecondary)
            }
        }
    }
}
