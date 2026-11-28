package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.SkipNext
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
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.domain.replay.HistoricalReplayEngine
import com.example.domain.replay.ReplayOutcome
import com.example.domain.replay.ReplaySessionState
import com.example.domain.replay.ReplayTriggerBasis
import com.example.domain.replay.ReplayTriggerDirection
import com.example.ui.ReplayUiState
import com.example.ui.components.CandlestickKlineChart
import com.example.ui.components.ChartAlertLine
import com.example.ui.components.MarketBadge
import com.example.ui.components.formatPrice
import com.example.ui.components.formatSignedPct
import com.example.ui.theme.CyanSignal
import com.example.ui.theme.CyanSignalDim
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
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HistoricalReplayScreen(
    state: ReplayUiState,
    onBack: () -> Unit,
    onRetryLoad: () -> Unit,
    onStartReplay: (startIndex: Int, stopLoss: Double?, takeProfit: Double?) -> Unit,
    onAdvanceNextDay: () -> Unit,
    onRestartReplay: () -> Unit,
    modifier: Modifier = Modifier,
) {
    BackHandler(onBack = onBack)

    val dataset = state.dataset
    val bars = dataset?.bars.orEmpty()
    val selectableRange = remember(bars) { HistoricalReplayEngine.selectableStartIndices(bars) }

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
                            .testTag("replay_back_button")
                    ) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                title = {
                    Column {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = "历史回放 · ${state.stockName.ifBlank { state.symbol }}",
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (state.code.isNotBlank()) {
                                MarketBadge(state.code)
                            }
                        }
                        if (dataset != null) {
                            Text(
                                text = "口径：${dataset.sourceLabel} · ${dataset.adjustmentLabel} · 仅含已结束交易日",
                                style = MaterialTheme.typography.bodySmall.copy(fontSize = 10.sp),
                                color = TextMuted
                            )
                        }
                        state.cacheLabel?.let {
                            Text(it, style = MaterialTheme.typography.labelSmall, color = TerminalAmber)
                        }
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
            val adaptiveChartHeight = if (maxHeight < 660.dp) 150.dp else 186.dp

            when {
                state.isLoading -> {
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
                                text = "正在加载最近约 250 个已结束交易日的前复权日K线...",
                                style = MaterialTheme.typography.bodySmall,
                                color = TextSecondary,
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                }

                !state.errorMessage.isNullOrBlank() -> {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(24.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = TerminalSlate,
                            border = BorderStroke(1.dp, HairlineBorder),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(20.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(Icons.Outlined.History, contentDescription = null, tint = TerminalAmber, modifier = Modifier.size(34.dp))
                                Text("历史K线加载失败", style = MaterialTheme.typography.titleSmall, color = TextPrimary)
                                Text(
                                    text = state.errorMessage,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = TextSecondary,
                                    textAlign = TextAlign.Center
                                )
                                Button(
                                    onClick = onRetryLoad,
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = TerminalAmber,
                                        contentColor = Color.White
                                    ),
                                    modifier = Modifier.testTag("replay_retry_button")
                                ) {
                                    Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("重试加载")
                                }
                            }
                        }
                    }
                }

                bars.size < 2 || selectableRange.isEmpty() -> {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(24.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = TerminalSlate,
                            border = BorderStroke(1.dp, HairlineBorder),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(20.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(Icons.Outlined.History, contentDescription = null, tint = TextMuted, modifier = Modifier.size(34.dp))
                                Text("历史数据不足，无法回放", style = MaterialTheme.typography.titleSmall, color = TextPrimary)
                                Text(
                                    text = "已结束的前复权日K线需至少 2 根（当前有效 ${bars.size} 根），因此暂不可启动回放练习。",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = TextSecondary,
                                    textAlign = TextAlign.Center
                                )
                                OutlinedButton(onClick = onRetryLoad) {
                                    Text("重新拉取")
                                }
                            }
                        }
                    }
                }

                state.session == null -> {
                    ReplaySetupView(
                        bars = bars,
                        selectableRange = selectableRange,
                        sourceLabel = dataset?.sourceLabel.orEmpty(),
                        adjustmentLabel = dataset?.adjustmentLabel ?: "前复权",
                        setupError = state.setupErrorMessage,
                        onStartReplay = onStartReplay
                    )
                }

                else -> {
                    ReplayActiveView(
                        session = state.session,
                        sourceLabel = dataset?.sourceLabel.orEmpty(),
                        adjustmentLabel = dataset?.adjustmentLabel ?: "前复权",
                        chartHeight = adaptiveChartHeight,
                        onAdvanceNextDay = onAdvanceNextDay,
                        onRestartReplay = onRestartReplay
                    )
                }
            }
        }
    }
}

