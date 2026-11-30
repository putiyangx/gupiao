package terminal

import com.example.domain.journal.JournalSnapshot
import com.example.domain.lab.LabSnapshot
import com.example.domain.system.*
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.UUID

private fun se(x: Any?): String = x?.toString().orEmpty().replace("&", "&amp;").replace("<", "&lt;")
    .replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&#39;")
private val systemZone = ZoneId.of("Asia/Shanghai")
private val systemDate = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(systemZone)
private val systemInputDate = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss").withZone(systemZone)
private fun st(x: Long) = systemDate.format(Instant.ofEpochMilli(x))
private fun sm(x: String?) = x?.let { "¥${se(it)}" } ?: "待核实 / 无样本"
private fun sh(name: String, value: Any?, numeric: Boolean = false) = """<input type="hidden" name="$name" value="${se(value)}" ${if(numeric) "data-numeric=\"true\"" else ""}>"""
private fun sf(name: String, label: String, value: String = "", type: String = "text", required: Boolean = true, hint: String = "", codec: String = "") =
    """<label>${se(label)}<input name="$name" type="$type" value="${se(value)}" ${if(required) "required" else ""} ${if(type=="datetime-local") "step=\"1\"" else ""}
        ${if(codec.isNotBlank()) "data-codec=\"$codec\"" else ""}>${if(hint.isNotBlank()) "<small>${se(hint)}</small>" else ""}</label>"""
private fun sx(name: String, label: String, value: String = "", required: Boolean = true, hint: String = "", codec: String = "") =
    """<label class="wide">${se(label)}<textarea name="$name" rows="3" maxlength="200000" ${if(required) "required" else ""} ${if(codec.isNotBlank()) "data-codec=\"$codec\"" else ""}>${se(value)}</textarea><small>${se(hint)}</small></label>"""
private fun ss(name: String, label: String, options: List<Pair<String,String>>, numeric: Boolean = false) =
    """<label>${se(label)}<select name="$name" ${if(numeric) "data-numeric=\"true\" data-nullable=\"true\"" else ""}>${options.joinToString(""){ "<option value=\"${se(it.first)}\">${se(it.second)}</option>" }}</select></label>"""
private fun sc(name: String, label: String) = """<label class="check wide"><input type="checkbox" name="$name">${se(label)}</label>"""
private fun sd(title: String, body: String) = "<details class=\"coach-details\"><summary>${se(title)}</summary>$body</details>"
private fun sp(id: String, title: String, body: String) = "<section class=\"panel system-section\" id=\"$id\"><h2>${se(title)}</h2>$body</section>"
private fun sn(text: String) = "<p class=\"coach-note\">${se(text)}</p>"
private fun sr(client: String) = "<span hidden data-recorded-client-id=\"${se(client)}\"></span>"
private fun sform(path: String, mode: String, fields: String, button: String, key: String = "") =
    """<form class="coach-form" data-endpoint="/api/v1/$path" data-idempotent="true" data-draft-mode="$mode" data-draft-key="${se(key)}">
        ${sh("clientId", UUID.randomUUID())}$fields<div class="wide"><button class="primary" type="submit">${se(button)}</button></div></form>"""
private fun stable(heads: List<String>, rows: List<List<String>>, empty: String = "还没有记录。") = if(rows.isEmpty()) "<p class=\"empty\">${se(empty)}</p>" else
    "<div class=\"scroll\"><table><thead><tr>${heads.joinToString(""){ "<th>${se(it)}</th>" }}</tr></thead><tbody>${rows.joinToString(""){ row -> "<tr>${row.joinToString(""){ "<td>$it</td>" }}</tr>" }}</tbody></table></div>"
