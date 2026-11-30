package terminal

import com.example.domain.journal.JournalFill
import com.example.domain.journal.JournalPlan
import com.example.domain.journal.TradeFillInput
import com.example.domain.journal.TradePlanInput
import com.example.domain.model.KlineBar
import com.example.domain.starter.StarterCheckInput
import com.example.domain.starter.StarterMarketData
import com.example.domain.starter.StarterRules
import org.junit.Assert.*
import org.junit.Test
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate

class StarterRulesTest {
    private val now = Instant.parse("2026-11-27T08:15:00Z").toEpochMilli()
    private val market = starterMarket(LocalDate.parse("2026-11-27"), now)

    @Test fun breakoutExcludesSignalHighAndDraftUsesOnlyRawPrice() {
        val result = StarterRules.assess(starterInput, market, now, emptyList())

        assertEquals("READY", result.status)
        assertEquals("2026-11-27", result.asOfDate)
        val sizing = result.sizing!!
        assertEquals(300, sizing.quantity)
        assertEquals("25.00", sizing.entryFloor)
        assertEquals("25.25", sizing.entryLimit)
        assertEquals("23.98", sizing.stopPrice)
        assertEquals("27.79", sizing.targetPrice)
        assertEquals("7575.00", sizing.plannedPrincipal)
        assertEquals("396.00", sizing.plannedWorstLoss)
        val draft = result.planDraft!!
        assertEquals("PAPER", draft.mode)
        assertEquals("", draft.clientId)
        assertEquals("starter-trend-v0.1", draft.method)
        assertEquals("25.25", draft.entryPrice)
        assertEquals("500.00", draft.riskBudget)
        assertTrue(draft.evidence.contains("2026-11-27"))
        assertTrue(draft.evidence.contains("未复权"))
        assertTrue(draft.evidence.contains("starter-trend-v0.1"))
    }

    @Test fun touchingPreviousHighAndWeakBenchmarkBothWait() {
        val previousHigh = market.adjusted.dropLast(1).takeLast(20).maxOf { it.high }
        val tied = market.adjusted.dropLast(1) + market.adjusted.last().copy(open = previousHigh, close = previousHigh, low = previousHigh - 0.1)
        val benchmarkFlat = market.benchmark.map { it.copy(open = 10.0, close = 10.0, high = 11.0, low = 9.0) }
        for (sample in listOf(market.copy(adjusted = tied), market.copy(benchmark = benchmarkFlat))) {
            val result = StarterRules.assess(starterInput, sample, now, emptyList())
            assertEquals(result.summary, "WAIT", result.status)
            assertNull(result.planDraft)
        }
    }

    @Test fun totalExposureAndRiskRequireAFullLotAfterCost() {
        val boundaryInputs = listOf(
            starterInput.copy(cash = "72540", investedValue = "27460") to
                starterInput.copy(cash = "72539.99", investedValue = "27460.01"),
            starterInput.copy(costBuffer = "373") to starterInput.copy(costBuffer = "373.01"),
        )
        for ((allowsLot, insufficient) in boundaryInputs) {
            assertEquals(100, StarterRules.assess(allowsLot, market, now, emptyList()).planDraft?.plannedShares)
            assertNull(StarterRules.assess(insufficient, market, now, emptyList()).planDraft)
        }
    }

    @Test fun costsAndConfirmationsMustBeExplicitAndSameStockCannotBeAdded() {
        val noDraft = listOf(
            starterInput.copy(costBuffer = ""),
            starterInput.copy(cash = "1e5"),
            starterInput.copy(cash = "89999.98"),
            starterInput.copy(fundamentalsConfirmed = false),
            starterInput.copy(tradabilityConfirmed = false),
            starterInput.copy(sameStockValue = "0.01"),
            starterInput.copy(symbol = "sz300001"),
            starterInput.copy(symbol = "sz600519"),
        )
        for (input in noDraft) {
            assertNull(StarterRules.assess(input, market, now, emptyList()).planDraft)
        }
        val explicitZeros = starterInput.copy(cash = "100000", investedValue = "0", costBuffer = "0")
        assertNotNull(StarterRules.assess(explicitZeros, market, now, emptyList()).planDraft)
        assertNull(StarterRules.assess(starterInput, market, now, listOf(starterPosition(now, "other-method"))).planDraft)
        assertNotNull(StarterRules.assess(starterInput, market, now, listOf(starterPosition(now, "other-method", "LIVE"))).planDraft)
    }

