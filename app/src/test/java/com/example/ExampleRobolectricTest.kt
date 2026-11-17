package com.example

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import com.example.domain.indicators.TechnicalIndicatorCalculator
import com.example.domain.model.KlineBar
import com.example.domain.model.PortfolioSummary
import com.example.domain.model.ReplayKlineDataset
import com.example.domain.replay.HistoricalReplayEngine
import com.example.domain.replay.ReplaySetupValidation
import com.example.ui.ReplayUiState
import com.example.ui.StockDetailUiState
import com.example.ui.screens.HistoricalReplayScreen
import com.example.ui.screens.HoldingsScreen
import com.example.ui.screens.StockDetailScreen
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
class ExampleRobolectricTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun `read string from context`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val appName = context.getString(R.string.app_name)
        assertEquals("A股智策终端", appName)
    }

    @Test
    fun `holdings screen position calculator entry and decimal calculation`() {
        composeTestRule.setContent {
            AShareTerminalTheme(redUpGreenDown = true) {
                HoldingsScreen(
                    summary = PortfolioSummary(0.0, 0.0, 0.0, 0.0, 0.0, 0),
                    holdings = emptyList(),
                    watchlistChoices = emptyList(),
                    onSaveHolding = { _, _, _, _, _, _, _, _, _, _ -> },
                    onDeleteHolding = {},
                    onOpenStockDetail = { _, _ -> }
                )
            }
        }

        composeTestRule.onNodeWithTag("open_position_calculator_button")
            .assertIsDisplayed()
            .performClick()

        composeTestRule.onNodeWithTag("calc_buy_price_input").performTextInput("10")
        composeTestRule.onNodeWithTag("calc_stop_loss_input").performTextInput("9.50")
        composeTestRule.onNodeWithTag("calc_risk_budget_input").performTextInput("100")

        composeTestRule.onNodeWithTag("calc_result_shares").assertTextContains("200 股")
        composeTestRule.onNodeWithTag("calc_result_capital").assertTextContains("2000.00", substring = true)
        composeTestRule.onNodeWithTag("calc_result_loss").assertTextContains("100.00", substring = true)
    }

    @Test
    fun `stock detail screen displays historical replay entry`() {
        var replayClicked = false
        composeTestRule.setContent {
            AShareTerminalTheme(redUpGreenDown = true) {
                StockDetailScreen(
                    state = StockDetailUiState(symbol = "sh600519", fallbackName = "贵州茅台"),
                    isInWatchlist = false,
                    holding = null,
                    stockAlerts = emptyList(),
                    onBack = {},
                    onChangePeriod = {},
                    onToggleWatchlist = {},
                    onSaveHolding = { _, _, _, _, _, _, _, _, _, _ -> },
                    onSaveAlert = { _, _, _, _, _, _ -> },
                    onGenerateAiStrategy = {},
                    onCreateAlertsFromAi = {},
                    onOpenReplay = { replayClicked = true }
                )
            }
        }

        composeTestRule.onNodeWithTag("detail_open_replay")
            .assertIsDisplayed()
            .performClick()

        assertTrue(replayClicked)
    }

    @Test
    fun `historical replay screen starts and advances one trading day`() {
        val sampleBars = TechnicalIndicatorCalculator.enrichWithMovingAverages(
            listOf(
                KlineBar("2025-03-03", 10.0, 10.0, 10.2, 9.8, 1000.0, 10000.0, 0.0),
                KlineBar("2025-03-04", 10.1, 10.4, 10.5, 10.0, 1100.0, 11400.0, 4.0),
                KlineBar("2025-03-05", 10.4, 11.1, 11.2, 10.3, 1200.0, 13000.0, 6.73)
            )
        )
        var uiState by mutableStateOf(
            ReplayUiState(
                symbol = "sh600519",
                code = "600519",
                stockName = "贵州茅台",
                isLoading = false,
                dataset = ReplayKlineDataset(
                    bars = sampleBars,
                    sourceLabel = "东方财富日K",
                    adjustmentLabel = "前复权"
                )
            )
        )

        composeTestRule.setContent {
            AShareTerminalTheme(redUpGreenDown = true) {
                HistoricalReplayScreen(
                    state = uiState,
                    onBack = {},
                    onRetryLoad = {},
                    onStartReplay = { startIdx, sl, tp ->
                        when (val v = HistoricalReplayEngine.startReplay(sampleBars, startIdx, sl, tp)) {
                            is ReplaySetupValidation.Valid -> {
                                uiState = uiState.copy(session = v.session, setupErrorMessage = null)
                            }
                            is ReplaySetupValidation.Invalid -> {
                                uiState = uiState.copy(setupErrorMessage = v.message)
                            }
                        }
                    },
                    onAdvanceNextDay = {
                        uiState.session?.let { s ->
                            uiState = uiState.copy(session = HistoricalReplayEngine.advanceNextDay(s))
                        }
                    },
                    onRestartReplay = {
                        uiState = uiState.copy(session = null, setupErrorMessage = null)
                    }
                )
            }
        }

        // Default start index selects index 0 (2025-03-03, close=10.0)
        composeTestRule.onNodeWithTag("replay_selected_start_date").assertTextContains("2025-03-03")
        composeTestRule.onNodeWithTag("replay_stop_loss_input").performScrollTo().performTextInput("9.5")
        composeTestRule.onNodeWithTag("replay_take_profit_input").performScrollTo().performTextInput("11.0")
        composeTestRule.onNodeWithTag("replay_start_button").performScrollTo().performClick()

        composeTestRule.onNodeWithTag("replay_current_date").assertTextContains("2025-03-03", substring = true)
        composeTestRule.onNodeWithTag("replay_next_day_button").performScrollTo().performClick()

        // Advanced to 2025-03-04 (high=10.5, low=10.0 -> still inside (9.5, 11.0), no hit yet)
        composeTestRule.onNodeWithTag("replay_current_date").assertTextContains("2025-03-04", substring = true)
        composeTestRule.onNodeWithTag("replay_close_estimate").assertTextContains("+0.40", substring = true)
        composeTestRule.onNodeWithText("继续推进", substring = true)
            .performScrollTo()
            .assertIsDisplayed()

        // Restart returns cleanly to setup screen
        composeTestRule.onNodeWithTag("replay_restart_button")
            .performScrollTo()
            .performClick()
        composeTestRule.onNodeWithTag("replay_start_button").performScrollTo().assertIsDisplayed()
    }
}

