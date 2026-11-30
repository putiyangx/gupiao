package terminal

import com.example.domain.journal.JournalFill
import com.example.domain.journal.JournalPlan
import com.example.domain.model.AShareMarket
import com.example.domain.system.*
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import java.math.BigDecimal
import java.math.RoundingMode
import java.net.URI
import java.net.URISyntaxException
import java.sql.Connection
import java.time.DateTimeException
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

class TradingSystemStore(
    private val store: Store,
    private val journal: JournalStore = JournalStore(store),
    private val clock: () -> Long = System::currentTimeMillis,
) {
    fun snapshot(mode: String, from: Long? = null, to: Long? = null): TradingSystemSnapshot {
        require(mode in systemModes) { "请选择模拟练习或实盘记录" }
        require(listOfNotNull(from, to).all { it >= 0 } && (from == null || to == null || from < to)) {
            "频率统计时间范围无效"
        }
        return store.write { db ->
            val plans = plans(mode).associateBy { it.id }
            val orders = db.records<OrderContextInput>(RecordKind.ORDER, mode)
            val updates = db.records<SignalUpdateInput>(RecordKind.SIGNAL_UPDATE, mode).groupBy { it.input.signalId }
            val signals = db.records<SignalInput>(RecordKind.SIGNAL, mode).map { signal ->
                signalView(signal, updates[signal.id].orEmpty(), plans)
            }
            val followups = db.records<FixedFollowupInput>(RecordKind.FOLLOWUP, mode)
            TradingSystemSnapshot(
                mode = mode,
                research = db.records(RecordKind.RESEARCH, mode),
                decisions = db.records(RecordKind.DECISION, mode),
                orderContexts = orders,
                portfolios = db.records<PortfolioRiskInput>(RecordKind.PORTFOLIO, mode).map(::portfolioView),
                rules = db.records(RecordKind.RULE, null),
                signals = signals,
                followups = followups.map { followupView(it, plans[it.input.planId]) },
                frequency = frequency(plans.values, orders, from, to),
                validation = validation(signals, plans, followups),
            )
        }
    }

    fun createResearch(body: JsonObject): Long {
        val input = parseResearch(body)
        return append(RecordKind.RESEARCH, input.clientId, input.mode, input) { now ->
            require(input.sourceKind == "SCHEDULED" || input.sourceAt <= now) { "已发布或传闻来源的时间不能晚于当前时间" }
            input.planId?.let { matchingPlan(input.mode, it, input.symbol) }
        }
    }

    fun addDecision(body: JsonObject): Long {
        val input = parseDecision(body)
        return append(RecordKind.DECISION, input.clientId, input.mode, input) {
            currentPlan(input.mode, input.planId, input.ledgerVersion)
        }
    }

    fun annotateOrder(body: JsonObject): Long {
        val input = parseOrderContext(body)
        return append(RecordKind.ORDER, input.clientId, input.mode, input) {
            val plan = currentPlan(input.mode, input.planId, input.ledgerVersion)
            val activeFills = plan.activeFills().associateBy { it.id }
            val selected = input.fillIds.map { id ->
                activeFills[id] ?: throw Conflict("请从该计划选择有效成交")
            }
            val side = selected.first().input.side
            val expectedSide = when (input.kind) {
                "ENTRY", "ADD" -> "BUY"
                "EXIT" -> "SELL"
                else -> side
            }
            if (selected.any { it.input.side != side } || side != expectedSide)
                throw Conflict("同一委托的成交方向须一致并符合交易分类")

            val latest = latestOrderByFill(records(RecordKind.ORDER, input.mode))
            val moved = input.fillIds.toSet()
            for ((id, previous) in latest) {
                if (id in moved || previous.planId != input.planId || previous.orderKey != input.orderKey) continue
                val existingFill = activeFills[id] ?: continue
                if (existingFill.input.side != side || previous.kind != input.kind || previous.origin != input.origin)
                    throw Conflict("同一计划内委托方向和分类须一致。更正分类时请同时选择该委托全部有效成交")
            }
        }
    }

    fun savePortfolio(body: JsonObject): Long {
        val input = parsePortfolio(body)
        return append(RecordKind.PORTFOLIO, input.clientId, input.mode, input) { now ->
            require(input.asOf <= now) { "账户快照时间不能晚于当前时间" }
            val allPlans = plans(input.mode)
            for (position in input.positions) {
                val planId = position.planId ?: continue
                val plan = allPlans.findPlan(planId)
                if (plan.input.symbol != position.symbol || plan.remainingShares != position.shares)
                    throw Conflict("持仓关联计划的证券及剩余股数须与快照一致")
            }
            input.proposedBuy?.let { buy ->
                buy.planId?.let { planId ->
                    val plan = allPlans.findPlan(planId)
                    if (plan.input.symbol != buy.symbol || plan.status !in setOf("PLANNED", "OPEN"))
                        throw Conflict("拟买入须关联同证券且未结束的计划")
                }
            }
        }
    }

    fun createRule(body: JsonObject): Long {
        val input = parseRule(body)
        return append(RecordKind.RULE, input.clientId, null, input) {
            if (records<SystemRuleInput>(RecordKind.RULE, null).any { it.input.version == input.version })
                throw Conflict("此规则版本已存在，请使用新版本编号")
        }
    }

    fun recordSignal(body: JsonObject): Long {
        val input = parseSignal(body)
        requireSignalPlan(input.status, input.planId)
        return append(RecordKind.SIGNAL, input.clientId, input.mode, input) { now ->
            require(input.signalAt <= now) { "信号时间不能晚于当前时间" }
            val rule = records<SystemRuleInput>(RecordKind.RULE, null)
                .firstOrNull { it.input.version == input.ruleVersion } ?: throw Missing("未找到规则版本")
            require(input.phase != "VALIDATION" ||
                input.signalAt >= maxOf(rule.recordedAt, rule.input.validationStart)) {
                "验证信号时间须在规则登记及验证开始之后"
            }
            val existing = records<SignalInput>(RecordKind.SIGNAL, input.mode)
            if (existing.any { it.input.run { ruleVersion == input.ruleVersion && symbol == input.symbol && signalAt == input.signalAt } })
                throw Conflict("同一规则版本及证券在同一时刻已有信号")
            input.planId?.let { checkSignalPlan(input, it, input.status, existing, null) }
        }
    }

    fun updateSignal(body: JsonObject): Long {
        val input = parseSignalUpdate(body)
        return append(RecordKind.SIGNAL_UPDATE, input.clientId, input.mode, input) {
            val existing = records<SignalInput>(RecordKind.SIGNAL, input.mode)
            val signal = existing.firstOrNull { it.id == input.signalId } ?: throw Missing("未找到该模式的信号")
            val updates = records<SignalUpdateInput>(RecordKind.SIGNAL_UPDATE, input.mode)
                .filter { it.input.signalId == signal.id }
            val priorPlanId = updates.firstNotNullOfOrNull { it.input.planId } ?: signal.input.planId
            if (priorPlanId != null && input.planId != null && priorPlanId != input.planId)
                throw Conflict("信号已关联计划，关联记录须保留")
            val planId = priorPlanId ?: input.planId
            requireSignalPlan(input.status, planId)
            planId?.let { checkSignalPlan(signal.input, it, input.status, existing, signal.id) }
        }
    }

    fun saveFollowup(body: JsonObject): Long {
        val input = parseFollowup(body)
        return append(RecordKind.FOLLOWUP, input.clientId, input.mode, input) { now ->
            val plan = currentPlan(input.mode, input.planId, input.ledgerVersion)
            if (plan.status != "CLOSED" || plan.review == null)
                throw Conflict("先完成清仓并保存当前成交版本的过程复盘")
            val exit = plan.activeFills().last { it.input.side == "SELL" }
            val exitDate = shanghaiDay(exit.input.executedAt)
            require(input.points.first().date == exitDate.toString()) { "首行日期须为最后一笔卖出的上海交易日" }
            require(input.points.last().date <= latestCompletedShanghaiDay(now).toString()) {
                "收盘日期须已结束。上海时间16:15后可填写当日收盘"
            }
        }
    }

    private fun plans(mode: String) = journal.snapshot(mode).plans

    private fun matchingPlan(mode: String, id: Long, symbol: String): JournalPlan =
        plans(mode).findPlan(id).also { if (it.input.symbol != symbol) throw Conflict("关联计划与证券不一致") }

    private fun currentPlan(mode: String, id: Long, ledgerVersion: Long): JournalPlan =
        plans(mode).findPlan(id).also { requireCurrentLedger(it, ledgerVersion) }

    private fun Connection.checkSignalPlan(
        signal: SignalInput,
        planId: Long,
        status: String,
        existing: List<SystemRecord<SignalInput>>,
        ownerId: Long?,
    ) {
        val plan = matchingPlan(signal.mode, planId, signal.symbol)
        if (plan.input.method != signal.ruleVersion) throw Conflict("计划的方法字段须与信号的规则版本完全一致")
        if (status != "TAKEN" && plan.activeFills().isNotEmpty())
            throw Conflict("已有有效成交的信号须保留为已成交")
        val usedByAnother = existing.any { it.id != ownerId && it.input.planId == planId } ||
            records<SignalUpdateInput>(RecordKind.SIGNAL_UPDATE, signal.mode).any {
                it.input.signalId != ownerId && it.input.planId == planId
            }
        if (usedByAnother) throw Conflict("同一交易计划只能关联一个信号")
    }

    private fun append(
        kind: RecordKind,
        clientId: String,
        mode: String?,
        input: Any,
        validate: Connection.(Long) -> Unit,
    ): Long = store.write { db ->
        val json = gson.toJson(input)
        val previous = db.query(
            "SELECT id,kind,input_json FROM trading_system_records WHERE client_id=?", clientId
        ) { Triple(it.getLong(1), it.getString(2), it.getString(3)) }.singleOrNull()
        if (previous != null) {
            if (previous.second != kind.name || previous.third != json)
                throw Conflict("此请求编号已用于不同内容")
            return@write previous.first
        }
        val now = clock()
        db.validate(now)
        db.execute(
            "INSERT INTO trading_system_records(client_id,kind,mode,input_json,recorded_at) VALUES(?,?,?,?,?)",
            clientId, kind.name, mode, json, now,
        )
        db.lastId()
    }
}

