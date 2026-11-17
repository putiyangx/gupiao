package com.example.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.outlined.Assessment
import androidx.compose.material.icons.outlined.Newspaper
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.domain.model.PortfolioBriefing
import com.example.domain.model.StockNewsItem
import com.example.ui.AsyncUiState
import com.example.ui.NewsFilter
import com.example.ui.components.DisclaimerFooter
import com.example.ui.components.FirebaseAiNoticeBanner
import com.example.ui.components.MarketBadge
import com.example.ui.theme.CyanSignal
import com.example.ui.theme.CyanSignalDim
import com.example.ui.theme.HairlineBorder
import com.example.ui.theme.MidnightSteel
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.TerminalAmber
import com.example.ui.theme.TerminalAmberDim
import com.example.ui.theme.TerminalMonoSmall
import com.example.ui.theme.TerminalSlate
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary

@Composable
fun NewsScreen(
    newsItems: List<StockNewsItem>,
    holdingSymbols: Set<String>,
    activeFilter: NewsFilter,
    isNewsLoading: Boolean,
    portfolioBriefingState: AsyncUiState<PortfolioBriefing>,
    onSelectFilter: (NewsFilter) -> Unit,
    onRefreshNews: () -> Unit,
    onOpenStockDetail: (symbol: String, name: String) -> Unit,
    onOpenPremarketBriefing: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    var briefingExpanded by rememberSaveable { mutableStateOf(false) }

    val filteredNews = when (activeFilter) {
        NewsFilter.ALL -> newsItems
        NewsFilter.HOLDINGS_ONLY -> newsItems.filter { it.symbol in holdingSymbols }
        NewsFilter.NOTICES_ONLY -> newsItems.filter { it.category == "公告" }
    }

    val briefingHeadline = when (portfolioBriefingState) {
        is AsyncUiState.Loading -> "正在生成持仓与自选 AI 简报..."
        is AsyncUiState.Success -> portfolioBriefingState.data.headline
        is AsyncUiState.Error -> portfolioBriefingState.message
        is AsyncUiState.Idle -> "点击展开查看持仓与自选 AI 策略简报"
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(ObsidianBg)
    ) {
        // 1. Compact Header + Filter Chips + Collapsible AI Briefing Banner
        Surface(
            color = TerminalSlate,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                // Title + Refresh
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "持仓与自选资讯",
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                            color = TextPrimary
                        )
                        Text(
                            text = "实时汇聚沪深京公告与财经要闻 (${filteredNews.size})",
                            style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp),
                            color = TextMuted
                        )
                    }
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedButton(
                            onClick = onOpenPremarketBriefing,
                            border = BorderStroke(1.dp, TerminalAmber.copy(alpha = 0.7f)),
                            shape = RoundedCornerShape(8.dp),
                            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            modifier = Modifier
                                .height(34.dp)
                                .minimumInteractiveComponentSize()
                                .testTag("open_premarket_briefing_from_news")
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Assessment,
                                contentDescription = null,
                                tint = TerminalAmber,
                                modifier = Modifier.size(14.dp)
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(
                                text = "盘前简报",
                                style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
                                color = TerminalAmber
                            )
                        }
                        IconButton(
                            onClick = onRefreshNews,
                            modifier = Modifier
                                .size(36.dp)
                                .minimumInteractiveComponentSize()
                                .testTag("refresh_news_button")
                        ) {
                            if (isNewsLoading) {
                                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = TerminalAmber)
                            } else {
                                Icon(Icons.Filled.Refresh, contentDescription = "刷新资讯", tint = TerminalAmber, modifier = Modifier.size(20.dp))
                            }
                        }
                    }
                }

                // Inline Filter Chips
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    NewsFilter.entries.forEach { filter ->
                        FilterChip(
                            selected = activeFilter == filter,
                            onClick = { onSelectFilter(filter) },
                            label = { Text(filter.label, style = MaterialTheme.typography.bodySmall) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = TerminalAmberDim,
                                selectedLabelColor = TerminalAmber
                            ),
                            modifier = Modifier
                                .height(32.dp)
                                .testTag("news_filter_${filter.name}")
                        )
                    }
                }

                // Collapsible 1-Line AI Briefing Banner (Collapsed by default so news is immediately visible)
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = CyanSignalDim,
                    border = BorderStroke(0.5.dp, CyanSignal.copy(alpha = 0.4f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { briefingExpanded = !briefingExpanded }
                        .testTag("ai_briefing_toggle")
                ) {
                    Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.AutoAwesome,
                                contentDescription = null,
                                tint = CyanSignal,
                                modifier = Modifier.size(15.dp)
                            )
                            Text(
                                text = "AI简报",
                                style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Bold),
                                color = CyanSignal
                            )
                            Text(
                                text = briefingHeadline,
                                style = MaterialTheme.typography.bodySmall,
                                color = TextPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            Icon(
                                imageVector = if (briefingExpanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                                contentDescription = if (briefingExpanded) "收起简报" else "展开简报",
                                tint = CyanSignal,
                                modifier = Modifier.size(18.dp)
                            )
                        }

                        AnimatedVisibility(visible = briefingExpanded) {
                            Column(
                                modifier = Modifier.padding(top = 8.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                FirebaseAiNoticeBanner(text = stringResource(R.string.firebase_ai_notice))
                                when (portfolioBriefingState) {
                                    is AsyncUiState.Loading -> {
                                        Text("正在整理持仓与自选新闻动态...", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                                    }
                                    is AsyncUiState.Success -> {
                                        val b = portfolioBriefingState.data
                                        Text(b.summary, style = MaterialTheme.typography.bodySmall, color = TextPrimary)
                                        b.keyFocusPoints.forEach { pt ->
                                            Text("• $pt", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                                        }
                                    }
                                    is AsyncUiState.Error -> {
                                        Text(portfolioBriefingState.message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                                    }
                                    is AsyncUiState.Idle -> {
                                        Text("点击右上角刷新按钮同步最新公告与策略简报。", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        HorizontalDivider(color = HairlineBorder)

        // 2. Crisp White News Stream Rows (Visible immediately on first screen)
        if (isNewsLoading && filteredNews.isEmpty()) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center
            ) {
                CircularProgressIndicator(color = TerminalAmber)
            }
        } else if (filteredNews.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(24.dp),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(Icons.Outlined.Newspaper, contentDescription = null, tint = TerminalAmber, modifier = Modifier.size(34.dp))
                    Spacer(Modifier.height(8.dp))
                    Text("暂无匹配资讯或公告", style = MaterialTheme.typography.titleSmall)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = if (activeFilter == NewsFilter.HOLDINGS_ONLY && holdingSymbols.isEmpty()) {
                            "您尚未录入持仓股票，可切换至「全部自选/持仓」或先录入持仓。"
                        } else {
                            "可点击右上角刷新重新拉取东财公告与资讯。"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary
                    )
                }
            }
        } else {
            LazyColumn(modifier = Modifier.fillMaxSize()) {
                items(filteredNews, key = { it.id }) { item ->
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(TerminalSlate)
                            .clickable {
                                runCatching {
                                    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(item.url))
                                    context.startActivity(intent)
                                }
                            }
                            .padding(horizontal = 12.dp, vertical = 10.dp)
                            .testTag("news_card_${item.stockCode}")
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.clickable { onOpenStockDetail(item.symbol, item.stockName) }
                            ) {
                                MarketBadge(
                                    text = "${item.stockName} ${item.stockCode}",
                                    containerColor = MidnightSteel,
                                    textColor = TerminalAmber
                                )
                                MarketBadge(
                                    text = item.category,
                                    containerColor = MidnightSteel,
                                    textColor = if (item.category == "公告") CyanSignal else TextSecondary
                                )
                            }
                            Text(
                                text = item.publishTime,
                                style = TerminalMonoSmall.copy(fontSize = 10.sp),
                                color = TextMuted
                            )
                        }

                        Spacer(Modifier.height(6.dp))

                        Text(
                            text = item.title,
                            style = MaterialTheme.typography.titleSmall,
                            color = TextPrimary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )

                        Spacer(Modifier.height(4.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = item.source,
                                style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp),
                                color = TextMuted,
                                modifier = Modifier.weight(1f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("原文", style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp), color = CyanSignal)
                                Spacer(Modifier.width(2.dp))
                                Icon(
                                    Icons.AutoMirrored.Filled.OpenInNew,
                                    contentDescription = "打开原文",
                                    tint = CyanSignal,
                                    modifier = Modifier.size(12.dp)
                                )
                            }
                        }
                    }
                    HorizontalDivider(color = HairlineBorder)
                }

                item {
                    DisclaimerFooter()
                    Spacer(Modifier.height(8.dp))
                }
            }
        }
    }
}
