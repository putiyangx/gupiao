package com.example.ui.screens

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.TrendingUp
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.TabRowDefaults
import androidx.compose.material3.TabRowDefaults.tabIndicatorOffset
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.local.AlertRuleEntity
import com.example.data.local.WatchlistEntity
import com.example.domain.model.AShareSessionStatus
import com.example.domain.model.ScreenerPreset
import com.example.domain.model.StockQuote
import com.example.domain.model.StockSearchResult
import com.example.ui.components.ChangePctPill
import com.example.ui.components.DisclaimerFooter
import com.example.ui.components.MarketBadge
import com.example.ui.components.formatPrice
import com.example.ui.components.formatSignedPct
import com.example.ui.components.formatTurnoverWan
import com.example.ui.theme.CyanSignal
import com.example.ui.theme.ElevatedCardBg
import com.example.ui.theme.HairlineBorder
import com.example.ui.theme.LocalMarketColors
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.TerminalAmber
import com.example.ui.theme.TerminalAmberDim
import com.example.ui.theme.TerminalMonoMedium
import com.example.ui.theme.TerminalMonoSmall
import com.example.ui.theme.TerminalSlate
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary

@Composable
fun WatchlistScreenerScreen(
    indices: List<StockQuote>,
    watchlist: List<WatchlistEntity>,
    quotesMap: Map<String, StockQuote>,
    priceDirections: Map<String, Int>,
    alerts: List<AlertRuleEntity>,
    sessionStatus: AShareSessionStatus = AShareSessionStatus.TRADING,
    lastSyncLabel: String,
    isRefreshing: Boolean,
    marketError: String?,
    searchQuery: String,
    searchResults: List<StockSearchResult>,
    isSearching: Boolean,
    screenerPreset: ScreenerPreset,
    screenerQuotes: List<StockQuote>,
    isScreenerLoading: Boolean,
    onSearchQueryChange: (String) -> Unit,
    onClearSearch: () -> Unit,
    onRefreshClick: () -> Unit,
    onSelectScreenerPreset: (ScreenerPreset) -> Unit,
    onAddWatchlist: (symbol: String, code: String, name: String) -> Unit,
    onRemoveWatchlist: (symbol: String) -> Unit,
    onOpenStockDetail: (symbol: String, name: String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val marketColors = LocalMarketColors.current
    val watchlistSet = watchlist.map { it.symbol }.toSet()
    var activeSubTab by rememberSaveable { mutableIntStateOf(0) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(ObsidianBg)
    ) {
        // 1. Compact Header + Core Indices + Search Box on crisp white surface
        Surface(
            color = TerminalSlate,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                // Single-line Title + Sync + Refresh
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "A股行情",
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                            color = TextPrimary
                        )
                        MarketBadge(
                            text = sessionStatus.label,
                            containerColor = if (sessionStatus.isTrading) TerminalAmberDim else ElevatedCardBg,
                            textColor = if (sessionStatus.isTrading) TerminalAmber else TextMuted
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(6.dp)
                                    .clip(CircleShape)
                                    .background(if (marketError == null) marketColors.upColor else TerminalAmber)
                            )
                            Text(
                                text = lastSyncLabel,
                                style = TerminalMonoSmall.copy(fontSize = 11.sp),
                                color = TextMuted
                            )
                        }
                    }

                    IconButton(
                        onClick = onRefreshClick,
                        modifier = Modifier
                            .size(36.dp)
                            .minimumInteractiveComponentSize()
                            .testTag("refresh_quotes_button")
                    ) {
                        if (isRefreshing) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = TerminalAmber
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Filled.Refresh,
                                contentDescription = "刷新行情",
                                tint = TerminalAmber,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }

                // Compact Horizontal Index Bar
                if (indices.isNotEmpty()) {
                    LazyRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        items(indices, key = { it.symbol }) { idx ->
                            val color = marketColors.colorForChange(idx.changePct)
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = ElevatedCardBg,
                                border = BorderStroke(0.5.dp, HairlineBorder),
                                modifier = Modifier
                                    .width(108.dp)
                                    .clickable { onOpenStockDetail(idx.symbol, idx.name) }
                                    .testTag("index_card_${idx.code}")
                            ) {
                                Column(
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)
                                ) {
                                    Text(
                                        text = idx.name,
                                        style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp),
                                        color = TextSecondary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = String.format("%.1f", idx.price),
                                            style = TerminalMonoSmall.copy(fontWeight = FontWeight.Bold, fontSize = 12.sp),
                                            color = color
                                        )
                                        Text(
                                            text = formatSignedPct(idx.changePct),
                                            style = TerminalMonoSmall.copy(fontSize = 10.sp),
                                            color = color
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // Compact Search Input Pill
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = ElevatedCardBg,
                    border = BorderStroke(1.dp, if (searchQuery.isNotBlank()) TerminalAmber else HairlineBorder),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(40.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            Icons.Filled.Search,
                            contentDescription = "搜索A股",
                            tint = TerminalAmber,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                            if (searchQuery.isEmpty()) {
                                Text(
                                    text = "输入6位代码 / 名称 / 拼音选股 (如 600519)",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = TextMuted,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            BasicTextField(
                                value = searchQuery,
                                onValueChange = onSearchQueryChange,
                                singleLine = true,
                                textStyle = MaterialTheme.typography.bodyMedium.copy(color = TextPrimary),
                                cursorBrush = SolidColor(TerminalAmber),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("stock_search_input")
                            )
                        }
                        if (searchQuery.isNotEmpty()) {
                            IconButton(
                                onClick = onClearSearch,
                                modifier = Modifier.size(32.dp)
                            ) {
                                Icon(
                                    Icons.Filled.Close,
                                    contentDescription = "清空搜索",
                                    tint = TextSecondary,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                    }
                }
            }
        }

        // Offline error bar
        if (!marketError.isNullOrBlank()) {
            Surface(color = TerminalAmberDim, modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(marketError, style = MaterialTheme.typography.bodySmall, color = TerminalAmber, modifier = Modifier.weight(1f))
                    TextButton(onClick = onRefreshClick, contentPadding = PaddingValues(horizontal = 8.dp)) {
                        Text("重试", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }

        // 2. If searching, show immediate search results in-place; otherwise show Tabbed Watchlist / Screener
        if (searchQuery.isNotBlank()) {
            Surface(color = ElevatedCardBg, modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = if (isSearching) "正在检索沪深京标的..." else "搜索结果 (${searchResults.size}) · 点击查看详情或右侧加自选",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                )
            }
            HorizontalDivider(color = HairlineBorder)
            if (isSearching) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = TerminalAmber)
                }
            } else if (searchResults.isEmpty()) {
                Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.TopCenter) {
                    Text("未找到匹配的A股，请尝试输入完整6位代码（如 600519、300750）", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                }
            } else {
                LazyColumn(modifier = Modifier.fillMaxSize()) {
                    items(searchResults, key = { it.symbol }) { item ->
                        val inWatchlist = item.symbol in watchlistSet
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(TerminalSlate)
                                .clickable { onOpenStockDetail(item.symbol, item.name) }
                                .padding(horizontal = 12.dp, vertical = 8.dp)
                                .heightIn(min = 48.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Column {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Text(item.name, style = MaterialTheme.typography.titleSmall)
                                        MarketBadge(item.market.label)
                                    }
                                    Text(item.code, style = TerminalMonoSmall, color = TextMuted)
                                }
                            }
                            if (inWatchlist) {
                                MarketBadge("已自选", containerColor = CyanSignal.copy(alpha = 0.12f), textColor = CyanSignal)
                            } else {
                                Surface(
                                    shape = RoundedCornerShape(6.dp),
                                    color = TerminalAmberDim,
                                    border = BorderStroke(0.5.dp, TerminalAmber.copy(alpha = 0.5f)),
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .clickable { onAddWatchlist(item.symbol, item.code, item.name) }
                                        .testTag("add_watchlist_${item.code}")
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Icon(Icons.Filled.Add, contentDescription = "加自选", tint = TerminalAmber, modifier = Modifier.size(15.dp))
                                        Spacer(Modifier.width(2.dp))
                                        Text("加自选", style = MaterialTheme.typography.bodySmall, color = TerminalAmber)
                                    }
                                }
                            }
                        }
                        HorizontalDivider(color = HairlineBorder)
                    }
                }
            }
        } else {
            // Segmented Top Tabs: 我的自选 | 选股雷达
            TabRow(
                selectedTabIndex = activeSubTab,
                containerColor = TerminalSlate,
                contentColor = TerminalAmber,
                indicator = { tabPositions ->
                    if (activeSubTab < tabPositions.size) {
                        TabRowDefaults.SecondaryIndicator(
                            modifier = Modifier.tabIndicatorOffset(tabPositions[activeSubTab]),
                            height = 2.5.dp,
                            color = TerminalAmber
                        )
                    }
                },
                divider = { HorizontalDivider(color = HairlineBorder) }
            ) {
                Tab(
                    selected = activeSubTab == 0,
                    onClick = { activeSubTab = 0 },
                    text = {
                        Text(
                            text = "我的自选 (${watchlist.size})",
                            style = MaterialTheme.typography.titleSmall.copy(
                                fontWeight = if (activeSubTab == 0) FontWeight.Bold else FontWeight.Medium
                            ),
                            color = if (activeSubTab == 0) TerminalAmber else TextSecondary
                        )
                    },
                    modifier = Modifier
                        .height(42.dp)
                        .testTag("subtab_watchlist")
                )
                Tab(
                    selected = activeSubTab == 1,
                    onClick = { activeSubTab = 1 },
                    text = {
                        Text(
                            text = "选股雷达",
                            style = MaterialTheme.typography.titleSmall.copy(
                                fontWeight = if (activeSubTab == 1) FontWeight.Bold else FontWeight.Medium
                            ),
                            color = if (activeSubTab == 1) TerminalAmber else TextSecondary
                        )
                    },
                    modifier = Modifier
                        .height(42.dp)
                        .testTag("subtab_screener")
                )
            }

            if (activeSubTab == 1) {
                // Screener Preset Filter Chips
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(TerminalSlate)
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    ScreenerPreset.entries.forEach { preset ->
                        FilterChip(
                            selected = screenerPreset == preset,
                            onClick = { onSelectScreenerPreset(preset) },
                            label = { Text(preset.label, style = MaterialTheme.typography.bodySmall) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = TerminalAmberDim,
                                selectedLabelColor = TerminalAmber
                            ),
                            modifier = Modifier
                                .height(32.dp)
                                .testTag("screener_chip_${preset.name}")
                        )
                    }
                }
                HorizontalDivider(color = HairlineBorder)
            }

            // Fixed Tabular Column Header
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(ElevatedCardBg)
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("名称 / 代码", style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp), color = TextMuted, modifier = Modifier.weight(1.4f))
                Text("最新价", style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp), color = TextMuted, textAlign = TextAlign.End, modifier = Modifier.weight(0.75f))
                Spacer(Modifier.width(8.dp))
                Text("涨跌幅", style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp), color = TextMuted, textAlign = TextAlign.Center, modifier = Modifier.width(74.dp))
                Spacer(Modifier.width(36.dp))
            }
            HorizontalDivider(color = HairlineBorder)

            if (activeSubTab == 0) {
                if (watchlist.isEmpty()) {
                    Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Icon(Icons.Outlined.TrendingUp, contentDescription = null, tint = TerminalAmber, modifier = Modifier.size(34.dp))
                            Spacer(Modifier.height(8.dp))
                            Text("自选股列表为空", style = MaterialTheme.typography.titleSmall)
                            Spacer(Modifier.height(4.dp))
                            Text("可点击「选股雷达」标签或在上方直接搜索6位代码添加。", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                        }
                    }
                } else {
                    LazyColumn(modifier = Modifier.fillMaxSize()) {
                        items(watchlist, key = { it.symbol }) { item ->
                            val quote = quotesMap[item.symbol]
                            val direction = priceDirections[item.symbol] ?: 0
                            val alertCount = alerts.count { it.symbol == item.symbol && it.isEnabled }
                            CompactWatchlistRow(
                                entity = item,
                                quote = quote,
                                tickDirection = direction,
                                activeAlertCount = alertCount,
                                onClick = { onOpenStockDetail(item.symbol, item.name) },
                                onRemove = { onRemoveWatchlist(item.symbol) }
                            )
                            HorizontalDivider(color = HairlineBorder)
                        }
                        item { DisclaimerFooter() }
                    }
                }
            } else {
                if (isScreenerLoading) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(color = TerminalAmber)
                    }
                } else {
                    LazyColumn(modifier = Modifier.fillMaxSize()) {
                        items(screenerQuotes, key = { "rank_${it.symbol}" }) { quote ->
                            val inWatchlist = quote.symbol in watchlistSet
                            val priceColor = marketColors.colorForChange(quote.changePct)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(TerminalSlate)
                                    .clickable { onOpenStockDetail(quote.symbol, quote.name) }
                                    .padding(horizontal = 12.dp, vertical = 6.dp)
                                    .heightIn(min = 52.dp)
                                    .testTag("screener_row_${quote.code}"),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1.4f)) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Text(
                                            quote.name,
                                            style = MaterialTheme.typography.titleSmall,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        MarketBadge(quote.market.label)
                                    }
                                    Text(
                                        "${quote.code} · 换手${String.format("%.1f", quote.turnoverRate)}% · ${formatTurnoverWan(quote.turnoverWan)}",
                                        style = TerminalMonoSmall.copy(fontSize = 10.sp),
                                        color = TextMuted,
                                        maxLines = 1
                                    )
                                }

                                Text(
                                    text = formatPrice(quote.price),
                                    style = TerminalMonoMedium.copy(fontSize = 14.sp),
                                    color = priceColor,
                                    textAlign = TextAlign.End,
                                    modifier = Modifier.weight(0.75f)
                                )
                                Spacer(Modifier.width(8.dp))
                                ChangePctPill(changePct = quote.changePct, modifier = Modifier.width(74.dp))
                                IconButton(
                                    onClick = {
                                        if (inWatchlist) onRemoveWatchlist(quote.symbol)
                                        else onAddWatchlist(quote.symbol, quote.code, quote.name)
                                    },
                                    modifier = Modifier
                                        .size(36.dp)
                                        .minimumInteractiveComponentSize()
                                        .testTag("screener_toggle_${quote.code}")
                                ) {
                                    Icon(
                                        imageVector = if (inWatchlist) Icons.Filled.Close else Icons.Filled.Add,
                                        contentDescription = if (inWatchlist) "移出自选" else "加入自选",
                                        tint = if (inWatchlist) TextMuted else TerminalAmber,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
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

@Composable
private fun CompactWatchlistRow(
    entity: WatchlistEntity,
    quote: StockQuote?,
    tickDirection: Int,
    activeAlertCount: Int,
    onClick: () -> Unit,
    onRemove: () -> Unit,
) {
    val marketColors = LocalMarketColors.current
    val targetTint = when {
        tickDirection > 0 -> marketColors.upTint
        tickDirection < 0 -> marketColors.downTint
        else -> TerminalSlate
    }
    val animatedBg by animateColorAsState(
        targetValue = targetTint,
        animationSpec = tween(durationMillis = 280),
        label = "tickFlash"
    )

    val price = quote?.price ?: 0.0
    val changePct = quote?.changePct ?: 0.0
    val priceColor = if (quote != null) marketColors.colorForChange(changePct) else TextSecondary

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(animatedBg)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp)
            .heightIn(min = 52.dp)
            .testTag("watchlist_card_${entity.code}"),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1.4f)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = quote?.name ?: entity.name,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                MarketBadge(entity.market)
                if (activeAlertCount > 0) {
                    Icon(
                        imageVector = Icons.Filled.NotificationsActive,
                        contentDescription = "已设提醒",
                        tint = TerminalAmber,
                        modifier = Modifier.size(13.dp)
                    )
                }
            }
            Text(
                text = if (quote != null) {
                    "${entity.code} · 额 ${formatTurnoverWan(quote.turnoverWan)}"
                } else {
                    "${entity.code} · 同步中"
                },
                style = TerminalMonoSmall.copy(fontSize = 10.sp),
                color = TextMuted,
                maxLines = 1
            )
        }

        Column(
            horizontalAlignment = Alignment.End,
            modifier = Modifier.weight(0.75f)
        ) {
            Text(
                text = if (price > 0) formatPrice(price) else "--.--",
                style = TerminalMonoMedium.copy(fontSize = 14.sp, fontWeight = FontWeight.Bold),
                color = priceColor
            )
            if (quote != null) {
                Text(
                    text = "${if (quote.changeAmt > 0) "+" else ""}${formatPrice(quote.changeAmt)}",
                    style = TerminalMonoSmall.copy(fontSize = 10.sp),
                    color = priceColor
                )
            }
        }

        Spacer(Modifier.width(8.dp))

        ChangePctPill(
            changePct = changePct,
            modifier = Modifier.width(74.dp)
        )

        IconButton(
            onClick = onRemove,
            modifier = Modifier
                .size(36.dp)
                .minimumInteractiveComponentSize()
                .testTag("remove_watchlist_${entity.code}")
        ) {
            Icon(
                imageVector = Icons.Outlined.DeleteOutline,
                contentDescription = "删除自选",
                tint = TextMuted,
                modifier = Modifier.size(17.dp)
            )
        }
    }
}