private val yesNo = listOf("UNKNOWN" to "还不能判断", "YES" to "是", "NO" to "否")
private val signalStatuses = listOf("PENDING" to "等待决定", "TAKEN" to "已采用（关联计划）", "SKIPPED" to "主动跳过", "UNFILLED" to "未成交")
private val labelMap = mapOf(
    "PAPER" to "模拟练习", "LIVE" to "实盘记录", "PUBLISHED" to "已发布", "SCHEDULED" to "预约发布", "RUMOR" to "传闻待核实",
    "WATCHLIST" to "原自选", "ANNOUNCEMENT" to "公告", "GAINERS" to "涨幅榜", "RECOMMENDATION" to "他人推荐", "OTHER" to "其他",
    "OBSERVE" to "继续观察", "PLAN" to "准备计划", "PASS" to "放弃", "YES" to "是", "NO" to "否", "UNKNOWN" to "待核实",
    "KEEP" to "维持", "REDUCE" to "考虑减仓", "EXIT" to "考虑退出", "REASSESS" to "重新研究",
    "FOLLOW" to "依原计划", "EVIDENCE_CHANGE" to "有新证据的调整", "UNEXPLAINED" to "尚无充分依据的偏离",
    "DEVELOPMENT" to "开发样本", "VALIDATION" to "验证样本", "UP" to "上涨环境", "DOWN" to "下跌环境", "RANGE" to "震荡环境",
    "TAKEN" to "已采用", "SKIPPED" to "主动跳过", "UNFILLED" to "未成交", "PENDING" to "等待决定",
    "PLANNED" to "待执行", "OPEN" to "持仓中", "CLOSED" to "已清仓", "CANCELLED" to "已取消",
    "BASELINE" to "基线：固定止损 / 2R", "ATR_STOP" to "ATR 波动止损", "STRUCTURE_STOP" to "结构止损",
    "SPLIT_ENTRY" to "分批买入", "TRAILING_EXIT" to "移动退出", "NO_ENTRY" to "没有买入", "AMBIGUOUS" to "日线无法判断先后",
    "SIGNAL" to "入场信号", "BUY" to "模拟买入", "SELL" to "模拟卖出", "STOP" to "止损触发", "TARGET" to "目标触发",
    "TRAIL" to "移动退出触发", "MA_EXIT" to "均线退出触发", "ADD_SIGNAL" to "第二次入场信号", "SKIP" to "跳过",
    "TRAIL_RAISED" to "上移止损", "EXIT_PENDING" to "等待可卖出时点", "ADD_PENDING" to "等待第二次入场",
)
private fun sl(key: String) = se(labelMap[key] ?: key)