@Composable
private fun ReplaySetupView(
    bars: List<com.example.domain.model.KlineBar>,
    selectableRange: IntRange,
    sourceLabel: String,
    adjustmentLabel: String,
    setupError: String?,
    onStartReplay: (startIndex: Int, stopLoss: Double?, takeProfit: Double?) -> Unit,
) {
    val defaultIndex = remember(bars) {
        (bars.size - 30).coerceIn(selectableRange.first, selectableRange.last)
    }
    var selectedIndex by rememberSaveable(bars.size) { mutableIntStateOf(defaultIndex) }
    val safeIndex = selectedIndex.coerceIn(selectableRange.first, selectableRange.last)
    val startBar = bars[safeIndex]

    var stopLossText by rememberSaveable(safeIndex) { mutableStateOf("") }
    var takeProfitText by rememberSaveable(safeIndex) { mutableStateOf("") }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Data Scope Banner
        Surface(
            shape = RoundedCornerShape(10.dp),
            color = CyanSignalDim,
            border = BorderStroke(0.5.dp, CyanSignal.copy(alpha = 0.4f)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = "共载入 ${bars.size} 根已结束日K线（${bars.first().date} 至 ${bars.last().date}）",
                    style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
                    color = CyanSignal
                )
                Text(
                    text = "数据源：$sourceLabel（$adjustmentLabel）。回放完全隔离，不创建任何真实提醒或交易记录。",
                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp),
                    color = TextSecondary
                )
            }
        }

        // Start Date Selector Card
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
                    Text("1. 选择历史起始日", style = MaterialTheme.typography.titleSmall, color = TextPrimary)
                    Text(
                        text = "可选范围：${bars[selectableRange.first].date} ~ ${bars[selectableRange.last].date}",
                        style = TerminalMonoSmall.copy(fontSize = 10.sp),
                        color = TextMuted
                    )
                }

                // Quick Offset Chips
                val quickPresets = listOf(
                    "约10日前" to (bars.size - 11),
                    "约30日前" to (bars.size - 31),
                    "约60日前" to (bars.size - 61),
                    "约120日前" to (bars.size - 121),
                    "样本首日" to selectableRange.first
                )
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    quickPresets.forEach { (label, rawIdx) ->
                        val targetIdx = rawIdx.coerceIn(selectableRange.first, selectableRange.last)
                        FilterChip(
                            selected = safeIndex == targetIdx,
                            onClick = { selectedIndex = targetIdx },
                            label = { Text(label, style = MaterialTheme.typography.bodySmall) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = TerminalAmberDim,
                                selectedLabelColor = TerminalAmber
                            ),
                            modifier = Modifier.height(32.dp)
                        )
                    }
                }

                if (selectableRange.last > selectableRange.first) {
                    Slider(
                        value = safeIndex.toFloat(),
                        onValueChange = { selectedIndex = it.roundToInt().coerceIn(selectableRange.first, selectableRange.last) },
                        valueRange = selectableRange.first.toFloat()..selectableRange.last.toFloat(),
                        colors = SliderDefaults.colors(
                            thumbColor = TerminalAmber,
                            activeTrackColor = TerminalAmber
                        ),
                        modifier = Modifier.testTag("replay_start_date_slider")
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedButton(
                        onClick = { if (safeIndex > selectableRange.first) selectedIndex = safeIndex - 1 },
                        enabled = safeIndex > selectableRange.first,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        modifier = Modifier.heightIn(min = 34.dp)
                    ) {
                        Text("前一日", style = MaterialTheme.typography.bodySmall)
                    }

                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = startBar.date,
                            style = TerminalMonoMedium.copy(fontWeight = FontWeight.Bold),
                            color = TerminalAmber,
                            modifier = Modifier.testTag("replay_selected_start_date")
                        )
                        Text(
                            text = "假设入场价（当日收盘）：¥${formatPrice(startBar.close)}",
                            style = TerminalMonoSmall.copy(fontSize = 11.sp),
                            color = TextPrimary
                        )
                    }

                    OutlinedButton(
                        onClick = { if (safeIndex < selectableRange.last) selectedIndex = safeIndex + 1 },
                        enabled = safeIndex < selectableRange.last,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        modifier = Modifier.heightIn(min = 34.dp)
                    ) {
                        Text("后一日", style = MaterialTheme.typography.bodySmall)
                    }
                }

                Text(
                    text = "注：最后一根（${bars.last().date}）无后续数据不可作为起始日；入场当日不检查退出条件，从下一交易日起逐日检验。",
                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp),
                    color = TextMuted
                )
            }
        }

        // Threshold Inputs Card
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
                Text("2. 设定同口径前复权止损与止盈阈值", style = MaterialTheme.typography.titleSmall, color = TextPrimary)
                Text(
                    text = "须严格满足：0 < 止损价 < 入场价(¥${formatPrice(startBar.close)}) < 止盈价",
                    style = TerminalMonoSmall.copy(fontSize = 11.sp),
                    color = TextSecondary
                )

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = stopLossText,
                        onValueChange = { stopLossText = it },
                        label = { Text("计划止损价（元）") },
                        placeholder = { Text("< ${formatPrice(startBar.close)}") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("replay_stop_loss_input")
                    )
                    OutlinedTextField(
                        value = takeProfitText,
                        onValueChange = { takeProfitText = it },
                        label = { Text("计划止盈价（元）") },
                        placeholder = { Text("> ${formatPrice(startBar.close)}") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("replay_take_profit_input")
                    )
                }

                if (!setupError.isNullOrBlank()) {
                    Text(
                        text = setupError,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.testTag("replay_setup_error")
                    )
                }

                Button(
                    onClick = {
                        onStartReplay(
                            safeIndex,
                            stopLossText.trim().toDoubleOrNull(),
                            takeProfitText.trim().toDoubleOrNull()
                        )
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = TerminalAmber,
                        contentColor = Color.White
                    ),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(44.dp)
                        .testTag("replay_start_button")
                ) {
                    Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("开始历史回放", style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold))
                }
            }
        }
    }
}

