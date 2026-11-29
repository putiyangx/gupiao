package terminal

import com.example.data.remote.parseStrictEastmoneyDailyKlines
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException
import java.time.Instant

class StarterMarketTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun strictDailyParserChecksSecurityIdentityAndNeverDropsMalformedRows() {
        val validRow = "2026-11-27,25.00,25.00,26.00,24.00,10000,100000000,8.00,2.00,0.49,0.40"
        fun payload(code: String = "600519", market: Int = 1, name: String = "测试证券", vararg rows: String) =
            JSONObject().put("code", code).put("market", market).put("name", name).put("klines", JSONArray(rows.toList()))
        val parsed = parseStrictEastmoneyDailyKlines(payload(rows = arrayOf(validRow)), "1.600519")
        assertEquals("测试证券", parsed.name)
        assertEquals(100_000_000.0, parsed.bars.single().turnover, 0.0)
        assertThrows(IllegalStateException::class.java) {
            parseStrictEastmoneyDailyKlines(payload(code = "600000", rows = arrayOf(validRow)), "1.600519")
        }
        assertThrows(IllegalStateException::class.java) {
            parseStrictEastmoneyDailyKlines(payload(market = 0, rows = arrayOf(validRow)), "1.600519")
        }
        assertThrows(IllegalStateException::class.java) {
            parseStrictEastmoneyDailyKlines(payload(name = " ", rows = arrayOf(validRow)), "1.600519")
        }
        assertThrows(IllegalStateException::class.java) {
            parseStrictEastmoneyDailyKlines(payload(rows = arrayOf(validRow, "2026-11-26,,25.00")), "1.600519")
        }
    }

    @Test fun failedOrTimedOutMarketRequestYieldsUnknownWithoutDraft() {
        val clock = Instant.parse("2026-11-27T08:15:00Z").toEpochMilli()
        Store(folder.root.toPath().resolve("starter.db")).use { db ->
            val sources = listOf(
                StarterMarketSource { throw IOException("unavailable") },
                StarterMarketSource { delay(1_000); error("request outlasted timeout") },
            )
            for (source in sources) {
                val service = StarterService(JournalStore(db), source, timeoutMillis = 20) { clock }
                val result = runBlocking { service.check(starterInput) }
                assertEquals("UNKNOWN", result.status)
                assertNull(result.planDraft)
                assertTrue(result.checks.any { it.key == "data" && it.state == "UNKNOWN" })
            }
        }
    }
}
