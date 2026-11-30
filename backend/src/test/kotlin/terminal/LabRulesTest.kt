package terminal

import com.example.domain.lab.LabBar
import com.example.domain.lab.LabInput
import com.example.domain.lab.LabRules
import com.example.domain.lab.LabStatus
import com.example.domain.lab.LabVariant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal
import java.time.LocalDate

class LabRulesTest {
    @Test fun suspendedZeroPricePlaceholderKeepsPendingExitWithoutInventingAMark() {
        val halted = labBar(22, open="0.00", high="0", low="0", close="0", volume="0.00")
            .copy(tradable=false,buyAllowed=false,sellAllowed=false)
        val input = labInput(labBar(21, low="9.50", close="9.65"), halted)
        val pending=LabRules.replay(input).first()
        assertEquals(LabStatus.OPEN,pending.status)
        assertEquals(labDate(21),pending.markDate)
        assertEquals("9.65",pending.markPrice)
        assertTrue(pending.events.any { it.type=="UNFILLED" && it.date==labDate(22) })
        assertThrows(IllegalArgumentException::class.java) {
            LabRules.replay(input.copy(bars=input.bars.dropLast(1)+halted.copy(tradable=true)))
        }
        val sold=LabRules.replay(input.copy(bars=input.bars+labBar(23,open="8.50",high="8.60",low="8.40",close="8.50"))).first()
        assertEquals(labDate(23),sold.events.single{it.type=="SELL"}.date)
        assertEquals("-160",sold.realizedPnl)
    }

    @Test fun knownExitAtOpeningCancelsPendingSecondEntryBeforeSpendingMoreRisk() {
        val split=LabRules.replay(labInput(
            labBar(21),
            labBar(22,open="10.50",high="11.11",low="10.40",close="11.11"),
            labBar(23,open="11.15",high="11.20",low="9.50",close="11.15"),
            labBar(24,open="11.10",high="11.20",low="11.00",close="11.10"),
            cash="3500",riskBudget="220",maxPositionValue="6000"
        )).single{it.variant==LabVariant.SPLIT_ENTRY}
        assertEquals(1,split.events.count{it.type=="BUY"})
        assertEquals(100,split.sharesBought)
        assertTrue(split.events.any{it.type=="SKIP" && it.date==labDate(23)})
        assertEquals(LabStatus.CLOSED,split.status)
        assertTrue(split.events.any{it.type=="TARGET" && it.date==labDate(23)})
    }

    @Test fun openThroughStopEstablishesFirstTriggerEvenIfTargetIsTouchedLater() {
        val result=LabRules.replay(labInput(labBar(21),
            labBar(22,open="9.50",high="11.20",low="9.40",close="11.00"),
            labBar(23,open="10.50",high="10.60",low="10.40",close="10.50"))).first()
        assertEquals(LabStatus.CLOSED,result.status)
        assertEquals(labDate(22),result.events.single{it.type=="STOP"}.date)
        assertTrue(result.events.none{it.type=="AMBIGUOUS"})
    }

    @Test fun roundsDownToWholeLotsAndReservesCashForBothOrdersAtTheLimit() {
        val input = labInput(labBar(21), cash = "1020")
        val baseline = LabRules.replay(input).first()
        assertEquals(LabVariant.BASELINE, baseline.variant)
        assertEquals(100, baseline.sharesBought)
        assertEquals("51", baseline.plannedRisk)
        assertEquals("5", baseline.costs)
        assertEquals(LabStatus.NO_ENTRY, LabRules.replay(input.copy(cash = "1019.99")).first().status)
    }

    @Test fun atrUsesCompletedPreSignalTrueRangesIncludingPreviousClose() {
        val input = labInput(labBar(21))
        val bars = input.bars.toMutableList()
        // Prior close 10 produces TR 0.50 on this gapped day; next day's previous close
        // now produces TR 0.40. The signal bar's wide range must have no effect on ATR.
        bars[18] = labBar(18, open = "10.40", high = "10.50", low = "10.25", close = "10.30")
        bars[20] = labBar(20, high = "12", low = "8")
        val atr = LabRules.replay(input.copy(bars = bars)).single { it.variant == LabVariant.ATR_STOP }
        assertEquals("9.62", atr.initialStop)
        assertEquals(100, atr.sharesBought)
    }

