package com.example.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.domain.journal.JournalFill
import com.example.domain.journal.JournalPlan
import com.example.domain.journal.JournalStats
import com.example.domain.journal.TradeFeeInput
import com.example.domain.journal.TradeFillInput
import com.example.domain.journal.TradePlanInput
import com.example.domain.journal.TradeReviewInput
import com.example.domain.model.AShareMarket
import com.example.ui.JournalCoachUiState
import com.example.ui.JournalReviewDraft
import com.example.ui.MainViewModel
import com.example.ui.formatJournalTime
import com.example.ui.parseJournalFees
import com.example.ui.parseJournalTime
import java.math.BigDecimal
import java.util.UUID

private enum class CoachEditor(val title: String) {
    PLAN("新建交易计划"),
    FILL("记一笔实际成交"),
    FEE("补录或更正费用"),
    VOID("撤销最近一笔有效成交"),
    REVIEW("清仓后复盘"),
    EXCLUSION("设置统计排除原因"),
    CANCEL("取消未交易的计划"),
}

private enum class CoachField(
    val label: String,
    val keyboard: KeyboardType = KeyboardType.Text,
    val multiline: Boolean = false,
) {
    CODE("6 位 A 股代码", KeyboardType.Number),
    NAME("证券名称"),
    METHOD("想验证的做法"),
    RATIONALE("为什么买？", multiline = true),
    EVIDENCE("证据或来源（选填）", multiline = true),
    INVALIDATION("什么情况说明判断错了？", multiline = true),
    ENTRY("计划买价（元）", KeyboardType.Decimal),
    STOP("止损参考价（元）", KeyboardType.Decimal),
    TARGET("目标卖价（选填，元）", KeyboardType.Decimal),
    SHARES("计划股数", KeyboardType.Number),
    BUDGET("可承受亏损（元）", KeyboardType.Decimal),
    SIDE("成交方向"),
    EXECUTED("成交时间（北京时间）"),
    PRICE("成交价（元）", KeyboardType.Decimal),
    QUANTITY("成交股数", KeyboardType.Number),
    FEES("总费用（元）", KeyboardType.Decimal),
    NOTE("成交备注（选填）", multiline = true),
    REASON("原因", multiline = true),
    FOLLOWED("是否按计划执行？"),
    LESSON("这次学到了什么？", multiline = true),
    NEXT("下次只改哪一条规则？", multiline = true),
}

@Composable
internal fun TradingCoachScreen(
    state: JournalCoachUiState,
    viewModel: MainViewModel,
    onOpenNews: () -> Unit,
) {
    var systemOpen by rememberSaveable { mutableStateOf(false) }
    if (systemOpen) {
        TradingSystemScreen(viewModel, onClose = { systemOpen = false })
    } else {
        key(state.mode) {
            TradingCoachModePage(state, viewModel, onOpenNews, onOpenSystem = { systemOpen = true })
        }
    }
}

