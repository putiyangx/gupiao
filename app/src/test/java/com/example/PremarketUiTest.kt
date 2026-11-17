package com.example

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import com.example.domain.model.PortfolioSummary
import com.example.domain.premarket.AlignedFiveDayResult
import com.example.domain.premarket.BriefingEventSource
import com.example.domain.premarket.DataFreshnessStatus
import com.example.domain.premarket.HoldingBriefingConfig
import com.example.domain.premarket.HoldingComparisonItem
import com.example.domain.premarket.IndustryCatalogItem
import com.example.domain.premarket.MacroTheme
import com.example.domain.premarket.MatchedBriefingItem
import com.example.domain.premarket.OverseasQuoteObservation
import com.example.domain.premarket.OverseasSeriesId
import com.example.domain.premarket.ParsedBriefingEvent
import com.example.domain.premarket.PremarketBriefingSnapshot
import com.example.domain.premarket.ThemeMarketReference
import com.example.domain.premarket.TreasuryYieldObservation
import com.example.ui.AsyncUiState
import com.example.ui.NewsFilter
import com.example.ui.PremarketBriefingUiState
import com.example.ui.screens.HoldingsScreen
import com.example.ui.screens.NewsScreen
import com.example.ui.screens.PremarketBriefingScreen
import com.example.ui.theme.AShareTerminalTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PremarketUiTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private fun sampleSnapshot(withHoldings: Boolean): PremarketBriefingSnapshot {
        val holdingCfg = HoldingBriefingConfig(
            symbol = "sh688981",
            code = "688981",
            name = "中芯国际",
            totalShares = 500,
            industryBkCode = "BK0475",
            industryName = "半导体",
            themes = setOf(MacroTheme.CHIP_COMPUTE)
        )
        val comparison = HoldingComparisonItem(
            config = holdingCfg,
            comparison = AlignedFiveDayResult(
                windowStartDate = "2026-11-09",
                windowEndDate = "2026-11-16",
                stockReturnPct = 10.0,
                stockStatusReason = null,
                industryReturnPct = 3.0,
                industryStatusReason = null,
                excessPctPoints = 7.0,
                hasPrimaryIndustry = true
            )
        )
        val event = ParsedBriefingEvent(
            dedupeKey = "bis:1",
            source = BriefingEventSource.FEDERAL_REGISTER_BIS,
            title = "BIS Advanced Computing Rule",
            publishedDate = "2026-11-16",
            publishedAtMillis = 1_794_800_000_000L,
            publishedDisplay = "2026-11-16",
            docTypeLabel = "published · Rule · 2026-11-16",
            canonicalUrl = "https://www.federalregister.gov/d/1",
            themes = setOf(MacroTheme.CHIP_COMPUTE)
        )
        val ndx = OverseasQuoteObservation(
            seriesKey = OverseasSeriesId.NASDAQ_COMPOSITE.key,
            displayName = OverseasSeriesId.NASDAQ_COMPOSITE.displayName,
            marketLabel = "美股",
            sourceLabel = "东方财富",
            observationDate = "2026-11-16",
            prevObservationDate = "2026-11-13",
            latestClose = 19291.0,
            prevClose = 19100.0,
            changePct = 1.0,
            freshnessStatus = DataFreshnessStatus.FRESH
        )
        val brent = OverseasQuoteObservation(
            seriesKey = OverseasSeriesId.BRENT_CONTINUOUS.key,
            displayName = OverseasSeriesId.BRENT_CONTINUOUS.displayName,
            marketLabel = "期货连续合约",
            sourceLabel = "东方财富",
            observationDate = "2026-11-16",
            prevObservationDate = "2026-11-13",
            latestClose = 73.5,
            prevClose = 70.0,
            changePct = 5.0,
            freshnessStatus = DataFreshnessStatus.CACHE_FALLBACK,
            statusDetail = "上游失败，显示旧缓存（原观察日 2026-11-16）",
            isFromCache = true
        )
        val treasury = TreasuryYieldObservation(
            observationDate = "2026-11-16",
            prevObservationDate = "2026-11-13",
            latestYieldPct = 4.22,
            prevYieldPct = 4.12,
            changeBps = 10,
            freshnessStatus = DataFreshnessStatus.FRESH
        )
        val matched = if (withHoldings) {
            listOf(
                MatchedBriefingItem(
                    event = event,
                    matchedHoldings = listOf(holdingCfg),
                    relatedMarketRefs = listOf(
                        ThemeMarketReference(
                            theme = MacroTheme.CHIP_COMPUTE,
                            label = "纳斯达克综合指数",
                            valueText = "19291.00 (+1.00%)",
                            observationDateText = "2026-11-13 → 2026-11-16",
                            statusLabel = "东方财富"
                        )
                    ),
                    watchPoints = listOf("中芯国际(688981) · 主行业：半导体 · 关注主题：芯片与算力")
                )
            )
        } else {
            emptyList()
        }

        return PremarketBriefingSnapshot(
            benchmarkDateRange = if (withHoldings) "2026-11-09 ~ 2026-11-16" else null,
            benchmarkSourceLabel = "上证指数 (1.000001)",
            holdingsCountDeduplicated = if (withHoldings) 1 else 0,
            holdingComparisons = if (withHoldings) listOf(comparison) else emptyList(),
            overseasSeries = listOf(ndx, brent),
            treasuryYield = treasury,
            matchedBriefingItems = matched,
            unmatchedEventsCount = if (withHoldings) 0 else 1,
            unmatchedEvents = if (withHoldings) emptyList() else listOf(event),
            industryCatalogCount = 2,
            sourceStatuses = emptyList(),
            lastRefreshedAtMillis = 1_794_800_000_000L,
            benchmarkReturnPct = if (withHoldings) 10.0 else null
        )
    }

    @Test
    fun newsEntryTriggersPremarketBriefing() {
        var newsClicked = false

        composeTestRule.setContent {
            AShareTerminalTheme {
                NewsScreen(
                    newsItems = emptyList(),
                    holdingSymbols = emptySet(),
                    activeFilter = NewsFilter.ALL,
                    isNewsLoading = false,
                    portfolioBriefingState = AsyncUiState.Idle,
                    onSelectFilter = {},
                    onRefreshNews = {},
                    onOpenStockDetail = { _, _ -> },
                    onOpenPremarketBriefing = { newsClicked = true }
                )
            }
        }
        composeTestRule.onNodeWithTag("open_premarket_briefing_from_news")
            .assertIsDisplayed()
            .performClick()
        assertTrue(newsClicked)
    }

    @Test
    fun holdingsEntryTriggersPremarketBriefing() {
        var holdingsClicked = false

        composeTestRule.setContent {
            AShareTerminalTheme {
                HoldingsScreen(
                    summary = PortfolioSummary(0.0, 0.0, 0.0, 0.0, 0.0, 0),
                    holdings = emptyList(),
                    watchlistChoices = emptyList(),
                    onSaveHolding = { _, _, _, _, _, _, _, _, _, _ -> },
                    onDeleteHolding = {},
                    onOpenStockDetail = { _, _ -> },
                    onOpenPremarketBriefing = { holdingsClicked = true }
                )
            }
        }
        composeTestRule.onNodeWithTag("open_premarket_briefing_from_holdings")
            .assertIsDisplayed()
            .performClick()
        assertTrue(holdingsClicked)
    }

    @Test
    fun premarketScreenDisplaysDataPickersManualEventAndNotifySwitch() {
        var selectedIndustry: Pair<String, String?>? = null
        var toggledTheme: MacroTheme? = null
        var submittedManualTitle: String? = null
        var notifyToggleValue: Boolean? = null

        composeTestRule.setContent {
            AShareTerminalTheme {
                PremarketBriefingScreen(
                    state = PremarketBriefingUiState(
                        snapshot = sampleSnapshot(withHoldings = true),
                        industryCatalog = listOf(
                            IndustryCatalogItem("BK0475", "半导体"),
                            IndustryCatalogItem("BK0464", "石油行业")
                        )
                    ),
                    notifyEnabled = false,
                    hasNotificationPermission = true,
                    onBack = {},
                    onRefresh = {},
                    onToggleNotifyEnabled = { notifyToggleValue = it },
                    onRequestNotificationPermission = {},
                    onSelectHoldingIndustry = { _, bk, _ -> selectedIndustry = "sh688981" to bk },
                    onToggleHoldingTheme = { _, theme -> toggledTheme = theme },
                    onAddManualEvent = { title, _, _, _, onSuccess ->
                        submittedManualTitle = title
                        onSuccess()
                    },
                    onClearManualEventError = {},
                    onDeleteManualEvent = {}
                )
            }
        }

        // Notification switch
        composeTestRule.onNodeWithTag("toggle_premarket_notify").performClick()
        assertEquals(true, notifyToggleValue)

        // Matched event, benchmark 5-day summary, excess percentage points & holding theme toggle
        composeTestRule.onNodeWithText("BIS Advanced Computing Rule").assertIsDisplayed()
        composeTestRule.onNodeWithTag("premarket_briefing_list")
            .performScrollToNode(hasTestTag("premarket_benchmark_summary"))
        composeTestRule.onNodeWithText("上证近5日 +10.00%").assertIsDisplayed()
        composeTestRule.onNode(
            hasText("2026-11-09 ~ 2026-11-16") and hasAnyAncestor(hasTestTag("premarket_benchmark_summary"))
        ).assertIsDisplayed()
        composeTestRule.onNodeWithTag("premarket_briefing_list")
            .performScrollToNode(hasTestTag("briefing_holding_688981"))
        composeTestRule.onNodeWithText("+7.00 个百分点").assertIsDisplayed()

        composeTestRule.onNodeWithTag("theme_chip_688981_US_RATES").performScrollTo().performClick()
        assertEquals(MacroTheme.US_RATES, toggledTheme)

        // Industry picker search + selection
        composeTestRule.onNodeWithTag("pick_industry_688981").performScrollTo().performClick()
        composeTestRule.onNodeWithTag("industry_search_input").performTextInput("石油")
        composeTestRule.onNodeWithTag("industry_option_BK0464").performClick()
        assertEquals("sh688981" to "BK0464", selectedIndustry)

        // Add manual event dialog
        composeTestRule.onNodeWithTag("open_add_manual_event_button").performClick()
        composeTestRule.onNodeWithTag("manual_event_title_input").performTextInput("手动晶圆厂跟踪")
        composeTestRule.onNodeWithTag("save_manual_event_button").performClick()
        assertEquals("手动晶圆厂跟踪", submittedManualTitle)
    }

    @Test
    fun premarketScreenShowsEmptyHoldingsAndCorrectOverseasTreasuryLabels() {
        composeTestRule.setContent {
            AShareTerminalTheme {
                PremarketBriefingScreen(
                    state = PremarketBriefingUiState(
                        snapshot = sampleSnapshot(withHoldings = false),
                        industryCatalog = emptyList()
                    ),
                    notifyEnabled = false,
                    hasNotificationPermission = false,
                    onBack = {},
                    onRefresh = {},
                    onToggleNotifyEnabled = {},
                    onRequestNotificationPermission = {},
                    onSelectHoldingIndustry = { _, _, _ -> },
                    onToggleHoldingTheme = { _, _ -> },
                    onAddManualEvent = { _, _, _, _, _ -> },
                    onClearManualEventError = {},
                    onDeleteManualEvent = {}
                )
            }
        }

        composeTestRule.onNodeWithTag("request_briefing_notif_permission").assertIsDisplayed()
        composeTestRule.onNodeWithTag("premarket_briefing_list")
            .performScrollToNode(hasTestTag("premarket_benchmark_summary"))
        composeTestRule.onNodeWithText("上证近5日 缺失").assertIsDisplayed()
        composeTestRule.onNodeWithText("基准窗口不足 6 日").assertIsDisplayed()
        composeTestRule.onNodeWithTag("premarket_briefing_list")
            .performScrollToNode(hasTestTag("briefing_empty_holdings"))
        composeTestRule.onNodeWithTag("briefing_empty_holdings").assertIsDisplayed()
        composeTestRule.onNodeWithTag("premarket_briefing_list")
            .performScrollToNode(hasTestTag("overseas_card_100.NDX"))
        composeTestRule.onNodeWithText("纳斯达克综合指数").assertIsDisplayed()
        composeTestRule.onNodeWithTag("premarket_briefing_list")
            .performScrollToNode(hasTestTag("overseas_card_112.B00Y"))
        composeTestRule.onNodeWithText("布伦特原油当月连续（连续合约）").assertIsDisplayed()
        composeTestRule.onNodeWithTag("premarket_briefing_list")
            .performScrollToNode(hasTestTag("treasury_us10y_card"))
        composeTestRule.onNodeWithText("4.22% (+10 基点)").assertIsDisplayed()
    }
}