internal fun tradingSystemPage(s: TradingSystemSnapshot, journal: JournalSnapshot, lab: LabSnapshot?): String {
    val mode = s.mode
    val planOptions = listOf("" to "暂不关联") + journal.plans.map { it.id.toString() to "#${it.id} ${it.input.name} · ${it.input.method}" }
    val intro = """<section class="coach-intro"><p class="eyebrow">我的交易系统 · 研究 → 执行 → 检验</p><h2>让每一次决定都有依据。</h2>
        <p>先留下当时的信息，再核对实际执行，逐步检验规则。没有机会时可以只观察。</p>
        <div class="mode-switch"><a class="mode-pill" href="/admin?tab=system&amp;mode=PAPER" ${if(mode=="PAPER") "aria-current=\"page\"" else ""}>模拟练习</a>
        <a class="mode-pill" href="/admin?tab=system&amp;mode=LIVE" ${if(mode=="LIVE") "aria-current=\"page\"" else ""}>实盘记录</a></div>
        <p>当前：<strong>${sl(mode)}</strong>。<a href="/admin?tab=coach&amp;mode=$mode">打开原计划与成交账本</a></p>
        <div class="system-links"><a href="#research">研究与观察</a><a href="#process">持仓与复盘</a><a href="#portfolio">组合风险</a><a href="#validation">规则验证</a>${if(mode=="PAPER") "<a href=\"#lab\">对照实验</a>" else ""}</div></section>"""
    val researchForm = sform("system/research", mode, sh("mode",mode)+
        sf("symbol","证券代码")+sf("name","股票名称")+sx("business","公司主要做什么？")+
        sx("whyNow","现在为什么值得观察？")+sx("counterEvidence","有哪些不支持这次判断的证据或疑问？")+
        sx("invalidation","出现什么情况，判断就不再成立？")+
        sf("sourceUrl","依据原文链接",type="url",hint="公告、财报或预约发布页面；这里只保存来源，不自动证明其真实性。")+
        sf("sourceAt","来源发布时间 / 预约时间（北京时间）",type="datetime-local")+
        ss("sourceKind","信息状态",listOf("PUBLISHED" to "已经发布", "SCHEDULED" to "预约发布（尚未发生）", "RUMOR" to "传闻（尚未证实）"))+
        ss("discovery","我从哪里发现它？",listOf("WATCHLIST" to "原自选", "ANNOUNCEMENT" to "公告", "GAINERS" to "涨幅榜", "RECOMMENDATION" to "他人推荐", "OTHER" to "其他"))+
        sx("entryCondition","符合哪一条事先写下的入场条件？")+ss("withinPlan","仍在允许的买入条件 / 区间内？",yesNo)+
        ss("action","这次决定",listOf("OBSERVE" to "保存到观察清单", "PLAN" to "记录准备计划的理由", "PASS" to "记录放弃原因"))+
        sf("sector","主行业（可留空待核实）",required=false)+sf("themes","关联主题（逗号分隔，可留空）",required=false,codec="tokens")+
        ss("planId","关联已保存的计划（可不选）",planOptions,true)+
        "<p class=\"coach-note wide plan-range-note\">若不在原计划条件内，先记录原因或继续观察。趋势突破本身可以是计划内信号；涨幅不是违规判断。这里不会替你新建交易计划。</p>", "保存研究与观察决定")
    val researchRows = s.research.map { r -> val p=r.input
        listOf(sr(p.clientId)+"<strong>${se(p.name)}</strong><small>${se(p.symbol)} · ${sl(p.action)}</small>",
            "${sl(p.discovery)} / ${sl(p.withinPlan)}<small>${se(p.entryCondition)}</small>",
            "<strong>${se(p.whyNow)}</strong><small>反证：${se(p.counterEvidence)}</small><small>失效条件：${se(p.invalidation)}</small>"+
                sd("原始业务与依据", "<p>${se(p.business)}</p><p>${se(p.sector)} · ${se(p.themes.joinToString("、"))}</p>"),
            "${sl(p.sourceKind)}<small>${st(p.sourceAt)}</small><a href=\"${se(p.sourceUrl)}\" target=\"_blank\" rel=\"noopener noreferrer\">查看原文</a><small>登记 ${st(r.recordedAt)}</small>")
    }
    val research = sp("research","1 · 研究与观察清单",sn("每次新增保留当时的判断。预约和传闻不当成已经发生的事实；准备计划不代表通过初始规则检查。")+
        sd("新增研究卡 / 观察决定",researchForm)+stable(listOf("对象 / 决定","发现渠道 / 在计划内？","理由与反证","来源与时间"),researchRows))
    return "<div id=\"journal-root\" data-mode=\"$mode\"><div id=\"system-root\">"+intro+research+
        systemProcess(s,journal)+systemFrequency(s)+systemPortfolio(s)+systemValidation(s,planOptions)+
        (if(lab!=null && mode=="PAPER") systemLab(lab) else "")+"</div></div>"
}

