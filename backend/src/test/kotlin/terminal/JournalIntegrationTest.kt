package terminal

import com.example.domain.journal.JournalSnapshot
import com.example.domain.journal.TradeFeeInput
import com.example.domain.journal.TradeFillInput
import com.example.domain.journal.TradePlanInput
import com.example.domain.journal.TradeReviewInput
import com.google.gson.JsonParser
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.net.CookieManager
import java.net.URI
import java.net.URLEncoder
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse

class JournalIntegrationTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun journalGetRequiresAuthentication() = withServer { request ->
        assertEquals(401, request("GET", api, null, emptyMap()).statusCode())
    }

    @Test fun cookieWritesRequireCsrfAndShareRecordsWithBearerClients() = withServer { request ->
        val loginPage = request("GET", "/admin/login", null, emptyMap())
        val login = request(
            "POST", "/admin/login",
            "username=me&password=$password&csrf=" + URLEncoder.encode(csrfFrom(loginPage.body()), Charsets.UTF_8),
            mapOf("Content-Type" to "application/x-www-form-urlencoded"),
        )
        assertEquals(302, login.statusCode())
        assertEquals(200, request("GET", api, null, emptyMap()).statusCode())
        val plan = gson.toJson(plan())
        assertEquals(403, request("POST", "$api/plans", plan, json).statusCode())
        val dashboard = request("GET", "/admin", null, emptyMap())
        val webAuth = json + ("X-CSRF-Token" to csrfFrom(dashboard.body()))
        val created = request("POST", "$api/plans", plan, webAuth)
        assertEquals(200, created.statusCode())
        assertTrue(id(created) > 0)
        val bearer = bearer(request)
        val snapshot = snapshot(request("GET", api, null, bearer))
        assertEquals("PAPER", snapshot.mode)
        assertEquals(listOf(id(created)), snapshot.plans.map { it.id })
        assertTrue(snapshot(request("GET", "$api?mode=LIVE", null, bearer)).plans.isEmpty())
        assertEquals(400, request("GET", "$api?mode=invalid", null, bearer).statusCode())
    }

    @Test fun malformedJournalInputsReturn400WithoutChangingData() = withServer { request ->
        val bearer = bearer(request)
        val original = gson.toJsonTree(plan()).asJsonObject
        val invalidPlans = listOf(
            """{"clientId":[]}""",
            original.deepCopy().apply { addProperty("entryPrice", 10) }.toString(),
            original.deepCopy().apply { addProperty("entryPrice", "1e1") }.toString(),
            original.deepCopy().apply { addProperty("plannedShares", "100") }.toString(),
            original.deepCopy().apply { addProperty("plannedShares", 100.0) }.toString(),
            original.deepCopy().apply { addProperty("plannedShares", 2147483648L) }.toString(),
            original.deepCopy().apply { addProperty("mode", true) }.toString(),
            original.deepCopy().apply { addProperty("riskBudget", "99.99") }.toString(),
            original.deepCopy().apply { addProperty("targetPrice", "0") }.toString(),
            "[]",
            "null",
            "[",
            original.toString().replace("\"clientId\"", "clientId"),
        )
        invalidPlans.forEach { body ->
            assertEquals(body, 400, request("POST", "$api/plans", body, bearer).statusCode())
        }
        assertTrue(snapshot(request("GET", api, null, bearer)).plans.isEmpty())
    }

    @Test fun journalRoutesSupportClosureFeeCorrectionAndVersionedReview() = withServer { request ->
        val auth = bearer(request)
        fun post(path: String, body: Any? = null) =
            request("POST", "$api$path", body?.let(gson::toJson), auth)
        fun planInSnapshot() = snapshot(request("GET", api, null, auth)).plans.single()
        val created = post("/plans", plan())
        assertEquals(200, created.statusCode())
        val path = "/plans/${id(created)}"
        val cancelCandidate = post("/plans", plan().copy(clientId = "cancel-me", mode = "LIVE"))
        assertEquals(200, cancelCandidate.statusCode())
        assertEquals(200, post("/plans/${id(cancelCandidate)}/cancel").statusCode())

        val executedAt = System.currentTimeMillis() - 10_000
        val buy = post("$path/fills", TradeFillInput("buy", "BUY", 100, "10", "0", executedAt))
        val sell = post("$path/fills", TradeFillInput("sell", "SELL", 100, "11", null, executedAt))
        assertEquals(200, buy.statusCode())
        assertEquals(200, sell.statusCode())
        val closed = planInSnapshot()
        assertEquals("CLOSED", closed.status)
        assertNull(closed.netPnl)
        val review = TradeReviewInput("YES", "成交费用待核实", "下次当天核对费用", closed.ledgerVersion)
        assertEquals(200, post("$path/review", review).statusCode())
        assertEquals(200, post("$path/fills/${id(sell)}/fees", TradeFeeInput("fee", "1.25", "费用已核实")).statusCode())
        assertEquals(409, post("$path/review", review).statusCode())
        assertEquals("98.75", planInSnapshot().netPnl)
        assertNull(planInSnapshot().review)
        assertEquals(200, post("$path/exclusion", mapOf("reason" to "公司行动")).statusCode())
        assertEquals("公司行动", planInSnapshot().exclusionReason)
        assertEquals(200, post("$path/exclusion", mapOf("reason" to "")).statusCode())
        assertNull(planInSnapshot().exclusionReason)
        assertEquals(409, post("$path/fills/${id(buy)}/void", mapOf("reason" to "输错")).statusCode())
        assertEquals(200, post("$path/fills/${id(sell)}/void", mapOf("reason" to "输错")).statusCode())
        assertEquals("OPEN", planInSnapshot().status)
        assertEquals("输错", planInSnapshot().fills.last().voidReason)
        assertEquals(404, post("/plans/999/cancel").statusCode())
        assertEquals(400, post("/plans/abc/cancel").statusCode())
        assertEquals(400, post("$path/fills/abc/void", mapOf("reason" to "输错")).statusCode())
    }

    private fun withServer(test: ((String, String, String?, Map<String, String>) -> HttpResponse<String>) -> Unit) {
        Store(temporary.root.toPath().resolve("terminal.db")).use { database ->
            val account = Account(database, "me") { password }
            val server = terminalEngine("127.0.0.1", 0) {
                terminalApplication(database, account, secureCookie = false, schedule = false)
            }.start(wait = false)
            try {
                val port = runBlocking { server.engine.resolvedConnectors().single().port }
                HttpClient.newBuilder().cookieHandler(CookieManager()).build().use { client ->
                    test { method, path, body, headers ->
                        val request = HttpRequest.newBuilder(URI("http://127.0.0.1:$port$path"))
                        headers.forEach(request::header)
                        request.method(method, body?.let(HttpRequest.BodyPublishers::ofString)
                            ?: HttpRequest.BodyPublishers.noBody())
                        client.send(request.build(), HttpResponse.BodyHandlers.ofString())
                    }
                }
            } finally {
                server.stop(100, 1500)
            }
        }
    }

    private fun bearer(request: (String, String, String?, Map<String, String>) -> HttpResponse<String>): Map<String, String> {
        val response = request("POST", "/api/v1/auth/login",
            gson.toJson(mapOf("username" to "me", "password" to password)), json)
        assertEquals(200, response.statusCode())
        val token = JsonParser.parseString(response.body()).asJsonObject["token"].asString
        return json + ("Authorization" to "Bearer $token")
    }

    private fun csrfFrom(html: String) = Regex("""name="csrf-token" content="([^"]+)"""").find(html)!!.groupValues[1]

    private fun id(response: HttpResponse<String>) = JsonParser.parseString(response.body()).asJsonObject["id"].asLong

    private fun snapshot(response: HttpResponse<String>): JournalSnapshot {
        assertEquals(200, response.statusCode())
        return gson.fromJson(response.body(), JournalSnapshot::class.java)
    }

    private fun plan() = TradePlanInput("p1", "PAPER", "sh600519", "测试证券", "突破 v1", "确认突破",
        "跌破观察位", "10", "9", 100, "100")

    private companion object {
        const val api = "/api/v1/journal"
        const val password = "local-testing-password"
        val json = mapOf("Content-Type" to "application/json")
    }
}
