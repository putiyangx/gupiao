package com.example.domain.model

enum class AShareMarket(val label: String, val prefix: String) {
    SH("沪A", "sh"),
    SZ("深A", "sz"),
    BJ("京A", "bj");

    companion object {
        fun fromCode(code: String): AShareMarket {
            val clean = code.trim()
            return when {
                clean.startsWith("4") || clean.startsWith("8") || clean.startsWith("92") -> BJ
                clean.startsWith("6") || clean.startsWith("9") -> SH
                else -> SZ
            }
        }

        fun toSymbol(code: String): String {
            val clean = code.trim().lowercase()
            if (clean.startsWith("sh") || clean.startsWith("sz") || clean.startsWith("bj")) {
                return clean
            }
            return "${fromCode(clean).prefix}$clean"
        }

        fun extractCode(symbol: String): String {
            val lower = symbol.trim().lowercase()
            return if (lower.startsWith("sh") || lower.startsWith("sz") || lower.startsWith("bj")) {
                lower.drop(2)
            } else {
                lower
            }
        }

        fun toEastmoneySecid(symbolOrCode: String): String {
            val symbol = toSymbol(symbolOrCode)
            val code = extractCode(symbol)
            val mkt = if (symbol.startsWith("sh")) "1" else "0"
            return "$mkt.$code"
        }

        fun isValidAShareCode(code: String): Boolean {
            if (code.length != 6 || !code.all { it.isDigit() }) return false
            return code.startsWith("60") ||
                code.startsWith("68") ||
                code.startsWith("00") ||
                code.startsWith("30") ||
                code.startsWith("43") ||
                code.startsWith("83") ||
                code.startsWith("87") ||
                code.startsWith("92")
        }
    }
}

data class StockQuote(
    val symbol: String,
    val code: String,
    val name: String,
    val market: AShareMarket,
    val price: Double,
    val prevClose: Double,
    val open: Double,
    val high: Double,
    val low: Double,
    val changeAmt: Double,
    val changePct: Double,
    val volumeLots: Long,
    val turnoverWan: Double,
    val turnoverRate: Double,
    val peRatio: Double,
    val amplitude: Double,
    val totalMarketCapYi: Double,
    val floatMarketCapYi: Double,
    val bid1Price: Double,
    val bid1VolumeLots: Long,
    val ask1Price: Double,
    val ask1VolumeLots: Long,
    val timestampLabel: String,
    val isIndex: Boolean = false,
    val observedAtMillis: Long? = null,
)

data class StockSearchResult(
    val symbol: String,
    val code: String,
    val name: String,
    val market: AShareMarket,
    val securityType: String,
)

enum class KlinePeriod(val label: String, val eastmoneyKlt: String, val tencentParam: String) {
    MINUTE("分时", "1", "min"),
    DAY("日K", "101", "day"),
    WEEK("周K", "102", "week"),
    MONTH("月K", "103", "month")
}

data class MinutePoint(
    val time: String,
    val price: Double,
    val avgPrice: Double,
    val volume: Long,
)

data class KlineBar(
    val date: String,
    val open: Double,
    val close: Double,
    val high: Double,
    val low: Double,
    val volume: Double,
    val turnover: Double,
    val changePct: Double,
    val ma5: Double? = null,
    val ma10: Double? = null,
    val ma20: Double? = null,
    val macdDif: Double? = null,
    val macdDea: Double? = null,
    val macdHist: Double? = null,
)

data class TechnicalIndicators(
    val ma5: Double?,
    val ma10: Double?,
    val ma20: Double?,
    val rsi14: Double?,
    val macdDif: Double?,
    val macdDea: Double?,
    val macdHist: Double?,
    val volumeRatio: Double?,
    val maGoldenCross: Boolean,
    val maDeathCross: Boolean,
) {
    val rsiZoneLabel: String
        get() = when {
            rsi14 == null -> "数据不足"
            rsi14 >= 70.0 -> "超买区间 (${String.format("%.1f", rsi14)})"
            rsi14 <= 30.0 -> "超卖区间 (${String.format("%.1f", rsi14)})"
            else -> "中性震荡 (${String.format("%.1f", rsi14)})"
        }
}