private fun systemProcess(s: TradingSystemSnapshot, journal: JournalSnapshot): String {
    val cards = journal.plans.joinToString("") { p ->
        val plan=p.input
        val decisions = s.decisions.filter { it.input.planId==p.id }
        val history = decisions.joinToString("") { d -> val x=d.input
            sr(x.clientId)+"<article class=\"system-record\"><strong>${st(d.recordedAt)} · ${sl(x.decision)}</strong><p>${sl(x.adherence)} · ${se(x.reason)}</p>"+
                "<p>逻辑仍成立：${sl(x.thesisValid)}；失效条件已触发：${sl(x.invalidationTriggered)}；现在还会买：${sl(x.wouldEnterNow)}</p>"+
                "<p>${se(x.newEvidence)}</p>"+(if(x.sourceUrl.isNotBlank()) "<a href=\"${se(x.sourceUrl)}\" target=\"_blank\" rel=\"noopener noreferrer\">新增依据</a>" else "")+
                "<small>当时成交版本 ${x.ledgerVersion}${if(x.ledgerVersion!=p.ledgerVersion) "，账本后来已更新" else ""}</small></article>"
        }
        val link=sh("mode",s.mode)+sh("planId",p.id,true)+sh("ledgerVersion",p.ledgerVersion,true)
        val decisionForm = if(p.status in listOf("OPEN","PLANNED")) sd("追加一次持仓 / 计划检查",sform("system/decisions",s.mode,link+
            ss("thesisValid","原买入逻辑仍然成立吗？",yesNo)+ss("invalidationTriggered","原退出 / 失效条件已触发吗？",yesNo)+
            ss("wouldEnterNow","按现在已知的信息，还会建立这笔仓位吗？",yesNo)+
            ss("decision","检查后的决定",listOf("KEEP" to "维持原计划", "REDUCE" to "考虑减仓", "EXIT" to "考虑退出", "REASSESS" to "重新研究"))+
            ss("adherence","与原计划的关系",listOf("FOLLOW" to "按原计划", "EVIDENCE_CHANGE" to "新证据支持调整", "UNEXPLAINED" to "暂缺充分依据的偏离"))+
            sx("newEvidence","新出现的可核实信息（没有可留空）",required=false)+sf("sourceUrl","新增依据原文链接（有证据调整时必填）",type="url",required=false)+
            sx("reason","为何做出这个决定？")+sn("原计划不被改写；这里的决定不执行买卖，也不覆盖初始规则的禁止加仓或退出条件。"),"追加检查记录","decision-${p.id}")) else ""
        val fills = p.fills.filter { it.voidedAt==null }
        val orderForm = if(fills.isNotEmpty()) sd("给真实成交归组：同一委托只数一次", stable(listOf("成交编号","时间 / 方向","数量 / 费用"),fills.map {
            listOf("#${it.id}","${st(it.input.executedAt)} · ${if(it.input.side=="BUY") "买入" else "卖出"}","${it.input.quantity} 股 / ${sm(it.effectiveFees)}")
        })+sform("system/orders",s.mode,link+
            sf("fillIds","属于同一委托的成交编号（逗号分隔）",codec="ids")+sf("orderKey","委托标识",hint="同一计划下同一笔委托的分次成交使用同一标识。不同买卖委托分别命名。")+
            ss("kind","交易目的",listOf("ENTRY" to "新开仓", "ADD" to "加仓", "EXIT" to "退出", "REBALANCE" to "再平衡"))+
            ss("origin","是否事先计划",listOf("PLANNED" to "计划内", "SPONTANEOUS" to "临时决定"))+sx("reason","分类或更正的依据"),"保存委托归组","order-${p.id}")) else ""
        val followups=s.followups.filter { it.input.planId==p.id }
        val result = if(p.status=="CLOSED" && p.review!=null) {
            val observationTable=stable(listOf("固定窗口","个股价格变化","沪深300变化","相对变化 / 说明"),followups.map { f ->
                listOf(sr(f.input.clientId)+"${se(f.input.points.firstOrNull()?.date)} → ${se(f.input.points.lastOrNull()?.date)}<small>${st(f.recordedAt)} · 成交版本 ${f.input.ledgerVersion}</small>",
                    f.stockReturnPct?.let{ "${se(it)}%" } ?: "待核实",f.benchmarkReturnPct?.let{"${se(it)}%"} ?: "待核实",
                    "${f.excessPct?.let{"${se(it)}个百分点"} ?: "待核实"}<small>${se(f.note)}</small>")
            })
            sd("过程复盘已保存：查看净结果与固定窗口观察", "<p>本笔净结果：${sm(p.netPnl)}。遵守计划不等于这套策略有效。</p>"+observationTable+
                sd("补充卖出后第20个交易日的观察",sform("system/followups",s.mode,link+
                    sf("sourceUrl","历史行情来源链接",type="url")+
                    sx("points","固定窗口收盘数据（21行）",hint="每行：日期,个股收盘价,沪深300收盘价。第1行是最后卖出日，后面恰好20个连续共同交易日。只用同一价格基础，不录最高价。",codec="followup")+
                    sc("samePriceBasisConfirmed","已核对个股和基准的价格基础；分红送转等影响已核对。未勾选则保留待核实，不计算回报。")+
                    sc("consecutiveSessionsConfirmed","已对照交易所日历和行情核对：没有漏掉共同交易日。"),"保存固定窗口观察","followup-${p.id}")))
        } else if(p.status=="CLOSED") sn("先在交易教练完成本次过程复盘，再展开净结果和固定窗口观察。成交或费用更正后需要重新核对。") else ""
        sd("#${p.id} ${plan.name} · ${labelMap[p.status] ?: p.status}","<p><strong>原买入依据：</strong>${se(plan.rationale)}</p><p><strong>原失效条件：</strong>${se(plan.invalidation)}</p><p>${se(plan.evidence)}</p>"+
            "<p>规则：${se(plan.method)} · 原计划 ${plan.plannedShares} 股 / 买价 ${sm(plan.entryPrice)} / 止损 ${sm(plan.stopPrice)}</p>"+
            history+decisionForm+orderForm+result+"<p><a href=\"/admin?tab=coach&amp;mode=${s.mode}\">在交易教练记录成交或完成过程复盘</a></p>")
    }
    return sp("process","2 · 持仓检查与过程复盘",sn("先读当时的理由和历次决定，再查看结果。改变判断需要留下新证据；不能用事后涨跌代替当时的决策质量。")+
        if(cards.isEmpty()) "<p class=\"empty\">先建立一份计划，持仓检查与复盘入口会出现在这里。</p>" else cards)
}

