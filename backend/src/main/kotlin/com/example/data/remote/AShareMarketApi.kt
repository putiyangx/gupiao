package com.example.data.remote

import com.example.domain.indicators.TechnicalIndicatorCalculator
import com.example.domain.model.AShareMarket
import com.example.domain.model.KlineBar
import com.example.domain.model.KlinePeriod
import com.example.domain.model.MinutePoint
import com.example.domain.model.ReplayKlineDataset
import com.example.domain.model.ScreenerPreset
import com.example.domain.model.StockNewsItem
import com.example.domain.model.StockQuote
import com.example.domain.model.StockSearchResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.URLEncoder
import java.nio.charset.Charset
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit
import java.util.logging.Logger

internal data class StrictDailyKlines(val name: String, val bars: List<KlineBar>)

class AShareMarketApi(private val reportUnavailable: Boolean = false) {

    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .callTimeout(15, TimeUnit.SECONDS)
        .build()

    private val gbkCharset: Charset = runCatching { Charset.forName("GBK") }.getOrDefault(Charsets.UTF_8)

    suspend fun fetchQuotes(
        symbols: List<String>, indexSymbols: Set<String> = emptySet(), allowSingleFallback: Boolean = true,
    ): Map<String, StockQuote> =
        withContext(Dispatchers.IO) {
            val distinct = symbols.map { AShareMarket.toSymbol(it) }.distinct()
            if (distinct.isEmpty()) return@withContext emptyMap()

            val result = mutableMapOf<String, StockQuote>()
            // 1. Primary batch fetch via Tencent Finance
            runCatching {
                val query = distinct.joinToString(",")
                val url = "https://qt.gtimg.cn/q=$query"
                val request = Request.Builder()
                    .url(url)
                    .header("Referer", "https://stockapp.finance.qq.com/")
                    .header("User-Agent", USER_AGENT)
                    .build()
                client.newCall(request).execute().use { response ->
                    if (response.isSuccessful) {
                        val bytes = response.body?.bytes() ?: ByteArray(0)
                        val body = String(bytes, gbkCharset)
                        parseTencentQuotes(body, indexSymbols).forEach { quote ->
                            result[quote.symbol] = quote
                        }
                    }
                }
            }.onFailure { e ->
                logger.warning("Tencent batch quote failed: ${e.message}")
            }

            // 2. Fallback per missing symbol via Eastmoney push2
            if (allowSingleFallback) {
                val missing = distinct.filterNot(result::containsKey)
                for (group in missing.chunked(4)) {
                    val fallback = coroutineScope {
                        group.map { sym ->
                            async {
                                runCatching { fetchEastmoneySingleQuote(sym, sym in indexSymbols) }
                                    .onFailure { logger.warning("Eastmoney fallback failed for $sym: ${it.message}") }
                                    .getOrNull()
                            }
                        }.awaitAll()
                    }
                    fallback.filterNotNull().forEach { result[it.symbol] = it }
                }
            }

            result
        }

