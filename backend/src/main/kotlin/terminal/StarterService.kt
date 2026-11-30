package terminal

import com.example.data.remote.AShareMarketApi
import com.example.domain.starter.StarterAssessment
import com.example.domain.starter.StarterCheckInput
import com.example.domain.starter.StarterMarketData
import com.example.domain.starter.StarterRules
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull

fun interface StarterMarketSource {
    suspend fun fetch(symbol: String): StarterMarketData
}

private const val sourceLabel = "东方财富（个股前复权和未复权日线、沪深 300 指数日线）"

class StarterService(
    private val journal: JournalStore,
    private val source: StarterMarketSource = EastmoneyStarterMarketSource(),
    private val timeoutMillis: Long = 6_500L,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    suspend fun check(input: StarterCheckInput): StarterAssessment {
        val symbol = StarterRules.eligibleSymbol(input.symbol)
        if (symbol == null) {
            val now = clock()
            return StarterRules.assess(input, absentMarket("", now, ""), now, emptyList())
        }
        val market = try {
            withTimeoutOrNull(timeoutMillis) { source.fetch(symbol) }
                ?: absentMarket(symbol, clock(), "行情请求超时，请重新检查。")
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            absentMarket(symbol, clock(), "行情来源不可用，请重新检查。")
        }
        val positions = journal.snapshot("PAPER").plans
        return StarterRules.assess(input, market, clock(), positions)
    }
}

private class EastmoneyStarterMarketSource(
    private val api: AShareMarketApi = AShareMarketApi(),
) : StarterMarketSource {
    override suspend fun fetch(symbol: String): StarterMarketData = coroutineScope {
        suspend fun daily(code: String, adjusted: Boolean) = try {
            api.fetchStrictDailyKline(code, adjusted)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }

        val adjustedFetch = async { daily(symbol, adjusted = true) }
        val rawFetch = async { daily(symbol, adjusted = false) }
        val benchmarkFetch = async { daily("sh000300", adjusted = false) }
        val adjusted = adjustedFetch.await()
        val raw = rawFetch.await()
        val benchmark = benchmarkFetch.await()?.takeIf { it.name.filterNot(Char::isWhitespace) == "沪深300" }
        val now = System.currentTimeMillis()
        when {
            adjusted == null || raw == null -> absentMarket(symbol, now, "个股前复权或未复权日线获取失败，价格口径待核实。")
            adjusted.name != raw.name -> absentMarket(symbol, now, "个股前复权与未复权行情的证券名称不一致。")
            else -> StarterMarketData(symbol, raw.name, adjusted.bars, raw.bars, benchmark?.bars.orEmpty(), sourceLabel, now)
        }
    }
}

private fun absentMarket(symbol: String, now: Long, reason: String) =
    StarterMarketData(symbol, "", emptyList(), emptyList(), emptyList(), sourceLabel, now, reason)
