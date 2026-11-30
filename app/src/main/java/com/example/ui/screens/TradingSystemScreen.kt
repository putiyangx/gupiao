package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.domain.journal.JournalPlan
import com.example.domain.lab.LabParameters
import com.example.domain.lab.LabRun
import com.example.domain.lab.LabStatus
import com.example.domain.lab.LabVariant
import com.example.domain.system.RiskPositionInput
import com.example.domain.system.RiskView
import com.example.ui.MainViewModel
import com.example.ui.SystemEditor
import com.example.ui.SystemPeriod
import com.example.ui.TradingSystemUiState
import com.example.ui.formatJournalTime
import com.example.ui.systemPeriod
import com.example.ui.theme.LocalMarketColors

private enum class SystemSection(val title: String) {
    RESEARCH("研究"), REVIEW("复盘"), ORDERS("频率"), RISK("组合"), SIGNALS("验证"), LAB("实验"),
}

@Composable
internal fun TradingSystemScreen(viewModel: MainViewModel, onClose: () -> Unit) {
    val controller = viewModel.tradingSystem
    val state by controller.state.collectAsStateWithLifecycle()
    val scopeId = state.scopeId ?: return
    val mode = state.mode
    var sectionName by rememberSaveable { mutableStateOf(SystemSection.RESEARCH.name) }
    var hiddenDraftId by rememberSaveable(scopeId, mode) { mutableStateOf<String?>(null) }
    val sections = SystemSection.entries.filter { it != SystemSection.LAB || mode == "PAPER" }
    val section = sections.firstOrNull { it.name == sectionName } ?: SystemSection.RESEARCH
    val draft = state.draft
    val editor = draft?.let(SystemEditor::from)
    val editorVisible = draft != null && editor != null && hiddenDraftId != draft.draftId

    LaunchedEffect(scopeId, mode) { controller.reload(scopeId, mode) }
    BackHandler(enabled = !editorVisible) { if (!state.writing) onClose() }

    Column(Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            TextButton(onClick = onClose, enabled = !state.writing) { Text("返回教练") }
            Text("交易系统", Modifier.padding(top = 10.dp), style = MaterialTheme.typography.titleLarge)
            TextButton(onClick = { controller.reload(scopeId, mode) }, enabled = !state.loading && !state.writing) {
                Text("刷新")
            }
        }
        Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(mode == "PAPER", { viewModel.selectJournalMode("PAPER") },
                label = { Text("模拟练习") }, enabled = !state.writing)
            FilterChip(mode == "LIVE", {
                if (sectionName == SystemSection.LAB.name) sectionName = SystemSection.RESEARCH.name
                viewModel.selectJournalMode("LIVE")
            }, label = { Text("实盘记录") }, enabled = !state.writing)
        }
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            for (tab in sections) FilterChip(section == tab, { sectionName = tab.name }, label = { Text(tab.title) })
        }
        HorizontalDivider()
        key(mode, section) {
            LazyColumn(
                modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                item("feedback") {
                    Column(Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (state.loading) CircularProgressIndicator()
                        val error = if (section == SystemSection.LAB) state.labError else state.readError
                        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                        state.notice?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
                        if (draft != null && editor != null && !editorVisible) {
                            TextButton(onClick = { hiddenDraftId = null }) { Text("继续草稿 · ${editor.title}") }
                        }
                    }
                }
                fun open(kind: SystemEditor) {
                    hiddenDraftId = null
                    controller.open(scopeId, mode, kind)
                }
                when (section) {
                    SystemSection.RESEARCH -> systemResearch(state, ::open)
                    SystemSection.REVIEW -> systemReview(state, ::open)
                    SystemSection.ORDERS -> systemOrders(state, ::open) { controller.reload(scopeId, mode, it) }
                    SystemSection.RISK -> systemRisk(state, ::open)
                    SystemSection.SIGNALS -> systemSignals(state, ::open)
                    SystemSection.LAB -> systemLab(state, ::open)
                }
                item("bottom") { Spacer(Modifier.padding(bottom = 8.dp)) }
            }
        }
    }
    if (editorVisible) {
        SystemEditorDialog(
            editor = editor, draft = draft, state = state,
            onEdit = { field, value -> controller.edit(scopeId, mode, draft.draftId, field, value) },
            onRefresh = { controller.reload(scopeId, mode) },
            onLabExample = { controller.loadLabExample(scopeId, mode, draft.draftId) },
            onRebind = { controller.acknowledgeLedger(scopeId, mode, draft.draftId) },
            onSave = { controller.submit(scopeId, mode, draft.draftId) },
            onHide = { hiddenDraftId = draft.draftId },
            onDiscard = { controller.discard(scopeId, mode, draft.draftId) },
        )
    }
}

