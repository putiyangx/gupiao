package com.example.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.example.ui.SYSTEM_MAX_FIELD_LENGTH
import com.example.ui.SystemDraft
import com.example.ui.SystemEditor
import com.example.ui.TradingSystemUiState
import com.example.ui.eligibleSystemPlans
import com.example.ui.followupCsvHeader
import com.example.ui.formatJournalTime
import com.example.ui.labCsvHeader
import com.example.ui.riskCsvHeader
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class FieldKind { TEXT, LONG_TEXT, CHOICE, FLAG, TIME, CSV }

private data class EditorField(
    val key: String,
    val label: String,
    val kind: FieldKind = FieldKind.TEXT,
    val options: List<String> = emptyList(),
    val help: String? = null,
)

private fun choice(key: String, label: String, vararg choices: String) =
    EditorField(key, label, FieldKind.CHOICE, choices.toList())

private fun paragraph(key: String, label: String) = EditorField(key, label, FieldKind.LONG_TEXT)
private fun time(key: String, label: String) = EditorField(key, label, FieldKind.TIME, help = "北京时间 YYYY-MM-DD HH:mm:ss")
private fun flag(key: String, label: String) = EditorField(key, label, FieldKind.FLAG)
private fun csv(key: String, label: String, header: List<String>, help: String) =
    EditorField(key, label, FieldKind.CSV, help = "$help\n${header.joinToString(",")}")

private val triState = arrayOf("YES", "NO", "UNKNOWN")
private val signalStatuses = arrayOf("PENDING", "TAKEN", "SKIPPED", "UNFILLED")
private val riskCsvHelp = "按下列顺序，用英文逗号分隔。主题用 | 分隔。止损不明或无关联计划可留空对应列，费用为零填 0。"

private fun SystemEditor.fields(): List<EditorField> = when (this) {
    SystemEditor.RESEARCH -> listOf(
        EditorField("symbol", "证券代码（如 sh600000）"), EditorField("name", "公司名称"),
        paragraph("business", "公司主营业务"), paragraph("why", "为什么现在观察"),
        paragraph("counter", "反证或待核实的证据"), paragraph("invalidation", "判断何时失效"),
        EditorField("source", "来源链接（HTTP(S)）"), time("at", "来源时间"),
        choice("sourceKind", "来源分类", "PUBLISHED", "SCHEDULED", "RUMOR"),
        choice("discovery", "发现渠道", "WATCHLIST", "ANNOUNCEMENT", "GAINERS", "RECOMMENDATION", "OTHER"),
        paragraph("entry", "预先写下的入场条件"),
        choice("within", "此时是否仍符合计划条件", *triState),
        choice("action", "下一步", "OBSERVE", "PLAN", "PASS"),
        EditorField("sector", "行业（可空）"), EditorField("themes", "主题（可空，用 | 分隔）"),
    )
    SystemEditor.DECISION -> listOf(
        choice("thesis", "原来的判断仍成立吗？", *triState),
        paragraph("evidence", "出现了什么新证据？（暂无可留空）"),
        EditorField("source", "证据链接（有证据改变时必填）"),
        choice("invalid", "失效条件已触发吗？", *triState),
        choice("reenter", "若现在是空仓，还会建仓吗？", *triState),
        choice("decision", "持仓决定", "KEEP", "REDUCE", "EXIT", "REASSESS"),
        choice("adherence", "执行依据", "FOLLOW", "EVIDENCE_CHANGE", "UNEXPLAINED"),
        paragraph("reason", "决定和偏离的理由"),
    )
    SystemEditor.ORDER -> listOf(
        EditorField("order", "同一委托的归组编号"),
        choice("kind", "委托用途", "ENTRY", "ADD", "EXIT", "REBALANCE"),
        choice("origin", "记录类别", "PLANNED", "SPONTANEOUS"),
        paragraph("reason", "分类或更正原因"),
    )
    SystemEditor.PORTFOLIO -> listOf(
        time("at", "账户快照时间"), EditorField("equity", "账户总权益（元）"), EditorField("cash", "可用现金（元）"),
        csv("rows", "当前持仓 CSV（纯现金账户留空）", riskCsvHeader, riskCsvHelp),
        csv("buy", "单项拟买入 CSV（可空）", riskCsvHeader, riskCsvHelp),
        flag("confirmed", "我已核对这是该模式下的完整账户快照。"),
    )
    SystemEditor.RULE -> listOf(
        EditorField("version", "唯一规则版本号"), EditorField("title", "规则名称"),
        paragraph("entry", "入场规则"), paragraph("exit", "退出规则"),
        paragraph("sizing", "仓位与风险预算规则"), paragraph("cost", "费用与滑点规则"),
        time("at", "验证起始时间"),
    )
    SystemEditor.SIGNAL -> listOf(
        EditorField("symbol", "证券代码（如 sh600000）"), time("at", "信号出现时间"),
        choice("phase", "所处阶段", "DEVELOPMENT", "VALIDATION"),
        choice("regime", "当时的市场环境", "UP", "DOWN", "RANGE", "UNKNOWN"),
        choice("status", "处理状态", *signalStatuses), paragraph("reason", "处理依据"),
    )
    SystemEditor.SIGNAL_UPDATE -> listOf(
        choice("status", "新状态", *signalStatuses), paragraph("reason", "变化依据"),
    )
    SystemEditor.FOLLOWUP -> listOf(
        EditorField("source", "个股与沪深300的数据来源链接"),
        csv("rows", "21 行共同交易日收盘 CSV", followupCsvHeader,
            "按日期升序记录最后一次卖出日与随后连续 20 个共同交易日。日期 YYYY-MM-DD，基准为沪深300。"),
        flag("basis", "我已核对每个序列在整个窗口内使用一致的价格口径。未确认时涨幅显示未知。"),
        flag("sessions", "我已核对这 21 行为连续的共同交易日。"),
    )
    SystemEditor.LAB -> listOf(
        EditorField("instrument", "标的"), EditorField("source", "数据来源或合成说明"),
        EditorField("date", "信号日期（YYYY-MM-DD）"),
        EditorField("equity", "账户权益（元）"), EditorField("cash", "可用现金（元）"),
        EditorField("budget", "风险预算（元）"), EditorField("cap", "单标的仓位上限（元）"),
        EditorField("fee", "固定每笔费用（元）"), EditorField("slippage", "滑点（基点，1 基点 = 0.01%）"),
        csv("rows", "导入历史日线 CSV", labCsvHeader,
            "按交易日升序填写含信号日的序列。交易状态三列填 true/false 或 1/0，逐日确认是否交易、是否允许开盘买入、是否允许开盘卖出。"),
        flag("basis", "我已核对未复权价格，区间内没有改变价格口径的公司行动。"),
        flag("sessions", "我已核对交易日序列完整，包含停牌或交易受限的交易日。合成示例按假设序列。"),
    )
}

