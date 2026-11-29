package terminal

import com.example.domain.journal.TradeFeeInput
import com.example.domain.journal.TradeFillInput
import com.example.domain.journal.TradePlanInput
import com.example.domain.journal.TradeReviewInput
import com.google.gson.JsonObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.sql.DriverManager
import java.sql.SQLException
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class JournalStoreTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun partialSalesStayOpenAndOnlyFullExitProducesNetPnl() = withJournal {
        val id = create()
        fill(id, "buy", "BUY", 100, "10", "5")
        fill(id, "sale-40", "SELL", 40, "12", "2")
        val partial = plan(id)
        assertEquals("OPEN", partial.status)
        assertEquals(60, partial.remainingShares)
        assertNull(partial.netPnl)
        assertNull(partial.rMultiple)
        assertEquals(0, journal.snapshot("PAPER").stats.closedCount)
        fill(id, "sale-60", "SELL", 60, "11", "3")
        val closed = plan(id)
        assertEquals("CLOSED", closed.status)
        assertEquals(0, closed.remainingShares)
        assertEquals("100.00", closed.plannedRisk)
        assertEquals("130.00", closed.netPnl)
        assertEquals("1.30", closed.rMultiple)
        assertEquals(3L, closed.ledgerVersion)
        val stats = journal.snapshot("PAPER").stats
        assertEquals(1, stats.netSampleCount)
        assertEquals("100.00", stats.winRatePct)
        assertEquals("130.00", stats.methodStats.single().averageNetPnl)
        assertThrows(Conflict::class.java) { fill(id, "new-buy", "BUY", 1, "10", "0") }
    }

    @Test fun feeCorrectionChangesNetAndInvalidatesReviewWhilePreservingAudit() = withJournal {
        val id = create()
        val buy = fill(id, "buy", "BUY", 100, "10", null)
        fill(id, "sell", "SELL", 100, "11", "0")
        val before = plan(id)
        assertNull(before.netPnl)
        assertEquals(1, journal.snapshot("PAPER").stats.missingFeesCount)
        assertEquals(0, journal.snapshot("PAPER").stats.netSampleCount)
        assertNull(journal.snapshot("PAPER").stats.totalNetPnl)

        val review = body(TradeReviewInput("PARTLY", "迟了几秒", "先写计划", before.ledgerVersion))
        journal.saveReview(id, review)
        val confirmFee = body(TradeFeeInput("first-fee", "2.25", "核对了清单"))
        journal.updateFees(id, buy, confirmFee)
        journal.updateFees(id, buy, confirmFee)
        val corrected = plan(id)
        assertEquals(3L, corrected.ledgerVersion)
        assertEquals("97.75", corrected.netPnl)
        assertNull(corrected.review)
        val correctedBuy = corrected.fills.first()
        assertNull(correctedBuy.input.fees)
        assertEquals("2.25", correctedBuy.effectiveFees)
        assertNull(correctedBuy.feeChanges.single().previousFees)
        assertEquals("核对了清单", correctedBuy.feeChanges.single().reason)
        assertThrows(Conflict::class.java) { journal.saveReview(id, review) }
        assertThrows(Conflict::class.java) {
            journal.updateFees(id, buy, body(TradeFeeInput("first-fee", "2.5", "核对了清单")))
        }
        journal.saveReview(id, body(TradeReviewInput("NO", "重新核对", "先写计划", 3)))
        assertEquals("NO", plan(id).review?.input?.followedPlan)
        journal.updateFees(id, buy, body(TradeFeeInput("fee-unknown", null, "费用仍需查询")))
        val backToUnknown = plan(id)
        assertEquals(4L, backToUnknown.ledgerVersion)
        assertNull(backToUnknown.netPnl)
        assertNull(backToUnknown.review)
        assertEquals(listOf(null, "2.25"), backToUnknown.fills.first().feeChanges.map { it.previousFees })
        assertEquals(listOf("2.25", null), backToUnknown.fills.first().feeChanges.map { it.fees })
    }

    @Test fun latestVoidIsAuditedAndClearedReviewCannotSurviveAReplacement() = withJournal {
        val id = create()
        val buy = fill(id, "buy", "BUY", 100, "10", "0")
        val sell = fill(id, "sell", "SELL", 100, "11", "0")
        journal.saveReview(id, body(TradeReviewInput("YES", "按原方案执行", "继续核对", 2)))
        assertThrows(Conflict::class.java) { journal.voidFill(id, buy, "录入错误") }
        assertEquals(2L, plan(id).ledgerVersion)
        assertNotNull(plan(id).review)
        journal.voidFill(id, sell, "录入错误")
        journal.voidFill(id, sell, "录入错误")
        assertEquals("OPEN", plan(id).status)
        assertNull(plan(id).review)
        assertEquals(3L, plan(id).ledgerVersion)
        assertEquals("录入错误", plan(id).fills.last().voidReason)
        assertNotNull(plan(id).fills.last().voidedAt)
        assertThrows(Conflict::class.java) { journal.voidFill(id, sell, "替换原原因") }
        assertThrows(Conflict::class.java) {
            journal.updateFees(id, sell, body(TradeFeeInput("fee-voided", "0", "修正费用")))
        }
        assertEquals(sell, fill(id, "sell", "SELL", 100, "11", "0"))
        assertEquals("OPEN", plan(id).status)
        fill(id, "fixed", "SELL", 100, "12", "0")
        assertEquals("200.00", plan(id).netPnl)
        assertNull(plan(id).review)
        assertEquals(3, plan(id).fills.size)
        assertThrows(Conflict::class.java) {
            journal.saveReview(id, body(TradeReviewInput("YES", "过期记录", "保留原规则", 2)))
        }
    }

    @Test fun invalidFillsAndCancellationLeavePositionsAndLedgerUnchanged() = withJournal {
        val id = create()
        assertThrows(Conflict::class.java) { fill(id, "sell-first", "SELL", 1, "10", "0") }
        assertThrows(IllegalArgumentException::class.java) {
            fill(id, "future", "BUY", 100, "10", "0", executedAt = now + 1)
        }
        assertEquals(0L, plan(id).ledgerVersion)
        assertTrue(plan(id).fills.isEmpty())
        fill(id, "buy", "BUY", 100, "10", "0")
        assertThrows(Conflict::class.java) { fill(id, "oversell", "SELL", 101, "10", "0") }
        assertThrows(Conflict::class.java) {
            fill(id, "old", "SELL", 1, "10", "0", executedAt = now - 1)
        }
        assertThrows(Conflict::class.java) { journal.cancelPlan(id) }
        assertThrows(Conflict::class.java) {
            journal.saveReview(id, body(TradeReviewInput("YES", "还没卖出", "继续核对", 1)))
        }
        assertEquals(100, plan(id).remainingShares)
        assertEquals(1L, plan(id).ledgerVersion)
        val neverFilled = create("cancel")
        journal.cancelPlan(neverFilled)
        journal.cancelPlan(neverFilled)
        assertEquals("CANCELLED", plan(neverFilled).status)
        assertThrows(Conflict::class.java) { fill(neverFilled, "cancel-buy", "BUY", 1, "10", "0") }
    }

    @Test fun retryIdentityIsScopedToOriginalPayloadAndTarget() = withJournal {
        val first = create()
        assertEquals(first, create())
        assertThrows(Conflict::class.java) { create(mode = "LIVE") }
        assertThrows(Conflict::class.java) {
            journal.createPlan(body(planInput().copy(rationale = "不同理由")))
        }
        val second = create("other")
        val fillId = fill(first, "retry", "BUY", 100, "10", "0")
        assertEquals(fillId, fill(first, "retry", "BUY", 100, "10", "0"))
        assertThrows(Conflict::class.java) { fill(first, "retry", "BUY", 99, "10", "0") }
        assertThrows(Conflict::class.java) { fill(second, "retry", "BUY", 100, "10", "0") }
        assertEquals(1, plan(first).fills.size)
        assertTrue(plan(second).fills.isEmpty())
        assertEquals("突破后确认", plan(first).input.rationale)
    }

    @Test fun journalPersistsCanonicalSymbolsForBeijingShanghaiAndShenzhen() = withJournal {
        val expectedSymbols = mapOf(
            "920001" to "bj920001",
            "bj920001" to "bj920001",
            "430047" to "bj430047",
            "830799" to "bj830799",
            "873167" to "bj873167",
            "600519" to "sh600519",
            "900901" to "sh900901",
            "000001" to "sz000001",
            "300750" to "sz300750",
        )
        expectedSymbols.forEach { (symbol, canonical) ->
            val input = planInput().copy(clientId = "plan-$symbol", symbol = symbol)
            val id = journal.createPlan(body(input))
            assertEquals(symbol, canonical, plan(id).input.symbol)
            assertEquals(id, journal.createPlan(body(input.copy(symbol = canonical))))
        }
    }

    @Test fun summariesKeepModesAndAdherenceDenominatorsSeparate() = withJournal {
        val good = create("good")
        close(good, "good", "11")
        review(good, "YES")
        val loss = create("loss")
        close(loss, "loss", "9")
        review(loss, "PARTLY")
        val breakeven = create("flat")
        close(breakeven, "flat", "10")
        review(breakeven, "NO")
        val unsure = create("unsure")
        close(unsure, "unsure", "10")
        review(unsure, "UNSURE")
        val hindsight = create("same-second")
        close(hindsight, "same-second", "10", firstAt = now - 1_499)
        review(hindsight, "YES")
        val late = create("late")
        close(late, "late", "10", firstAt = now - 2_001)
        val pending = create("no-review")
        close(pending, "no-review", "11", fees = null)
        val excluded = create("excluded")
        close(excluded, "excluded", "15")
        review(excluded, "YES")
        journal.setExclusion(excluded, "送转")
        assertTrue(plan(hindsight).retrospective)
        assertTrue(plan(late).retrospective)
        assertNull(plan(hindsight).rMultiple)
        assertEquals("0.00", plan(hindsight).netPnl)

        val live = create("live", "LIVE")
        close(live, "live", "12")
        val liveSnapshot = journal.snapshot("LIVE")
        assertEquals(listOf(live), liveSnapshot.plans.map { it.id })
        assertEquals("200.00", liveSnapshot.stats.totalNetPnl)
        val paper = journal.snapshot("PAPER").stats
        assertEquals(8, paper.closedCount)
        assertEquals(1, paper.excludedCount)
        assertEquals(2, paper.retrospectiveCount)
        assertEquals(6, paper.netSampleCount)
        assertEquals(1, paper.missingFeesCount)
        assertEquals(2, paper.pendingReviewCount)
        assertEquals(1, paper.winCount)
        assertEquals(1, paper.lossCount)
        assertEquals(4, paper.breakevenCount)
        assertEquals("16.67", paper.winRatePct)
        assertEquals("0.00", paper.totalNetPnl)
        assertEquals(4, paper.prospectiveReviewedCount)
        assertEquals(1, paper.followedPlanCount)
        assertEquals(1, paper.partlyFollowedCount)
        assertEquals(1, paper.notFollowedCount)
        assertEquals(1, paper.unsureReviewCount)
        assertEquals("33.33", paper.disciplineRatePct)
        journal.setExclusion(excluded, "")
        assertEquals("500.00", journal.snapshot("PAPER").stats.totalNetPnl)
        assertEquals("50.00", journal.snapshot("PAPER").stats.disciplineRatePct)
    }

    @Test fun concurrentRetryCommitsOneFillAndKeepsRevisionConsistent() = withJournal {
        val id = create()
        val start = CountDownLatch(1)
        val workers = Executors.newFixedThreadPool(2)
        try {
            val results = (1..2).map {
                workers.submit(Callable {
                    check(start.await(5, TimeUnit.SECONDS))
                    fill(id, "parallel", "BUY", 100, "10", "0")
                })
            }
            start.countDown()
            assertEquals(1, results.map { it.get(5, TimeUnit.SECONDS) }.toSet().size)
            assertEquals(1L, plan(id).ledgerVersion)
            assertEquals(100, plan(id).remainingShares)
        } finally {
            workers.shutdownNow()
        }
    }

    @Test fun aFailedRevisionWriteRollsBackTheFillOrFeeChange() = withJournal {
        val id = create()
        val buy = fill(id, "buy", "BUY", 100, "10", "0")
        database.write { connection ->
            connection.execute("""
                CREATE TRIGGER fail_ledger_revision BEFORE UPDATE OF ledger_version ON journal_plans
                BEGIN SELECT RAISE(ABORT, 'revision update failed'); END
            """.trimIndent())
        }
        assertThrows(SQLException::class.java) { fill(id, "sale", "SELL", 100, "11", "0") }
        val fee = body(TradeFeeInput("fee", "2", "对账"))
        assertThrows(SQLException::class.java) { journal.updateFees(id, buy, fee) }
        val intact = plan(id)
        assertEquals(1L, intact.ledgerVersion)
        assertEquals(100, intact.remainingShares)
        assertEquals("0", intact.fills.single().effectiveFees)
        assertTrue(intact.fills.single().feeChanges.isEmpty())
        database.write { it.execute("DROP TRIGGER fail_ledger_revision") }
        fill(id, "sale", "SELL", 100, "11", "0")
        journal.updateFees(id, buy, fee)
        assertEquals("98.00", plan(id).netPnl)
        assertEquals(3L, plan(id).ledgerVersion)
    }

    @Test fun subCentValuesStayExactAndRiskBudgetUsesUnroundedAmounts() = withJournal {
        assertThrows(IllegalArgumentException::class.java) {
            journal.createPlan(body(planInput().copy(entryPrice = "10.001", riskBudget = "100.09")))
        }
        val id = journal.createPlan(body(planInput().copy(entryPrice = "10.001", riskBudget = "100.10")))
        fill(id, "buy", "BUY", 1, "10.001", "0.002")
        fill(id, "sell", "SELL", 1, "10.005", "0.001")
        assertEquals("100.10", plan(id).plannedRisk)
        assertEquals("0.001", plan(id).netPnl)
        assertEquals(1, journal.snapshot("PAPER").stats.winCount)
    }

    @Test fun versionOneDatabaseKeepsHoldingsMessagesCredentialsAndSessions() {
        val path = temporary.root.toPath().resolve("legacy.db")
        val password = "version-one-password"
        val session: String
        DriverManager.getConnection("jdbc:sqlite:$path").use { connection ->
            val sql = Store::class.java.getResource("/schema.sql")!!.readText()
            sql.split(';').map(String::trim).filter(String::isNotEmpty).forEach { connection.execute(it) }
            connection.execute("PRAGMA user_version=1")
            connection.execute("INSERT INTO holdings VALUES(1,'sh600519','600519','旧持仓',17,12.5,NULL,NULL,'',1)")
            connection.execute("INSERT INTO messages VALUES(1,'old','TEST','旧消息','内容',NULL,1,NULL)")
            // Set up the same credential verifier and session format used by the version 1 server.
            val salt = ByteArray(16) { it.toByte() }
            val spec = javax.crypto.spec.PBEKeySpec(password.toCharArray(), salt, 310_000, 256)
            val hash = javax.crypto.SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
            spec.clearPassword()
            connection.execute("INSERT INTO account VALUES(1,?,?,?)", "legacy", salt, hash)
            session = "a".repeat(43)
            connection.execute("INSERT INTO sessions VALUES(?,?,?,?,?)", digest(session), "device", "原设备",
                1, System.currentTimeMillis() + 600_000)
        }
        Store(path).use { migrated ->
            assertEquals(2, migrated.read { it.query("PRAGMA user_version") { row -> row.getInt(1) }.single() })
            assertEquals(17, migrated.holdings().single().shares)
            assertEquals("旧消息", migrated.messages(null).items.single().title)
            val account = Account(migrated, "unused") { error("迁移必须保留旧凭据") }
            assertTrue(account.valid(session, false))
            assertNotNull(account.login("legacy", password, false, "已迁移"))
            val journal = JournalStore(migrated)
            assertTrue(journal.snapshot("LIVE").plans.isEmpty())
            assertTrue(journal.createPlan(body(planInput())) > 0)
        }
        Store(path).use { reopened ->
            assertEquals("PAPER", JournalStore(reopened).snapshot("PAPER").plans.single().input.mode)
            assertEquals(17, reopened.holdings().single().shares)
        }
    }

    private fun withJournal(test: JournalFixture.() -> Unit) {
        Store(temporary.root.toPath().resolve("terminal.db")).use { database -> JournalFixture(database).test() }
    }

    private class JournalFixture(val database: Store) {
        var now = 1_790_000_000_500L
        val journal = JournalStore(database) { now }
        fun create(clientId: String = "p1", mode: String = "PAPER") =
            journal.createPlan(body(planInput().copy(clientId = clientId, mode = mode))).also { now += 1_500 }
        fun plan(id: Long) = journal.snapshot("PAPER").plans.single { it.id == id }
        fun fill(id: Long, clientId: String, side: String, quantity: Int, price: String, fees: String?,
            executedAt: Long = now): Long =
            journal.addFill(id, body(TradeFillInput(clientId, side, quantity, price, fees, executedAt)))
        fun close(id: Long, prefix: String, price: String, firstAt: Long = now, fees: String? = "0") {
            fill(id, "$prefix-buy", "BUY", 100, "10", fees, firstAt)
            fill(id, "$prefix-sell", "SELL", 100, price, "0")
        }
        fun review(id: Long, followed: String) =
            journal.saveReview(id, body(TradeReviewInput(followed, "完成首次复盘", "继续核对", 2)))
    }

    private companion object {
        fun planInput() = TradePlanInput("p1", "PAPER", "sh600519", "测试证券", "突破 v1", "突破后确认",
            "跌破观察位", "10", "9", 100, "100")
        fun body(value: Any): JsonObject = gson.toJsonTree(value).asJsonObject
    }
}
