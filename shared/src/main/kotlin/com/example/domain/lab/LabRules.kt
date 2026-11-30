package com.example.domain.lab

import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.format.DateTimeParseException

/** Deterministic, single-signal paper replay of one supplied path. */
object LabRules {
    const val version = "lab-path-v1"
    const val maxBars = 500
    val parameters = LabParameters(
        entryPremiumPct = "1",
        fixedStopPct = "5",
        targetR = "2",
        maPeriod = 20,
        atrPeriod = 14,
        atrMultiplier = "2",
        structureLookback = 10,
        firstEntryPct = "50",
        addTriggerR = "1",
        addExpirySessions = 5,
        trailPct = "7",
        lotSize = 100,
    )

    private val clientIdPattern = Regex("[a-zA-Z0-9_-]{1,80}")
    private val datePattern = Regex("[0-9]{4}-[0-9]{2}-[0-9]{2}")
    private val moneyPattern = Regex("[0-9]{1,12}(?:\\.[0-9]{1,2})?")
    private val volumePattern = Regex("[0-9]{1,16}(?:\\.[0-9]{1,4})?")
    private val bpsPattern = Regex("[0-9]{1,4}(?:\\.[0-9]{1,4})?")
    private val cent = BigDecimal("0.01")
    private val one = BigDecimal.ONE
    private val zero = BigDecimal.ZERO
    private val lotSize = parameters.lotSize.toBigDecimal()
    private val entryFactor = one + percent(parameters.entryPremiumPct)
    private val fixedStopFactor = one - percent(parameters.fixedStopPct)
    private val trailFactor = one - percent(parameters.trailPct)
    private val maxLots = (Int.MAX_VALUE / parameters.lotSize).toBigDecimal()

    fun replay(input: LabInput): List<LabResult> {
        require(clientIdPattern.matches(input.clientId)) { "实验编号须为 1–80 个字母、数字、下划线或连字符" }
        require(validText(input.instrument, 80) && validText(input.source, 200)) { "请填写有效的标的和数据来源" }
        val signalDate = date(input.signalDate)
        val budget = budget(input)
        require(input.bars.size in 1..maxBars) { "日线须在 1 到 ${maxBars} 行之间" }
        val bars = input.bars.map(::bar)
        require(bars.zipWithNext().all { (a, b) -> a.date < b.date }) { "交易日须按日期升序排列且不重复" }
        val signalIndex = bars.indexOfFirst { it.date == signalDate }
        require(signalIndex >= 0) { "日线必须含有指定信号日期" }
        val signalBar = bars[signalIndex]
        val history = bars.take(signalIndex).filter { it.canTrade }
        val commonIssue = when {
            !input.rawPricesConfirmed -> "请核对未复权口径，并确认数据区间无改变价格口径的公司行动。"
            !input.sessionsConfirmed -> "请核对交易日序列完整，含无成交或受限的交易日。"
            !signalBar.canTrade -> "信号日没有可核对的有效成交。"
            signalIndex == bars.lastIndex -> "缺少信号日后的首个交易日，无法判断是否入场。"
            history.size + 1 < parameters.maPeriod - 1 -> "信号日前的有效日线不足，首笔入场日无法计算 MA${parameters.maPeriod}。"
            else -> null
        }
        if (commonIssue != null) return LabVariant.entries.map { LabResult(it, LabStatus.UNKNOWN, commonIssue) }

        val entryLimit = floorPrice(signalBar.close * entryFactor)
        val fixedStop = floorPrice(entryLimit * fixedStopFactor)
        val atr = atr(history)
        val structure = history.takeLast(parameters.structureLookback)
            .takeIf { it.size == parameters.structureLookback }?.minOf { it.low }
        return LabVariant.entries.map { variant ->
            val stop = when (variant) {
                LabVariant.ATR_STOP -> atr?.let { floorPrice(entryLimit - parameters.atrMultiplier.toBigDecimal() * it) }
                LabVariant.STRUCTURE_STOP -> structure
                else -> fixedStop
            }
            if (stop == null || stop < cent || stop >= signalBar.close) {
                val reason = when (variant) {
                    LabVariant.ATR_STOP -> "信号日前 ATR 历史不足，或计算所得止损价无法用于本次入场区间。"
                    LabVariant.STRUCTURE_STOP -> "信号日前结构区间历史不足，或结构低点无法用于本次入场区间。"
                    else -> "计划止损价无法用于本次入场区间。"
                }
                LabResult(variant, LabStatus.UNKNOWN, reason)
            } else {
                val risk = entryLimit - stop
                val target = if (variant == LabVariant.TRAILING_EXIT) null
                    else (entryLimit + parameters.targetR.toBigDecimal() * risk).setScale(2, RoundingMode.CEILING)
                PathReplay(variant, budget, stop, target, entryLimit, signalBar, history)
                    .run(bars.drop(signalIndex + 1))
            }
        }
    }