@Composable
private fun SystemAction(state: TradingSystemUiState, editor: SystemEditor, onOpen: (SystemEditor) -> Unit) {
    Button(
        enabled = state.draft == null && state.canWrite(editor),
        onClick = { onOpen(editor) },
    ) { Text(editor.title) }
}

private fun LazyListScope.systemResearch(state: TradingSystemUiState, onOpen: (SystemEditor) -> Unit) {
    item("research-header") {
        SystemPanel("研究卡与观察清单") {
            Text("先写业务、观察理由、反证和失效条件。错过上涨仍可按原入场条件检查。")
            SystemAction(state, SystemEditor.RESEARCH, onOpen)
        }
    }
    items(state.snapshot?.research.orEmpty(), key = { "research-${it.id}" }) { record ->
        val r = record.input
        SystemPanel("${r.name} ${r.symbol} · ${systemLabel(r.action)}") {
            Text("业务 · ${r.business}")
            Text("观察理由 · ${r.whyNow}")
            Text("反证 · ${r.counterEvidence}")
            Text("失效条件 · ${r.invalidation}")
            Text("预定入场 · ${r.entryCondition} · ${systemLabel(r.withinPlan)}")
            Text("发现渠道 · ${systemLabel(r.discovery)}")
            if (r.sector.isNotBlank()) Text("行业 · ${r.sector}")
            if (r.themes.isNotEmpty()) Text("主题 · ${r.themes.joinToString("、")}")
            Text("${systemLabel(r.sourceKind)} · ${formatJournalTime(r.sourceAt)}")
            SystemSourceLink(r.sourceUrl)
            r.planId?.let { Text("关联计划 #$it") }
            Text("记录于 ${formatJournalTime(record.recordedAt)}", style = MaterialTheme.typography.bodySmall)
        }
    }
}