private enum class RecordKind { RESEARCH, DECISION, ORDER, PORTFOLIO, RULE, SIGNAL, SIGNAL_UPDATE, FOLLOWUP }

private inline fun <reified T> Connection.records(kind: RecordKind, mode: String?): List<SystemRecord<T>> =
    query("SELECT id,input_json,recorded_at FROM trading_system_records WHERE kind=? AND mode IS ? ORDER BY id DESC",
        kind.name, mode) {
        SystemRecord(it.getLong(1), gson.fromJson(it.getString(2), T::class.java), it.getLong(3))
    }

private fun List<JournalPlan>.findPlan(id: Long): JournalPlan =
    firstOrNull { it.id == id } ?: throw Missing("未找到该模式的交易计划")

private fun JournalPlan.activeFills(): List<JournalFill> = fills.filter { it.voidedAt == null }

private fun requireCurrentLedger(plan: JournalPlan, version: Long) {
    if (plan.ledgerVersion != version) throw Conflict("成交版本已更新，请刷新后重新核对")
}

private fun requireSignalPlan(status: String, planId: Long?) {
    require(status != "TAKEN" || planId != null) { "登记已成交信号须关联交易计划" }
}

private fun latestOrderByFill(orders: List<SystemRecord<OrderContextInput>>): Map<Long, OrderContextInput> = buildMap {
    for (record in orders) {
        for (id in record.input.fillIds) putIfAbsent(id, record.input)
    }
}

