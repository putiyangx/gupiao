package com.example.domain.indicators

import com.example.domain.model.KlineBar
import com.example.domain.model.TechnicalIndicators
import kotlin.math.abs

object TechnicalIndicatorCalculator {

    fun enrichWithMovingAverages(bars: List<KlineBar>): List<KlineBar> {
        if (bars.isEmpty()) return bars

        var ema12 = bars[0].close
        var ema26 = bars[0].close
        var dea = 0.0
        val k12 = 2.0 / 13.0
        val k26 = 2.0 / 27.0
        val k9 = 2.0 / 10.0

        return bars.mapIndexed { index, bar ->
            val close = bar.close
            ema12 = close * k12 + ema12 * (1.0 - k12)
            ema26 = close * k26 + ema26 * (1.0 - k26)
            val dif = ema12 - ema26
            dea = dif * k9 + dea * (1.0 - k9)
            val hist = (dif - dea) * 2.0

            val ma5 = movingAverageAt(bars, index, 5)
            val ma10 = movingAverageAt(bars, index, 10)
            val ma20 = movingAverageAt(bars, index, 20)
            val showMacd = bars.size >= 26 && index >= 12
            bar.copy(
                ma5 = ma5,
                ma10 = ma10,
                ma20 = ma20,
                macdDif = if (showMacd) dif else null,
                macdDea = if (showMacd) dea else null,
                macdHist = if (showMacd) hist else null
            )
        }
    }

    fun calculateIndicators(bars: List<KlineBar>): TechnicalIndicators {
        if (bars.isEmpty()) {
            return TechnicalIndicators(
                ma5 = null,
                ma10 = null,
                ma20 = null,
                rsi14 = null,
                macdDif = null,
                macdDea = null,
                macdHist = null,
                volumeRatio = null,
                maGoldenCross = false,
                maDeathCross = false
            )
        }

        val enriched = if (bars.last().ma5 != null && bars.last().macdDif != null) {
            bars
        } else {
            enrichWithMovingAverages(bars)
        }
        val last = enriched.last()
        val prev = if (enriched.size >= 2) enriched[enriched.size - 2] else null

        val maGoldenCross = if (
            prev?.ma5 != null && prev.ma20 != null &&
            last.ma5 != null && last.ma20 != null
        ) {
            prev.ma5 <= prev.ma20 && last.ma5 > last.ma20
        } else {
            false
        }

        val maDeathCross = if (
            prev?.ma5 != null && prev.ma20 != null &&
            last.ma5 != null && last.ma20 != null
        ) {
            prev.ma5 >= prev.ma20 && last.ma5 < last.ma20
        } else {
            false
        }

        val rsi14 = calculateRsi(enriched, 14)
        val volumeRatio = calculateVolumeRatio(enriched)

        return TechnicalIndicators(
            ma5 = last.ma5,
            ma10 = last.ma10,
            ma20 = last.ma20,
            rsi14 = rsi14,
            macdDif = last.macdDif,
            macdDea = last.macdDea,
            macdHist = last.macdHist,
            volumeRatio = volumeRatio,
            maGoldenCross = maGoldenCross,
            maDeathCross = maDeathCross
        )
    }

    private fun movingAverageAt(bars: List<KlineBar>, index: Int, period: Int): Double? {
        if (index + 1 < period) return null
        var sum = 0.0
        for (i in (index - period + 1)..index) {
            sum += bars[i].close
        }
        return sum / period
    }

    private fun calculateRsi(bars: List<KlineBar>, period: Int = 14): Double? {
        if (bars.size <= period) return null
        var avgGain = 0.0
        var avgLoss = 0.0
        for (i in 1..period) {
            val delta = bars[i].close - bars[i - 1].close
            if (delta > 0) avgGain += delta else avgLoss += abs(delta)
        }
        avgGain /= period
        avgLoss /= period

        for (i in (period + 1) until bars.size) {
            val delta = bars[i].close - bars[i - 1].close
            val gain = if (delta > 0) delta else 0.0
            val loss = if (delta < 0) abs(delta) else 0.0
            avgGain = ((avgGain * (period - 1)) + gain) / period
            avgLoss = ((avgLoss * (period - 1)) + loss) / period
        }

        if (avgLoss == 0.0) return 100.0
        val rs = avgGain / avgLoss
        return 100.0 - (100.0 / (1.0 + rs))
    }

    private fun calculateVolumeRatio(bars: List<KlineBar>): Double? {
        if (bars.size < 6) return null
        val latest = bars.last().volume
        val prev5Avg = bars.subList(bars.size - 6, bars.size - 1).map { it.volume }.average()
        return if (prev5Avg > 0) latest / prev5Avg else null
    }
}
