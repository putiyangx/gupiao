package com.example.domain.system

/** Append-only companion records. Journal plans and executions remain the source of trading facts. */
data class SystemRecord<T>(val id: Long, val input: T, val recordedAt: Long)

data class ResearchInput(
    val clientId: String, val mode: String, val symbol: String, val name: String,
    val business: String, val whyNow: String, val counterEvidence: String, val invalidation: String,
    val sourceUrl: String, val sourceAt: Long, val sourceKind: String,
    val discovery: String, val entryCondition: String, val withinPlan: String, val action: String,
    val sector: String = "", val themes: List<String> = emptyList(), val planId: Long? = null,
)
data class HoldingDecisionInput(
    val clientId: String, val mode: String, val planId: Long, val ledgerVersion: Long,
    val thesisValid: String, val newEvidence: String, val sourceUrl: String,
    val invalidationTriggered: String, val wouldEnterNow: String,
    val decision: String, val adherence: String, val reason: String,
)
data class OrderContextInput(
    val clientId: String, val mode: String, val planId: Long, val ledgerVersion: Long,
    val fillIds: List<Long>, val orderKey: String, val kind: String, val origin: String, val reason: String,
)
data class RiskPositionInput(
    val symbol: String, val name: String, val sector: String, val themes: List<String>,
    val shares: Int, val price: String, val stopPrice: String?, val feesBuffer: String,
    val planId: Long? = null,
)
data class PortfolioRiskInput(
    val clientId: String, val mode: String, val asOf: Long, val equity: String, val cash: String,
    val fullAccountConfirmed: Boolean, val positions: List<RiskPositionInput>,
    val proposedBuy: RiskPositionInput? = null,
)
data class RiskBucket(val label: String, val value: String, val equityPct: String)
data class RiskView(
    val equity: String, val cash: String, val invested: String,
    val sectors: List<RiskBucket>, val themes: List<RiskBucket>,
    val knownStopRisk: String, val unknownRiskCount: Int, val unplannedCount: Int,
)
data class PortfolioRiskRecord(
    val id: Long, val input: PortfolioRiskInput, val recordedAt: Long,
    val before: RiskView, val after: RiskView?, val notes: List<String>,
)
data class SystemRuleInput(
    val clientId: String, val version: String, val title: String,
    val entryRule: String, val exitRule: String, val sizingRule: String, val costRule: String,
    val validationStart: Long, val benchmark: String = "sh000300",
)
data class SignalInput(
    val clientId: String, val mode: String, val ruleVersion: String, val symbol: String,
    val signalAt: Long, val phase: String, val regime: String, val status: String,
    val reason: String, val planId: Long? = null,
)
data class SignalUpdateInput(
    val clientId: String, val mode: String, val signalId: Long,
    val status: String, val reason: String, val planId: Long? = null,
)
data class SignalRecord(
    val id: Long, val input: SignalInput, val recordedAt: Long,
    val updates: List<SystemRecord<SignalUpdateInput>>, val status: String, val planId: Long?,
    val retrospective: Boolean,
)
/** Exactly 21 consecutive common trading sessions: exit close and the fixed twentieth session. */
data class FollowupPoint(val date: String, val stockClose: String, val benchmarkClose: String)
data class FixedFollowupInput(
    val clientId: String, val mode: String, val planId: Long, val ledgerVersion: Long,
    val sourceUrl: String, val samePriceBasisConfirmed: Boolean,
    val consecutiveSessionsConfirmed: Boolean, val points: List<FollowupPoint>,
)
data class FixedFollowupRecord(
    val id: Long, val input: FixedFollowupInput, val recordedAt: Long,
    val stockReturnPct: String?, val benchmarkReturnPct: String?, val excessPct: String?,
    val note: String,
)
data class FrequencyStats(
    val from: Long?, val to: Long?, val orderCount: Int, val entryCount: Int, val addCount: Int,
    val exitCount: Int, val rebalanceCount: Int, val plannedCount: Int, val spontaneousCount: Int,
    val unclassifiedFillCount: Int, val activeFillCount: Int,
    val knownFees: String, val unknownFeeCount: Int, val tradedValue: String,
)
data class RuleValidation(
    val version: String, val phase: String, val regime: String,
    val signalCount: Int, val takenCount: Int, val skippedCount: Int, val unfilledCount: Int,
    val pendingCount: Int, val closedCount: Int, val netSampleCount: Int,
    val missingFeesCount: Int, val excludedCount: Int, val retrospectiveCount: Int,
    val averageNetPnl: String?, val averageWin: String?, val averageLoss: String?,
    val winCount: Int, val lossCount: Int, val benchmarkSampleCount: Int,
    val averagePostExitExcessPct: String?, val note: String,
    val pendingReviewCount: Int = 0,
)
data class TradingSystemSnapshot(
    val mode: String, val research: List<SystemRecord<ResearchInput>>,
    val decisions: List<SystemRecord<HoldingDecisionInput>>,
    val orderContexts: List<SystemRecord<OrderContextInput>>,
    val portfolios: List<PortfolioRiskRecord>, val rules: List<SystemRecord<SystemRuleInput>>,
    val signals: List<SignalRecord>, val followups: List<FixedFollowupRecord>,
    val frequency: FrequencyStats, val validation: List<RuleValidation>,
)
