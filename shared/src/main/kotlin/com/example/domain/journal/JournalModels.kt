package com.example.domain.journal

data class TradePlanInput(
    val clientId: String,
    val mode: String,
    val symbol: String,
    val name: String,
    val method: String,
    val rationale: String,
    val invalidation: String,
    val entryPrice: String,
    val stopPrice: String,
    val plannedShares: Int,
    val riskBudget: String,
    val evidence: String = "",
    val targetPrice: String? = null,
)

data class TradeFillInput(
    val clientId: String,
    val side: String,
    val quantity: Int,
    val price: String,
    val fees: String?,
    val executedAt: Long,
    val note: String = "",
)

data class TradeReviewInput(
    val followedPlan: String,
    val lesson: String,
    val nextRule: String,
    val ledgerVersion: Long,
)

data class TradeFeeInput(val clientId: String, val fees: String?, val reason: String)

data class JournalFeeChange(
    val id: Long,
    val clientId: String,
    val previousFees: String?,
    val fees: String?,
    val reason: String,
    val recordedAt: Long,
)

data class JournalFill(
    val id: Long,
    val input: TradeFillInput,
    val recordedAt: Long,
    val voidedAt: Long? = null,
    val voidReason: String? = null,
    val effectiveFees: String? = null,
    val feeChanges: List<JournalFeeChange> = emptyList(),
)

data class JournalReview(val input: TradeReviewInput, val recordedAt: Long)

data class JournalPlan(
    val id: Long,
    val input: TradePlanInput,
    val createdAt: Long,
    val status: String,
    val plannedRisk: String,
    val remainingShares: Int,
    val netPnl: String?,
    val rMultiple: String?,
    val retrospective: Boolean,
    val observations: List<String>,
    val fills: List<JournalFill>,
    val review: JournalReview?,
    val exclusionReason: String?,
    val ledgerVersion: Long,
)

data class JournalMethodStats(
    val method: String,
    val sampleCount: Int,
    val totalNetPnl: String,
    val averageNetPnl: String,
)

data class JournalStats(
    val closedCount: Int = 0,
    val netSampleCount: Int = 0,
    val missingFeesCount: Int = 0,
    val pendingReviewCount: Int = 0,
    val excludedCount: Int = 0,
    val retrospectiveCount: Int = 0,
    val winCount: Int = 0,
    val lossCount: Int = 0,
    val breakevenCount: Int = 0,
    val totalNetPnl: String? = null,
    val averageNetPnl: String? = null,
    val winRatePct: String? = null,
    val prospectiveReviewedCount: Int = 0,
    val followedPlanCount: Int = 0,
    val partlyFollowedCount: Int = 0,
    val notFollowedCount: Int = 0,
    val unsureReviewCount: Int = 0,
    val disciplineRatePct: String? = null,
    val methodStats: List<JournalMethodStats> = emptyList(),
)

data class JournalSnapshot(
    val mode: String = "PAPER",
    val plans: List<JournalPlan> = emptyList(),
    val stats: JournalStats = JournalStats(),
)
