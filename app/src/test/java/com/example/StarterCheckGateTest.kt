package com.example

import com.example.domain.starter.StarterCheckInput
import com.example.ui.StarterCheckGate
import com.example.ui.hasExplicitStarterPlanInputs
import com.example.ui.isStarterAssessmentFresh
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StarterCheckGateTest {
    private val initial = StarterCheckInput("sh600000", "100000", "50000", "20000", "0", "0")

    @Test
    fun editedInputInvalidatesOldResponseEvenIfValuesAreRestored() {
        val gate = StarterCheckGate()
        val original = checkNotNull(gate.start("first", "PAPER", initial))
        val changed = initial.copy(costBuffer = "30", fundamentalsConfirmed = true)

        assertTrue(gate.isCurrent(original, "first", "PAPER", initial))
        assertFalse(gate.isCurrent(original, "first", "PAPER", changed))
        gate.invalidate()
        assertFalse(gate.isCurrent(original, "first", "PAPER", initial))

        val newer = checkNotNull(gate.start("first", "PAPER", initial))
        assertFalse(gate.isCurrent(original, "first", "PAPER", initial))
        assertTrue(gate.isCurrent(newer, "first", "PAPER", initial))
    }

    @Test
    fun modeAndAccountStillGatePrefillAfterResponse() {
        val gate = StarterCheckGate()
        val result = checkNotNull(gate.start("first", "PAPER", initial))
        assertFalse(gate.isCurrent(result, "first", "LIVE", initial))
        assertFalse(gate.isCurrent(result, "other-account", "PAPER", initial))
        assertNull(gate.start("first", "LIVE", initial))
        assertFalse(gate.isCurrent(result, "first", "PAPER", initial))
        assertNotNull(gate.start("other-account", "PAPER", initial))
    }

    @Test
    fun assessmentExpiryAndFutureClockBothBlockPrefill() {
        val checkedAt = 1_000_000L
        val expiry = checkedAt + 300_000
        assertTrue(isStarterAssessmentFresh(checkedAt, expiry, checkedAt - 30_000))
        assertFalse(isStarterAssessmentFresh(checkedAt, expiry, checkedAt - 30_001))
        assertTrue(isStarterAssessmentFresh(checkedAt, expiry, expiry - 1))
        assertFalse(isStarterAssessmentFresh(checkedAt, expiry, expiry))
        assertFalse(isStarterAssessmentFresh(checkedAt, checkedAt, checkedAt))
    }

    @Test
    fun blankAmountsAndExplicitZeroDifferAndChecksDefaultToUnconfirmed() {
        val input = StarterCheckInput("sh600000")
        assertTrue(input.costBuffer.isEmpty())
        assertFalse(input.fundamentalsConfirmed)
        assertFalse(input.tradabilityConfirmed)
        assertFalse(input.hasExplicitStarterPlanInputs())
        assertFalse(initial.hasExplicitStarterPlanInputs())
        assertTrue(initial.copy(fundamentalsConfirmed = true, tradabilityConfirmed = true).hasExplicitStarterPlanInputs())

        val gate = StarterCheckGate()
        val blank = checkNotNull(gate.start("first", "PAPER", input))
        assertFalse(gate.isCurrent(blank, "first", "PAPER", input.copy(costBuffer = "0")))
    }
}