private fun frequency(
    plans: Collection<JournalPlan>,
    orderRecords: List<SystemRecord<OrderContextInput>>,
    from: Long?,
    to: Long?,
): FrequencyStats {
    val fills = plans.flatMap { it.activeFills() }.filter {
        (from == null || it.input.executedAt >= from) && (to == null || it.input.executedAt < to)
    }
    val byFill = latestOrderByFill(orderRecords)
    val orders = fills.mapNotNull { byFill[it.id] }.distinctBy { it.planId to it.orderKey }
    val fees = fills.mapNotNull { it.effectiveFees?.toBigDecimal() }
    return FrequencyStats(
        from = from, to = to, orderCount = orders.size,
        entryCount = orders.count { it.kind == "ENTRY" },
        addCount = orders.count { it.kind == "ADD" },
        exitCount = orders.count { it.kind == "EXIT" },
        rebalanceCount = orders.count { it.kind == "REBALANCE" },
        plannedCount = orders.count { it.origin == "PLANNED" },
        spontaneousCount = orders.count { it.origin == "SPONTANEOUS" },
        unclassifiedFillCount = fills.count { it.id !in byFill },
        activeFillCount = fills.size,
        knownFees = fees.sumOf { it }.amount(),
        unknownFeeCount = fills.size - fees.size,
        tradedValue = fills.sumOf { it.input.price.toBigDecimal() * it.input.quantity.toBigDecimal() }.amount(),
    )
}

private fun RiskPositionInput.value() = price.toBigDecimal() * shares.toBigDecimal()