private fun LazyListScope.systemReview(state: TradingSystemUiState, onOpen: (SystemEditor) -> Unit) {
    val snapshot = state.snapshot
    item("review-header") {
        SystemPanel("持仓检查与过程复盘") {
            Text("先核对原计划、证据和执行过程，再开启交易结果。")
            SystemAction(state, SystemEditor.DECISION, onOpen)
            SystemAction(state, SystemEditor.FOLLOWUP, onOpen)
            if (state.plans?.isEmpty() == true) Text("先在交易教练中记录计划。")
            if (state.plans?.isNotEmpty() == true &&
                state.plans.none { it.status == "CLOSED" && it.review?.input?.ledgerVersion == it.ledgerVersion }
            ) Text("20 日跟踪需要已清仓且已保存当前成交版本复盘的计划。")
        }
    }
    items(state.plans.orEmpty(), key = { "review-${it.id}" }) { plan ->
        var expanded by rememberSaveable(plan.id) { mutableStateOf(false) }
        var reveal by rememberSaveable(plan.id, plan.ledgerVersion, expanded) { mutableStateOf(false) }
        SystemPanel(plan.systemTitle()) {
            TextButton(onClick = { expanded = !expanded }) {
                Text(if (expanded) "收起过程" else "查看原计划与检查记录")
            }
            if (expanded) {
                Text("${plan.input.method} · ${formatJournalTime(plan.createdAt)}")
                Text("原判断 · ${plan.input.rationale}")
                if (plan.input.evidence.isNotBlank()) Text("原证据 · ${plan.input.evidence}")
                Text("失效条件 · ${plan.input.invalidation}")
                Text("入场 ${plan.input.entryPrice} 元 · 止损 ${plan.input.stopPrice} 元 · ${plan.input.plannedShares} 股")
                Text("风险预算 ${plan.input.riskBudget} 元 · 原计划风险 ${plan.plannedRisk} 元")
                plan.input.targetPrice?.let { Text("原目标卖价 $it 元") }
                val decisions = snapshot?.decisions.orEmpty().filter { it.input.planId == plan.id }
                if (decisions.isEmpty()) Text("暂无持仓检查记录。")
                for (record in decisions) {
                    val d = record.input
                    HorizontalDivider()
                    Text("${formatJournalTime(record.recordedAt)} · ${systemLabel(d.decision)} · ${systemLabel(d.adherence)}")
                    Text("原判断 ${systemLabel(d.thesisValid)} · 触发失效 ${systemLabel(d.invalidationTriggered)} · 会建仓 ${systemLabel(d.wouldEnterNow)}")
                    Text("决定理由 · ${d.reason}")
                    if (d.newEvidence.isNotBlank()) Text("新证据 · ${d.newEvidence}")
                    if (d.sourceUrl.isNotBlank()) SystemSourceLink(d.sourceUrl)
                    if (d.ledgerVersion != plan.ledgerVersion) Text("历史成交版本 ${d.ledgerVersion}")
                }
                val review = plan.review?.takeIf { it.input.ledgerVersion == plan.ledgerVersion }
                if (review != null) {
                    HorizontalDivider()
                    val followed = mapOf("YES" to "按计划", "PARTLY" to "部分按计划", "NO" to "偏离计划", "UNSURE" to "未确定")
                    Text("执行复盘 · ${formatJournalTime(review.recordedAt)}")
                    Text("纪律 · ${followed[review.input.followedPlan] ?: review.input.followedPlan}")
                    Text("收获 · ${review.input.lesson}")
                    Text("下个改进 · ${review.input.nextRule}")
                }
                if (plan.status == "CLOSED" && review == null) Text("在交易教练中保存当前成交版本的复盘后可查看结果。")
                if (plan.status == "CLOSED" && review != null) {
                    TextButton(onClick = { reveal = !reveal }) {
                        Text(if (reveal) "隐藏交易结果" else "查看交易结果")
                    }
                    if (reveal) {
                        Text("净盈亏 ${plan.netPnl.yuan()} · R 倍数 ${plan.rMultiple ?: "未知"}",
                            color = systemResultColor(plan.netPnl))
                        val followups = snapshot?.followups.orEmpty().filter { it.input.planId == plan.id }
                        if (followups.isEmpty()) Text("暂无 20 日跟踪。")
                        for (followup in followups) {
                            Text("卖出后第 20 个共同交易日 · ${followup.input.points.lastOrNull()?.date.orEmpty()}")
                            Text("个股 ${followup.stockReturnPct.pct()} · 沪深300 ${followup.benchmarkReturnPct.pct()} · 差值 ${followup.excessPct?.let { "$it 个百分点" } ?: "未知"}")
                            Text(followup.note, style = MaterialTheme.typography.bodySmall)
                            SystemSourceLink(followup.input.sourceUrl)
                        }
                    }
                }
            }
        }
    }
}

