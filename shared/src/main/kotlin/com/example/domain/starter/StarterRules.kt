package com.example.domain.starter

import com.example.domain.journal.JournalPlan
import com.example.domain.journal.TradePlanInput
import com.example.domain.model.AShareMarket
import com.example.domain.model.KlineBar
import java.math.BigDecimal
import java.math.RoundingMode.CEILING
import java.math.RoundingMode.DOWN

object StarterRules {
    private const val version = "starter-trend-v0.1"
    private const val title = "主板趋势突破练习 v0.1"
    private const val shortWindow = 20
    private const val longWindow = 60
    private const val minimumBars = 120
    private const val minimumTurnover = 100_000_000L
    private const val lotSize = 100
    private const val maxAgeMillis = 300_000L
    private val buyLimitFactor = BigDecimal("1.01")
    private val stopFactor = BigDecimal("0.95")
    private val targetMultiple = BigDecimal("2")
    private val riskFraction = BigDecimal("0.005")
    private val stockFraction = BigDecimal("0.10")
    private val totalFraction = BigDecimal("0.30")
    private val cent = BigDecimal("0.01")
    private val moneyPattern = Regex("[0-9]{1,14}(?:\\.[0-9]{1,2})?")
    private val symbolPattern = Regex("(?:sh|sz|bj)?[0-9]{6}")
    private val mainBoardPattern = Regex("sh60[0135][0-9]{3}|sz00[0123][0-9]{3}")
    private const val priceBasis = "趋势用前复权日线，计划价格和固定退出参考用未复权日线。"
    private const val exitLimits = "请按 T+1 和券商可卖数量核对。日线无法证明可卖、触达先后或已经成交，跳空或无法成交可能扩大实际亏损。"

    private val rules = StarterRuleDefinition(
        version, title,
        "仅用于模拟练习。参数尚未证明有效，没有符合条件的股票时可以不买。日线按北京时间 16:15 检查；财报、交易状态和除权除息情况需要你另外核实。",
        listOf(
            StarterRuleClause("选什么", "从自选或手动输入单只沪深普通主板 A 股。排除名称含 ST 或退的股票，至少有 ${minimumBars} 根有效日线，最近 ${shortWindow} 日平均成交额至少 1 亿元。人工核对主营、近三年归母净利润为正、最近年度经营现金流为正及最新公告。"),
            StarterRuleClause("何时买", "在最近完整日线，沪深 300 收盘高于 MA$longWindow 且 MA$shortWindow > MA$longWindow。个股 MA$shortWindow > MA$longWindow，收盘严格突破此前 ${shortWindow} 日最高价。新买入前请向券商核对普通主板可交易状态。北京时间工作日 15:00–16:15 等待当日完整日线，不用前一交易日信号创建新计划。"),
            StarterRuleClause("何时卖", "核对最早出现的条件。固定止损为计划最高买价的 ${percent(stopFactor)}，向下取整至分。目标为计划最高买价加 ${targetMultiple} 倍初始价差，向上取整至分。前复权收盘跌破 MA$shortWindow 也需核对退出。固定价格条件须人工确认从原计划价格所依据日期至观察日未发生改变每股价格口径的除权除息、送转等公司行动。发生过或无法确认时，固定价格条件待核实。$exitLimits"),
            StarterRuleClause("买多少", "手填只含现金和股票的模拟净值、可用现金、股票总市值、同票市值和费用与滑点缓冲。单笔风险上限是净值的 ${percent(riskFraction)}，单票上限 ${percent(stockFraction)}，总股票暴露上限 ${percent(totalFraction)}。每项约束均扣除缓冲，按最小上限向下取整至 ${lotSize} 股，不足一手跳过。"),
            StarterRuleClause("一次还是分批", "仅在信号日之后的首个可交易日准备一次模拟限价计划。价格区间从信号日未复权收盘价到上方 ${percent(buyLimitFactor - BigDecimal.ONE)}，上限向下取整至分。超出区间或当日未买入就放弃这次机会。普通限价约束最高买价，区间下限是准备买入的观察条件，不能保证成交下限。实际交易日请人工核对。已有同票持仓不追加，禁止亏损加仓。一次委托的多笔成交可逐笔记录，分批留待独立实验。"),
        ),
        listOf(
            StarterSource("如何建立自己的股票交易系统（用户提供）", "https://zhuanlan.zhihu.com/p/128520899", "经验"),
            StarterSource("深交所交易规则（2026 年修订）", "https://docs.static.szse.cn/www/lawrules/rule/trade/W020260424690713155663.pdf", "交易机制"),
            StarterSource("证监会投资者教育", "https://www.csrc.gov.cn/csrc/c100211/c1452061/content.shtml", "投教"),
            StarterSource("中国股票市场均线和交易区间突破研究", "https://arxiv.org/abs/1504.04254", "研究"),
        ),
    )

