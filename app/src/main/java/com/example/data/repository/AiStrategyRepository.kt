package com.example.data.repository

import com.example.domain.model.AiStrategyAdvice
import com.example.domain.model.HoldingWithQuote
import com.example.domain.model.PortfolioBriefing
import com.example.domain.model.StockNewsItem
import com.example.domain.model.StockQuote
import com.example.domain.model.TechnicalIndicators
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

interface AiStrategyRepository {
    suspend fun generateStockStrategy(
        quote: StockQuote,
        indicators: TechnicalIndicators,
        holding: HoldingWithQuote?,
        recentNews: List<StockNewsItem>,
    ): Result<AiStrategyAdvice>

    suspend fun generatePortfolioBriefing(
        holdings: List<HoldingWithQuote>,
        watchlistQuotes: List<StockQuote>,
        recentNews: List<StockNewsItem>,
    ): Result<PortfolioBriefing>
}

/**
 * Builds rule-based examples from quotes, technical indicators, holding cost, and fetched news.
 */
class PlaceholderAiStrategyRepository : AiStrategyRepository {

    private val timeFormatter = SimpleDateFormat("HH:mm:ss", Locale.CHINA)

    override suspend fun generateStockStrategy(
        quote: StockQuote,
        indicators: TechnicalIndicators,
        holding: HoldingWithQuote?,
        recentNews: List<StockNewsItem>,
    ): Result<AiStrategyAdvice> = runCatching {
        delay(350L)

        val ma5 = indicators.ma5 ?: quote.price
        val ma20 = indicators.ma20 ?: quote.prevClose.takeIf { it > 0 } ?: quote.price
        val rsi = indicators.rsi14 ?: 50.0
        val macdHist = indicators.macdHist ?: 0.0

        val bullishSignals = buildList {
            if (indicators.maGoldenCross) add("MA5 上穿 MA20")
            if (quote.price > ma5 && ma5 > ma20) add("股价高于 MA5，且 MA5 高于 MA20")
            if (rsi <= 35.0) add("RSI(14) 不高于 35")
            if (macdHist > 0) add("MACD 柱值为正")
            if ((indicators.volumeRatio ?: 1.0) >= 1.3 && quote.changePct > 0) add("量比至少为 1.3，且当日股价上涨")
        }

        val bearishSignals = buildList {
            if (indicators.maDeathCross) add("MA5 下穿 MA20")
            if (rsi >= 72.0) add("RSI(14) 不低于 72")
            if (macdHist < 0 && quote.price < ma20) add("股价低于 MA20，且 MACD 柱值为负")
            if (quote.changePct <= -4.0) add("较前收盘价下跌至少 4%")
        }

        val signal: String
        val confidence: Int
        when {
            holding != null && holding.totalPnlPct >= 12.0 && rsi >= 68.0 -> {
                signal = "浮盈至少 12%，RSI 不低于 68"
                confidence = 78
            }
            holding != null && holding.totalPnlPct <= -7.0 && quote.price < ma20 -> {
                signal = "浮亏至少 7%，股价低于 MA20 参考价"
                confidence = 76
            }
            bullishSignals.size >= 2 && bearishSignals.isEmpty() -> {
                signal = "多项偏强条件出现"
                confidence = 74
            }
            bearishSignals.size >= 2 -> {
                signal = "多项偏弱条件出现"
                confidence = 70
            }
            else -> {
                signal = "未匹配示例组合"
                confidence = 68
            }
        }

        val supportLow = minOf(ma20, quote.price * 0.965)
        val supportHigh = minOf(ma5, quote.price * 0.992)
        val buyTarget = ((supportLow + supportHigh) / 2.0).let { kotlin.math.round(it * 100.0) / 100.0 }
        val takeProfitPrice = maxOf(quote.price * 1.08, ma5 * 1.07).let { kotlin.math.round(it * 100.0) / 100.0 }
        val stopLossPrice = minOf(ma20 * 0.96, quote.price * 0.94).let { kotlin.math.round(it * 100.0) / 100.0 }

        val entryZone = "¥${formatPrice(supportLow)} ~ ¥${formatPrice(supportHigh)}"
        val takeProfit = "¥${formatPrice(takeProfitPrice)}"
        val stopLoss = "¥${formatPrice(stopLossPrice)}"

        val techSummary = buildString {
            append("当前行情价 ¥${formatPrice(quote.price)}（日涨跌 ${formatPct(quote.changePct)}），")
            append("MA5=${indicators.ma5?.let(::formatPrice) ?: "暂无"} / MA20=${indicators.ma20?.let(::formatPrice) ?: "暂无"}，${indicators.rsiZoneLabel}。")
            if (bullishSignals.isNotEmpty()) {
                append("偏强条件：${bullishSignals.joinToString("；")}。")
            }
            if (bearishSignals.isNotEmpty()) {
                append("偏弱条件：${bearishSignals.joinToString("；")}。")
            }
            if (holding != null) {
                append(" 持仓成本 ¥${formatPrice(holding.costPrice)}，浮动盈亏 ${formatPct(holding.totalPnlPct)}。")
            }
        }

        val newsImpact = if (recentNews.isNotEmpty()) {
            val latest = recentNews.first()
            "近期共检索到 ${recentNews.size} 条公告/资讯，最新动态为「${latest.title}」（${latest.publishTime}）。点击资讯中的原文了解公告内容。"
        } else {
            "本次未取得相关公告或资讯。"
        }

        val risks = listOf(
            "示例价位由固定公式计算，均线缺失时会用最新价或前收盘价代替。",
            "价位提醒只反映行情是否达到阈值。"
        )

        AiStrategyAdvice(
            symbol = quote.symbol,
            stockName = quote.name,
            signal = signal,
            confidenceScore = confidence,
            entryZone = entryZone,
            takeProfitTarget = takeProfit,
            stopLossLevel = stopLoss,
            technicalSummary = techSummary,
            newsImpact = newsImpact,
            riskWarnings = risks,
            generatedAt = timeFormatter.format(Date()),
            isPlaceholderSample = true,
            suggestedBuyPrice = buyTarget,
            suggestedTakeProfitPrice = takeProfitPrice,
            suggestedStopLossPrice = stopLossPrice
        )
    }