    @Test fun structuralStopUsesTheLowestLowBeforeTheSignal() {
        val input = labInput(labBar(21, low = "9.55"))
        val bars = input.bars.toMutableList()
        bars[19] = labBar(19, low = "9.60")
        bars[20] = labBar(20, low = "9.50")
        val result = LabRules.replay(input.copy(bars = bars)).single { it.variant == LabVariant.STRUCTURE_STOP }
        assertEquals("9.60", result.initialStop)
        assertEquals("11.10", result.initialTarget)
    }

    @Test fun splitOrderSharesCashRiskAndFeesWithTheFirstLot() {
        val result = LabRules.replay(
            labInput(
                labBar(21),
                labBar(22, high = "10.80", low = "9.95", close = "10.70"),
                labBar(23, open = "10.70", high = "10.88", low = "10.65", close = "10.75"),
                cash = "3500", riskBudget = "220", maxPositionValue = "6000",
            ),
        ).single { it.variant == LabVariant.SPLIT_ENTRY }
        val buys = result.events.filter { it.type == "BUY" }
        assertEquals(listOf(100, 100), buys.map { it.shares })
        assertEquals(listOf(labDate(21), labDate(23)), buys.map { it.date })
        assertEquals("167", result.plannedRisk)
        assertEquals("10", result.costs)
        assertEquals(200, result.sharesOpen)
    }

    @Test fun entryDayStopWaitsForTPlusOneAndBlockedSessionsBeforeGapSell() {
        val result = LabRules.replay(
            labInput(
                labBar(21, low = "9.50", close = "9.65"),
                labBar(22, open = "9.05", high = "9.05", low = "9.05", close = "9.05", sellAllowed = false),
                labBar(23, open = "8.50", high = "8.65", low = "8.40", close = "8.50"),
            ),
        ).first()
        assertEquals(LabStatus.CLOSED, result.status)
        assertEquals(labDate(22), result.events.single { it.type == "UNFILLED" }.date)
        assertEquals(labDate(23), result.events.single { it.type == "SELL" }.date)
        assertEquals("-160", result.realizedPnl)
        assertNull(result.unrealizedPnl)
        assertTrue(BigDecimal(result.plannedRisk) < BigDecimal(result.realizedPnl).abs())
    }

    @Test fun touchingBothDailyLevelsLeavesExitAmbiguous() {
        val result = LabRules.replay(
            labInput(labBar(21, high = "11.40", low = "9.50"), labBar(22)),
        ).first()
        assertEquals(LabStatus.AMBIGUOUS, result.status)
        assertEquals(labDate(21), result.events.single { it.type == "AMBIGUOUS" }.date)
        assertEquals(0, result.sharesSold)
        assertNull(result.realizedPnl)
        assertNull(result.unrealizedPnl)
    }

    @Test fun trailingDisablesFixedTargetAndRatchetsFromCompletedCloses() {
        val results = LabRules.replay(
            labInput(
                labBar(21),
                labBar(22, open = "10.25", high = "11.70", low = "10.20", close = "11.40"),
                labBar(23, open = "11.50", high = "12.10", low = "11.45", close = "12"),
                labBar(24, open = "12", high = "13", low = "10.90", close = "11"),
                labBar(25, open = "10.90", high = "11", low = "10.80", close = "10.90"),
            ),
        )
        val trail = results.single { it.variant == LabVariant.TRAILING_EXIT }
        assertEquals(labDate(23), results.first().events.single { it.type == "SELL" }.date)
        assertNull(trail.initialTarget)
        assertEquals(listOf("10.60", "11.16"), trail.events.filter { it.type == "TRAIL_RAISED" }.map { it.price })
        assertEquals(labDate(24), trail.events.single { it.type == "TRAIL" }.date)
        assertEquals(labDate(25), trail.events.single { it.type == "SELL" }.date)
    }

    @Test fun blockedFirstSessionExpiresTheSignal() {
        val result = LabRules.replay(
            labInput(labBar(21, volume = "0"), labBar(22)),
        ).first()
        assertEquals(LabStatus.NO_ENTRY, result.status)
        assertEquals(0, result.sharesBought)
        assertEquals(labDate(21), result.events.single { it.type == "SKIP" }.date)
    }

