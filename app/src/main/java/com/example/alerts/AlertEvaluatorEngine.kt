package com.example.alerts

import android.content.Context
import com.example.data.local.AlertRuleEntity
import com.example.data.repository.MarketDataRepository
import com.example.data.repository.PortfolioRepository
import com.example.domain.indicators.TechnicalIndicatorCalculator
import com.example.domain.model.AShareTradingSessionHelper
import com.example.domain.model.AlertType
import com.example.domain.model.KlinePeriod
import com.example.domain.model.StockQuote
import com.example.domain.model.TechnicalIndicators
import java.util.Locale

data class TriggeredAlertEvent(
    val alertId: Long,
    val symbol: String,
    val name: String,
    val alertType: AlertType,
    val title: String,
    val message: String,
    val price: Double,
)

class AlertEvaluatorEngine(
    private val context: Context,
    private val portfolioRepository: PortfolioRepository,
    private val marketDataRepository: MarketDataRepository,
) {
    suspend fun evaluate(
        quotes: Map<String, StockQuote>,
        cachedIndicators: Map<String, TechnicalIndicators> = emptyMap(),
        fetchMissingTechnicals: Boolean = false,
        tradingHoursOnly: Boolean = false,
        nowMillis: Long = System.currentTimeMillis(),
    ): List<TriggeredAlertEvent> {
        if (tradingHoursOnly && !AShareTradingSessionHelper.isTradingSession(nowMillis)) {
            return emptyList()
        }

        val enabledRules = portfolioRepository.getEnabledAlertsOnce()
        if (enabledRules.isEmpty()) return emptyList()

        val triggeredEvents = mutableListOf<TriggeredAlertEvent>()
        val indicatorCache = cachedIndicators.toMutableMap()

        for (rule in enabledRules) {
            val quote = quotes[rule.symbol] ?: continue
            if (quote.price <= 0.0) continue

            val cooldownMs = rule.cooldownMinutes.coerceAtLeast(1) * 60_000L
            if (rule.lastTriggeredAt > 0L && (nowMillis - rule.lastTriggeredAt) < cooldownMs) {
                continue
            }

            val alertType = runCatching { AlertType.valueOf(rule.alertType) }.getOrNull() ?: continue
            val needsTechnicals = alertType == AlertType.MA_GOLDEN_CROSS ||
                alertType == AlertType.MA_DEATH_CROSS ||
                alertType == AlertType.RSI_OVERSOLD ||
                alertType == AlertType.RSI_OVERBOUGHT

            val indicators = if (needsTechnicals) {
                indicatorCache[rule.symbol] ?: if (fetchMissingTechnicals) {
                    val bars = marketDataRepository.fetchKline(rule.symbol, KlinePeriod.DAY, 60)
                        .getOrDefault(emptyList())
                    TechnicalIndicatorCalculator.calculateIndicators(bars).also {
                        indicatorCache[rule.symbol] = it
                    }
                } else {
                    null
                }
            } else {
                null
            }

            val message = evaluateRuleMessage(rule, alertType, quote, indicators) ?: continue
            val suffix = if (rule.triggerOnce) "（单次提醒已自动关闭）" else ""
            val fullMessage = "$message$suffix"
            val title = "${alertType.shortBadge}提醒 · ${quote.name}(${quote.code})"

            portfolioRepository.recordAlertTrigger(
                alertId = rule.id,
                symbol = rule.symbol,
                name = quote.name,
                alertType = alertType,
                triggerPrice = quote.price,
                message = fullMessage,
                triggeredAt = nowMillis
            )

            if (rule.triggerOnce && rule.id > 0L) {
                portfolioRepository.toggleAlertEnabled(rule.id, false)
            }

            NotificationHelper.postStockAlert(
                context = context,
                notificationId = (rule.id.toInt() * 31 + rule.symbol.hashCode()),
                symbol = rule.symbol,
                title = title,
                message = fullMessage
            )

            triggeredEvents.add(
                TriggeredAlertEvent(
                    alertId = rule.id,
                    symbol = rule.symbol,
                    name = quote.name,
                    alertType = alertType,
                    title = title,
                    message = fullMessage,
                    price = quote.price
                )
            )
        }

        return triggeredEvents
    }

    private fun evaluateRuleMessage(
        rule: AlertRuleEntity,
        type: AlertType,
        quote: StockQuote,
        indicators: TechnicalIndicators?,
    ): String? {
        val priceStr = String.format(Locale.CHINA, "%.2f", quote.price)
        val threshStr = String.format(Locale.CHINA, "%.2f", rule.thresholdValue)
        val pctStr = String.format(Locale.CHINA, "%.2f", quote.changePct)

        return when (type) {
            AlertType.BUY_BELOW -> {
                if (quote.price <= rule.thresholdValue) {
                    "最新价 ¥$priceStr 已回落至买入目标 ¥$threshStr 下方（日涨跌 $pctStr%），可关注低吸机会。"
                } else null
            }
            AlertType.SELL_ABOVE -> {
                if (quote.price >= rule.thresholdValue) {
                    "最新价 ¥$priceStr 已触及止盈目标 ¥$threshStr（日涨跌 $pctStr%），可考虑分批兑现。"
                } else null
            }
            AlertType.STOP_LOSS -> {
                if (quote.price <= rule.thresholdValue) {
                    "风险提示：最新价 ¥$priceStr 跌破止损防线 ¥$threshStr，请核查持仓风控计划。"
                } else null
            }
            AlertType.PCT_SURGE -> {
                if (quote.changePct >= rule.thresholdValue) {
                    "盘中拉升异动：当前涨幅 +$pctStr%（高于设定阈值 +$threshStr%），最新价 ¥$priceStr。"
                } else null
            }
            AlertType.PCT_DROP -> {
                if (quote.changePct <= -kotlin.math.abs(rule.thresholdValue)) {
                    "盘中急跌预警：当前跌幅 $pctStr%（超过设定阈值 -$threshStr%），最新价 ¥$priceStr。"
                } else null
            }
            AlertType.MA_GOLDEN_CROSS -> {
                if (indicators?.maGoldenCross == true) {
                    "日线 MA5(${String.format(Locale.CHINA, "%.2f", indicators.ma5 ?: 0.0)}) 上穿 MA20 形成金叉，最新价 ¥$priceStr。"
                } else null
            }
            AlertType.MA_DEATH_CROSS -> {
                if (indicators?.maDeathCross == true) {
                    "日线 MA5(${String.format(Locale.CHINA, "%.2f", indicators.ma5 ?: 0.0)}) 下穿 MA20 形成死叉预警，最新价 ¥$priceStr。"
                } else null
            }
            AlertType.RSI_OVERSOLD -> {
                val rsi = indicators?.rsi14 ?: return null
                if (rsi <= rule.thresholdValue) {
                    "RSI(14) 降至 ${String.format(Locale.CHINA, "%.1f", rsi)}（低于 $threshStr 超卖线），最新价 ¥$priceStr。"
                } else null
            }
            AlertType.RSI_OVERBOUGHT -> {
                val rsi = indicators?.rsi14 ?: return null
                if (rsi >= rule.thresholdValue) {
                    "RSI(14) 升至 ${String.format(Locale.CHINA, "%.1f", rsi)}（高于 $threshStr 超买线），最新价 ¥$priceStr。"
                } else null
            }
        }
    }
}
