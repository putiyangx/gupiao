package terminal

import com.example.domain.journal.TradeFeeInput
import com.example.domain.journal.TradeFillInput
import com.example.domain.journal.TradePlanInput
import com.example.domain.journal.TradeReviewInput
import com.example.domain.system.*
import com.google.gson.JsonObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.sql.DriverManager
import java.time.Instant
import java.time.LocalDate

class SystemStoreTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun researchKeepsSourceProvenanceAndRetryIdentityAcrossModes() = withSystem {
        val plan = plan("research-plan")
        val input = research().copy(planId = plan)
        val id = system.createResearch(json(input))
        assertEquals(id, system.createResearch(json(input)))
        assertThrows(Conflict::class.java) { system.createResearch(json(input.copy(whyNow = "不同理由"))) }
        assertTrue(system.snapshot("LIVE").research.isEmpty())
        assertThrows(Missing::class.java) {
            system.createResearch(json(input.copy(clientId = "live", mode = "LIVE")))
        }
        assertThrows(IllegalArgumentException::class.java) {
            system.createResearch(json(input.copy(clientId = "bad", sourceUrl = "javascript:alert(1)")))
        }
        assertThrows(IllegalArgumentException::class.java) {
            system.createResearch(json(input.copy(clientId = "future", sourceAt = now + 1)))
        }
        assertThrows(IllegalArgumentException::class.java) {
            system.createResearch(json(input.copy(clientId = "empty", sourceUrl = " ")))
        }
        assertThrows(IllegalArgumentException::class.java) {
            system.createResearch(json(input.copy(clientId = "type")).apply { addProperty("sourceAt", now.toString()) })
        }
        assertThrows(IllegalArgumentException::class.java) {
            system.createResearch(json(input.copy(clientId = "extra")).apply { addProperty("recordedAt", now) })
        }
        system.createResearch(json(input.copy(clientId = "scheduled", sourceAt = now + 1, sourceKind = "SCHEDULED")))
        assertEquals(setOf("SCHEDULED", "PUBLISHED"), system.snapshot("PAPER").research.map { it.input.sourceKind }.toSet())
    }

    @Test fun decisionBindsCurrentLedgerAndRetryCannotCreateAnotherDecision() = withSystem {
        val plan = plan("decision-plan")
        val input = HoldingDecisionInput("decision", "PAPER", plan, 0, "YES", "", "",
            "NO", "UNKNOWN", "KEEP", "FOLLOW", "等待证据")
        assertThrows(IllegalArgumentException::class.java) {
            system.addDecision(json(input.copy(adherence = "EVIDENCE_CHANGE")))
        }
        val id = system.addDecision(json(input))
        fill(plan, "decision-buy", "BUY", 100, "10")
        assertEquals(id, system.addDecision(json(input)))
        assertThrows(Conflict::class.java) { system.addDecision(json(input.copy(clientId = "another"))) }
        assertEquals(0L, system.snapshot("PAPER").decisions.single().input.ledgerVersion)
        assertEquals(1L, journal.snapshot("PAPER").plans.single().ledgerVersion)
    }

    @Test fun frequencyGroupsSplitFillsAndReadsCurrentFeeAndVoidFacts() = withSystem {
        val id = plan("order-plan")
        val first = fill(id, "order-first", "BUY", 50, "10.01", at = now - 2, fees = null)
        val split = fill(id, "order-split", "BUY", 50, "10.02", at = now - 1, fees = "0.02")
        val sell = fill(id, "order-sell", "SELL", 100, "11", fees = "0.03")
        val entry = OrderContextInput("entry", "PAPER", id, 3, listOf(first, split), "broker-1",
            "ENTRY", "PLANNED", "同一委托")
        system.annotateOrder(json(entry))
        assertThrows(Conflict::class.java) {
            system.annotateOrder(json(entry.copy(clientId = "mixed-side", fillIds = listOf(sell), kind = "EXIT")))
        }
        assertThrows(Conflict::class.java) {
            system.annotateOrder(json(entry.copy(clientId = "mixed-origin", fillIds = listOf(split), origin = "SPONTANEOUS")))
        }
        assertEquals(1, system.snapshot("PAPER").frequency.orderCount)
        assertEquals(1, system.snapshot("PAPER").frequency.unclassifiedFillCount)
        val period = system.snapshot("PAPER", now - 2, now).frequency
        assertEquals(2, period.activeFillCount)
        assertEquals(1, period.entryCount)
        assertEquals(1, period.unknownFeeCount)
        assertEquals("0.02", period.knownFees)
        assertEquals("1001.50", period.tradedValue)
        journal.updateFees(id, first, json(TradeFeeInput("confirm-fee", "0.004", "核对单据")))
        journal.voidFill(id, sell, "录入错误")
        val updated = system.snapshot("PAPER").frequency
        assertEquals(2, updated.activeFillCount)
        assertEquals(1, updated.orderCount)
        assertEquals(0, updated.unknownFeeCount)
        assertEquals("0.024", updated.knownFees)
        system.annotateOrder(json(entry.copy(clientId = "corrected", ledgerVersion = 5, origin = "SPONTANEOUS")))
        val corrected = system.snapshot("PAPER")
        assertEquals(2, corrected.orderContexts.size)
        assertEquals(1, corrected.frequency.spontaneousCount)
        assertEquals(0, corrected.frequency.plannedCount)
    }

    @Test fun orderKeysMayRepeatAcrossDifferentPlans() = withSystem {
        val first = plan("first")
        val second = plan("second")
        val fill1 = fill(first, "first-buy", "BUY", 100, "10")
        val fill2 = fill(second, "second-buy", "BUY", 100, "10")
        val input = OrderContextInput("entry-1", "PAPER", first, 1, listOf(fill1), "daily-id",
            "ENTRY", "PLANNED", "首笔委托")
        system.annotateOrder(json(input))
        system.annotateOrder(json(input.copy(clientId = "entry-2", planId = second, fillIds = listOf(fill2))))
        assertEquals(2, system.snapshot("PAPER").frequency.orderCount)
    }

    @Test fun portfolioUsesExplicitCashAndShowsUnknownAndOverlappingExposure() = withSystem {
        val id = plan("portfolio-plan")
        fill(id, "portfolio-buy", "BUY", 100, "10")
        val existing = RiskPositionInput("600519", "甲", "A", listOf("T1", "T2"), 100, "10.01", "9", "0.01", id)
        val unknown = RiskPositionInput("000001", "乙", "", listOf("T1"), 200, "5", null, "0")
        val proposal = RiskPositionInput("300750", "丙", "B", listOf("T2"), 100, "9", "8.25", "2.25")
        val input = PortfolioRiskInput("account", "PAPER", now, "4000", "1999", true, listOf(existing, unknown), proposal)
        system.savePortfolio(json(input))
        val risk = system.snapshot("PAPER").portfolios.single()
        assertEquals("101.01", risk.before.knownStopRisk)
        assertEquals("2001.00", risk.before.themes.single { it.label == "T1" }.value)
        assertEquals("50.03", risk.before.themes.single { it.label == "T1" }.equityPct)
        assertEquals(1, risk.before.unknownRiskCount)
        assertEquals(1, risk.before.unplannedCount)
        val after = requireNotNull(risk.after)
        assertEquals("1096.75", after.cash)
        assertEquals("3997.75", after.equity)
        assertEquals("178.26", after.knownStopRisk)
        assertEquals(2, after.unplannedCount)
        assertThrows(IllegalArgumentException::class.java) { system.savePortfolio(json(input.copy(clientId = "equity", equity = "4000.02"))) }
        assertThrows(IllegalArgumentException::class.java) { system.savePortfolio(json(input.copy(clientId = "partial", fullAccountConfirmed = false))) }
        assertThrows(IllegalArgumentException::class.java) { system.savePortfolio(json(input.copy(clientId = "cash", proposedBuy = proposal.copy(shares = 300)))) }
        assertThrows(Conflict::class.java) {
            system.savePortfolio(json(input.copy(clientId = "shares", positions = listOf(existing.copy(shares = 99), unknown), equity = "3989.99")))
        }
    }

    @Test fun prospectiveValidationKeepsSkippedAndMissingFeeSamplesVisible() = withSystem {
        val rule = SystemRuleInput("rule", "breakout.1", "规则", "进场", "退出", "仓位", "成本", now)
        system.createRule(json(rule))
        assertThrows(Conflict::class.java) { system.createRule(json(rule.copy(clientId = "same-version"))) }
        val win = plan("win")
        val unknownFees = plan("unknown-fees", symbol = "000001")
        val loss = plan("loss", symbol = "600001")
        val retro = plan("retro", symbol = "300750")
        val skip = SignalInput("skip", "PAPER", rule.version, "600000", now, "VALIDATION", "RANGE", "SKIPPED", "跳过")
        val skipId = system.recordSignal(json(skip))
        assertThrows(IllegalArgumentException::class.java) {
            system.recordSignal(json(skip.copy(clientId = "no-plan", status = "TAKEN")))
        }
        assertThrows(IllegalArgumentException::class.java) {
            system.updateSignal(json(SignalUpdateInput("no-plan-update", "PAPER", skipId, "TAKEN", "无计划")))
        }
        assertThrows(Conflict::class.java) { system.recordSignal(json(skip.copy(clientId = "duplicate"))) }
        assertThrows(IllegalArgumentException::class.java) {
            system.recordSignal(json(skip.copy(clientId = "old", signalAt = now - 1)))
        }
        val winSignal = system.recordSignal(json(skip.copy(clientId = "win-signal", symbol = "600519",
            status = "PENDING", planId = win)))
        system.recordSignal(json(skip.copy(clientId = "unknown-signal", symbol = "000001",
            status = "TAKEN", planId = unknownFees)))
        system.recordSignal(json(skip.copy(clientId = "loss-signal", symbol = "600001",
            status = "TAKEN", planId = loss)))
        now += 1000
        assertThrows(Conflict::class.java) {
            system.recordSignal(json(skip.copy(clientId = "double-count", symbol = "600519", signalAt = now,
                planId = win, status = "TAKEN")))
        }
        fill(win, "win-buy", "BUY", 100, "10", fees = "1")
        fill(win, "win-sell", "SELL", 100, "11", fees = "2")
        fill(unknownFees, "unknown-buy", "BUY", 100, "10", fees = null)
        fill(unknownFees, "unknown-sell", "SELL", 100, "9")
        fill(loss, "loss-buy", "BUY", 100, "10", fees = "1")
        fill(loss, "loss-sell", "SELL", 100, "9.5", fees = "1")
        fill(retro, "retro-buy", "BUY", 100, "10")
        fill(retro, "retro-sell", "SELL", 100, "12")
        val beforeStatusUpdate = system.snapshot("PAPER")
        val effective = beforeStatusUpdate.signals.single { it.id == winSignal }
        assertEquals("PENDING", effective.input.status)
        assertEquals("TAKEN", effective.status)
        val waiting = beforeStatusUpdate.validation.single()
        assertEquals(0, waiting.netSampleCount)
        assertEquals(3, waiting.pendingReviewCount)
        assertEquals(1, waiting.missingFeesCount)
        journal.saveReview(win, json(TradeReviewInput("YES", "按规则成交", "复核成本", 2)))
        journal.saveReview(loss, json(TradeReviewInput("YES", "按规则止损", "复核成本", 2)))
        system.updateSignal(json(SignalUpdateInput("take-win", "PAPER", winSignal, "TAKEN", "成交")))
        assertThrows(Conflict::class.java) {
            system.updateSignal(json(SignalUpdateInput("erase-win", "PAPER", winSignal, "SKIPPED", "改成跳过")))
        }
        now++
        system.recordSignal(json(skip.copy(clientId = "retro-signal", symbol = "300750",
            status = "TAKEN", planId = retro)))
        val snapshot = system.snapshot("PAPER")
        val result = snapshot.validation.single()
        assertEquals(5, result.signalCount)
        assertEquals(4, result.takenCount)
        assertEquals(1, result.skippedCount)
        assertEquals(1, result.missingFeesCount)
        assertEquals(1, result.pendingReviewCount)
        assertEquals(1, result.retrospectiveCount)
        assertEquals(2, result.netSampleCount)
        assertEquals("22.50", result.averageNetPnl)
        assertEquals("97.00", result.averageWin)
        assertEquals("-52.00", result.averageLoss)
        assertEquals(1, result.lossCount)
        journal.setExclusion(loss, "数据口径不明")
        val excluded = system.snapshot("PAPER").validation.single()
        assertEquals(1, excluded.excludedCount)
        assertEquals(1, excluded.netSampleCount)
        assertEquals(1, snapshot.signals.single { it.id == winSignal }.updates.size)
        assertTrue(system.snapshot("LIVE").signals.isEmpty())
    }

    @Test fun attachingWinningPlanAfterItsExecutionDoesNotCountAsProspectiveEvidence() = withSystem {
        val rule = SystemRuleInput("rule", "breakout.1", "规则", "进场", "退出", "仓位", "成本", now)
        system.createRule(json(rule))
        val id = plan("late-association")
        val signal = system.recordSignal(json(SignalInput("signal", "PAPER", rule.version, "600519",
            now, "VALIDATION", "UP", "PENDING", "先登记等待")))
        now += 1000
        fill(id, "winner-buy", "BUY", 100, "10")
        fill(id, "winner-sell", "SELL", 100, "15")
        journal.saveReview(id, json(TradeReviewInput("YES", "复盘完成", "保留入场规则", 2)))
        now += 1000
        system.updateSignal(json(SignalUpdateInput("attach-winner", "PAPER", signal, "TAKEN", "补关联", id)))
        val snapshot = system.snapshot("PAPER")
        assertTrue(snapshot.signals.single().retrospective)
        val result = snapshot.validation.single()
        assertEquals(1, result.closedCount)
        assertEquals(1, result.retrospectiveCount)
        assertEquals(0, result.netSampleCount)
        assertNull(result.averageNetPnl)
    }

    @Test fun followupRequiresReviewAndShanghaiExitDateAndUsesOnlyFixedEndpoints() = withSystem {
        val exitDate = LocalDate.parse("2026-07-01")
        val first = Instant.parse("2026-06-30T16:01:00Z").toEpochMilli()
        val observationTime = now
        now = first - 200_000_000
        val id = plan("followup-plan")
        val rule = SystemRuleInput("rule", "breakout.1", "规则", "进场", "退出", "仓位", "成本", now)
        system.createRule(json(rule))
        system.recordSignal(json(SignalInput("signal", "PAPER", rule.version, "600519",
            now, "VALIDATION", "UP", "TAKEN", "按规则登记", id)))
        now = observationTime
        fill(id, "followup-buy", "BUY", 100, "10", at = first - 90_000_000)
        fill(id, "followup-sell", "SELL", 100, "11", at = first)
        val points = generateSequence(exitDate) { it.plusDays(1) }
            .filter { it.dayOfWeek.value <= 5 }.take(21).mapIndexed { index, date ->
                FollowupPoint(date.toString(), when (index) { 0 -> "10"; 20 -> "11"; else -> "50" },
                    if (index == 20) "204" else "200")
            }.toList()
        val input = FixedFollowupInput("outcome", "PAPER", id, 2, "https://example.com/prices", true, true, points)
        assertThrows(Conflict::class.java) { system.saveFollowup(json(input)) }
        journal.saveReview(id, json(TradeReviewInput("YES", "记录过程", "保留规则", 2)))
        assertThrows(IllegalArgumentException::class.java) {
            system.saveFollowup(json(input.copy(points = points.reversed())))
        }
        assertThrows(IllegalArgumentException::class.java) {
            system.saveFollowup(json(input.copy(consecutiveSessionsConfirmed = false)))
        }
        now = Instant.parse("2026-07-29T08:14:59Z").toEpochMilli()
        assertThrows(IllegalArgumentException::class.java) { system.saveFollowup(json(input)) }
        now = Instant.parse("2026-07-29T08:15:00Z").toEpochMilli()
        system.saveFollowup(json(input))
        val result = system.snapshot("PAPER").followups.single()
        assertEquals("10.00", result.stockReturnPct)
        assertEquals("2.00", result.benchmarkReturnPct)
        assertEquals("8.00", result.excessPct)
        assertEquals("8.00", system.snapshot("PAPER").validation.single().averagePostExitExcessPct)
        val nearHalfCent = points.mapIndexed { index, point ->
            when (index) {
                0 -> point.copy(stockClose = "8000000000000000", benchmarkClose = "200")
                20 -> point.copy(stockClose = "8000399999999999.99999999", benchmarkClose = "200")
                else -> point
            }
        }
        system.saveFollowup(json(input.copy(clientId = "rounding-edge", points = nearHalfCent)))
        assertEquals("0.00", system.snapshot("PAPER").followups.first().stockReturnPct)
        system.saveFollowup(json(input.copy(clientId = "different-basis", samePriceBasisConfirmed = false)))
        assertNull(system.snapshot("PAPER").followups.single { it.input.clientId == "different-basis" }.excessPct)
        journal.updateFees(id, 1, json(TradeFeeInput("late-fee", "0.01", "成交费用修正")))
        assertEquals(0, system.snapshot("PAPER").validation.single().benchmarkSampleCount)
        assertNull(system.snapshot("PAPER").followups.single { it.input.clientId == "outcome" }.excessPct)
        assertThrows(Conflict::class.java) { system.saveFollowup(json(input.copy(clientId = "stale"))) }
    }

    @Test fun migrationFromVersionTwoKeepsJournalAndReopensSystemRecords() {
        val path = temporary.root.toPath().resolve("v2.db")
        DriverManager.getConnection("jdbc:sqlite:$path").use { connection ->
            val schema = Store::class.java.getResource("/schema.sql")!!.readText()
            schema.split(';').map(String::trim).filter(String::isNotEmpty).forEach { connection.execute(it) }
            connection.migrateJournal()
            connection.execute("INSERT INTO journal_plans(client_id,mode,input,created_at,planned_risk) VALUES(?,?,?,?,?)",
                "legacy", "PAPER", gson.toJson(planInput("legacy")), 1L, "100")
            connection.execute("PRAGMA user_version=2")
        }
        Store(path).use { store ->
            val fixture = Fixture(store)
            assertEquals("legacy", fixture.journal.snapshot("PAPER").plans.single().input.clientId)
            fixture.system.createResearch(json(fixture.research()))
        }
        Store(path).use { store ->
            assertEquals(3, store.read { it.query("PRAGMA user_version") { row -> row.getInt(1) }.single() })
            assertEquals("research", TradingSystemStore(store).snapshot("PAPER").research.single().input.clientId)
        }
    }

    private fun withSystem(test: Fixture.() -> Unit) {
        Store(temporary.root.toPath().resolve("terminal.db")).use { Fixture(it).test() }
    }

    private class Fixture(store: Store) {
        var now = Instant.parse("2026-08-01T02:00:00Z").toEpochMilli()
        val journal = JournalStore(store) { now }
        val system = TradingSystemStore(store, journal) { now }
        fun plan(id: String, symbol: String = "600519") =
            journal.createPlan(json(planInput(id).copy(symbol = symbol)))
        fun research() = ResearchInput("research", "PAPER", "600519", "公司", "主营业务", "催化线索",
            "反面证据", "证伪条件", "https://example.com/disclosure", now, "PUBLISHED", "ANNOUNCEMENT",
            "入场条件", "UNKNOWN", "OBSERVE")
        fun fill(planId: Long, id: String, side: String, quantity: Int, price: String,
            at: Long = now, fees: String? = "0") =
            journal.addFill(planId, json(TradeFillInput(id, side, quantity, price, fees, at)))
    }

    companion object {
        private fun json(value: Any): JsonObject = gson.toJsonTree(value).asJsonObject
        private fun planInput(id: String) = TradePlanInput(id, "PAPER", "600519", "公司", "breakout.1",
            "交易逻辑", "证伪条件", "10", "9", 100, "100")
    }
}
