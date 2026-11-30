package terminal

import com.example.domain.journal.JournalFeeChange
import com.example.domain.journal.JournalFill
import com.example.domain.journal.JournalMethodStats
import com.example.domain.journal.JournalPlan
import com.example.domain.journal.JournalReview
import com.example.domain.journal.JournalSnapshot
import com.example.domain.journal.JournalStats
import com.example.domain.journal.TradeFeeInput
import com.example.domain.journal.TradeFillInput
import com.example.domain.journal.TradePlanInput
import com.example.domain.journal.TradeReviewInput
import com.example.domain.model.AShareMarket
import com.google.gson.JsonObject
import java.math.BigDecimal
import java.math.RoundingMode
import java.sql.Connection
import java.sql.ResultSet

internal fun Connection.migrateJournal() {
    execute("""
        CREATE TABLE journal_plans(
            id INTEGER PRIMARY KEY,
            client_id TEXT NOT NULL UNIQUE,
            mode TEXT NOT NULL CHECK(mode IN ('PAPER','LIVE')),
            input TEXT NOT NULL,
            created_at INTEGER NOT NULL,
            planned_risk TEXT NOT NULL,
            cancelled_at INTEGER,
            exclusion_reason TEXT,
            ledger_version INTEGER NOT NULL DEFAULT 0
        )
    """.trimIndent())
    execute("""
        CREATE TABLE journal_fills(
            id INTEGER PRIMARY KEY,
            plan_id INTEGER NOT NULL REFERENCES journal_plans(id),
            client_id TEXT NOT NULL UNIQUE,
            input TEXT NOT NULL,
            recorded_at INTEGER NOT NULL,
            voided_at INTEGER,
            void_reason TEXT
        )
    """.trimIndent())
    execute("""
        CREATE TABLE journal_fee_changes(
            id INTEGER PRIMARY KEY,
            fill_id INTEGER NOT NULL REFERENCES journal_fills(id),
            client_id TEXT NOT NULL UNIQUE,
            previous_fees TEXT,
            fees TEXT,
            reason TEXT NOT NULL,
            recorded_at INTEGER NOT NULL
        )
    """.trimIndent())
    execute("""
        CREATE TABLE journal_reviews(
            id INTEGER PRIMARY KEY,
            plan_id INTEGER NOT NULL REFERENCES journal_plans(id),
            ledger_version INTEGER NOT NULL,
            input TEXT NOT NULL,
            recorded_at INTEGER NOT NULL
        )
    """.trimIndent())
    execute("CREATE INDEX journal_plans_mode ON journal_plans(mode, id)")
    execute("CREATE INDEX journal_fills_plan ON journal_fills(plan_id, id)")
    execute("CREATE INDEX journal_fee_changes_fill ON journal_fee_changes(fill_id, id)")
    execute("CREATE INDEX journal_reviews_plan_version ON journal_reviews(plan_id, ledger_version, id)")
}

class JournalStore(private val store: Store, private val clock: () -> Long = System::currentTimeMillis) {
    fun snapshot(mode: String): JournalSnapshot {
        require(mode in journalModes) { "请选择模拟练习或实盘记录" }
        return store.read { db ->
            val plans = db.query("SELECT * FROM journal_plans WHERE mode=? ORDER BY id DESC", mode, map = ::planRow)
            if (plans.isEmpty()) return@read JournalSnapshot(mode)
            val fills = db.query("""
                SELECT f.* FROM journal_fills f JOIN journal_plans p ON p.id=f.plan_id
                WHERE p.mode=? ORDER BY f.id
            """.trimIndent(), mode) { it.getLong("plan_id") to fillRow(it) }
                .groupBy({ it.first }, { it.second })
            val fees = db.query("""
                SELECT c.* FROM journal_fee_changes c JOIN journal_fills f ON f.id=c.fill_id
                JOIN journal_plans p ON p.id=f.plan_id WHERE p.mode=? ORDER BY c.id
            """.trimIndent(), mode) { it.getLong("fill_id") to feeRow(it) }
                .groupBy({ it.first }, { it.second })
            val reviews = db.query("""
                SELECT r.* FROM journal_reviews r
                JOIN journal_plans p ON p.id=r.plan_id AND p.ledger_version=r.ledger_version
                WHERE p.mode=? AND r.id=(
                    SELECT MAX(id) FROM journal_reviews WHERE plan_id=p.id AND ledger_version=p.ledger_version
                )
            """.trimIndent(), mode) { it.getLong("plan_id") to reviewRow(it) }.toMap()

            val records = plans.map { plan ->
                val planFills = fills[plan.id].orEmpty().map { fill ->
                    val changes = fees[fill.id].orEmpty()
                    if (changes.isEmpty()) fill
                    else fill.copy(effectiveFees = changes.last().fees, feeChanges = changes)
                }
                plan.asJournalPlan(planFills, reviews[plan.id])
            }
            JournalSnapshot(mode, records, summarize(records))
        }
    }