@Composable
private fun ReplayActiveView(
    session: ReplaySessionState,
    sourceLabel: String,
    adjustmentLabel: String,
    chartHeight: androidx.compose.ui.unit.Dp,
    onAdvanceNextDay: () -> Unit,
    onRestartReplay: () -> Unit,
) {
    val marketColors = LocalMarketColors.current
    val metrics = remember(session) { HistoricalReplayEngine.computeStepMetrics(session) }
    val bar = metrics.currentBar
    val isOrderUnknown = session.outcome is ReplayOutcome.BothLinesHitOrderUnknown

    val alertLines = remember(session.stopLossPrice, session.takeProfitPrice) {
        listOf(
            ChartAlertLine(
                price = session.stopLossPrice,
                label = "止损 ¥${formatPrice(session.stopLossPrice)}",
                isBuyOrStopSignal = true
            ),
            ChartAlertLine(
                price = session.takeProfitPrice,
                label = "止盈 ¥${formatPrice(session.takeProfitPrice)}",
                isBuyOrStopSignal = false
            )
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Compact Replay Progress & Current Bar Observation Card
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
                    Column {
                        Text(
                            text = "当前日期：${bar.date}",
                            style = TerminalMonoMedium.copy(fontWeight = FontWeight.Bold),
                            color = TextPrimary,
                            modifier = Modifier.testTag("replay_current_date")
                        )
                        Text(
                            text = "起始 ${session.bars[session.startIndex].date} (入场 ¥${formatPrice(session.entryPrice)}) · 第 ${metrics.daysElapsed} 交易日",
                            style = TerminalMonoSmall.copy(fontSize = 11.sp),
                            color = TextSecondary
                        )
                    }
                    MarketBadge(
                        text = "$sourceLabel·$adjustmentLabel",
                        textColor = CyanSignal
                    )
                }

                HorizontalDivider(color = HairlineBorder)

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    ReplayMetricCell("开盘", formatPrice(bar.open))
                    ReplayMetricCell("最高", formatPrice(bar.high))
                    ReplayMetricCell("最低", formatPrice(bar.low))
                    ReplayMetricCell("收盘", formatPrice(bar.close))
                }

                if (!isOrderUnknown) {
                    val chColor = marketColors.colorForChange(metrics.closeChangeAmt)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "按当前收盘价估算较入场涨跌",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary
                        )
                        Text(
                            text = "${if (metrics.closeChangeAmt > 0) "+" else ""}${formatPrice(metrics.closeChangeAmt)} (${formatSignedPct(metrics.closeChangePct)})",
                            style = TerminalMonoSmall.copy(fontWeight = FontWeight.Bold),
                            color = chColor,
                            modifier = Modifier.testTag("replay_close_estimate")
                        )
                    }
                }
            }
        }

        // Strict Sliced Chart: ONLY bars up to currentIndex (never exposes future K-lines!)
        CandlestickKlineChart(
            bars = session.visibleBarsForChart,
            alertLines = alertLines,
            chartHeight = chartHeight
        )

        // Controls
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedButton(
                onClick = onRestartReplay,
                border = BorderStroke(1.dp, HairlineBorder),
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier
                    .weight(0.42f)
                    .height(44.dp)
                    .testTag("replay_restart_button")
            ) {
                Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("重开", style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold))
            }

            Button(
                onClick = onAdvanceNextDay,
                enabled = session.canAdvance,
                colors = ButtonDefaults.buttonColors(
                    containerColor = TerminalAmber,
                    contentColor = Color.White
                ),
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier
                    .weight(0.58f)
                    .height(44.dp)
                    .testTag("replay_next_day_button")
            ) {
                Text(
                    text = if (session.canAdvance) "下一交易日" else "回放已结束",
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold)
                )
                if (session.canAdvance) {
                    Spacer(Modifier.width(4.dp))
                    Icon(Icons.Outlined.SkipNext, contentDescription = null, modifier = Modifier.size(18.dp))
                }
            }
        }

        // Entry Day Hint or Outcome Card
        val outcome = session.outcome
        if (outcome == null) {
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = CyanSignalDim,
                border = BorderStroke(0.5.dp, CyanSignal.copy(alpha = 0.35f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = if (metrics.daysElapsed == 0) {
                        "入场当日不检查退出条件，仅记录收盘参考价 ¥${formatPrice(session.entryPrice)}；点击「下一交易日」开始逐日检验。"
                    } else {
                        "当前暂未触及止损（¥${formatPrice(session.stopLossPrice)}）或止盈（¥${formatPrice(session.takeProfitPrice)}），可继续推进下一交易日。"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary,
                    modifier = Modifier.padding(10.dp)
                )
            }
        } else {
            ReplayOutcomeCard(outcome = outcome)
        }

        Text(
            text = "提示：触线是历史数据规则检验观察，不显示为真实成交，也不保证实际交易能按阈值价格退出。",
            style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp),
            color = TextMuted
        )
    }
}

