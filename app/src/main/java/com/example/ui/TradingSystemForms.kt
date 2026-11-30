package com.example.ui

import com.example.data.server.ServerApi
import com.example.domain.journal.JournalPlan
import com.example.domain.lab.LabBar
import com.example.domain.lab.LabInput
import com.example.domain.model.AShareMarket
import com.example.domain.system.FixedFollowupInput
import com.example.domain.system.FollowupPoint
import com.example.domain.system.HoldingDecisionInput
import com.example.domain.system.OrderContextInput
import com.example.domain.system.PortfolioRiskInput
import com.example.domain.system.ResearchInput
import com.example.domain.system.RiskPositionInput
import com.example.domain.system.SignalInput
import com.example.domain.system.SignalUpdateInput
import com.example.domain.system.SystemRuleInput
import java.net.URI
import java.util.Calendar
import java.util.TimeZone

internal const val SYSTEM_MAX_FIELD_LENGTH = 100_000

internal enum class SystemEditor(val path: String, val title: String, val ledgerBound: Boolean = false) {
    RESEARCH("research", "添加研究与观察"),
    DECISION("decisions", "追加持仓检查", true),
    ORDER("orders", "归组已记录成交", true),
    PORTFOLIO("portfolios", "保存组合风险快照"),
    RULE("rules", "登记不可覆盖的规则版本"),
    SIGNAL("signals", "登记信号"),
    SIGNAL_UPDATE("signal-updates", "追加信号状态"),
    FOLLOWUP("followups", "保存 20 日跟踪", true),
    LAB("lab/run", "导入日线并运行对照");

    fun newDraft(): SystemDraft {
        val now = formatJournalTime(System.currentTimeMillis())
        val values = when (this) {
            RESEARCH, PORTFOLIO, RULE, SIGNAL -> mapOf("at" to now)
            else -> emptyMap()
        }
        return SystemDraft(name, values)
    }

    companion object {
        fun from(draft: SystemDraft): SystemEditor? = entries.firstOrNull { it.name == draft.editor }
    }
}

internal val riskCsvHeader = "symbol,name,sector,themes,shares,price,stopPrice,feesBuffer,planId".split(',')
internal val followupCsvHeader = "date,stockClose,benchmarkClose".split(',')
internal val labCsvHeader = "date,open,high,low,close,volume,tradable,buyAllowed,sellAllowed".split(',')

internal fun systemDate(value: String, label: String): String {
    require(parseJournalTime("$value 00:00:00") != null) { "$label 请使用有效日期，格式 YYYY-MM-DD。" }
    return value
}

internal fun systemPeriod(from: String, through: String): SystemPeriod {
    fun midnight(value: String): Long = requireNotNull(parseJournalTime("${systemDate(value, "日期")} 00:00:00"))
    val start = from.trim().takeIf(String::isNotEmpty)?.let(::midnight)
    val end = through.trim().takeIf(String::isNotEmpty)?.let { value ->
        Calendar.getInstance(TimeZone.getTimeZone("Asia/Shanghai")).apply {
            timeInMillis = midnight(value)
            add(Calendar.DATE, 1)
        }.timeInMillis
    }
    require(start == null || end == null || start < end) { "开始日期须早于或等于结束日期。" }
    return SystemPeriod(start, end)
}

private fun amount(value: String, label: String, allowZero: Boolean = false): String {
    val number = value.toBigDecimalOrNull()
    require(value.matches(Regex("[0-9]+(\\.[0-9]+)?")) && number != null &&
        (if (allowZero) number.signum() >= 0 else number.signum() > 0)) {
        "$label 请输入${if (allowZero) "大于或等于" else "大于"} 0 的十进制数字。"
    }
    return value
}

private fun link(value: String, required: Boolean): String {
    if (!required && value.isBlank()) return ""
    val uri = runCatching { URI(value) }.getOrNull()
    require(uri != null && uri.scheme?.lowercase() in setOf("http", "https") && !uri.host.isNullOrEmpty()) {
        "请填入有效的 HTTP(S) 来源链接。"
    }
    return value
}

private fun symbol(value: String): String {
    val normalized = AShareMarket.toSymbol(value)
    require(normalized.matches(Regex("(?:sh|sz|bj)[0-9]{6}"))) { "请填写六位证券代码，可带 sh、sz 或 bj 前缀。" }
    return normalized
}

private fun themes(value: String): List<String> = value.split('|').map(String::trim).filter(String::isNotBlank).distinct()

