package com.example.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.outlined.Category
import androidx.compose.material.icons.outlined.Clear
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.domain.premarket.DataFreshnessStatus
import com.example.domain.premarket.HoldingBriefingConfig
import com.example.domain.premarket.HoldingComparisonItem
import com.example.domain.premarket.IndustryCatalogItem
import com.example.domain.premarket.MacroTheme
import com.example.domain.premarket.MatchedBriefingItem
import com.example.domain.premarket.OverseasQuoteObservation
import com.example.domain.premarket.ParsedBriefingEvent
import com.example.domain.premarket.PremarketBriefingSnapshot
import com.example.domain.premarket.PremarketCutoffAndAlignment
import com.example.domain.premarket.SourceStatusSnapshot
import com.example.domain.premarket.TreasuryYieldObservation
import com.example.ui.PremarketBriefingUiState
import com.example.ui.components.DisclaimerFooter
import com.example.ui.components.MarketBadge
import com.example.ui.components.formatEpochTime
import com.example.ui.components.formatSignedPct
import com.example.ui.theme.CyanSignal
import com.example.ui.theme.CyanSignalDim
import com.example.ui.theme.ElevatedCardBg
import com.example.ui.theme.FlatNeutral
import com.example.ui.theme.HairlineBorder
import com.example.ui.theme.LocalMarketColors
import com.example.ui.theme.MidnightSteel
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.TerminalAmber
import com.example.ui.theme.TerminalAmberDim
import com.example.ui.theme.TerminalMonoMedium
import com.example.ui.theme.TerminalMonoSmall
import com.example.ui.theme.TerminalSlate
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PremarketBriefingScreen(
    state: PremarketBriefingUiState,
    notifyEnabled: Boolean,
    hasNotificationPermission: Boolean,
    onBack: () -> Unit,
    onRefresh: (forceCatalogRefresh: Boolean) -> Unit,
    onToggleNotifyEnabled: (Boolean) -> Unit,
    onRequestNotificationPermission: () -> Unit,
    onSelectHoldingIndustry: (symbol: String, bkCode: String?, industryName: String?) -> Unit,
    onToggleHoldingTheme: (symbol: String, theme: MacroTheme) -> Unit,
    onAddManualEvent: (title: String, dateIso: String, httpsUrl: String, themes: Set<MacroTheme>, onSuccess: () -> Unit) -> Unit,
    onClearManualEventError: () -> Unit,
    onDeleteManualEvent: (dedupeKey: String) -> Unit,
    modifier: Modifier = Modifier,
) {
    BackHandler(onBack = onBack)

    val context = LocalContext.current
    var industryPickerTarget by remember { mutableStateOf<HoldingBriefingConfig?>(null) }
    var showAddManualDialog by remember { mutableStateOf(false) }
    var pendingEnableNotifyAfterPerm by remember { mutableStateOf(false) }
    var showSourceStatuses by rememberSaveable { mutableStateOf(false) }
    var showUnmatchedEvents by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(hasNotificationPermission, pendingEnableNotifyAfterPerm) {
        if (pendingEnableNotifyAfterPerm && hasNotificationPermission) {
            pendingEnableNotifyAfterPerm = false
            onToggleNotifyEnabled(true)
        }
    }

    val openExternalHttpsUrl: (String) -> Unit = { url ->
        if (url.lowercase(Locale.US).startsWith("https://")) {
            runCatching {
                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
            }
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
                            .testTag("briefing_back_button")
                    ) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                title = {
                    Column {
                        Text(
                            text = "盘前风险简报",
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                            color = TextPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        val subtitle = state.snapshot?.let { snap ->
                            val ts = snap.lastRefreshedAtMillis?.let { formatEpochTime(it) } ?: "未完成全量刷新"
                            val range = snap.benchmarkDateRange ?: "大盘窗口待对齐"
                            "基准 $range · 更新 $ts"
                        } ?: "本地匹配 · 官方来源"
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp),
                            color = TextMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                },
                actions = {
                    IconButton(
                        onClick = {
                            onClearManualEventError()
                            showAddManualDialog = true
                        },
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("open_add_manual_event_button")
                    ) {
                        Icon(Icons.Filled.Add, contentDescription = "添加手动事件", tint = CyanSignal)
                    }
                    IconButton(
                        onClick = { onRefresh(false) },
                        enabled = !state.isRefreshing,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("briefing_refresh_button")
                    ) {
                        if (state.isRefreshing) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = TerminalAmber
                            )
                        } else {
                            Icon(Icons.Filled.Refresh, contentDescription = "刷新简报", tint = TerminalAmber)
                        }
                    }
                }
            )
        },
        modifier = modifier
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            if (state.isRefreshing && state.snapshot != null) {
                LinearProgressIndicator(
                    color = TerminalAmber,
                    trackColor = MidnightSteel,
                    modifier = Modifier.fillMaxWidth()
                )
            }

            when {
                state.isLoading && state.snapshot == null -> {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(24.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            CircularProgressIndicator(color = TerminalAmber)
                            Text(
                                text = "正在拉取沪深前复权日K、行业基准、海外市场与官方事件源...",
                                style = MaterialTheme.typography.bodySmall,
                                color = TextSecondary,
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                }

                state.snapshot == null && !state.errorMessage.isNullOrBlank() -> {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(24.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.WarningAmber,
                                contentDescription = null,
                                tint = TerminalAmber,
                                modifier = Modifier.size(36.dp)
                            )
                            Text("盘前简报加载失败", style = MaterialTheme.typography.titleSmall, color = TextPrimary)
                            Text(
                                text = state.errorMessage,
                                style = MaterialTheme.typography.bodySmall,
                                color = TextSecondary,
                                textAlign = TextAlign.Center
                            )
                            Button(
                                onClick = { onRefresh(false) },
                                colors = ButtonDefaults.buttonColors(containerColor = TerminalAmber, contentColor = Color.White),
                                modifier = Modifier.testTag("retry_briefing_full_button")
                            ) {
                                Text("重试拉取")
                            }
                        }
                    }
                }

                else -> {
                    val snapshot = state.snapshot ?: return@Column
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxSize()
                            .testTag("premarket_briefing_list"),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        // 1. Notification Control + Source Health Overview Card
                        item {
                            BriefingControlAndStatusCard(
                                snapshot = snapshot,
                                errorMessage = state.errorMessage,
                                lastNotificationHint = state.lastNotificationHint,
                                notifyEnabled = notifyEnabled,
                                hasNotificationPermission = hasNotificationPermission,
                                showSourceStatuses = showSourceStatuses,
                                onToggleNotify = { checked ->
                                    if (checked) {
                                        if (hasNotificationPermission) {
                                            onToggleNotifyEnabled(true)
                                        } else {
                                            pendingEnableNotifyAfterPerm = true
                                            onRequestNotificationPermission()
                                        }
                                    } else {
                                        pendingEnableNotifyAfterPerm = false
                                        onToggleNotifyEnabled(false)
                                    }
                                },
                                onRequestPermission = onRequestNotificationPermission,
                                onToggleSourceStatuses = { showSourceStatuses = !showSourceStatuses },
                                onRetry = { onRefresh(false) }
                            )
                        }

                        // 2. Section 1: Matched Risk Events (High Priority)
                        item {
                            BriefingSectionHeader(
                                title = "关联持仓的风险事件 (${snapshot.matchedBriefingItems.size})",
                                subtitle = "按来源类别展示原文标题、日期与主题参考行情，不猜测因果",
                                actionLabel = "手动事件",
                                onActionClick = {
                                    onClearManualEventError()
                                    showAddManualDialog = true
                                },
                                actionTag = "add_manual_event_inline_button"
                            )
                        }

                        if (snapshot.matchedBriefingItems.isEmpty()) {
                            item {
                                EmptyMatchedEventsCard(
                                    holdingsCount = snapshot.holdingsCountDeduplicated,
                                    unmatchedCount = snapshot.unmatchedEventsCount
                                )
                            }
                        } else {
                            items(
                                items = snapshot.matchedBriefingItems,
                                key = { "matched_${it.event.dedupeKey}" }
                            ) { item ->
                                MatchedBriefingEventCard(
                                    item = item,
                                    onOpenUrl = openExternalHttpsUrl,
                                    onDeleteManual = onDeleteManualEvent
                                )
                            }
                        }

                        // Collapsible Unmatched Official / Manual Events
                        if (snapshot.unmatchedEvents.isNotEmpty()) {
                            item {
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = TerminalSlate,
                                    border = BorderStroke(1.dp, HairlineBorder),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column(modifier = Modifier.padding(12.dp)) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clickable { showUnmatchedEvents = !showUnmatchedEvents }
                                                .minimumInteractiveComponentSize()
                                                .testTag("toggle_unmatched_events"),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = "未关联当前持仓的事件 (${snapshot.unmatchedEvents.size})",
                                                    style = MaterialTheme.typography.titleSmall,
                                                    color = TextPrimary
                                                )
                                                Text(
                                                    text = "为持仓勾选对应主题后可自动纳入上方关联简报",
                                                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp),
                                                    color = TextMuted
                                                )
                                            }
                                            Icon(
                                                imageVector = if (showUnmatchedEvents) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                                                contentDescription = if (showUnmatchedEvents) "收起未关联事件" else "展开未关联事件",
                                                tint = TextSecondary
                                            )
                                        }
                                        AnimatedVisibility(visible = showUnmatchedEvents) {
                                            Column(
                                                modifier = Modifier.padding(top = 8.dp),
                                                verticalArrangement = Arrangement.spacedBy(8.dp)
                                            ) {
                                                snapshot.unmatchedEvents.forEach { ev ->
                                                    HorizontalDivider(color = HairlineBorder)
                                                    UnmatchedEventRow(
                                                        event = ev,
                                                        onOpenUrl = openExternalHttpsUrl,
                                                        onDeleteManual = onDeleteManualEvent
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        // 3. Section 2: Holdings vs Primary Industry 5-Day Alignment & Config
                        item {
                            Spacer(Modifier.height(2.dp))
                            BriefingSectionHeader(
                                title = "持仓个股 vs 主行业（近 5 日对齐）(${snapshot.holdingsCountDeduplicated})",
                                subtitle = "基准：${snapshot.benchmarkSourceLabel} · 同标的共用配置 · 不自动推断行业"
                            )
                        }

                        item {
                            BenchmarkSummaryStrip(snapshot = snapshot)
                        }

                        if (snapshot.holdingsCountDeduplicated == 0) {
                            item {
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = TerminalSlate,
                                    border = BorderStroke(1.dp, HairlineBorder),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("briefing_empty_holdings")
                                ) {
                                    Column(
                                        modifier = Modifier.padding(16.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Text(
                                            text = "当前暂无持仓记录",
                                            style = MaterialTheme.typography.titleSmall,
                                            color = TextPrimary
                                        )
                                        Text(
                                            text = "请先在「持仓」页录入持股，即可为每只标的选定东财主行业、勾选关联主题并对比近 5 日相对强弱。下方的海外市场、美债与官方事件区仍可正常浏览。",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = TextSecondary
                                        )
                                    }
                                }
                            }
                        } else {
                            items(
                                items = snapshot.holdingComparisons,
                                key = { "holding_${it.config.symbol}" }
                            ) { item ->
                                HoldingComparisonCard(
                                    item = item,
                                    onPickIndustry = { industryPickerTarget = item.config },
                                    onClearIndustry = {
                                        onSelectHoldingIndustry(item.config.symbol, null, null)
                                    },
                                    onToggleTheme = { theme ->
                                        onToggleHoldingTheme(item.config.symbol, theme)
                                    }
                                )
                            }
                        }

                        // 4. Section 3: Overseas Markets & US 10Y Treasury Yield
                        item {
                            Spacer(Modifier.height(2.dp))
                            BriefingSectionHeader(
                                title = "海外市场与美债参照",
                                subtitle = "美股按美东收盘日线、原油按连续合约已完成日线、美债按财政部 XML，独立标注观察日期"
                            )
                        }

                        items(
                            items = snapshot.overseasSeries,
                            key = { "overseas_${it.seriesKey}" }
                        ) { obs ->
                            OverseasObservationCard(obs = obs)
                        }

                        item {
                            TreasuryYieldCard(obs = snapshot.treasuryYield)
                        }

                        item {
                            DisclaimerFooter(
                                modifier = Modifier.padding(top = 4.dp, bottom = 12.dp)
                            )
                        }
                    }
                }
            }
        }
    }

    industryPickerTarget?.let { target ->
        IndustryPickerDialog(
            holding = target,
            catalog = state.industryCatalog,
            isRefreshing = state.isRefreshing,
            onRefreshCatalog = { onRefresh(true) },
            onSelect = { item ->
                onSelectHoldingIndustry(target.symbol, item.bkCode, item.name)
                industryPickerTarget = null
            },
            onClear = {
                onSelectHoldingIndustry(target.symbol, null, null)
                industryPickerTarget = null
            },
            onDismiss = { industryPickerTarget = null }
        )
    }

    if (showAddManualDialog) {
        AddManualEventDialog(
            errorMessage = state.manualEventError,
            onDismiss = {
                onClearManualEventError()
                showAddManualDialog = false
            },
            onSubmit = { title, dateIso, httpsUrl, themes ->
                onAddManualEvent(title, dateIso, httpsUrl, themes) {
                    showAddManualDialog = false
                }
            }
        )
    }
}