@Composable
private fun TradingCoachModePage(
    state: JournalCoachUiState,
    viewModel: MainViewModel,
    onOpenNews: () -> Unit,
    onOpenSystem: () -> Unit,
) {
    var statsSelected by rememberSaveable { mutableStateOf(false) }
    var expandedPlanId by rememberSaveable { mutableLongStateOf(0L) }
    var editorName by rememberSaveable { mutableStateOf<String?>(null) }
    var draftPlanId by rememberSaveable { mutableLongStateOf(0L) }
    var draftFillId by rememberSaveable { mutableLongStateOf(0L) }
    var reviewVersion by rememberSaveable { mutableLongStateOf(0L) }
    var draft by rememberSaveable { mutableStateOf(arrayListOf<String>()) }
    var draftId by rememberSaveable { mutableStateOf("") }
    var submittedRequestId by rememberSaveable { mutableStateOf<String?>(null) }
    var submittedFields by rememberSaveable { mutableStateOf<ArrayList<String>?>(null) }
    var validationError by rememberSaveable { mutableStateOf<String?>(null) }
    var completedAtSubmit by rememberSaveable { mutableLongStateOf(-1L) }
    var confirmPlanDiscard by rememberSaveable { mutableStateOf(false) }
    val starterRules by viewModel.starterRules.collectAsStateWithLifecycle()
    val watchlist by viewModel.watchlist.collectAsStateWithLifecycle()

    fun dismissEditor() {
        confirmPlanDiscard = false
        editorName = null
        validationError = null
        completedAtSubmit = -1L
        submittedRequestId = null
        submittedFields = null
        viewModel.clearJournalWriteError()
    }

    fun requestEditorDismiss() {
        if (state.writing) return
        if (editorName == CoachEditor.PLAN.name && CoachEditor.PLAN.fields().any { draft[it.ordinal].isNotBlank() }) {
            confirmPlanDiscard = true
        } else {
            dismissEditor()
        }
    }

    fun openEditor(
        kind: CoachEditor,
        plan: JournalPlan? = null,
        fill: JournalFill? = null,
        starterPlan: TradePlanInput? = null,
    ) {
        val savedReview = if (kind == CoachEditor.REVIEW && plan != null) viewModel.journalReviewDraft(plan.id) else null
        draftId = UUID.randomUUID().toString()
        draftPlanId = plan?.id ?: 0L
        draftFillId = fill?.id ?: 0L
        reviewVersion = savedReview?.ledgerVersion ?: plan?.ledgerVersion ?: 0L
        val starterValues = starterPlan?.let {
            mapOf(
                CoachField.CODE to AShareMarket.extractCode(it.symbol),
                CoachField.NAME to it.name,
                CoachField.METHOD to it.method,
                CoachField.RATIONALE to it.rationale,
                CoachField.EVIDENCE to it.evidence,
                CoachField.INVALIDATION to it.invalidation,
                CoachField.ENTRY to it.entryPrice,
                CoachField.STOP to it.stopPrice,
                CoachField.TARGET to it.targetPrice.orEmpty(),
                CoachField.SHARES to it.plannedShares.toString(),
                CoachField.BUDGET to it.riskBudget,
            )
        }
        draft = ArrayList(CoachField.entries.map { field ->
            when (field) {
                CoachField.SIDE -> if (plan?.status == "OPEN") "" else "BUY"
                CoachField.EXECUTED -> formatJournalTime(System.currentTimeMillis())
                CoachField.FEES -> fill?.effectiveFees.orEmpty()
                CoachField.FOLLOWED -> savedReview?.followedPlan ?: plan?.review?.input?.followedPlan.orEmpty()
                CoachField.LESSON -> savedReview?.lesson ?: plan?.review?.input?.lesson.orEmpty()
                CoachField.NEXT -> savedReview?.nextRule ?: plan?.review?.input?.nextRule.orEmpty()
                CoachField.REASON -> if (kind == CoachEditor.EXCLUSION) plan?.exclusionReason.orEmpty() else ""
                else -> starterValues?.get(field).orEmpty()
            }
        })
        validationError = null
        viewModel.clearJournalWriteError()
        editorName = kind.name
    }

    val editor = editorName?.let { CoachEditor.valueOf(it) }
    val previousRequestConfirmed = submittedRequestId?.let { it in state.confirmedJournalRequests } == true
    val unchangedConfirmedDraft = previousRequestConfirmed && submittedFields == editor?.requestFields(draft)
    LaunchedEffect(state.completedWrites, unchangedConfirmedDraft) {
        if (unchangedConfirmedDraft || (completedAtSubmit >= 0L && state.completedWrites > completedAtSubmit)) {
            dismissEditor()
        }
    }

    val snapshot = state.snapshot
    Column(Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("交易教练", style = MaterialTheme.typography.titleLarge)
                Row {
                    TextButton(onClick = onOpenNews, enabled = !state.writing) { Text("资讯") }
                    TextButton(onClick = viewModel::refreshJournal, enabled = !state.loading && !state.writing) {
                        Text("刷新")
                    }
                }
            }
            TextButton(onClick = onOpenSystem, enabled = !state.writing && editor == null) { Text("交易系统") }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(state.mode == "PAPER", { viewModel.selectJournalMode("PAPER") },
                    label = { Text("模拟练习") }, enabled = !state.writing)
                FilterChip(state.mode == "LIVE", { viewModel.selectJournalMode("LIVE") },
                    label = { Text("实盘记录") }, enabled = !state.writing)
            }
            Text(
                if (state.mode == "PAPER") "在模拟练习里观察规则如何执行。"
                else "手工记录券商成交。成交记录独立于持仓账本。",
                style = MaterialTheme.typography.bodySmall,
            )
            state.staleAt?.let { Text("缓存记录 · 北京时间 ${formatJournalTime(it)}", style = MaterialTheme.typography.bodySmall) }
            state.readError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
        }

        TabRow(selectedTabIndex = if (statsSelected) 1 else 0) {
            Tab(!statsSelected, { statsSelected = false }, text = { Text("计划与复盘") })
            Tab(statsSelected, { statsSelected = true }, text = { Text("样本统计") })
        }

        if (snapshot == null) {
            if (state.loading) {
                CircularProgressIndicator(Modifier.align(Alignment.CenterHorizontally).padding(16.dp))
            }
        } else if (statsSelected) {
            CoachStats(
                stats = snapshot.stats,
                missingDisciplineReviews = snapshot.plans.count {
                    it.status == "CLOSED" && it.review == null && !it.retrospective && it.exclusionReason == null
                },
            )
        } else {
            val ordered = snapshot.plans.sortedBy { plan ->
                when {
                    plan.status == "PLANNED" -> 0
                    plan.status == "OPEN" -> 1
                    plan.status == "CLOSED" && plan.review == null -> 2
                    plan.status == "CLOSED" -> 3
                    else -> 4
                }
            }
            LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (state.mode == "PAPER") {
                    item(key = "starter-rules") {
                        StarterRulesPanel(
                            watchlist = watchlist,
                            state = starterRules,
                            onInputChanged = viewModel::invalidateStarterCheck,
                            onCheck = viewModel::checkStarterRules,
                            onApply = { ticket, input ->
                                if (editorName != null) {
                                    "请先处理当前未保存的表单。"
                                } else {
                                    val starterPlan = viewModel.starterPlanFor(ticket, input)
                                    if (starterPlan == null) {
                                        "本次检查已失效或输入有改动，请重新检查。"
                                    } else {
                                        openEditor(CoachEditor.PLAN, starterPlan = starterPlan)
                                        null
                                    }
                                }
                            },
                        )
                    }
                }
                item {
                    Button(
                        onClick = { openEditor(CoachEditor.PLAN) },
                        enabled = state.canWrite,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    ) { Text("新建计划") }
                    if (ordered.isEmpty()) {
                        Text("暂无计划。先写下为什么交易、何时认错和能承担的风险。",
                            modifier = Modifier.padding(horizontal = 16.dp))
                    }
                }
                items(ordered, key = { it.id }) { plan ->
                    CoachPlanCard(
                        plan = plan,
                        expanded = expandedPlanId == plan.id,
                        onExpand = { expandedPlanId = if (expandedPlanId == plan.id) 0L else plan.id },
                        canWrite = state.canWrite,
                        onEdit = { kind, fill -> openEditor(kind, plan, fill) },
                    )
                }
            }
        }
    }

    if (editor != null) {
        fun value(field: CoachField) = draft[field.ordinal].trim()
        fun persistReviewDraft() {
            viewModel.saveJournalReviewDraft(draftPlanId, JournalReviewDraft(
                followedPlan = draft[CoachField.FOLLOWED.ordinal],
                lesson = draft[CoachField.LESSON.ordinal],
                nextRule = draft[CoachField.NEXT.ordinal],
                ledgerVersion = reviewVersion,
            ))
        }

        fun update(field: CoachField, text: String) {
            draft = ArrayList(draft).apply { this[field.ordinal] = text }
            if (editor == CoachEditor.REVIEW) persistReviewDraft()
            validationError = null
            viewModel.clearJournalWriteError()
        }

        val currentPlan = snapshot?.plans?.firstOrNull { it.id == draftPlanId }
        val reviewChanged = editor == CoachEditor.REVIEW && currentPlan?.ledgerVersion != reviewVersion
        val canSubmit = state.canWrite && !reviewChanged && !unchangedConfirmedDraft &&
            (editor != CoachEditor.REVIEW || currentPlan?.status == "CLOSED")

        fun submit() {
            var requestId: String? = null
            val result = runCatching {
                when (editor) {
                    CoachEditor.PLAN -> {
                        val code = value(CoachField.CODE)
                        require(AShareMarket.isValidAShareCode(code)) { "请输入有效的 6 位 A 股代码。" }
                        val symbol = AShareMarket.toSymbol(code)
                        val entry = positiveJournalAmount(value(CoachField.ENTRY), "计划买价")
                        val stop = positiveJournalAmount(value(CoachField.STOP), "止损参考价")
                        val shares = journalQuantity(value(CoachField.SHARES), "计划股数")
                        val budget = positiveJournalAmount(value(CoachField.BUDGET), "可承受亏损")
                        val risk = (entry - stop) * shares.toBigDecimal()
                        require(risk.signum() > 0) { "止损参考价必须低于计划买价。" }
                        require(risk <= budget) { "预计风险 ${risk.toPlainString()} 元，超过填写的可承受亏损。" }
                        val target = value(CoachField.TARGET).takeIf { it.isNotEmpty() }?.let {
                            positiveJournalAmount(it, "目标卖价").toPlainString()
                        }
                        requestId = viewModel.createJournalPlan(draftId, TradePlanInput(
                            clientId = "", mode = state.mode, symbol = symbol,
                            name = requiredJournalText(value(CoachField.NAME), "证券名称"),
                            method = requiredJournalText(value(CoachField.METHOD), "想验证的做法"),
                            rationale = requiredJournalText(value(CoachField.RATIONALE), "买入理由"),
                            invalidation = requiredJournalText(value(CoachField.INVALIDATION), "判断失效条件"),
                            entryPrice = entry.toPlainString(),
                            stopPrice = stop.toPlainString(),
                            plannedShares = shares,
                            riskBudget = budget.toPlainString(),
                            evidence = value(CoachField.EVIDENCE),
                            targetPrice = target,
                        ))
                    }
                    CoachEditor.FILL -> {
                        val side = value(CoachField.SIDE)
                        require(side == "BUY" || side == "SELL") { "请选择买入或卖出。" }
                        val executedAt = parseJournalTime(value(CoachField.EXECUTED))
                        requireNotNull(executedAt) { "请按 年-月-日 时:分:秒 填写北京时间。" }
                        requestId = viewModel.addJournalFill(draftId, draftPlanId, TradeFillInput(
                            clientId = "", side = side,
                            quantity = journalQuantity(value(CoachField.QUANTITY), "成交股数"),
                            price = positiveJournalAmount(value(CoachField.PRICE), "成交价").toPlainString(),
                            fees = parseJournalFees(value(CoachField.FEES)).getOrThrow(),
                            executedAt = executedAt,
                            note = value(CoachField.NOTE),
                        ))
                    }
                    CoachEditor.FEE -> {
                        requestId = viewModel.updateJournalFees(draftId, draftPlanId, draftFillId, TradeFeeInput(
                            clientId = "",
                            fees = parseJournalFees(value(CoachField.FEES)).getOrThrow(),
                            reason = requiredJournalText(value(CoachField.REASON), "更正费用的原因"),
                        ))
                    }
                    CoachEditor.VOID -> viewModel.voidJournalFill(draftPlanId, draftFillId,
                        requiredJournalText(value(CoachField.REASON), "撤销原因"))
                    CoachEditor.REVIEW -> {
                        val followed = value(CoachField.FOLLOWED)
                        require(followed in reviewChoices.keys) { "请选择是否按计划执行。" }
                        persistReviewDraft()
                        viewModel.saveJournalReview(draftPlanId, TradeReviewInput(
                            followedPlan = followed,
                            lesson = requiredJournalText(value(CoachField.LESSON), "本次收获"),
                            nextRule = requiredJournalText(value(CoachField.NEXT), "下次要改的规则"),
                            ledgerVersion = reviewVersion,
                        ))
                    }
                    CoachEditor.EXCLUSION -> viewModel.setJournalExclusion(draftPlanId, value(CoachField.REASON))
                    CoachEditor.CANCEL -> viewModel.cancelJournalPlan(draftPlanId)
                }
            }
            result.onSuccess {
                completedAtSubmit = state.completedWrites
                submittedRequestId = requestId
                submittedFields = requestId?.let { ArrayList(editor.requestFields(draft)) }
                validationError = null
            }.onFailure { validationError = it.message ?: "请核对填写内容。" }
        }

        val editorScroll = rememberScrollState()
        LaunchedEffect(validationError, state.writeError, state.readError) {
            if (validationError != null || state.writeError != null || state.readError != null) {
                editorScroll.animateScrollTo(editorScroll.maxValue)
            }
        }
        AlertDialog(
            onDismissRequest = ::requestEditorDismiss,
            properties = DialogProperties(dismissOnBackPress = !state.writing, dismissOnClickOutside = false),
            title = { Text(editor.title) },
            text = {
                Column(
                    modifier = Modifier.heightIn(max = 420.dp).verticalScroll(editorScroll),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    when (editor) {
                        CoachEditor.PLAN -> Text(if (state.mode == "LIVE") "实盘记录" else "模拟练习")
                        CoachEditor.FILL, CoachEditor.FEE -> Text("费用留空表示待核实。确认零费用时填写 0。")
                        CoachEditor.VOID -> Text("撤销会保留原成交和更正原因，并使现有复盘失效。")
                        CoachEditor.REVIEW -> {
                            Text("分别看执行过程和盈亏。盈亏单独记录。")
                            TextButton(
                                onClick = viewModel::refreshJournal,
                                enabled = !state.writing && !state.loading,
                            ) { Text("刷新成交记录") }
                        }
                        CoachEditor.EXCLUSION -> Text("填写原因后保留记录并排除统计。清空原因再保存即可恢复纳入。")
                        CoachEditor.CANCEL -> Text("仅未录入有效成交的计划可以取消。取消后仍保留原计划。")
                    }
                    if (reviewChanged && currentPlan != null && !state.loading && state.staleAt == null && state.readError == null) {
                        Text(if (currentPlan.status == "CLOSED") {
                            "成交记录已有更新。请核对以下摘要后再保存复盘。"
                        } else {
                            "成交记录已变化，尚未清仓。关闭对话框后可补记成交，清仓后再打开会恢复草稿。"
                        }, color = MaterialTheme.colorScheme.error)
                        Text("剩余 ${currentPlan.remainingShares} 股")
                        currentPlan.fills.forEach { fill ->
                            Text("${fillSummary(fill)} · 计账费用 ${feeLabel(fill.effectiveFees)}",
                                style = MaterialTheme.typography.bodySmall)
                        }
                        if (currentPlan.status == "CLOSED") {
                            TextButton(
                                enabled = !state.writing,
                                onClick = {
                                    reviewVersion = currentPlan.ledgerVersion
                                    persistReviewDraft()
                                    viewModel.clearJournalWriteError()
                                },
                            ) { Text("我已核对更新，继续复盘") }
                        }
                    }
                    editor.fields().forEach { field ->
                        when (field) {
                            CoachField.SIDE -> ChoiceChips(
                                choices = if (currentPlan?.status == "PLANNED") listOf("BUY" to "买入")
                                    else listOf("BUY" to "买入", "SELL" to "卖出"),
                                selected = value(field), enabled = !state.writing,
                                onSelect = { update(field, it) },
                            )
                            CoachField.FOLLOWED -> {
                                Text(field.label)
                                reviewChoices.entries.chunked(2).forEach { choices ->
                                    ChoiceChips(choices.map { it.key to it.value }, value(field), !state.writing) {
                                        update(field, it)
                                    }
                                }
                            }
                            else -> {
                                OutlinedTextField(
                                    value = draft[field.ordinal],
                                    onValueChange = { update(field, it) },
                                    label = { Text(field.label) },
                                    singleLine = !field.multiline,
                                    minLines = if (field.multiline) 2 else 1,
                                    keyboardOptions = KeyboardOptions(keyboardType = field.keyboard),
                                    enabled = !state.writing,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                if (field == CoachField.EXECUTED) {
                                    Text("格式 2026-11-29 09:30:00", style = MaterialTheme.typography.bodySmall)
                                    TextButton(
                                        enabled = !state.writing,
                                        onClick = { update(field, formatJournalTime(System.currentTimeMillis())) },
                                    ) { Text("填入当前时间") }
                                }
                            }
                        }
                    }
                    if (editor == CoachEditor.PLAN) {
                        val preview = runCatching {
                            val entry = positiveJournalAmount(value(CoachField.ENTRY), "计划买价")
                            val stop = positiveJournalAmount(value(CoachField.STOP), "止损参考价")
                            val shares = journalQuantity(value(CoachField.SHARES), "计划股数")
                            ((entry - stop) * shares.toBigDecimal()).takeIf { it.signum() > 0 }
                        }.getOrNull()
                        Text("计划风险 =（买价 − 止损参考价）× 股数，按能以止损参考价退出估算。")
                        preview?.let { Text("预计计划风险 ${it.toPlainString()} 元") }
                    }
                    if (previousRequestConfirmed && !unchangedConfirmedDraft) {
                        Text("上一次提交已入账，修改后的草稿仍未保存。")
                    }
                    val error = validationError ?: state.writeError?.takeUnless { previousRequestConfirmed } ?: state.readError
                    error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    if (state.staleAt != null) Text("当前显示缓存，请刷新后提交。", color = MaterialTheme.colorScheme.error)
                    if (editor != CoachEditor.REVIEW && !state.writing && !state.loading &&
                        (state.readError != null || state.staleAt != null ||
                            (submittedRequestId != null && !previousRequestConfirmed))
                    ) {
                        TextButton(onClick = viewModel::refreshJournal) { Text("刷新记录") }
                    }
                }
            },
            confirmButton = {
                Button(onClick = ::submit, enabled = canSubmit) {
                    Text(if (state.writing) "保存中…" else if (editor == CoachEditor.CANCEL) "确认取消" else "保存")
                }
            },
            dismissButton = {
                TextButton(onClick = ::requestEditorDismiss, enabled = !state.writing) { Text("关闭") }
            },
        )
    }

    if (confirmPlanDiscard && editorName == CoachEditor.PLAN.name) {
        AlertDialog(
            onDismissRequest = { confirmPlanDiscard = false },
            title = { Text("放弃当前计划草稿？") },
            text = { Text("未保存的填写内容将被清除。") },
            confirmButton = {
                TextButton(onClick = ::dismissEditor) { Text("放弃草稿") }
            },
            dismissButton = {
                TextButton(onClick = { confirmPlanDiscard = false }) { Text("继续编辑") }
            },
        )
    }
}