private fun parsePosition(row: List<String>): RiskPositionInput {
    val shares = row[4].toIntOrNull()
    require(shares != null && shares > 0) { "持仓股数须为正整数。" }
    val planId = row[8].takeIf(String::isNotBlank)?.let {
        requireNotNull(it.toLongOrNull()?.takeIf { id -> id > 0 }) { "关联计划编号须为正整数。" }
    }
    return RiskPositionInput(
        symbol(row[0]), row[1], row[2], themes(row[3]), shares, amount(row[5], "价格"),
        row[6].takeIf(String::isNotBlank)?.let { amount(it, "止损价") }, amount(row[7], "费用预留", allowZero = true),
        planId,
    )
}

private fun parseBar(row: List<String>): LabBar {
    val date = systemDate(row[0], "交易日")
    fun flag(index: Int): Boolean = when (row[index].lowercase()) {
        "true", "1" -> true
        "false", "0" -> false
        else -> throw IllegalArgumentException("日线 $date 的成交条件请填 true/false 或 1/0。")
    }
    val tradable = flag(6)
    return LabBar(
        date, amount(row[1], "开盘价", !tradable), amount(row[2], "最高价", !tradable),
        amount(row[3], "最低价", !tradable), amount(row[4], "收盘价", !tradable),
        amount(row[5], "成交量", true), tradable, flag(7), flag(8),
    )
}

internal fun eligibleSystemPlans(editor: SystemEditor, state: TradingSystemUiState, draft: SystemDraft): List<JournalPlan> =
    state.plans.orEmpty().filter { plan ->
        when (editor) {
            SystemEditor.FOLLOWUP -> plan.status == "CLOSED" && plan.review?.input?.ledgerVersion == plan.ledgerVersion
            SystemEditor.ORDER -> plan.fills.any { it.voidedAt == null }
            SystemEditor.RESEARCH -> normalizedSystemSymbol(draft.value("symbol")) == plan.input.symbol
            SystemEditor.SIGNAL -> normalizedSystemSymbol(draft.value("symbol")) == plan.input.symbol &&
                draft.value("rule") == plan.input.method
            SystemEditor.SIGNAL_UPDATE -> {
                val signal = state.snapshot?.signals?.firstOrNull { it.id.toString() == draft.value("signal") }
                signal != null && plan.input.symbol == signal.input.symbol && plan.input.method == signal.input.ruleVersion &&
                    (signal.planId == null || signal.planId == plan.id)
            }
            else -> true
        }
    }

private fun normalizedSystemSymbol(text: String): String? = runCatching { symbol(text.trim()) }.getOrNull()