    @Test fun incompleteTodayCannotBecomeSignalAndPastDayCannotMasqueradeAsCurrent() {
        val early = now - 1
        val earlyResult = StarterRules.assess(starterInput, market.copy(fetchedAt = early), early, emptyList())
        assertEquals(earlyResult.summary, "2026-11-26", earlyResult.asOfDate)
        assertEquals(now, earlyResult.expiresAt)
        assertNull(earlyResult.planDraft)
        val stale = starterMarket(LocalDate.parse("2026-11-26"), now)
        val result = StarterRules.assess(starterInput, stale, now, emptyList())
        assertEquals("UNKNOWN", result.status)
        assertNull(result.planDraft)
        val futureBar = starterMarket(LocalDate.parse("2026-11-30"), now)
        assertEquals("UNKNOWN", StarterRules.assess(starterInput, futureBar, now, emptyList()).status)
        assertEquals("UNKNOWN", StarterRules.assess(starterInput, market.copy(fetchedAt = 0), now, emptyList()).status)
    }

    @Test fun weekendAndMondayBeforeCutoffUseFridayThenExpire() {
        val friday = LocalDate.parse("2026-11-27")
        for (instant in listOf("2026-11-28T11:00:00Z", "2026-11-30T06:00:00Z")) {
            val checkTime = Instant.parse(instant).toEpochMilli()
            val result = StarterRules.assess(starterInput, starterMarket(friday, checkTime), checkTime, emptyList())
            assertEquals("2026-11-27", result.asOfDate)
            assertEquals(checkTime + 300_000, result.expiresAt)
            assertEquals("READY", result.status)
        }
    }

    @Test fun priorSignalExpiresAtMarketCloseAndCannotBeReusedBeforeCutoff() {
        val priorDay = LocalDate.parse("2026-11-26")
        val marketClose = Instant.parse("2026-11-27T07:00:00Z").toEpochMilli()
        val beforeClose = marketClose - 1
        val ready = StarterRules.assess(starterInput, starterMarket(priorDay, beforeClose), beforeClose, emptyList())
        assertEquals("READY", ready.status)
        assertEquals(marketClose, ready.expiresAt)

        for (checkTime in listOf(marketClose, now - 60_000)) {
            val result = StarterRules.assess(starterInput, starterMarket(priorDay, checkTime), checkTime, emptyList())
            assertEquals("WAIT", result.status)
            assertEquals("2026-11-26", result.asOfDate)
            assertNull(result.planDraft)
            val position = starterPosition(checkTime - 2 * 86_400_000L)
            val quote = starterMarket(priorDay, checkTime)
            val rawTouch = quote.unadjusted.dropLast(1) + quote.unadjusted.last().copy(low = 22.0)
            val exit = StarterRules.assess(starterInput, quote.copy(unadjusted = rawTouch), checkTime, listOf(position))
            assertEquals("EXIT_CHECK", exit.exits.single().state)
        }
        assertEquals("READY", StarterRules.assess(starterInput, market, now, emptyList()).status)
    }

