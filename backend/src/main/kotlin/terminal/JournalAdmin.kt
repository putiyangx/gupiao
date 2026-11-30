package terminal

import com.example.domain.journal.*
import com.example.data.local.WatchlistEntity
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.UUID

private fun je(value: Any?): String = value?.toString().orEmpty()
    .replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
    .replace("\"", "&quot;").replace("'", "&#39;")
private val journalZone = ZoneId.of("Asia/Shanghai")
private val journalTime = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(journalZone)
private val journalInputTime = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss").withZone(journalZone)
private fun jt(ms: Long) = journalTime.format(Instant.ofEpochMilli(ms))
private fun yen(value: String?) = value?.let { "¥${je(it)}" } ?: "暂无样本"
private fun jhidden(name: String, value: Any?) = """<input type="hidden" name="$name" value="${je(value)}">"""
private fun jfield(name: String, label: String, value: String = "", type: String = "text",
                   required: Boolean = true, nullable: Boolean = false, hint: String = "", decimal: Boolean = false): String =
    """<label>${je(label)}<input name="$name" type="$type" value="${je(value)}"
        ${if (required) "required" else ""} ${if (nullable) "data-nullable=\"true\"" else ""}
        ${if (decimal) "inputmode=\"decimal\"" else ""} ${if (type == "datetime-local") "step=\"1\"" else ""}
        ${if (type == "number") "step=\"1\" min=\"1\" max=\"100000000\"" else ""}>
        ${if (hint.isNotBlank()) "<small>${je(hint)}</small>" else ""}</label>"""
private fun jtext(name: String, label: String, value: String = "", required: Boolean = true, hint: String = "") =
    """<label class="wide">${je(label)}<textarea name="$name" rows="2" maxlength="2000" ${if (required) "required" else ""}>${je(value)}</textarea>
        ${if (hint.isNotBlank()) "<small>${je(hint)}</small>" else ""}</label>"""
private fun jform(endpoint: String, fields: String, button: String, idempotent: Boolean = false) =
    """<form class="coach-form" data-endpoint="$endpoint" data-method="POST" ${if (idempotent) "data-idempotent=\"true\"" else ""}>
        ${if (idempotent) jhidden("clientId", UUID.randomUUID()) else ""}$fields
        <div class="wide"><button class="primary" type="submit">${je(button)}</button></div></form>"""
private fun jpanel(title: String, body: String) = """<section class="panel"><h2>${je(title)}</h2>$body</section>"""
private fun jdetails(label: String, body: String) = """<details class="coach-details"><summary>${je(label)}</summary>$body</details>"""
private val journalStatuses = mapOf("PLANNED" to "待执行", "OPEN" to "进行中", "CLOSED" to "已清仓", "CANCELLED" to "已取消")
private val adherenceLabels = linkedMapOf("YES" to "是，按计划执行", "PARTLY" to "部分按计划", "NO" to "没有按计划", "UNSURE" to "还不能判断")