    internal fun parseTencentQuotes(rawText: String, indexSymbols: Set<String>): List<StockQuote> {
        val list = mutableListOf<StockQuote>()
        val lines = rawText.split(";")
        for (line in lines) {
            val trimmed = line.trim()
            if (!trimmed.contains("=\"")) continue
            val prefixPart = trimmed.substringBefore("=\"").trim()
            val symbol = prefixPart.removePrefix("v_").lowercase()
            val payload = trimmed.substringAfter("=\"").removeSuffix("\"").trim()
            if (payload.isBlank()) continue
            val fields = payload.split("~")
            if (fields.size < 38) continue

            val name = fields.getOrNull(1)?.trim().orEmpty()
            val code = fields.getOrNull(2)?.trim().orEmpty()
            if (name.isBlank() || code.isBlank()) continue

            val price = fields.getOrNull(3)?.toDoubleOrNull() ?: 0.0
            val prevClose = fields.getOrNull(4)?.toDoubleOrNull() ?: 0.0
            val open = fields.getOrNull(5)?.toDoubleOrNull() ?: 0.0
            val volLots = fields.getOrNull(6)?.toDoubleOrNull()?.toLong() ?: 0L
            val bid1 = fields.getOrNull(9)?.toDoubleOrNull() ?: 0.0
            val bid1Vol = fields.getOrNull(10)?.toDoubleOrNull()?.toLong() ?: 0L
            val ask1 = fields.getOrNull(19)?.toDoubleOrNull() ?: 0.0
            val ask1Vol = fields.getOrNull(20)?.toDoubleOrNull()?.toLong() ?: 0L
            val rawTime = fields.getOrNull(30).orEmpty()
            val formattedTime = formatTencentTime(rawTime)
            val changeAmt = fields.getOrNull(31)?.toDoubleOrNull() ?: (price - prevClose)
            val changePct = fields.getOrNull(32)?.toDoubleOrNull()
                ?: if (prevClose > 0) ((price - prevClose) / prevClose * 100.0) else 0.0
            val high = fields.getOrNull(33)?.toDoubleOrNull() ?: price
            val low = fields.getOrNull(34)?.toDoubleOrNull() ?: price
            val turnoverWan = fields.getOrNull(37)?.toDoubleOrNull() ?: 0.0
            val turnoverRate = fields.getOrNull(38)?.toDoubleOrNull() ?: 0.0
            val peRatio = fields.getOrNull(39)?.toDoubleOrNull() ?: 0.0
            val amplitude = fields.getOrNull(43)?.toDoubleOrNull() ?: 0.0
            val floatCapYi = fields.getOrNull(44)?.toDoubleOrNull() ?: 0.0
            val totalCapYi = fields.getOrNull(45)?.toDoubleOrNull() ?: 0.0

            list.add(
                StockQuote(
                    symbol = symbol,
                    code = code,
                    name = name,
                    market = AShareMarket.fromCode(code),
                    price = if (price > 0) price else prevClose,
                    prevClose = prevClose,
                    open = open,
                    high = high,
                    low = low,
                    changeAmt = changeAmt,
                    changePct = changePct,
                    volumeLots = volLots,
                    turnoverWan = turnoverWan,
                    turnoverRate = turnoverRate,
                    peRatio = peRatio,
                    amplitude = amplitude,
                    totalMarketCapYi = totalCapYi,
                    floatMarketCapYi = floatCapYi,
                    bid1Price = bid1,
                    bid1VolumeLots = bid1Vol,
                    ask1Price = ask1,
                    ask1VolumeLots = ask1Vol,
                    timestampLabel = formattedTime,
                    isIndex = symbol in indexSymbols,
                    observedAtMillis = if (price > 0) parseTencentQuoteTime(rawTime) else null
                )
            )
        }
        return list
    }

