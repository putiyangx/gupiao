package com.example.data.remote

import com.example.domain.model.KlineBar
import com.example.domain.premarket.IndustryCatalogItem
import com.example.domain.premarket.ParsedBriefingEvent
import com.example.domain.premarket.PremarketParsers
import com.example.domain.premarket.TreasuryYieldPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

interface PremarketDataSource {
    suspend fun fetchEastmoneyIndustryCatalog(): List<IndustryCatalogItem>
    suspend fun fetchDirectDailyKline(secid: String, count: Int = 20): List<KlineBar>
    suspend fun fetchStockForwardDailyKline(symbol: String, count: Int = 24): List<KlineBar>
    suspend fun fetchTreasuryYieldCurve(year: Int, month: Int): List<TreasuryYieldPoint>
    suspend fun fetchNvidiaExecutiveEvents(): List<ParsedBriefingEvent>
    suspend fun fetchBisComputingEvents(): List<ParsedBriefingEvent>
    suspend fun fetchFedFomcEvents(): List<ParsedBriefingEvent>
    suspend fun fetchEiaEnergyEvents(): List<ParsedBriefingEvent>
}

class PremarketRemoteClient(
    private val marketApi: AShareMarketApi = AShareMarketApi(),
    private val httpClient: OkHttpClient = defaultHttpClient(),
) : PremarketDataSource {

    override suspend fun fetchEastmoneyIndustryCatalog(): List<IndustryCatalogItem> = withContext(Dispatchers.IO) {
        val collected = linkedMapOf<String, IndustryCatalogItem>()
        var page = 1
        var totalExpected = Int.MAX_VALUE
        val pageSize = 100
        while (page <= 20 && collected.size < totalExpected) {
            val url = "https://push2.eastmoney.com/api/qt/clist/get" +
                "?pn=$page&pz=$pageSize&po=1&np=1&ut=bd1d9ddb04089700cf9c27f6f7426281" +
                "&fltt=2&invt=2&fid=f3&fs=m:90+t:2+f:!152&fields=f12,f14"
            val body = executeGetText(url, referer = "https://quote.eastmoney.com/")
            val parsed = PremarketParsers.parseEastmoneyIndustryCatalogPage(body)
            if (parsed.totalCount > 0) {
                totalExpected = parsed.totalCount
            }
            if (parsed.items.isEmpty()) break
            val sizeBefore = collected.size
            parsed.items.forEach { item -> collected[item.bkCode] = item }
            if (collected.size == sizeBefore || parsed.items.size < pageSize) break
            page++
        }
        if (collected.isEmpty()) {
            throw IllegalStateException("东方财富行业目录返回为空")
        }
        collected.values.sortedBy { it.name }
    }

    override suspend fun fetchDirectDailyKline(secid: String, count: Int): List<KlineBar> =
        marketApi.fetchEastmoneyDailyKlineBySecid(secid = secid, count = count)

    override suspend fun fetchStockForwardDailyKline(symbol: String, count: Int): List<KlineBar> =
        marketApi.fetchReplayForwardDailyKline(symbol = symbol, count = count).bars

    override suspend fun fetchTreasuryYieldCurve(year: Int, month: Int): List<TreasuryYieldPoint> =
        withContext(Dispatchers.IO) {
            val ym = String.format(java.util.Locale.US, "%04d%02d", year, month)
            val url = "https://home.treasury.gov/resource-center/data-chart-center/interest-rates/pages/xml" +
                "?data=daily_treasury_yield_curve&field_tdr_date_value_month=$ym"
            val xml = executeGetText(url)
            PremarketParsers.parseTreasuryYieldXml(xml)
        }

    override suspend fun fetchNvidiaExecutiveEvents(): List<ParsedBriefingEvent> =
        withContext(Dispatchers.IO) {
            val xml = executeGetText("https://nvidianews.nvidia.com/rss.xml")
            PremarketParsers.parseNvidiaNewsroomRss(xml)
        }

    override suspend fun fetchBisComputingEvents(): List<ParsedBriefingEvent> =
        withContext(Dispatchers.IO) {
            val url = "https://www.federalregister.gov/api/v1/documents.json" +
                "?conditions%5Bagencies%5D%5B%5D=industry-and-security-bureau" +
                "&conditions%5Bterm%5D=advanced+computing&per_page=20&order=newest"
            val json = executeGetText(url)
            PremarketParsers.parseFederalRegisterBisJson(json)
        }

    override suspend fun fetchFedFomcEvents(): List<ParsedBriefingEvent> =
        withContext(Dispatchers.IO) {
            val xml = executeGetText("https://www.federalreserve.gov/feeds/press_monetary.xml")
            PremarketParsers.parseFedMonetaryRss(xml)
        }

    override suspend fun fetchEiaEnergyEvents(): List<ParsedBriefingEvent> =
        withContext(Dispatchers.IO) {
            val xml = executeGetText("https://www.eia.gov/rss/todayinenergy.xml")
            PremarketParsers.parseEiaTodayInEnergyRss(xml)
        }

    private fun executeGetText(url: String, referer: String? = null): String {
        val builder = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
        if (!referer.isNullOrBlank()) {
            builder.header("Referer", referer)
        }
        httpClient.newCall(builder.build()).execute().use { response ->
            if (!response.isSuccessful) {
                throw IllegalStateException("HTTP ${response.code}: $url")
            }
            val body = response.body?.string().orEmpty()
            if (body.isBlank()) {
                throw IllegalStateException("空响应: $url")
            }
            return body
        }
    }

    companion object {
        private const val USER_AGENT =
            "AShareSmartTerminal/1.0 (Android; PersonalRiskBriefing)"

        fun defaultHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(12, TimeUnit.SECONDS)
            .callTimeout(15, TimeUnit.SECONDS)
            .build()
    }
}
