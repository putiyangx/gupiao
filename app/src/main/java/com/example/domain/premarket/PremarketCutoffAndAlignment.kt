package com.example.domain.premarket

import com.example.domain.model.KlineBar
import java.math.BigDecimal
import java.math.RoundingMode
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.abs

object PremarketCutoffAndAlignment {

    private val shanghaiTz: TimeZone = TimeZone.getTimeZone("Asia/Shanghai")
    private val newYorkTz: TimeZone = TimeZone.getTimeZone("America/New_York")

    fun isValidIsoDate(dateStr: String): Boolean {
        if (!Regex("""^\d{4}-\d{2}-\d{2}$""").matches(dateStr)) return false
        return parseIsoDateMillis(dateStr, TimeZone.getTimeZone("UTC")) != null
    }

    private fun parseIsoDateMillis(dateStr: String, tz: TimeZone): Long? {
        if (!Regex("""^\d{4}-\d{2}-\d{2}$""").matches(dateStr)) return null
        return runCatching {
            SimpleDateFormat("yyyy-MM-dd", Locale.US).apply {
                isLenient = false
                timeZone = tz
            }.parse(dateStr)?.time
        }.getOrNull()
    }

    private fun formatDateInZone(epochMs: Long, tz: TimeZone): String {
        return SimpleDateFormat("yyyy-MM-dd", Locale.US).apply {
            timeZone = tz
        }.format(Date(epochMs))
    }

