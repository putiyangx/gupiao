package com.example.domain.lab

data class LabBar(
    val date: String,
    val open: String,
    val high: String,
    val low: String,
    val close: String,
    val volume: String,
    val tradable: Boolean,
    val buyAllowed: Boolean,
    val sellAllowed: Boolean,
)

data class LabInput(
    val clientId: String,
    val instrument: String,
    val source: String,
    val signalDate: String,
    val rawPricesConfirmed: Boolean,
    val sessionsConfirmed: Boolean,
    val equity: String,
    val cash: String,
    val riskBudget: String,
    val maxPositionValue: String,
    val feePerOrder: String,
    val slippageBps: String,
    val bars: List<LabBar>,
)

data class LabParameters(
    val entryPremiumPct: String,
    val fixedStopPct: String,
    val targetR: String,
    val maPeriod: Int,
    val atrPeriod: Int,
    val atrMultiplier: String,
    val structureLookback: Int,
    val firstEntryPct: String,
    val addTriggerR: String,
    val addExpirySessions: Int,
    val trailPct: String,
    val lotSize: Int,
)

enum class LabVariant { BASELINE, ATR_STOP, STRUCTURE_STOP, SPLIT_ENTRY, TRAILING_EXIT }

enum class LabStatus { UNKNOWN, NO_ENTRY, OPEN, CLOSED, AMBIGUOUS }

data class LabEvent(
    val date: String,
    val type: String,
    val reason: String,
    val shares: Int? = null,
    val price: String? = null,
    val fee: String? = null,
    val referencePrice: String? = null,
)

data class LabResult(
    val variant: LabVariant,
    val status: LabStatus,
    val reason: String,
    val initialStop: String? = null,
    val initialTarget: String? = null,
    val plannedRisk: String? = null,
    val costs: String = "0",
    val sharesBought: Int = 0,
    val sharesSold: Int = 0,
    val sharesOpen: Int = 0,
    val realizedPnl: String? = null,
    val unrealizedPnl: String? = null,
    val returnPct: String? = null,
    val events: List<LabEvent> = emptyList(),
    val markDate: String? = null,
    val markPrice: String? = null,
)

data class LabRun(
    val runId: String,
    val createdAt: Long,
    val rulesVersion: String,
    val datasetHash: String,
    val input: LabInput,
    val parameters: LabParameters,
    val results: List<LabResult>,
)

data class LabSnapshot(
    val rulesVersion: String,
    val maxBars: Int,
    val parameters: LabParameters,
    val recentRuns: List<LabRun>,
)