private fun portfolioView(record: SystemRecord<PortfolioRiskInput>): PortfolioRiskRecord {
    val input = record.input
    val equity = input.equity.toBigDecimal()
    val cash = input.cash.toBigDecimal()
    val before = riskView(input.positions, equity, cash)
    val after = input.proposedBuy?.let { buy ->
        val fee = buy.feesBuffer.toBigDecimal()
        riskView(input.positions + buy, equity - fee, cash - buy.value() - fee)
    }
    return PortfolioRiskRecord(record.id, input, record.recordedAt, before, after, listOf(
        "使用手工确认的完整账户快照，价格时点见 asOf。拟买入用输入的价格估值，并从现金和权益扣除费用缓冲。",
        "已知止损风险以当前价格与止损参考价估计，并计入费用缓冲。跳空和滑点可能使实际亏损更大。",
        "同一证券可有多个主题，主题金额与百分比可以重叠。没有止损的证券计入未知风险。",
    ))
}

private fun riskView(positions: List<RiskPositionInput>, equity: BigDecimal, cash: BigDecimal): RiskView {
    fun buckets(labels: (RiskPositionInput) -> List<String>) = positions
        .flatMap { position -> labels(position).map { it to position.value() } }
        .groupBy({ it.first }, { it.second }).toSortedMap().map { (label, values) ->
            val value = values.sumOf { it }
            RiskBucket(label, value.amount(), value.percentageOf(equity))
        }
    val risk = positions.sumOf { position ->
        position.stopPrice?.let {
            (position.price.toBigDecimal() - it.toBigDecimal()).max(BigDecimal.ZERO) *
                position.shares.toBigDecimal() + position.feesBuffer.toBigDecimal()
        } ?: BigDecimal.ZERO
    }
    return RiskView(
        equity.amount(), cash.amount(), positions.sumOf { it.value() }.amount(),
        buckets { listOf(it.sector.ifEmpty { "未分类" }) }, buckets { it.themes },
        risk.amount(),
        positions.filter { it.stopPrice == null }.distinctBy { it.symbol }.size,
        positions.filter { it.planId == null }.distinctBy { it.symbol }.size,
    )
}

private fun signalView(
    signal: SystemRecord<SignalInput>,
    updates: List<SystemRecord<SignalUpdateInput>>,
    plans: Map<Long, JournalPlan>,
): SignalRecord {
    val firstPlanUpdate = updates.lastOrNull { it.input.planId != null }
    val planId = signal.input.planId ?: firstPlanUpdate?.input?.planId
    val firstAssociationAt = if (signal.input.planId != null) signal.recordedAt else firstPlanUpdate?.recordedAt
    val fillAt = plans[planId]?.activeFills()?.firstOrNull()?.input?.executedAt
    val recordedStatus = updates.firstOrNull()?.input?.status ?: signal.input.status
    // An equal timestamp does not establish that the signal and its plan were linked before execution.
    val retrospective = fillAt != null &&
        (signal.recordedAt >= fillAt || (firstAssociationAt != null && firstAssociationAt >= fillAt))
    return SignalRecord(
        signal.id, signal.input, signal.recordedAt, updates.asReversed(),
        if (fillAt != null) "TAKEN" else recordedStatus, planId, retrospective,
    )
}

private fun validation(
    signals: List<SignalRecord>,
    plans: Map<Long, JournalPlan>,
    followups: List<SystemRecord<FixedFollowupInput>>,
): List<RuleValidation> {
    val currentFollowups = followups.filter { isCurrent(it.input, plans[it.input.planId]) }
        .distinctBy { it.input.planId }.associateBy { it.input.planId }
    return signals.groupBy { Triple(it.input.ruleVersion, it.input.phase, it.input.regime) }
        .map { (group, entries) ->
            val closed = entries.filter { it.status == "TAKEN" }.mapNotNull { signal ->
                plans[signal.planId]?.takeIf { it.status == "CLOSED" }?.let { signal to it }
            }
            val eligible = closed.filter { (signal, plan) ->
                plan.exclusionReason == null && !signal.retrospective && !plan.retrospective
            }
            val net = eligible.mapNotNull { (_, plan) ->
                plan.netPnl?.takeIf { plan.review != null }?.toBigDecimal()
            }
            val wins = net.filter { it.signum() > 0 }
            val losses = net.filter { it.signum() < 0 }
            val benchmark = eligible.mapNotNull { (_, plan) ->
                currentFollowups[plan.id]?.input?.let { followupReturns(it, scale = 40)?.excess }
            }
            RuleValidation(
                version = group.first, phase = group.second, regime = group.third,
                signalCount = entries.size,
                takenCount = entries.count { it.status == "TAKEN" },
                skippedCount = entries.count { it.status == "SKIPPED" },
                unfilledCount = entries.count { it.status == "UNFILLED" },
                pendingCount = entries.count { it.status == "PENDING" },
                closedCount = closed.size,
                netSampleCount = net.size,
                missingFeesCount = eligible.count { (_, plan) -> plan.netPnl == null },
                excludedCount = entries.count { plans[it.planId]?.exclusionReason != null },
                retrospectiveCount = entries.count { it.retrospective || plans[it.planId]?.retrospective == true },
                averageNetPnl = net.meanAmount(),
                averageWin = wins.meanAmount(),
                averageLoss = losses.meanAmount(),
                winCount = wins.size, lossCount = losses.size,
                benchmarkSampleCount = benchmark.size,
                averagePostExitExcessPct = benchmark.takeIf { it.isNotEmpty() }
                    ?.let { it.sumOf { value -> value }.divide(it.size.toBigDecimal(), 2, RoundingMode.HALF_UP).toPlainString() },
                note = "仅汇总手工登记的信号，全市场覆盖范围未知。净结果使用费用完整、已清仓且完成当前版本复盘的合格交易，样本量可能不足以评估规则。" +
                    "基准仅比较卖出后第20个共同交易日的超额涨跌幅。账户回撤需要完整的账户净值序列。",
                pendingReviewCount = eligible.count { (_, plan) -> plan.review == null },
            )
        }.sortedWith(compareBy({ it.version }, { it.phase }, { it.regime }))
}