    @Test fun zeroTradeSignalBarsCannotCreateDraftOrTriggerAnExit() {
        val highTurnover = market.unadjusted.map { it.copy(turnover = 300_000_000.0) }
        val zeroVolumeDay = highTurnover.dropLast(1) + highTurnover.last().copy(volume = 0.0, low = 22.0, high = 29.0)
        val zeroTurnoverDay = highTurnover.dropLast(1) + highTurnover.last().copy(turnover = 0.0)
        val zeroAdjustedVolumeDay = market.adjusted.dropLast(1) + market.adjusted.last().copy(volume = 0.0)
        val samples = listOf(
            market.copy(unadjusted = zeroVolumeDay),
            market.copy(unadjusted = zeroTurnoverDay),
            market.copy(adjusted = zeroAdjustedVolumeDay, unadjusted = highTurnover),
        )
        for (sample in samples) {
            val entry = StarterRules.assess(starterInput, sample, now, emptyList())
            assertEquals("UNKNOWN", entry.status)
            assertNull(entry.planDraft)
            val exit = StarterRules.assess(starterInput, sample, now, listOf(starterPosition(now - 86_400_000L)))
            assertEquals("UNKNOWN", exit.exits.single().state)
        }
    }

    @Test fun duplicateGappedMalformedMismatchedOrInsufficientSeriesBlockDraft() {
        val noPenultimate = market.adjusted.filterIndexed { i, _ -> i != market.adjusted.lastIndex - 1 }
        val badSamples = listOf(
            market.copy(adjusted = market.adjusted + market.adjusted.last()),
            market.copy(adjusted = noPenultimate, unadjusted = market.unadjusted.filter { it.date in noPenultimate.map(KlineBar::date) }),
            market.copy(adjusted = market.adjusted.dropLast(1) + market.adjusted.last().copy(close = Double.NaN)),
            market.copy(adjusted = market.adjusted.dropLast(1) + market.adjusted.last().copy(low = 99.0)),
            market.copy(unadjusted = market.unadjusted.filterIndexed { i, _ -> i != 10 }),
            market.copy(unadjusted = market.unadjusted.dropLast(1) + market.unadjusted.last().copy(turnover = Double.NaN)),
            market.copy(adjusted = market.adjusted.takeLast(119), unadjusted = market.unadjusted.takeLast(119)),
            market.copy(symbol = "sh600000"),
            market.copy(name = ""),
        )
        for ((i, sample) in badSamples.withIndex()) {
            val result = StarterRules.assess(starterInput, sample, now, emptyList())
            assertEquals("sample $i", "UNKNOWN", result.status)
            assertNull(result.planDraft)
        }
    }

    @Test fun flowRequiresOneHundredMillionAverageFromRawSeries() {
        val below = market.copy(unadjusted = market.unadjusted.map { it.copy(turnover = 99_999_999.0) })
        val result = StarterRules.assess(starterInput, below, now, emptyList())
        assertEquals("WAIT", result.status)
        assertNull(result.planDraft)
    }

    @Test fun exitsUseRawRangeAndRequireConfirmationForAbsolutePrices() {
        val raw = market.unadjusted.dropLast(1) + market.unadjusted.last().copy(low = 22.0, high = 29.0)
        val sample = market.copy(unadjusted = raw)
        val position = starterPosition(now - 86_400_000L)
        val result = StarterRules.assess(starterInput, sample, now, listOf(position))
        assertEquals("EXIT_CHECK", result.status)
        assertTrue(result.exits.single().reasons.any { "T+1" in it })
        assertTrue(result.exits.single().reasons.any { "顺序" in it })
        assertNull(result.planDraft)
        val unconfirmed = StarterRules.assess(starterInput.copy(tradabilityConfirmed = false), sample, now, listOf(position))
        assertEquals("UNKNOWN", unconfirmed.status)
        assertNull(unconfirmed.planDraft)
    }

    @Test fun closesBelowMa20TriggerExitEvenWhileAbsolutePricesNeedVerification() {
        val adjusted = market.adjusted.dropLast(1) + market.adjusted.last().copy(open = 7.0, close = 7.0, low = 6.9)
        val result = StarterRules.assess(
            starterInput.copy(tradabilityConfirmed = false, equity = "", fundamentalsConfirmed = false),
            market.copy(adjusted = adjusted), now, listOf(starterPosition(now - 86_400_000L)),
        )
        assertEquals("EXIT_CHECK", result.status)
        assertTrue(result.exits.single().reasons.any { "MA20" in it && "跌破" in it })
    }