@Composable
private fun BriefingControlAndStatusCard(
    snapshot: PremarketBriefingSnapshot,
    errorMessage: String?,
    lastNotificationHint: String?,
    notifyEnabled: Boolean,
    hasNotificationPermission: Boolean,
    showSourceStatuses: Boolean,
    onToggleNotify: (Boolean) -> Unit,
    onRequestPermission: () -> Unit,
    onToggleSourceStatuses: () -> Unit,
    onRetry: () -> Unit,
) {
    val failedStatuses = snapshot.sourceStatuses.filter { !it.lastErrorMessage.isNullOrBlank() }
    val hasCacheFallback = snapshot.overseasSeries.any { it.freshnessStatus == DataFreshnessStatus.CACHE_FALLBACK } ||
        snapshot.treasuryYield.freshnessStatus == DataFreshnessStatus.CACHE_FALLBACK

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = TerminalSlate,
        border = BorderStroke(1.dp, HairlineBorder),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // Notification toggle row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.Top
                ) {
                    Icon(
                        imageVector = Icons.Outlined.NotificationsActive,
                        contentDescription = null,
                        tint = if (notifyEnabled) TerminalAmber else TextMuted,
                        modifier = Modifier
                            .padding(top = 2.dp)
                            .size(18.dp)
                    )
                    Column {
                        Text(
                            text = "盘前简报通知（工作日 07:30–09:30）",
                            style = MaterialTheme.typography.titleSmall,
                            color = TextPrimary
                        )
                        Text(
                            text = "默认关闭；仅推送匹配当前持仓主题的 72 小时内官方新事件，每日最多 1 条（不含手动记录）。",
                            style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp),
                            color = TextSecondary
                        )
                    }
                }
                Spacer(Modifier.width(8.dp))
                Switch(
                    checked = notifyEnabled,
                    onCheckedChange = onToggleNotify,
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = Color.White,
                        checkedTrackColor = TerminalAmber
                    ),
                    modifier = Modifier.testTag("toggle_premarket_notify")
                )
            }

            if (!hasNotificationPermission) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = TerminalAmberDim,
                    border = BorderStroke(0.5.dp, TerminalAmber.copy(alpha = 0.45f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "系统通知权限未开启，开启通知前需先授权",
                            style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp),
                            color = TerminalAmber,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(
                            onClick = onRequestPermission,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                            modifier = Modifier.testTag("request_briefing_notif_permission")
                        ) {
                            Text("去授权", color = TerminalAmber, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }

            if (!lastNotificationHint.isNullOrBlank()) {
                Text(
                    text = lastNotificationHint,
                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp),
                    color = CyanSignal
                )
            }

            HorizontalDivider(color = HairlineBorder)

            // Benchmark + source health summary
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (failedStatuses.isEmpty() && !hasCacheFallback && errorMessage.isNullOrBlank()) {
                            "基准：${snapshot.benchmarkSourceLabel} · 行业目录 ${snapshot.industryCatalogCount} 个 · 状态正常"
                        } else {
                            "部分数据源异常或使用旧缓存（异常 ${failedStatuses.size} 项），下方已逐项标明来源与原日期"
                        },
                        style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp),
                        color = if (failedStatuses.isEmpty() && !hasCacheFallback) TextSecondary else TerminalAmber
                    )
                    if (!errorMessage.isNullOrBlank()) {
                        Text(
                            text = errorMessage,
                            style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp),
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
                if (failedStatuses.isNotEmpty() || !errorMessage.isNullOrBlank()) {
                    OutlinedButton(
                        onClick = onRetry,
                        border = BorderStroke(1.dp, TerminalAmber.copy(alpha = 0.6f)),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        modifier = Modifier
                            .heightIn(min = 34.dp)
                            .testTag("retry_briefing_button")
                    ) {
                        Text("重试", style = MaterialTheme.typography.bodySmall, color = TerminalAmber)
                    }
                }
            }

            if (snapshot.sourceStatuses.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(onClick = onToggleSourceStatuses)
                        .padding(vertical = 2.dp)
                        .testTag("toggle_source_statuses"),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "查看各数据源状态 (${snapshot.sourceStatuses.size})",
                        style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp),
                        color = CyanSignal
                    )
                    Icon(
                        imageVector = if (showSourceStatuses) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                        contentDescription = if (showSourceStatuses) "收起数据源状态" else "展开数据源状态",
                        tint = CyanSignal,
                        modifier = Modifier.size(16.dp)
                    )
                }

                AnimatedVisibility(visible = showSourceStatuses) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(ElevatedCardBg, RoundedCornerShape(8.dp))
                            .padding(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        snapshot.sourceStatuses.forEach { st ->
                            SourceStatusRow(st)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SourceStatusRow(status: SourceStatusSnapshot) {
    val hasError = !status.lastErrorMessage.isNullOrBlank()
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = status.displayName,
            style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp),
            color = TextPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = when {
                !hasError -> "正常 · ${formatEpochTime(status.lastAttemptAtMillis)}"
                status.usedCachedFallback -> "失败(用旧缓存)：${status.lastErrorMessage}"
                else -> "未获取：${status.lastErrorMessage}"
            },
            style = TerminalMonoSmall.copy(fontSize = 10.sp),
            color = if (hasError) TerminalAmber else TextMuted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun BriefingSectionHeader(
    title: String,
    subtitle: String,
    actionLabel: String? = null,
    onActionClick: (() -> Unit)? = null,
    actionTag: String? = null,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 2.dp, vertical = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                color = TextPrimary
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp),
                color = TextMuted
            )
        }
        if (actionLabel != null && onActionClick != null) {
            OutlinedButton(
                onClick = onActionClick,
                border = BorderStroke(1.dp, CyanSignal.copy(alpha = 0.6f)),
                shape = RoundedCornerShape(8.dp),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                modifier = Modifier
                    .heightIn(min = 36.dp)
                    .minimumInteractiveComponentSize()
                    .let { if (actionTag != null) it.testTag(actionTag) else it }
            ) {
                Icon(Icons.Filled.Add, contentDescription = null, tint = CyanSignal, modifier = Modifier.size(14.dp))
                Spacer(Modifier.width(3.dp))
                Text(actionLabel, style = MaterialTheme.typography.bodySmall, color = CyanSignal)
            }
        }
    }
}

