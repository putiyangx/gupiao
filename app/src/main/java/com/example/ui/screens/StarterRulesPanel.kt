package com.example.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.data.local.WatchlistEntity
import com.example.domain.model.AShareMarket
import com.example.domain.starter.StarterAssessment
import com.example.domain.starter.StarterCheckInput
import com.example.domain.starter.StarterRules
import com.example.domain.starter.StarterSource
import com.example.ui.StarterCheckTicket
import com.example.ui.StarterRulesUiState
import com.example.ui.formatJournalTime
import com.example.ui.hasExplicitStarterPlanInputs
import com.example.ui.isStarterAssessmentFresh
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

private enum class StarterField(val title: String) {
    SYMBOL("股票代码"),
    EQUITY("模拟账户净值（元）"),
    CASH("可用现金（元）"),
    STOCKS("全部股票市值（元）"),
    SAME_STOCK("同一只股票的市值（元）"),
    COST("本次费用与滑点缓冲（元）"),
}

private val starterStockCode = Regex("(?i)(?:sh|sz|bj)?[0-9]{6}")

@Composable
internal fun StarterRulesPanel(
    watchlist: List<WatchlistEntity>,
    state: StarterRulesUiState,
    onInputChanged: () -> Unit,
    onCheck: (StarterCheckInput) -> Unit,
    onApply: (StarterCheckTicket, StarterCheckInput) -> String?,
) {
    val definition = remember { StarterRules.definition() }
    var expanded by rememberSaveable { mutableStateOf(false) }
    var choicesOpen by remember { mutableStateOf(false) }
    var values by rememberSaveable { mutableStateOf(ArrayList(StarterField.entries.map { "" })) }
    var fundamentalsConfirmed by rememberSaveable { mutableStateOf(false) }
    var tradabilityConfirmed by rememberSaveable { mutableStateOf(false) }
    var applyError by rememberSaveable { mutableStateOf<String?>(null) }

    fun edited() {
        applyError = null
        onInputChanged()
    }

    fun update(field: StarterField, value: String) {
        if (values[field.ordinal] == value) return
        values = ArrayList(values).apply { this[field.ordinal] = value }
        if (field == StarterField.SYMBOL) {
            fundamentalsConfirmed = false
            tradabilityConfirmed = false
        }
        edited()
    }

    fun value(field: StarterField) = values[field.ordinal].trim()
    val code = value(StarterField.SYMBOL)
    val input = code.takeIf { starterStockCode.matches(it) }?.let { raw ->
        StarterCheckInput(
            symbol = AShareMarket.toSymbol(raw),
            equity = value(StarterField.EQUITY),
            cash = value(StarterField.CASH),
            investedValue = value(StarterField.STOCKS),
            sameStockValue = value(StarterField.SAME_STOCK),
            costBuffer = value(StarterField.COST),
            fundamentalsConfirmed = fundamentalsConfirmed,
            tradabilityConfirmed = tradabilityConfirmed,
        )
    }
    val ticket = state.ticket?.takeIf { it.input == input }
    val assessment = state.assessment?.takeIf { ticket != null }
    val fresh = rememberStarterFreshness(assessment)

    Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(definition.title, style = MaterialTheme.typography.titleMedium)
            Text("模拟练习 · ${definition.version} · 参数待验证", style = MaterialTheme.typography.bodySmall)
            TextButton(onClick = { expanded = !expanded }) {
                Text(if (expanded) "收起检查" else "查看规则与检查")
            }
            if (expanded) {
                Text(definition.introduction)
                for (clause in definition.clauses) {
                    Text(clause.title, style = MaterialTheme.typography.titleSmall)
                    Text(clause.body, style = MaterialTheme.typography.bodySmall)
                }
                Text("MA20/MA60 是最近 20/60 个完整交易日收盘价的平均值。突破此前 20 日高点不包含信号日自身。2R 目标是两份买价与止损价的差额，不是账户收益翻倍。",
                    style = MaterialTheme.typography.bodySmall)
                StarterSourceLinks(definition.sources)

                HorizontalDivider()
                Text("检查一只股票", style = MaterialTheme.typography.titleMedium)
                if (watchlist.isNotEmpty()) {
                    Column {
                        TextButton(onClick = { choicesOpen = true }) { Text("从自选股选择") }
                        DropdownMenu(expanded = choicesOpen, onDismissRequest = { choicesOpen = false }) {
                            for (stock in watchlist) {
                                DropdownMenuItem(
                                    text = { Text("${stock.name} ${stock.code}") },
                                    onClick = {
                                        choicesOpen = false
                                        update(StarterField.SYMBOL, stock.symbol)
                                    },
                                )
                            }
                        }
                    }
                }
                OutlinedTextField(
                    value = values[StarterField.SYMBOL.ordinal],
                    onValueChange = { update(StarterField.SYMBOL, it) },
                    label = { Text(StarterField.SYMBOL.title) },
                    supportingText = { Text("手工填写 6 位代码，也可从自选股选择。") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Text("请填写模拟账户资金。净值 = 现金 + 全部股票市值。场外资产和券商购买力不计入这里。",
                    style = MaterialTheme.typography.bodySmall)
                for (field in StarterField.entries.drop(1)) {
                    OutlinedTextField(
                        value = values[field.ordinal],
                        onValueChange = { update(field, it) },
                        label = { Text(field.title) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                Text("无持仓或确认缓冲为零时，请主动填写 0。留空代表待核实。",
                    style = MaterialTheme.typography.bodySmall)
                StarterConfirmation(
                    checked = fundamentalsConfirmed,
                    onCheckedChange = {
                        fundamentalsConfirmed = it
                        edited()
                    },
                    text = "我已核对主营业务、近三年归母净利润为正、最近一年经营现金流为正，以及最新公告。",
                )
                StarterConfirmation(
                    checked = tradabilityConfirmed,
                    onCheckedChange = {
                        tradabilityConfirmed = it
                        edited()
                    },
                    text = "我已通过券商核对交易状态；新买入须为普通主板、非风险警示/退市/停牌/特殊上市期。从信号日或原计划价格所依据的日期起，没有发生改变每股价格口径的除权除息、送转等公司行动。发生过或无法确认时保持未勾选，执行前仍核对价格与可卖股数。",
                )

                Button(
                    onClick = {
                        val checkedInput = input ?: return@Button
                        applyError = null
                        onCheck(checkedInput)
                    },
                    enabled = input != null && !(ticket != null && state.loading),
                ) { Text(if (ticket != null && state.loading) "检查中…" else "检查模拟条件") }
                if (code.isNotEmpty() && input == null) {
                    Text("请输入有效的股票代码。", color = MaterialTheme.colorScheme.error)
                }
                state.error?.takeIf { ticket != null }?.let {
                    Text(it, color = MaterialTheme.colorScheme.error)
                }
                if (assessment != null && ticket != null && input != null) {
                    StarterResult(assessment)
                    if (!fresh) {
                        Text("检查已过期或设备时钟有偏差。请核对时钟并重新检查。",
                            color = MaterialTheme.colorScheme.error)
                    }
                    val draft = assessment.planDraft
                    if (draft != null) {
                        val compatible = input.hasExplicitStarterPlanInputs() && draft.mode == "PAPER" &&
                            draft.clientId.isEmpty() && draft.symbol == input.symbol && assessment.symbol == input.symbol &&
                            assessment.version == definition.version && assessment.status == "READY"
                        Button(
                            enabled = fresh && compatible,
                            onClick = { applyError = onApply(ticket, input) },
                        ) { Text("填入模拟计划") }
                        if (!compatible) {
                            Text("结果与本次输入不匹配。请重新检查。", color = MaterialTheme.colorScheme.error)
                        } else if (fresh) {
                            Text("先在计划表单核对并确认。这里不会保存计划或记录成交。",
                                style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
                applyError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        }
    }
}

@Composable
private fun StarterConfirmation(checked: Boolean, onCheckedChange: (Boolean) -> Unit, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked = checked, onCheckedChange = onCheckedChange)
        Text(text, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun rememberStarterFreshness(assessment: StarterAssessment?): Boolean {
    fun currentResultIsFresh() = assessment != null &&
        isStarterAssessmentFresh(assessment.checkedAt, assessment.expiresAt, System.currentTimeMillis())
    var fresh by remember(assessment) { mutableStateOf(currentResultIsFresh()) }
    LaunchedEffect(assessment) {
        if (assessment == null) return@LaunchedEffect
        while (isActive) {
            fresh = currentResultIsFresh()
            val remaining = assessment.expiresAt - System.currentTimeMillis()
            if (remaining <= 0L) break
            delay(remaining.coerceAtMost(1000L))
        }
    }
    return fresh
}

@Composable
private fun StarterResult(result: StarterAssessment) {
    HorizontalDivider()
    val verdict = when (result.status) {
        "READY" -> "符合模拟计划条件"
        "WAIT" -> "等待"
        "HOLD" -> "持有核对"
        "EXIT_CHECK" -> "退出核对"
        else -> "待核实"
    }
    Text(verdict, style = MaterialTheme.typography.titleMedium)
    Text(result.summary)
    Text("${result.name.ifBlank { result.symbol }} · ${result.asOfDate ?: "日期待核实"}",
        style = MaterialTheme.typography.bodySmall)
    Text("检查时间 · 北京时间 ${formatJournalTime(result.checkedAt)}", style = MaterialTheme.typography.bodySmall)
    if (result.dataSource.isNotBlank()) Text("行情来源 · ${result.dataSource}", style = MaterialTheme.typography.bodySmall)
    if (result.priceBasis.isNotBlank()) Text("价格口径 · ${result.priceBasis}", style = MaterialTheme.typography.bodySmall)
    for (check in result.checks) {
        val status = when (check.state) {
            "PASS" -> "通过"
            "FAIL" -> "不满足"
            "INFO" -> "说明"
            else -> "待核实"
        }
        Text("$status · ${check.title}", style = MaterialTheme.typography.titleSmall)
        Text(check.detail, style = MaterialTheme.typography.bodySmall)
    }
    result.sizing?.let { sizing ->
        Text("模拟份额 · ${sizing.quantity} 股", style = MaterialTheme.typography.titleSmall)
        Text("信号日后首个可交易日的观察价格区间 ${sizing.entryFloor}–${sizing.entryLimit} 元 · 止损参考 ${sizing.stopPrice} 元 · 目标参考 ${sizing.targetPrice} 元")
        Text("计划买入金额 ${sizing.plannedPrincipal} 元 · 费用与滑点缓冲 ${sizing.costBuffer} 元")
        Text("按止损价估算的亏损（含费用与滑点缓冲）${sizing.plannedWorstLoss} 元 · 风险预算 ${sizing.riskBudget} 元")
        if (sizing.limitingFactors.isNotEmpty()) Text("股数约束 · ${sizing.limitingFactors.joinToString("、")}")
    }
    if (result.exits.isNotEmpty()) {
        Text("模拟持仓退出核对", style = MaterialTheme.typography.titleSmall)
        for (exit in result.exits) {
            val state = when (exit.state) {
                "HOLD" -> "继续核对持有"
                "EXIT_CHECK" -> "核对退出条件"
                else -> "待核实"
            }
            Text("计划 ${exit.planId} · $state · ${exit.asOfDate ?: "日期待核实"}")
            exit.reasons.forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
        }
        Text("请核对 T+1、券商可卖数量和盘中变化。以上日线提示仅用于核对，无法确定可卖、成交和价格。",
            style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun StarterSourceLinks(sources: List<StarterSource>) {
    val uriHandler = LocalUriHandler.current
    var failed by remember { mutableStateOf(false) }
    Text("规则来源与验证边界", style = MaterialTheme.typography.titleSmall)
    for (source in sources.filter { it.url.startsWith("https://") }) {
        TextButton(onClick = {
            failed = runCatching { uriHandler.openUri(source.url) }.isFailure
        }) { Text(source.title) }
    }
    if (failed) Text("暂时无法打开来源链接。", color = MaterialTheme.colorScheme.error)
}
