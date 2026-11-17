package com.example.domain.replay

import com.example.domain.model.KlineBar
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.max
import kotlin.math.min

enum class ReplayTriggerDirection {
    STOP_LOSS,
    TAKE_PROFIT,
    BOTH_UNKNOWN,
    NONE
}

enum class ReplayTriggerBasis {
    OPEN_GAP,
    INTRADAY_RANGE,
    NONE
}

sealed interface ReplayOutcome {
    data class SingleLineHit(
        val direction: ReplayTriggerDirection,
        val basis: ReplayTriggerBasis,
        val hitDate: String,
        val thresholdPrice: Double,
        val referenceOpenPrice: Double?,
    ) : ReplayOutcome

    data class BothLinesHitOrderUnknown(
        val hitDate: String,
        val stopLossPrice: Double,
        val takeProfitPrice: Double,
    ) : ReplayOutcome

    data class SampleEndedNoHit(
        val lastDate: String,
    ) : ReplayOutcome
}

data class ReplayStepMetrics(
    val currentBar: KlineBar,
    val entryPrice: Double,
    val closeChangeAmt: Double,
    val closeChangePct: Double,
    val daysElapsed: Int,
)

data class ReplaySessionState(
    val bars: List<KlineBar>,
    val startIndex: Int,
    val currentIndex: Int,
    val entryPrice: Double,
    val stopLossPrice: Double,
    val takeProfitPrice: Double,
    val outcome: ReplayOutcome?,
) {
    val visibleBarsForChart: List<KlineBar>
        get() = HistoricalReplayEngine.visibleBarsForChart(bars, currentIndex)

    val isFinished: Boolean
        get() = outcome != null

    val canAdvance: Boolean
        get() = outcome == null && currentIndex < bars.lastIndex
}

sealed interface ReplaySetupValidation {
    data class Valid(val session: ReplaySessionState) : ReplaySetupValidation
    data class Invalid(val message: String) : ReplaySetupValidation
}

object HistoricalReplayEngine {

    private val shanghaiTimeZone: TimeZone = TimeZone.getTimeZone("Asia/Shanghai")
    private val isoDateRegex = Regex("^\\d{4}-\\d{2}-\\d{2}$")

    fun todayDateShanghai(nowMillis: Long = System.currentTimeMillis()): String {
        val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply {
            timeZone = shanghaiTimeZone
        }
        return fmt.format(Date(nowMillis))
    }

    fun sanitizeDailyBars(
        rawBars: List<KlineBar>,
        todayDateShanghai: String = todayDateShanghai(),
    ): List<KlineBar> {
        if (rawBars.isEmpty()) return emptyList()
        val dedupedByDate = LinkedHashMap<String, KlineBar>()
        for (bar in rawBars) {
            val date = bar.date.trim()
            if (!isValidIsoDate(date)) continue
            // Exclude today's (in-progress) or any future bar in Asia/Shanghai
            if (date >= todayDateShanghai) continue
            if (!isValidOhlcBar(bar)) continue
            dedupedByDate[date] = bar.copy(date = date)
        }
        return dedupedByDate.values.sortedBy { it.date }
    }

    fun selectableStartIndices(bars: List<KlineBar>): IntRange {
        if (bars.size < 2) return IntRange.EMPTY
        return 0 until bars.lastIndex
    }

    fun startReplay(
        bars: List<KlineBar>,
        startIndex: Int,
        stopLossPrice: Double?,
        takeProfitPrice: Double?,
    ): ReplaySetupValidation {
        if (bars.size < 2) {
            return ReplaySetupValidation.Invalid("已结束的前复权日K线不足 2 根，无法启动历史回放。")
        }
        if (startIndex !in selectableStartIndices(bars)) {
            return ReplaySetupValidation.Invalid("起始日必须存在至少 1 个后续交易日，不能选择最后一根K线。")
        }
        val entryBar = bars[startIndex]
        if (!isValidOhlcBar(entryBar)) {
            return ReplaySetupValidation.Invalid("所选起始日行情数据无效。")
        }
        val entryPrice = entryBar.close

        if (stopLossPrice == null || !stopLossPrice.isFinite() || stopLossPrice <= 0.0) {
            return ReplaySetupValidation.Invalid("请输入大于 0 的有效止损价。")
        }
        if (takeProfitPrice == null || !takeProfitPrice.isFinite() || takeProfitPrice <= 0.0) {
            return ReplaySetupValidation.Invalid("请输入大于 0 的有效止盈价。")
        }
        if (stopLossPrice >= entryPrice) {
            return ReplaySetupValidation.Invalid("止损价必须严格低于入场参考价（收盘价 ¥${formatTwoDecimals(entryPrice)}）。")
        }
        if (takeProfitPrice <= entryPrice) {
            return ReplaySetupValidation.Invalid("止盈价必须严格高于入场参考价（收盘价 ¥${formatTwoDecimals(entryPrice)}）。")
        }

        // Entry day does NOT check exit conditions.
        return ReplaySetupValidation.Valid(
            ReplaySessionState(
                bars = bars,
                startIndex = startIndex,
                currentIndex = startIndex,
                entryPrice = entryPrice,
                stopLossPrice = stopLossPrice,
                takeProfitPrice = takeProfitPrice,
                outcome = null
            )
        )
    }