@Composable
private fun EmptyMatchedEventsCard(
    holdingsCount: Int,
    unmatchedCount: Int,
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = TerminalSlate,
        border = BorderStroke(1.dp, HairlineBorder),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("briefing_empty_matched_events")
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.Top
        ) {
            Icon(
                imageVector = Icons.Outlined.Info,
                contentDescription = null,
                tint = CyanSignal,
                modifier = Modifier
                    .padding(top = 2.dp)
                    .size(16.dp)
            )
            Text(
                text = when {
                    holdingsCount == 0 -> "尚未录入持仓；录入手持标的并勾选关注主题后，此处会自动显示与之匹配的官方风险事件与主题参考行情。"
                    unmatchedCount > 0 -> "已拉取 $unmatchedCount 条官方事件，但尚未与持仓勾选的主题重合。请在下方持仓卡片勾选「芯片与算力 / 原油供给 / 燃油成本 / 美国利率」，或查看下方未关联列表。"
                    else -> "暂无事件记录，可点击右上角刷新官方源，或点击「手动事件」补充个人跟踪条目。"
                },
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondary
            )
        }
    }
}

@Composable
private fun MatchedBriefingEventCard(
    item: MatchedBriefingItem,
    onOpenUrl: (String) -> Unit,
    onDeleteManual: (String) -> Unit,
) {
    val event = item.event
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = TerminalSlate,
        border = BorderStroke(1.dp, HairlineBorder),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("matched_event_card_${event.dedupeKey}")
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    if (event.isManual) {
                        MarketBadge(
                            text = "手动记录 · 仅展示不推通知",
                            containerColor = TerminalAmberDim,
                            textColor = TerminalAmber
                        )
                    } else {
                        MarketBadge(
                            text = event.source.categoryLabel,
                            containerColor = CyanSignalDim,
                            textColor = CyanSignal
                        )
                    }
                    event.themes.forEach { t ->
                        MarketBadge(text = t.label)
                    }
                }
                if (event.isManual) {
                    IconButton(
                        onClick = { onDeleteManual(event.dedupeKey) },
                        modifier = Modifier
                            .size(32.dp)
                            .minimumInteractiveComponentSize()
                            .testTag("delete_manual_event_${event.dedupeKey}")
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.DeleteOutline,
                            contentDescription = "删除手动事件",
                            tint = TextMuted,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }

            Text(
                text = event.title,
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                color = TextPrimary
            )

            Text(
                text = buildString {
                    append("来源：").append(event.source.sourceLabel)
                    append(" · 日期：").append(event.publishedDisplay)
                    if (!event.docTypeLabel.isNullOrBlank()) {
                        append(" · ").append(event.docTypeLabel)
                    }
                },
                style = TerminalMonoSmall.copy(fontSize = 10.sp),
                color = TextMuted
            )

            if (item.watchPoints.isNotEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(ElevatedCardBg, RoundedCornerShape(8.dp))
                        .padding(8.dp),
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Text(
                        text = "关联持仓：",
                        style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp, fontWeight = FontWeight.SemiBold),
                        color = TextPrimary
                    )
                    item.watchPoints.forEach { wp ->
                        Text(
                            text = "• $wp",
                            style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp),
                            color = TextSecondary
                        )
                    }
                }
            }

            if (item.relatedMarketRefs.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    item.relatedMarketRefs.forEach { ref ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "${ref.label} (${ref.statusLabel})",
                                style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp),
                                color = TextSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = "${ref.valueText} · ${ref.observationDateText}",
                                style = TerminalMonoSmall.copy(fontSize = 10.sp, fontWeight = FontWeight.SemiBold),
                                color = TextPrimary,
                                maxLines = 1
                            )
                        }
                    }
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onOpenUrl(event.canonicalUrl) }
                    .padding(top = 2.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = event.canonicalUrl,
                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 10.sp),
                    color = TextMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Spacer(Modifier.width(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("打开原文", style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp), color = CyanSignal)
                    Spacer(Modifier.width(3.dp))
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                        contentDescription = "打开原文",
                        tint = CyanSignal,
                        modifier = Modifier.size(13.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun UnmatchedEventRow(
    event: ParsedBriefingEvent,
    onOpenUrl: (String) -> Unit,
    onDeleteManual: (String) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onOpenUrl(event.canonicalUrl) }
            .padding(vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f)
            ) {
                MarketBadge(
                    text = if (event.isManual) "手动 · 仅展示" else event.source.categoryLabel,
                    containerColor = MidnightSteel,
                    textColor = if (event.isManual) TerminalAmber else CyanSignal
                )
                Text(
                    text = "${event.source.sourceLabel} · ${event.publishedDisplay}",
                    style = TerminalMonoSmall.copy(fontSize = 10.sp),
                    color = TextMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (event.isManual) {
                IconButton(
                    onClick = { onDeleteManual(event.dedupeKey) },
                    modifier = Modifier.size(28.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.DeleteOutline,
                        contentDescription = "删除手动事件",
                        tint = TextMuted,
                        modifier = Modifier.size(15.dp)
                    )
                }
            }
        }
        Text(
            text = event.title,
            style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
            color = TextPrimary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun BenchmarkSummaryStrip(snapshot: PremarketBriefingSnapshot) {
    val marketColors = LocalMarketColors.current
    val benchStatus = snapshot.sourceStatuses.firstOrNull { it.sourceKey == "benchmark_1.000001" }
    val pct = snapshot.benchmarkReturnPct

    Surface(
        shape = RoundedCornerShape(10.dp),
        color = ElevatedCardBg,
        border = BorderStroke(1.dp, HairlineBorder),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("premarket_benchmark_summary")
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        text = if (pct != null) {
                            "上证近5日 ${formatSignedPct(pct)}"
                        } else {
                            "上证近5日 缺失"
                        },
                        style = TerminalMonoMedium.copy(fontSize = 13.sp, fontWeight = FontWeight.Bold),
                        color = if (pct != null) marketColors.colorForChange(pct) else TextMuted
                    )
                    if (benchStatus?.usedCachedFallback == true) {
                        MarketBadge(
                            text = "旧缓存",
                            containerColor = TerminalAmberDim,
                            textColor = TerminalAmber
                        )
                    } else if (!benchStatus?.lastErrorMessage.isNullOrBlank()) {
                        MarketBadge(
                            text = "获取失败",
                            containerColor = TerminalAmberDim,
                            textColor = TerminalAmber
                        )
                    }
                }
                Text(
                    text = snapshot.benchmarkDateRange ?: "基准窗口不足 6 日",
                    style = TerminalMonoSmall.copy(fontSize = 10.sp),
                    color = TextMuted
                )
            }
            if (!benchStatus?.lastErrorMessage.isNullOrBlank()) {
                val detail = if (benchStatus?.usedCachedFallback == true) {
                    "旧缓存（${benchStatus.lastErrorMessage}）"
                } else {
                    "未获取：${benchStatus?.lastErrorMessage}"
                }
                Text(
                    text = detail,
                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp),
                    color = TerminalAmber
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HoldingComparisonCard(
    item: HoldingComparisonItem,
    onPickIndustry: () -> Unit,
    onClearIndustry: () -> Unit,
    onToggleTheme: (MacroTheme) -> Unit,
) {
    val marketColors = LocalMarketColors.current
    val cfg = item.config
    val cmp = item.comparison

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = TerminalSlate,
        border = BorderStroke(1.dp, HairlineBorder),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("briefing_holding_${cfg.code}")
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // Row 1: Stock header & benchmark window
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        text = cfg.name,
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                        color = TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    MarketBadge(cfg.code)
                    MarketBadge("合计 ${cfg.totalShares} 股")
                }
                Text(
                    text = if (cmp.windowStartDate != null && cmp.windowEndDate != null) {
                        "${cmp.windowStartDate} ~ ${cmp.windowEndDate}"
                    } else {
                        "基准窗口不足 6 日"
                    },
                    style = TerminalMonoSmall.copy(fontSize = 10.sp),
                    color = TextMuted
                )
            }

            // Source & industry line
            Text(
                text = buildString {
                    append("来源：前复权日K")
                    if (!cfg.industryName.isNullOrBlank()) {
                        append(" · 主行业：").append(cfg.industryName).append(" (").append(cfg.industryBkCode).append(")")
                    } else {
                        append(" · 未设主行业")
                    }
                },
                style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp),
                color = TextSecondary
            )

            // 3-column metrics strip
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(ElevatedCardBg, RoundedCornerShape(8.dp))
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("个股近 5 日", style = MaterialTheme.typography.bodySmall.copy(fontSize = 10.sp), color = TextMuted)
                    val sr = cmp.stockReturnPct
                    Text(
                        text = sr?.let { formatSignedPct(it) } ?: "缺失",
                        style = TerminalMonoMedium.copy(fontSize = 14.sp, fontWeight = FontWeight.Bold),
                        color = if (sr != null) marketColors.colorForChange(sr) else TextMuted
                    )
                }
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.weight(1f)
                ) {
                    Text("主行业近 5 日", style = MaterialTheme.typography.bodySmall.copy(fontSize = 10.sp), color = TextMuted)
                    val ir = cmp.industryReturnPct
                    Text(
                        text = when {
                            !cmp.hasPrimaryIndustry -> "未设"
                            ir != null -> formatSignedPct(ir)
                            else -> "缺失"
                        },
                        style = TerminalMonoMedium.copy(fontSize = 14.sp, fontWeight = FontWeight.Bold),
                        color = if (ir != null) marketColors.colorForChange(ir) else TextMuted
                    )
                }
                Column(
                    horizontalAlignment = Alignment.End,
                    modifier = Modifier.weight(1.1f)
                ) {
                    Text("个股−行业 (百分点)", style = MaterialTheme.typography.bodySmall.copy(fontSize = 10.sp), color = TextMuted)
                    val ex = cmp.excessPctPoints
                    Text(
                        text = ex?.let {
                            val sign = if (it > 0.0) "+" else ""
                            "$sign${String.format(Locale.CHINA, "%.2f", it)} 个百分点"
                        } ?: "--",
                        style = TerminalMonoSmall.copy(fontSize = 13.sp, fontWeight = FontWeight.Bold),
                        color = if (ex != null) marketColors.colorForChange(ex) else TextMuted
                    )
                }
            }

            if (!cmp.stockStatusReason.isNullOrBlank() || !cmp.industryStatusReason.isNullOrBlank()) {
                val reasons = listOfNotNull(cmp.stockStatusReason, cmp.industryStatusReason).joinToString("；")
                Text(
                    text = "数据说明：$reasons",
                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp),
                    color = TerminalAmber
                )
            }

            // Industry selection & clearing row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedButton(
                    onClick = onPickIndustry,
                    border = BorderStroke(1.dp, CyanSignal.copy(alpha = 0.6f)),
                    shape = RoundedCornerShape(8.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    modifier = Modifier
                        .heightIn(min = 36.dp)
                        .minimumInteractiveComponentSize()
                        .testTag("pick_industry_${cfg.code}")
                ) {
                    Icon(Icons.Outlined.Category, contentDescription = null, tint = CyanSignal, modifier = Modifier.size(14.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = cfg.industryName?.let { "行业：$it" } ?: "设置主行业",
                        style = MaterialTheme.typography.bodySmall,
                        color = CyanSignal,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                if (!cfg.industryBkCode.isNullOrBlank()) {
                    OutlinedButton(
                        onClick = onClearIndustry,
                        border = BorderStroke(1.dp, HairlineBorder),
                        shape = RoundedCornerShape(8.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        modifier = Modifier
                            .heightIn(min = 36.dp)
                            .minimumInteractiveComponentSize()
                            .testTag("clear_industry_${cfg.code}")
                    ) {
                        Icon(Icons.Outlined.Clear, contentDescription = "清空主行业", tint = TextSecondary, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(3.dp))
                        Text("清空", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                    }
                }
            }

            // 4 Macro Themes selector
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = "关联主题（多选）",
                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp),
                    color = TextMuted
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    MacroTheme.entries.forEach { theme ->
                        val selected = theme in cfg.themes
                        FilterChip(
                            selected = selected,
                            onClick = { onToggleTheme(theme) },
                            label = { Text(theme.label, style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp)) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = TerminalAmberDim,
                                selectedLabelColor = TerminalAmber
                            ),
                            modifier = Modifier
                                .height(32.dp)
                                .testTag("theme_chip_${cfg.code}_${theme.key}")
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun OverseasObservationCard(obs: OverseasQuoteObservation) {
    val marketColors = LocalMarketColors.current
    val chg = obs.changePct
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = TerminalSlate,
        border = BorderStroke(1.dp, HairlineBorder),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("overseas_card_${obs.seriesKey}")
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        text = obs.displayName,
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    MarketBadge(obs.marketLabel)
                }
                FreshnessStatusBadge(obs.freshnessStatus)
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "来源：${obs.sourceLabel} · 观察日：${obs.prevObservationDate ?: "--"} → ${obs.observationDate ?: "--"}",
                    style = TerminalMonoSmall.copy(fontSize = 10.sp),
                    color = TextMuted,
                    modifier = Modifier.weight(1f)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = if (obs.latestClose != null && chg != null) {
                        "${String.format(Locale.US, "%.2f", obs.latestClose)} (${formatSignedPct(chg)})"
                    } else {
                        "缺失/不可用"
                    },
                    style = TerminalMonoMedium.copy(fontSize = 13.sp, fontWeight = FontWeight.Bold),
                    color = if (chg != null) marketColors.colorForChange(chg) else FlatNeutral
                )
            }

            if (!obs.statusDetail.isNullOrBlank()) {
                Text(
                    text = obs.statusDetail,
                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp),
                    color = TerminalAmber
                )
            }
        }
    }
}