    fun definition(): StarterRuleDefinition = rules

    fun eligibleSymbol(raw: String): String? {
        val normalized = raw.trim().lowercase()
        return normalized.takeIf(symbolPattern::matches)?.let(AShareMarket::toSymbol)?.takeIf(mainBoardPattern::matches)
    }

    fun assess(
        input: StarterCheckInput,
        market: StarterMarketData,
        now: Long,
        paperPositions: List<JournalPlan>,
    ): StarterAssessment {
        val symbol = eligibleSymbol(input.symbol)
        val positions = paperPositions.filter {
            it.input.mode == "PAPER" && it.input.symbol == symbol && it.status == "OPEN" && it.remainingShares > 0
        }
        val versionedPositions = positions.filter { it.input.method == version }
        val session = StarterDates.at(now)
        val expiresAt = minOf(now + maxAgeMillis, session.nextBoundary)
        val checks = mutableListOf<StarterCheck>()
        var exits = emptyList<StarterExitCheck>()
        var asOf: String? = null

        fun result(status: String, summary: String, sizing: StarterSizing? = null, draft: TradePlanInput? = null) =
            StarterAssessment(
                version, title, symbol ?: input.symbol.trim(), market.name, asOf, now, expiresAt,
                status, summary, market.source, priceBasis, checks.toList(), exits, sizing, draft, rules.sources,
            )

        fun unavailable(reason: String, key: String = "data", label: String = "完整日线与价格口径"): StarterAssessment {
            checks += StarterCheck(key, label, "UNKNOWN", reason)
            exits = versionedPositions.map { StarterExitCheck(it.id, "UNKNOWN", asOf, listOf(reason, exitLimits)) }
            return result("UNKNOWN", reason)
        }

        if (symbol == null) {
            val reason = "仅支持沪深普通主板 A 股代码，例如 sh600519 或 sz000001。"
            checks += StarterCheck("selection", "选股范围", "FAIL", reason)
            return result("WAIT", reason)
        }
        if (market.failure != null) return unavailable(market.failure)
        if (market.symbol != symbol || market.name.isBlank() || market.name.length > 160) {
            return unavailable("行情证券代码或名称无法核对。")
        }
        if (market.fetchedAt <= 0 || now - market.fetchedAt !in 0..maxAgeMillis) {
            return unavailable("行情获取时间无法核对或已过期，请重新检查。")
        }
        val name = java.text.Normalizer.normalize(market.name, java.text.Normalizer.Form.NFKC).uppercase()
        val inScope = "ST" !in name && "退" !in name
        checks += check("selection", "选股范围", inScope,
            "代码与行情名称符合普通主板筛选范围。", "行情名称含 ST 或退，跳过新开仓。")

        val expected = session.expected
        val adjusted = completeSeries(market.adjusted, session)
        val raw = completeSeries(market.unadjusted, session)
        if (adjusted == null || raw == null) return unavailable("个股日线存在异常值、日期重复、顺序错误或未来数据。")
        if (adjusted.size < minimumBars || raw.size < minimumBars) return unavailable("个股缺少至少 ${minimumBars} 根完整日线。")
        if (adjusted.map { it.date } != raw.map { it.date }) return unavailable("个股前复权与未复权日线的日期序列不一致。")
        if (raw.last().date != expected) return unavailable("保守预期交易日为 $expected，个股最新日线为 ${raw.last().date}。节假日、停牌或行情延迟均需核对。")

        val lastAdjusted = adjusted.last()
        val lastRaw = raw.last()
        if (lastAdjusted.volume <= 0 || lastRaw.volume <= 0 || lastRaw.turnover <= 0) {
            return unavailable("个股最新完整日线缺少正成交量或成交额，无法核对信号与固定价格触达。")
        }
        val adjustedClose = BigDecimal.valueOf(lastAdjusted.close)
        val rawClose = BigDecimal.valueOf(lastRaw.close)
        if (rawClose.stripTrailingZeros().scale() > 2 || rawClose <= cent) return unavailable("未复权收盘价不符合可核对的分位价格。")
        val adjustmentRatio = adjustedClose.divide(rawClose, 8, DOWN).stripTrailingZeros().toPlainString()
        asOf = expected
        checks += StarterCheck("data", "完整日线与价格口径", "PASS",
            "$expected 前复权收盘 ${adjustedClose.toPlainString()} 元，未复权收盘 ${rawClose.toPlainString()} 元，前复权／未复权收盘比值 $adjustmentRatio。")

        val index = completeSeries(market.benchmark, session)?.takeIf { bars ->
            bars.lastOrNull()?.let { it.date == expected && it.volume > 0 } == true
        }
        val stockShort = sumClose(adjusted, shortWindow)
        val trendAligned = index != null && alignedDates(adjusted, index, shortWindow)
        val belowMa20 = if (trendAligned) adjustedClose * shortWindow.toBigDecimal() < stockShort else null
        exits = versionedPositions.map {
            assessExit(it, expected, belowMa20, lastRaw, input.tradabilityConfirmed)
        }
        if (exits.isNotEmpty()) {
            val status = when {
                exits.any { it.state == "EXIT_CHECK" } -> "EXIT_CHECK"
                exits.any { it.state == "UNKNOWN" } -> "UNKNOWN"
                else -> "HOLD"
            }
            return result(status, "已有本版本模拟持仓，查看逐计划退出核对。")
        }
        if (!inScope) return result("WAIT", "行情名称含 ST 或退，跳过新开仓。")

        if (session.awaitingCloseData) {
            val reason = "已过北京时间 15:00，等待 16:15 后核对更新的完整日线。前一交易日信号不能滚动为新计划。"
            checks += StarterCheck("entry-window", "新计划时段", "FAIL", reason)
            return result("WAIT", reason)
        }
        if (index == null || index.size < longWindow) {
            return unavailable("沪深 300 缺少日期为 $expected 的完整、有效日线。", "benchmark", "沪深 300 过滤")
        }
        if (!alignedDates(adjusted, index, longWindow)) {
            return unavailable("个股最近 ${longWindow} 个交易日与沪深 300 不一致，可能存在数据缺口。", "alignment", "交易日序列")
        }
        val liquidity = raw.takeLast(shortWindow).sumOf { BigDecimal.valueOf(it.turnover) } >=
            BigDecimal.valueOf(minimumTurnover) * shortWindow.toBigDecimal()
        checks += check("liquidity", "成交额门槛", liquidity, "最近 ${shortWindow} 日平均成交额至少 1 亿元。", "最近 ${shortWindow} 日平均成交额低于 1 亿元。")

        val indexLong = sumClose(index, longWindow)
        val indexUp = BigDecimal.valueOf(index.last().close) * longWindow.toBigDecimal() > indexLong &&
            shortAboveLong(sumClose(index, shortWindow), indexLong)
        checks += check("benchmark", "沪深 300 过滤", indexUp, "沪深 300 收盘高于 MA$longWindow，MA$shortWindow 高于 MA$longWindow。", "沪深 300 未同时满足收盘高于 MA$longWindow 和 MA$shortWindow 高于 MA$longWindow。")

        val stockUp = shortAboveLong(stockShort, sumClose(adjusted, longWindow))
        checks += check("stock-trend", "个股均线", stockUp, "个股 MA$shortWindow 高于 MA$longWindow。", "个股 MA$shortWindow 未高于 MA$longWindow。")
        val priorHigh = adjusted.subList(adjusted.size - shortWindow - 1, adjusted.lastIndex).maxOf { it.high }
        val breakout = lastAdjusted.close > priorHigh
        checks += check("breakout", "严格突破", breakout,
            "前复权收盘突破此前 ${shortWindow} 日日线最高价 $priorHigh 元。",
            "前复权收盘未严格超过此前 ${shortWindow} 日最高价 $priorHigh 元。")

        checks += confirmation("fundamentals", "主营、财务和公告核对", input.fundamentalsConfirmed)
        checks += StarterCheck("tradability", "交易状态和公司行动核对", if (input.tradabilityConfirmed) "PASS" else "UNKNOWN",
            if (input.tradabilityConfirmed) "已核对新买入的交易状态，并确认从信号日起价格口径未因公司行动改变。"
            else "请核对新买入的交易状态，以及从信号日起是否发生改变每股价格口径的公司行动。")


        val funds = parseFunds(input)
        checks += when {
            positions.isNotEmpty() || funds?.sameStock?.signum() == 1 ->
                StarterCheck("same-stock", "同票持仓", "FAIL", "已有同票模拟持仓或输入同票市值大于零，跳过追加。")
            funds == null -> StarterCheck("same-stock", "同票持仓", "UNKNOWN", "请填写并核对同票模拟市值。")
            else -> StarterCheck("same-stock", "同票持仓", "PASS", "输入同票市值为零，日志无同票未清仓模拟计划。")
        }

        val sizing = funds?.let { size(rawClose, it) }
        checks += when {
            funds == null -> StarterCheck("budget", "模拟资金与费用", "UNKNOWN", "显式填写五项有效金额，净值须为正，现金与总股票市值之和须与净值相差不超过一分，同票市值不得超过股票总市值。费用与滑点缓冲可以明确填写零。")
            sizing == null -> StarterCheck("budget", "模拟资金与费用", "UNKNOWN", "未复权价格或预算无法形成有效的计划价格。")
            sizing.quantity == 0 -> StarterCheck("budget", "模拟资金与费用", "FAIL", "扣除费用与滑点缓冲后不足 ${lotSize} 股，跳过。约束最紧：${sizing.limitingFactors.joinToString("、")}。")
            else -> StarterCheck("budget", "模拟资金与费用", "PASS", "按四项资金约束向下取整后为 ${sizing.quantity} 股。")
        }
        if (!liquidity || !indexUp || !stockUp || !breakout) return result("WAIT", "当前完整日线未满足选股或入场条件，等待下一次信号。")
        if (positions.isNotEmpty() || funds?.sameStock?.signum() == 1) return result("WAIT", "已有同票模拟持仓，跳过追加。")
        if (!input.fundamentalsConfirmed || !input.tradabilityConfirmed || sizing == null) {
            return result("UNKNOWN", "先补齐人工核对和有效的模拟资金输入。")
        }
        if (sizing.quantity == 0) return result("WAIT", "计划股数不足一手，跳过本次。", sizing)

        val draft = TradePlanInput(
            clientId = "", mode = "PAPER", symbol = symbol, name = market.name, method = version,
            rationale = "符合沪深主板与成交额条件。沪深 300 收盘高于 MA$longWindow 且 MA$shortWindow 高于 MA$longWindow，个股 MA$shortWindow 高于 MA$longWindow 且严格突破此前 ${shortWindow} 日高点。已人工核对主营、财务、公告、交易状态和公司行动，模拟账户无同票持仓。",
            invalidation = "信号日之后的首个可交易日，只在观察价格为 ${sizing.entryFloor}–${sizing.entryLimit} 元时准备一次模拟限价买入，限价只约束最高买价。超出区间或当日未买入就放弃。确认从信号日至观察日未发生改变每股价格口径的公司行动后，核对固定止损 ${sizing.stopPrice} 元与目标 ${sizing.targetPrice} 元。前复权收盘跌破 MA$shortWindow 也需核对退出。费用与滑点缓冲 ${sizing.costBuffer} 元，按止损价估算的亏损 ${sizing.plannedWorstLoss} 元。$exitLimits",
            entryPrice = sizing.entryLimit, stopPrice = sizing.stopPrice, plannedShares = sizing.quantity,
            riskBudget = sizing.riskBudget, evidence = "$version · 信号日 $expected · 来源 ${market.source}。$priceBasis 未复权收盘 ${sizing.entryFloor} 元，前复权／未复权收盘比值 $adjustmentRatio。固定价格参考以信号日为基准，需持续核对其后是否发生改变每股价格口径的公司行动。",
            targetPrice = sizing.targetPrice,
        )
        return result("READY", "通过本版本模拟条件，可填入仅适用于信号日后首个可交易日的模拟计划。", sizing, draft)
    }