internal fun journalPage(snapshot: JournalSnapshot, watchlist: List<WatchlistEntity> = emptyList()): String {
    val mode = snapshot.mode
    val modeName = if (mode == "LIVE") "实盘记录" else "模拟练习"
    val modeLinks = listOf("PAPER" to "模拟练习", "LIVE" to "实盘记录").joinToString("") { (value, label) ->
        """<a class="mode-pill" href="/admin?tab=coach&amp;mode=$value" ${if (value == mode) "aria-current=\"page\"" else ""}>$label</a>"""
    }
    val heading = """<section class="coach-intro"><p class="eyebrow">我的交易练习与记录</p>
        <h2>先写清楚，再做决定。</h2><p>把买入理由、承担的风险和实际执行留下来。每次复盘只调整一条规则。</p>
        <div class="mode-switch" aria-label="记录模式">$modeLinks</div>
        <p class="coach-note">当前：<strong>$modeName</strong>。两种模式分别统计；这里记录的是交易事实，不会向券商下单。</p>
        <p><a href="/admin?tab=system&amp;mode=$mode">打开交易系统：研究、组合风险、规则验证与对照实验</a></p></section>"""
    val s = snapshot.stats
    val planned = snapshot.plans.count { it.status == "PLANNED" }
    val open = snapshot.plans.count { it.status == "OPEN" }
    val taskStats = listOf("待执行计划" to "$planned", "进行中" to "$open", "等待复盘" to "${s.pendingReviewCount}", "费用待核实" to "${s.missingFeesCount}")
        .joinToString("", "<div class=\"stats coach-stats\">", "</div>") { (label, n) -> "<div><span>$label</span><strong>$n</strong></div>" }
    val planForm = jform("/api/v1/journal/plans", jhidden("mode", mode) +
        jfield("symbol", "证券代码", hint = "六位股票代码，可带 sh / sz / bj 前缀") +
        jfield("name", "股票名称") +
        jfield("method", "这次想验证的做法", hint = "暂时可写“待归类”；规则改变时换一个标签或版本") +
        jfield("plannedShares", "计划买入股数", type = "number") +
        jfield("entryPrice", "计划买入价（元）", decimal = true) +
        jfield("stopPrice", "止损参考价（元）", decimal = true) +
        jfield("riskBudget", "这次最多愿意承担的亏损（元）", decimal = true) +
        jfield("targetPrice", "目标卖价（可不填）", required = false, nullable = true, decimal = true) +
        jtext("rationale", "我为什么想买它？", hint = "写自己的理由，例如观察到了什么变化，而不只写“感觉会涨”。") +
        jtext("invalidation", "出现什么情况，就说明我的判断错了？") +
        jtext("evidence", "依据在哪里？（可不填）", required = false, hint = "可记录公告链接、日期或待核实的问题。") +
        """<p class="coach-note wide">计划风险按（买入价 − 止损参考价）× 股数估算，不能超过你的预算。它没有包含跳空和交易费用，不保证能按止损价退出。
        保存后原计划保持原样；尚未成交的计划可取消重建。</p>""", "保存${modeName}计划", true)
    val newPlan = jpanel("建立一份有依据的计划", jdetails("填写新计划", planForm))
    val list = if (snapshot.plans.isEmpty())
        """<p class="empty">还没有${modeName}记录。从一份计划开始，不必急着交易；没有合适机会时，继续观察也是一种选择。</p>"""
    else snapshot.plans.joinToString("") { journalPlanCard(it) }
    val notes = """<p class="coach-note">这里逐笔记录成交；原“持仓”页仍是手工持仓快照，两处暂不自动同步。
        发生分红送转或记录不完整时，可在对应计划中写明原因并排除统计。</p>"""
    val missingProspectiveReviews = snapshot.plans.count {
        it.status == "CLOSED" && !it.retrospective && it.exclusionReason == null && it.review == null
    }
    return "<div id=\"journal-root\" data-mode=\"$mode\">" + heading + taskStats +
        (if (mode == "PAPER") starterPanel(watchlist) else "") + newPlan +
        jpanel("我的计划与交易", list) + journalStatistics(s, missingProspectiveReviews) + notes + "</div>"
}

