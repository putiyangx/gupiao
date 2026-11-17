package com.example

import com.example.domain.model.KlineBar
import com.example.domain.replay.HistoricalReplayEngine
import com.example.domain.replay.ReplayOutcome
import com.example.domain.replay.ReplaySetupValidation
import com.example.domain.replay.ReplayTriggerBasis
import com.example.domain.replay.ReplayTriggerDirection
import com.example.domain.risk.PositionSizingCalculation
import com.example.domain.risk.PositionSizingCalculator
import com.example.domain.risk.PositionSizingValidationError
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal

class RiskToolsUnitTest {

    private fun bar(
        date: String,
        open: Double,
        high: Double,
        low: Double,
        close: Double,
        volume: Double = 1000.0,
    ) = KlineBar(
        date = date,
        open = open,
        close = close,
        high = high,
        low = low,
        volume = volume,
        turnover = volume * close,
        changePct = 0.0
    )

    // --- 仓位试算 Position Sizing Tests ---

    @Test
    fun positionSizing_exactDecimalCalculation_returns200Shares() {
        val calc = PositionSizingCalculator.calculate(
            buyPriceInput = "10",
            stopLossInput = "9.50",
            riskBudgetInput = "100"
        )
        assertTrue(calc is PositionSizingCalculation.Success)
        val res = (calc as PositionSizingCalculation.Success).result
        assertEquals(0, BigDecimal("0.50").compareTo(res.riskPerShare))
        assertEquals(200L, res.estimatedShares)
        assertEquals(0, BigDecimal("2000").compareTo(res.requiredCapitalYuan))
        assertEquals(0, BigDecimal("100").compareTo(res.estimatedLossAtStopYuan))
        assertFalse(res.insufficientForOneShare)
    }

    @Test
    fun positionSizing_decimalPrecisionAvoidsBinaryFloatError() {
        // 10.10 - 9.80 = 0.30, budget 30 -> 100 shares (binary float 10.1 - 9.8 = 0.3000000000000007 would yield 99!)
        val calc = PositionSizingCalculator.calculate(
            buyPriceInput = "10.10",
            stopLossInput = "9.80",
            riskBudgetInput = "30"
        )
        assertTrue(calc is PositionSizingCalculation.Success)
        val res = (calc as PositionSizingCalculation.Success).result
        assertEquals(100L, res.estimatedShares)
        assertEquals(0, BigDecimal("1010").compareTo(res.requiredCapitalYuan))
        assertEquals(0, BigDecimal("30").compareTo(res.estimatedLossAtStopYuan))
    }

    @Test
    fun positionSizing_budgetInsufficientForOneShare_returnsZeroAndFlag() {
        val calc = PositionSizingCalculator.calculate(
            buyPriceInput = "20.00",
            stopLossInput = "15.00",
            riskBudgetInput = "4.99"
        )
        assertTrue(calc is PositionSizingCalculation.Success)
        val res = (calc as PositionSizingCalculation.Success).result
        assertEquals(0L, res.estimatedShares)
        assertEquals(0, BigDecimal.ZERO.compareTo(res.requiredCapitalYuan))
        assertEquals(0, BigDecimal.ZERO.compareTo(res.estimatedLossAtStopYuan))
        assertTrue(res.insufficientForOneShare)
    }

    @Test
    fun positionSizing_invalidInputs_rejectEmptyNonPositiveNonFiniteAndInvertedStop() {
        val emptyCalc = PositionSizingCalculator.calculate("", "", "")
        assertTrue(emptyCalc is PositionSizingCalculation.Invalid)
        val emptyErrors = (emptyCalc as PositionSizingCalculation.Invalid).errors
        assertTrue(PositionSizingValidationError.BuyPriceEmptyOrInvalid in emptyErrors)
        assertTrue(PositionSizingValidationError.StopLossEmptyOrInvalid in emptyErrors)
        assertTrue(PositionSizingValidationError.RiskBudgetEmptyOrInvalid in emptyErrors)

        val nonFiniteCalc = PositionSizingCalculator.calculate("NaN", "Infinity", "-50")
        assertTrue(nonFiniteCalc is PositionSizingCalculation.Invalid)
        assertEquals(3, (nonFiniteCalc as PositionSizingCalculation.Invalid).errors.size)

        val invertedCalc = PositionSizingCalculator.calculate("10.00", "10.00", "100")
        assertTrue(invertedCalc is PositionSizingCalculation.Invalid)
        assertTrue(
            PositionSizingValidationError.StopLossNotBelowBuyPrice in
                (invertedCalc as PositionSizingCalculation.Invalid).errors
        )

        val higherStopCalc = PositionSizingCalculator.calculate("10.00", "10.50", "100")
        assertTrue(higherStopCalc is PositionSizingCalculation.Invalid)
        assertTrue(
            PositionSizingValidationError.StopLossNotBelowBuyPrice in
                (higherStopCalc as PositionSizingCalculation.Invalid).errors
        )
    }