@Composable
internal fun SystemEditorDialog(
    editor: SystemEditor,
    draft: SystemDraft,
    state: TradingSystemUiState,
    onEdit: (String, String) -> Unit,
    onRefresh: () -> Unit,
    onLabExample: () -> Unit,
    onRebind: () -> Unit,
    onSave: () -> Unit,
    onHide: () -> Unit,
    onDiscard: () -> Unit,
) {
    var confirmDiscard by remember(draft.draftId) { mutableStateOf(false) }
    var confirmExample by remember(draft.draftId) { mutableStateOf(false) }
    var importingCsv by remember(draft.draftId) { mutableStateOf(false) }
    val plan = state.planFor(draft)
    val ledgerChanged = editor.ledgerBound && plan != null &&
        (draft.ledgerConflict || draft.ledgerVersion != plan.ledgerVersion)
    val linked = editor in setOf(SystemEditor.RESEARCH, SystemEditor.SIGNAL, SystemEditor.SIGNAL_UPDATE)
    val enabled = !state.writing && !state.loading && !importingCsv
    val scroll = rememberScrollState()
    LaunchedEffect(ledgerChanged, state.writeError) {
        if (ledgerChanged || state.writeError != null) scroll.animateScrollTo(0)
    }

    AlertDialog(
        onDismissRequest = { if (!state.writing) onHide() },
        properties = DialogProperties(dismissOnBackPress = !state.writing, dismissOnClickOutside = false),
        title = { Text(editor.title) },
        text = {
            Column(
                Modifier.heightIn(max = 440.dp).verticalScroll(scroll),
                verticalArrangement = Arrangement.spacedBy(9.dp),
            ) {
                Text(if (state.mode == "PAPER") "模拟练习" else "实盘记录", style = MaterialTheme.typography.labelMedium)
                editor.help()?.let { Text(it) }
                val readError = if (editor == SystemEditor.LAB) state.labError else state.readError
                state.writeError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                readError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                if (ledgerChanged || readError != null || state.writeError != null) {
                    TextButton(onClick = onRefresh, enabled = enabled) { Text("刷新服务器记录") }
                }
                if (editor == SystemEditor.SIGNAL) {
                    val rules = state.snapshot?.rules.orEmpty()
                    if (rules.isEmpty()) Text("先登记规则版本。")
                    EditorSelect("规则版本", draft.value("rule"), rules.map { it.input.version to "${it.input.version} · ${it.input.title}" },
                        enabled, { onEdit("rule", it) })
                    rules.firstOrNull { it.input.version == draft.value("rule") }?.let {
                        Text("最早验证时间 ${formatJournalTime(maxOf(it.recordedAt, it.input.validationStart))}（北京时间）")
                    }
                }
                if (editor == SystemEditor.SIGNAL_UPDATE) {
                    val signals = state.snapshot?.signals.orEmpty()
                    if (signals.isEmpty()) Text("当前模式暂无已登记信号。")
                    EditorSelect("已登记信号", draft.value("signal"), signals.map {
                        it.id.toString() to "#${it.id} ${it.input.symbol} · ${it.input.ruleVersion} · ${systemLabel(it.status)}"
                    }, enabled, { onEdit("signal", it) })
                    signals.firstOrNull { it.id.toString() == draft.value("signal") }?.planId?.let {
                        Text("保留已关联计划 #$it")
                    }
                }
                if (editor.ledgerBound) {
                    PlanSelect(editor, draft, state, enabled, onEdit)
                    if (plan != null) {
                        Text("原判断 · ${plan.input.rationale}")
                        Text("失效条件 · ${plan.input.invalidation}")
                        if (plan.input.evidence.isNotBlank()) Text("原证据 · ${plan.input.evidence}")
                        Text("当前成交版本 ${plan.ledgerVersion} · 剩余 ${plan.remainingShares} 股")
                        val fills = plan.fills.filter { it.voidedAt == null }
                        if (ledgerChanged) {
                            Text("成交记录已更新。草稿已保留，请核对下方有效成交后确认。",
                                color = MaterialTheme.colorScheme.error)
                            fills.forEach { Text(it.summary(), style = MaterialTheme.typography.bodySmall) }
                            TextButton(
                                enabled = state.canWrite(editor) && plan in eligibleSystemPlans(editor, state, draft),
                                onClick = onRebind,
                            ) { Text("确认当前成交版本") }
                        }
                        if (editor == SystemEditor.ORDER) {
                            Text("勾选同一委托的有效成交")
                            val selected = draft.value("fills").split(',').filter(String::isNotEmpty).toSet()
                            for (fill in fills) {
                                val key = fill.id.toString()
                                val order = state.snapshot?.orderContexts?.firstOrNull { fill.id in it.input.fillIds }
                                val label = order?.let { "${fill.summary()} · 当前归组 ${it.input.orderKey}" } ?: fill.summary()
                                EditorCheck(label, key in selected, enabled && !ledgerChanged) { isChecked ->
                                    val ids = if (isChecked) selected + key else selected - key
                                    onEdit("fills", ids.sortedBy(String::toLong).joinToString(","))
                                }
                            }
                        }
                        if (editor == SystemEditor.FOLLOWUP) {
                            fills.lastOrNull { it.input.side == "SELL" }?.let {
                                Text("首行须为最后一次卖出日 ${formatJournalTime(it.input.executedAt).take(10)}。")
                            }
                        }
                    }
                    HorizontalDivider()
                }
                if (editor == SystemEditor.LAB) {
                    TextButton(onClick = {
                        if (draft.fields.values.any(String::isNotBlank)) confirmExample = true else onLabExample()
                    }, enabled = enabled && state.canWrite(editor)) { Text("填入合成教学示例") }
                }
                for (field in editor.fields()) {
                    EditorInput(field, draft.value(field.key), enabled, onImporting = { importingCsv = it }) {
                        onEdit(field.key, it)
                    }
                }
                if (linked) PlanSelect(editor, draft, state, enabled, onEdit)
            }
        },
        confirmButton = {
            Button(onClick = onSave, enabled = state.canWrite(editor) && !ledgerChanged && !importingCsv) {
                Text(
                    if (state.writing) "保存中…" else if (editor == SystemEditor.LAB) "运行并保存" else "追加保存"
                )
            }
        },
        dismissButton = {
            Row {
                TextButton(onClick = { confirmDiscard = true }, enabled = !state.writing) { Text("放弃") }
                TextButton(onClick = onHide, enabled = !state.writing) { Text("保留草稿") }
            }
        },
    )
    if (confirmExample) {
        AlertDialog(
            onDismissRequest = { confirmExample = false },
            title = { Text("用合成示例替换实验草稿？") },
            text = { Text("示例使用假设的标的和交易日。现有的实验输入将被替换。") },
            confirmButton = {
                TextButton(onClick = {
                    confirmExample = false
                    onLabExample()
                }) { Text("替换为示例") }
            },
            dismissButton = { TextButton(onClick = { confirmExample = false }) { Text("保留草稿") } },
        )
    }
    if (confirmDiscard) {
        AlertDialog(
            onDismissRequest = { confirmDiscard = false },
            title = { Text("放弃此草稿？") },
            text = { Text("此表单尚未保存的输入将被清除。") },
            confirmButton = { TextButton(onClick = onDiscard) { Text("确认放弃") } },
            dismissButton = { TextButton(onClick = { confirmDiscard = false }) { Text("继续编辑") } },
        )
    }
}