    fun advanceNextDay(state: ReplaySessionState): ReplaySessionState {
        if (!state.canAdvance) return state

        val nextIndex = state.currentIndex + 1
        val bar = state.bars[nextIndex]
        val stopLoss = state.stopLossPrice
        val takeProfit = state.takeProfitPrice

        // 1. Priority: check whether open price already crossed either threshold
        val outcome: ReplayOutcome? = when {
            bar.open <= stopLoss -> ReplayOutcome.SingleLineHit(
                direction = ReplayTriggerDirection.STOP_LOSS,
                basis = ReplayTriggerBasis.OPEN_GAP,
                hitDate = bar.date,
                thresholdPrice = stopLoss,
                referenceOpenPrice = bar.open
            )
            bar.open >= takeProfit -> ReplayOutcome.SingleLineHit(
                direction = ReplayTriggerDirection.TAKE_PROFIT,
                basis = ReplayTriggerBasis.OPEN_GAP,
                hitDate = bar.date,
                thresholdPrice = takeProfit,
                referenceOpenPrice = bar.open
            )
            else -> {
                // 2. Open is strictly inside (stopLoss, takeProfit): check intraday high/low (inclusive)
                val hitStop = bar.low <= stopLoss
                val hitTakeProfit = bar.high >= takeProfit
                when {
                    hitStop && hitTakeProfit -> ReplayOutcome.BothLinesHitOrderUnknown(
                        hitDate = bar.date,
                        stopLossPrice = stopLoss,
                        takeProfitPrice = takeProfit
                    )
                    hitStop -> ReplayOutcome.SingleLineHit(
                        direction = ReplayTriggerDirection.STOP_LOSS,
                        basis = ReplayTriggerBasis.INTRADAY_RANGE,
                        hitDate = bar.date,
                        thresholdPrice = stopLoss,
                        referenceOpenPrice = null
                    )
                    hitTakeProfit -> ReplayOutcome.SingleLineHit(
                        direction = ReplayTriggerDirection.TAKE_PROFIT,
                        basis = ReplayTriggerBasis.INTRADAY_RANGE,
                        hitDate = bar.date,
                        thresholdPrice = takeProfit,
                        referenceOpenPrice = null
                    )
                    nextIndex == state.bars.lastIndex -> ReplayOutcome.SampleEndedNoHit(
                        lastDate = bar.date
                    )
                    else -> null
                }
            }
        }

        return state.copy(
            currentIndex = nextIndex,
            outcome = outcome
        )
    }

    fun visibleBarsForChart(bars: List<KlineBar>, currentIndex: Int): List<KlineBar> {
        if (bars.isEmpty() || currentIndex < 0) return emptyList()
        val endExclusive = (currentIndex + 1).coerceAtMost(bars.size)
        return bars.subList(0, endExclusive)
    }

    fun computeStepMetrics(state: ReplaySessionState): ReplayStepMetrics {
        val currentBar = state.bars[state.currentIndex]
        val changeAmt = currentBar.close - state.entryPrice
        val changePct = if (state.entryPrice > 0.0) {
            (changeAmt / state.entryPrice) * 100.0
        } else {
            0.0
        }
        return ReplayStepMetrics(
            currentBar = currentBar,
            entryPrice = state.entryPrice,
            closeChangeAmt = changeAmt,
            closeChangePct = changePct,
            daysElapsed = (state.currentIndex - state.startIndex).coerceAtLeast(0)
        )
    }

    private fun isValidIsoDate(date: String): Boolean {
        if (!isoDateRegex.matches(date)) return false
        val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply {
            timeZone = shanghaiTimeZone
            isLenient = false
        }
        return runCatching { fmt.parse(date) != null }.getOrDefault(false)
    }

    private fun isValidOhlcBar(bar: KlineBar): Boolean {
        val o = bar.open
        val h = bar.high
        val l = bar.low
        val c = bar.close
        if (!o.isFinite() || !h.isFinite() || !l.isFinite() || !c.isFinite()) return false
        if (o <= 0.0 || h <= 0.0 || l <= 0.0 || c <= 0.0) return false
        if (!bar.volume.isFinite() || bar.volume < 0.0) return false
        if (!bar.turnover.isFinite() || bar.turnover < 0.0) return false
        if (h < max(o, c)) return false
        if (l > min(o, c)) return false
        if (h < l) return false
        return true
    }

    private fun formatTwoDecimals(value: Double): String =
        String.format(Locale.CHINA, "%.2f", value)
}
