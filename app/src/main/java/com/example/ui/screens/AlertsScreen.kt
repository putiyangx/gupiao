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
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.NotificationsOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.local.AlertLogEntity
import com.example.data.local.AlertRuleEntity
import com.example.domain.model.AlertType
import com.example.domain.model.StockQuote
import com.example.ui.components.CreateAlertRuleDialog
import com.example.ui.components.DisclaimerFooter
import com.example.ui.components.MarketBadge
import com.example.ui.components.StockChoice
import com.example.ui.components.formatEpochTime
import com.example.ui.components.formatPrice
import com.example.ui.theme.CyanSignal
import com.example.ui.theme.ElevatedCardBg
import com.example.ui.theme.HairlineBorder
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.TerminalAmber
import com.example.ui.theme.TerminalAmberDim
import com.example.ui.theme.TerminalMonoSmall
import com.example.ui.theme.TerminalSlate
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary

@Composable
fun AlertsScreen(
    alerts: List<AlertRuleEntity>,
    alertLogs: List<AlertLogEntity>,
    quotesMap: Map<String, StockQuote>,
    availableChoices: List<StockChoice>,
    hasNotificationPermission: Boolean,
    tradingHoursOnlyAlerts: Boolean = true,
    onRequestNotificationPermission: () -> Unit,
    onSaveAlert: (
        symbol: String,
        code: String,
        name: String,
        alertType: AlertType,
        threshold: Double,
        triggerOnce: Boolean,
    ) -> Unit,
    onToggleAlert: (id: Long, enabled: Boolean) -> Unit,
    onDeleteAlert: (id: Long) -> Unit,
    onClearLogs: () -> Unit,
    onSendTestPush: () -> Unit,
    onOpenStockDetail: (symbol: String, name: String) -> Unit,
    modifier: Modifier = Modifier,
) {
    var selectedTab by rememberSaveable { mutableIntStateOf(0) }
    var showCreateDialog by remember { mutableStateOf(false) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(ObsidianBg)
    ) {
        // 1. Compact Header + Action Buttons + Permission Strip
        Surface(
            color = TerminalSlate,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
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
                        Text(
                            text = "买卖提醒",
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                            color = TextPrimary
                        )
                        if (tradingHoursOnlyAlerts) {
                            MarketBadge(
                                text = "仅交易时段",
                                textColor = CyanSignal
                            )
                        }
                    }

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedButton(
                            onClick = onSendTestPush,
                            border = BorderStroke(1.dp, CyanSignal.copy(alpha = 0.6f)),
                            shape = RoundedCornerShape(8.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            modifier = Modifier
                                .heightIn(min = 36.dp)
                                .testTag("test_push_button")
                        ) {
                            Text("测试推送", style = MaterialTheme.typography.bodySmall, color = CyanSignal)
                        }
                        Button(
                            onClick = { showCreateDialog = true },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = TerminalAmber,
                                contentColor = Color.White
                            ),
                            shape = RoundedCornerShape(8.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            modifier = Modifier
                                .heightIn(min = 36.dp)
                                .minimumInteractiveComponentSize()
                                .testTag("create_alert_button")
                        ) {
                            Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(15.dp))
                            Spacer(Modifier.width(3.dp))
                            Text("新建提醒", style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Bold))
                        }
                    }
                }

                if (!hasNotificationPermission) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = TerminalAmberDim,
                        border = BorderStroke(0.5.dp, TerminalAmber.copy(alpha = 0.5f))
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "未开启系统通知权限，触发买卖点时将无法弹窗推送",
                                style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp),
                                color = TerminalAmber,
                                modifier = Modifier.weight(1f)
                            )
                            Spacer(Modifier.width(8.dp))
                            Button(
                                onClick = onRequestNotificationPermission,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = TerminalAmber,
                                    contentColor = Color.White
                                ),
                                shape = RoundedCornerShape(6.dp),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                modifier = Modifier.heightIn(min = 32.dp)
                            ) {
                                Text("授权", style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Bold))
                            }
                        }
                    }
                }
            }
        }

        // 2. Segmented TabRow: 监控规则 | 触发历史
        TabRow(
            selectedTabIndex = selectedTab,
            containerColor = TerminalSlate,
            contentColor = TerminalAmber,
            indicator = { tabPositions ->
                if (selectedTab < tabPositions.size) {
                    TabRowDefaults.SecondaryIndicator(
                        modifier = Modifier.tabIndicatorOffset(tabPositions[selectedTab]),
                        height = 2.5.dp,
                        color = TerminalAmber
                    )
                }
            },
            divider = { HorizontalDivider(color = HairlineBorder) }
        ) {
            Tab(
                selected = selectedTab == 0,
                onClick = { selectedTab = 0 },
                text = {
                    Text(
                        text = "监控规则 (${alerts.size})",
                        style = MaterialTheme.typography.titleSmall.copy(
                            fontWeight = if (selectedTab == 0) FontWeight.Bold else FontWeight.Medium
                        ),
                        color = if (selectedTab == 0) TerminalAmber else TextSecondary
                    )
                },
                modifier = Modifier.height(42.dp)
            )
            Tab(
                selected = selectedTab == 1,
                onClick = { selectedTab = 1 },
                text = {
                    Text(
                        text = "触发历史 (${alertLogs.size})",
                        style = MaterialTheme.typography.titleSmall.copy(
                            fontWeight = if (selectedTab == 1) FontWeight.Bold else FontWeight.Medium
                        ),
                        color = if (selectedTab == 1) TerminalAmber else TextSecondary
                    )
                },
                modifier = Modifier.height(42.dp)
            )
        }

        // 3. Compact List Content
        if (selectedTab == 0) {
            if (alerts.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(24.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(
                            imageVector = Icons.Outlined.NotificationsOff,
                            contentDescription = null,
                            tint = TerminalAmber,
                            modifier = Modifier.size(34.dp)
                        )
                        Spacer(Modifier.height(8.dp))
                        Text("暂未设置买卖预警规则", style = MaterialTheme.typography.titleSmall)
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = "支持买入目标价、止盈价、止损线、盘中急涨急跌以及 MA 金叉/死叉与 RSI 提醒。",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            } else {
                LazyColumn(modifier = Modifier.fillMaxSize()) {
                    items(alerts, key = { it.id }) { rule ->
                        val type = runCatching { AlertType.valueOf(rule.alertType) }.getOrNull()
                        val quote = quotesMap[rule.symbol]
                        val thresholdLabel = when {
                            type == null -> "${rule.thresholdValue}"
                            type.requiresPriceThreshold -> "目标 ¥${formatPrice(rule.thresholdValue)}"
                            type == AlertType.RSI_OVERSOLD || type == AlertType.RSI_OVERBOUGHT ->
                                "RSI ${String.format("%.0f", rule.thresholdValue)}"
                            type.requiresPctThreshold -> "幅度 ${String.format("%.1f", rule.thresholdValue)}%"
                            else -> "日线信号"
                        }

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(TerminalSlate)
                                .clickable { onOpenStockDetail(rule.symbol, rule.name) }
                                .padding(horizontal = 12.dp, vertical = 8.dp)
                                .heightIn(min = 52.dp)
                                .testTag("alert_rule_card_${rule.id}"),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(rule.name, style = MaterialTheme.typography.titleSmall, color = TextPrimary)
                                    Text(rule.code, style = TerminalMonoSmall.copy(fontSize = 11.sp), color = TextMuted)
                                    type?.let {
                                        MarketBadge(
                                            text = it.shortBadge,
                                            textColor = if (rule.isEnabled) TerminalAmber else TextMuted
                                        )
                                    }
                                    MarketBadge(
                                        text = if (rule.triggerOnce) "单次" else "重复",
                                        textColor = if (rule.triggerOnce) CyanSignal else TextMuted
                                    )
                                }
                                Spacer(Modifier.height(2.dp))
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Text(
                                        text = "${type?.label ?: rule.alertType} · $thresholdLabel",
                                        style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp),
                                        color = TextSecondary
                                    )
                                    quote?.let { q ->
                                        Text(
                                            text = "现价 ¥${formatPrice(q.price)}",
                                            style = TerminalMonoSmall.copy(fontSize = 11.sp),
                                            color = CyanSignal
                                        )
                                    }
                                }
                            }

                            Switch(
                                checked = rule.isEnabled,
                                onCheckedChange = { onToggleAlert(rule.id, it) },
                                colors = SwitchDefaults.colors(
                                    checkedThumbColor = Color.White,
                                    checkedTrackColor = TerminalAmber
                                )
                            )
                            IconButton(
                                onClick = { onDeleteAlert(rule.id) },
                                modifier = Modifier
                                    .size(36.dp)
                                    .minimumInteractiveComponentSize()
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.DeleteOutline,
                                    contentDescription = "删除提醒",
                                    tint = TextMuted,
                                    modifier = Modifier.size(18.dp)
                                )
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
        } else {
            if (alertLogs.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(24.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(
                            Icons.Filled.NotificationsActive,
                            contentDescription = null,
                            tint = CyanSignal,
                            modifier = Modifier.size(34.dp)
                        )
                        Spacer(Modifier.height(8.dp))
                        Text("暂无触发记录", style = MaterialTheme.typography.titleSmall)
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "当自选股或持仓触发提醒条件时，推送记录将保留在此处。",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            } else {
                LazyColumn(modifier = Modifier.fillMaxSize()) {
                    item {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(ElevatedCardBg)
                                .padding(horizontal = 12.dp, vertical = 2.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "最近推送记录",
                                style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp),
                                color = TextMuted
                            )
                            TextButton(
                                onClick = onClearLogs,
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                            ) {
                                Text("清空记录", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                            }
                        }
                        HorizontalDivider(color = HairlineBorder)
                    }

                    items(alertLogs, key = { it.id }) { log ->
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(TerminalSlate)
                                .clickable { onOpenStockDetail(log.symbol, log.name) }
                                .padding(horizontal = 12.dp, vertical = 10.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "${log.name} (${log.symbol.uppercase()})",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = TextPrimary
                                )
                                Text(
                                    text = formatEpochTime(log.triggeredAt),
                                    style = TerminalMonoSmall.copy(fontSize = 10.sp),
                                    color = TextMuted
                                )
                            }
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = log.message,
                                style = MaterialTheme.typography.bodySmall,
                                color = TextSecondary
                            )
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

    if (showCreateDialog) {
        CreateAlertRuleDialog(
            availableChoices = availableChoices,
            onDismiss = { showCreateDialog = false },
            onSave = { sym, code, name, type, threshold, triggerOnce ->
                onSaveAlert(sym, code, name, type, threshold, triggerOnce)
                showCreateDialog = false
            }
        )
    }
}