private fun systemFrequency(s: TradingSystemSnapshot): String {
    val f=s.frequency
    val from=f.from?.let { DateTimeFormatter.ISO_LOCAL_DATE.withZone(systemZone).format(Instant.ofEpochMilli(it)) }.orEmpty()
    val to=f.to?.let { DateTimeFormatter.ISO_LOCAL_DATE.withZone(systemZone).format(Instant.ofEpochMilli(it)) }.orEmpty()
    val filter="""<form method="get" class="fields">${sh("tab","system")}${sh("mode",s.mode)}${sf("from","起始日期（含）",from,"date",false)}${sf("to","截止日期（不含）",to,"date",false)}<button type="submit">按时间查看</button></form>"""
    val markers=s.orderContexts.joinToString("") { sr(it.input.clientId) }
    return sp("frequency","3 · 交易频率与实际成本",filter+markers+
        "<div class=\"stats coach-stats\"><div><span>已归组委托</span><strong>${f.orderCount}</strong></div><div><span>实际有效成交</span><strong>${f.activeFillCount}</strong></div>"+
        "<div><span>已知费用合计</span><strong class=\"compact-number\">${sm(f.knownFees)}</strong></div><div><span>费用未知成交</span><strong>${f.unknownFeeCount}</strong></div></div>"+
        "<p>新开仓 ${f.entryCount} · 加仓 ${f.addCount} · 退出 ${f.exitCount} · 再平衡 ${f.rebalanceCount}</p>"+
        "<p>计划内 ${f.plannedCount} · 临时决定 ${f.spontaneousCount} · 尚未归组的成交 ${f.unclassifiedFillCount} 笔</p><p>区间成交金额：${sm(f.tradedValue)}</p>"+
        sn("委托计数只包含区间内有成交的已归组委托；费用和金额按区间内成交计算。未知费用不填0，同一委托分次成交不算多次冲动交易；交易少也不自动获得更高纪律评分。"))
}