    // --- 历史回放 Historical Replay Tests ---

    @Test
    fun replaySanitization_filtersTodayInvalidOhlcAndSortsAscending() {
        val raw = listOf(
            bar("2026-11-17", 10.0, 10.5, 9.8, 10.2), // today -> excluded
            bar("2026-11-18", 10.0, 10.5, 9.8, 10.2), // future -> excluded
            bar("2026-11-13", 10.0, 10.4, 9.7, 10.1), // valid older
            bar("2026-11-16", 10.2, 10.6, 10.0, 10.5), // valid newer
            bar("2026-02-30", 10.0, 10.5, 9.5, 10.0), // invalid calendar date
            bar("2026-11-12", 10.0, 9.9, 9.5, 9.8),   // high < open -> invalid OHLC
            bar("2026-11-11", 0.0, 10.2, 9.5, 10.0),  // non-positive -> invalid
            bar("2026-11-10", Double.NaN, 10.2, 9.5, 10.0) // non-finite -> invalid
        )
        val clean = HistoricalReplayEngine.sanitizeDailyBars(raw, todayDateShanghai = "2026-11-17")
        assertEquals(listOf("2026-11-13", "2026-11-16"), clean.map { it.date })
    }

    @Test
    fun replayStart_rejectsEmptyInsufficientOrLastBarAndInvalidThresholds() {
        val emptyRes = HistoricalReplayEngine.startReplay(emptyList(), 0, 9.0, 11.0)
        assertTrue(emptyRes is ReplaySetupValidation.Invalid)

        val singleBar = listOf(bar("2026-11-16", 10.0, 10.5, 9.5, 10.0))
        assertTrue(HistoricalReplayEngine.selectableStartIndices(singleBar).isEmpty())
        assertTrue(HistoricalReplayEngine.startReplay(singleBar, 0, 9.0, 11.0) is ReplaySetupValidation.Invalid)

        val twoBars = listOf(
            bar("2026-11-13", 10.0, 10.5, 9.5, 10.0),
            bar("2026-11-16", 10.1, 10.6, 9.9, 10.4)
        )
        assertEquals(0..0, HistoricalReplayEngine.selectableStartIndices(twoBars))
        // Cannot start on the very last bar (index 1)
        assertTrue(HistoricalReplayEngine.startReplay(twoBars, 1, 9.0, 11.0) is ReplaySetupValidation.Invalid)
        // Must satisfy 0 < stopLoss < entry < takeProfit
        assertTrue(HistoricalReplayEngine.startReplay(twoBars, 0, 0.0, 11.0) is ReplaySetupValidation.Invalid)
        assertTrue(HistoricalReplayEngine.startReplay(twoBars, 0, 10.0, 11.0) is ReplaySetupValidation.Invalid)
        assertTrue(HistoricalReplayEngine.startReplay(twoBars, 0, 9.0, 10.0) is ReplaySetupValidation.Invalid)
    }

    @Test
    fun replayEntryDayDoesNotTrigger_andChartSliceHidesFutureBars() {
        val bars = listOf(
            // Entry day itself has low=8.0 and high=12.0 crossing both 9.0 and 11.0 -> MUST NOT trigger!
            bar("2026-11-12", 10.0, 12.0, 8.0, 10.0),
            bar("2026-11-13", 10.1, 10.5, 9.8, 10.2),
            bar("2026-11-16", 10.2, 10.8, 9.9, 10.6)
        )
        val started = HistoricalReplayEngine.startReplay(bars, 0, stopLossPrice = 9.0, takeProfitPrice = 11.0)
        assertTrue(started is ReplaySetupValidation.Valid)
        val session = (started as ReplaySetupValidation.Valid).session

        assertNull(session.outcome)
        assertEquals(1, session.visibleBarsForChart.size)
        assertEquals("2026-11-12", session.visibleBarsForChart.last().date)

        val step1 = HistoricalReplayEngine.advanceNextDay(session)
        assertNull(step1.outcome)
        assertEquals(2, step1.visibleBarsForChart.size)
        assertEquals(listOf("2026-11-12", "2026-11-13"), step1.visibleBarsForChart.map { it.date })
    }