@Composable
private fun TreasuryYieldCard(obs: TreasuryYieldObservation) {
    val marketColors = LocalMarketColors.current
    val bps = obs.changeBps
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = TerminalSlate,
        border = BorderStroke(1.dp, HairlineBorder),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("treasury_us10y_card")
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "美国 10 年期国债收益率 (BC_10YEAR)",
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = TextPrimary,
                    modifier = Modifier.weight(1f)
                )
                FreshnessStatusBadge(obs.freshnessStatus)
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "来源：${obs.sourceLabel} · 观察日：${obs.prevObservationDate ?: "--"} → ${obs.observationDate ?: "--"}",
                    style = TerminalMonoSmall.copy(fontSize = 10.sp),
                    color = TextMuted,
                    modifier = Modifier.weight(1f)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = if (obs.latestYieldPct != null && bps != null) {
                        val sign = if (bps > 0) "+" else ""
                        "${String.format(Locale.US, "%.2f", obs.latestYieldPct)}% ($sign$bps 基点)"
                    } else {
                        "缺失/不可用"
                    },
                    style = TerminalMonoMedium.copy(fontSize = 13.sp, fontWeight = FontWeight.Bold),
                    color = if (bps != null) marketColors.colorForChange(bps.toDouble()) else FlatNeutral
                )
            }

            if (!obs.statusDetail.isNullOrBlank()) {
                Text(
                    text = obs.statusDetail,
                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp),
                    color = TerminalAmber
                )
            }
        }
    }
}