    private fun assessExit(
        plan: JournalPlan,
        date: String,
        trendHit: Boolean?,
        raw: KlineBar,
        confirmed: Boolean,
    ): StarterExitCheck {
        fun result(state: String, reasons: List<String>) =
            StarterExitCheck(plan.id, state, date, reasons + exitLimits)

        val lastBuy = plan.fills.filter { it.voidedAt == null && it.input.side == "BUY" }
            .maxOfOrNull { it.input.executedAt }?.let(StarterDates::dateOf)
        if (lastBuy == null || date <= lastBuy) {
            return result("UNKNOWN", listOf("信号日未晚于最近有效买入日，日线可能包含买入前价格，不能据此判断该持仓的退出条件。"))
        }

        val stop = plan.input.stopPrice.toBigDecimalOrNull()?.takeIf { it.signum() > 0 }
        val target = plan.input.targetPrice?.toBigDecimalOrNull()?.takeIf { it.signum() > 0 }
        val stopHit = confirmed && stop != null && BigDecimal.valueOf(raw.low) <= stop
        val targetHit = confirmed && target != null && BigDecimal.valueOf(raw.high) >= target
        val reasons = buildList {
            if (stopHit) add("未复权日内最低价达到原计划止损参考 ${stop?.toPlainString()} 元。")
            if (targetHit) add("未复权日内最高价达到原计划目标参考 ${target?.toPlainString()} 元。")
            if (stopHit && targetHit) add("日线同时触及止损和目标，无法判断先后顺序。")
            if (trendHit == true) add("前复权收盘跌破 MA$shortWindow。")
            if (trendHit == null) add("最近 ${shortWindow} 个交易日无法与完整的沪深 300 日线对齐，前复权 MA$shortWindow 退出条件待核实。")
            if (!confirmed) add("请先确认从原计划价格所依据日期到观察日未发生改变每股价格口径的除权除息、送转等公司行动。发生过或无法确认时，原计划固定止损和目标待核实。")
            else if (stop == null || target == null) add("原计划固定止损或目标缺失或无法核对。")
        }
        return when {
            stopHit || targetHit || trendHit == true -> result("EXIT_CHECK", reasons)
            !confirmed || stop == null || target == null || trendHit == null -> result("UNKNOWN", reasons)
            else -> result("HOLD", listOf("该日未观察到本计划的退出条件。"))
        }
    }