private fun isCurrent(input: FixedFollowupInput, plan: JournalPlan?): Boolean =
    plan?.status == "CLOSED" && plan.ledgerVersion == input.ledgerVersion && plan.review != null

private fun followupView(record: SystemRecord<FixedFollowupInput>, plan: JournalPlan?): FixedFollowupRecord {
    val current = isCurrent(record.input, plan)
    val returns = if (current) followupReturns(record.input) else null
    val note = when {
        !current -> "成交版本或复盘已变更，此记录保留供核对。"
        returns == null -> "价格口径尚未确认，收益率待核实。"
        else -> "手工记录的卖出日收盘至第20个后续共同交易日收盘，基准为沪深300。"
    }
    return FixedFollowupRecord(
        record.id, record.input, record.recordedAt,
        returns?.stock?.toPlainString(), returns?.benchmark?.toPlainString(), returns?.excess?.toPlainString(), note,
    )
}

private data class FollowupReturns(val stock: BigDecimal, val benchmark: BigDecimal, val excess: BigDecimal)

private fun followupReturns(input: FixedFollowupInput, scale: Int = 2): FollowupReturns? {
    if (!input.samePriceBasisConfirmed) return null
    val first = input.points.first()
    val last = input.points.last()
    val stockStart = first.stockClose.toBigDecimal()
    val stockEnd = last.stockClose.toBigDecimal()
    val benchmarkStart = first.benchmarkClose.toBigDecimal()
    val benchmarkEnd = last.benchmarkClose.toBigDecimal()
    fun ratio(numerator: BigDecimal, denominator: BigDecimal) =
        (numerator * BigDecimal.valueOf(100)).divide(denominator, scale, RoundingMode.HALF_UP)
    return FollowupReturns(
        ratio(stockEnd - stockStart, stockStart),
        ratio(benchmarkEnd - benchmarkStart, benchmarkStart),
        ratio(stockEnd * benchmarkStart - benchmarkEnd * stockStart, stockStart * benchmarkStart),
    )
}

private fun BigDecimal.amount(): String = stripTrailingZeros().let {
    if (it.scale() < 2) it.setScale(2).toPlainString() else it.toPlainString()
}

private fun List<BigDecimal>.meanAmount(): String? =
    takeIf { it.isNotEmpty() }?.let {
        val total = it.sumOf { value -> value }
        total.divide(it.size.toBigDecimal(), maxOf(2, total.scale()), RoundingMode.HALF_UP).amount()
    }

private fun BigDecimal.percentageOf(base: BigDecimal): String =
    (this * BigDecimal.valueOf(100)).divide(base, 2, RoundingMode.HALF_UP).toPlainString()

private val shanghai = ZoneId.of("Asia/Shanghai")
private val closeReportingCutoff = LocalTime.of(16, 15)
private fun shanghaiDay(epochMillis: Long) = Instant.ofEpochMilli(epochMillis).atZone(shanghai).toLocalDate()

private fun latestCompletedShanghaiDay(epochMillis: Long): LocalDate {
    val local = Instant.ofEpochMilli(epochMillis).atZone(shanghai)
    return if (local.toLocalTime() < closeReportingCutoff) local.toLocalDate().minusDays(1) else local.toLocalDate()
}