private fun CoachEditor.fields(): List<CoachField> = when (this) {
    CoachEditor.PLAN -> listOf(
        CoachField.CODE, CoachField.NAME, CoachField.METHOD, CoachField.RATIONALE,
        CoachField.EVIDENCE, CoachField.INVALIDATION, CoachField.ENTRY, CoachField.STOP,
        CoachField.SHARES, CoachField.BUDGET, CoachField.TARGET,
    )
    CoachEditor.FILL -> listOf(CoachField.SIDE, CoachField.EXECUTED, CoachField.PRICE,
        CoachField.QUANTITY, CoachField.FEES, CoachField.NOTE)
    CoachEditor.FEE -> listOf(CoachField.FEES, CoachField.REASON)
    CoachEditor.VOID, CoachEditor.EXCLUSION -> listOf(CoachField.REASON)
    CoachEditor.REVIEW -> listOf(CoachField.FOLLOWED, CoachField.LESSON, CoachField.NEXT)
    CoachEditor.CANCEL -> emptyList()
}

private fun CoachEditor.requestFields(draft: List<String>): List<String> = fields().map { field ->
    val text = draft[field.ordinal].trim()
    when (field) {
        CoachField.ENTRY, CoachField.STOP, CoachField.BUDGET, CoachField.TARGET, CoachField.PRICE ->
            runCatching { positiveJournalAmount(text, field.label).toPlainString() }.getOrDefault(text)
        CoachField.SHARES, CoachField.QUANTITY -> text.toIntOrNull()?.toString() ?: text
        else -> text
    }
}

