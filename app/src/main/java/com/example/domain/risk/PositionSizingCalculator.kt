package com.example.domain.risk

import java.math.BigDecimal

sealed interface PositionSizingValidationError {
    data object BuyPriceEmptyOrInvalid : PositionSizingValidationError
    data object StopLossEmptyOrInvalid : PositionSizingValidationError
    data object RiskBudgetEmptyOrInvalid : PositionSizingValidationError
    data object StopLossNotBelowBuyPrice : PositionSizingValidationError
}

data class PositionSizingResult(
    val buyPrice: BigDecimal,
    val stopLossPrice: BigDecimal,
    val riskBudgetYuan: BigDecimal,
    val riskPerShare: BigDecimal,
    val estimatedShares: Long,
    val requiredCapitalYuan: BigDecimal,
    val estimatedLossAtStopYuan: BigDecimal,
    val insufficientForOneShare: Boolean,
)

sealed interface PositionSizingCalculation {
    data class Success(val result: PositionSizingResult) : PositionSizingCalculation
    data class Invalid(val errors: Set<PositionSizingValidationError>) : PositionSizingCalculation
}

object PositionSizingCalculator {

    fun calculate(
        buyPriceInput: String,
        stopLossInput: String,
        riskBudgetInput: String,
    ): PositionSizingCalculation {
        val errors = linkedSetOf<PositionSizingValidationError>()

        val buyPrice = parsePositiveFiniteDecimal(buyPriceInput)
        if (buyPrice == null) {
            errors.add(PositionSizingValidationError.BuyPriceEmptyOrInvalid)
        }

        val stopLoss = parsePositiveFiniteDecimal(stopLossInput)
        if (stopLoss == null) {
            errors.add(PositionSizingValidationError.StopLossEmptyOrInvalid)
        }

        val riskBudget = parsePositiveFiniteDecimal(riskBudgetInput)
        if (riskBudget == null) {
            errors.add(PositionSizingValidationError.RiskBudgetEmptyOrInvalid)
        }

        if (buyPrice != null && stopLoss != null && stopLoss.compareTo(buyPrice) >= 0) {
            errors.add(PositionSizingValidationError.StopLossNotBelowBuyPrice)
        }

        if (errors.isNotEmpty() || buyPrice == null || stopLoss == null || riskBudget == null) {
            return PositionSizingCalculation.Invalid(errors)
        }

        val riskPerShare = buyPrice.subtract(stopLoss)
        val estimatedSharesDecimal = riskBudget.divideToIntegralValue(riskPerShare)
        val estimatedShares = runCatching { estimatedSharesDecimal.longValueExact() }.getOrElse {
            Long.MAX_VALUE
        }
        val sharesDecimal = BigDecimal.valueOf(estimatedShares)
        val requiredCapitalYuan = buyPrice.multiply(sharesDecimal)
        val estimatedLossAtStopYuan = riskPerShare.multiply(sharesDecimal)

        return PositionSizingCalculation.Success(
            PositionSizingResult(
                buyPrice = buyPrice,
                stopLossPrice = stopLoss,
                riskBudgetYuan = riskBudget,
                riskPerShare = riskPerShare,
                estimatedShares = estimatedShares,
                requiredCapitalYuan = requiredCapitalYuan,
                estimatedLossAtStopYuan = estimatedLossAtStopYuan,
                insufficientForOneShare = estimatedShares == 0L
            )
        )
    }

    private fun parsePositiveFiniteDecimal(raw: String): BigDecimal? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null
        if (trimmed.equals("NaN", ignoreCase = true) ||
            trimmed.contains("Infinity", ignoreCase = true)
        ) {
            return null
        }
        val parsed = runCatching { BigDecimal(trimmed) }.getOrNull() ?: return null
        val asDouble = parsed.toDouble()
        if (!asDouble.isFinite()) return null
        if (parsed.compareTo(BigDecimal.ZERO) <= 0) return null
        return parsed
    }
}