    fun createPlan(body: JsonObject): Long {
        val input = parsePlan(body)
        return store.write { db ->
            db.query("SELECT * FROM journal_plans WHERE client_id=?", input.clientId, map = ::planRow)
                .singleOrNull()?.let { previous ->
                    rejectUnless(previous.input == input, "此计划请求编号已用于不同内容")
                    return@write previous.id
                }
            val entry = input.entryPrice.toBigDecimal()
            val stop = input.stopPrice.toBigDecimal()
            require(stop < entry) { "止损参考价须低于计划买价" }
            val risk = (entry - stop) * input.plannedShares.toBigDecimal()
            require(risk <= input.riskBudget.toBigDecimal()) {
                "计划风险 ${risk.money()} 元超过可承受亏损 ${input.riskBudget} 元"
            }
            db.execute(
                "INSERT INTO journal_plans(client_id,mode,input,created_at,planned_risk) VALUES(?,?,?,?,?)",
                input.clientId, input.mode, gson.toJson(input), clock(), risk.money(),
            )
            db.lastId()
        }
    }

    fun addFill(planId: Long, body: JsonObject): Long {
        val input = parseFill(body)
        return store.write { db ->
            db.query("SELECT * FROM journal_fills WHERE client_id=?", input.clientId) {
                it.getLong("plan_id") to fillRow(it)
            }.singleOrNull()?.let { (previousPlan, previousFill) ->
                rejectUnless(previousPlan == planId && previousFill.input == input, "此成交请求编号已用于不同内容")
                return@write previousFill.id
            }

            val plan = db.journalPlan(planId)
            val now = clock()
            require(input.executedAt <= now) { "成交时间不能晚于当前时间" }
            val fills = db.activeFills(planId)
            val shares = fills.remaining()
            rejectUnless(plan.cancelledAt == null, "此计划已取消")
            rejectUnless(fills.isEmpty() || shares > 0, "交易已清仓，请新建计划记录下一笔交易")
            rejectUnless(fills.lastOrNull()?.input?.executedAt?.let { it <= input.executedAt } != false,
                "成交须按实际发生的时间顺序追加")
            if (input.side == "SELL") {
                rejectUnless(input.quantity <= shares, "卖出股数不能超过剩余股数")
            } else {
                require(shares + input.quantity <= Int.MAX_VALUE.toLong()) { "剩余股数超出可记录范围" }
            }
            db.execute("INSERT INTO journal_fills(plan_id,client_id,input,recorded_at) VALUES(?,?,?,?)",
                planId, input.clientId, gson.toJson(input), now)
            val id = db.lastId()
            db.advanceLedger(planId)
            id
        }
    }

    fun voidFill(planId: Long, fillId: Long, reason: String) {
        val message = validatedReason(reason)
        store.write { db ->
            db.journalPlan(planId)
            val fill = db.journalFill(planId, fillId)
            if (fill.voidedAt != null) {
                rejectUnless(fill.voidReason == message, "该成交已撤销，原撤销原因已保留")
                return@write
            }
            val latest = db.query(
                "SELECT id FROM journal_fills WHERE plan_id=? AND voided_at IS NULL ORDER BY id DESC LIMIT 1",
                planId,
            ) { it.getLong("id") }.singleOrNull()
            rejectUnless(fillId == latest, "只能撤销最近一条有效成交")
            db.execute("UPDATE journal_fills SET voided_at=?,void_reason=? WHERE id=?", clock(), message, fillId)
            db.advanceLedger(planId)
        }
    }