    private fun completeSeries(bars: List<KlineBar>, session: StarterSession): List<KlineBar>? {
        var previous = ""
        val complete = mutableListOf<KlineBar>()
        for (bar in bars) {
            val date = bar.date
            if (date > session.today || date <= previous || !StarterDates.isWeekday(date)) return null
            previous = date
            if (session.beforeCutoff && date == session.today) continue
            if (!listOf(bar.open, bar.close, bar.low, bar.high).all { it.isFinite() && it > 0 } ||
                bar.low > minOf(bar.open, bar.close) || bar.high < maxOf(bar.open, bar.close) ||
                !bar.volume.isFinite() || bar.volume < 0 || !bar.turnover.isFinite() || bar.turnover < 0 ||
                !bar.changePct.isFinite()) return null
            complete += bar
        }
        return complete
    }

    private fun alignedDates(stock: List<KlineBar>, benchmark: List<KlineBar>, window: Int) =
        stock.takeLast(window).map { it.date } == benchmark.takeLast(window).map { it.date }

    private fun sumClose(bars: List<KlineBar>, window: Int) =
        bars.takeLast(window).sumOf { BigDecimal.valueOf(it.close) }

    private fun shortAboveLong(short: BigDecimal, long: BigDecimal) =
        short * longWindow.toBigDecimal() > long * shortWindow.toBigDecimal()