private val reviewChoices = linkedMapOf("YES" to "是", "PARTLY" to "部分", "NO" to "否", "UNSURE" to "不确定")

@Composable
private fun ChoiceChips(
    choices: List<Pair<String, String>>,
    selected: String,
    enabled: Boolean,
    onSelect: (String) -> Unit,
) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for ((id, title) in choices) {
            FilterChip(id == selected, { onSelect(id) }, label = { Text(title) }, enabled = enabled)
        }
    }
}

@Composable
private fun CoachPlanCard(
    plan: JournalPlan,
    expanded: Boolean,
    onExpand: () -> Unit,
    canWrite: Boolean,
    onEdit: (CoachEditor, JournalFill?) -> Unit,
) {
    val planInput = plan.input
    var revealResults by rememberSaveable(plan.id, plan.ledgerVersion, expanded) { mutableStateOf(false) }
    val status = when (plan.status) {
        "PLANNED" -> "待执行"
        "OPEN" -> "进行中"
        "CLOSED" -> if (plan.review == null) "待复盘" else "已复盘"
        "CANCELLED" -> "已取消"
        else -> plan.status
    }
    Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        Column(Modifier.fillMaxWidth().clickable(onClick = onExpand).padding(12.dp)) {
            Text("${planInput.name} ${AShareMarket.extractCode(planInput.symbol)} · $status",
                style = MaterialTheme.typography.titleMedium)
            Text("${planInput.method} · 计划风险 ${plan.plannedRisk} 元", style = MaterialTheme.typography.bodySmall)
            if (plan.retrospective) Text("事后补录", style = MaterialTheme.typography.bodySmall)
            if (plan.exclusionReason != null) Text("已排除统计", style = MaterialTheme.typography.bodySmall)
            Text(if (expanded) "收起详情" else "查看详情", color = MaterialTheme.colorScheme.primary,
                style = MaterialTheme.typography.labelMedium)
        }
        if (expanded) {
            Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("原计划 · 北京时间 ${formatJournalTime(plan.createdAt)}", style = MaterialTheme.typography.titleSmall)
                Text("理由 · ${planInput.rationale}")
                if (planInput.evidence.isNotBlank()) Text("证据 · ${planInput.evidence}")
                Text("失效条件 · ${planInput.invalidation}")
                Text("买价 ${planInput.entryPrice} 元 · 止损参考 ${planInput.stopPrice} 元 · ${planInput.plannedShares} 股")
                Text("可承受亏损 ${planInput.riskBudget} 元")
                planInput.targetPrice?.let { Text("目标卖价 $it 元") }

                HorizontalDivider()
                Text("成交与更正", style = MaterialTheme.typography.titleSmall)
                Text("剩余 ${plan.remainingShares} 股")
                plan.observations.forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
                val latest = plan.fills.filter { it.voidedAt == null }.maxByOrNull { it.id }
                if (plan.fills.isEmpty()) Text("暂无成交")
                for (fill in plan.fills) {
                    Text(fillSummary(fill), style = MaterialTheme.typography.titleSmall)
                    Text("原始费用 ${feeLabel(fill.input.fees)} · 计账费用 ${feeLabel(fill.effectiveFees)}")
                    Text("录入 · 北京时间 ${formatJournalTime(fill.recordedAt)}", style = MaterialTheme.typography.bodySmall)
                    if (fill.input.note.isNotBlank()) Text("备注 · ${fill.input.note}")
                    fill.feeChanges.forEach { change ->
                        Text("费用更正 · ${formatJournalTime(change.recordedAt)} · ${feeLabel(change.previousFees)} → ${feeLabel(change.fees)} · ${change.reason}",
                            style = MaterialTheme.typography.bodySmall)
                    }
                    fill.voidedAt?.let { at ->
                        Text("已撤销 · ${formatJournalTime(at)} · ${fill.voidReason.orEmpty()}",
                            style = MaterialTheme.typography.bodySmall)
                    }
                    if (fill.voidedAt == null) {
                        TextButton(onClick = { onEdit(CoachEditor.FEE, fill) }, enabled = canWrite) { Text("补录或更正费用") }
                    }
                    if (fill.id == latest?.id) {
                        TextButton(onClick = { onEdit(CoachEditor.VOID, fill) }, enabled = canWrite) { Text("撤销这笔最新成交") }
                    }
                }
                if (plan.status == "PLANNED" || plan.status == "OPEN") {
                    Button(onClick = { onEdit(CoachEditor.FILL, null) }, enabled = canWrite) { Text("记成交") }
                }
                if (plan.status == "PLANNED" && latest == null) {
                    TextButton(onClick = { onEdit(CoachEditor.CANCEL, null) }, enabled = canWrite) { Text("取消计划") }
                }
                if (plan.status == "CLOSED") {
                    HorizontalDivider()
                    Text("复盘", style = MaterialTheme.typography.titleSmall)
                    plan.review?.let { review ->
                        Text("按计划执行 · ${reviewChoices[review.input.followedPlan] ?: review.input.followedPlan}")
                        Text("收获 · ${review.input.lesson}")
                        Text("下次只改 · ${review.input.nextRule}")
                        Text("复盘时间 · 北京时间 ${formatJournalTime(review.recordedAt)}", style = MaterialTheme.typography.bodySmall)
                    }
                    TextButton(onClick = { onEdit(CoachEditor.REVIEW, null) }, enabled = canWrite) {
                        Text(if (plan.review == null) "填写复盘" else "编辑复盘")
                    }
                    if (plan.review?.input?.ledgerVersion == plan.ledgerVersion) {
                        TextButton(onClick = { revealResults = !revealResults }) {
                            Text(if (revealResults) "隐藏交易结果" else "查看交易结果")
                        }
                        if (revealResults) {
                            Text("净盈亏 ${moneyOrUnknown(plan.netPnl)}", color = systemResultColor(plan.netPnl))
                            plan.rMultiple?.let { Text("R 倍数 $it · 相对于原计划风险") }
                        }
                    }
                }
                if (plan.status != "CANCELLED") {
                    plan.exclusionReason?.let { Text("排除原因 · $it") }
                    TextButton(onClick = { onEdit(CoachEditor.EXCLUSION, null) }, enabled = canWrite) {
                        Text(if (plan.exclusionReason == null) "从统计中排除" else "修改排除或恢复统计")
                    }
                }
            }
        }
    }
}