    fun updateFees(planId: Long, fillId: Long, body: JsonObject) {
        val input = parseFees(body)
        store.write { db ->
            db.query("""
                SELECT c.*,f.plan_id FROM journal_fee_changes c JOIN journal_fills f ON f.id=c.fill_id
                WHERE c.client_id=?
            """.trimIndent(), input.clientId) { row ->
                Triple(row.getLong("plan_id"), row.getLong("fill_id"), feeRow(row))
            }.singleOrNull()?.let { (previousPlan, previousFill, change) ->
                rejectUnless(previousPlan == planId && previousFill == fillId &&
                    change.fees == input.fees && change.reason == input.reason, "此费用请求编号已用于不同内容")
                return@write
            }

            db.journalPlan(planId)
            val fill = db.journalFill(planId, fillId)
            rejectUnless(fill.voidedAt == null, "只能更正有效成交的费用")
            val latest = db.query("""
                SELECT * FROM journal_fee_changes WHERE fill_id=? ORDER BY id DESC LIMIT 1
            """.trimIndent(), fillId, map = ::feeRow).singleOrNull()
            val previousFees = if (latest == null) fill.input.fees else latest.fees
            db.execute("""
                INSERT INTO journal_fee_changes(fill_id,client_id,previous_fees,fees,reason,recorded_at)
                VALUES(?,?,?,?,?,?)
            """.trimIndent(), fillId, input.clientId, previousFees, input.fees, input.reason, clock())
            db.advanceLedger(planId)
        }
    }

    fun saveReview(planId: Long, body: JsonObject) {
        val input = parseReview(body)
        store.write { db ->
            val plan = db.journalPlan(planId)
            rejectUnless(input.ledgerVersion == plan.ledgerVersion, "成交记录已更新，请刷新后重新核对复盘")
            val fills = db.activeFills(planId)
            rejectUnless(plan.cancelledAt == null && fills.isNotEmpty() && fills.remaining() == 0L,
                "交易清仓后才能复盘")
            val previous = db.query("""
                SELECT * FROM journal_reviews WHERE plan_id=? AND ledger_version=? ORDER BY id DESC LIMIT 1
            """.trimIndent(), planId, input.ledgerVersion, map = ::reviewRow).singleOrNull()
            if (previous?.input == input) return@write
            db.execute("INSERT INTO journal_reviews(plan_id,ledger_version,input,recorded_at) VALUES(?,?,?,?)",
                planId, input.ledgerVersion, gson.toJson(input), clock())
        }
    }

    fun cancelPlan(planId: Long) {
        store.write { db ->
            val plan = db.journalPlan(planId)
            if (plan.cancelledAt != null) return@write
            rejectUnless(db.activeFills(planId).isEmpty(), "有有效成交的计划无法取消")
            db.execute("UPDATE journal_plans SET cancelled_at=? WHERE id=?", clock(), planId)
        }
    }

    fun setExclusion(planId: Long, reason: String) {
        val message = validatedReason(reason, required = false).ifEmpty { null }
        store.write { db ->
            if (db.execute("UPDATE journal_plans SET exclusion_reason=? WHERE id=?", message, planId) == 0)
                throw Missing("未找到交易计划")
        }
    }
}

private val journalModes = setOf("PAPER", "LIVE")
private val journalSymbol = Regex("(?:sh|sz|bj)?[0-9]{6}")
private val plainDecimal = Regex("[0-9]+(?:\\.[0-9]+)?")
private val unsignedInteger = Regex("[0-9]+")