    private fun parseFunds(input: StarterCheckInput): Funds? {
        fun money(raw: String) = raw.trim().takeIf(moneyPattern::matches)?.toBigDecimal()
        val equity = money(input.equity)?.takeIf { it.signum() > 0 } ?: return null
        val cash = money(input.cash)?.takeIf { it <= equity } ?: return null
        val invested = money(input.investedValue)?.takeIf { it <= equity } ?: return null
        val sameStock = money(input.sameStockValue)?.takeIf { it <= invested } ?: return null
        val cost = money(input.costBuffer) ?: return null
        if ((cash + invested - equity).abs() > cent) return null
        return Funds(equity, cash, invested, sameStock, cost)
    }

    private fun size(close: BigDecimal, funds: Funds): StarterSizing? {
        val limit = (close * buyLimitFactor).setScale(2, DOWN)
        val stop = (limit * stopFactor).setScale(2, DOWN)
        if (stop.signum() <= 0) return null
        val distance = limit - stop
        val target = (limit + targetMultiple * distance).setScale(2, CEILING)
        val risk = funds.equity * riskFraction
        val cost = funds.cost
        val lot = lotSize.toBigDecimal()
        fun lots(available: BigDecimal, perShare: BigDecimal) =
            (available - cost).max(BigDecimal.ZERO).divide(perShare * lot, 0, DOWN)

        val constraints = linkedMapOf(
            "单笔风险" to lots(risk, distance),
            "可用现金" to lots(funds.cash, limit),
            "单票上限" to lots(funds.equity * stockFraction - funds.sameStock, limit),
            "总股票暴露上限" to lots(funds.equity * totalFraction - funds.invested, limit),
        )
        val maxLots = constraints.values.min()
        val recordable = (Int.MAX_VALUE / lotSize).toBigDecimal()
        val quantity = (maxLots.min(recordable) * lot).intValueExact()
        val limitingFactors = if (maxLots > recordable) listOf("计划可记录股数上限")
            else constraints.filterValues { it == maxLots }.keys.toList()

        return StarterSizing(
            quantity, close.setScale(2, DOWN).toPlainString(), limit.toPlainString(), stop.toPlainString(), target.toPlainString(),
            (limit * quantity.toBigDecimal()).toPlainString(), cost.setScale(2, DOWN).toPlainString(),
            (distance * quantity.toBigDecimal() + cost).setScale(2, DOWN).toPlainString(),
            risk.stripTrailingZeros().setScale(maxOf(2, risk.stripTrailingZeros().scale())).toPlainString(),
            limitingFactors,
        )
    }

    private fun check(key: String, title: String, passed: Boolean, passDetail: String, failDetail: String) =
        StarterCheck(key, title, if (passed) "PASS" else "FAIL", if (passed) passDetail else failDetail)

    private fun confirmation(key: String, title: String, confirmed: Boolean) =
        StarterCheck(key, title, if (confirmed) "PASS" else "UNKNOWN", if (confirmed) "已人工核对。" else "请核对后勾选。")

    private fun percent(fraction: BigDecimal) = fraction.movePointRight(2).stripTrailingZeros().toPlainString() + "%"

    private data class Funds(
        val equity: BigDecimal,
        val cash: BigDecimal,
        val invested: BigDecimal,
        val sameStock: BigDecimal,
        val cost: BigDecimal,
    )
}
