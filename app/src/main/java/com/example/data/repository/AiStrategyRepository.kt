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
 * Placeholder implementation used while Firebase AI Logic is not enabled.
 * Generates clearly labeled sample strategy & briefing cards anchored on the live
 * market quote, calculated MA/RSI/MACD indicators, holding cost, and fetched news.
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
            if (indicators.maGoldenCross) add("MA5上穿MA20形成金叉")
            if (quote.price > ma5 && ma5 > ma20) add("股价站稳均线多头排列上方")
            if (rsi <= 35.0) add("RSI(14)处于低位超卖区域，存在技术性反弹诉求")
            if (macdHist > 0) add("MACD红柱动能延续")
            if ((indicators.volumeRatio ?: 1.0) >= 1.3 && quote.changePct > 0) add("量比放大配合价格走强")
        }

        val bearishSignals = buildList {
            if (indicators.maDeathCross) add("MA5下穿MA20形成死叉预警")
            if (rsi >= 72.0) add("RSI(14)偏高，短线追高盈亏比下降")
            if (macdHist < 0 && quote.price < ma20) add("运行于MA20均线下方且MACD动能偏弱")
            if (quote.changePct <= -4.0) add("日内回撤幅度较大，需关注支撑位承接")
        }

        val signal: String
        val confidence: Int
        when {
            holding != null && holding.totalPnlPct >= 12.0 && rsi >= 68.0 -> {
                signal = "分批止盈"
                confidence = 78
            }
            holding != null && holding.totalPnlPct <= -7.0 && quote.price < ma20 -> {
                signal = "警惕止损"
                confidence = 76
            }
            bullishSignals.size >= 2 && bearishSignals.isEmpty() -> {
                signal = "建议关注买入"
                confidence = 74
            }
            bearishSignals.size >= 2 -> {
                signal = "警惕止损"
                confidence = 70
            }
            else -> {
                signal = "持有观望"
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
            append("【示例策略】当前最新价 ¥${formatPrice(quote.price)}（日涨跌 ${formatPct(quote.changePct)}），")
            append("MA5=${formatPrice(ma5)} / MA20=${formatPrice(ma20)}，${indicators.rsiZoneLabel}。")
            if (bullishSignals.isNotEmpty()) {
                append("积极因子：${bullishSignals.joinToString("；")}。")
            }
            if (bearishSignals.isNotEmpty()) {
                append("谨慎因子：${bearishSignals.joinToString("；")}。")
            }
            if (holding != null) {
                append(" 结合当前持仓成本 ¥${formatPrice(holding.costPrice)}（浮动盈亏 ${formatPct(holding.totalPnlPct)}），建议分批控制仓位节奏。")
            }
        }

        val newsImpact = if (recentNews.isNotEmpty()) {
            val latest = recentNews.first()
            "近期共检索到 ${recentNews.size} 条公告/资讯，最新动态为「${latest.title}」（${latest.publishTime}），建议核对业绩、分红或减持等关键事件对短线情绪的催化。"
        } else {
            "暂未检索到近几日重大新发公告，短线走势主要受技术面量价与板块情绪驱动。"
        }

        val risks = listOf(
            "此策略为本地技术面示例推演，启用 Firebase AI Logic 后可接入 Gemini 获取深度多维研判。",
            "A股受大盘风格轮动、北向及主力资金流向影响显著，跌破止损参考位应严格执行风控。",
            "所有价格区间与信号仅作辅助研究参考，不构成任何证券买卖建议。"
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
            val dir = if (totalToday >= 0) "浮盈" else "回撤"
            "【示例早报】持仓今日预估$dir ¥${String.format(Locale.CHINA, "%.2f", kotlin.math.abs(totalToday))}"
        } else {
            "【示例早报】自选池共监控 ${watchlistQuotes.size} 只A股标的"
        }

        val summary = buildString {
            if (topGainer != null) {
                append("领涨关注：${topGainer.name}(${topGainer.code}) ${formatPct(topGainer.changePct)}；")
            }
            if (topLoser != null && topLoser.symbol != topGainer?.symbol) {
                append("承压观察：${topLoser.name}(${topLoser.code}) ${formatPct(topLoser.changePct)}。")
            }
            append(" 近阶段共聚合 ${recentNews.size} 条自选与持仓相关公告资讯。")
        }

        val focusPoints = buildList {
            if (holdings.any { it.targetTakeProfit != null || it.targetStopLoss != null }) {
                add("已配置持仓止盈/止损价位的标的将在盘中自动轮询比对并触发推送。")
            } else {
                add("建议为重仓股补充买入/止盈/止损提醒线，避免情绪化追涨杀跌。")
            }
            recentNews.firstOrNull()?.let {
                add("最新重点关注：${it.stockName} — ${it.title}")
            }
            add("提示：开启 Firebase AI Logic 后，此处将由 Gemini 对全部持仓与新闻进行跨标的深度因果归因。")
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