private fun journalPlanCard(plan: JournalPlan): String {
    val p = plan.input
    val path = "/api/v1/journal/plans/${plan.id}"
    val status = journalStatuses[plan.status] ?: plan.status
    val badges = "<span class=\"coach-badge\">${je(status)}</span>" +
        (if (plan.retrospective) "<span class=\"coach-badge caution\">事后补录</span>" else "") +
        (if (plan.exclusionReason != null) "<span class=\"coach-badge caution\">已排除统计</span>" else "")
    val header = """<summary class="coach-plan-heading"><span><strong>${je(p.name)}</strong> <small>${je(p.symbol)} · ${je(p.method)}</small></span><span>$badges</span></summary>"""
    val original = """<div class="coach-plan-body"><p class="coach-note">计划建立于 ${jt(plan.createdAt)}（北京时间）。原计划保留，方便与实际执行对照。</p>
        <dl class="coach-facts"><div><dt>计划买价 / 止损参考</dt><dd>¥${je(p.entryPrice)} / ¥${je(p.stopPrice)}</dd></div>
        <div><dt>计划股数 / 剩余股数</dt><dd>${p.plannedShares} / ${plan.remainingShares}</dd></div>
        <div><dt>计划风险 / 风险预算</dt><dd>¥${je(plan.plannedRisk)} / ¥${je(p.riskBudget)}</dd></div>
        <div><dt>目标卖价</dt><dd>${p.targetPrice?.let { "¥${je(it)}" } ?: "未设置"}</dd></div></dl>
        <p><strong>当时为什么买：</strong><span class="user-prose">${je(p.rationale)}</span></p>
        <p><strong>何时说明判断错了：</strong><span class="user-prose">${je(p.invalidation)}</span></p>
        ${if (p.evidence.isNotBlank()) "<p><strong>记录的依据：</strong><span class=\"user-prose\">${je(p.evidence)}</span></p>" else ""}
        ${plan.observations.joinToString("") { "<p class=\"coach-note\">${je(it)}</p>" }}"""
    val active = plan.fills.filter { it.voidedAt == null }
    val fillHistory = if (plan.fills.isEmpty()) "<p class=\"empty\">还未记录成交。</p>" else {
        val rows = plan.fills.joinToString("") { f ->
            val trade = f.input
            val fees = f.effectiveFees?.let { "¥${je(it)}" } ?: "待核实"
            val state = if (f.voidedAt != null) "已撤销：${je(f.voidReason)}" else "有效"
            val audit = f.feeChanges.joinToString("") { change ->
                "<li data-recorded-client-id=\"${je(change.clientId)}\">${jt(change.recordedAt)}：${je(change.previousFees ?: "未知")} → ${je(change.fees ?: "未知")} 元；${je(change.reason)}</li>"
            }
            val feeHistory = if (audit.isBlank()) "" else jdetails("费用修改记录", "<ul>$audit</ul>")
            val correction = if (f.voidedAt == null) {
                val fee = jform("$path/fills/${f.id}/fees",
                    jfield("fees", "核实后的总费用（元）", f.effectiveFees.orEmpty(), required = false, nullable = true, decimal = true,
                        hint = "留空表示仍未知；确认无费用才填 0。") + jtext("reason", "补录或更正原因"), "保存费用修订", true)
                val void = if (active.lastOrNull()?.id == f.id) jdetails("纠正录入：撤销这笔", jform("$path/fills/${f.id}/void",
                    jtext("reason", "撤销原因", hint = "保留原记录；撤销后需要重新复盘。"), "确认撤销最近一笔")) else ""
                jdetails("补录 / 更正费用", fee) + void
            } else ""
            """<tr data-recorded-client-id="${je(trade.clientId)}"><td>${jt(trade.executedAt)}<small>${if (trade.side == "BUY") "买入" else "卖出"}</small></td>
                <td>${trade.quantity} 股<br>¥${je(trade.price)}</td><td>$fees$feeHistory</td>
                <td>$state<small>${je(trade.note)}</small>$correction</td></tr>"""
        }
        """<div class="scroll"><table><thead><tr><th>成交时间（北京时间）</th><th>股数 / 价格</th><th>总费用</th><th>记录 / 更正</th></tr></thead><tbody>$rows</tbody></table></div>"""
    }
    val newFill = if (plan.status in setOf("PLANNED", "OPEN")) {
        val options = if (active.isEmpty()) "<option value=\"BUY\">买入</option>" else
            "<option value=\"BUY\">买入</option><option value=\"SELL\">卖出</option>"
        jdetails("记录一笔${if (p.mode == "LIVE") "实际" else "模拟"}成交", jform("$path/fills",
            "<label>买卖方向<select name=\"side\">$options</select></label>" +
                jfield("executedAt", "成交时间（北京时间，到秒）", journalInputTime.format(Instant.now()), "datetime-local") +
                jfield("quantity", "本笔成交股数", type = "number") +
                jfield("price", "本笔成交价（元）", decimal = true) +
                jfield("fees", "本笔总费用（元）", required = false, nullable = true, decimal = true,
                    hint = "佣金、印花税等实际费用合计；未知留空，确认无费用才填 0。") +
                jtext("note", "成交备注（可不填）", required = false) +
                "<p class=\"coach-note wide\">请按成交先后录入，时间不得晚于现在。历史交易如实补录会标记“事后补录”，不用于评价事前纪律。</p>",
            "保存这笔成交", true))
    } else ""
    val cancel = if (plan.status == "PLANNED") jdetails("暂不执行这个计划", """<button class="quiet" type="button"
        data-action="$path/cancel" data-confirm="取消这个尚未成交的计划？原计划仍会保留。">取消计划并保留记录</button>""") else ""
    val review = if (plan.status == "CLOSED") {
        val r = plan.review?.input
        val outcome = """<p class="coach-result">本次净盈亏：<strong>${yen(plan.netPnl).let { if (plan.netPnl == null) "费用待核实" else it }}</strong>
            ${plan.rMultiple?.let { "<small>相当于 ${je(it)} 份原计划风险（R）；仅描述本次记录。</small>" } ?: ""}</p>"""
        val existing = r?.let { """<p><strong>执行情况：</strong>${je(adherenceLabels[it.followedPlan])}</p>
            <p class="user-prose">${je(it.lesson)}</p><p><strong>下次只改一条：</strong><span class="user-prose">${je(it.nextRule)}</span></p>""" } ?: ""
        val options = adherenceLabels.entries.joinToString("") { (key, label) ->
            "<option value=\"$key\" ${if (key == (r?.followedPlan ?: "UNSURE")) "selected" else ""}>$label</option>"
        }
        existing + (if(r==null) "<p class=\"coach-note\">先依据原计划和当时的信息完成过程复盘，保存后再展开本笔净结果。遵守计划不等于策略已经有效。</p>" else jdetails("查看本次净结果",outcome)) + jdetails(if (r == null) "完成这次复盘" else "更新这次复盘", jform("$path/review",
            jhidden("ledgerVersion", plan.ledgerVersion) +
                "<label class=\"wide\">这次有没有按原计划执行？<select name=\"followedPlan\">$options</select></label>" +
                jtext("lesson", "这次学到了什么？", r?.lesson.orEmpty(), hint = "把结果和执行分开：赚钱也可能没按计划，亏损也可能执行正确。") +
                jtext("nextRule", "下次只调整哪一条？", r?.nextRule.orEmpty()) +
                "<p class=\"coach-note wide\">草稿会保留在当前浏览器标签页的登录会话中。另一端更正成交后，会刷新记录并要求重新核对；退出登录后清除草稿。</p>", "保存复盘"))
    } else ""
    val exclusion = jdetails("特殊情况与统计口径", jform("$path/exclusion",
        jtext("reason", "排除统计的原因", plan.exclusionReason.orEmpty(), required = false,
            hint = "如分红送转、记录不完整。填写原因后排除统计；明确清空原因可恢复纳入。"), "保存统计范围"))
    return """<details class="coach-plan" data-plan-id="${plan.id}" data-plan-status="${plan.status}" data-recorded-client-id="${je(p.clientId)}"
        ${if (plan.status == "OPEN" || (plan.status == "CLOSED" && plan.review == null)) "open" else ""}>
        $header$original<h3>实际留下的记录</h3>$fillHistory$newFill$review$cancel$exclusion</div></details>"""
}

