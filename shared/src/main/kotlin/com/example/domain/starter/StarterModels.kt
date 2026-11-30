package com.example.domain.starter

import com.example.domain.journal.TradePlanInput
import com.example.domain.model.KlineBar

data class StarterSource(val title: String, val url: String, val kind: String)
data class StarterRuleClause(val title: String, val body: String)
data class StarterRuleDefinition(
    val version: String,
    val title: String,
    val introduction: String,
    val clauses: List<StarterRuleClause>,
    val sources: List<StarterSource>,
)
data class StarterCheckInput(
    val symbol: String,
    val equity: String = "",
    val cash: String = "",
    val investedValue: String = "",
    val sameStockValue: String = "",
    val costBuffer: String = "",
    val fundamentalsConfirmed: Boolean = false,
    val tradabilityConfirmed: Boolean = false,
)
data class StarterCheck(val key: String, val title: String, val state: String, val detail: String)
data class StarterSizing(
    val quantity: Int,
    val entryFloor: String,
    val entryLimit: String,
    val stopPrice: String,
    val targetPrice: String,
    val plannedPrincipal: String,
    val costBuffer: String,
    val plannedWorstLoss: String,
    val riskBudget: String,
    val limitingFactors: List<String>,
)
data class StarterExitCheck(
    val planId: Long,
    val state: String,
    val asOfDate: String?,
    val reasons: List<String>,
)

data class StarterAssessment(
    val version: String,
    val title: String,
    val symbol: String,
    val name: String,
    val asOfDate: String?,
    val checkedAt: Long,
    val expiresAt: Long,
    val status: String,
    val summary: String,
    val dataSource: String,
    val priceBasis: String,
    val checks: List<StarterCheck>,
    val exits: List<StarterExitCheck>,
    val sizing: StarterSizing?,
    val planDraft: TradePlanInput?,
    val sources: List<StarterSource>,
)

data class StarterMarketData(
    val symbol: String,
    val name: String,
    val adjusted: List<KlineBar>,
    val unadjusted: List<KlineBar>,
    val benchmark: List<KlineBar>,
    val source: String,
    val fetchedAt: Long,
    val failure: String? = null,
)
