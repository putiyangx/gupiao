package com.example.ui

import com.example.domain.starter.StarterCheckInput

internal data class StarterCheckTicket(
    val generation: Long,
    val scopeId: String,
    val input: StarterCheckInput,
)

internal class StarterCheckGate {
    private var generation = 0L
    private var active: StarterCheckTicket? = null

    fun start(scopeId: String, mode: String, input: StarterCheckInput): StarterCheckTicket? {
        invalidate()
        if (mode != "PAPER") return null
        return StarterCheckTicket(generation, scopeId, input).also { active = it }
    }

    fun invalidate() {
        generation++
        active = null
    }

    fun isCurrent(ticket: StarterCheckTicket, scopeId: String?, mode: String, input: StarterCheckInput): Boolean =
        mode == "PAPER" && active == ticket && ticket.scopeId == scopeId && ticket.input == input
}

internal fun isStarterAssessmentFresh(checkedAt: Long, expiresAt: Long, now: Long): Boolean =
    checkedAt > 0 && expiresAt > checkedAt && checkedAt <= now + 30_000L && now < expiresAt

internal fun StarterCheckInput.hasExplicitStarterPlanInputs(): Boolean =
    fundamentalsConfirmed && tradabilityConfirmed &&
        equity.isNotBlank() && cash.isNotBlank() && investedValue.isNotBlank() &&
        sameStockValue.isNotBlank() && costBuffer.isNotBlank()