    private data class Bar(
        val date: LocalDate, val open: BigDecimal, val high: BigDecimal, val low: BigDecimal,
        val close: BigDecimal, val canTrade: Boolean, val buyAllowed: Boolean, val sellAllowed: Boolean,
    )

    private data class Budget(
        val cash: BigDecimal, val risk: BigDecimal, val position: BigDecimal,
        val fee: BigDecimal, val slippage: BigDecimal,
    ) {
        fun effectiveBuy(open: BigDecimal) = (open * (one + slippage)).setScale(2, RoundingMode.CEILING)
        fun effectiveSell(open: BigDecimal) = floorPrice(open * (one - slippage))
    }

    private data class Lot(val date: LocalDate, val shares: Int, val price: BigDecimal) {
        val gross: BigDecimal get() = price * shares.toBigDecimal()
    }

    private data class AddOrder(val floor: BigDecimal, val limit: BigDecimal)

    private class PathReplay(
        private val variant: LabVariant,
        private val budget: Budget,
        private val stop: BigDecimal,
        private val target: BigDecimal?,
        private val entryLimit: BigDecimal,
        private val signalBar: Bar,
        history: List<Bar>,
    ) {
        private val events = mutableListOf<LabEvent>()
        private val lots = mutableListOf<Lot>()
        private val maCloses = ArrayDeque((history.map { it.close } + signalBar.close).takeLast(parameters.maPeriod))
        private var costs = zero
        private var addRemaining = 0
        private var addOrder: AddOrder? = null
        private var pendingExit: String? = null
        private var trail = stop
        private var lastMark: Bar? = null
        private val isSplit = variant == LabVariant.SPLIT_ENTRY
        private val isTrailing = variant == LabVariant.TRAILING_EXIT
        private val netStopPrice = budget.effectiveSell(stop)
        private val plannedBuyFee: BigDecimal get() = budget.fee * lots.size.toBigDecimal()
        private val openCashUsed: BigDecimal get() = lots.sumOf { it.gross } + plannedBuyFee
        private val contributedRisk: BigDecimal
            get() = lots.sumOf { (it.price - netStopPrice) * it.shares.toBigDecimal() }
        private val riskWithExitFee: BigDecimal get() = contributedRisk + plannedBuyFee + budget.fee

        fun run(path: List<Bar>): LabResult {
            event(signalBar, "SIGNAL", "使用手填信号，首个交易日有效买入价在 ${price(signalBar.close)}–${price(entryLimit)} 元。")
            val entry = path.first()
            val initialPrice = readyBuyPrice(entry, signalBar.close, entryLimit)
                ?: return skip(entry, "首个交易日无可买成交，或含滑点的开盘价超出入场区间，信号到期。")
            val capacity = size(entryLimit, if (isSplit) 2 else 1)
            val initialShares = if (isSplit) {
                wholeLots(capacity.toBigDecimal() * percent(parameters.firstEntryPct))
            } else capacity
            if (initialShares < parameters.lotSize) {
                return skip(entry, if (isSplit) "共享预算不足以按预设比例分出两批整手买入。" else "扣除费用和滑点后，共享预算不足一手。")
            }
            addRemaining = capacity - initialShares
            buy(entry, initialShares, initialPrice)

            for ((session, bar) in path.withIndex()) {
                if (bar.canTrade) {
                    lastMark = bar
                    maCloses.addLast(bar.close)
                    if (maCloses.size > parameters.maPeriod) maCloses.removeFirst()
                }
                val exit = pendingExit
                if (exit != null) {
                    val price = budget.effectiveSell(bar.open)
                    if (bar.canTrade && bar.sellAllowed && price > zero && lots.all { it.date < bar.date }) {
                        return close(bar, exit, price)
                    }
                    event(bar, "UNFILLED", "退出指令待成交。该日无可卖成交、价格不可用或尚未满足 T+1。")
                    continue
                }
                addOrder?.let { order ->
                    // The opening price is known before a new order. A predeclared exit
                    // already crossed at that open cancels the remaining entry tranche.
                    val exitKnownAtOpen = bar.canTrade && (bar.open <= stop || target?.let { bar.open >= it } == true)
                    if (exitKnownAtOpen) {
                        event(bar, "SKIP", "开盘已达到原退出条件，取消尚未执行的次批买入。")
                    } else {
                        val fillPrice = readyBuyPrice(bar, order.floor, order.limit)
                        val shares = minOf(addRemaining, size(order.limit, 1))
                        if (fillPrice != null && shares >= parameters.lotSize) buy(bar, shares, fillPrice)
                        else event(bar, "SKIP", "次批买入未成交。次日开盘条件或剩余共享预算未满足。")
                    }
                    addOrder = null
                    addRemaining = 0
                }
                if (!bar.canTrade) {
                    if (session == parameters.addExpirySessions && addRemaining > 0) expireAdd(bar)
                    continue
                }

                val stopHit = bar.low <= stop
                val targetHit = target != null && bar.high >= target
                val openingStop = bar.open <= stop
                val openingTarget = target != null && bar.open >= target
                if (stopHit && targetHit && !openingStop && !openingTarget) {
                    val reason = "同一日线同时触及固定止损与目标，触发先后待核对。"
                    event(bar, "AMBIGUOUS", reason)
                    return result(LabStatus.AMBIGUOUS, reason)
                }
                pendingExit = when {
                    openingStop -> "STOP"
                    openingTarget -> "TARGET"
                    stopHit -> "STOP"
                    targetHit -> "TARGET"
                    isTrailing && bar.close <= trail -> "TRAIL"
                    belowMa(bar.close) -> "MA_EXIT"
                    else -> null
                }
                if (pendingExit != null) {
                    val (reason, price) = when (pendingExit) {
                        "STOP" -> "日内低价触及初始止损，等待后续可卖交易日开盘。" to stop
                        "TARGET" -> "日内高价触及固定目标，等待后续可卖交易日开盘。" to target
                        "TRAIL" -> "收盘达到此前完成日线的移动退出线，等待后续可卖交易日开盘。" to trail
                        else -> "收盘跌破 MA${parameters.maPeriod}，等待后续可卖交易日开盘。" to null
                    }
                    event(bar, checkNotNull(pendingExit), reason, price = price)
                    if (addRemaining > 0) {
                        event(bar, "SKIP", "已触发退出，取消次批买入。")
                        addRemaining = 0
                    }
                    continue
                }
                if (isTrailing) {
                    val updated = floorPrice(bar.close * trailFactor)
                    if (updated > trail) {
                        trail = updated
                        event(bar, "TRAIL_RAISED", "移动退出线随本日完成收盘上调，下个交易日生效。", price = trail)
                    }
                }
                if (addRemaining > 0) {
                    if (session == parameters.addExpirySessions) expireAdd(bar)
                    else if (session in 1 until parameters.addExpirySessions &&
                        bar.close >= entryLimit + (entryLimit - stop) * parameters.addTriggerR.toBigDecimal()) {
                        val limit = floorPrice(bar.close * entryFactor)
                        addOrder = AddOrder(bar.close, limit)
                        event(bar, "ADD_SIGNAL", "完成收盘达到加仓门槛，次日有效买入价在 ${price(bar.close)}–${price(limit)} 元。")
                    }
                }
            }
            val last = path.last()
            if (pendingExit != null) {
                event(last, "EXIT_PENDING", "回放结束时没有后续可卖开盘成交。")
            } else if (addOrder != null) {
                event(last, "ADD_PENDING", "回放结束时缺少次批买入所需的下个交易日。")
            }
            return result(LabStatus.OPEN, if (pendingExit != null) "退出尚未成交，期末按最后有效收盘估值。"
                else "回放结束仍有模拟持仓，期末按最后有效收盘估值。", lastMark)
        }

        private fun expireAdd(bar: Bar) {
            addRemaining = 0
            event(bar, "SKIP", "次批买入窗口到期。")
        }

        private fun belowMa(close: BigDecimal): Boolean =
            maCloses.size == parameters.maPeriod && close * parameters.maPeriod.toBigDecimal() < maCloses.sumOf { it }

        private fun readyBuyPrice(bar: Bar, floor: BigDecimal, limit: BigDecimal): BigDecimal? {
            if (!bar.canTrade || !bar.buyAllowed || bar.open < floor) return null
            return budget.effectiveBuy(bar.open).takeIf { it <= limit }
        }

        private fun size(priceCap: BigDecimal, buyOrders: Int): Int {
            val fees = budget.fee * buyOrders.toBigDecimal()
            // Reserve the liquidation fee in cash even if a later gap erases the sale proceeds.
            val exposureRemaining = minOf(budget.cash - budget.fee, budget.position) - openCashUsed - fees
            val riskRemaining = budget.risk - riskWithExitFee - fees
            val perShareRisk = priceCap - netStopPrice
            if (exposureRemaining <= zero || riskRemaining <= zero || perShareRisk <= zero) return 0
            val exposureLots = exposureRemaining.divideToIntegralValue(priceCap * lotSize)
            val riskLots = riskRemaining.divideToIntegralValue(perShareRisk * lotSize)
            return minOf(exposureLots, riskLots, maxLots).intValueExact() * parameters.lotSize
        }

        private fun buy(bar: Bar, shares: Int, price: BigDecimal) {
            lots += Lot(bar.date, shares, price)
            costs += budget.fee + (price - bar.open) * shares.toBigDecimal()
            event(bar, "BUY", if (lots.size == 1) "首批按含滑点的开盘价模拟买入。"
                else "次批按含滑点的开盘价模拟买入。", shares, price, budget.fee, bar.open)
        }

        private fun close(bar: Bar, exit: String, price: BigDecimal): LabResult {
            val shares = lots.sumOf { it.shares }
            val pnl = shares.toBigDecimal() * price - budget.fee - openCashUsed
            costs += budget.fee + (bar.open - price) * shares.toBigDecimal()
            event(bar, "SELL", "按回放模型在可卖交易日的含滑点开盘价模拟卖出。", shares, price, budget.fee, bar.open)
            val reason = when (exit) {
                "STOP" -> "初始止损触发后模拟卖出。"
                "TARGET" -> "固定目标触发后模拟卖出。"
                "TRAIL" -> "移动退出线触发后模拟卖出。"
                else -> "均线退出触发后模拟卖出。"
            }
            return result(LabStatus.CLOSED, reason, realized = pnl)
        }

        private fun skip(bar: Bar, reason: String): LabResult {
            event(bar, "SKIP", reason)
            return result(LabStatus.NO_ENTRY, reason)
        }

        private fun result(
            status: LabStatus,
            reason: String,
            mark: Bar? = null,
            realized: BigDecimal? = null,
        ): LabResult {
            val shares = lots.sumOf { it.shares }
            return LabResult(
                variant = variant, status = status, reason = reason, initialStop = price(stop), initialTarget = target?.let(::price),
                plannedRisk = riskWithExitFee.takeIf { lots.isNotEmpty() }?.let(::decimal), costs = decimal(costs),
                sharesBought = shares, sharesSold = if (realized == null) 0 else shares,
                sharesOpen = if (realized == null) shares else 0, realizedPnl = realized?.let(::decimal),
                unrealizedPnl = mark?.let { decimal(it.close * shares.toBigDecimal() - openCashUsed) },
                returnPct = realized?.movePointRight(2)?.divide(openCashUsed, 4, RoundingMode.HALF_UP)?.let(::decimal),
                events = events.toList(), markDate = mark?.date?.toString(), markPrice = mark?.close?.let(::price),
            )
        }

        private fun event(
            bar: Bar, type: String, reason: String, shares: Int? = null, price: BigDecimal? = null,
            fee: BigDecimal? = null, referencePrice: BigDecimal? = null,
        ) {
            events += LabEvent(bar.date.toString(), type, reason, shares, price?.let(LabRules::price),
                fee?.let(::decimal), referencePrice?.let(LabRules::price))
        }
    }