@Composable
private fun FreshnessStatusBadge(status: DataFreshnessStatus) {
    val (bg, fg) = when (status) {
        DataFreshnessStatus.FRESH -> CyanSignalDim to CyanSignal
        DataFreshnessStatus.STALE_OLD_DATE -> TerminalAmberDim to TerminalAmber
        DataFreshnessStatus.CACHE_FALLBACK -> TerminalAmberDim to TerminalAmber
        DataFreshnessStatus.UNAVAILABLE -> MidnightSteel to TextMuted
    }
    MarketBadge(text = status.label, containerColor = bg, textColor = fg)
}

@Composable
private fun IndustryPickerDialog(
    holding: HoldingBriefingConfig,
    catalog: List<IndustryCatalogItem>,
    isRefreshing: Boolean,
    onRefreshCatalog: () -> Unit,
    onSelect: (IndustryCatalogItem) -> Unit,
    onClear: () -> Unit,
    onDismiss: () -> Unit,
) {
    var query by remember { mutableStateOf("") }
    val filtered = remember(catalog, query) {
        val q = query.trim().lowercase(Locale.CHINA)
        if (q.isBlank()) catalog
        else catalog.filter {
            it.name.lowercase(Locale.CHINA).contains(q) ||
                it.bkCode.lowercase(Locale.CHINA).contains(q)
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = TerminalSlate,
        title = {
            Column {
                Text("选择主行业 · ${holding.name}(${holding.code})", style = MaterialTheme.typography.titleMedium)
                Text(
                    text = "东方财富行业目录 (${catalog.size})",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextMuted
                )
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 380.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text("搜索行业名称或 BK 代码") },
                    leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("industry_search_input")
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(
                        onClick = onRefreshCatalog,
                        enabled = !isRefreshing
                    ) {
                        Text(if (isRefreshing) "刷新中..." else "刷新行业目录")
                    }
                    if (!holding.industryBkCode.isNullOrBlank()) {
                        TextButton(
                            onClick = onClear,
                            modifier = Modifier.testTag("clear_industry_dialog_button")
                        ) {
                            Text("清空主行业", color = TerminalAmber)
                        }
                    }
                }

                if (filtered.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 20.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = if (catalog.isEmpty()) "行业目录尚未缓存，请点击「刷新行业目录」" else "未找到匹配行业",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary,
                            textAlign = TextAlign.Center
                        )
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 240.dp)
                    ) {
                        items(filtered, key = { it.bkCode }) { item ->
                            val isSelected = holding.industryBkCode == item.bkCode
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onSelect(item) }
                                    .background(if (isSelected) CyanSignalDim else Color.Transparent)
                                    .padding(horizontal = 8.dp, vertical = 10.dp)
                                    .testTag("industry_option_${item.bkCode}"),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = item.name,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = if (isSelected) CyanSignal else TextPrimary,
                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal
                                )
                                Text(
                                    text = item.bkCode,
                                    style = TerminalMonoSmall,
                                    color = TextMuted
                                )
                            }
                            HorizontalDivider(color = HairlineBorder)
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("关闭")
            }
        }
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AddManualEventDialog(
    errorMessage: String?,
    onDismiss: () -> Unit,
    onSubmit: (title: String, dateIso: String, httpsUrl: String, themes: Set<MacroTheme>) -> Unit,
) {
    val defaultDate = remember { PremarketCutoffAndAlignment.currentBeijingDate() }
    var title by remember { mutableStateOf("") }
    var dateIso by remember { mutableStateOf(defaultDate) }
    var httpsUrl by remember { mutableStateOf("https://") }
    var selectedThemes by remember { mutableStateOf(setOf(MacroTheme.CHIP_COMPUTE)) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = TerminalSlate,
        title = {
            Text("添加手动事件记录", style = MaterialTheme.typography.titleMedium)
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "手动事件将明确标为「手动记录」，仅在简报内展示以供个人对照，不参与通知推送。",
                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp),
                    color = TextSecondary
                )

                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("事件标题") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("manual_event_title_input")
                )

                OutlinedTextField(
                    value = dateIso,
                    onValueChange = { dateIso = it },
                    label = { Text("日期 (YYYY-MM-DD)") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("manual_event_date_input")
                )

                OutlinedTextField(
                    value = httpsUrl,
                    onValueChange = { httpsUrl = it },
                    label = { Text("原文链接 (须以 https:// 开头)") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("manual_event_url_input")
                )

                Text("关联主题（至少选 1 项）", style = MaterialTheme.typography.bodySmall, color = TextMuted)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    MacroTheme.entries.forEach { theme ->
                        val selected = theme in selectedThemes
                        FilterChip(
                            selected = selected,
                            onClick = {
                                selectedThemes = if (selected) {
                                    selectedThemes - theme
                                } else {
                                    selectedThemes + theme
                                }
                            },
                            label = { Text(theme.label, style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp)) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = TerminalAmberDim,
                                selectedLabelColor = TerminalAmber
                            ),
                            modifier = Modifier.testTag("manual_theme_${theme.key}")
                        )
                    }
                }

                if (!errorMessage.isNullOrBlank()) {
                    Text(
                        text = errorMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.testTag("manual_event_error_text")
                    )
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消")
            }
        },
        confirmButton = {
            Button(
                onClick = { onSubmit(title, dateIso, httpsUrl, selectedThemes) },
                colors = ButtonDefaults.buttonColors(containerColor = TerminalAmber, contentColor = Color.White),
                modifier = Modifier.testTag("save_manual_event_button")
            ) {
                Text("保存")
            }
        }
    )
}
