package com.example

import com.example.domain.indicators.TechnicalIndicatorCalculator
import com.example.domain.model.AShareMarket
import com.example.domain.model.AShareSessionStatus
import com.example.domain.model.AShareTradingSessionHelper
import com.example.domain.model.KlineBar
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

class ExampleUnitTest {

    @Test
    fun aShareMarketCodeConversion_isAccurate() {
        assertEquals(AShareMarket.SH, AShareMarket.fromCode("600519"))
        assertEquals(AShareMarket.SZ, AShareMarket.fromCode("300750"))
        assertEquals(AShareMarket.BJ, AShareMarket.fromCode("832982"))
        assertEquals("sh600519", AShareMarket.toSymbol("600519"))
        assertEquals("1.600519", AShareMarket.toEastmoneySecid("sh600519"))
        assertEquals("0.300750", AShareMarket.toEastmoneySecid("300750"))
        assertTrue(AShareMarket.isValidAShareCode("600519"))
        assertTrue(AShareMarket.isValidAShareCode("688981"))
        assertTrue(AShareMarket.isValidAShareCode("300750"))
        assertFalse(AShareMarket.isValidAShareCode("AAPL"))
    }

    @Test
    fun technicalIndicators_calculateMaRsiMacdAndPerBarMacdCorrectly() {
        val bars = (1..35).map { idx ->
            val close = 100.0 + idx * 1.2
            KlineBar(
                date = "2026-10-${idx.toString().padStart(2, '0')}",
                open = close - 0.5,
                close = close,
                high = close + 1.0,
                low = close - 1.0,
                volume = 10_000.0 + idx * 100.0,
                turnover = 1_000_000.0,
                changePct = 1.0
            )
        }
        val enriched = TechnicalIndicatorCalculator.enrichWithMovingAverages(bars)
        val indicators = TechnicalIndicatorCalculator.calculateIndicators(enriched)

        assertNotNull(indicators.ma5)
        assertNotNull(indicators.ma10)
        assertNotNull(indicators.ma20)
        assertNotNull(indicators.rsi14)
        assertNotNull(indicators.macdDif)
        assertNotNull(enriched.last().macdDif)
        assertNotNull(enriched.last().macdDea)
        assertNotNull(enriched.last().macdHist)
        assertEquals(indicators.macdDif!!, enriched.last().macdDif!!, 1e-6)
        assertTrue(indicators.ma5!! > indicators.ma20!!)
        assertTrue(indicators.rsi14!! > 70.0)
    }

    @Test
    fun aShareTradingSessionHelper_detectsTradingLunchClosedAccurately() {
        val tz = TimeZone.getTimeZone("Asia/Shanghai")
        fun shanghaiMillis(dayOfMonth: Int, hour: Int, minute: Int): Long {
            // November 2026: Nov 16 is Monday, Nov 21 is Saturday
            return Calendar.getInstance(tz).apply {
                set(2026, Calendar.NOVEMBER, dayOfMonth, hour, minute, 0)
                set(Calendar.MILLISECOND, 0)
            }.timeInMillis
        }

        assertEquals(AShareSessionStatus.TRADING, AShareTradingSessionHelper.getSessionStatus(shanghaiMillis(16, 10, 0)))
        assertEquals(AShareSessionStatus.LUNCH_BREAK, AShareTradingSessionHelper.getSessionStatus(shanghaiMillis(16, 12, 0)))
        assertEquals(AShareSessionStatus.TRADING, AShareTradingSessionHelper.getSessionStatus(shanghaiMillis(16, 14, 30)))
        assertEquals(AShareSessionStatus.CLOSED, AShareTradingSessionHelper.getSessionStatus(shanghaiMillis(16, 16, 0)))
        assertEquals(AShareSessionStatus.CLOSED, AShareTradingSessionHelper.getSessionStatus(shanghaiMillis(21, 10, 0)))
    }
}
