package com.example.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.TabRowDefaults
import androidx.compose.material3.TabRowDefaults.tabIndicatorOffset
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.local.AlertRuleEntity
import com.example.domain.model.AiStrategyAdvice
import com.example.domain.model.AlertType
import com.example.domain.model.HoldingWithQuote
import com.example.domain.model.KlinePeriod
import com.example.ui.AsyncUiState
import com.example.ui.StockDetailUiState
import com.example.ui.components.AddOrEditHoldingDialog
import com.example.ui.components.CandlestickKlineChart
import com.example.ui.components.ChartAlertLine
import com.example.ui.components.CreateAlertRuleDialog
import com.example.ui.components.DisclaimerFooter
import com.example.ui.components.RuleObservationNoticeBanner
import com.example.ui.components.IntradayMinuteChart
import com.example.ui.components.MarketBadge
import com.example.ui.components.formatPrice
import com.example.ui.components.formatSignedPct
import com.example.ui.components.formatTurnoverWan
import com.example.ui.theme.CyanSignal
import com.example.ui.theme.ElevatedCardBg
import com.example.ui.theme.HairlineBorder
import com.example.ui.theme.LocalMarketColors
import com.example.ui.theme.Ma10Color
import com.example.ui.theme.Ma20Color
import com.example.ui.theme.Ma5Color
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.TerminalAmber
import com.example.ui.theme.TerminalAmberDim
import com.example.ui.theme.TerminalMonoLarge
import com.example.ui.theme.TerminalMonoSmall
import com.example.ui.theme.TerminalSlate
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextSecondary

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StockDetailScreen(
    state: StockDetailUiState,
    isInWatchlist: Boolean,
    holding: HoldingWithQuote?,
    stockAlerts: List<AlertRuleEntity>,
    onBack: () -> Unit,
    onChangePeriod: (KlinePeriod) -> Unit,
    onToggleWatchlist: () -> Unit,
    onSaveHolding: (
        id: Long,
        symbol: String,
        code: String,
        name: String,
        shares: Int,
        costPrice: Double,
        takeProfit: Double?,
        stopLoss: Double?,
        notes: String,
        createAutoAlerts: Boolean,
    ) -> Unit,
    onSaveAlert: (
        symbol: String,
        code: String,
        name: String,
        alertType: AlertType,
        threshold: Double,
        triggerOnce: Boolean,
    ) -> Unit,
    onGenerateAiStrategy: () -> Unit,
    onCreateAlertsFromAi: (AiStrategyAdvice) -> Unit,
    onOpenReplay: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    BackHandler(onBack = onBack)

    val context = LocalContext.current
    val marketColors = LocalMarketColors.current
    val quote = state.quote
    var showHoldingDialog by remember { mutableStateOf(false) }
    var showAlertDialog by remember { mutableStateOf(false) }
    var activeDetailTab by rememberSaveable { mutableIntStateOf(0) }

    val chartAlertLines = remember(stockAlerts) {
        stockAlerts.mapNotNull { rule ->
            if (!rule.isEnabled) return@mapNotNull null
            val type = runCatching { AlertType.valueOf(rule.alertType) }.getOrNull() ?: return@mapNotNull null
            if (!type.requiresPriceThreshold) return@mapNotNull null
            val isBuyOrStop = type == AlertType.BUY_BELOW || type == AlertType.STOP_LOSS
            ChartAlertLine(
                price = rule.thresholdValue,
                label = "${type.shortBadge} ¥${formatPrice(rule.thresholdValue)}",
                isBuyOrStopSignal = isBuyOrStop
            )
        }
    }

    Scaffold(
        containerColor = ObsidianBg,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = TerminalSlate),
                navigationIcon = {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("detail_back_button")
                    ) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                title = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = quote?.name ?: state.fallbackName.ifBlank { state.symbol },
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        quote?.let {
                            MarketBadge("${it.market.label} ${it.code}")
                        }
                    }
                },
                actions = {
                    OutlinedButton(
                        onClick = onOpenReplay,
                        border = BorderStroke(1.dp, CyanSignal.copy(alpha = 0.7f)),
                        shape = RoundedCornerShape(8.dp),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("detail_open_replay")
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.History,
                            contentDescription = null,
                            tint = CyanSignal,
                            modifier = Modifier.size(15.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = "历史回放",
                            style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
                            color = CyanSignal,
                            maxLines = 1
                        )
                    }
                    IconButton(
                        onClick = { showAlertDialog = true },
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("detail_add_alert_button")
                    ) {
                        Icon(
                            Icons.Filled.NotificationsActive,
                            contentDescription = "设买卖提醒",
                            tint = TerminalAmber
                        )
                    }
                }
            )
        },
        modifier = modifier
    ) { innerPadding ->
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            val adaptiveChartHeight = if (maxHeight < 660.dp) 136.dp else 168.dp

            Column(modifier = Modifier.fillMaxSize()) {
                // UPPER FIXED ANCHOR: Compact Quote Strip + Period Chips + Chart + Quick Actions
                Surface(
                    color = TerminalSlate,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        // Compact Quote Strip
                        val priceColor = quote?.let { marketColors.colorForChange(it.changePct) } ?: TextSecondary
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column {
                                Text(
                                    text = quote?.let { "¥${formatPrice(it.price)}" } ?: "--.--",
                                    style = TerminalMonoLarge.copy(fontSize = 24.sp),
                                    color = priceColor
                                )
                                quote?.let { q ->
                                    Text(
                                        text = "${if (q.changeAmt > 0) "+" else ""}${formatPrice(q.changeAmt)}  ${formatSignedPct(q.changePct)} · ${q.timestampLabel}",
                                        style = TerminalMonoSmall.copy(fontSize = 11.sp),
                                        color = priceColor
                                    )
                                }
                            }
                            if (quote != null) {
                                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                        MiniMetric("开", formatPrice(quote.open))
                                        MiniMetric("高", formatPrice(quote.high))
                                    }
                                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                        MiniMetric("低", formatPrice(quote.low))
                                        MiniMetric("换", "${String.format("%.1f", quote.turnoverRate)}%")
                                    }
                                }
                            }
                        }

                        // Period Switcher + Quick Actions Row
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                KlinePeriod.entries.forEach { period ->
                                    FilterChip(
                                        selected = state.period == period,
                                        onClick = { onChangePeriod(period) },
                                        label = { Text(period.label, style = TerminalMonoSmall.copy(fontSize = 11.sp)) },
                                        colors = FilterChipDefaults.filterChipColors(
                                            selectedContainerColor = TerminalAmberDim,
                                            selectedLabelColor = TerminalAmber
                                        ),
                                        modifier = Modifier
                                            .height(30.dp)
                                            .testTag("period_chip_${period.name}")
                                    )
                                }
                            }
                        }

                        // Chart Canvas
                        when {
                            state.isChartLoading -> {
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = ElevatedCardBg,
                                    border = BorderStroke(1.dp, HairlineBorder),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(adaptiveChartHeight + 36.dp)
                                ) {
                                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                        CircularProgressIndicator(color = TerminalAmber, modifier = Modifier.size(24.dp))
                                    }
                                }
                            }
                            state.period == KlinePeriod.MINUTE -> {
                                IntradayMinuteChart(
                                    points = state.minutePoints,
                                    prevClose = quote?.prevClose ?: 0.0,
                                    alertLines = chartAlertLines,
                                    chartHeight = adaptiveChartHeight
                                )
                            }
                            else -> {
                                CandlestickKlineChart(
                                    bars = state.klineBars,
                                    alertLines = chartAlertLines,
                                    chartHeight = adaptiveChartHeight
                                )
                            }
                        }

                        state.chartError?.let { err ->
                            Text(err, style = MaterialTheme.typography.bodySmall, color = TextMuted)
                        }
                        state.chartCacheLabel?.let {
                            Text(it, style = MaterialTheme.typography.bodySmall, color = TerminalAmber)
                        }

                        // Compact 3-button Action Row
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = onToggleWatchlist,
                                border = BorderStroke(1.dp, if (isInWatchlist) CyanSignal else TerminalAmber),
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(36.dp)
                                    .testTag("detail_toggle_watchlist")
                            ) {
                                Icon(
                                    imageVector = if (isInWatchlist) Icons.Filled.Check else Icons.Filled.Add,
                                    contentDescription = null,
                                    tint = if (isInWatchlist) CyanSignal else TerminalAmber,
                                    modifier = Modifier.size(14.dp)
                                )
                                Spacer(Modifier.width(4.dp))
                                Text(
                                    text = if (isInWatchlist) "已自选" else "加自选",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (isInWatchlist) CyanSignal else TerminalAmber
                                )
                            }

                            OutlinedButton(
                                onClick = { showHoldingDialog = true },
                                border = BorderStroke(1.dp, HairlineBorder),
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(36.dp)
                                    .testTag("detail_record_holding")
                            ) {
                                Icon(Icons.Filled.AccountBalanceWallet, contentDescription = null, tint = TerminalAmber, modifier = Modifier.size(14.dp))
                                Spacer(Modifier.width(4.dp))
                                Text(
                                    text = if (holding != null) "编辑持仓" else "记持仓",
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }

                            Button(
                                onClick = { showAlertDialog = true },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = TerminalAmber,
                                    contentColor = Color.White
                                ),
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(36.dp)
                                    .testTag("detail_set_alert")
                            ) {
                                Text("设买卖提醒", style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Bold))
                            }
                        }
                    }
                }

                HorizontalDivider(color = HairlineBorder)

                // LOWER TABBED AREA: 规则观察示例 | 量化指标 | 公告资讯
                TabRow(
                    selectedTabIndex = activeDetailTab,
                    containerColor = TerminalSlate,
                    contentColor = TerminalAmber,
                    indicator = { tabPositions ->
                        if (activeDetailTab < tabPositions.size) {
                            TabRowDefaults.SecondaryIndicator(
                                modifier = Modifier.tabIndicatorOffset(tabPositions[activeDetailTab]),
                                height = 2.5.dp,
                                color = TerminalAmber
                            )
                        }
                    },
                    divider = { HorizontalDivider(color = HairlineBorder) }
                ) {
                    Tab(
                        selected = activeDetailTab == 0,
                        onClick = { activeDetailTab = 0 },
                        text = {
                            Text(
                                "规则观察示例",
                                style = MaterialTheme.typography.titleSmall,
                                color = if (activeDetailTab == 0) TerminalAmber else TextSecondary
                            )
                        },
                        modifier = Modifier
                            .height(40.dp)
                            .testTag("detail_tab_ai")
                    )
                    Tab(
                        selected = activeDetailTab == 1,
                        onClick = { activeDetailTab = 1 },
                        text = {
                            Text(
                                "量化指标",
                                style = MaterialTheme.typography.titleSmall,
                                color = if (activeDetailTab == 1) TerminalAmber else TextSecondary
                            )
                        },
                        modifier = Modifier
                            .height(40.dp)
                            .testTag("detail_tab_indicators")
                    )
                    Tab(
                        selected = activeDetailTab == 2,
                        onClick = { activeDetailTab = 2 },
                        text = {
                            Text(
                                "公告资讯 (${state.stockNews.size})",
                                style = MaterialTheme.typography.titleSmall,
                                color = if (activeDetailTab == 2) TerminalAmber else TextSecondary
                            )
                        },
                        modifier = Modifier
                            .height(40.dp)
                            .testTag("detail_tab_news")
                    )
                }

                // Tab Content Container
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                ) {
                    when (activeDetailTab) {
                        0 -> {
                            Column(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .verticalScroll(rememberScrollState())
                                    .padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Icon(Icons.Outlined.Info, contentDescription = null, tint = CyanSignal, modifier = Modifier.size(16.dp))
                                        Text("规则观察示例", style = MaterialTheme.typography.titleSmall, color = CyanSignal)
                                    }
                                    Button(
                                        onClick = onGenerateAiStrategy,
                                        enabled = quote != null && state.aiStrategyState !is AsyncUiState.Loading,
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = CyanSignal,
                                            contentColor = Color.White
                                        ),
                                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                                        modifier = Modifier
                                            .height(34.dp)
                                            .testTag("generate_ai_strategy_button")
                                    ) {
                                        Text(
                                            text = if (state.aiStrategyState is AsyncUiState.Success) "更新示例" else "查看示例",
                                            style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Bold)
                                        )
                                    }
                                }

                                RuleObservationNoticeBanner()

                                when (val aiState = state.aiStrategyState) {
                                    is AsyncUiState.Idle -> {
                                        Surface(
                                            shape = RoundedCornerShape(10.dp),
                                            color = TerminalSlate,
                                            border = BorderStroke(1.dp, HairlineBorder),
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Text(
                                                text = "点击「查看示例」，查看当前行情下满足的指标条件和示例价位。",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = TextSecondary,
                                                modifier = Modifier.padding(12.dp)
                                            )
                                        }
                                    }
                                    is AsyncUiState.Loading -> {
                                        Row(
                                            modifier = Modifier.padding(12.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = CyanSignal)
                                            Text("正在整理指标条件和资讯…", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                                        }
                                    }
                                    is AsyncUiState.Error -> {
                                        Text(aiState.message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                                    }
                                    is AsyncUiState.Success -> {
                                        val advice = aiState.data
                                        Surface(
                                            shape = RoundedCornerShape(10.dp),
                                            color = TerminalSlate,
                                            border = BorderStroke(1.dp, HairlineBorder),
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Column(
                                                modifier = Modifier.padding(12.dp),
                                                verticalArrangement = Arrangement.spacedBy(8.dp)
                                            ) {
                                                Row(
                                                    modifier = Modifier.fillMaxWidth(),
                                                    horizontalArrangement = Arrangement.SpaceBetween,
                                                    verticalAlignment = Alignment.CenterVertically
                                                ) {
                                                    MarketBadge(
                                                        text = advice.signal,
                                                        containerColor = TerminalAmberDim,
                                                        textColor = TerminalAmber
                                                    )
                                                    Text(
                                                        text = advice.generatedAt,
                                                        style = TerminalMonoSmall,
                                                        color = TextMuted
                                                    )
                                                }
                                                Row(
                                                    modifier = Modifier.fillMaxWidth(),
                                                    horizontalArrangement = Arrangement.SpaceBetween
                                                ) {
                                                    MetricCell("观察区间", advice.entryZone, CyanSignal)
                                                    MetricCell("上方示例价", advice.takeProfitTarget, TerminalAmber)
                                                    MetricCell("下方示例价", advice.stopLossLevel, marketColors.downColor)
                                                }
                                                if (advice.suggestedBuyPrice != null ||
                                                    advice.suggestedTakeProfitPrice != null ||
                                                    advice.suggestedStopLossPrice != null
                                                ) {
                                                    Button(
                                                        onClick = { onCreateAlertsFromAi(advice) },
                                                        colors = ButtonDefaults.buttonColors(
                                                            containerColor = TerminalAmber,
                                                            contentColor = Color.White
                                                        ),
                                                        shape = RoundedCornerShape(8.dp),
                                                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                                        modifier = Modifier
                                                            .fillMaxWidth()
                                                            .height(36.dp)
                                                            .testTag("ai_create_alerts_button")
                                                    ) {
                                                        Icon(
                                                            Icons.Filled.NotificationsActive,
                                                            contentDescription = null,
                                                            modifier = Modifier.size(15.dp)
                                                        )
                                                        Spacer(Modifier.width(6.dp))
                                                        Text(
                                                            text = "设置示例价位提醒",
                                                            style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Bold)
                                                        )
                                                    }
                                                    Text(
                                                        "设置后创建单次行情提醒，并可能更新该股已有的同类独立提醒。",
                                                        style = MaterialTheme.typography.bodySmall,
                                                        color = TextMuted
                                                    )
                                                }
                                                HorizontalDivider(color = HairlineBorder)
                                                Text(advice.technicalSummary, style = MaterialTheme.typography.bodySmall)
                                                Text("相关资讯：${advice.newsImpact}", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                                                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                                    advice.riskWarnings.forEach { warn ->
                                                        Text("• $warn", style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp), color = TextMuted)
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                                DisclaimerFooter()
                            }
                        }

                        1 -> {
                            Column(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .verticalScroll(rememberScrollState())
                                    .padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                state.indicators?.let { ind ->
                                    Surface(
                                        shape = RoundedCornerShape(10.dp),
                                        color = TerminalSlate,
                                        border = BorderStroke(1.dp, HairlineBorder),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Column(
                                            modifier = Modifier.padding(12.dp),
                                            verticalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Text("均线与动量指标", style = MaterialTheme.typography.titleSmall)
                                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                                    if (ind.maGoldenCross) {
                                                        MarketBadge("MA5/20 金叉", textColor = marketColors.upColor)
                                                    }
                                                    if (ind.maDeathCross) {
                                                        MarketBadge("MA5/20 死叉", textColor = marketColors.downColor)
                                                    }
                                                }
                                            }
                                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                                MetricCell("MA5", ind.ma5?.let { formatPrice(it) } ?: "--", Ma5Color)
                                                MetricCell("MA10", ind.ma10?.let { formatPrice(it) } ?: "--", Ma10Color)
                                                MetricCell("MA20", ind.ma20?.let { formatPrice(it) } ?: "--", Ma20Color)
                                                MetricCell("量比", ind.volumeRatio?.let { String.format("%.2f", it) } ?: "--", CyanSignal)
                                            }
                                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                                MetricCell("RSI(14)", ind.rsiZoneLabel)
                                                MetricCell(
                                                    "MACD柱",
                                                    ind.macdHist?.let { String.format("%.3f", it) } ?: "--",
                                                    if ((ind.macdHist ?: 0.0) >= 0) marketColors.upColor else marketColors.downColor
                                                )
                                            }
                                        }
                                    }
                                }

                                if (quote != null) {
                                    Surface(
                                        shape = RoundedCornerShape(10.dp),
                                        color = TerminalSlate,
                                        border = BorderStroke(1.dp, HairlineBorder),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Column(
                                            modifier = Modifier.padding(12.dp),
                                            verticalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            Text("盘口与估值概况", style = MaterialTheme.typography.titleSmall)
                                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                                MetricCell("昨收", formatPrice(quote.prevClose))
                                                MetricCell("成交额", formatTurnoverWan(quote.turnoverWan))
                                                MetricCell("市盈率", if (quote.peRatio > 0) String.format("%.1f", quote.peRatio) else "--")
                                                MetricCell("总市值", "${String.format("%.0f", quote.totalMarketCapYi)}亿")
                                            }
                                        }
                                    }
                                }
                                DisclaimerFooter()
                            }
                        }

                        else -> {
                            if (state.isNewsLoading) {
                                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                    CircularProgressIndicator(color = TerminalAmber, modifier = Modifier.size(22.dp))
                                }
                            } else if (state.stockNews.isEmpty()) {
                                Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                                    Text("近期暂无相关新发公告。", style = MaterialTheme.typography.bodySmall, color = TextMuted)
                                }
                            } else {
                                LazyColumn(modifier = Modifier.fillMaxSize()) {
                                    items(state.stockNews, key = { it.id }) { news ->
                                        Column(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .background(TerminalSlate)
                                                .clickable {
                                                    runCatching {
                                                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(news.url)))
                                                    }
                                                }
                                                .padding(horizontal = 12.dp, vertical = 10.dp)
                                        ) {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.SpaceBetween
                                            ) {
                                                MarketBadge(news.source, textColor = CyanSignal)
                                                Text(news.publishTime, style = TerminalMonoSmall.copy(fontSize = 11.sp), color = TextMuted)
                                            }
                                            Spacer(Modifier.height(4.dp))
                                            Text(news.title, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                        }
                                        HorizontalDivider(color = HairlineBorder)
                                    }
                                    item { DisclaimerFooter() }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showHoldingDialog && quote != null) {
        AddOrEditHoldingDialog(
            initialHolding = holding,
            prefillQuote = quote,
            onDismiss = { showHoldingDialog = false },
            onSave = { id, sym, code, name, shares, cost, tp, sl, notes, autoAlert ->
                onSaveHolding(id, sym, code, name, shares, cost, tp, sl, notes, autoAlert)
                showHoldingDialog = false
            }
        )
    }

    if (showAlertDialog && quote != null) {
        CreateAlertRuleDialog(
            prefillQuote = quote,
            onDismiss = { showAlertDialog = false },
            onSave = { sym, code, name, type, threshold, triggerOnce ->
                onSaveAlert(sym, code, name, type, threshold, triggerOnce)
                showAlertDialog = false
            }
        )
    }
}

@Composable
private fun MiniMetric(label: String, value: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp), color = TextMuted)
        Text(value, style = TerminalMonoSmall.copy(fontSize = 11.sp))
    }
}

@Composable
private fun MetricCell(
    label: String,
    value: String,
    valueColor: Color = MaterialTheme.colorScheme.onBackground,
) {
    Column {
        Text(label, style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp), color = TextMuted)
        Spacer(Modifier.height(2.dp))
        Text(value, style = TerminalMonoSmall, color = valueColor)
    }
}