    private fun fetchEastmoneySingleQuote(symbol: String, isIndex: Boolean): StockQuote? {
        val secid = AShareMarket.toEastmoneySecid(symbol)
        val url = "https://push2.eastmoney.com/api/qt/stock/get" +
            "?ut=fa5fd1943c7b386f172d6893dbfba10b&fltt=2&invt=2" +
            "&fields=f43,f44,f45,f46,f47,f48,f57,f58,f60,f116,f117,f162,f168,f169,f170,f171" +
            "&secid=$secid"
        val request = Request.Builder()
            .url(url)
            .header("Referer", "https://quote.eastmoney.com/")
            .header("User-Agent", USER_AGENT)
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return null
            val json = JSONObject(response.body?.string().orEmpty())
            val data = json.optJSONObject("data") ?: return null
            val code = data.optString("f57")
            val name = data.optString("f58")
            if (code.isBlank() || name.isBlank()) return null
            val prevClose = data.optDoubleOrZero("f60")
            val price = data.optDoubleOrZero("f43").let { if (it > 0) it else prevClose }
            return StockQuote(
                symbol = symbol,
                code = code,
                name = name,
                market = AShareMarket.fromCode(code),
                price = price,
                prevClose = prevClose,
                open = data.optDoubleOrZero("f46"),
                high = data.optDoubleOrZero("f44"),
                low = data.optDoubleOrZero("f45"),
                changeAmt = data.optDoubleOrZero("f169"),
                changePct = data.optDoubleOrZero("f170"),
                volumeLots = data.optDoubleOrZero("f47").toLong(),
                turnoverWan = data.optDoubleOrZero("f48") / 10_000.0,
                turnoverRate = data.optDoubleOrZero("f168"),
                peRatio = data.optDoubleOrZero("f162"),
                amplitude = data.optDoubleOrZero("f171"),
                totalMarketCapYi = data.optDoubleOrZero("f116") / 100_000_000.0,
                floatMarketCapYi = data.optDoubleOrZero("f117") / 100_000_000.0,
                bid1Price = price,
                bid1VolumeLots = 0L,
                ask1Price = price,
                ask1VolumeLots = 0L,
                timestampLabel = "最新",
                isIndex = isIndex
            )
        }
    }

    suspend fun fetchMinuteChart(symbol: String): List<MinutePoint> = withContext(Dispatchers.IO) {
        val sym = AShareMarket.toSymbol(symbol)
        val url = "https://web.ifzq.gtimg.cn/appstock/app/minute/query?code=$sym"
        val request = Request.Builder()
            .url(url)
            .header("Referer", "https://stockapp.finance.qq.com/")
            .header("User-Agent", USER_AGENT)
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return@withContext emptyList()
            val root = JSONObject(response.body?.string().orEmpty())
            val dataObj = root.optJSONObject("data")?.optJSONObject(sym) ?: return@withContext emptyList()
            val innerData = dataObj.optJSONObject("data") ?: return@withContext emptyList()
            val arr = innerData.optJSONArray("data") ?: return@withContext emptyList()
            val points = ArrayList<MinutePoint>(arr.length())
            var prevCumVol = 0L
            var sumWeighted = 0.0
            var sumVol = 0L
            for (i in 0 until arr.length()) {
                val item = arr.optString(i).trim()
                val parts = item.split(Regex("\\s+"))
                if (parts.size < 3) continue
                val rawTime = parts[0]
                val timeLabel = if (rawTime.length == 4) "${rawTime.substring(0, 2)}:${rawTime.substring(2, 4)}" else rawTime
                val price = parts[1].toDoubleOrNull() ?: continue
                val cumVol = parts[2].toDoubleOrNull()?.toLong() ?: prevCumVol
                val barVol = (cumVol - prevCumVol).coerceAtLeast(0L)
                prevCumVol = cumVol
                sumWeighted += price * (if (barVol > 0) barVol.toDouble() else 1.0)
                sumVol += if (barVol > 0) barVol else 1L
                val avgPrice = if (sumVol > 0) sumWeighted / sumVol.toDouble() else price
                points.add(MinutePoint(time = timeLabel, price = price, avgPrice = avgPrice, volume = barVol))
            }
            points
        }
    }

    suspend fun fetchKline(symbol: String, period: KlinePeriod, count: Int = 90): List<KlineBar> =
        withContext(Dispatchers.IO) {
            val sym = AShareMarket.toSymbol(symbol)
            val secid = AShareMarket.toEastmoneySecid(sym)
            val primaryBars = runCatching {
                val url = "https://push2his.eastmoney.com/api/qt/stock/kline/get" +
                    "?secid=$secid&ut=fa5fd1943c7b386f172d6893dbfba10b" +
                    "&fields1=f1,f2,f3,f4,f5,f6" +
                    "&fields2=f51,f52,f53,f54,f55,f56,f57,f58,f59,f60,f61" +
                    "&klt=${period.eastmoneyKlt}&fqt=1&lmt=$count&end=20500101"
                val request = Request.Builder()
                    .url(url)
                    .header("Referer", "https://quote.eastmoney.com/")
                    .header("User-Agent", USER_AGENT)
                    .build()
                client.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) return@runCatching emptyList()
                    val json = JSONObject(response.body?.string().orEmpty())
                    val arr = json.optJSONObject("data")?.optJSONArray("klines") ?: return@runCatching emptyList()
                    parseEastmoneyKlines(arr)
                }
            }.getOrDefault(emptyList())

            val bars = if (primaryBars.isNotEmpty()) {
                primaryBars
            } else {
                fetchTencentKlineFallback(sym, period, count, allowUnadjustedFallback = true)
            }
            TechnicalIndicatorCalculator.enrichWithMovingAverages(bars)
        }

    suspend fun fetchReplayForwardDailyKline(symbol: String, count: Int = 260): ReplayKlineDataset =
        withContext(Dispatchers.IO) {
            val sym = AShareMarket.toSymbol(symbol)
            val secid = AShareMarket.toEastmoneySecid(sym)

            val eastmoneyBars = runCatching {
                val url = "https://push2his.eastmoney.com/api/qt/stock/kline/get" +
                    "?secid=$secid&ut=fa5fd1943c7b386f172d6893dbfba10b" +
                    "&fields1=f1,f2,f3,f4,f5,f6" +
                    "&fields2=f51,f52,f53,f54,f55,f56,f57,f58,f59,f60,f61" +
                    "&klt=101&fqt=1&lmt=$count&end=20500101"
                val request = Request.Builder()
                    .url(url)
                    .header("Referer", "https://quote.eastmoney.com/")
                    .header("User-Agent", USER_AGENT)
                    .build()
                client.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) return@runCatching emptyList()
                    val json = JSONObject(response.body?.string().orEmpty())
                    val arr = json.optJSONObject("data")?.optJSONArray("klines") ?: return@runCatching emptyList()
                    parseEastmoneyKlines(arr)
                }
            }.getOrDefault(emptyList())

            if (eastmoneyBars.isNotEmpty()) {
                return@withContext ReplayKlineDataset(
                    bars = eastmoneyBars,
                    sourceLabel = "东方财富",
                    adjustmentLabel = "前复权"
                )
            }

            // Replay-dedicated fallback: strictly use Tencent qfqday (forward-adjusted) only, NEVER unadjusted "day"
            val tencentQfqBars = fetchTencentKlineFallback(
                symbol = sym,
                period = KlinePeriod.DAY,
                count = count,
                allowUnadjustedFallback = false
            )
            if (tencentQfqBars.isNotEmpty()) {
                return@withContext ReplayKlineDataset(
                    bars = tencentQfqBars,
                    sourceLabel = "腾讯财经",
                    adjustmentLabel = "前复权"
                )
            }

            throw IllegalStateException("未能获取前复权日K线数据（已过滤普通未复权后备数据），请稍后重试")
        }

    suspend fun fetchEastmoneyDailyKlineBySecid(secid: String, count: Int = 20): List<KlineBar> =
        withContext(Dispatchers.IO) {
            val url = "https://push2his.eastmoney.com/api/qt/stock/kline/get" +
                "?secid=$secid&ut=fa5fd1943c7b386f172d6893dbfba10b" +
                "&fields1=f1,f2,f3,f4,f5,f6" +
                "&fields2=f51,f52,f53,f54,f55,f56,f57,f58,f59,f60,f61" +
                "&klt=101&fqt=1&lmt=$count&end=20500101"
            val request = Request.Builder()
                .url(url)
                .header("Referer", "https://quote.eastmoney.com/")
                .header("User-Agent", USER_AGENT)
                .build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    throw IllegalStateException("东方财富日K接口请求失败 HTTP ${response.code} ($secid)")
                }
                val body = response.body?.string().orEmpty()
                if (body.isBlank()) {
                    throw IllegalStateException("东方财富日K返回空响应 ($secid)")
                }
                val json = JSONObject(body)
                val arr = json.optJSONObject("data")?.optJSONArray("klines")
                    ?: throw IllegalStateException("东方财富日K无 klines 字段 ($secid)")
                parseEastmoneyKlines(arr)
            }
        }

    internal suspend fun fetchStrictDailyKline(symbol: String, adjusted: Boolean, count: Int = 260): StrictDailyKlines =
        withContext(Dispatchers.IO) {
            val secid = AShareMarket.toEastmoneySecid(symbol)
            val fqt = if (adjusted) 1 else 0
            val url = "https://push2his.eastmoney.com/api/qt/stock/kline/get" +
                "?secid=$secid&ut=fa5fd1943c7b386f172d6893dbfba10b" +
                "&fields1=f1,f2,f3,f4,f5,f6&fields2=f51,f52,f53,f54,f55,f56,f57,f58,f59,f60,f61" +
                "&klt=101&fqt=$fqt&lmt=$count&end=20500101"
            val request = Request.Builder().url(url)
                .header("Referer", "https://quote.eastmoney.com/")
                .header("User-Agent", USER_AGENT)
                .build()
            val call = client.newCall(request)
            call.timeout().timeout(5, TimeUnit.SECONDS)
            call.execute().use { response ->
                check(response.isSuccessful) { "东方财富日K接口请求失败 HTTP ${response.code} ($secid)" }
                val data = JSONObject(response.body?.string().orEmpty()).getJSONObject("data")
                parseStrictEastmoneyDailyKlines(data, secid)
            }
        }

    private fun parseEastmoneyKlines(arr: JSONArray): List<KlineBar> {
        val list = ArrayList<KlineBar>(arr.length())
        for (i in 0 until arr.length()) {
            val parts = arr.optString(i).split(",")
            if (parts.size < 9) continue
            list.add(
                KlineBar(
                    date = parts[0],
                    open = parts[1].toDoubleOrNull() ?: continue,
                    close = parts[2].toDoubleOrNull() ?: continue,
                    high = parts[3].toDoubleOrNull() ?: continue,
                    low = parts[4].toDoubleOrNull() ?: continue,
                    volume = parts[5].toDoubleOrNull() ?: 0.0,
                    turnover = parts[6].toDoubleOrNull() ?: 0.0,
                    changePct = parts[8].toDoubleOrNull() ?: 0.0
                )
            )
        }
        return list
    }

    private fun fetchTencentKlineFallback(
        symbol: String,
        period: KlinePeriod,
        count: Int,
        allowUnadjustedFallback: Boolean = true,
    ): List<KlineBar> {
        return runCatching {
            val url = "https://proxy.finance.qq.com/ifzqgtimg/appstock/app/newfqkline/get" +
                "?param=$symbol,${period.tencentParam},,,$count,qfq"
            val request = Request.Builder()
                .url(url)
                .header("Referer", "https://stockapp.finance.qq.com/")
                .header("User-Agent", USER_AGENT)
                .build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return emptyList()
                val json = JSONObject(response.body?.string().orEmpty())
                val stockObj = json.optJSONObject("data")?.optJSONObject(symbol) ?: return emptyList()
                val key = when (period) {
                    KlinePeriod.WEEK -> "qfqweek"
                    KlinePeriod.MONTH -> "qfqmonth"
                    else -> "qfqday"
                }
                val arr = stockObj.optJSONArray(key)
                    ?: (if (allowUnadjustedFallback) stockObj.optJSONArray(period.tencentParam) else null)
                    ?: return emptyList()
                val bars = ArrayList<KlineBar>(arr.length())
                var prevClose = 0.0
                for (i in 0 until arr.length()) {
                    val row = arr.optJSONArray(i) ?: continue
                    if (row.length() < 6) continue
                    val date = row.optString(0)
                    val open = row.optString(1).toDoubleOrNull() ?: continue
                    val close = row.optString(2).toDoubleOrNull() ?: continue
                    val high = row.optString(3).toDoubleOrNull() ?: continue
                    val low = row.optString(4).toDoubleOrNull() ?: continue
                    val vol = row.optString(5).toDoubleOrNull() ?: 0.0
                    val changePct = if (prevClose > 0) ((close - prevClose) / prevClose * 100.0) else 0.0
                    prevClose = close
                    bars.add(
                        KlineBar(
                            date = date,
                            open = open,
                            close = close,
                            high = high,
                            low = low,
                            volume = vol,
                            turnover = 0.0,
                            changePct = changePct
                        )
                    )
                }
                bars
            }
        }.getOrDefault(emptyList())
    }

    suspend fun searchStocks(query: String): List<StockSearchResult> = withContext(Dispatchers.IO) {
        val trimmed = query.trim()
        if (trimmed.isBlank()) return@withContext emptyList()

        val results = mutableListOf<StockSearchResult>()
        val suggestion = runCatching {
            val encoded = URLEncoder.encode(trimmed, "UTF-8")
            val url = "https://searchapi.eastmoney.com/api/suggest/get?input=$encoded&type=14&count=20"
            val request = Request.Builder()
                .url(url)
                .header("Referer", "https://so.eastmoney.com/")
                .header("User-Agent", USER_AGENT)
                .build()
            client.newCall(request).execute().use { response ->
                if (reportUnavailable && !response.isSuccessful) throw IOException("证券搜索 HTTP ${response.code}")
                if (response.isSuccessful) {
                    val json = JSONObject(response.body?.string().orEmpty())
                    if (reportUnavailable && !json.has("QuotationCodeTable")) throw IOException("证券搜索响应无效")
                    val arr = json.optJSONObject("QuotationCodeTable")?.optJSONArray("Data") ?: JSONArray()
                    for (i in 0 until arr.length()) {
                        val obj = arr.optJSONObject(i) ?: continue
                        val code = obj.optString("Code").trim()
                        val name = obj.optString("Name").trim()
                        val mktNum = obj.optString("MktNum").trim()
                        val secType = obj.optString("SecurityTypeName").ifBlank { obj.optString("SecurityType") }
                        if (!AShareMarket.isValidAShareCode(code)) continue
                        if (mktNum != "0" && mktNum != "1") continue
                        val market = AShareMarket.fromCode(code)
                        val symbol = "${market.prefix}$code"
                        results.add(
                            StockSearchResult(
                                symbol = symbol,
                                code = code,
                                name = name,
                                market = market,
                                securityType = secType.ifBlank { market.label }
                            )
                        )
                    }
                }
            }
        }.onFailure { e ->
            logger.warning("Eastmoney search failed: ${e.message}")
        }

        // Exact 6-digit code fallback via quote lookup if search suggestion missed
        if (results.isEmpty() && AShareMarket.isValidAShareCode(trimmed)) {
            val sym = AShareMarket.toSymbol(trimmed)
            val quotes = fetchQuotes(listOf(sym))
            quotes[sym]?.let { q ->
                results.add(
                    StockSearchResult(
                        symbol = q.symbol,
                        code = q.code,
                        name = q.name,
                        market = q.market,
                        securityType = q.market.label
                    )
                )
            }
        }
        if (reportUnavailable && results.isEmpty()) suggestion.getOrThrow()
        results.distinctBy { it.symbol }
    }

    suspend fun fetchMarketRank(preset: ScreenerPreset, limit: Int = 20): List<StockQuote> =
        withContext(Dispatchers.IO) {
            val po = if (preset.desc) 1 else 0
            val url = "https://push2.eastmoney.com/api/qt/clist/get" +
                "?pn=1&pz=$limit&po=$po&np=1&ut=bd1d9ddb04089700cf9c27f6f7426281" +
                "&fltt=2&invt=2&fid=${preset.eastmoneySortField}" +
                "&fs=m:0+t:6,m:0+t:80,m:1+t:2,m:1+t:23" +
                "&fields=f12,f13,f14,f2,f3,f4,f5,f6,f8,f9,f15,f16,f17,f18,f20,f21"
            val request = Request.Builder()
                .url(url)
                .header("Referer", "https://quote.eastmoney.com/")
                .header("User-Agent", USER_AGENT)
                .build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@withContext emptyList()
                val json = JSONObject(response.body?.string().orEmpty())
                val diff = json.optJSONObject("data")?.optJSONArray("diff") ?: return@withContext emptyList()
                val quotes = ArrayList<StockQuote>(diff.length())
                for (i in 0 until diff.length()) {
                    val obj = diff.optJSONObject(i) ?: continue
                    val code = obj.optString("f12").trim()
                    val name = obj.optString("f14").trim()
                    val price = obj.optDoubleOrZero("f2")
                    if (code.isBlank() || name.isBlank() || price <= 0.0) continue
                    val market = AShareMarket.fromCode(code)
                    val symbol = "${market.prefix}$code"
                    val prevClose = obj.optDoubleOrZero("f18")
                    val high = obj.optDoubleOrZero("f15")
                    val low = obj.optDoubleOrZero("f16")
                    val amplitude = if (prevClose > 0 && high > 0 && low > 0) {
                        ((high - low) / prevClose) * 100.0
                    } else 0.0
                    quotes.add(
                        StockQuote(
                            symbol = symbol,
                            code = code,
                            name = name,
                            market = market,
                            price = price,
                            prevClose = prevClose,
                            open = obj.optDoubleOrZero("f17"),
                            high = high,
                            low = low,
                            changeAmt = obj.optDoubleOrZero("f4"),
                            changePct = obj.optDoubleOrZero("f3"),
                            volumeLots = obj.optDoubleOrZero("f5").toLong(),
                            turnoverWan = obj.optDoubleOrZero("f6") / 10_000.0,
                            turnoverRate = obj.optDoubleOrZero("f8"),
                            peRatio = obj.optDoubleOrZero("f9"),
                            amplitude = amplitude,
                            totalMarketCapYi = obj.optDoubleOrZero("f20") / 100_000_000.0,
                            floatMarketCapYi = obj.optDoubleOrZero("f21") / 100_000_000.0,
                            bid1Price = price,
                            bid1VolumeLots = 0L,
                            ask1Price = price,
                            ask1VolumeLots = 0L,
                            timestampLabel = "排行"
                        )
                    )
                }
                quotes
            }
        }

    suspend fun fetchStockNews(symbol: String, code: String, stockName: String): List<StockNewsItem> =
        withContext(Dispatchers.IO) {
            val items = mutableListOf<StockNewsItem>()
            var successfulSources = 0

            // 1. Official A-share listed company announcements (Eastmoney)
            runCatching {
                val url = "https://np-anotice-stock.eastmoney.com/api/security/ann" +
                    "?sr=-1&page_size=8&page_index=1&ann_type=A&client_source=web&stock_list=$code"
                val request = Request.Builder()
                    .url(url)
                    .header("Referer", "https://data.eastmoney.com/")
                    .header("User-Agent", USER_AGENT)
                    .build()
                client.newCall(request).execute().use { response ->
                    if (response.isSuccessful) {
                        val raw = stripJsonp(response.body?.string().orEmpty())
                        val json = JSONObject(raw)
                        if (reportUnavailable && json.optJSONObject("data") == null) throw IOException("公司公告响应无效")
                        successfulSources++
                        val list = json.optJSONObject("data")?.optJSONArray("list") ?: JSONArray()
                        for (i in 0 until list.length()) {
                            val obj = list.optJSONObject(i) ?: continue
                            val artCode = obj.optString("art_code")
                            val title = obj.optString("title").ifBlank { obj.optString("title_ch") }.trim()
                            val noticeDate = obj.optString("notice_date").take(16).replace("T", " ")
                            val columns = obj.optJSONArray("columns")
                            val colName = columns?.optJSONObject(0)?.optString("column_name").orEmpty()
                            if (title.isBlank()) continue
                            items.add(
                                StockNewsItem(
                                    id = "ann_${artCode.ifBlank { "${code}_$i" }}",
                                    title = title,
                                    source = if (colName.isNotBlank()) "公司公告 · $colName" else "沪深京公告",
                                    publishTime = noticeDate,
                                    url = if (artCode.isNotBlank()) {
                                        "https://data.eastmoney.com/notices/detail/$code/$artCode.html"
                                    } else {
                                        "https://data.eastmoney.com/notices/stock/$code.html"
                                    },
                                    summary = "交易所官方披露公告（$stockName $code）",
                                    category = "公告",
                                    symbol = symbol,
                                    stockCode = code,
                                    stockName = stockName
                                )
                            )
                        }
                    }
                }
            }.onFailure { e ->
                logger.warning("Eastmoney announcement fetch failed for $code: ${e.message}")
            }

            // 2. Financial news & notice search fallback/supplement
            if (stockName.isNotBlank()) {
                runCatching {
                    val encoded = URLEncoder.encode(stockName, "UTF-8")
                    val url = "https://searchapi.eastmoney.com/business/Web/GetSearchList" +
                        "?type=401&pageindex=1&pagesize=6&keyword=$encoded&name=normal"
                    val request = Request.Builder()
                        .url(url)
                        .header("Referer", "https://so.eastmoney.com/")
                        .header("User-Agent", USER_AGENT)
                        .build()
                    client.newCall(request).execute().use { response ->
                        if (response.isSuccessful) {
                            val json = JSONObject(response.body?.string().orEmpty())
                            if (reportUnavailable && !json.has("Data")) throw IOException("财经资讯响应无效")
                            successfulSources++
                            val arr = json.optJSONArray("Data") ?: JSONArray()
                            for (i in 0 until arr.length()) {
                                val obj = arr.optJSONObject(i) ?: continue
                                val rawTitle = obj.optString("NoticeTitle").ifBlank { obj.optString("Title") }
                                val title = cleanHtmlTags(rawTitle)
                                val date = obj.optString("NoticeDate").take(16).replace("T", " ")
                                val link = obj.optString("Url").ifBlank {
                                    "https://so.eastmoney.com/news/s?keyword=$encoded"
                                }
                                val content = cleanHtmlTags(obj.optString("NoticeContent"))
                                    .ifBlank { "来自东方财富财经资讯检索" }
                                    .take(120)
                                if (title.isBlank() || items.any { it.title == title }) continue
                                items.add(
                                    StockNewsItem(
                                        id = "news_${code}_${i}_${title.hashCode()}",
                                        title = title,
                                        source = "东方财富资讯",
                                        publishTime = date,
                                        url = link,
                                        summary = content,
                                        category = "资讯",
                                        symbol = symbol,
                                        stockCode = code,
                                        stockName = stockName
                                    )
                                )
                            }
                        }
                    }
                }.onFailure { e ->
                    logger.warning("Eastmoney news search failed for $stockName: ${e.message}")
                }
            }

            if (reportUnavailable && successfulSources == 0) throw IOException("新闻及公告来源不可用")
            items.sortedByDescending { it.publishTime }
        }

    private fun stripJsonp(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.startsWith("{") || trimmed.startsWith("[")) return trimmed
        val start = trimmed.indexOf('(')
        val end = trimmed.lastIndexOf(')')
        return if (start in 0 until end) trimmed.substring(start + 1, end) else trimmed
    }

    private fun cleanHtmlTags(input: String): String {
        return input.replace(Regex("<[^>]*>"), "").trim()
    }

    private fun formatTencentTime(raw: String): String {
        if (raw.length < 14) return raw.ifBlank { "实时" }
        return "${raw.substring(8, 10)}:${raw.substring(10, 12)}:${raw.substring(12, 14)}"
    }

    private fun JSONObject.optDoubleOrZero(key: String): Double {
        val raw = opt(key) ?: return 0.0
        if (raw == JSONObject.NULL) return 0.0
        return when (raw) {
            is Number -> raw.toDouble()
            is String -> raw.toDoubleOrNull() ?: 0.0
            else -> 0.0
        }
    }

    companion object {
        private val logger = Logger.getLogger(AShareMarketApi::class.java.name)
        private val shanghai = TimeZone.getTimeZone("Asia/Shanghai")
        private val quoteTimePattern = Regex("[0-9]{14}")

        internal fun parseTencentQuoteTime(raw: String): Long? {
            if (!quoteTimePattern.matches(raw)) return null
            val parser = SimpleDateFormat("yyyyMMddHHmmss", Locale.ROOT).apply {
                timeZone = shanghai
                isLenient = false
            }
            return runCatching { parser.parse(raw)?.time }.getOrNull()
        }

        private const val USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"

        val CORE_INDICES = listOf(
            "sh000001", // 上证指数
            "sz399001", // 深证成指
            "sz399006", // 创业板指
            "sh000688"  // 科创50
        )
    }
}

internal fun parseStrictEastmoneyDailyKlines(data: JSONObject, secid: String): StrictDailyKlines {
    val name = data.getString("name").trim()
    check(data.getString("code") == secid.substringAfter('.') &&
        data.getInt("market").toString() == secid.substringBefore('.') &&
        name.isNotBlank() && name.length <= 160) { "东方财富日K的证券身份无法核对 ($secid)" }
    val rows = data.getJSONArray("klines")
    check(rows.length() > 0) { "东方财富缺少日K ($secid)" }
    val bars = List(rows.length()) { i ->
        val parts = rows.getString(i).split(',')
        check(parts.size == 11) { "东方财富日K字段不完整 ($secid)" }
        KlineBar(
            date = parts[0], open = parts[1].toDouble(), close = parts[2].toDouble(),
            high = parts[3].toDouble(), low = parts[4].toDouble(), volume = parts[5].toDouble(),
            turnover = parts[6].toDouble(), changePct = parts[8].toDouble(),
        )
    }
    return StrictDailyKlines(name, bars)
}