private fun SystemEditor.help(): String? = when (this) {
    SystemEditor.RESEARCH -> "计划外出现的上涨可继续观察，按原预设条件复核。"
    SystemEditor.DECISION -> "保存的是当前成交版本下的判断和理由。原计划会保留。"
    SystemEditor.ORDER -> "使用你自己的归组编号。同一委托的多笔同方向成交使用相同编号。"
    SystemEditor.PORTFOLIO -> "仅采纳这里录入的完整快照。拟买入使用所填价格和费用估算。"
    SystemEditor.RULE -> "版本保存后固定，修订时登记新版本。验证基准为沪深300。"
    SystemEditor.SIGNAL -> "计划的方法字段须等于规则版本。跳过和未成交同样可以登记。"
    SystemEditor.SIGNAL_UPDATE -> "更新会保留每次状态与依据。"
    SystemEditor.FOLLOWUP -> "对照从卖出日收盘到第 20 个后续共同交易日。"
    SystemEditor.LAB -> "使用自行取得的日线或注明为合成的数据。确认项缺失时，实验保留未知结果。"
}

@Composable
private fun PlanSelect(
    editor: SystemEditor,
    draft: SystemDraft,
    state: TradingSystemUiState,
    enabled: Boolean,
    onEdit: (String, String) -> Unit,
) {
    val plans = eligibleSystemPlans(editor, state, draft)
    val options = plans.map { it.id.toString() to it.systemTitle() }
    val existingSignalPlan = state.snapshot?.signals
        ?.firstOrNull { it.id.toString() == draft.value("signal") }?.planId
    val requiresSignalPlan = draft.value("status") == "TAKEN" &&
        (editor == SystemEditor.SIGNAL || editor == SystemEditor.SIGNAL_UPDATE && existingSignalPlan == null)
    val optional = !editor.ledgerBound && !requiresSignalPlan
    EditorSelect(
        if (optional) "关联计划（可选）" else "关联交易计划", draft.value("plan"),
        if (optional) listOf("" to "未关联") + options else options,
        enabled, { onEdit("plan", it) },
    )
    if (!optional && plans.isEmpty()) Text("当前模式没有符合条件的计划。")
}