    override suspend fun generatePortfolioBriefing(
        holdings: List<HoldingWithQuote>,
        watchlistQuotes: List<StockQuote>,
        recentNews: List<StockNewsItem>,
    ): Result<PortfolioBriefing> = runCatching {
        delay(250L)
        val topGainer = (holdings.mapNotNull { it.quote } + watchlistQuotes)
            .distinctBy { it.symbol }
            .maxByOrNull { it.changePct }
        val topLoser = (holdings.mapNotNull { it.quote } + watchlistQuotes)
            .distinctBy { it.symbol }
            .minByOrNull { it.changePct }

        val headline = if (holdings.isNotEmpty()) {
            val totalToday = holdings.sumOf { it.todayPnl }
            val dir = if (totalToday >= 0) "盈利" else "亏损"
            "持仓今日预估$dir ¥${String.format(Locale.CHINA, "%.2f", kotlin.math.abs(totalToday))}"
        } else {
            "本次取得 ${watchlistQuotes.size} 只标的的行情"
        }

        val summary = buildString {
            if (topGainer != null) {
                append("本组涨跌幅最高：${topGainer.name}(${topGainer.code}) ${formatPct(topGainer.changePct)}；")
            }
            if (topLoser != null && topLoser.symbol != topGainer?.symbol) {
                append("本组涨跌幅最低：${topLoser.name}(${topLoser.code}) ${formatPct(topLoser.changePct)}。")
            }
            append(" 近阶段共聚合 ${recentNews.size} 条自选与持仓相关公告资讯。")
        }

        val focusPoints = buildList {
            if (holdings.any { it.targetTakeProfit != null || it.targetStopLoss != null }) {
                add("部分持仓已填写止盈或止损价位，可在「提醒」页查看实际启用的规则。")
            } else {
                add("如需跟踪自己设定的价位，可在「提醒」页添加规则。")
            }
            recentNews.firstOrNull()?.let {
                add("最新一条资讯：${it.stockName} — ${it.title}")
            }
        }

        PortfolioBriefing(
            headline = headline,
            summary = summary,
            keyFocusPoints = focusPoints,
            updatedAt = timeFormatter.format(Date()),
            isPlaceholderSample = true
        )
    }

    private fun formatPrice(v: Double): String = String.format(Locale.CHINA, "%.2f", v)

    private fun formatPct(v: Double): String {
        val sign = if (v > 0) "+" else ""
        return "$sign${String.format(Locale.CHINA, "%.2f", v)}%"
    }
}