private fun LazyListScope.systemOrders(
    state: TradingSystemUiState,
    onOpen: (SystemEditor) -> Unit,
    onPeriod: (SystemPeriod) -> Unit,
) {
    item("frequency") {
        SystemPanel("交易频率与费用") {
            var from by rememberSaveable(state.period) {
                mutableStateOf(state.period.from?.let { formatJournalTime(it).take(10) }.orEmpty())
            }
            var through by rememberSaveable(state.period) {
                mutableStateOf(state.period.to?.let { formatJournalTime(it - 1).take(10) }.orEmpty())
            }
            var error by rememberSaveable { mutableStateOf<String?>(null) }
            OutlinedTextField(from, { from = it.take(10) }, label = { Text("开始日期（可空）") },
                placeholder = { Text("YYYY-MM-DD") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(through, { through = it.take(10) }, label = { Text("结束日期（含当天，可空）") },
                placeholder = { Text("YYYY-MM-DD") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            TextButton(onClick = {
                runCatching { systemPeriod(from, through) }.onSuccess {
                    error = null
                    onPeriod(it)
                }.onFailure { error = it.message }
            }, enabled = !state.loading && !state.writing) { Text("筛选成交日期") }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            state.snapshot?.frequency?.let { f ->
                Text("已归组委托 ${f.orderCount} · 有效成交 ${f.activeFillCount} · 未归组 ${f.unclassifiedFillCount}")
                Text("开仓 ${f.entryCount} · 加仓 ${f.addCount} · 退出 ${f.exitCount} · 再平衡 ${f.rebalanceCount}")
                Text("计划内 ${f.plannedCount} · 临时 ${f.spontaneousCount} · 成交金额 ${f.tradedValue} 元")
                Text("已知费用 ${f.knownFees} 元 · 费用未知 ${f.unknownFeeCount} 笔")
            }
            SystemAction(state, SystemEditor.ORDER, onOpen)
        }
    }
    items(state.snapshot?.orderContexts.orEmpty(), key = { "order-${it.id}" }) { record ->
        val o = record.input
        SystemPanel("${o.orderKey} · ${systemLabel(o.kind)} · ${systemLabel(o.origin)}") {
            Text("计划 #${o.planId} · 成交 ${o.fillIds.joinToString("、")}")
            if (o.reason.isNotBlank()) Text(o.reason)
            Text("归组记录 · ${formatJournalTime(record.recordedAt)}", style = MaterialTheme.typography.bodySmall)
        }
    }
}

private fun LazyListScope.systemRisk(state: TradingSystemUiState, onOpen: (SystemEditor) -> Unit) {
    item("risk-header") {
        SystemPanel("完整账户组合风险") {
            Text("按你核对的账户快照计算。主题可以重叠。")
            SystemAction(state, SystemEditor.PORTFOLIO, onOpen)
        }
    }
    items(state.snapshot?.portfolios.orEmpty(), key = { "risk-${it.id}" }) { record ->
        var details by rememberSaveable(record.id) { mutableStateOf(false) }
        SystemPanel("账户快照 · ${formatJournalTime(record.input.asOf)}") {
            RiskSummary("拟买入前", record.before)
            record.after?.let { RiskSummary("拟买入后", it) }
            record.notes.forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
            TextButton(onClick = { details = !details }) { Text(if (details) "隐藏输入" else "查看快照输入") }
            if (details) {
                for (p in record.input.positions) {
                    RiskPositionLine(p)
                }
                record.input.proposedBuy?.let { p ->
                    RiskPositionLine(p, prefix = "拟买入 ")
                }
            }
        }
    }
}

@Composable
private fun RiskPositionLine(position: RiskPositionInput, prefix: String = "") {
    Text("$prefix${position.symbol} ${position.name} · ${position.shares} 股 × ${position.price} 元")
    Text(
        "止损 ${position.stopPrice.yuan()} · 费用预留 ${position.feesBuffer} 元 · " +
            (position.planId?.let { "计划 #$it" } ?: "无关联计划"),
        style = MaterialTheme.typography.bodySmall,
    )
    Text(
        "行业 ${position.sector.ifBlank { "未分类" }} · 主题 ${position.themes.joinToString("、").ifBlank { "未分类" }}",
        style = MaterialTheme.typography.bodySmall,
    )
}

@Composable
private fun RiskSummary(title: String, risk: RiskView) {
    Text(title, style = MaterialTheme.typography.titleSmall)
    Text("权益 ${risk.equity} 元 · 现金 ${risk.cash} 元 · 持仓 ${risk.invested} 元")
    Text("已知止损估算 ${risk.knownStopRisk} 元 · 风险未知 ${risk.unknownRiskCount} · 无关联计划 ${risk.unplannedCount}")
    if (risk.sectors.isNotEmpty()) Text("行业 · " + risk.sectors.joinToString("、") { "${it.label} ${it.value} 元（${it.equityPct}%）" })
    if (risk.themes.isNotEmpty()) Text("主题 · " + risk.themes.joinToString("、") { "${it.label} ${it.value} 元（${it.equityPct}%）" })
}

private fun LazyListScope.systemSignals(state: TradingSystemUiState, onOpen: (SystemEditor) -> Unit) {
    val snapshot = state.snapshot
    item("validation-header") {
        SystemPanel("规则验证与信号登记") {
            Text("登记每条已知信号及处理结果，包括跳过和未成交。统计基于已登记集合。")
            SystemAction(state, SystemEditor.RULE, onOpen)
            SystemAction(state, SystemEditor.SIGNAL, onOpen)
            SystemAction(state, SystemEditor.SIGNAL_UPDATE, onOpen)
        }
    }
    items(snapshot?.validation.orEmpty(), key = { "validation-${it.version}-${it.phase}-${it.regime}" }) { v ->
        SystemPanel("${v.version} · ${systemLabel(v.phase)} · ${systemLabel(v.regime)}") {
            Text("信号 ${v.signalCount} · 已成交 ${v.takenCount} · 跳过 ${v.skippedCount} · 未成交 ${v.unfilledCount} · 待定 ${v.pendingCount}")
            Text("已清仓 ${v.closedCount} · 成本完整样本 ${v.netSampleCount} · 待复盘 ${v.pendingReviewCount} · 缺费用 ${v.missingFeesCount} · 排除 ${v.excludedCount} · 事后 ${v.retrospectiveCount}")
            Text("平均净盈亏 ${v.averageNetPnl.yuan()} · 盈利 ${v.winCount} 笔，平均 ${v.averageWin.yuan()} · 亏损 ${v.lossCount} 笔，平均 ${v.averageLoss.yuan()}")
            Text("20 日跟踪样本 ${v.benchmarkSampleCount} · 平均相对沪深300 ${v.averagePostExitExcessPct?.let { "$it 个百分点" } ?: "未知"}")
            Text(v.note, style = MaterialTheme.typography.bodySmall)
        }
    }
    items(snapshot?.rules.orEmpty(), key = { "rule-${it.id}" }) { record ->
        val r = record.input
        SystemPanel("${r.version} · ${r.title}") {
            Text("入场 · ${r.entryRule}")
            Text("退出 · ${r.exitRule}")
            Text("仓位 · ${r.sizingRule}")
            Text("成本 · ${r.costRule}")
            Text("登记于 ${formatJournalTime(record.recordedAt)} · 验证自 ${formatJournalTime(r.validationStart)} · 沪深300")
        }
    }
    items(snapshot?.signals.orEmpty(), key = { "signal-${it.id}" }) { signal ->
        val s = signal.input
        SystemPanel("#${signal.id} ${s.symbol} · ${systemLabel(signal.status)}") {
            Text("${s.ruleVersion} · ${systemLabel(s.phase)} · ${systemLabel(s.regime)} · ${formatJournalTime(s.signalAt)}")
            if (signal.retrospective) Text("事后登记")
            Text("最初 · ${systemLabel(s.status)} · ${s.reason}")
            signal.planId?.let { Text("关联计划 #$it") }
            for (update in signal.updates.sortedBy { it.id }) {
                Text("${formatJournalTime(update.recordedAt)} · ${systemLabel(update.input.status)} · ${update.input.reason}")
            }
        }
    }
}

private fun LazyListScope.systemLab(state: TradingSystemUiState, onOpen: (SystemEditor) -> Unit) {
    val lab = state.lab
    item("lab-header") {
        SystemPanel("模拟实验 · 单信号价格路径") {
            Text("基线、ATR 止损、结构止损、分批买入和移动退出共用同一信号、日线和风险预算。")
            Text("整手、费用、滑点、T+1 和交易限制均按实验规则处理。单次路径结果用于比较规则。")
            lab?.let {
                Text("规则 ${it.rulesVersion} · 最多 ${it.maxBars} 根日线")
                LabParametersText(it.parameters)
            }
            SystemAction(state, SystemEditor.LAB, onOpen)
        }
    }
    items(lab?.recentRuns.orEmpty(), key = { "lab-${it.runId}" }) { run -> LabRunPanel(run) }
}

@Composable
private fun LabParametersText(p: LabParameters) {
    Text(
        "基线 · 入场上限高于信号收盘 ${p.entryPremiumPct}% · MA${p.maPeriod} · 固定止损 ${p.fixedStopPct}% · 目标 ${p.targetR}R\n" +
            "止损组 · ATR(${p.atrPeriod}) × ${p.atrMultiplier} · 最近 ${p.structureLookback} 日结构低点\n" +
            "分批 · 首笔预算 ${p.firstEntryPct}% · 加仓触发 ${p.addTriggerR}R · 等待 ${p.addExpirySessions} 个交易日\n" +
            "移动退出 · 回撤 ${p.trailPct}% · 每手 ${p.lotSize} 股",
        style = MaterialTheme.typography.bodySmall,
    )
}

@Composable
private fun LabRunPanel(run: LabRun) {
    var expanded by rememberSaveable(run.runId) { mutableStateOf(false) }
    SystemPanel("${run.input.instrument} · ${run.input.signalDate}") {
        Text("来源 · ${run.input.source}")
        Text("${run.rulesVersion} · ${formatJournalTime(run.createdAt)} · ${run.input.bars.size} 日")
        Text("预算 ${run.input.riskBudget} 元 · 仓位上限 ${run.input.maxPositionValue} 元 · 单笔费用 ${run.input.feePerOrder} 元 · 滑点 ${run.input.slippageBps} 基点")
        TextButton(onClick = { expanded = !expanded }) { Text(if (expanded) "收起路径结果" else "查看路径结果") }
        if (expanded) {
            Text("数据摘要 · ${run.datasetHash}", style = MaterialTheme.typography.bodySmall)
            for (result in run.results) {
                HorizontalDivider()
                Text("${result.variant.title()} · ${result.status.title()}", style = MaterialTheme.typography.titleSmall)
                Text(result.reason)
                Text("初始止损 ${result.initialStop.yuan()} · 目标 ${result.initialTarget.yuan()} · 计划风险 ${result.plannedRisk.yuan()}")
                Text("买入 ${result.sharesBought} 股 · 卖出 ${result.sharesSold} 股 · 剩余 ${result.sharesOpen} 股 · 费用及滑点成本 ${result.costs} 元")
                Text("已实现 ${result.realizedPnl.yuan()} · 未实现 ${result.unrealizedPnl.yuan()} · 相对投入成本 ${result.returnPct.pct()}",
                    color = systemResultColor(result.returnPct))
                result.markDate?.let { Text("估值 $it · ${result.markPrice.yuan()}") }
                for (event in result.events) {
                    val values = listOfNotNull(
                        event.shares?.let { "$it 股" }, event.price?.let { "$it 元" },
                        event.fee?.let { "费用 $it 元" }, event.referencePrice?.let { "参考 $it 元" },
                    )
                    Text(
                        listOf(event.date, event.reason).plus(values).joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        }
    }
}

@Composable
private fun SystemSourceLink(url: String) {
    val handler = LocalUriHandler.current
    var error by rememberSaveable(url) { mutableStateOf(false) }
    Text(url, style = MaterialTheme.typography.bodySmall)
    TextButton(onClick = { error = runCatching { handler.openUri(url) }.isFailure }) {
        Text("打开来源")
    }
    if (error) Text("无法打开来源链接。", color = MaterialTheme.colorScheme.error)
}

@Composable
private fun SystemPanel(title: String, content: @Composable () -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            content()
        }
    }
}

internal fun JournalPlan.systemTitle(): String {
    val label = if (status == "PLANNED") "待执行" else systemLabel(status)
    return "#$id ${input.name} ${input.symbol} · $label"
}

@Composable
internal fun systemResultColor(value: String?) = value?.toDoubleOrNull()?.let {
    LocalMarketColors.current.colorForChange(it)
} ?: MaterialTheme.colorScheme.onSurface

private fun String?.yuan() = this?.let { "$it 元" } ?: "未知"
private fun String?.pct() = this?.let { "$it%" } ?: "未知"

private fun LabVariant.title() = when (this) {
    LabVariant.BASELINE -> "基线"
    LabVariant.ATR_STOP -> "ATR 止损"
    LabVariant.STRUCTURE_STOP -> "结构止损"
    LabVariant.SPLIT_ENTRY -> "分批买入"
    LabVariant.TRAILING_EXIT -> "移动退出"
}

private fun LabStatus.title() = when (this) {
    LabStatus.UNKNOWN -> "未知"
    LabStatus.NO_ENTRY -> "未入场"
    LabStatus.OPEN -> "未清仓"
    LabStatus.CLOSED -> "已清仓"
    LabStatus.AMBIGUOUS -> "日线无法判断顺序"
}