    private fun atr(history: List<Bar>): BigDecimal? {
        val sample = history.takeLast(parameters.atrPeriod + 1)
        if (sample.size != parameters.atrPeriod + 1) return null
        val total = sample.zipWithNext().sumOf { (previous, current) ->
            maxOf(current.high - current.low, (current.high - previous.close).abs(), (current.low - previous.close).abs())
        }
        return total.divide(parameters.atrPeriod.toBigDecimal(), 12, RoundingMode.HALF_UP)
    }

    private fun budget(input: LabInput): Budget {
        val equity = number(input.equity, moneyPattern, "净值")
        val cash = number(input.cash, moneyPattern, "现金")
        val risk = number(input.riskBudget, moneyPattern, "风险预算")
        val maximum = number(input.maxPositionValue, moneyPattern, "持仓上限")
        val fee = number(input.feePerOrder, moneyPattern, "每笔费用")
        val slippage = number(input.slippageBps, bpsPattern, "滑点")
        require(equity > zero && cash <= equity && risk <= equity && maximum <= equity) {
            "净值须为正数，现金、风险预算与持仓上限均不得超过净值"
        }
        require(slippage <= BigDecimal("1000")) { "滑点须在 0–1000 个基点之间" }
        return Budget(cash, risk, maximum, fee, slippage.movePointLeft(4))
    }