private fun parsePlan(body: JsonObject): TradePlanInput {
    body.only("clientId", "mode", "symbol", "name", "method", "rationale", "invalidation",
        "entryPrice", "stopPrice", "plannedShares", "riskBudget", "evidence", "targetPrice")
    val mode = body.journalString("mode", 5)
    require(mode in journalModes) { "请选择模拟练习或实盘记录" }
    val symbol = body.journalString("symbol", 8).lowercase()
    require(journalSymbol.matches(symbol)) { "请输入六位证券代码，可带 sh、sz 或 bj 前缀" }
    return TradePlanInput(
        clientId = body.journalString("clientId", 128),
        mode = mode,
        symbol = AShareMarket.toSymbol(symbol),
        name = body.journalString("name", 160),
        method = body.journalString("method", 160),
        rationale = body.journalString("rationale", 4000),
        invalidation = body.journalString("invalidation", 4000),
        entryPrice = body.decimal("entryPrice", positive = true),
        stopPrice = body.decimal("stopPrice", positive = true),
        plannedShares = body.quantity("plannedShares"),
        riskBudget = body.decimal("riskBudget", positive = true),
        evidence = body.journalString("evidence", 4000, default = ""),
        targetPrice = body.optionalDecimal("targetPrice", positive = true),
    )
}

private fun parseFill(body: JsonObject): TradeFillInput {
    body.only("clientId", "side", "quantity", "price", "fees", "executedAt", "note")
    val side = body.journalString("side", 4)
    require(side == "BUY" || side == "SELL") { "请选择买入或卖出" }
    return TradeFillInput(
        clientId = body.journalString("clientId", 128),
        side = side,
        quantity = body.quantity("quantity"),
        price = body.decimal("price", positive = true),
        fees = body.optionalDecimal("fees", positive = false),
        executedAt = body.journalInteger("executedAt").also { require(it > 0) { "请输入有效的成交时间" } },
        note = body.journalString("note", 4000, default = ""),
    )
}

private fun parseFees(body: JsonObject): TradeFeeInput {
    body.only("clientId", "fees", "reason")
    require(body.has("fees")) { "请填写费用，或明确标记为待核实" }
    return TradeFeeInput(body.journalString("clientId", 128), body.optionalDecimal("fees", positive = false),
        body.journalString("reason", 4000))
}

private fun parseReview(body: JsonObject): TradeReviewInput {
    body.only("followedPlan", "lesson", "nextRule", "ledgerVersion")
    val decision = body.journalString("followedPlan", 8)
    require(decision in setOf("YES", "PARTLY", "NO", "UNSURE")) { "请选择是否按计划执行" }
    return TradeReviewInput(decision, body.journalString("lesson", 4000),
        body.journalString("nextRule", 4000), body.journalInteger("ledgerVersion"))
}

internal fun JsonObject.journalReason(): String {
    only("reason")
    return journalString("reason", 4000, allowEmpty = true)
}

private fun JsonObject.only(vararg fields: String) {
    require(keySet().all { it in fields }) { "请求含有不支持的字段" }
}

private fun JsonObject.journalString(key: String, max: Int, default: String? = null, allowEmpty: Boolean = false): String {
    val value = get(key)
    if (value == null && default != null) return default
    require(value != null && value.isJsonPrimitive && value.asJsonPrimitive.isString) { "参数 $key 须为字符串" }
    val text = value.asString.trim()
    require((allowEmpty || default != null || text.isNotEmpty()) && text.length <= max) { "参数 $key 为空或过长" }
    return text
}

private fun JsonObject.decimal(key: String, positive: Boolean): String {
    val value = journalString(key, 60)
    require(plainDecimal.matches(value)) { "参数 $key 须为普通十进制金额" }
    require(!positive || value.toBigDecimal().signum() > 0) { "参数 $key 须大于零" }
    return value
}

private fun JsonObject.optionalDecimal(key: String, positive: Boolean): String? =
    if (!has(key) || get(key).isJsonNull) null else decimal(key, positive)