@Composable
private fun ReplayOutcomeCard(outcome: ReplayOutcome) {
    val marketColors = LocalMarketColors.current
    val (title, accentColor, lines) = when (outcome) {
        is ReplayOutcome.SingleLineHit -> {
            val dirText = if (outcome.direction == ReplayTriggerDirection.TAKE_PROFIT) "触及止盈线" else "触及止损线"
            val color = if (outcome.direction == ReplayTriggerDirection.TAKE_PROFIT) marketColors.upColor else marketColors.downColor
            val basisText = if (outcome.basis == ReplayTriggerBasis.OPEN_GAP) {
                "开盘即越过阈值"
            } else {
                "日内区间触及（含等于）"
            }
            val details = buildList {
                add("触线日期：${outcome.hitDate}")
                add("触发方向：$dirText（阈值 ¥${formatPrice(outcome.thresholdPrice)}）")
                add("判定依据：$basisText")
                outcome.referenceOpenPrice?.let { openRef ->
                    add("开盘参考价：¥${formatPrice(openRef)}（开盘跳空越过设定阈值）")
                }
            }
            Triple("规则检验完成 · $dirText", color, details)
        }

        is ReplayOutcome.BothLinesHitOrderUnknown -> {
            Triple(
                "两线均触及，先后未知",
                TerminalAmber,
                listOf(
                    "观察日期：${outcome.hitDate}",
                    "说明：当日开盘位于止损（¥${formatPrice(outcome.stopLossPrice)}）与止盈（¥${formatPrice(outcome.takeProfitPrice)}）之间，但日内最低价与最高价同时触及两线。",
                    "基于日K线无法判断先触及哪一侧，因此不生成假定成交价和盈亏。"
                )
            )
        }

        is ReplayOutcome.SampleEndedNoHit -> {
            Triple(
                "样本结束，未触线",
                CyanSignal,
                listOf(
                    "最后交易日：${outcome.lastDate}",
                    "说明：已推进至当前前复权日K线样本末尾，期间开盘价与日内最高/最低价均未触及设定止损或止盈阈值。"
                )
            )
        }
    }

    Surface(
        shape = RoundedCornerShape(10.dp),
        color = TerminalSlate,
        border = BorderStroke(1.5.dp, accentColor),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("replay_outcome_card")
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                color = accentColor
            )
            lines.forEach { line ->
                Text(
                    text = line,
                    style = MaterialTheme.typography.bodySmall,
                    color = TextPrimary
                )
            }
        }
    }
}

@Composable
private fun ReplayMetricCell(label: String, value: String) {
    Column {
        Text(label, style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp), color = TextMuted)
        Text(value, style = TerminalMonoSmall.copy(fontWeight = FontWeight.SemiBold), color = TextPrimary)
    }
}