private val systemModes = setOf("PAPER", "LIVE")
private val triStates = setOf("YES", "NO", "UNKNOWN")
private val signalStatuses = setOf("TAKEN", "SKIPPED", "UNFILLED", "PENDING")
private val systemSymbol = Regex("(?:sh|sz|bj)?[0-9]{6}")
private val systemInteger = Regex("[0-9]+")
private val systemDecimal = Regex("[0-9]{1,16}(?:\\.[0-9]{1,8})?")
private val sessionDate = Regex("[0-9]{4}-[0-9]{2}-[0-9]{2}")
private const val maxCalendarTimestamp = 253_402_300_799_999L

private fun parseResearch(body: JsonObject): ResearchInput = with(body) {
    onlyFields("clientId", "mode", "symbol", "name", "business", "whyNow", "counterEvidence", "invalidation",
        "sourceUrl", "sourceAt", "sourceKind", "discovery", "entryCondition", "withinPlan", "action",
        "sector", "themes", "planId")
    ResearchInput(
        clientId = clientId(), mode = mode(), symbol = symbol(), name = text("name", 160),
        business = text("business"), whyNow = text("whyNow"), counterEvidence = text("counterEvidence"),
        invalidation = text("invalidation"), sourceUrl = url("sourceUrl"), sourceAt = timestamp("sourceAt"),
        sourceKind = choice("sourceKind", "PUBLISHED", "SCHEDULED", "RUMOR"),
        discovery = choice("discovery", "WATCHLIST", "ANNOUNCEMENT", "GAINERS", "RECOMMENDATION", "OTHER"),
        entryCondition = text("entryCondition"), withinPlan = choice("withinPlan", triStates),
        action = choice("action", "OBSERVE", "PLAN", "PASS"),
        sector = text("sector", 160, ""), themes = themes(), planId = optionalId("planId"),
    )
}

private fun parseDecision(body: JsonObject): HoldingDecisionInput = with(body) {
    onlyFields("clientId", "mode", "planId", "ledgerVersion", "thesisValid", "newEvidence", "sourceUrl",
        "invalidationTriggered", "wouldEnterNow", "decision", "adherence", "reason")
    val adherence = choice("adherence", "FOLLOW", "EVIDENCE_CHANGE", "UNEXPLAINED")
    val evidence = text("newEvidence", default = "")
    val sourceUrl = url("sourceUrl", optional = true)
    require(adherence != "EVIDENCE_CHANGE" || (evidence.isNotEmpty() && sourceUrl.isNotEmpty())) {
        "因证据改变判断时，须补齐新证据及来源链接"
    }
    HoldingDecisionInput(
        clientId = clientId(), mode = mode(), planId = id("planId"), ledgerVersion = integer("ledgerVersion"),
        thesisValid = choice("thesisValid", triStates), newEvidence = evidence, sourceUrl = sourceUrl,
        invalidationTriggered = choice("invalidationTriggered", triStates),
        wouldEnterNow = choice("wouldEnterNow", triStates),
        decision = choice("decision", "KEEP", "REDUCE", "EXIT", "REASSESS"), adherence = adherence,
        reason = text("reason"),
    )
}

private fun parseOrderContext(body: JsonObject): OrderContextInput = with(body) {
    onlyFields("clientId", "mode", "planId", "ledgerVersion", "fillIds", "orderKey", "kind", "origin", "reason")
    val fills = array("fillIds", 500).map { it.strictLong("fillIds") }
    require(fills.isNotEmpty() && fills.all { it > 0 } && fills.distinct().size == fills.size) {
        "需选择一项或多项不同的成交"
    }
    OrderContextInput(
        clientId = clientId(), mode = mode(), planId = id("planId"), ledgerVersion = integer("ledgerVersion"),
        fillIds = fills.sorted(), orderKey = text("orderKey", 160),
        kind = choice("kind", "ENTRY", "ADD", "EXIT", "REBALANCE"),
        origin = choice("origin", "PLANNED", "SPONTANEOUS"), reason = text("reason"),
    )
}