private fun JsonObject.journalInteger(key: String): Long {
    val value = get(key)
    require(value != null && value.isJsonPrimitive && value.asJsonPrimitive.isNumber &&
        unsignedInteger.matches(value.asString)) { "参数 $key 须为非负整数" }
    return value.asString.toLongOrNull() ?: throw IllegalArgumentException("参数 $key 超出范围")
}

private fun JsonObject.quantity(key: String): Int = journalInteger(key).let {
    require(it in 1..Int.MAX_VALUE.toLong()) { "股数须为正整数且在可记录范围内" }
    it.toInt()
}

private fun validatedReason(reason: String, required: Boolean = true): String = reason.trim().also {
    require((!required || it.isNotEmpty()) && it.length <= 4000) { "请填写有效原因" }
}

private fun rejectUnless(condition: Boolean, message: String) {
    if (!condition) throw Conflict(message)
}

private data class StoredPlan(
    val id: Long,
    val input: TradePlanInput,
    val createdAt: Long,
    val plannedRisk: String,
    val cancelledAt: Long?,
    val exclusionReason: String?,
    val ledgerVersion: Long,
) {
    fun asJournalPlan(fills: List<JournalFill>, review: JournalReview?): JournalPlan {
        val active = fills.filter { it.voidedAt == null }
        val remaining = active.remaining().toInt()
        val status = when {
            cancelledAt != null -> "CANCELLED"
            active.isEmpty() -> "PLANNED"
            remaining > 0 -> "OPEN"
            else -> "CLOSED"
        }
        // Both clients capture execution times to the nearest second. Ties do not establish a prior plan.
        val retrospective = active.firstOrNull()?.let { createdAt / 1000 >= it.input.executedAt / 1000 } ?: false
        val allFeesKnown = active.all { it.effectiveFees != null }
        val net = if (status == "CLOSED" && allFeesKnown) {
            active.fold(BigDecimal.ZERO) { sum, fill ->
                val amount = fill.input.price.toBigDecimal() * fill.input.quantity.toBigDecimal()
                sum + (if (fill.input.side == "BUY") -amount else amount) -
                    checkNotNull(fill.effectiveFees).toBigDecimal()
            }
        } else null
        val ratio = net?.takeUnless { retrospective }?.divide(plannedRisk.toBigDecimal(), 2, RoundingMode.HALF_UP)
        val buys = active.filter { it.input.side == "BUY" }
        val shareCount = buys.sumOf { it.input.quantity.toLong() }
        val observations = buildList {
            if (retrospective) add("计划时间未早于首笔有效成交所在秒，按事后补录处理。")
            if (!allFeesKnown) add("有有效成交的费用尚待核实。")
            if (shareCount > input.plannedShares) add("累计买入 ${shareCount} 股，超过计划的 ${input.plannedShares} 股。")
            if (buys.any { it.input.price.toBigDecimal() > input.entryPrice.toBigDecimal() })
                add("有买入成交价高于计划买价。")
            if (active.any { it.input.side == "SELL" && it.input.price.toBigDecimal() <= input.stopPrice.toBigDecimal() })
                add("有卖出成交价达到或低于计划止损参考价。")
        }
        return JournalPlan(id, input, createdAt, status, plannedRisk, remaining, net?.money(), ratio?.toPlainString(),
            retrospective, observations, fills, review, exclusionReason, ledgerVersion)
    }
}

private fun Connection.journalPlan(id: Long): StoredPlan =
    query("SELECT * FROM journal_plans WHERE id=?", id, map = ::planRow)
        .singleOrNull() ?: throw Missing("未找到交易计划")

private fun Connection.journalFill(planId: Long, fillId: Long): JournalFill =
    query("SELECT * FROM journal_fills WHERE plan_id=? AND id=?", planId, fillId, map = ::fillRow)
        .singleOrNull() ?: throw Missing("未找到该计划下的成交")

private fun Connection.activeFills(planId: Long): List<JournalFill> =
    query("SELECT * FROM journal_fills WHERE plan_id=? AND voided_at IS NULL ORDER BY id", planId, map = ::fillRow)

private fun Connection.advanceLedger(planId: Long) {
    execute("UPDATE journal_plans SET ledger_version=ledger_version+1 WHERE id=?", planId)
}