internal fun systemSubmission(
    editor: SystemEditor,
    draft: SystemDraft,
    state: TradingSystemUiState,
    id: String,
): String {
    val mode = state.mode
    fun text(field: String) = draft.value(field).trim()
    fun required(field: String, label: String) = text(field).also { require(it.isNotEmpty()) { "请填写$label。" } }
    fun time(field: String, label: String) = requireNotNull(parseJournalTime(text(field))) {
        "$label 请使用北京时间，格式 YYYY-MM-DD HH:mm:ss。"
    }
    fun checked(field: String) = text(field) == "true"
    fun plan(required: Boolean = true): JournalPlan? {
        if (!required && text("plan").isEmpty()) return null
        return requireNotNull(eligibleSystemPlans(editor, state, draft).firstOrNull { it.id.toString() == text("plan") }) {
            "请选择该模式下符合条件的交易计划。"
        }
    }
    fun boundPlan(): JournalPlan = checkNotNull(plan()).also {
        require(!draft.ledgerConflict && draft.ledgerVersion == it.ledgerVersion) { "请先核对并确认当前成交版本。" }
    }

    return when (editor) {
        SystemEditor.RESEARCH -> ServerApi.encodeJournalRequest(ResearchInput(
            id, mode, symbol(text("symbol")), required("name", "公司名称"), required("business", "主营业务"),
            required("why", "观察理由"), required("counter", "反证"), required("invalidation", "失效条件"),
            link(text("source"), true), time("at", "来源时间"), required("sourceKind", "来源分类"),
            required("discovery", "发现渠道"), required("entry", "预定入场条件"), required("within", "是否符合计划"),
            required("action", "观察行动"), text("sector"), themes(text("themes")), plan(false)?.id,
        ))
        SystemEditor.DECISION -> {
            val p = boundPlan()
            val adherence = required("adherence", "执行依据类别")
            if (adherence == "EVIDENCE_CHANGE") required("evidence", "新证据")
            ServerApi.encodeJournalRequest(HoldingDecisionInput(
                id, mode, p.id, p.ledgerVersion, required("thesis", "原判断状态"), text("evidence"),
                link(text("source"), adherence == "EVIDENCE_CHANGE"), required("invalid", "失效条件状态"),
                required("reenter", "现在是否愿意建仓"), required("decision", "持仓决定"), adherence, required("reason", "决定理由"),
            ))
        }
        SystemEditor.ORDER -> {
            val p = boundPlan()
            val ids = text("fills").split(',').mapNotNull(String::toLongOrNull)
            require(ids.isNotEmpty() && ids.all { id -> p.fills.any { it.id == id && it.voidedAt == null } }) {
                "请至少选择一笔仍有效的成交。"
            }
            ServerApi.encodeJournalRequest(OrderContextInput(
                id, mode, p.id, p.ledgerVersion, ids, required("order", "委托归组编号"),
                required("kind", "委托分类"), required("origin", "是否计划内"), required("reason", "分类或更正原因"),
            ))
        }
        SystemEditor.PORTFOLIO -> {
            require(checked("confirmed")) { "请核对并确认这是完整账户快照。" }
            val positions = systemCsv(text("rows"), riskCsvHeader).map(::parsePosition)
            val buys = systemCsv(text("buy"), riskCsvHeader).map(::parsePosition)
            require(buys.size <= 1) { "单次快照仅对照一项拟买入。" }
            ServerApi.encodeJournalRequest(PortfolioRiskInput(
                id, mode, time("at", "快照时间"), amount(text("equity"), "账户总权益", true),
                amount(text("cash"), "现金", true), true, positions, buys.singleOrNull(),
            ))
        }
        SystemEditor.RULE -> ServerApi.encodeJournalRequest(SystemRuleInput(
            id, required("version", "规则版本号"), required("title", "规则名称"), required("entry", "入场规则"),
            required("exit", "退出规则"), required("sizing", "仓位规则"), required("cost", "费用与滑点规则"),
            time("at", "验证起始时间"),
        ))
        SystemEditor.SIGNAL -> {
            val status = required("status", "处理状态")
            val linkedPlan = plan(required = status == "TAKEN")
            ServerApi.encodeJournalRequest(SignalInput(
                id, mode, required("rule", "规则版本"), symbol(text("symbol")), time("at", "信号出现时间"),
                required("phase", "信号阶段"), required("regime", "市场环境"), status,
                required("reason", "处理依据"), linkedPlan?.id,
            ))
        }
        SystemEditor.SIGNAL_UPDATE -> {
            val signal = requireNotNull(state.snapshot?.signals?.firstOrNull { it.id.toString() == text("signal") }) {
                "请选择该模式下已登记的信号。"
            }
            val status = required("status", "新状态")
            val linkedPlan = plan(required = status == "TAKEN" && signal.planId == null)
            ServerApi.encodeJournalRequest(SignalUpdateInput(
                id, mode, signal.id, status, required("reason", "状态变化依据"), linkedPlan?.id,
            ))
        }
        SystemEditor.FOLLOWUP -> {
            val p = boundPlan()
            require(checked("sessions")) { "请核对连续共同交易日。" }
            val points = systemCsv(text("rows"), followupCsvHeader).map { (day, stock, benchmark) ->
                FollowupPoint(systemDate(day, "交易日"), amount(stock, "个股收盘"), amount(benchmark, "沪深300收盘"))
            }
            require(points.size == 21 && points.zipWithNext().all { (a, b) -> a.date < b.date }) {
                "请按日期升序填写卖出日及其后连续 20 个共同交易日的收盘。"
            }
            ServerApi.encodeJournalRequest(FixedFollowupInput(
                id, mode, p.id, p.ledgerVersion, link(text("source"), true), checked("basis"), true, points,
            ))
        }
        SystemEditor.LAB -> {
            val maxBars = checkNotNull(state.lab).maxBars
            val bars = systemCsv(text("rows"), labCsvHeader).map(::parseBar)
            val signalDate = systemDate(text("date"), "信号日期")
            require(bars.size in 1..maxBars && bars.zipWithNext().all { (a, b) -> a.date < b.date }) {
                "请提供 1–$maxBars 个按日期升序且无重复的交易日。"
            }
            require(bars.any { it.date == signalDate }) { "日线中须包含信号日。" }
            ServerApi.encodeJournalRequest(LabInput(
                id, required("instrument", "标的"), required("source", "数据来源"), signalDate,
                checked("basis"), checked("sessions"), amount(text("equity"), "账户权益"), amount(text("cash"), "可用现金", true),
                amount(text("budget"), "风险预算"), amount(text("cap"), "仓位金额上限"), amount(text("fee"), "固定费用", true),
                amount(text("slippage"), "滑点", true), bars,
            ))
        }
    }
}