enum class ScreenerPreset(val label: String, val eastmoneySortField: String, val desc: Boolean = true) {
    HOT_GAINERS("今日涨幅榜", "f3", true),
    HIGH_TURNOVER("高换手活跃", "f8", true),
    HIGH_AMOUNT("成交额排行", "f6", true),
    PULLBACK_WATCH("跌幅观察", "f3", false)
}

enum class AlertType(
    val label: String,
    val shortBadge: String,
    val requiresPriceThreshold: Boolean,
    val requiresPctThreshold: Boolean,
) {
    BUY_BELOW("买入提醒 · 跌破目标价", "买点", true, false),
    SELL_ABOVE("卖出止盈 · 突破目标价", "止盈", true, false),
    STOP_LOSS("风控止损 · 跌破止损线", "止损", true, false),
    PCT_SURGE("盘中急涨 · 日涨幅超阈值", "急涨", false, true),
    PCT_DROP("盘中急跌 · 日跌幅超阈值", "急跌", false, true),
    MA_GOLDEN_CROSS("技术买点 · MA5上穿MA20金叉", "金叉", false, false),
    MA_DEATH_CROSS("技术卖点 · MA5下穿MA20死叉", "死叉", false, false),
    RSI_OVERSOLD("技术超卖 · RSI(14)低于阈值", "超卖", false, true),
    RSI_OVERBOUGHT("技术超买 · RSI(14)高于阈值", "超买", false, true)
}

data class StockNewsItem(
    val id: String,
    val title: String,
    val source: String,
    val publishTime: String,
    val url: String,
    val summary: String,
    val category: String,
    val symbol: String,
    val stockCode: String,
    val stockName: String,
)

data class AiStrategyAdvice(
    val symbol: String,
    val stockName: String,
    val signal: String,
    val confidenceScore: Int,
    val entryZone: String,
    val takeProfitTarget: String,
    val stopLossLevel: String,
    val technicalSummary: String,
    val newsImpact: String,
    val riskWarnings: List<String>,
    val generatedAt: String,
    val isPlaceholderSample: Boolean = true,
    val suggestedBuyPrice: Double? = null,
    val suggestedTakeProfitPrice: Double? = null,
    val suggestedStopLossPrice: Double? = null,
)

data class PortfolioBriefing(
    val headline: String,
    val summary: String,
    val keyFocusPoints: List<String>,
    val updatedAt: String,
    val isPlaceholderSample: Boolean = true,
)

data class HoldingWithQuote(
    val id: Long,
    val symbol: String,
    val code: String,
    val name: String,
    val shares: Int,
    val costPrice: Double,
    val targetTakeProfit: Double?,
    val targetStopLoss: Double?,
    val notes: String,
    val quote: StockQuote?,
) {
    val currentPrice: Double
        get() = quote?.price ?: costPrice

    val marketValue: Double
        get() = currentPrice * shares

    val totalCost: Double
        get() = costPrice * shares

    val totalPnl: Double
        get() = (currentPrice - costPrice) * shares

    val totalPnlPct: Double
        get() = if (costPrice > 0) ((currentPrice - costPrice) / costPrice) * 100.0 else 0.0

    val todayPnl: Double
        get() = (quote?.changeAmt ?: 0.0) * shares
}

data class PortfolioSummary(
    val totalMarketValue: Double,
    val totalCost: Double,
    val totalPnl: Double,
    val totalPnlPct: Double,
    val todayPnl: Double,
    val holdingCount: Int,
)

data class ReplayKlineDataset(
    val bars: List<KlineBar>,
    val sourceLabel: String,
    val adjustmentLabel: String = "前复权",
)