private fun parsePortfolio(body: JsonObject): PortfolioRiskInput = with(body) {
    onlyFields("clientId", "mode", "asOf", "equity", "cash", "fullAccountConfirmed", "positions", "proposedBuy")
    val confirmed = boolean("fullAccountConfirmed")
    require(confirmed) { "须确认录入完整账户快照" }
    val equity = decimal("equity")
    val cash = decimal("cash")
    val positions = array("positions", 200).map { parseRiskPosition(it.objectValue("positions")) }
    require(positions.distinctBy { it.symbol }.size == positions.size) { "完整快照中同一证券只填一行" }
    val impliedEquity = cash.toBigDecimal() + positions.sumOf { it.value() }
    val reportedEquity = equity.toBigDecimal()
    require((impliedEquity - reportedEquity).abs() <= BigDecimal("0.01") &&
        (reportedEquity.signum() > 0 || impliedEquity.signum() == 0)) {
        "权益应与现金和全部持仓市值之和一致，允许一分钱差额"
    }
    val proposedBuy = get("proposedBuy")?.takeUnless { it.isJsonNull }
        ?.let { parseRiskPosition(it.objectValue("proposedBuy")) }
    proposedBuy?.let { buy ->
        require(buy.shares % 100 == 0) { "拟买入数量须按100股整手填写" }
        require(buy.stopPrice?.toBigDecimal()?.let { it < buy.price.toBigDecimal() } != false) {
            "拟买入止损参考价须低于拟买价"
        }
        val fee = buy.feesBuffer.toBigDecimal()
        require(buy.value() + fee <= cash.toBigDecimal() && fee < reportedEquity) {
            "现金须覆盖拟买入金额和费用缓冲"
        }
        positions.firstOrNull { it.symbol == buy.symbol }?.let { existing ->
            require(existing.sector == buy.sector && existing.themes.toSet() == buy.themes.toSet()) {
                "同一证券的拟买入与现有持仓须使用相同的行业和主题"
            }
        }
    }
    PortfolioRiskInput(
        clientId = clientId(), mode = mode(), asOf = timestamp("asOf"), equity = equity, cash = cash,
        fullAccountConfirmed = confirmed, positions = positions, proposedBuy = proposedBuy,
    )
}

private fun parseRiskPosition(body: JsonObject): RiskPositionInput = with(body) {
    onlyFields("symbol", "name", "sector", "themes", "shares", "price", "stopPrice", "feesBuffer", "planId")
    val shares = integer("shares")
    require(shares in 1..Int.MAX_VALUE.toLong()) { "股数须为可记录的正整数" }
    RiskPositionInput(
        symbol = symbol(), name = text("name", 160), sector = text("sector", 160, ""), themes = themes(),
        shares = shares.toInt(), price = decimal("price", positive = true),
        stopPrice = get("stopPrice")?.takeUnless { it.isJsonNull }?.let { decimal("stopPrice", positive = true) },
        feesBuffer = decimal("feesBuffer"), planId = optionalId("planId"),
    )
}

private fun parseRule(body: JsonObject): SystemRuleInput = with(body) {
    onlyFields("clientId", "version", "title", "entryRule", "exitRule", "sizingRule", "costRule",
        "validationStart", "benchmark")
    val benchmark = text("benchmark", 8, "sh000300")
    require(benchmark == "sh000300") { "固定后续观察基准为沪深300" }
    SystemRuleInput(
        clientId = clientId(), version = text("version", 160), title = text("title", 160),
        entryRule = text("entryRule"), exitRule = text("exitRule"), sizingRule = text("sizingRule"),
        costRule = text("costRule"), validationStart = timestamp("validationStart"), benchmark = benchmark,
    )
}

private fun parseSignal(body: JsonObject): SignalInput = with(body) {
    onlyFields("clientId", "mode", "ruleVersion", "symbol", "signalAt", "phase", "regime", "status", "reason", "planId")
    SignalInput(
        clientId = clientId(), mode = mode(), ruleVersion = text("ruleVersion", 160), symbol = symbol(),
        signalAt = timestamp("signalAt"), phase = choice("phase", "DEVELOPMENT", "VALIDATION"),
        regime = choice("regime", "UP", "DOWN", "RANGE", "UNKNOWN"), status = choice("status", signalStatuses),
        reason = text("reason"), planId = optionalId("planId"),
    )
}

private fun parseSignalUpdate(body: JsonObject): SignalUpdateInput = with(body) {
    onlyFields("clientId", "mode", "signalId", "status", "reason", "planId")
    SignalUpdateInput(clientId(), mode(), id("signalId"), choice("status", signalStatuses), text("reason"), optionalId("planId"))
}