    @Test
    fun replaySingleLineExactTouch_triggersInclusive() {
        val bars = listOf(
            bar("2026-11-12", 10.0, 10.2, 9.8, 10.0),
            bar("2026-11-13", 10.0, 11.0, 9.5, 10.8), // high == 11.0 exact take-profit touch
            bar("2026-11-16", 10.8, 11.5, 10.5, 11.2)
        )
        val session = (HistoricalReplayEngine.startReplay(bars, 0, 9.0, 11.0) as ReplaySetupValidation.Valid).session
        val step1 = HistoricalReplayEngine.advanceNextDay(session)

        assertTrue(step1.outcome is ReplayOutcome.SingleLineHit)
        val hit = step1.outcome as ReplayOutcome.SingleLineHit
        assertEquals(ReplayTriggerDirection.TAKE_PROFIT, hit.direction)
        assertEquals(ReplayTriggerBasis.INTRADAY_RANGE, hit.basis)
        assertEquals("2026-11-13", hit.hitDate)
        assertFalse(step1.canAdvance)
    }

    @Test
    fun replayOpenGapCrossesThreshold_prioritizesOpenOverIntradayAndExposesOpenPrice() {
        val bars = listOf(
            bar("2026-11-12", 10.0, 10.2, 9.8, 10.0),
            // Opens at 8.70 (already below stopLoss 9.0), even though intraday high reaches 11.2!
            bar("2026-11-13", 8.70, 11.2, 8.60, 10.5)
        )
        val session = (HistoricalReplayEngine.startReplay(bars, 0, 9.0, 11.0) as ReplaySetupValidation.Valid).session
        val step1 = HistoricalReplayEngine.advanceNextDay(session)

        assertTrue(step1.outcome is ReplayOutcome.SingleLineHit)
        val hit = step1.outcome as ReplayOutcome.SingleLineHit
        assertEquals(ReplayTriggerDirection.STOP_LOSS, hit.direction)
        assertEquals(ReplayTriggerBasis.OPEN_GAP, hit.basis)
        assertEquals(8.70, hit.referenceOpenPrice!!, 1e-6)
        assertEquals("2026-11-13", hit.hitDate)
    }

    @Test
    fun replayBothLinesHitIntraday_marksOrderUnknownWithoutExitPriceOrPnl() {
        val bars = listOf(
            bar("2026-11-12", 10.0, 10.2, 9.8, 10.0),
            // Open 10.0 inside (9.0, 11.0), but low=8.9 <= 9.0 AND high=11.1 >= 11.0
            bar("2026-11-13", 10.0, 11.1, 8.9, 10.3)
        )
        val session = (HistoricalReplayEngine.startReplay(bars, 0, 9.0, 11.0) as ReplaySetupValidation.Valid).session
        val step1 = HistoricalReplayEngine.advanceNextDay(session)

        assertTrue(step1.outcome is ReplayOutcome.BothLinesHitOrderUnknown)
        val both = step1.outcome as ReplayOutcome.BothLinesHitOrderUnknown
        assertEquals("2026-11-13", both.hitDate)
        assertFalse(step1.canAdvance)
    }

    @Test
    fun replayReachesLastBarWithoutHit_endsWithSampleEndedNoHit() {
        val bars = listOf(
            bar("2026-11-12", 10.0, 10.2, 9.8, 10.0),
            bar("2026-11-13", 10.1, 10.6, 9.5, 10.4),
            bar("2026-11-16", 10.4, 10.9, 9.2, 10.7)
        )
        val session = (HistoricalReplayEngine.startReplay(bars, 0, 9.0, 11.0) as ReplaySetupValidation.Valid).session
        val step1 = HistoricalReplayEngine.advanceNextDay(session)
        assertNull(step1.outcome)
        assertTrue(step1.canAdvance)

        val step2 = HistoricalReplayEngine.advanceNextDay(step1)
        assertTrue(step2.outcome is ReplayOutcome.SampleEndedNoHit)
        assertEquals("2026-11-16", (step2.outcome as ReplayOutcome.SampleEndedNoHit).lastDate)
        assertFalse(step2.canAdvance)
        assertEquals(3, step2.visibleBarsForChart.size)
    }
}