private fun ResultSet.optionalLong(key: String): Long? = getLong(key).let { if (wasNull()) null else it }

private fun planRow(row: ResultSet) = StoredPlan(
    row.getLong("id"), gson.fromJson(row.getString("input"), TradePlanInput::class.java),
    row.getLong("created_at"), row.getString("planned_risk"), row.optionalLong("cancelled_at"),
    row.getString("exclusion_reason"), row.getLong("ledger_version"),
)

private fun fillRow(row: ResultSet): JournalFill {
    val input = gson.fromJson(row.getString("input"), TradeFillInput::class.java)
    return JournalFill(row.getLong("id"), input, row.getLong("recorded_at"), row.optionalLong("voided_at"),
        row.getString("void_reason"), input.fees)
}

private fun feeRow(row: ResultSet) = JournalFeeChange(
    row.getLong("id"), row.getString("client_id"), row.getString("previous_fees"),
    row.getString("fees"), row.getString("reason"), row.getLong("recorded_at"),
)

private fun reviewRow(row: ResultSet) =
    JournalReview(gson.fromJson(row.getString("input"), TradeReviewInput::class.java), row.getLong("recorded_at"))

private fun List<JournalFill>.remaining(): Long = sumOf { fill ->
    val quantity = fill.input.quantity.toLong()
    if (fill.input.side == "BUY") quantity else -quantity
}

private fun summarize(plans: List<JournalPlan>): JournalStats {
    val closed = plans.filter { it.status == "CLOSED" }
    val included = closed.filter { it.exclusionReason == null }
    val netSamples = included.mapNotNull { plan -> plan.netPnl?.toBigDecimal()?.let { plan.input.method to it } }
    val results = netSamples.map { it.second }
    val wins = results.count { it.signum() > 0 }
    val losses = results.count { it.signum() < 0 }
    val total = results.takeIf { it.isNotEmpty() }?.fold(BigDecimal.ZERO, BigDecimal::add)
    val reviews = included.filterNot { it.retrospective }.mapNotNull { it.review?.input?.followedPlan }
    val followed = reviews.count { it == "YES" }
    val partly = reviews.count { it == "PARTLY" }
    val notFollowed = reviews.count { it == "NO" }
    return JournalStats(
        closedCount = closed.size,
        netSampleCount = results.size,
        missingFeesCount = included.size - results.size,
        pendingReviewCount = included.count { it.review == null },
        excludedCount = closed.size - included.size,
        retrospectiveCount = included.count { it.retrospective },
        winCount = wins,
        lossCount = losses,
        breakevenCount = results.size - wins - losses,
        totalNetPnl = total?.money(),
        averageNetPnl = total?.average(results.size),
        winRatePct = percentage(wins, results.size),
        prospectiveReviewedCount = reviews.size,
        followedPlanCount = followed,
        partlyFollowedCount = partly,
        notFollowedCount = notFollowed,
        unsureReviewCount = reviews.count { it == "UNSURE" },
        disciplineRatePct = percentage(followed, followed + partly + notFollowed),
        methodStats = netSamples.groupBy({ it.first }, { it.second }).toSortedMap().map { (method, values) ->
            val sum = values.fold(BigDecimal.ZERO, BigDecimal::add)
            JournalMethodStats(method, values.size, sum.money(), sum.average(values.size))
        },
    )
}

// Keep any fractional precision present in the source amounts, with at least two decimal places.
private fun BigDecimal.money(): String = stripTrailingZeros().let {
    if (it.scale() < 2) it.setScale(2).toPlainString() else it.toPlainString()
}

private fun BigDecimal.average(count: Int): String =
    divide(count.toBigDecimal(), maxOf(scale(), 2), RoundingMode.HALF_UP).money()

private fun percentage(numerator: Int, denominator: Int): String? =
    if (denominator == 0) null else
        (numerator.toBigDecimal() * BigDecimal.valueOf(100))
            .divide(denominator.toBigDecimal(), 2, RoundingMode.HALF_UP).toPlainString()