    @Test fun adverseSlippageAffectsBothExecutionPricesAndNetPnl() {
        val input = labInput(
            labBar(21, low = "9.50"),
            labBar(22, open = "9.55", high = "9.70", low = "9.45", close = "9.55"),
        )
        val result = LabRules.replay(input.copy(slippageBps = "50")).first()
        assertEquals("10.05", result.events.single { it.type == "BUY" }.price)
        assertEquals("9.50", result.events.single { it.type == "SELL" }.price)
        assertEquals("61", result.plannedRisk)
        assertEquals("20", result.costs)
        assertEquals("-65", result.realizedPnl)
    }

    @Test fun aStoppedPositionWithNoLaterPermittedSaleRemainsOpenAndMarked() {
        val result = LabRules.replay(
            labInput(
                labBar(21, low = "9.50", close = "9.65"),
                labBar(22, open = "9.05", high = "9.05", low = "9.05", close = "9.05", sellAllowed = false),
            ),
        ).first()
        assertEquals(LabStatus.OPEN, result.status)
        assertEquals(100, result.sharesOpen)
        assertNull(result.realizedPnl)
        assertNull(result.returnPct)
        assertEquals("-100", result.unrealizedPnl)
        assertEquals(labDate(22), result.markDate)
        assertEquals("EXIT_PENDING", result.events.last().type)
    }

    @Test fun splitDoesNotCarryAnAddOrderBeyondItsNextSession() {
        val result = LabRules.replay(
            labInput(
                labBar(21),
                labBar(22, high = "10.80", low = "9.95", close = "10.70"),
                labBar(23, open = "10.65", high = "10.88", low = "10.65", close = "10.75"),
                labBar(24, open = "10.70", high = "10.88", low = "10.65", close = "10.75"),
                cash = "3500", riskBudget = "220", maxPositionValue = "6000",
            ),
        ).single { it.variant == LabVariant.SPLIT_ENTRY }
        assertEquals(listOf(labDate(21)), result.events.filter { it.type == "BUY" }.map { it.date })
        assertEquals(labDate(23), result.events.single { it.type == "SKIP" }.date)
    }

    @Test fun priceBasisAndMissingHistoryAreUnknown() {
        val input = labInput(labBar(21))
        for (candidate in listOf(
            input.copy(rawPricesConfirmed = false),
            input.copy(sessionsConfirmed = false),
            input.copy(bars = input.bars.takeLast(3)),
        )) {
            assertEquals(setOf(LabStatus.UNKNOWN), LabRules.replay(candidate).map { it.status }.toSet())
        }
    }

    @Test fun rejectsUnsortedDatesInconsistentRangesAndNonDecimalAmounts() {
        val input = labInput(labBar(21))
        val invalidInputs = listOf(
            input.copy(bars = input.bars.reversed()),
            input.copy(bars = input.bars.dropLast(1) + labBar(21, high = "9.99")),
            input.copy(bars = input.bars.dropLast(1) + labBar(21).copy(date = labDate(20))),
            input.copy(slippageBps = "NaN"),
            input.copy(cash = "1e3"),
        )
        invalidInputs.forEach { assertThrows(IllegalArgumentException::class.java) { LabRules.replay(it) } }
    }
}

internal fun labInput(
    vararg after: LabBar,
    cash: String = "1500",
    riskBudget: String = "150",
    maxPositionValue: String = "2000",
): LabInput = LabInput(
    clientId = "lab-test-1",
    instrument = "sh600000",
    source = "synthetic test fixture",
    signalDate = labDate(20),
    rawPricesConfirmed = true,
    sessionsConfirmed = true,
    equity = "10000",
    cash = cash,
    riskBudget = riskBudget,
    maxPositionValue = maxPositionValue,
    feePerOrder = "5",
    slippageBps = "0",
    bars = (0..20).map { labBar(it) } + after,
)

internal fun labBar(
    index: Int,
    open: String = "10",
    high: String = "10.10",
    low: String = "9.90",
    close: String = "10",
    volume: String = "100000",
    sellAllowed: Boolean = true,
): LabBar = LabBar(labDate(index), open, high, low, close, volume, true, true, sellAllowed)

internal fun labDate(index: Int): String = LocalDate.of(2024, 1, 2).plusDays(index.toLong()).toString()
