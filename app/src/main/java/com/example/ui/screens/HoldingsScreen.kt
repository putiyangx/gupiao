package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.outlined.AccountBalanceWallet
import androidx.compose.material.icons.outlined.Assessment
import androidx.compose.material.icons.outlined.Calculate
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.domain.model.HoldingWithQuote
import com.example.domain.model.PortfolioSummary
import com.example.ui.components.AddOrEditHoldingDialog
import com.example.ui.components.DisclaimerFooter
import com.example.ui.components.MarketBadge
import com.example.ui.components.PositionSizingDialog
import com.example.ui.components.StockChoice
import com.example.ui.components.formatPrice
import com.example.ui.components.formatSignedAmount
import com.example.ui.components.formatSignedPct
import com.example.ui.theme.CyanSignal
import com.example.ui.theme.ElevatedCardBg
import com.example.ui.theme.HairlineBorder
import com.example.ui.theme.LocalMarketColors
import com.example.ui.theme.MidnightSteel
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.TerminalAmber
import com.example.ui.theme.TerminalMonoMedium
import com.example.ui.theme.TerminalMonoSmall
import com.example.ui.theme.TerminalSlate
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import java.util.Locale

@Composable
fun HoldingsScreen(
    summary: PortfolioSummary,
    holdings: List<HoldingWithQuote>,
    watchlistChoices: List<StockChoice>,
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
    onDeleteHolding: (Long) -> Unit,
    onOpenStockDetail: (symbol: String, name: String) -> Unit,
    onOpenPremarketBriefing: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val marketColors = LocalMarketColors.current
    var showHoldingDialog by remember { mutableStateOf(false) }
    var editingHolding by remember { mutableStateOf<HoldingWithQuote?>(null) }
    var showPositionCalculator by remember { mutableStateOf(false) }

    val totalPnlColor = marketColors.colorForChange(summary.totalPnl)
    val todayPnlColor = marketColors.colorForChange(summary.todayPnl)

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(ObsidianBg)
    ) {
        // 1. Compact Header + Dual-Column Summary Strip on Crisp White Surface
        Surface(
            color = TerminalSlate,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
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
                            text = "持仓账本",
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                            color = TextPrimary
                        )
                        MarketBadge("${summary.holdingCount} 只持仓")
                    }

                    Button(
                        onClick = {
                            editingHolding = null
                            showHoldingDialog = true
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = TerminalAmber,
                            contentColor = Color.White
                        ),
                        shape = RoundedCornerShape(8.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        modifier = Modifier
                            .heightIn(min = 36.dp)
                            .minimumInteractiveComponentSize()
                            .testTag("add_holding_button")
                    ) {
                        Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("记持仓", style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Bold))
                    }
                }

                // Balanced Tool Strip: Premarket Risk Briefing & Position Sizing Calculator
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedButton(
                        onClick = onOpenPremarketBriefing,
                        border = BorderStroke(1.dp, TerminalAmber.copy(alpha = 0.7f)),
                        shape = RoundedCornerShape(8.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 36.dp)
                            .minimumInteractiveComponentSize()
                            .testTag("open_premarket_briefing_from_holdings")
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Assessment,
                            contentDescription = null,
                            tint = TerminalAmber,
                            modifier = Modifier.size(15.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = "盘前简报",
                            style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
                            color = TerminalAmber
                        )
                    }

                    OutlinedButton(
                        onClick = { showPositionCalculator = true },
                        border = BorderStroke(1.dp, CyanSignal.copy(alpha = 0.7f)),
                        shape = RoundedCornerShape(8.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 36.dp)
                            .minimumInteractiveComponentSize()
                            .testTag("open_position_calculator_button")
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Calculate,
                            contentDescription = null,
                            tint = CyanSignal,
                            modifier = Modifier.size(15.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = "仓位试算",
                            style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
                            color = CyanSignal
                        )
                    }
                }

                // Compact Dual-Column Asset & P&L Strip
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = ElevatedCardBg,
                    border = BorderStroke(0.5.dp, HairlineBorder),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1.05f)) {
                            Text(
                                text = "持仓总市值 (RMB)",
                                style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp),
                                color = TextMuted
                            )
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = "¥${String.format(Locale.CHINA, "%,.2f", summary.totalMarketValue)}",
                                style = TerminalMonoMedium.copy(fontSize = 18.sp, fontWeight = FontWeight.Bold),
                                color = TextPrimary,
                                maxLines = 1
                            )
                        }

                        Column(
                            horizontalAlignment = Alignment.End,
                            modifier = Modifier.weight(1f)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text(
                                    text = "今日",
                                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp),
                                    color = TextMuted
                                )
                                Text(
                                    text = formatSignedAmount(summary.todayPnl),
                                    style = TerminalMonoSmall.copy(fontWeight = FontWeight.SemiBold),
                                    color = todayPnlColor,
                                    maxLines = 1
                                )
                            }
                            Spacer(Modifier.height(3.dp))
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text(
                                    text = "累计",
                                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp),
                                    color = TextMuted
                                )
                                Text(
                                    text = "${formatSignedAmount(summary.totalPnl)} (${formatSignedPct(summary.totalPnlPct)})",
                                    style = TerminalMonoSmall.copy(fontWeight = FontWeight.Bold),
                                    color = totalPnlColor,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }
            }
        }
        HorizontalDivider(color = HairlineBorder)

        // 2. Fixed Tabular Column Header
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(ElevatedCardBg)
                .padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "名称 / 持仓",
                style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp),
                color = TextMuted,
                modifier = Modifier.weight(1.3f)
            )
            Text(
                text = "现价 / 成本",
                style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp),
                color = TextMuted,
                textAlign = TextAlign.End,
                modifier = Modifier.weight(0.85f)
            )
            Text(
                text = "浮动盈亏",
                style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp),
                color = TextMuted,
                textAlign = TextAlign.End,
                modifier = Modifier.weight(1f)
            )
            Spacer(Modifier.width(68.dp))
        }
        HorizontalDivider(color = HairlineBorder)

        // 3. Compact Holdings Table Rows
        if (holdings.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(24.dp),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(
                        imageVector = Icons.Outlined.AccountBalanceWallet,
                        contentDescription = null,
                        tint = TerminalAmber,
                        modifier = Modifier.size(34.dp)
                    )
                    Spacer(Modifier.height(8.dp))
                    Text("暂无持仓记录", style = MaterialTheme.typography.titleSmall)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "点击右上角「记持仓」录入持股与成本价，自动联动盈亏及止盈止损提醒。",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary,
                        textAlign = TextAlign.Center
                    )
                }
            }
        } else {
            LazyColumn(modifier = Modifier.fillMaxSize()) {
                items(holdings, key = { it.id }) { h ->
                    val pnlColor = marketColors.colorForChange(h.totalPnl)
                    val todayColor = marketColors.colorForChange(h.quote?.changePct ?: 0.0)

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(TerminalSlate)
                            .clickable { onOpenStockDetail(h.symbol, h.name) }
                            .padding(horizontal = 12.dp, vertical = 8.dp)
                            .testTag("holding_card_${h.code}")
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 44.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            // Col 1: Name + Code/Shares
                            Column(modifier = Modifier.weight(1.3f)) {
                                Text(
                                    text = h.name,
                                    style = MaterialTheme.typography.titleSmall,
                                    color = TextPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "${h.code} · ${h.shares}股",
                                    style = TerminalMonoSmall.copy(fontSize = 10.sp),
                                    color = TextMuted,
                                    maxLines = 1
                                )
                            }

                            // Col 2: Current Price / Cost Price
                            Column(
                                horizontalAlignment = Alignment.End,
                                modifier = Modifier.weight(0.85f)
                            ) {
                                Text(
                                    text = formatPrice(h.currentPrice),
                                    style = TerminalMonoSmall.copy(fontSize = 13.sp, fontWeight = FontWeight.Bold),
                                    color = todayColor,
                                    maxLines = 1
                                )
                                Text(
                                    text = "本 ${formatPrice(h.costPrice)}",
                                    style = TerminalMonoSmall.copy(fontSize = 10.sp),
                                    color = TextMuted,
                                    maxLines = 1
                                )
                            }

                            // Col 3: Total PnL Amount + Pct
                            Column(
                                horizontalAlignment = Alignment.End,
                                modifier = Modifier.weight(1f)
                            ) {
                                Text(
                                    text = formatSignedAmount(h.totalPnl),
                                    style = TerminalMonoSmall.copy(fontSize = 13.sp, fontWeight = FontWeight.Bold),
                                    color = pnlColor,
                                    maxLines = 1
                                )
                                Text(
                                    text = formatSignedPct(h.totalPnlPct),
                                    style = TerminalMonoSmall.copy(fontSize = 10.sp),
                                    color = pnlColor,
                                    maxLines = 1
                                )
                            }

                            // Col 4: Compact Edit / Delete
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.End,
                                modifier = Modifier.width(68.dp)
                            ) {
                                IconButton(
                                    onClick = {
                                        editingHolding = h
                                        showHoldingDialog = true
                                    },
                                    modifier = Modifier
                                        .size(34.dp)
                                        .minimumInteractiveComponentSize()
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.Edit,
                                        contentDescription = "编辑持仓",
                                        tint = TextSecondary,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                                IconButton(
                                    onClick = { onDeleteHolding(h.id) },
                                    modifier = Modifier
                                        .size(34.dp)
                                        .minimumInteractiveComponentSize()
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.DeleteOutline,
                                        contentDescription = "删除持仓",
                                        tint = TextMuted,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                        }

                        // Optional compact single-line TP/SL & note badges
                        if (h.targetTakeProfit != null || h.targetStopLoss != null || h.notes.isNotBlank()) {
                            Spacer(Modifier.height(4.dp))
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                h.targetTakeProfit?.let { tp ->
                                    MarketBadge(
                                        text = "止盈 ¥${formatPrice(tp)}",
                                        containerColor = MidnightSteel,
                                        textColor = TerminalAmber
                                    )
                                }
                                h.targetStopLoss?.let { sl ->
                                    MarketBadge(
                                        text = "止损 ¥${formatPrice(sl)}",
                                        containerColor = MidnightSteel,
                                        textColor = CyanSignal
                                    )
                                }
                                if (h.notes.isNotBlank()) {
                                    Text(
                                        text = h.notes,
                                        style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp),
                                        color = TextSecondary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                }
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

    if (showHoldingDialog) {
        AddOrEditHoldingDialog(
            initialHolding = editingHolding,
            availableChoices = watchlistChoices,
            onDismiss = { showHoldingDialog = false },
            onSave = { id, sym, code, name, shares, cost, tp, sl, notes, autoAlert ->
                onSaveHolding(id, sym, code, name, shares, cost, tp, sl, notes, autoAlert)
                showHoldingDialog = false
            }
        )
    }

    if (showPositionCalculator) {
        PositionSizingDialog(
            onDismiss = { showPositionCalculator = false }
        )
    }
}
