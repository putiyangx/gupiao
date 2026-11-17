package com.example

import com.example.domain.model.KlineBar
import com.example.domain.premarket.BriefingEventSource
import com.example.domain.premarket.DataFreshnessStatus
import com.example.domain.premarket.HoldingBriefingConfig
import com.example.domain.premarket.MacroTheme
import com.example.domain.premarket.OverseasSeriesId
import com.example.domain.premarket.ParsedBriefingEvent
import com.example.domain.premarket.PremarketCutoffAndAlignment
import com.example.domain.premarket.PremarketParsers
import com.example.domain.premarket.TreasuryYieldPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Calendar
import java.util.TimeZone

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PremarketDomainTest {

    private fun epochAt(
        zoneId: String,
        year: Int,
        month: Int, // 1..12
        day: Int,
        hour: Int,
        minute: Int,
    ): Long {
        val cal = Calendar.getInstance(TimeZone.getTimeZone(zoneId)).apply {
            clear()
            set(Calendar.YEAR, year)
            set(Calendar.MONTH, month - 1)
            set(Calendar.DAY_OF_MONTH, day)
            set(Calendar.HOUR_OF_DAY, hour)
            set(Calendar.MINUTE, minute)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        return cal.timeInMillis
    }

    private fun bar(date: String, close: Double, open: Double = close): KlineBar =
        KlineBar(
            date = date,
            open = open,
            close = close,
            high = maxOf(open, close),
            low = minOf(open, close),
            volume = 1000.0,
            turnover = 10000.0,
            changePct = 0.0
        )

    @Test
    fun parseEastmoneyIndustryCatalogAndKlinesFixtures() {
        val catalogJson = """
            {
              "rc": 0,
              "data": {
                "total": 3,
                "diff": [
                  {"f12": "BK0475", "f14": "半导体"},
                  {"f12": "BK0464", "f14": "石油行业"},
                  {"f12": "", "f14": "无效项"}
                ]
              }
            }
        """.trimIndent()
        val page = PremarketParsers.parseEastmoneyIndustryCatalogPage(catalogJson)
        assertEquals(3, page.totalCount)
        assertEquals(2, page.items.size)
        assertEquals("BK0475", page.items[0].bkCode)
        assertEquals("半导体", page.items[0].name)

        val klineJson = """
            {
              "data": {
                "code": "NDX",
                "name": "纳斯达克",
                "klines": [
                  "2026-11-13,19000.0,19100.0,19150.0,18950.0,1000,10000,1.0,0.5",
                  "2026-11-16,19110.0,19291.0,19310.0,19080.0,1100,11000,1.2,1.0"
                ]
              }
            }
        """.trimIndent()
        val bars = PremarketParsers.parseEastmoneyKlineBars(klineJson)
        assertEquals(2, bars.size)
        assertEquals("2026-11-16", bars[1].date)
        assertEquals(19291.0, bars[1].close, 0.001)
    }

    @Test
    fun parseTreasuryXmlFixtureAndRejectsExternalEntities() {
        val treasuryXml = """
            <?xml version="1.0" encoding="utf-8"?>
            <feed xmlns="http://www.w3.org/2005/Atom"
                  xmlns:m="http://schemas.microsoft.com/ado/2007/08/dataservices/metadata"
                  xmlns:d="http://schemas.microsoft.com/ado/2007/08/dataservices">
              <entry>
                <content type="application/xml">
                  <m:properties>
                    <d:NEW_DATE m:type="Edm.DateTime">2026-11-13T00:00:00</d:NEW_DATE>
                    <d:BC_10YEAR m:type="Edm.Double">4.12</d:BC_10YEAR>
                  </m:properties>
                </content>
              </entry>
              <entry>
                <content type="application/xml">
                  <m:properties>
                    <d:NEW_DATE m:type="Edm.DateTime">2026-11-14T00:00:00</d:NEW_DATE>
                    <d:BC_10YEAR m:null="true" />
                  </m:properties>
                </content>
              </entry>
              <entry>
                <content type="application/xml">
                  <m:properties>
                    <d:NEW_DATE m:type="Edm.DateTime">2026-11-16T00:00:00</d:NEW_DATE>
                    <d:BC_10YEAR m:type="Edm.Double">4.22</d:BC_10YEAR>
                  </m:properties>
                </content>
              </entry>
            </feed>
        """.trimIndent()

        val pts = PremarketParsers.parseTreasuryYieldXml(treasuryXml)
        assertEquals(2, pts.size)
        assertEquals("2026-11-13", pts[0].date)
        assertEquals(4.12, pts[0].yieldPct, 0.0001)
        assertEquals("2026-11-16", pts[1].date)
        assertEquals(4.22, pts[1].yieldPct, 0.0001)

        val now = epochAt("America/New_York", 2026, 11, 16, 18, 0)
        val obs = PremarketCutoffAndAlignment.evaluateTreasuryYieldChange(pts, nowMillis = now)
        assertEquals(10, obs.changeBps)
        assertEquals("2026-11-16", obs.observationDate)
        assertEquals("2026-11-13", obs.prevObservationDate)
        assertEquals(DataFreshnessStatus.FRESH, obs.freshnessStatus)

        val xxeXml = """
            <?xml version="1.0"?>
            <!DOCTYPE foo [ <!ENTITY xxe SYSTEM "file:///etc/passwd"> ]>
            <rss><channel><item><title>&xxe;</title></item></channel></rss>
        """.trimIndent()
        var threw = false
        try {
            PremarketParsers.parseNvidiaNewsroomRss(xxeXml)
        } catch (_: Exception) {
            threw = true
        }
        assertTrue("External entity DOCTYPE XML must be rejected", threw)
    }

    @Test
    fun xmlParsersSupportAndroidFactoryThrowingOnSetXIncludeAwareFalse_andStillRejectDoctype() {
        val androidLikeFactoryProvider: () -> javax.xml.parsers.DocumentBuilderFactory = {
            val delegate = javax.xml.parsers.DocumentBuilderFactory.newInstance()
            object : javax.xml.parsers.DocumentBuilderFactory() {
                override fun newDocumentBuilder(): javax.xml.parsers.DocumentBuilder =
                    delegate.newDocumentBuilder()

                override fun setAttribute(name: String?, value: Any?) {
                    delegate.setAttribute(name, value)
                }

                override fun getAttribute(name: String?): Any = delegate.getAttribute(name)

                override fun setFeature(name: String?, value: Boolean) {
                    delegate.setFeature(name, value)
                }

                override fun getFeature(name: String?): Boolean = delegate.getFeature(name)

                override fun setNamespaceAware(awareness: Boolean) {
                    delegate.isNamespaceAware = awareness
                }

                override fun isNamespaceAware(): Boolean = delegate.isNamespaceAware

                override fun setXIncludeAware(state: Boolean) {
                    throw UnsupportedOperationException(
                        "This parser does not support specification \"null\" version \"null\""
                    )
                }

                override fun isXIncludeAware(): Boolean = false

                override fun setExpandEntityReferences(expandEntityRef: Boolean) {
                    throw UnsupportedOperationException("not supported")
                }

                override fun isExpandEntityReferences(): Boolean = false
            }
        }

        val treasuryXml = """
            <?xml version="1.0" encoding="utf-8"?>
            <feed xmlns="http://www.w3.org/2005/Atom"
                  xmlns:m="http://schemas.microsoft.com/ado/2007/08/dataservices/metadata"
                  xmlns:d="http://schemas.microsoft.com/ado/2007/08/dataservices">
              <entry>
                <content type="application/xml">
                  <m:properties>
                    <d:NEW_DATE m:type="Edm.DateTime">2026-11-16T00:00:00</d:NEW_DATE>
                    <d:BC_10YEAR m:type="Edm.Double">4.25</d:BC_10YEAR>
                  </m:properties>
                </content>
              </entry>
            </feed>
        """.trimIndent()
        val pts = PremarketParsers.parseTreasuryYieldXml(treasuryXml, androidLikeFactoryProvider)
        assertEquals(1, pts.size)
        assertEquals(4.25, pts[0].yieldPct, 0.0001)

        val nvidiaRss = """
            <rss version="2.0"><channel><item>
              <guid>nv-xinc</guid>
              <title>NVIDIA Appoints New Chief Operating Officer</title>
              <link>https://nvidianews.nvidia.com/news/coo</link>
              <pubDate>Mon, 16 Nov 2026 14:00:00 GMT</pubDate>
            </item></channel></rss>
        """.trimIndent()
        val nv = PremarketParsers.parseNvidiaNewsroomRss(nvidiaRss, androidLikeFactoryProvider)
        assertEquals(1, nv.size)

        val fedRss = """
            <rss version="2.0"><channel><item>
              <guid>fed-xinc</guid>
              <title>Federal Reserve issues FOMC statement</title>
              <link>https://www.federalreserve.gov/newsevents/pressreleases/monetary20261116a.htm</link>
              <pubDate>Mon, 16 Nov 2026 19:00:00 GMT</pubDate>
            </item></channel></rss>
        """.trimIndent()
        val fed = PremarketParsers.parseFedMonetaryRss(fedRss, androidLikeFactoryProvider)
        assertEquals(1, fed.size)

        val eiaRss = """
            <rss version="2.0"><channel><item>
              <guid>eia-xinc</guid>
              <title>Brent crude oil supply and Strait of Hormuz flows</title>
              <link>https://www.eia.gov/todayinenergy/detail.php?id=99111</link>
              <pubDate>Mon, 16 Nov 2026 13:00:00 GMT</pubDate>
            </item></channel></rss>
        """.trimIndent()
        val eia = PremarketParsers.parseEiaTodayInEnergyRss(eiaRss, androidLikeFactoryProvider)
        assertEquals(1, eia.size)

        val maliciousXml = """
            <?xml version="1.0"?>
            <!DOCTYPE foo [ <!ENTITY xxe SYSTEM "file:///etc/passwd"> ]>
            <rss><channel><item><title>NVIDIA Appoints &xxe;</title></item></channel></rss>
        """.trimIndent()
        var rejected = false
        try {
            PremarketParsers.parseNvidiaNewsroomRss(maliciousXml, androidLikeFactoryProvider)
        } catch (_: SecurityException) {
            rejected = true
        }
        assertTrue("DOCTYPE/ENTITY XML must still throw SecurityException", rejected)
    }

    @Test
    fun parseEventFeedsFixtures_applyStrictSourceRulesAndFilters() {
        val nvidiaRss = """
            <rss version="2.0">
              <channel>
                <item>
                  <guid>nv-1</guid>
                  <title>NVIDIA Appoints New Chief Financial Officer</title>
                  <link>https://nvidianews.nvidia.com/news/new-cfo?utm_source=rss</link>
                  <pubDate>Mon, 16 Nov 2026 14:00:00 GMT</pubDate>
                  <description>Executive leadership transition announcement.</description>
                </item>
                <item>
                  <guid>nv-2</guid>
                  <title>NVIDIA Unveils New Gaming Laptop GPU Drivers</title>
                  <link>https://nvidianews.nvidia.com/news/gaming-driver</link>
                  <pubDate>Mon, 16 Nov 2026 12:00:00 GMT</pubDate>
                  <description>Game ready driver update.</description>
                </item>
              </channel>
            </rss>
        """.trimIndent()
        val nvEvents = PremarketParsers.parseNvidiaNewsroomRss(nvidiaRss)
        assertEquals(1, nvEvents.size)
        assertEquals("NVIDIA Appoints New Chief Financial Officer", nvEvents[0].title)
        assertEquals("https://nvidianews.nvidia.com/news/new-cfo", nvEvents[0].canonicalUrl)
        assertTrue(MacroTheme.CHIP_COMPUTE in nvEvents[0].themes)

        val bisJson = """
            {
              "results": [
                {
                  "document_number": "2026-24101",
                  "type": "Rule",
                  "title": "Export Controls on Advanced Computing Semiconductors",
                  "publication_date": "2026-11-16",
                  "html_url": "https://www.federalregister.gov/d/2026-24101"
                },
                {
                  "document_number": "2026-24102",
                  "type": "Notice",
                  "title": "",
                  "publication_date": "2026-11-16",
                  "html_url": "https://www.federalregister.gov/d/2026-24102"
                },
                {
                  "document_number": "2026-24103",
                  "type": "Rule",
                  "title": "Missing Url Rule",
                  "publication_date": "2026-11-16",
                  "html_url": ""
                }
              ]
            }
        """.trimIndent()
        val bisEvents = PremarketParsers.parseFederalRegisterBisJson(bisJson)
        assertEquals(1, bisEvents.size)
        assertEquals("2026-11-16", bisEvents[0].publishedDate)
        assertTrue(bisEvents[0].docTypeLabel?.contains("published") == true)
        assertTrue(bisEvents[0].docTypeLabel?.contains("Rule") == true)

        val fedRss = """
            <rss version="2.0">
              <channel>
                <item>
                  <guid>fed-1</guid>
                  <title>Federal Reserve issues FOMC statement</title>
                  <link>https://www.federalreserve.gov/newsevents/pressreleases/monetary20261115a.htm</link>
                  <pubDate>Sun, 15 Nov 2026 19:00:00 GMT</pubDate>
                </item>
                <item>
                  <guid>fed-2</guid>
                  <title>Minutes of Board Discount Rate Meetings</title>
                  <link>https://www.federalreserve.gov/newsevents/pressreleases/monetary20261110a.htm</link>
                  <pubDate>Tue, 10 Nov 2026 19:00:00 GMT</pubDate>
                </item>
              </channel>
            </rss>
        """.trimIndent()
        val fedEvents = PremarketParsers.parseFedMonetaryRss(fedRss)
        assertEquals(1, fedEvents.size)
        assertEquals("FOMC 声明", fedEvents[0].source.categoryLabel)
        assertEquals("Federal Reserve issues FOMC statement", fedEvents[0].title)
        assertTrue(MacroTheme.US_RATES in fedEvents[0].themes)

        val eiaRss = """
            <rss version="2.0">
              <channel>
                <item>
                  <guid>eia-1</guid>
                  <title>Crude oil transit volumes through the Strait of Hormuz shifted in October</title>
                  <link>https://www.eia.gov/todayinenergy/detail.php?id=99001</link>
                  <pubDate>Mon, 16 Nov 2026 13:00:00 GMT</pubDate>
                </item>
                <item>
                  <guid>eia-2</guid>
                  <title>U.S. residential solar capacity grew in Q3</title>
                  <link>https://www.eia.gov/todayinenergy/detail.php?id=99002</link>
                  <pubDate>Mon, 16 Nov 2026 10:00:00 GMT</pubDate>
                </item>
              </channel>
            </rss>
        """.trimIndent()
        val eiaEvents = PremarketParsers.parseEiaTodayInEnergyRss(eiaRss)
        assertEquals(1, eiaEvents.size)
        assertEquals("能源研究资讯", eiaEvents[0].source.categoryLabel)
        assertTrue(MacroTheme.CRUDE_SUPPLY in eiaEvents[0].themes)
    }

    @Test
    fun aShareCutoff1615_andSameCalendarSixDayAlignmentWithMissingSuspension() {
        val bars = listOf(
            bar("2026-11-09", 10.0),
            bar("2026-11-10", 10.2),
            bar("2026-11-11", 10.4),
            bar("2026-11-12", 10.5),
            bar("2026-11-13", 10.8),
            bar("2026-11-16", 11.0),
            bar("2026-11-17", 11.5)
        )
        val before1615 = epochAt("Asia/Shanghai", 2026, 11, 17, 16, 14)
        val after1615 = epochAt("Asia/Shanghai", 2026, 11, 17, 16, 15)

        val filteredBefore = PremarketCutoffAndAlignment.filterCompletedAShareBars(bars, before1615)
        assertEquals("2026-11-16", filteredBefore.last().date)

        val filteredAfter = PremarketCutoffAndAlignment.filterCompletedAShareBars(bars, after1615)
        assertEquals("2026-11-17", filteredAfter.last().date)

        // Benchmark last 6 completed dates: Nov 9..Nov 16 (5-day return = 11.0/10.0 - 1 = +10.0%)
        val bench = filteredBefore
        val stock = listOf(
            bar("2026-11-09", 20.0),
            bar("2026-11-10", 20.4),
            bar("2026-11-11", 20.8),
            bar("2026-11-12", 21.0),
            bar("2026-11-13", 21.6),
            bar("2026-11-16", 22.0) // +10.00%
        )
        val industry = listOf(
            bar("2026-11-09", 100.0),
            bar("2026-11-10", 101.0),
            bar("2026-11-11", 102.0),
            bar("2026-11-12", 103.0),
            bar("2026-11-13", 103.5),
            bar("2026-11-16", 104.0) // +4.00%
        )

        val aligned = PremarketCutoffAndAlignment.alignStockAndIndustry5Day(
            benchmarkCompletedBars = bench,
            stockCompletedBars = stock,
            hasPrimaryIndustry = true,
            industryCompletedBars = industry
        )
        assertEquals("2026-11-09", aligned.windowStartDate)
        assertEquals("2026-11-16", aligned.windowEndDate)
        assertEquals(10.0, aligned.stockReturnPct!!, 0.001)
        assertEquals(4.0, aligned.industryReturnPct!!, 0.001)
        assertEquals(6.0, aligned.excessPctPoints!!, 0.001)

        // Stock suspended on 2026-11-12 (missing 1 date inside window) -> must return missing, NO date shifting
        val suspendedStock = stock.filterNot { it.date == "2026-11-12" } + bar("2026-11-06", 19.0)
        val suspendedAligned = PremarketCutoffAndAlignment.alignStockAndIndustry5Day(
            benchmarkCompletedBars = bench,
            stockCompletedBars = suspendedStock,
            hasPrimaryIndustry = true,
            industryCompletedBars = industry
        )
        assertNull(suspendedAligned.stockReturnPct)
        assertNull(suspendedAligned.excessPctPoints)
        assertNotNull(suspendedAligned.stockStatusReason)

        // No primary industry -> still displays aligned stock 5-day return
        val noIndustryAligned = PremarketCutoffAndAlignment.alignStockAndIndustry5Day(
            benchmarkCompletedBars = bench,
            stockCompletedBars = stock,
            hasPrimaryIndustry = false,
            industryCompletedBars = emptyList()
        )
        assertEquals(10.0, noIndustryAligned.stockReturnPct!!, 0.001)
        assertNull(noIndustryAligned.industryReturnPct)
        assertNull(noIndustryAligned.excessPctPoints)
    }

    @Test
    fun overseasUsEquityDstHolidayAndBrentDateChecks() {
        // Test America/New_York EDT/EST transition & incomplete intraday bar exclusion
        val usBars = listOf(
            bar("2026-11-12", 140.0),
            bar("2026-11-13", 145.0),
            bar("2026-11-16", 147.9) // ongoing if before 16:15 ET on 2026-11-16
        )
        val nyMorning = epochAt("America/New_York", 2026, 11, 16, 10, 30)
        val obsMorning = PremarketCutoffAndAlignment.evaluateOverseasTwoDayChange(
            seriesId = OverseasSeriesId.NVDA,
            rawBars = usBars,
            nowMillis = nyMorning
        )
        assertEquals("2026-11-13", obsMorning.observationDate)
        assertEquals("2026-11-12", obsMorning.prevObservationDate)
        assertEquals(DataFreshnessStatus.FRESH, obsMorning.freshnessStatus)

        // Stale old data (> 6 calendar days old, e.g., holiday or frozen feed) must mark STALE_OLD_DATE, not FRESH
        val tenDaysLater = epochAt("America/New_York", 2026, 11, 26, 10, 0)
        val obsStale = PremarketCutoffAndAlignment.evaluateOverseasTwoDayChange(
            seriesId = OverseasSeriesId.NASDAQ_COMPOSITE,
            rawBars = usBars,
            nowMillis = tenDaysLater
        )
        assertEquals("纳斯达克综合指数", obsStale.displayName)
        assertEquals(DataFreshnessStatus.STALE_OLD_DATE, obsStale.freshnessStatus)

        // Brent continuous with invalid/blank dates must become UNAVAILABLE
        val badBrentBars = listOf(
            bar("", 72.0),
            bar("0000-00-00", 73.0)
        )
        val badBrent = PremarketCutoffAndAlignment.evaluateOverseasTwoDayChange(
            seriesId = OverseasSeriesId.BRENT_CONTINUOUS,
            rawBars = badBrentBars,
            nowMillis = nyMorning
        )
        assertEquals(DataFreshnessStatus.UNAVAILABLE, badBrent.freshnessStatus)
        assertNull(badBrent.latestClose)
        assertTrue(badBrent.displayName.contains("连续合约"))
    }

    @Test
    fun beijingBriefingWindowAndEventMatchingAcrossThemes() {
        // Tuesday 07:30 CST -> true; 09:30 CST -> false; Saturday 08:00 CST -> false
        assertTrue(PremarketCutoffAndAlignment.isBeijingBriefingWindow(epochAt("Asia/Shanghai", 2026, 11, 17, 7, 30)))
        assertTrue(PremarketCutoffAndAlignment.isBeijingBriefingWindow(epochAt("Asia/Shanghai", 2026, 11, 17, 9, 29)))
        assertFalse(PremarketCutoffAndAlignment.isBeijingBriefingWindow(epochAt("Asia/Shanghai", 2026, 11, 17, 7, 29)))
        assertFalse(PremarketCutoffAndAlignment.isBeijingBriefingWindow(epochAt("Asia/Shanghai", 2026, 11, 17, 9, 30)))
        assertFalse(PremarketCutoffAndAlignment.isBeijingBriefingWindow(epochAt("Asia/Shanghai", 2026, 11, 14, 8, 0)))

        // Distinct labels for CRUDE_SUPPLY and FUEL_COST both linking Brent
        val brentObs = PremarketCutoffAndAlignment.evaluateOverseasTwoDayChange(
            seriesId = OverseasSeriesId.BRENT_CONTINUOUS,
            rawBars = listOf(bar("2026-11-12", 70.0), bar("2026-11-13", 73.5)),
            nowMillis = epochAt("America/New_York", 2026, 11, 16, 10, 0)
        )
        val eiaCrudeEvent = ParsedBriefingEvent(
            dedupeKey = "eia:1",
            source = BriefingEventSource.EIA_RSS,
            title = "Brent crude supply note",
            publishedDate = "2026-11-16",
            publishedAtMillis = epochAt("Asia/Shanghai", 2026, 11, 16, 8, 0),
            publishedDisplay = "2026-11-16",
            docTypeLabel = null,
            canonicalUrl = "https://www.eia.gov/todayinenergy/detail.php?id=1",
            themes = setOf(MacroTheme.CRUDE_SUPPLY, MacroTheme.FUEL_COST)
        )
        val h1 = HoldingBriefingConfig("sh600938", "600938", "中国海油", 100, null, null, setOf(MacroTheme.CRUDE_SUPPLY))
        val h2 = HoldingBriefingConfig("sh601111", "601111", "中国国航", 200, null, null, setOf(MacroTheme.FUEL_COST))
        val hUnmatched = HoldingBriefingConfig("sh600519", "600519", "贵州茅台", 100, null, null, setOf(MacroTheme.US_RATES))

        val matched = PremarketCutoffAndAlignment.matchEventToBriefingItem(
            event = eiaCrudeEvent,
            deduplicatedHoldings = listOf(h1, h2, hUnmatched),
            overseasByKey = mapOf(OverseasSeriesId.BRENT_CONTINUOUS.key to brentObs),
            treasuryYield = PremarketCutoffAndAlignment.evaluateTreasuryYieldChange(emptyList())
        )
        assertNotNull(matched)
        assertEquals(2, matched!!.matchedHoldings.size)
        assertTrue(matched.relatedMarketRefs.any { it.theme == MacroTheme.CRUDE_SUPPLY && it.label.contains("原油供给") })
        assertTrue(matched.relatedMarketRefs.any { it.theme == MacroTheme.FUEL_COST && it.label.contains("燃油成本") })
    }
}