@Composable
private fun CoachStats(stats: JournalStats, missingDisciplineReviews: Int) {
    val judged = stats.followedPlanCount + stats.partlyFollowedCount + stats.notFollowedCount
    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Column(Modifier.padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("完成情况", style = MaterialTheme.typography.titleMedium)
                Text("已清仓 ${stats.closedCount} 笔 · 已排除 ${stats.excludedCount} 笔")
                Text("待复盘 ${stats.pendingReviewCount} 笔 · 费用待核实 ${stats.missingFeesCount} 笔")
                Text("事后补录 ${stats.retrospectiveCount} 笔")

                Text("净结果", style = MaterialTheme.typography.titleMedium)
                Text("有效样本 ${stats.netSampleCount} 笔")
                if (stats.netSampleCount == 0) {
                    Text("暂无样本")
                } else {
                    Text("合计 ${moneyOrUnknown(stats.totalNetPnl)}")
                    Text("平均 ${moneyOrUnknown(stats.averageNetPnl)} · 胜率 ${stats.winRatePct?.let { "$it%" } ?: "—"}")
                    Text("盈利 ${stats.winCount} · 亏损 ${stats.lossCount} · 持平 ${stats.breakevenCount}")
                }

                Text("计划执行", style = MaterialTheme.typography.titleMedium)
                Text("是 ${stats.followedPlanCount} · 部分 ${stats.partlyFollowedCount} · 否 ${stats.notFollowedCount} · 不确定 ${stats.unsureReviewCount}")
                Text("执行率 ${stats.disciplineRatePct?.let { "$it%" } ?: "暂无样本"} · 是 ${stats.followedPlanCount} / 已判断 $judged 笔")
                Text("事前计划缺有效复盘 ${missingDisciplineReviews} 笔，缺复盘与不确定均不计入分母。")
                HorizontalDivider()
                Text("按想验证的做法", style = MaterialTheme.typography.titleMedium)
                if (stats.methodStats.isEmpty()) Text("暂无样本")
                Text("这些结果只描述现有记录，尚不能证明做法长期有效。")
            }
        }
        items(stats.methodStats, key = { it.method }) { group ->
            Column(Modifier.padding(bottom = 8.dp)) {
                Text(group.method, style = MaterialTheme.typography.titleSmall)
                Text("${group.sampleCount} 笔 · 合计 ${group.totalNetPnl} 元 · 平均 ${group.averageNetPnl} 元")
            }
        }
    }
}

private fun fillSummary(fill: JournalFill): String {
    val side = if (fill.input.side == "BUY") "买入" else "卖出"
    val voided = if (fill.voidedAt != null) " · 已撤销" else ""
    return "${formatJournalTime(fill.input.executedAt)} · $side ${fill.input.quantity} 股 × ${fill.input.price} 元$voided"
}

private fun feeLabel(value: String?) = value?.let { "$it 元" } ?: "待核实"
private fun moneyOrUnknown(value: String?) = value?.let { "$it 元" } ?: "未知"

private fun requiredJournalText(text: String, label: String): String {
    require(text.isNotBlank()) { "请填写$label。" }
    return text
}

private fun positiveJournalAmount(text: String, label: String): BigDecimal {
    val amount = text.takeIf { it.matches(Regex("[0-9]+(?:\\.[0-9]+)?")) }?.toBigDecimalOrNull()
    require(amount != null && amount.signum() > 0) { "${label}请输入大于 0 的十进制金额。" }
    return amount
}

private fun journalQuantity(text: String, label: String): Int {
    val quantity = text.toIntOrNull()
    require(quantity != null && quantity > 0) { "${label}请输入正整数。" }
    return quantity
}
