package com.example.data.repository

import com.example.data.local.BriefingEventEntity
import com.example.data.local.BriefingSourceStatusEntity
import com.example.data.local.CachedIndustryEntity
import com.example.data.local.CachedSeriesSnapshotEntity
import com.example.data.local.HoldingBriefingTagEntity
import com.example.data.local.HoldingEntity
import com.example.data.local.PremarketDao
import com.example.data.local.StockDao
import com.example.data.remote.PremarketDataSource
import com.example.data.remote.PremarketRemoteClient
import com.example.domain.model.AShareMarket
import com.example.domain.model.KlineBar
import com.example.domain.premarket.BriefingEventSource
import com.example.domain.premarket.DataFreshnessStatus
import com.example.domain.premarket.HoldingBriefingConfig
import com.example.domain.premarket.HoldingComparisonItem
import com.example.domain.premarket.IndustryCatalogItem
import com.example.domain.premarket.MacroTheme
import com.example.domain.premarket.OverseasQuoteObservation
import com.example.domain.premarket.OverseasSeriesId
import com.example.domain.premarket.ParsedBriefingEvent
import com.example.domain.premarket.PremarketBriefingSnapshot
import com.example.domain.premarket.PremarketCutoffAndAlignment
import com.example.domain.premarket.PremarketParsers
import com.example.domain.premarket.SourceStatusSnapshot
import com.example.domain.premarket.TreasuryYieldObservation
import com.example.domain.premarket.TreasuryYieldPoint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

data class RefreshBriefingResult(
    val snapshot: PremarketBriefingSnapshot,
    val freshOfficialEvents: List<ParsedBriefingEvent>,
)

sealed interface BriefingNotificationResult {
    data class Sent(
        val beijingDate: String,
        val eventKeys: List<String>,
        val summaryText: String,
    ) : BriefingNotificationResult

    data object PermissionDenied : BriefingNotificationResult
    data object DeliveryFailed : BriefingNotificationResult
    data object NoEligibleEvents : BriefingNotificationResult
    data object AlreadySentToday : BriefingNotificationResult
    data object Disabled : BriefingNotificationResult
    data object OutsideWindow : BriefingNotificationResult
}