private fun journalStatistics(s: JournalStats, missingProspectiveReviews: Int): String {
    val assessed = s.followedPlanCount + s.partlyFollowedCount + s.notFollowedCount
    val result = """<div class="stats coach-stats"><div><span>净结果有效样本</span><strong>${s.netSampleCount}</strong></div>
        <div><span>净盈亏合计</span><strong class="compact-number">${yen(s.totalNetPnl)}</strong></div>
        <div><span>每次平均净盈亏</span><strong class="compact-number">${yen(s.averageNetPnl)}</strong></div>
        <div><span>盈利次数占比</span><strong>${s.winRatePct?.let { "${je(it)}%" } ?: "—"}</strong></div></div>
        <p>已清仓 ${s.closedCount} 次，其中 ${s.excludedCount} 次已排除统计。未排除记录中，${s.missingFeesCount} 次费用待核实、${s.retrospectiveCount} 次事后补录。</p>
        <p>费用完整样本：盈利 ${s.winCount} 次 / 亏损 ${s.lossCount} 次 / 持平 ${s.breakevenCount} 次。
        金额与胜率只基于这 ${s.netSampleCount} 次已知费用的完整交易，不代表整个账户收益。</p>
        <h3>执行情况单独看</h3><p>事前计划且已有判断的 $assessed 次中，按计划 ${s.followedPlanCount} 次、部分执行 ${s.partlyFollowedCount} 次、未按计划 ${s.notFollowedCount} 次。
        执行率：<strong>${s.disciplineRatePct?.let { "${je(it)}%" } ?: "暂无可判断样本"}</strong>。另有 ${s.unsureReviewCount} 次还不能判断，不进入分母。</p>
        <p>另有 $missingProspectiveReviews 次事前、未排除的清仓交易尚无有效复盘，暂未计入执行率。</p>
        <p class="coach-note">先把记录做完整。现有样本只能描述已经发生的事，尚不能证明某种做法长期有效。</p>"""
    val groups = if (s.methodStats.isEmpty()) "" else {
        val rows = s.methodStats.joinToString("") { "<tr><td>${je(it.method)}</td><td>${it.sampleCount}</td><td>${yen(it.totalNetPnl)}</td><td>${yen(it.averageNetPnl)}</td></tr>" }
        """<h3>按自己填写的做法回看</h3><div class="scroll"><table><thead><tr><th>做法标签</th><th>完整样本</th><th>净结果合计</th><th>平均净结果</th></tr></thead><tbody>$rows</tbody></table></div>
            <p class="coach-note">这里按标签归类，可能包含事后补录；不是已经验证的策略排名。调整规则时使用新的标签或版本。</p>"""
    }
    return jpanel("从自己的记录里学习", result + groups)
}