    @Test fun missingBenchmarkOrSharedTradingDayGapBlocksOnlyTrendExit() {
        val adjusted = market.adjusted.dropLast(1) + market.adjusted.last().copy(open = 7.0, close = 7.0, low = 6.9)
        val penultimateDate = adjusted[adjusted.lastIndex - 1].date
        val samples = listOf(
            market.copy(adjusted = adjusted, benchmark = emptyList()),
            market.copy(
                adjusted = adjusted.filterNot { it.date == penultimateDate },
                unadjusted = market.unadjusted.filterNot { it.date == penultimateDate },
            ),
        )
        val position = listOf(starterPosition(now - 86_400_000L))
        for (sample in samples) {
            val noFixedTouch = StarterRules.assess(starterInput, sample, now, position)
            val noFixedExit = noFixedTouch.exits.single()
            assertEquals("UNKNOWN", noFixedExit.state)
            assertTrue(noFixedExit.reasons.any { "MA20" in it && "待核实" in it })

            val raw = sample.unadjusted.dropLast(1) + sample.unadjusted.last().copy(low = 22.0)
            val rawTouch = StarterRules.assess(starterInput, sample.copy(unadjusted = raw), now, position)
            assertEquals("EXIT_CHECK", rawTouch.exits.single().state)
            assertTrue(rawTouch.exits.single().reasons.any { "止损" in it && "达到" in it })
            assertTrue(rawTouch.exits.single().reasons.any { "MA20" in it && "待核实" in it })
        }
    }

    @Test fun ignoresBarsOnOrBeforeTheLastBuyDateForExit() {
        val raw = market.unadjusted.dropLast(1) + market.unadjusted.last().copy(low = 22.0, high = 29.0)
        val result = StarterRules.assess(starterInput, market.copy(unadjusted = raw), now, listOf(starterPosition(now)))
        assertEquals("UNKNOWN", result.status)
        assertNull(result.planDraft)
    }
}

internal val starterInput = StarterCheckInput(
    symbol = "600519", equity = "100000", cash = "90000", investedValue = "10000", sameStockValue = "0",
    costBuffer = "15", fundamentalsConfirmed = true, tradabilityConfirmed = true,
)

internal fun starterMarket(date: LocalDate, fetchedAt: Long): StarterMarketData {
    val days = generateSequence(date) { it.minusDays(1) }.filter {
        it.dayOfWeek !in listOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY)
    }.take(240).toList().asReversed()
    val adjusted = days.mapIndexed { i, day ->
        val close = if (i == days.lastIndex) 20.0 else 8.0 + i * 0.01
        KlineBar(day.toString(), close, close, close + 0.1, close - 0.1, 10000.0, 100_000_000.0, 0.0)
    }
    fun unadjusted(price: Double) = (BigDecimal.valueOf(price) * BigDecimal("1.25"))
        .setScale(2, RoundingMode.HALF_UP).toDouble()
    val raw = adjusted.map {
        it.copy(open = unadjusted(it.open), close = unadjusted(it.close), high = unadjusted(it.high), low = unadjusted(it.low))
    }
    return StarterMarketData("sh600519", "测试证券", adjusted, raw, adjusted, "测试行情", fetchedAt)
}

private fun starterPosition(opened: Long, method: String = "starter-trend-v0.1", mode: String = "PAPER"): JournalPlan =
    JournalPlan(
        id = 1, input = TradePlanInput(
            "plan", mode, "sh600519", "测试证券", method, "测试依据", "测试失效", "25.25", "23.98", 100, "500", targetPrice = "27.79",
        ),
        createdAt = opened - 10_000L, status = "OPEN", plannedRisk = "127.00", remainingShares = 100,
        netPnl = null, rMultiple = null, retrospective = false, observations = emptyList(),
        fills = listOf(JournalFill(1, TradeFillInput("buy", "BUY", 100, "25", "0", opened), opened)),
        review = null, exclusionReason = null, ledgerVersion = 0,
    )
