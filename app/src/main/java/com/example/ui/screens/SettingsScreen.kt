package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.local.UserPreferences
import com.example.domain.model.AShareSessionStatus
import com.example.ui.components.ChangePctPill
import com.example.ui.components.DisclaimerFooter
import com.example.ui.components.FirebaseAiNoticeBanner
import com.example.ui.theme.CyanSignal
import com.example.ui.theme.HairlineBorder
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.TerminalAmber
import com.example.ui.theme.TerminalMonoSmall
import com.example.ui.theme.TerminalSlate
import com.example.ui.theme.TextSecondary

@Composable
fun SettingsScreen(
    preferences: UserPreferences,
    sessionStatus: AShareSessionStatus = AShareSessionStatus.TRADING,
    accountName: String,
    serverEndpoint: String,
    onSetRedUpGreenDown: (Boolean) -> Unit,
    onSetRefreshInterval: (Int) -> Unit,
    onSetBackgroundPush: (Boolean) -> Unit,
    onSetTradingHoursOnlyAlerts: (Boolean) -> Unit,
    onSendTestMessage: () -> Unit,
    onSignOut: () -> Unit,
    onSetPremarketBriefingNotify: (Boolean) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .background(ObsidianBg),
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Text(
                text = "终端设置与偏好",
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onBackground
            )
        }

        item {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = TerminalSlate,
                border = BorderStroke(1.dp, HairlineBorder),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(accountName, style = MaterialTheme.typography.titleSmall)
                        Text(serverEndpoint, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                    }
                    TextButton(onClick = onSignOut, modifier = Modifier.testTag("server_sign_out")) {
                        Text("退出登录")
                    }
                }
            }
        }

        // Color Convention Toggle
        item {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = TerminalSlate,
                border = BorderStroke(1.dp, HairlineBorder),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("红涨绿跌（A股惯例）", style = MaterialTheme.typography.titleSmall)
                            Text(
                                text = if (preferences.redUpGreenDown) {
                                    "当前模式：红色代表上涨 / 绿色代表下跌"
                                } else {
                                    "当前模式：绿色代表上涨 / 红色代表下跌（国际模式）"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = TextSecondary
                            )
                        }
                        Switch(
                            checked = preferences.redUpGreenDown,
                            onCheckedChange = onSetRedUpGreenDown,
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = androidx.compose.ui.graphics.Color.White,
                                checkedTrackColor = TerminalAmber
                            ),
                            modifier = Modifier.testTag("toggle_red_up_green_down")
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        ChangePctPill(changePct = 3.25)
                        ChangePctPill(changePct = -2.18)
                    }
                }
            }
        }

        // Polling Frequency
        item {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = TerminalSlate,
                border = BorderStroke(1.dp, HairlineBorder),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("前台实时行情轮询频率", style = MaterialTheme.typography.titleSmall)
                    Text(
                        "控制应用在前台时从服务器读取行情的间隔。",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(5, 10, 15, 30).forEach { sec ->
                            FilterChip(
                                selected = preferences.refreshIntervalSeconds == sec,
                                onClick = { onSetRefreshInterval(sec) },
                                label = { Text("${sec}秒", style = TerminalMonoSmall) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = TerminalAmber.copy(alpha = 0.2f),
                                    selectedLabelColor = TerminalAmber
                                )
                            )
                        }
                    }
                }
            }
        }

        // Server account settings
        item {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = TerminalSlate,
                border = BorderStroke(1.dp, HairlineBorder),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("服务器价格提醒", style = MaterialTheme.typography.titleSmall)
                            Text(
                                "由服务器检查已启用的价格和均线规则，触发后写入消息中心。",
                                style = MaterialTheme.typography.bodySmall,
                                color = TextSecondary
                            )
                        }
                        Switch(
                            checked = preferences.backgroundPushEnabled,
                            onCheckedChange = onSetBackgroundPush,
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = androidx.compose.ui.graphics.Color.White,
                                checkedTrackColor = TerminalAmber
                            )
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("仅A股交易时段触发预警", style = MaterialTheme.typography.titleSmall)
                            Text(
                                text = "工作日 09:25-11:30、13:00-15:05 生效（当前：${sessionStatus.label}）",
                                style = MaterialTheme.typography.bodySmall,
                                color = TextSecondary
                            )
                        }
                        Switch(
                            checked = preferences.tradingHoursOnlyAlerts,
                            onCheckedChange = onSetTradingHoursOnlyAlerts,
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = androidx.compose.ui.graphics.Color.White,
                                checkedTrackColor = TerminalAmber
                            ),
                            modifier = Modifier.testTag("toggle_trading_hours_only")
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("服务器盘前简报消息", style = MaterialTheme.typography.titleSmall)
                            Text(
                                text = "交易日 07:30–09:30 检查匹配持仓主题的官方新事件，每日最多 1 条消息。",
                                style = MaterialTheme.typography.bodySmall,
                                color = TextSecondary
                            )
                        }
                        Switch(
                            checked = preferences.premarketBriefingNotifyEnabled,
                            onCheckedChange = onSetPremarketBriefingNotify,
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = androidx.compose.ui.graphics.Color.White,
                                checkedTrackColor = TerminalAmber
                            ),
                            modifier = Modifier.testTag("settings_toggle_premarket_notify")
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("消息中心", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                        Button(
                            onClick = onSendTestMessage,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = CyanSignal,
                                contentColor = androidx.compose.ui.graphics.Color.White
                            ),
                        ) {
                            Text("发送测试消息")
                        }
                    }
                }
            }
        }

        // AI & Data Source Note
        item {
            FirebaseAiNoticeBanner(text = stringResource(R.string.firebase_ai_notice))
        }

        item {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = TerminalSlate,
                border = BorderStroke(1.dp, HairlineBorder),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("数据源与合规说明", style = MaterialTheme.typography.titleSmall)
                    Text(
                        "• 行情、分时和 K 线由服务器提供，数据来自公开财经接口。",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary
                    )
                    Text(
                        "• 自选、持仓与提醒规则保存在当前服务器账号中。本应用提供持仓记录和提醒功能。",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary
                    )
                }
            }
        }

        item {
            DisclaimerFooter()
            Spacer(Modifier.height(12.dp))
        }
    }
}
