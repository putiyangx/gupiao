package com.example.domain.model

import java.util.Locale

object AlertConditions {
    fun needsTechnicals(type: AlertType): Boolean = when (type) {
        AlertType.MA_GOLDEN_CROSS, AlertType.MA_DEATH_CROSS,
        AlertType.RSI_OVERSOLD, AlertType.RSI_OVERBOUGHT -> true
        else -> false
    }

    fun message(
        threshold: Double,
        type: AlertType,
        quote: StockQuote,
        indicators: TechnicalIndicators?,
    ): String? {
        val priceStr = String.format(Locale.CHINA, "%.2f", quote.price)
        val threshStr = String.format(Locale.CHINA, "%.2f", threshold)
        val pctStr = String.format(Locale.CHINA, "%.2f", quote.changePct)

        return when (type) {
            AlertType.BUY_BELOW -> {
                if (quote.price <= threshold) {
                    "最新价 ¥$priceStr 已回落至买入目标 ¥$threshStr 下方（日涨跌 $pctStr%），可关注低吸机会。"
                } else null
            }
            AlertType.SELL_ABOVE -> {
                if (quote.price >= threshold) {
                    "最新价 ¥$priceStr 已触及止盈目标 ¥$threshStr（日涨跌 $pctStr%），可考虑分批兑现。"
                } else null
            }
            AlertType.STOP_LOSS -> {
                if (quote.price <= threshold) {
                    "风险提示：最新价 ¥$priceStr 跌破止损防线 ¥$threshStr，请核查持仓风控计划。"
                } else null
            }
            AlertType.PCT_SURGE -> {
                if (quote.changePct >= threshold) {
                    "盘中拉升异动：当前涨幅 +$pctStr%（高于设定阈值 +$threshStr%），最新价 ¥$priceStr。"
                } else null
            }
            AlertType.PCT_DROP -> {
                if (quote.changePct <= -kotlin.math.abs(threshold)) {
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
                if (rsi <= threshold) {
                    "RSI(14) 降至 ${String.format(Locale.CHINA, "%.1f", rsi)}（低于 $threshStr 超卖线），最新价 ¥$priceStr。"
                } else null
            }
            AlertType.RSI_OVERBOUGHT -> {
                val rsi = indicators?.rsi14 ?: return null
                if (rsi >= threshold) {
                    "RSI(14) 升至 ${String.format(Locale.CHINA, "%.1f", rsi)}（高于 $threshStr 超买线），最新价 ¥$priceStr。"
                } else null
            }
        }
    }
}