private fun parseFollowup(body: JsonObject): FixedFollowupInput = with(body) {
    onlyFields("clientId", "mode", "planId", "ledgerVersion", "sourceUrl", "samePriceBasisConfirmed",
        "consecutiveSessionsConfirmed", "points")
    val consecutive = boolean("consecutiveSessionsConfirmed")
    require(consecutive) { "请确认是从卖出日开始连续的21个共同交易日" }
    val points = array("points", 21).map { entry ->
        with(entry.objectValue("points")) {
            onlyFields("date", "stockClose", "benchmarkClose")
            val date = text("date", 10)
            require(sessionDate.matches(date)) { "请填写YYYY-MM-DD格式的交易日期" }
            try {
                require(LocalDate.parse(date).year > 0) { "交易日期无效" }
            } catch (e: DateTimeException) {
                throw IllegalArgumentException("交易日期无效", e)
            }
            FollowupPoint(date, decimal("stockClose", positive = true), decimal("benchmarkClose", positive = true))
        }
    }
    require(points.size == 21 && points.zipWithNext().all { (a, b) -> a.date < b.date }) {
        "须按先后顺序填写21个不同的共同交易日"
    }
    FixedFollowupInput(clientId(), mode(), id("planId"), integer("ledgerVersion"), url("sourceUrl"),
        boolean("samePriceBasisConfirmed"), consecutive, points)
}

private fun JsonObject.onlyFields(vararg fields: String) {
    require(keySet().all { it in fields }) { "请求含有不支持的字段" }
}

private fun JsonElement?.strictText(key: String, max: Int, allowEmpty: Boolean): String {
    require(this != null && isJsonPrimitive && asJsonPrimitive.isString) { "参数 $key 须为字符串" }
    return asString.trim().also {
        require((allowEmpty || it.isNotEmpty()) && it.length <= max) { "参数 $key 为空或过长" }
    }
}

private fun JsonObject.text(key: String, max: Int = 4000, default: String? = null): String =
    if (!has(key) && default != null) default else get(key).strictText(key, max, default != null)

private fun JsonObject.clientId() = text("clientId", 128)
private fun JsonObject.mode() = choice("mode", systemModes)

private fun JsonObject.symbol(): String {
    val raw = text("symbol", 8).lowercase()
    require(systemSymbol.matches(raw)) { "请输入六位证券代码，可带 sh、sz 或 bj 前缀" }
    return AShareMarket.toSymbol(raw)
}

private fun JsonObject.choice(key: String, values: Set<String>): String = text(key, 32).also {
    require(it in values) { "参数 $key 含有不支持的选项" }
}

private fun JsonObject.choice(key: String, vararg values: String) = choice(key, values.toSet())

private fun JsonElement?.strictLong(key: String): Long {
    require(this != null && isJsonPrimitive && asJsonPrimitive.isNumber && systemInteger.matches(asString)) {
        "参数 $key 须为非负整数"
    }
    return asString.toLongOrNull() ?: throw IllegalArgumentException("参数 $key 超出范围")
}

private fun JsonObject.integer(key: String) = get(key).strictLong(key)

private fun JsonObject.id(key: String) = integer(key).also {
    require(it > 0) { "参数 $key 须为有效编号" }
}

private fun JsonObject.optionalId(key: String): Long? =
    if (!has(key) || get(key).isJsonNull) null else id(key)

private fun JsonObject.timestamp(key: String) = integer(key).also {
    require(it in 1..maxCalendarTimestamp) { "参数 $key 须为有效时间戳（毫秒）" }
}

private fun JsonObject.decimal(key: String, positive: Boolean = false): String = text(key, 25).also {
    require(systemDecimal.matches(it) && (!positive || it.toBigDecimal().signum() > 0)) {
        "参数 $key 须为范围内的十进制字符串"
    }
}

private fun JsonObject.boolean(key: String): Boolean {
    val value = get(key)
    require(value != null && value.isJsonPrimitive && value.asJsonPrimitive.isBoolean) { "参数 $key 须为布尔值" }
    return value.asBoolean
}

private fun JsonObject.array(key: String, maxSize: Int): List<JsonElement> {
    val value = get(key)
    require(value != null && value.isJsonArray && value.asJsonArray.size() <= maxSize) { "参数 $key 须为限长数组" }
    return value.asJsonArray.toList()
}

private fun JsonObject.themes(): List<String> {
    if (!has("themes")) return emptyList()
    return array("themes", 24).map { it.strictText("themes", 160, false) }.distinct()
}

private fun JsonElement.objectValue(key: String): JsonObject {
    require(isJsonObject) { "参数 $key 须为 JSON 对象" }
    return asJsonObject
}

private fun JsonObject.url(key: String, optional: Boolean = false): String {
    val raw = text(key, 2048, if (optional) "" else null)
    if (optional && raw.isEmpty()) return raw
    val uri = try {
        URI(raw)
    } catch (e: URISyntaxException) {
        throw IllegalArgumentException("请输入有效的 HTTP(S) 来源链接", e)
    }
    require(uri.scheme?.lowercase() in setOf("http", "https") && uri.host != null && uri.userInfo == null &&
        (uri.port == -1 || uri.port in 1..65535)) { "请输入有效的 HTTP(S) 来源链接" }
    return raw
}