private const val positionHelp="每行：代码,名称,主行业,主题（用/分隔）,股数,现价,止损参考价（未知留空）,费用缓冲,关联计划编号（可空）。现价需要你核对；同一证券只填一行，不再叠加原持仓页面的数据。"
private fun systemPortfolio(s: TradingSystemSnapshot): String {
    val form=sform("system/portfolios",s.mode,sh("mode",s.mode)+sf("asOf","快照时间（北京时间）",systemInputDate.format(Instant.now()),"datetime-local")+
        sf("equity","完整账户净值（元）")+sf("cash","可用现金（元）")+
        sx("positions","账户全部持仓（空仓可留空）",required=false,hint=positionHelp,codec="positions")+
        sx("proposedBuy","想观察的买入方案（可空；最多一行）",required=false,hint=positionHelp,codec="position")+
        sc("fullAccountConfirmed","已核对这是当前模式的完整账户快照，净值 = 现金 + 全部持仓市值；没有重复记录。"),"保存买入前后风险快照")
    fun view(v: RiskView,title:String):String = "<h4>${se(title)}</h4><p>净值 ${sm(v.equity)} · 现金 ${sm(v.cash)} · 持仓 ${sm(v.invested)}</p>"+
        stable(listOf("主行业","市值","占净值"),v.sectors.map { listOf(se(it.label),sm(it.value),"${se(it.equityPct)}%") })+
        stable(listOf("关联主题（可重叠）","市值","占净值"),v.themes.map { listOf(se(it.label),sm(it.value),"${se(it.equityPct)}%") },"没有已标记主题。")+
        "<p>可计算的止损估计合计：${sm(v.knownStopRisk)} · 风险未知 ${v.unknownRiskCount} 项 · 未关联计划 ${v.unplannedCount} 项</p>"
    fun positions(rows:List<RiskPositionInput>) = stable(listOf("证券 / 行业","股数 / 现价","止损 / 费用缓冲","关联计划 / 主题"),rows.map { x -> listOf(
        "${se(x.name)}<small>${se(x.symbol)} · ${se(x.sector.ifBlank{"未分类"})}</small>","${x.shares} 股 / ${sm(x.price)}",
        "${x.stopPrice?.let{sm(it)} ?: "<strong>止损风险未知</strong>"}<small>缓冲 ${sm(x.feesBuffer)}</small>",
        "${x.planId?.let{"计划 #$it"} ?: "<strong>未关联计划</strong>"}<small>${se(x.themes.joinToString("、"))}</small>") })
    val history=s.portfolios.joinToString("") { r -> sr(r.input.clientId)+sd("${st(r.input.asOf)} 的风险快照",view(r.before,"当前组合")+
        "<h4>这份快照包含的全部持仓</h4>"+positions(r.input.positions)+
        (r.input.proposedBuy?.let{"<h4>拟买入方案</h4>"+positions(listOf(it))} ?: "")+
        (r.after?.let{view(it,"执行拟买入后（按所填价格与费用）")} ?: "")+r.notes.joinToString(""){sn(it)}) }
    return sp("portfolio","4 · 组合行业与主题风险",sn("看的是你输入并核对的完整账户快照。主题可能重叠，百分比不能相加。止损估计不保证最大亏损，未知和没有计划的仓位会明确列出。")+
        sd("录入完整账户，比较买入前后",form)+history)
}

private fun systemValidation(s: TradingSystemSnapshot, planOptions: List<Pair<String,String>>):String {
    val ruleForm=sform("system/rules",s.mode,sf("version","规则唯一版本名",hint="例如 my-trend-v0.2；保存后不能覆盖，改规则请用新版本。")+
        sf("title","规则名称")+sx("entryRule","选股与入场规则")+sx("exitRule","退出规则")+sx("sizingRule","仓位和分批规则")+sx("costRule","费用、滑点与未成交处理")+
        sf("validationStart","预先确定的验证开始时间（北京时间）",systemInputDate.format(Instant.now()),"datetime-local")+sh("benchmark","sh000300"),"冻结这个规则版本")
    val rules=s.rules.joinToString("") { r -> val x=r.input
        sr(x.clientId)+sd("${x.version} · ${x.title}","<p>入场：${se(x.entryRule)}</p><p>退出：${se(x.exitRule)}</p><p>仓位：${se(x.sizingRule)}</p><p>成本：${se(x.costRule)}</p>"+
            "<p>登记 ${st(r.recordedAt)} · 验证开始 ${st(x.validationStart)} · 固定卖出后观察基准：沪深300</p>")
    }
    val signalForm=if(s.rules.isEmpty()) sn("先登记一个规则版本，再记录它产生的全部候选信号，包括最终没有买的。原 v0.1 定义可按现有规则说明登记，不把过去样本倒填成新版本的前向验证。") else sform("system/signals",s.mode,sh("mode",s.mode)+
        ss("ruleVersion","所属冻结规则",s.rules.map { it.input.version to it.input.version })+sf("symbol","证券代码")+
        sf("signalAt","信号实际观察时间（北京时间）",systemInputDate.format(Instant.now()),"datetime-local")+
        ss("phase","样本阶段",listOf("DEVELOPMENT" to "开发 / 历史研究", "VALIDATION" to "预先冻结后的验证"))+
        ss("regime","当时市场环境",listOf("UNKNOWN" to "尚未判断", "UP" to "上涨", "DOWN" to "下跌", "RANGE" to "震荡"))+
        ss("status","当前决定",signalStatuses)+ss("planId","采用后关联的计划",planOptions,true)+sx("reason","采用、跳过或未成交的原因"),"登记这个信号")
    val signals=s.signals.map { r -> val x=r.input
        val update=sform("system/signal-updates",s.mode,sh("mode",s.mode)+sh("signalId",r.id,true)+ss("status","更新决定",signalStatuses)+
            ss("planId","关联的计划",planOptions,true)+sx("reason","状态变化原因"),"追加状态变化","signal-${r.id}")
        listOf(sr(x.clientId)+r.updates.joinToString(""){sr(it.input.clientId)}+"${se(x.symbol)}<small>${se(x.ruleVersion)} · ${st(x.signalAt)}</small>",
            "${sl(x.phase)} / ${sl(x.regime)}${if(r.retrospective) "<small>信号登记或首次关联计划晚于首笔成交：事后登记</small>" else ""}",
            "${sl(r.status)}${if(r.status!=(r.updates.lastOrNull()?.input?.status ?: x.status)) "<small>已按账本实际成交更新显示；原登记状态保留在历史中。</small>" else ""}<small>${se(r.updates.lastOrNull()?.input?.reason ?: x.reason)}</small>"+sd("追加状态 / 查看历史","<p>原登记：${sl(x.status)} · ${se(x.reason)}</p>"+r.updates.joinToString(""){ "<p>${st(it.recordedAt)} · ${sl(it.input.status)} · ${se(it.input.reason)}</p>" }+update))
    }
    val metrics=s.validation.map { v -> listOf("${se(v.version)}<small>${sl(v.phase)} / ${sl(v.regime)}</small>",
        "登记 ${v.signalCount}<small>采用 ${v.takenCount} / 跳过 ${v.skippedCount} / 未成交 ${v.unfilledCount} / 待定 ${v.pendingCount}</small>",
        "已清仓 ${v.closedCount} / 可计算 ${v.netSampleCount}<small>待过程复盘 ${v.pendingReviewCount} / 费用未知 ${v.missingFeesCount} / 排除 ${v.excludedCount} / 事后登记 ${v.retrospectiveCount}</small>",
        "平均 ${sm(v.averageNetPnl)}<small>盈利样本 ${v.winCount}，均值 ${sm(v.averageWin)}</small><small>亏损样本 ${v.lossCount}，均值 ${sm(v.averageLoss)}</small>",
        "${v.benchmarkSampleCount} 个固定卖出后观察<small>相对基准：${v.averagePostExitExcessPct?.let{"${se(it)}个百分点"} ?: "暂无样本"}</small><small>${se(v.note)}</small>") }
    return sp("validation","5 · 规则版本与验证看板",sn("按事先冻结的版本记录信号。登记集合不等于全市场，漏记会造成选择偏差。开发与验证分开；本页不把几次盈利判定为有效，也不从清仓记录推算账户最大回撤。")+
        sd("登记不可覆盖的新规则版本",ruleForm)+rules+sd("登记信号（包括跳过与未成交）",signalForm)+
        stable(listOf("信号","阶段 / 环境","当前状态"),signals)+
        stable(listOf("规则 / 分组","全部登记信号","样本覆盖","净结果（元）","固定窗口对照"),metrics)+
        sn("固定窗口对照只描述卖出后20个共同交易日的个股与沪深300价格变化，不是策略超额收益；同样遵守计划仍可能得到负期望。"))
}

private fun systemLab(lab: LabSnapshot):String {
    val form=sform("lab/run","PAPER",sf("instrument","证券代码 / 数据集标识",hint="合成练习填写 SYNTHETIC；真实历史填对应代码。")+sf("source","数据来源与范围说明")+
        sf("signalDate","入场信号日期",type="date")+sf("equity","模拟账户净值（元）")+sf("cash","模拟可用现金（元）")+
        sf("riskBudget","这笔交易合计风险预算（元）")+sf("maxPositionValue","这笔持仓金额上限（元）")+
        sf("feePerOrder","每次委托的全部费用假设（元）",hint="统一假设，不是自动套用券商费率；明确无费用才填0。")+
        sf("slippageBps","滑点假设（基点，1基点=0.01%）")+
        sx("bars","历史日线 / 假设路径 CSV",hint="每行：日期,开盘,最高,最低,收盘,成交量,有交易(1/0),开盘允许买入(1/0),开盘允许卖出(1/0)。按日期升序，最多500行；需要信号前足够历史。停牌可填全0行情与三个0；成交许可必须核对开盘时点，日内后来打开涨跌停不代表开盘可成交。",codec="bars")+
        sc("rawPricesConfirmed","已核对整个窗口使用一致的未复权价格基础，没有分红送转等改变每股价格。")+
        sc("sessionsConfirmed","已核对数据行是连续交易日；合成示例只代表假设的交易日序列。")+
        "<div class=\"wide\"><button type=\"button\" class=\"quiet\" data-lab-example>填入合成教学示例</button><p class=\"coach-note\">示例不对应真实股票或真实收益。导入自己的历史时，同时核对停牌、涨跌停及可成交状态。</p></div>","保存并运行五组对照")
    val runs=lab.recentRuns.joinToString("") { run ->
        val rows=run.results.map { r -> listOf(sl(r.variant.name),"${sl(r.status.name)}<small>${se(r.reason)}</small>",
            "${r.sharesBought} / ${r.sharesSold} / ${r.sharesOpen}","止损 ${sm(r.initialStop)}<small>目标 ${if(r.variant.name=="TRAILING_EXIT") "随有利走势上移，无固定目标价" else sm(r.initialTarget)}</small><small>计划风险 ${sm(r.plannedRisk)}</small>",
            "费用及滑点成本 ${sm(r.costs)}<small>已实现 ${sm(r.realizedPnl)}</small><small>未实现 ${sm(r.unrealizedPnl)}</small>${r.markDate?.let{"<small>估值日 ${se(it)} / 收盘 ${sm(r.markPrice)}</small>"} ?: ""}",
            sd("逐日发生了什么？",r.events.joinToString(""){ "<p><strong>${se(it.date)} · ${sl(it.type)}</strong> ${se(it.reason)}${it.shares?.let{n->" · $n 股"} ?: ""}${it.price?.let{v->" · ¥${se(v)}"} ?: ""}</p>" })) }
        sr(run.input.clientId)+sd("${st(run.createdAt)} · ${run.input.instrument} · ${run.input.signalDate}","<p>来源：${se(run.input.source)}</p><p>引擎：${se(run.rulesVersion)} · 数据摘要：<code>${se(run.datasetHash)}</code></p>"+
            stable(listOf("对照方案","状态","买 / 卖 / 剩余股数","原始条件","成本与结果","执行路径"),rows))
    }
    val p=lab.parameters
    return sp("lab","6 · 模拟对照实验：一次只改一个条件",sn("共用同一信号、资金和总风险预算，对照固定止损、ATR/结构止损、分批买入、移动退出。这里重放一条输入的价格路径，不是自动选股或全市场回测。")+
        sd("查看每组固定参数与执行假设",stable(listOf("项目","本版本假设"),listOf(
            listOf("共同条件","买入上界为信号收盘价 +${se(p.entryPremiumPct)}%；买入整手 ${p.lotSize} 股；均线退出 ${p.maPeriod} 日"),
            listOf("基线","固定止损 ${se(p.fixedStopPct)}%，目标为 ${se(p.targetR)}R"),
            listOf("波动 / 结构止损","信号前 ${p.atrPeriod} 期 ATR × ${se(p.atrMultiplier)}；结构使用此前 ${p.structureLookback} 日低点"),
            listOf("分批买入","首次 ${se(p.firstEntryPct)}%；达到 ${se(p.addTriggerR)}R 后观察第二次入场，${p.addExpirySessions} 个交易日后取消未完成部分"),
            listOf("移动退出","回撤幅度 ${se(p.trailPct)}%，保留初始止损，只能上移，无固定2R退出"),
            listOf("版本与范围","${se(lab.rulesVersion)}；最多 ${lab.maxBars} 根日线；停止/目标触发后尝试下一可成交日开盘，不能保证实盘成交"))))+
        sn("移动退出取消固定2R目标，止损只能向有利方向移动。分批买入两次合计共享预算。跳空、T+1、整手、费用与不可成交可能使结果不同于理论价；日线无法判断的先后顺序保留不确定。")+
        sd("导入路径，运行并保留实验",form)+runs)
}
