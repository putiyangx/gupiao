package com.example.domain.premarket

enum class MacroTheme(val key: String, val label: String) {
    CHIP_COMPUTE("CHIP_COMPUTE", "芯片与算力"),
    CRUDE_SUPPLY("CRUDE_SUPPLY", "原油供给"),
    FUEL_COST("FUEL_COST", "燃油成本"),
    US_RATES("US_RATES", "美国利率");

    companion object {
        fun fromKey(key: String): MacroTheme? = entries.firstOrNull { it.key == key }

        fun parseCsv(csv: String): Set<MacroTheme> {
            if (csv.isBlank()) return emptySet()
            return csv.split(",")
                .mapNotNull { fromKey(it.trim()) }
                .toSet()
        }

        fun toCsv(themes: Collection<MacroTheme>): String =
            themes.distinct().sortedBy { it.ordinal }.joinToString(",") { it.key }
    }
}

data class IndustryCatalogItem(
    val bkCode: String,
    val name: String,
)

enum class DataFreshnessStatus(val label: String) {
    FRESH("已完成交易日"),
    STALE_OLD_DATE("非最新/旧观察日"),
    CACHE_FALLBACK("旧缓存"),
    UNAVAILABLE("缺失/不可用")
}

data class HoldingBriefingConfig(
    val symbol: String,
    val code: String,
    val name: String,
    val totalShares: Int,
    val industryBkCode: String? = null,
    val industryName: String? = null,
    val themes: Set<MacroTheme> = emptySet(),
)

data class AlignedFiveDayResult(
    val windowStartDate: String?,
    val windowEndDate: String?,
    val stockReturnPct: Double?,
    val stockStatusReason: String?,
    val industryReturnPct: Double?,
    val industryStatusReason: String?,
    val excessPctPoints: Double?,
    val hasPrimaryIndustry: Boolean,
)

data class HoldingComparisonItem(
    val config: HoldingBriefingConfig,
    val comparison: AlignedFiveDayResult,
)

enum class OverseasSeriesId(
    val key: String,
    val secid: String,
    val displayName: String,
    val marketLabel: String,
) {
    NVDA("105.NVDA", "105.NVDA", "英伟达 (NVDA)", "美股"),
    NASDAQ_COMPOSITE("100.NDX", "100.NDX", "纳斯达克综合指数", "美股"),
    SOX("251.SOX", "251.SOX", "费城半导体指数 (SOX)", "美股"),
    BRENT_CONTINUOUS("112.B00Y", "112.B00Y", "布伦特原油当月连续（连续合约）", "期货连续合约"),
}

data class OverseasQuoteObservation(
    val seriesKey: String,
    val displayName: String,
    val marketLabel: String,
    val sourceLabel: String,
    val observationDate: String?,
    val prevObservationDate: String?,
    val latestClose: Double?,
    val prevClose: Double?,
    val changePct: Double?,
    val freshnessStatus: DataFreshnessStatus,
    val statusDetail: String? = null,
    val isFromCache: Boolean = false,
)

data class TreasuryYieldPoint(
    val date: String, // yyyy-MM-dd
    val yieldPct: Double,
)

data class TreasuryYieldObservation(
    val sourceLabel: String = "美国财政部 Daily Treasury Yield Curve",
    val observationDate: String?,
    val prevObservationDate: String?,
    val latestYieldPct: Double?,
    val prevYieldPct: Double?,
    val changeBps: Int?,
    val freshnessStatus: DataFreshnessStatus,
    val statusDetail: String? = null,
    val isFromCache: Boolean = false,
)

enum class BriefingEventSource(
    val key: String,
    val sourceLabel: String,
    val categoryLabel: String,
) {
    NVIDIA_RSS("NVIDIA_RSS", "NVIDIA Newsroom", "英伟达高管变动"),
    FEDERAL_REGISTER_BIS("FEDERAL_REGISTER_BIS", "Federal Register (BIS)", "美国 BIS 算力规则"),
    FED_FOMC_RSS("FED_FOMC_RSS", "美联储 Monetary Press", "FOMC 声明"),
    EIA_RSS("EIA_RSS", "美国能源信息署 (EIA)", "能源研究资讯"),
    MANUAL("MANUAL", "手动记录", "手动记录");

    companion object {
        fun fromKey(key: String): BriefingEventSource =
            entries.firstOrNull { it.key == key } ?: MANUAL
    }
}

data class ParsedBriefingEvent(
    val dedupeKey: String,
    val source: BriefingEventSource,
    val title: String,
    val publishedDate: String, // yyyy-MM-dd
    val publishedAtMillis: Long,
    val publishedDisplay: String,
    val docTypeLabel: String?,
    val canonicalUrl: String,
    val themes: Set<MacroTheme>,
    val isManual: Boolean = false,
)

data class ThemeMarketReference(
    val theme: MacroTheme,
    val label: String,
    val valueText: String,
    val observationDateText: String,
    val statusLabel: String,
)

data class MatchedBriefingItem(
    val event: ParsedBriefingEvent,
    val matchedHoldings: List<HoldingBriefingConfig>,
    val relatedMarketRefs: List<ThemeMarketReference>,
    val watchPoints: List<String>,
)

data class SourceStatusSnapshot(
    val sourceKey: String,
    val displayName: String,
    val lastSuccessAtMillis: Long?,
    val lastAttemptAtMillis: Long,
    val lastErrorMessage: String?,
    val usedCachedFallback: Boolean,
)

data class PremarketBriefingSnapshot(
    val benchmarkDateRange: String?,
    val benchmarkSourceLabel: String,
    val holdingsCountDeduplicated: Int,
    val holdingComparisons: List<HoldingComparisonItem>,
    val overseasSeries: List<OverseasQuoteObservation>,
    val treasuryYield: TreasuryYieldObservation,
    val matchedBriefingItems: List<MatchedBriefingItem>,
    val unmatchedEventsCount: Int,
    val unmatchedEvents: List<ParsedBriefingEvent>,
    val industryCatalogCount: Int,
    val sourceStatuses: List<SourceStatusSnapshot>,
    val lastRefreshedAtMillis: Long?,
    val benchmarkReturnPct: Double? = null,
)