@Composable
private fun EditorInput(
    field: EditorField,
    value: String,
    enabled: Boolean,
    onImporting: (Boolean) -> Unit,
    onValue: (String) -> Unit,
) {
    when (field.kind) {
        FieldKind.CHOICE -> EditorSelect(field.label, value, field.options.map { it to systemLabel(it) }, enabled, onValue)
        FieldKind.FLAG -> EditorCheck(field.label, value == "true", enabled) { onValue(it.toString()) }
        FieldKind.CSV -> CsvInput(field, value, enabled, onImporting, onValue)
        else -> {
            val multiline = field.kind == FieldKind.LONG_TEXT
            OutlinedTextField(
                value = value, onValueChange = { onValue(it.take(if (multiline) 5000 else 2000)) },
                label = { Text(field.label) }, singleLine = !multiline, minLines = if (multiline) 2 else 1,
                enabled = enabled, modifier = Modifier.fillMaxWidth(),
            )
            field.help?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        }
    }
}

@Composable
private fun CsvInput(
    field: EditorField,
    value: String,
    enabled: Boolean,
    onImporting: (Boolean) -> Unit,
    onValue: (String) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var error by remember { mutableStateOf<String?>(null) }
    var importing by remember { mutableStateOf(false) }
    var confirmReplace by remember { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            importing = true
            onImporting(true)
            scope.launch {
                try {
                    val text = withContext(Dispatchers.IO) {
                        val stream = requireNotNull(context.contentResolver.openInputStream(uri))
                        stream.bufferedReader(Charsets.UTF_8).use { reader ->
                            val buffer = CharArray(4096)
                            val content = StringBuilder()
                            while (true) {
                                val count = reader.read(buffer)
                                if (count < 0) break
                                require(content.length + count <= SYSTEM_MAX_FIELD_LENGTH)
                                content.append(buffer, 0, count)
                            }
                            content.toString()
                        }
                    }
                    onValue(text)
                    error = null
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    error = "无法读取 CSV，请检查是否为 UTF-8 文本且不超过 100,000 字符。"
                } finally {
                    importing = false
                    onImporting(false)
                }
            }
        }
    }
    fun chooseFile() = picker.launch(arrayOf("text/*", "application/csv", "application/vnd.ms-excel"))
    Text(field.label, style = MaterialTheme.typography.titleSmall)
    field.help?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
    OutlinedTextField(
        value = value,
        onValueChange = {
            if (it.length <= SYSTEM_MAX_FIELD_LENGTH) {
                error = null
                onValue(it)
            } else {
                error = "CSV 不能超过 100,000 字符。"
            }
        },
        label = { Text("粘贴 CSV 内容") }, enabled = enabled && !importing, minLines = 3, maxLines = 6,
        modifier = Modifier.fillMaxWidth(),
    )
    TextButton(
        onClick = { if (value.isBlank()) chooseFile() else confirmReplace = true },
        enabled = enabled && !importing,
    ) { Text(if (importing) "正在读取…" else "选择 CSV 文件") }
    error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    if (confirmReplace) {
        AlertDialog(
            onDismissRequest = { confirmReplace = false },
            title = { Text("替换已填写的 CSV？") },
            text = { Text("选择新文件后，此栏的现有内容将被替换。") },
            confirmButton = {
                TextButton(onClick = {
                    confirmReplace = false
                    chooseFile()
                }) { Text("选择文件") }
            },
            dismissButton = { TextButton(onClick = { confirmReplace = false }) { Text("保留当前内容") } },
        )
    }
}