    private fun minuteOfDayAndWeekday(epochMs: Long, tz: TimeZone): Pair<Int, Boolean> {
        val cal = Calendar.getInstance(tz).apply { timeInMillis = epochMs }
        val dow = cal.get(Calendar.DAY_OF_WEEK)
        val isWeekday = dow != Calendar.SATURDAY && dow != Calendar.SUNDAY
        val minuteOfDay = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)
        return minuteOfDay to isWeekday
    }

    private fun calendarDaysBetween(startIso: String, endIso: String): Int? {
        val utc = TimeZone.getTimeZone("UTC")
        val s = parseIsoDateMillis(startIso, utc) ?: return null
        val e = parseIsoDateMillis(endIso, utc) ?: return null
        return ((e - s) / 86_400_000L).toInt()
    }

    private fun filterCompletedBarsWithCutoff(
        bars: List<KlineBar>,
        tz: TimeZone,
        cutoffHour: Int,
        cutoffMinute: Int,
        nowMillis: Long,
    ): List<KlineBar> {
        val todayIso = formatDateInZone(nowMillis, tz)
        val (minuteOfDay, isWeekday) = minuteOfDayAndWeekday(nowMillis, tz)
        val cutoffTotalMinutes = cutoffHour * 60 + cutoffMinute

        return bars.asSequence()
            .filter { bar ->
                isValidIsoDate(bar.date) &&
                    bar.close.isFinite() &&
                    bar.close > 0.0
            }
            .filter { bar ->
                when {
                    bar.date < todayIso -> true
                    bar.date == todayIso -> isWeekday && minuteOfDay >= cutoffTotalMinutes
                    else -> false
                }
            }
            .sortedBy { it.date }
            .associateBy { it.date }
            .values
            .sortedBy { it.date }
    }

    fun filterCompletedAShareBars(
        bars: List<KlineBar>,
        nowMillis: Long = System.currentTimeMillis(),
    ): List<KlineBar> = filterCompletedBarsWithCutoff(
        bars = bars,
        tz = shanghaiTz,
        cutoffHour = 16,
        cutoffMinute = 15,
        nowMillis = nowMillis
    )

    fun filterCompletedUsEquityBars(
        bars: List<KlineBar>,
        nowMillis: Long = System.currentTimeMillis(),
    ): List<KlineBar> = filterCompletedBarsWithCutoff(
        bars = bars,
        tz = newYorkTz,
        cutoffHour = 16,
        cutoffMinute = 15,
        nowMillis = nowMillis
    )

    fun filterCompletedBrentBars(
        bars: List<KlineBar>,
        nowMillis: Long = System.currentTimeMillis(),
    ): List<KlineBar> = filterCompletedBarsWithCutoff(
        bars = bars,
        tz = newYorkTz,
        cutoffHour = 17,
        cutoffMinute = 0,
        nowMillis = nowMillis
    )

    fun alignStockAndIndustry5Day(
        benchmarkCompletedBars: List<KlineBar>,
        stockCompletedBars: List<KlineBar>,
        hasPrimaryIndustry: Boolean,
        industryCompletedBars: List<KlineBar>,
    ): AlignedFiveDayResult {
        val cleanBench = benchmarkCompletedBars
            .filter { isValidIsoDate(it.date) && it.close.isFinite() && it.close > 0.0 }
            .associateBy { it.date }
            .values
            .sortedBy { it.date }

        if (cleanBench.size < 6) {
            return AlignedFiveDayResult(
                windowStartDate = null,
                windowEndDate = null,
                stockReturnPct = null,
                stockStatusReason = "大盘基准已完成交易日不足 6 个",
                industryReturnPct = null,
                industryStatusReason = if (hasPrimaryIndustry) "大盘基准不足 6 个交易日" else null,
                excessPctPoints = null,
                hasPrimaryIndustry = hasPrimaryIndustry
            )
        }

        val window = cleanBench.takeLast(6)
        val windowDates = window.map { it.date }
        val startDate = windowDates.first()
        val endDate = windowDates.last()

        val stockByDate = stockCompletedBars
            .filter { isValidIsoDate(it.date) && it.close.isFinite() && it.close > 0.0 }
            .associateBy { it.date }

        val stockMissingCount = windowDates.count { stockByDate[it] == null }
        val stockReturnPct: Double?
        val stockStatusReason: String?
        if (stockMissingCount > 0) {
            stockReturnPct = null
            stockStatusReason = "个股数据缺失（缺 $stockMissingCount 个对齐交易日/可能停牌）"
        } else {
            val s0 = stockByDate.getValue(startDate).close
            val s1 = stockByDate.getValue(endDate).close
            stockReturnPct = ((s1 / s0) - 1.0) * 100.0
            stockStatusReason = null
        }

        val industryReturnPct: Double?
        val industryStatusReason: String?
        if (!hasPrimaryIndustry) {
            industryReturnPct = null
            industryStatusReason = null
        } else {
            val industryByDate = industryCompletedBars
                .filter { isValidIsoDate(it.date) && it.close.isFinite() && it.close > 0.0 }
                .associateBy { it.date }

            if (industryByDate.isEmpty()) {
                industryReturnPct = null
                industryStatusReason = "行业日K缺失"
            } else {
                val indMissingCount = windowDates.count { industryByDate[it] == null }
                if (indMissingCount > 0) {
                    industryReturnPct = null
                    industryStatusReason = "行业数据缺失（缺 $indMissingCount 个对齐交易日）"
                } else {
                    val i0 = industryByDate.getValue(startDate).close
                    val i1 = industryByDate.getValue(endDate).close
                    industryReturnPct = ((i1 / i0) - 1.0) * 100.0
                    industryStatusReason = null
                }
            }
        }

        val excessPctPoints = if (stockReturnPct != null && industryReturnPct != null) {
            stockReturnPct - industryReturnPct
        } else {
            null
        }

        return AlignedFiveDayResult(
            windowStartDate = startDate,
            windowEndDate = endDate,
            stockReturnPct = stockReturnPct,
            stockStatusReason = stockStatusReason,
            industryReturnPct = industryReturnPct,
            industryStatusReason = industryStatusReason,
            excessPctPoints = excessPctPoints,
            hasPrimaryIndustry = hasPrimaryIndustry
        )
    }

    fun evaluateOverseasTwoDayChange(
        seriesId: OverseasSeriesId,
        rawBars: List<KlineBar>,
        sourceLabel: String = "东方财富",
        nowMillis: Long = System.currentTimeMillis(),
    ): OverseasQuoteObservation {
        val completed = when (seriesId) {
            OverseasSeriesId.BRENT_CONTINUOUS -> filterCompletedBrentBars(rawBars, nowMillis)
            OverseasSeriesId.NVDA,
            OverseasSeriesId.NASDAQ_COMPOSITE,
            OverseasSeriesId.SOX -> filterCompletedUsEquityBars(rawBars, nowMillis)
        }

        if (completed.size < 2) {
            return OverseasQuoteObservation(
                seriesKey = seriesId.key,
                displayName = seriesId.displayName,
                marketLabel = seriesId.marketLabel,
                sourceLabel = sourceLabel,
                observationDate = completed.lastOrNull()?.date,
                prevObservationDate = null,
                latestClose = null,
                prevClose = null,
                changePct = null,
                freshnessStatus = DataFreshnessStatus.UNAVAILABLE,
                statusDetail = "缺失/不可用（已完成有效日线不足 2 根或日期不明）",
                isFromCache = false
            )
        }

        val prevBar = completed[completed.lastIndex - 1]
        val latestBar = completed.last()
        val changePct = ((latestBar.close / prevBar.close) - 1.0) * 100.0

        val nyToday = formatDateInZone(nowMillis, newYorkTz)
        val ageDays = calendarDaysBetween(latestBar.date, nyToday) ?: 0
        val isStale = ageDays > 5

        return OverseasQuoteObservation(
            seriesKey = seriesId.key,
            displayName = seriesId.displayName,
            marketLabel = seriesId.marketLabel,
            sourceLabel = sourceLabel,
            observationDate = latestBar.date,
            prevObservationDate = prevBar.date,
            latestClose = latestBar.close,
            prevClose = prevBar.close,
            changePct = changePct,
            freshnessStatus = if (isStale) DataFreshnessStatus.STALE_OLD_DATE else DataFreshnessStatus.FRESH,
            statusDetail = if (isStale) {
                "非最新（原观察日 ${latestBar.date}，距美东当前已 ${ageDays} 天，可能受节假日或上游未更新影响）"
            } else null,
            isFromCache = false
        )
    }

    fun evaluateTreasuryYieldChange(
        observations: List<TreasuryYieldPoint>,
        sourceLabel: String = "美国财政部 Daily Treasury Yield Curve",
        nowMillis: Long = System.currentTimeMillis(),
    ): TreasuryYieldObservation {
        val nyToday = formatDateInZone(nowMillis, newYorkTz)
        val valid = observations.asSequence()
            .filter {
                isValidIsoDate(it.date) &&
                    it.date <= nyToday &&
                    it.yieldPct.isFinite() &&
                    it.yieldPct > 0.0
            }
            .sortedBy { it.date }
            .associateBy { it.date }
            .values
            .sortedBy { it.date }

        if (valid.size < 2) {
            return TreasuryYieldObservation(
                sourceLabel = sourceLabel,
                observationDate = valid.lastOrNull()?.date,
                prevObservationDate = null,
                latestYieldPct = null,
                prevYieldPct = null,
                changeBps = null,
                freshnessStatus = DataFreshnessStatus.UNAVAILABLE,
                statusDetail = "缺失/不可用（有效 10 年期国债收益率不足 2 个交易日）",
                isFromCache = false
            )
        }

        val prev = valid[valid.lastIndex - 1]
        val latest = valid.last()
        val prevDec = BigDecimal(prev.yieldPct.toString())
        val latestDec = BigDecimal(latest.yieldPct.toString())
        val bps = latestDec.subtract(prevDec)
            .multiply(BigDecimal(100))
            .setScale(0, RoundingMode.HALF_UP)
            .toInt()

        val ageDays = calendarDaysBetween(latest.date, nyToday) ?: 0
        val isStale = ageDays > 6

        return TreasuryYieldObservation(
            sourceLabel = sourceLabel,
            observationDate = latest.date,
            prevObservationDate = prev.date,
            latestYieldPct = latest.yieldPct,
            prevYieldPct = prev.yieldPct,
            changeBps = bps,
            freshnessStatus = if (isStale) DataFreshnessStatus.STALE_OLD_DATE else DataFreshnessStatus.FRESH,
            statusDetail = if (isStale) {
                "非最新（原观察日 ${latest.date}，距美东当前已 ${ageDays} 天）"
            } else null,
            isFromCache = false
        )
    }

    fun isBeijingBriefingWindow(nowMillis: Long = System.currentTimeMillis()): Boolean {
        val (minuteOfDay, isWeekday) = minuteOfDayAndWeekday(nowMillis, shanghaiTz)
        if (!isWeekday) return false
        val start = 7 * 60 + 30
        val endExclusive = 9 * 60 + 30
        return minuteOfDay in start until endExclusive
    }

    fun currentBeijingDate(nowMillis: Long = System.currentTimeMillis()): String =
        formatDateInZone(nowMillis, shanghaiTz)

    fun currentNyYearMonth(nowMillis: Long = System.currentTimeMillis()): Pair<Int, Int> {
        val cal = Calendar.getInstance(newYorkTz).apply { timeInMillis = nowMillis }
        return cal.get(Calendar.YEAR) to (cal.get(Calendar.MONTH) + 1)
    }

    fun previousYearMonth(year: Int, month: Int): Pair<Int, Int> {
        return if (month <= 1) (year - 1) to 12 else year to (month - 1)
    }

    fun isWithinRecentHours(
        publishedAtMillis: Long,
        nowMillis: Long = System.currentTimeMillis(),
        hours: Int = 72,
    ): Boolean {
        if (publishedAtMillis <= 0L) return false
        val diff = nowMillis - publishedAtMillis
        return diff in 0L..(hours.toLong() * 3_600_000L)
    }

    fun matchEventToBriefingItem(
        event: ParsedBriefingEvent,
        deduplicatedHoldings: List<HoldingBriefingConfig>,
        overseasByKey: Map<String, OverseasQuoteObservation>,
        treasuryYield: TreasuryYieldObservation,
    ): MatchedBriefingItem? {
        val matchedHoldings = deduplicatedHoldings.filter { holding ->
            holding.themes.any { it in event.themes }
        }
        if (matchedHoldings.isEmpty()) return null

        val activeThemes = event.themes.filter { theme ->
            matchedHoldings.any { theme in it.themes }
        }

        val marketRefs = mutableListOf<ThemeMarketReference>()
        for (theme in activeThemes) {
            when (theme) {
                MacroTheme.CHIP_COMPUTE -> {
                    listOf(
                        OverseasSeriesId.NVDA,
                        OverseasSeriesId.SOX,
                        OverseasSeriesId.NASDAQ_COMPOSITE
                    ).forEach { id ->
                        val obs = overseasByKey[id.key]
                        marketRefs.add(
                            formatOverseasRef(theme, id.displayName, obs)
                        )
                    }
                }
                MacroTheme.CRUDE_SUPPLY -> {
                    val obs = overseasByKey[OverseasSeriesId.BRENT_CONTINUOUS.key]
                    marketRefs.add(
                        formatOverseasRef(
                            theme = theme,
                            customLabel = "${theme.label} · ${OverseasSeriesId.BRENT_CONTINUOUS.displayName}",
                            obs = obs
                        )
                    )
                }
                MacroTheme.FUEL_COST -> {
                    val obs = overseasByKey[OverseasSeriesId.BRENT_CONTINUOUS.key]
                    marketRefs.add(
                        formatOverseasRef(
                            theme = theme,
                            customLabel = "${theme.label} · ${OverseasSeriesId.BRENT_CONTINUOUS.displayName}",
                            obs = obs
                        )
                    )
                }
                MacroTheme.US_RATES -> {
                    marketRefs.add(formatTreasuryRef(theme, treasuryYield))
                    val ndx = overseasByKey[OverseasSeriesId.NASDAQ_COMPOSITE.key]
                    marketRefs.add(
                        formatOverseasRef(
                            theme = theme,
                            customLabel = "${theme.label} · ${OverseasSeriesId.NASDAQ_COMPOSITE.displayName}",
                            obs = ndx
                        )
                    )
                }
            }
        }

        val watchPoints = matchedHoldings.map { h ->
            val industryPart = h.industryName?.let { " · 主行业：$it" } ?: " · 未设主行业"
            val matchedThemeLabels = h.themes.filter { it in activeThemes }.joinToString("、") { it.label }
            "${h.name}(${h.code})$industryPart · 关注主题：$matchedThemeLabels"
        }

        return MatchedBriefingItem(
            event = event,
            matchedHoldings = matchedHoldings,
            relatedMarketRefs = marketRefs,
            watchPoints = watchPoints
        )
    }

    private fun formatOverseasRef(
        theme: MacroTheme,
        customLabel: String,
        obs: OverseasQuoteObservation?,
    ): ThemeMarketReference {
        if (obs == null || obs.latestClose == null || obs.changePct == null) {
            val status = obs?.statusDetail ?: "缺失/不可用"
            return ThemeMarketReference(
                theme = theme,
                label = customLabel,
                valueText = "数据缺失",
                observationDateText = obs?.observationDate ?: "--",
                statusLabel = status
            )
        }
        val sign = if (obs.changePct > 0.0) "+" else ""
        val cacheSuffix = if (obs.isFromCache) " · 旧缓存" else ""
        val statusText = when (obs.freshnessStatus) {
            DataFreshnessStatus.CACHE_FALLBACK -> "旧缓存（${obs.sourceLabel}）"
            DataFreshnessStatus.STALE_OLD_DATE -> "非最新（${obs.sourceLabel}$cacheSuffix）"
            DataFreshnessStatus.FRESH -> "${obs.sourceLabel}$cacheSuffix"
            DataFreshnessStatus.UNAVAILABLE -> "缺失"
        }
        return ThemeMarketReference(
            theme = theme,
            label = customLabel,
            valueText = String.format(Locale.US, "%.2f (%s%.2f%%)", obs.latestClose, sign, obs.changePct),
            observationDateText = "${obs.prevObservationDate ?: "--"} → ${obs.observationDate ?: "--"}",
            statusLabel = statusText
        )
    }

    private fun formatTreasuryRef(
        theme: MacroTheme,
        obs: TreasuryYieldObservation,
    ): ThemeMarketReference {
        if (obs.latestYieldPct == null || obs.changeBps == null) {
            return ThemeMarketReference(
                theme = theme,
                label = "${theme.label} · 美国 10 年期国债收益率",
                valueText = "数据缺失",
                observationDateText = obs.observationDate ?: "--",
                statusLabel = obs.statusDetail ?: "缺失/不可用"
            )
        }
        val bpsSign = if (obs.changeBps > 0) "+" else ""
        val cacheSuffix = if (obs.isFromCache) " · 旧缓存" else ""
        val statusText = when (obs.freshnessStatus) {
            DataFreshnessStatus.CACHE_FALLBACK -> "旧缓存（美国财政部）"
            DataFreshnessStatus.STALE_OLD_DATE -> "非最新（美国财政部$cacheSuffix）"
            DataFreshnessStatus.FRESH -> "美国财政部$cacheSuffix"
            DataFreshnessStatus.UNAVAILABLE -> "缺失"
        }
        return ThemeMarketReference(
            theme = theme,
            label = "${theme.label} · 美国 10 年期国债收益率",
            valueText = String.format(Locale.US, "%.2f%% (%s%d 基点)", obs.latestYieldPct, bpsSign, abs(obs.changeBps).let { if (obs.changeBps < 0) -it else it }),
            observationDateText = "${obs.prevObservationDate ?: "--"} → ${obs.observationDate ?: "--"}",
            statusLabel = statusText
        )
    }
}