class PremarketBriefingRepository(
    private val readHoldings: suspend () -> List<HoldingEntity>,
    private val premarketDao: PremarketDao,
    private val remote: PremarketDataSource = PremarketRemoteClient(),
) {
    constructor(
        stockDao: StockDao,
        premarketDao: PremarketDao,
        remote: PremarketDataSource = PremarketRemoteClient(),
    ) : this(stockDao::getHoldingsOnce, premarketDao, remote)

    val holdingTagsFlow: Flow<List<HoldingBriefingTagEntity>> = premarketDao.observeHoldingTags()

    val industryCatalogFlow: Flow<List<IndustryCatalogItem>> =
        premarketDao.observeIndustryCatalog().map { list ->
            list.map { IndustryCatalogItem(bkCode = it.bkCode, name = it.name) }
        }

    val briefingEventsFlow: Flow<List<ParsedBriefingEvent>> =
        premarketDao.observeBriefingEvents().map { list ->
            list.map { it.toDomain() }
        }

    suspend fun setHoldingPrimaryIndustry(
        symbol: String,
        bkCode: String?,
        industryName: String?,
        nowMillis: Long = System.currentTimeMillis(),
    ) {
        val cleanSym = AShareMarket.toSymbol(symbol)
        premarketDao.updatePrimaryIndustryAtomic(
            symbol = cleanSym,
            bkCode = bkCode,
            industryName = industryName,
            nowMillis = nowMillis
        )
    }

    suspend fun toggleHoldingTheme(
        symbol: String,
        theme: MacroTheme,
        nowMillis: Long = System.currentTimeMillis(),
    ) {
        val cleanSym = AShareMarket.toSymbol(symbol)
        premarketDao.toggleThemeAtomic(
            symbol = cleanSym,
            theme = theme,
            nowMillis = nowMillis
        )
    }

    suspend fun setHoldingThemes(
        symbol: String,
        themes: Set<MacroTheme>,
        nowMillis: Long = System.currentTimeMillis(),
    ) {
        val cleanSym = AShareMarket.toSymbol(symbol)
        premarketDao.setThemesAtomic(
            symbol = cleanSym,
            themes = themes,
            nowMillis = nowMillis
        )
    }

    suspend fun getCurrentHoldingsConfig(): List<HoldingBriefingConfig> =
        buildDeduplicatedHoldings(
            readHoldings(),
            premarketDao.getHoldingTagsOnce()
        )

    suspend fun addManualEvent(
        title: String,
        dateIso: String,
        httpsUrl: String,
        themes: Set<MacroTheme>,
        nowMillis: Long = System.currentTimeMillis(),
    ): Result<ParsedBriefingEvent> = runCatching {
        val event = buildManualEvent(title, dateIso, httpsUrl, themes, nowMillis)
        premarketDao.upsertBriefingEvents(listOf(event.toEntity(fetchedAt = nowMillis)))
        event
    }

    suspend fun editManualEvent(
        dedupeKey: String,
        title: String,
        dateIso: String,
        httpsUrl: String,
        themes: Set<MacroTheme>,
        nowMillis: Long = System.currentTimeMillis(),
    ) {
        val event = buildManualEvent(title, dateIso, httpsUrl, themes, nowMillis)
        premarketDao.replaceManualEvent(dedupeKey, event.toEntity(fetchedAt = nowMillis))
    }

    private fun buildManualEvent(
        title: String,
        dateIso: String,
        httpsUrl: String,
        themes: Set<MacroTheme>,
        nowMillis: Long,
    ): ParsedBriefingEvent {
        val cleanTitle = title.trim()
        require(cleanTitle.isNotBlank()) { "请输入事件标题" }
        require(PremarketCutoffAndAlignment.isValidIsoDate(dateIso.trim())) { "请输入有效日期（YYYY-MM-DD）" }
        val trimmedUrl = httpsUrl.trim()
        require(trimmedUrl.lowercase().startsWith("https://")) { "原文链接须以 https:// 开头" }
        val canonicalUrl = PremarketParsers.canonicalizeUrl(trimmedUrl)
        require(canonicalUrl.isNotBlank()) { "原文链接格式无效" }
        require(themes.isNotEmpty()) { "请至少选择一个关联主题" }

        val cleanDate = dateIso.trim()
        val pubMillis = PremarketParsers.parseIsoDayMiddayBeijing(cleanDate) ?: nowMillis
        val dedupeKey = PremarketParsers.buildEventDedupeKey(
            source = BriefingEventSource.MANUAL,
            externalId = "$cleanDate|$cleanTitle",
            canonicalUrl = canonicalUrl
        )
        return ParsedBriefingEvent(
            dedupeKey = dedupeKey,
            source = BriefingEventSource.MANUAL,
            title = cleanTitle,
            publishedDate = cleanDate,
            publishedAtMillis = pubMillis,
            publishedDisplay = cleanDate,
            docTypeLabel = "手动记录",
            canonicalUrl = canonicalUrl,
            themes = themes,
            isManual = true
        )
    }

    suspend fun deleteManualEvent(dedupeKey: String) {
        premarketDao.deleteManualEvent(dedupeKey)
    }

    suspend fun getIndustryCatalogOnce(): List<IndustryCatalogItem> =
        premarketDao.getIndustryCatalogOnce().map { IndustryCatalogItem(it.bkCode, it.name) }

    suspend fun loadCachedSnapshot(nowMillis: Long = System.currentTimeMillis()): PremarketBriefingSnapshot {
        val holdings = buildDeduplicatedHoldings(
            readHoldings(),
            premarketDao.getHoldingTagsOnce()
        )
        val cachedSnapshots = premarketDao.getAllSeriesSnapshotsOnce().associateBy { it.seriesKey }
        val cachedCatalog = premarketDao.getIndustryCatalogOnce()
        val persistedEvents = premarketDao.getBriefingEventsOnce().map { it.toDomain() }
        val statuses = premarketDao.getAllSourceStatusesOnce().map { it.toSnapshot() }

        val benchBars = cachedSnapshots[KEY_BENCHMARK]?.let { deserializeBars(it.payloadJson) }.orEmpty()
        val benchCompleted = PremarketCutoffAndAlignment.filterCompletedAShareBars(benchBars, nowMillis)

        val comparisons = holdings.map { config ->
            val stockBars = cachedSnapshots[stockSeriesKey(config.symbol)]
                ?.let { deserializeBars(it.payloadJson) }.orEmpty()
            val stockCompleted = PremarketCutoffAndAlignment.filterCompletedAShareBars(stockBars, nowMillis)

            val hasIndustry = !config.industryBkCode.isNullOrBlank()
            val indBars = if (hasIndustry) {
                cachedSnapshots[industrySeriesKey(config.industryBkCode!!)]
                    ?.let { deserializeBars(it.payloadJson) }.orEmpty()
            } else emptyList()
            val indCompleted = PremarketCutoffAndAlignment.filterCompletedAShareBars(indBars, nowMillis)

            val aligned = PremarketCutoffAndAlignment.alignStockAndIndustry5Day(
                benchmarkCompletedBars = benchCompleted,
                stockCompletedBars = stockCompleted,
                hasPrimaryIndustry = hasIndustry,
                industryCompletedBars = indCompleted
            )
            HoldingComparisonItem(config = config, comparison = aligned)
        }

        val overseasList = OverseasSeriesId.entries.map { id ->
            val snap = cachedSnapshots[overseasSeriesKey(id)]
            if (snap == null) {
                OverseasQuoteObservation(
                    seriesKey = id.key,
                    displayName = id.displayName,
                    marketLabel = id.marketLabel,
                    sourceLabel = "东方财富",
                    observationDate = null,
                    prevObservationDate = null,
                    latestClose = null,
                    prevClose = null,
                    changePct = null,
                    freshnessStatus = DataFreshnessStatus.UNAVAILABLE,
                    statusDetail = "尚未拉取，请点击刷新",
                    isFromCache = false
                )
            } else {
                val rawBars = deserializeBars(snap.payloadJson)
                val eval = PremarketCutoffAndAlignment.evaluateOverseasTwoDayChange(
                    seriesId = id,
                    rawBars = rawBars,
                    sourceLabel = snap.sourceLabel,
                    nowMillis = nowMillis
                )
                if (eval.freshnessStatus == DataFreshnessStatus.UNAVAILABLE) eval else {
                    eval.copy(
                        freshnessStatus = DataFreshnessStatus.CACHE_FALLBACK,
                        isFromCache = true,
                        statusDetail = "本地缓存（原观察日 ${eval.observationDate ?: snap.observationDate}）"
                    )
                }
            }
        }

        val treasuryObs = cachedSnapshots[KEY_TREASURY_US10Y]?.let { snap ->
            val pts = deserializeTreasuryPoints(snap.payloadJson)
            val eval = PremarketCutoffAndAlignment.evaluateTreasuryYieldChange(
                observations = pts,
                sourceLabel = snap.sourceLabel,
                nowMillis = nowMillis
            )
            if (eval.freshnessStatus == DataFreshnessStatus.UNAVAILABLE) eval else {
                eval.copy(
                    freshnessStatus = DataFreshnessStatus.CACHE_FALLBACK,
                    isFromCache = true,
                    statusDetail = "本地缓存（原观察日 ${eval.observationDate ?: snap.observationDate}）"
                )
            }
        } ?: TreasuryYieldObservation(
            observationDate = null,
            prevObservationDate = null,
            latestYieldPct = null,
            prevYieldPct = null,
            changeBps = null,
            freshnessStatus = DataFreshnessStatus.UNAVAILABLE,
            statusDetail = "尚未拉取，请点击刷新",
            isFromCache = false
        )

        return assembleSnapshot(
            holdings = holdings,
            comparisons = comparisons,
            benchCompleted = benchCompleted,
            overseasList = overseasList,
            treasuryObs = treasuryObs,
            events = persistedEvents,
            catalogCount = cachedCatalog.size,
            statuses = statuses
        )
    }

    suspend fun refreshBriefing(
        forceCatalogRefresh: Boolean = false,
        nowMillis: Long = System.currentTimeMillis(),
    ): RefreshBriefingResult = coroutineScope {
        val rawHoldings = readHoldings()
        val tags = premarketDao.getHoldingTagsOnce()
        val holdings = buildDeduplicatedHoldings(rawHoldings, tags)

        val existingSnapshots = premarketDao.getAllSeriesSnapshotsOnce().associateBy { it.seriesKey }
        val existingCatalog = premarketDao.getIndustryCatalogOnce()
        val existingEvents = premarketDao.getBriefingEventsOnce().map { it.toDomain() }

        // 1. Eastmoney Industry Catalog (cached 12h unless forced or empty)
        val catalogMaxAgeMs = 12 * 3_600_000L
        val newestCatalogAt = existingCatalog.maxOfOrNull { it.updatedAt } ?: 0L
        val shouldFetchCatalog = forceCatalogRefresh ||
            existingCatalog.isEmpty() ||
            (nowMillis - newestCatalogAt > catalogMaxAgeMs)

        val catalogDeferred = async {
            if (!shouldFetchCatalog) {
                existingCatalog.size
            } else {
                runCatching { remote.fetchEastmoneyIndustryCatalog() }
                    .onSuccess { items ->
                        premarketDao.replaceIndustryCatalog(
                            items.map { CachedIndustryEntity(it.bkCode, it.name, nowMillis) }
                        )
                        recordSourceSuccess(SRC_INDUSTRY_CATALOG, "东方财富行业目录", nowMillis)
                    }
                    .onFailure { err ->
                        recordSourceFailure(
                            sourceKey = SRC_INDUSTRY_CATALOG,
                            displayName = "东方财富行业目录",
                            errorMsg = err.localizedMessage ?: "行业目录获取失败",
                            usedCachedFallback = existingCatalog.isNotEmpty(),
                            nowMillis = nowMillis
                        )
                    }
                    .getOrNull()?.size ?: existingCatalog.size
            }
        }

        // 2. Benchmark Shanghai Composite (1.000001)
        val benchmarkDeferred = async {
            fetchKlineWithCacheFallback(
                seriesKey = KEY_BENCHMARK,
                displayName = "上证指数日K (1.000001)",
                sourceLabel = "东方财富",
                existingSnapshot = existingSnapshots[KEY_BENCHMARK],
                nowMillis = nowMillis
            ) {
                remote.fetchDirectDailyKline("1.000001", count = 20)
            }
        }

        // 3. Unique Holding Stocks (strict forward-adjusted, >= 12 bars)
        val stockDeferredMap = holdings.associate { config ->
            config.symbol to async {
                fetchKlineWithCacheFallback(
                    seriesKey = stockSeriesKey(config.symbol),
                    displayName = "${config.name}(${config.code})前复权日K",
                    sourceLabel = "前复权日K",
                    existingSnapshot = existingSnapshots[stockSeriesKey(config.symbol)],
                    nowMillis = nowMillis
                ) {
                    remote.fetchStockForwardDailyKline(config.symbol, count = 24)
                }
            }
        }

        // 4. Unique Selected Primary Industries (90.<BK>)
        val uniqueIndustries = holdings
            .mapNotNull { h ->
                val bk = h.industryBkCode?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                bk to (h.industryName ?: bk)
            }
            .distinctBy { it.first }
        val industryDeferredMap = uniqueIndustries.associate { (bkCode, indName) ->
            bkCode to async {
                fetchKlineWithCacheFallback(
                    seriesKey = industrySeriesKey(bkCode),
                    displayName = "行业日K · $indName($bkCode)",
                    sourceLabel = "东方财富行业K线",
                    existingSnapshot = existingSnapshots[industrySeriesKey(bkCode)],
                    nowMillis = nowMillis
                ) {
                    remote.fetchDirectDailyKline("90.$bkCode", count = 20)
                }
            }
        }

        // 5. Overseas Markets (explicit secid bypassing A-share conversion)
        val overseasDeferredMap = OverseasSeriesId.entries.associateWith { id ->
            async {
                val snapKey = overseasSeriesKey(id)
                val srcKey = "overseas_${id.key}"
                runCatching {
                    val bars = remote.fetchDirectDailyKline(id.secid, count = 15)
                    val eval = PremarketCutoffAndAlignment.evaluateOverseasTwoDayChange(
                        seriesId = id,
                        rawBars = bars,
                        sourceLabel = "东方财富",
                        nowMillis = nowMillis
                    )
                    if (eval.freshnessStatus != DataFreshnessStatus.UNAVAILABLE) {
                        premarketDao.upsertSeriesSnapshot(
                            CachedSeriesSnapshotEntity(
                                seriesKey = snapKey,
                                displayName = id.displayName,
                                sourceLabel = "东方财富",
                                observationDate = eval.observationDate.orEmpty(),
                                prevObservationDate = eval.prevObservationDate,
                                latestValue = eval.latestClose,
                                prevValue = eval.prevClose,
                                changeValue = eval.changePct,
                                unitLabel = "%",
                                payloadJson = serializeBars(bars),
                                fetchedAt = nowMillis
                            )
                        )
                        recordSourceSuccess(srcKey, id.displayName, nowMillis)
                        eval
                    } else {
                        fallbackOverseasFromCache(
                            id = id,
                            srcKey = srcKey,
                            errMsg = eval.statusDetail ?: "无有效已完成交易日",
                            cached = existingSnapshots[snapKey],
                            nowMillis = nowMillis
                        )
                    }
                }.getOrElse { err ->
                    fallbackOverseasFromCache(
                        id = id,
                        srcKey = srcKey,
                        errMsg = err.localizedMessage ?: "拉取失败",
                        cached = existingSnapshots[snapKey],
                        nowMillis = nowMillis
                    )
                }
            }
        }

        // 6. US 10Y Treasury Yield (current NY month + previous month if < 2 valid points)
        val treasuryDeferred = async {
            val srcKey = "treasury_us10y"
            val dispName = "美国 10 年期国债收益率 (BC_10YEAR)"
            runCatching {
                val (nyYear, nyMonth) = PremarketCutoffAndAlignment.currentNyYearMonth(nowMillis)
                val currentMonthPts = remote.fetchTreasuryYieldCurve(nyYear, nyMonth)
                val prelim = PremarketCutoffAndAlignment.evaluateTreasuryYieldChange(
                    observations = currentMonthPts,
                    nowMillis = nowMillis
                )
                val combinedPts = if (prelim.latestYieldPct == null) {
                    val (prevY, prevM) = PremarketCutoffAndAlignment.previousYearMonth(nyYear, nyMonth)
                    val prevPts = runCatching { remote.fetchTreasuryYieldCurve(prevY, prevM) }.getOrDefault(emptyList())
                    (prevPts + currentMonthPts).distinctBy { it.date }.sortedBy { it.date }
                } else {
                    currentMonthPts
                }
                val eval = PremarketCutoffAndAlignment.evaluateTreasuryYieldChange(
                    observations = combinedPts,
                    nowMillis = nowMillis
                )
                if (eval.freshnessStatus != DataFreshnessStatus.UNAVAILABLE) {
                    premarketDao.upsertSeriesSnapshot(
                        CachedSeriesSnapshotEntity(
                            seriesKey = KEY_TREASURY_US10Y,
                            displayName = dispName,
                            sourceLabel = eval.sourceLabel,
                            observationDate = eval.observationDate.orEmpty(),
                            prevObservationDate = eval.prevObservationDate,
                            latestValue = eval.latestYieldPct,
                            prevValue = eval.prevYieldPct,
                            changeValue = eval.changeBps?.toDouble(),
                            unitLabel = "基点",
                            payloadJson = serializeTreasuryPoints(combinedPts),
                            fetchedAt = nowMillis
                        )
                    )
                    recordSourceSuccess(srcKey, dispName, nowMillis)
                    eval
                } else {
                    fallbackTreasuryFromCache(
                        srcKey = srcKey,
                        dispName = dispName,
                        errMsg = eval.statusDetail ?: "有效收益率不足 2 日",
                        cached = existingSnapshots[KEY_TREASURY_US10Y],
                        nowMillis = nowMillis
                    )
                }
            }.getOrElse { err ->
                fallbackTreasuryFromCache(
                    srcKey = srcKey,
                    dispName = dispName,
                    errMsg = err.localizedMessage ?: "财政部接口失败",
                    cached = existingSnapshots[KEY_TREASURY_US10Y],
                    nowMillis = nowMillis
                )
            }
        }

        // 7. Official Event Feeds (independent, persisted with dedupeKey, preserving cache on failure)
        val eventFeedSpecs = listOf(
            BriefingEventSource.NVIDIA_RSS to suspend { remote.fetchNvidiaExecutiveEvents() },
            BriefingEventSource.FEDERAL_REGISTER_BIS to suspend { remote.fetchBisComputingEvents() },
            BriefingEventSource.FED_FOMC_RSS to suspend { remote.fetchFedFomcEvents() },
            BriefingEventSource.EIA_RSS to suspend { remote.fetchEiaEnergyEvents() }
        )
        val freshOfficialDeferreds = eventFeedSpecs.map { (source, fetcher) ->
            async {
                val srcKey = "event_${source.key}"
                runCatching { fetcher() }
                    .onSuccess { events ->
                        if (events.isNotEmpty()) {
                            premarketDao.upsertBriefingEvents(events.map { it.toEntity(fetchedAt = nowMillis) })
                        }
                        recordSourceSuccess(srcKey, "${source.sourceLabel} (${source.categoryLabel})", nowMillis)
                    }
                    .onFailure { err ->
                        val hasCached = existingEvents.any { it.source == source }
                        recordSourceFailure(
                            sourceKey = srcKey,
                            displayName = "${source.sourceLabel} (${source.categoryLabel})",
                            errorMsg = err.localizedMessage ?: "拉取失败",
                            usedCachedFallback = hasCached,
                            nowMillis = nowMillis
                        )
                    }
                    .getOrDefault(emptyList())
            }
        }

        val catalogCount = catalogDeferred.await()
        val benchmarkFetch = benchmarkDeferred.await()
        val benchCompleted = PremarketCutoffAndAlignment.filterCompletedAShareBars(benchmarkFetch.bars, nowMillis)

        val stockResults = stockDeferredMap.mapValues { it.value.await() }
        val industryResults = industryDeferredMap.mapValues { it.value.await() }

        val overseasList = OverseasSeriesId.entries.map { overseasDeferredMap.getValue(it).await() }
        val treasuryObs = treasuryDeferred.await()
        val freshOfficialEvents = freshOfficialDeferreds.awaitAll().flatten()
            .distinctBy { it.dedupeKey }

        // Re-read current holdings and tags AFTER slow network operations so mid-refresh edits are reflected
        val latestHoldings = buildDeduplicatedHoldings(
            readHoldings(),
            premarketDao.getHoldingTagsOnce()
        )
        val latestSnapshots = premarketDao.getAllSeriesSnapshotsOnce().associateBy { it.seriesKey }

        val comparisons = latestHoldings.map { config ->
            val stockRes = stockResults[config.symbol]
            val stockBars = stockRes?.bars
                ?: latestSnapshots[stockSeriesKey(config.symbol)]?.let { deserializeBars(it.payloadJson) }.orEmpty()
            val stockCompleted = PremarketCutoffAndAlignment.filterCompletedAShareBars(
                stockBars,
                nowMillis
            )
            val targetBk = config.industryBkCode?.takeIf { it.isNotBlank() }
            val hasInd = targetBk != null
            val indRes = if (hasInd) industryResults[targetBk] else null
            val indBars = if (!hasInd) {
                emptyList()
            } else {
                indRes?.bars
                    ?: latestSnapshots[industrySeriesKey(targetBk!!)]?.let { deserializeBars(it.payloadJson) }.orEmpty()
            }
            val indCompleted = PremarketCutoffAndAlignment.filterCompletedAShareBars(
                indBars,
                nowMillis
            )

            val rawAligned = PremarketCutoffAndAlignment.alignStockAndIndustry5Day(
                benchmarkCompletedBars = benchCompleted,
                stockCompletedBars = stockCompleted,
                hasPrimaryIndustry = hasInd,
                industryCompletedBars = indCompleted
            )

            val annotatedAligned = rawAligned.copy(
                stockStatusReason = when {
                    stockRes?.failedWithoutCache == true -> "未获取：${stockRes.errorMessage ?: "接口失败"}"
                    stockRes?.usedCache == true && rawAligned.stockReturnPct != null ->
                        "旧缓存（${stockRes.errorMessage ?: "接口失败"}）"
                    stockRes?.usedCache == true && rawAligned.stockStatusReason != null ->
                        "${rawAligned.stockStatusReason}（旧缓存）"
                    else -> rawAligned.stockStatusReason
                },
                industryStatusReason = when {
                    !hasInd -> null
                    indRes?.failedWithoutCache == true -> "行业未获取：${indRes.errorMessage ?: "接口失败"}"
                    indRes?.usedCache == true && rawAligned.industryReturnPct != null ->
                        "行业旧缓存（${indRes.errorMessage ?: "接口失败"}）"
                    else -> rawAligned.industryStatusReason
                }
            )

            HoldingComparisonItem(config = config, comparison = annotatedAligned)
        }

        val allPersistedEvents = premarketDao.getBriefingEventsOnce().map { it.toDomain() }
        val allStatuses = premarketDao.getAllSourceStatusesOnce().map { it.toSnapshot() }

        val snapshot = assembleSnapshot(
            holdings = latestHoldings,
            comparisons = comparisons,
            benchCompleted = benchCompleted,
            overseasList = overseasList,
            treasuryObs = treasuryObs,
            events = allPersistedEvents,
            catalogCount = catalogCount,
            statuses = allStatuses
        )
        RefreshBriefingResult(
            snapshot = snapshot,
            freshOfficialEvents = freshOfficialEvents
        )
    }

    suspend fun evaluateAndNotifyBriefing(
        freshOfficialEvents: List<ParsedBriefingEvent>,
        holdings: List<HoldingBriefingConfig>,
        hasPermission: Boolean,
        nowMillis: Long = System.currentTimeMillis(),
        postNotification: (title: String, message: String) -> Boolean,
    ): BriefingNotificationResult {
        val eligible = freshOfficialEvents.asSequence()
            .filter { !it.isManual }
            .filter { PremarketCutoffAndAlignment.isWithinRecentHours(it.publishedAtMillis, nowMillis, hours = 72) }
            .filter { event -> holdings.any { h -> h.themes.any { it in event.themes } } }
            .distinctBy { it.dedupeKey }
            .sortedByDescending { it.publishedAtMillis }
            .toList()

        if (eligible.isEmpty()) {
            return BriefingNotificationResult.NoEligibleEvents
        }
        if (!hasPermission) {
            return BriefingNotificationResult.PermissionDenied
        }

        val beijingDate = PremarketCutoffAndAlignment.currentBeijingDate(nowMillis)
        val matchedStockNames = holdings
            .filter { h -> eligible.any { ev -> h.themes.any { it in ev.themes } } }
            .map { it.name }
            .distinct()
        val firstEvent = eligible.first()
        val summaryText = buildString {
            append("涉及持仓：").append(matchedStockNames.joinToString("、"))
            append(" · ").append(eligible.size).append(" 条新官方事件")
            append("（").append(firstEvent.source.categoryLabel).append("：").append(firstEvent.title).append("）")
        }

        val claimedKeys = premarketDao.tryClaimDailyNotification(
            beijingDate = beijingDate,
            candidateEventKeys = eligible.map { it.dedupeKey },
            summaryText = summaryText,
            nowMillis = nowMillis
        )
        if (claimedKeys.isEmpty()) {
            return BriefingNotificationResult.AlreadySentToday
        }

        val delivered = try {
            postNotification("A股盘前风险简报 · $beijingDate", summaryText)
        } catch (ce: CancellationException) {
            withContext(NonCancellable) {
                premarketDao.rollbackFailedNotificationClaim(
                    beijingDate = beijingDate,
                    claimedKeys = claimedKeys,
                    claimTimestampMillis = nowMillis
                )
            }
            throw ce
        } catch (_: Throwable) {
            false
        }

        if (!delivered) {
            withContext(NonCancellable) {
                premarketDao.rollbackFailedNotificationClaim(
                    beijingDate = beijingDate,
                    claimedKeys = claimedKeys,
                    claimTimestampMillis = nowMillis
                )
            }
            return BriefingNotificationResult.DeliveryFailed
        }

        return BriefingNotificationResult.Sent(
            beijingDate = beijingDate,
            eventKeys = claimedKeys,
            summaryText = summaryText
        )
    }

    /**
     * 后台 WorkManager 与前台刷新共用同一通知门控入口：
     * 仅在开启盘前简报通知开关且处于北京时间交易日 07:30-09:30 窗口内时评估并触发。
     */
    suspend fun maybeNotifyInBriefingWindow(
        freshOfficialEvents: List<ParsedBriefingEvent>,
        holdings: List<HoldingBriefingConfig>,
        notifyEnabled: Boolean,
        hasPermission: Boolean,
        nowMillis: Long = System.currentTimeMillis(),
        postNotification: (title: String, message: String) -> Boolean,
    ): BriefingNotificationResult {
        if (!notifyEnabled) return BriefingNotificationResult.Disabled
        if (!PremarketCutoffAndAlignment.isBeijingBriefingWindow(nowMillis)) {
            return BriefingNotificationResult.OutsideWindow
        }
        return evaluateAndNotifyBriefing(
            freshOfficialEvents = freshOfficialEvents,
            holdings = holdings,
            hasPermission = hasPermission,
            nowMillis = nowMillis,
            postNotification = postNotification
        )
    }

    private suspend fun fallbackOverseasFromCache(
        id: OverseasSeriesId,
        srcKey: String,
        errMsg: String,
        cached: CachedSeriesSnapshotEntity?,
        nowMillis: Long,
    ): OverseasQuoteObservation {
        if (cached != null) {
            val cachedBars = deserializeBars(cached.payloadJson)
            val fallbackEval = PremarketCutoffAndAlignment.evaluateOverseasTwoDayChange(
                seriesId = id,
                rawBars = cachedBars,
                sourceLabel = cached.sourceLabel,
                nowMillis = nowMillis
            )
            if (fallbackEval.freshnessStatus != DataFreshnessStatus.UNAVAILABLE && fallbackEval.latestClose != null) {
                recordSourceFailure(
                    sourceKey = srcKey,
                    displayName = id.displayName,
                    errorMsg = errMsg,
                    usedCachedFallback = true,
                    nowMillis = nowMillis
                )
                return fallbackEval.copy(
                    freshnessStatus = DataFreshnessStatus.CACHE_FALLBACK,
                    isFromCache = true,
                    statusDetail = "上游异常($errMsg)，显示旧缓存（原观察日 ${fallbackEval.observationDate ?: cached.observationDate}）"
                )
            }
            recordSourceFailure(
                sourceKey = srcKey,
                displayName = id.displayName,
                errorMsg = errMsg,
                usedCachedFallback = false,
                nowMillis = nowMillis
            )
            return fallbackEval.copy(
                freshnessStatus = DataFreshnessStatus.UNAVAILABLE,
                statusDetail = "未获取（$errMsg），且缓存无可用日期",
                isFromCache = false
            )
        }
        recordSourceFailure(
            sourceKey = srcKey,
            displayName = id.displayName,
            errorMsg = errMsg,
            usedCachedFallback = false,
            nowMillis = nowMillis
        )
        return OverseasQuoteObservation(
            seriesKey = id.key,
            displayName = id.displayName,
            marketLabel = id.marketLabel,
            sourceLabel = "东方财富",
            observationDate = null,
            prevObservationDate = null,
            latestClose = null,
            prevClose = null,
            changePct = null,
            freshnessStatus = DataFreshnessStatus.UNAVAILABLE,
            statusDetail = "未获取：$errMsg",
            isFromCache = false
        )
    }

    private suspend fun fallbackTreasuryFromCache(
        srcKey: String,
        dispName: String,
        errMsg: String,
        cached: CachedSeriesSnapshotEntity?,
        nowMillis: Long,
    ): TreasuryYieldObservation {
        if (cached != null) {
            val pts = deserializeTreasuryPoints(cached.payloadJson)
            val fallbackEval = PremarketCutoffAndAlignment.evaluateTreasuryYieldChange(
                observations = pts,
                sourceLabel = cached.sourceLabel,
                nowMillis = nowMillis
            )
            if (fallbackEval.freshnessStatus != DataFreshnessStatus.UNAVAILABLE && fallbackEval.latestYieldPct != null) {
                recordSourceFailure(
                    sourceKey = srcKey,
                    displayName = dispName,
                    errorMsg = errMsg,
                    usedCachedFallback = true,
                    nowMillis = nowMillis
                )
                return fallbackEval.copy(
                    freshnessStatus = DataFreshnessStatus.CACHE_FALLBACK,
                    isFromCache = true,
                    statusDetail = "上游异常($errMsg)，显示旧缓存（原观察日 ${fallbackEval.observationDate ?: cached.observationDate}）"
                )
            }
            recordSourceFailure(
                sourceKey = srcKey,
                displayName = dispName,
                errorMsg = errMsg,
                usedCachedFallback = false,
                nowMillis = nowMillis
            )
            return fallbackEval.copy(
                freshnessStatus = DataFreshnessStatus.UNAVAILABLE,
                statusDetail = "未获取（$errMsg）",
                isFromCache = false
            )
        }
        recordSourceFailure(
            sourceKey = srcKey,
            displayName = dispName,
            errorMsg = errMsg,
            usedCachedFallback = false,
            nowMillis = nowMillis
        )
        return TreasuryYieldObservation(
            observationDate = null,
            prevObservationDate = null,
            latestYieldPct = null,
            prevYieldPct = null,
            changeBps = null,
            freshnessStatus = DataFreshnessStatus.UNAVAILABLE,
            statusDetail = "未获取：$errMsg",
            isFromCache = false
        )
    }

    private data class KlineFetchOutcome(
        val bars: List<KlineBar>,
        val usedCache: Boolean,
        val failedWithoutCache: Boolean,
        val errorMessage: String?,
    )

    private suspend fun fetchKlineWithCacheFallback(
        seriesKey: String,
        displayName: String,
        sourceLabel: String,
        existingSnapshot: CachedSeriesSnapshotEntity?,
        nowMillis: Long,
        fetcher: suspend () -> List<KlineBar>,
    ): KlineFetchOutcome {
        return runCatching { fetcher() }.fold(
            onSuccess = { bars ->
                if (bars.isEmpty()) {
                    val err = "返回空 K 线"
                    val cached = existingSnapshot?.let { deserializeBars(it.payloadJson) }.orEmpty()
                    recordSourceFailure(seriesKey, displayName, err, cached.isNotEmpty(), nowMillis)
                    KlineFetchOutcome(
                        bars = cached,
                        usedCache = cached.isNotEmpty(),
                        failedWithoutCache = cached.isEmpty(),
                        errorMessage = err
                    )
                } else {
                    val latestDate = bars.maxOfOrNull { it.date }.orEmpty()
                    premarketDao.upsertSeriesSnapshot(
                        CachedSeriesSnapshotEntity(
                            seriesKey = seriesKey,
                            displayName = displayName,
                            sourceLabel = sourceLabel,
                            observationDate = latestDate,
                            prevObservationDate = null,
                            latestValue = bars.lastOrNull()?.close,
                            prevValue = null,
                            changeValue = null,
                            unitLabel = "%",
                            payloadJson = serializeBars(bars),
                            fetchedAt = nowMillis
                        )
                    )
                    recordSourceSuccess(seriesKey, displayName, nowMillis)
                    KlineFetchOutcome(
                        bars = bars,
                        usedCache = false,
                        failedWithoutCache = false,
                        errorMessage = null
                    )
                }
            },
            onFailure = { err ->
                val msg = err.localizedMessage ?: "请求失败"
                val cached = existingSnapshot?.let { deserializeBars(it.payloadJson) }.orEmpty()
                recordSourceFailure(seriesKey, displayName, msg, cached.isNotEmpty(), nowMillis)
                KlineFetchOutcome(
                    bars = cached,
                    usedCache = cached.isNotEmpty(),
                    failedWithoutCache = cached.isEmpty(),
                    errorMessage = msg
                )
            }
        )
    }

    private suspend fun recordSourceSuccess(
        sourceKey: String,
        displayName: String,
        nowMillis: Long,
    ) {
        premarketDao.upsertSourceStatus(
            BriefingSourceStatusEntity(
                sourceKey = sourceKey,
                displayName = displayName,
                lastSuccessAtMillis = nowMillis,
                lastAttemptAtMillis = nowMillis,
                lastErrorMessage = null,
                usedCachedFallback = false
            )
        )
    }

    private suspend fun recordSourceFailure(
        sourceKey: String,
        displayName: String,
        errorMsg: String,
        usedCachedFallback: Boolean,
        nowMillis: Long,
    ) {
        val previous = premarketDao.getSourceStatus(sourceKey)
        premarketDao.upsertSourceStatus(
            BriefingSourceStatusEntity(
                sourceKey = sourceKey,
                displayName = displayName,
                lastSuccessAtMillis = previous?.lastSuccessAtMillis,
                lastAttemptAtMillis = nowMillis,
                lastErrorMessage = errorMsg,
                usedCachedFallback = usedCachedFallback
            )
        )
    }

    private fun assembleSnapshot(
        holdings: List<HoldingBriefingConfig>,
        comparisons: List<HoldingComparisonItem>,
        benchCompleted: List<KlineBar>,
        overseasList: List<OverseasQuoteObservation>,
        treasuryObs: TreasuryYieldObservation,
        events: List<ParsedBriefingEvent>,
        catalogCount: Int,
        statuses: List<SourceStatusSnapshot>,
    ): PremarketBriefingSnapshot {
        val cleanBench = benchCompleted
            .filter { PremarketCutoffAndAlignment.isValidIsoDate(it.date) && it.close.isFinite() && it.close > 0.0 }
            .associateBy { it.date }
            .values
            .sortedBy { it.date }
        val windowBars = cleanBench.takeLast(6)
        val benchRange: String?
        val benchmarkReturnPct: Double?
        if (windowBars.size >= 6) {
            val startClose = windowBars.first().close
            val endClose = windowBars.last().close
            benchRange = "${windowBars.first().date} ~ ${windowBars.last().date}"
            benchmarkReturnPct = ((endClose / startClose) - 1.0) * 100.0
        } else {
            benchRange = null
            benchmarkReturnPct = null
        }

        val overseasByKey = overseasList.associateBy { it.seriesKey }
        val sortedEvents = events.sortedByDescending { it.publishedAtMillis }
        val matched = sortedEvents.mapNotNull { ev ->
            PremarketCutoffAndAlignment.matchEventToBriefingItem(
                event = ev,
                deduplicatedHoldings = holdings,
                overseasByKey = overseasByKey,
                treasuryYield = treasuryObs
            )
        }
        val matchedKeys = matched.map { it.event.dedupeKey }.toHashSet()
        val unmatched = sortedEvents.filter { it.dedupeKey !in matchedKeys }
        val lastSuccessMillis = statuses.mapNotNull { it.lastSuccessAtMillis }.maxOrNull()

        return PremarketBriefingSnapshot(
            benchmarkDateRange = benchRange,
            benchmarkSourceLabel = "上证指数 (1.000001)",
            holdingsCountDeduplicated = holdings.size,
            holdingComparisons = comparisons,
            overseasSeries = overseasList,
            treasuryYield = treasuryObs,
            matchedBriefingItems = matched,
            unmatchedEventsCount = unmatched.size,
            unmatchedEvents = unmatched,
            industryCatalogCount = catalogCount,
            sourceStatuses = statuses.sortedBy { it.displayName },
            lastRefreshedAtMillis = lastSuccessMillis,
            benchmarkReturnPct = benchmarkReturnPct
        )
    }

    private fun buildDeduplicatedHoldings(
        rawHoldings: List<HoldingEntity>,
        tags: List<HoldingBriefingTagEntity>,
    ): List<HoldingBriefingConfig> {
        val tagsBySymbol = tags.associateBy { AShareMarket.toSymbol(it.symbol) }
        return rawHoldings
            .groupBy { AShareMarket.toSymbol(it.symbol) }
            .entries
            .map { (normalizedSymbol, group) ->
                val first = group.first()
                val tag = tagsBySymbol[normalizedSymbol]
                HoldingBriefingConfig(
                    symbol = normalizedSymbol,
                    code = first.code.ifBlank { AShareMarket.extractCode(normalizedSymbol) },
                    name = first.name,
                    totalShares = group.sumOf { it.shares },
                    industryBkCode = tag?.industryBkCode?.takeIf { it.isNotBlank() },
                    industryName = tag?.industryName?.takeIf { it.isNotBlank() },
                    themes = MacroTheme.parseCsv(tag?.themesCsv.orEmpty())
                )
            }
            .sortedBy { it.code }
    }

    private fun serializeBars(bars: List<KlineBar>): String {
        val arr = JSONArray()
        bars.forEach { bar ->
            arr.put(
                JSONObject().apply {
                    put("d", bar.date)
                    put("o", bar.open)
                    put("c", bar.close)
                    put("h", bar.high)
                    put("l", bar.low)
                    put("v", bar.volume)
                    put("t", bar.turnover)
                    put("p", bar.changePct)
                }
            )
        }
        return arr.toString()
    }

    private fun deserializeBars(jsonText: String): List<KlineBar> {
        if (jsonText.isBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(jsonText)
            buildList(arr.length()) {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    add(
                        KlineBar(
                            date = obj.optString("d"),
                            open = obj.optDouble("o"),
                            close = obj.optDouble("c"),
                            high = obj.optDouble("h"),
                            low = obj.optDouble("l"),
                            volume = obj.optDouble("v", 0.0),
                            turnover = obj.optDouble("t", 0.0),
                            changePct = obj.optDouble("p", 0.0)
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun serializeTreasuryPoints(points: List<TreasuryYieldPoint>): String {
        val arr = JSONArray()
        points.forEach { pt ->
            arr.put(
                JSONObject().apply {
                    put("d", pt.date)
                    put("y", pt.yieldPct)
                }
            )
        }
        return arr.toString()
    }

    private fun deserializeTreasuryPoints(jsonText: String): List<TreasuryYieldPoint> {
        if (jsonText.isBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(jsonText)
            buildList(arr.length()) {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val d = obj.optString("d")
                    val y = obj.optDouble("y")
                    if (d.isNotBlank() && y.isFinite()) {
                        add(TreasuryYieldPoint(d, y))
                    }
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun BriefingEventEntity.toDomain(): ParsedBriefingEvent = ParsedBriefingEvent(
        dedupeKey = dedupeKey,
        source = BriefingEventSource.fromKey(sourceKey),
        title = title,
        publishedDate = publishedDate,
        publishedAtMillis = publishedAtMillis,
        publishedDisplay = publishedDisplay,
        docTypeLabel = docTypeLabel,
        canonicalUrl = canonicalUrl,
        themes = MacroTheme.parseCsv(themesCsv),
        isManual = isManual
    )

    private fun ParsedBriefingEvent.toEntity(fetchedAt: Long): BriefingEventEntity = BriefingEventEntity(
        dedupeKey = dedupeKey,
        sourceKey = source.key,
        sourceLabel = source.sourceLabel,
        categoryLabel = source.categoryLabel,
        title = title,
        publishedDate = publishedDate,
        publishedAtMillis = publishedAtMillis,
        publishedDisplay = publishedDisplay,
        docTypeLabel = docTypeLabel,
        canonicalUrl = canonicalUrl,
        themesCsv = MacroTheme.toCsv(themes),
        isManual = isManual,
        fetchedAt = fetchedAt
    )

    private fun BriefingSourceStatusEntity.toSnapshot(): SourceStatusSnapshot = SourceStatusSnapshot(
        sourceKey = sourceKey,
        displayName = displayName,
        lastSuccessAtMillis = lastSuccessAtMillis,
        lastAttemptAtMillis = lastAttemptAtMillis,
        lastErrorMessage = lastErrorMessage,
        usedCachedFallback = usedCachedFallback
    )

    companion object {
        private const val SRC_INDUSTRY_CATALOG = "industry_catalog"
        private const val KEY_BENCHMARK = "benchmark_1.000001"
        private const val KEY_TREASURY_US10Y = "treasury_us10y"

        private fun stockSeriesKey(symbol: String): String = "stock_${AShareMarket.toSymbol(symbol)}"
        private fun industrySeriesKey(bkCode: String): String = "industry_$bkCode"
        private fun overseasSeriesKey(id: OverseasSeriesId): String = "overseas_${id.key}"
    }
}