@Composable
private fun EditorSelect(
    title: String,
    current: String,
    options: List<Pair<String, String>>,
    enabled: Boolean,
    onSelected: (String) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    Column {
        Text(title, style = MaterialTheme.typography.titleSmall)
        TextButton(onClick = { expanded = true }, enabled = enabled && options.isNotEmpty()) {
            Text(options.firstOrNull { it.first == current }?.second ?: if (current.isEmpty()) "请选择" else "所选项不可用，请另选")
        }
        DropdownMenu(expanded && enabled, onDismissRequest = { expanded = false }) {
            for ((id, label) in options) {
                DropdownMenuItem(text = { Text(label) }, onClick = {
                    expanded = false
                    onSelected(id)
                })
            }
        }
    }
}

@Composable
private fun EditorCheck(label: String, checked: Boolean, enabled: Boolean, onChecked: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked, onCheckedChange = onChecked, enabled = enabled)
        Text(label, modifier = Modifier.weight(1f).padding(end = 4.dp))
    }
}

private fun com.example.domain.journal.JournalFill.summary() =
    "#$id ${formatJournalTime(input.executedAt)} · ${if (input.side == "BUY") "买入" else "卖出"} ${input.quantity} 股 × ${input.price} 元 · 计账费用 ${effectiveFees?.let { "$it 元" } ?: "未知"}"

private val systemLabels = mapOf(
    "YES" to "是", "NO" to "否", "UNKNOWN" to "未知",
    "PUBLISHED" to "已发布", "SCHEDULED" to "预约发布", "RUMOR" to "传闻",
    "WATCHLIST" to "自选", "ANNOUNCEMENT" to "公告", "GAINERS" to "涨幅榜", "RECOMMENDATION" to "推荐", "OTHER" to "其他",
    "OBSERVE" to "继续观察", "PLAN" to "准备计划", "PASS" to "放弃",
    "KEEP" to "继续持有", "REDUCE" to "减仓", "EXIT" to "退出", "REASSESS" to "重新评估",
    "FOLLOW" to "按计划执行", "EVIDENCE_CHANGE" to "证据变化", "UNEXPLAINED" to "偏离且依据不足",
    "ENTRY" to "新开仓", "ADD" to "加仓", "REBALANCE" to "再平衡", "PLANNED" to "计划内", "SPONTANEOUS" to "临时决定",
    "DEVELOPMENT" to "开发", "VALIDATION" to "验证", "UP" to "上行", "DOWN" to "下行", "RANGE" to "震荡",
    "PENDING" to "待处理", "TAKEN" to "已成交", "SKIPPED" to "已跳过", "UNFILLED" to "未成交",
    "OPEN" to "持仓中", "CLOSED" to "已清仓", "CANCELLED" to "已取消",
)

internal fun systemLabel(value: String) = systemLabels[value] ?: value