    private fun bar(raw: LabBar): Bar {
        val date = date(raw.date)
        val open = number(raw.open, moneyPattern, "${raw.date} 开盘价")
        val high = number(raw.high, moneyPattern, "${raw.date} 最高价")
        val low = number(raw.low, moneyPattern, "${raw.date} 最低价")
        val close = number(raw.close, moneyPattern, "${raw.date} 收盘价")
        val volume = number(raw.volume, volumePattern, "${raw.date} 成交量")
        // A suspended session can be present without fabricated prices. It never
        // contributes to ATR/MA, triggers a fill, or replaces the last valid mark.
        if (!raw.tradable && !raw.buyAllowed && !raw.sellAllowed && volume.signum() == 0 &&
            listOf(open, high, low, close).all { it.signum() == 0 }) {
            return Bar(date, open, high, low, close, false, false, false)
        }
        require(low > zero && low <= minOf(open, close) && high >= maxOf(open, close)) {
            "${raw.date} 的开高低收区间无效"
        }
        require(raw.tradable || (!raw.buyAllowed && !raw.sellAllowed)) { "${raw.date} 停牌时买卖许可须均为 false" }
        return Bar(date, open, high, low, close, raw.tradable && volume > zero, raw.buyAllowed, raw.sellAllowed)
    }

    private fun date(raw: String): LocalDate {
        require(datePattern.matches(raw)) { "日期须为 YYYY-MM-DD" }
        val date = try { LocalDate.parse(raw) } catch (_: DateTimeParseException) {
            throw IllegalArgumentException("无效日期：$raw")
        }
        require(date.year > 0) { "无效日期：$raw" }
        return date
    }

    private fun validText(raw: String, limit: Int) = raw.isNotBlank() && raw.length <= limit && raw.none(Char::isISOControl)
    private fun number(raw: String, pattern: Regex, name: String): BigDecimal {
        require(pattern.matches(raw)) { "$name 须使用限长的非负十进制字符串" }
        return raw.toBigDecimal()
    }

    private fun wholeLots(shares: BigDecimal): Int = shares.divideToIntegralValue(lotSize).intValueExact() * parameters.lotSize
    private fun percent(value: String): BigDecimal = value.toBigDecimal().movePointLeft(2)
    private fun floorPrice(value: BigDecimal): BigDecimal = value.setScale(2, RoundingMode.DOWN)
    private fun price(value: BigDecimal): String = value.setScale(2).toPlainString()
    private fun decimal(value: BigDecimal): String = value.stripTrailingZeros().toPlainString()
}
