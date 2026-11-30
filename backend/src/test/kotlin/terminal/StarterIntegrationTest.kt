package terminal

import com.example.domain.starter.StarterAssessment
import com.example.domain.starter.StarterRuleDefinition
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
import java.time.Instant
import java.time.LocalDate

class StarterIntegrationTest {
    @get:Rule val temporary = TemporaryFolder()
    private val now = Instant.parse("2026-11-27T08:15:00Z").toEpochMilli()
    private val password = "local-testing-password"

    @Test fun starterRequiresAuthenticationAndBrowserPostRequiresCsrf() = withServer { request, _ ->
        assertEquals(401, request("GET", "/api/v1/starter/rules", null, emptyMap()).statusCode())
        assertEquals(401, request("POST", "/api/v1/starter/check", gson.toJson(starterInput), json).statusCode())
        val loginPage = request("GET", "/admin/login", null, emptyMap())
        val login = request("POST", "/admin/login", "username=me&password=$password&csrf=" +
            URLEncoder.encode(csrfFrom(loginPage.body()), Charsets.UTF_8),
            mapOf("Content-Type" to "application/x-www-form-urlencoded"))
        assertEquals(302, login.statusCode())
        assertEquals(200, request("GET", "/api/v1/starter/rules", null, emptyMap()).statusCode())
        val body = gson.toJson(starterInput)
        assertEquals(403, request("POST", "/api/v1/starter/check", body, json).statusCode())
        val dashboard = request("GET", "/admin", null, emptyMap())
        assertEquals(200, request("POST", "/api/v1/starter/check", body,
            json + ("X-CSRF-Token" to csrfFrom(dashboard.body()))).statusCode())
    }

    @Test fun assessmentLeavesJournalSettingsAndMarketStorageUnchanged() = withServer { request, db ->
        val login = request("POST", "/api/v1/auth/login", gson.toJson(mapOf("username" to "me", "password" to password)), json)
        val token = JsonParser.parseString(login.body()).asJsonObject["token"].asString
        val auth = json + ("Authorization" to "Bearer $token")
        val rules = request("GET", "/api/v1/starter/rules", null, auth)
        assertEquals(200, rules.statusCode())
        assertEquals("starter-trend-v0.1", gson.fromJson(rules.body(), StarterRuleDefinition::class.java).version)
        val before = db.state()
        val cacheBefore = db.read { it.query("SELECT count(*) FROM market_cache") { row -> row.getInt(1) }.single() }
        val result = request("POST", "/api/v1/starter/check", gson.toJson(starterInput), auth)
        assertEquals(200, result.statusCode())
        assertEquals("PAPER", gson.fromJson(result.body(), StarterAssessment::class.java).planDraft?.mode)
        assertEquals(400, request("POST", "/api/v1/starter/check", """{"symbol":"600519","mode":"LIVE"}""", auth).statusCode())
        assertEquals(400, request("POST", "/api/v1/starter/check", """{"symbol":"600519","fundamentalsConfirmed":"true"}""", auth).statusCode())
        assertTrue(JournalStore(db).snapshot("PAPER").plans.isEmpty())
        assertTrue(JournalStore(db).snapshot("LIVE").plans.isEmpty())
        assertEquals(before, db.state())
        assertEquals(cacheBefore, db.read { it.query("SELECT count(*) FROM market_cache") { row -> row.getInt(1) }.single() })
    }

    private fun withServer(test: ((String, String, String?, Map<String, String>) -> HttpResponse<String>, Store) -> Unit) {
        Store(temporary.root.toPath().resolve("terminal.db")).use { db ->
            val source = StarterMarketSource { symbol ->
                assertEquals("sh600519", symbol)
                starterMarket(LocalDate.parse("2026-11-27"), now)
            }
            val server = terminalEngine("127.0.0.1", 0) {
                terminalApplication(db, Account(db, "me") { password }, secureCookie = false, schedule = false,
                    starter = StarterService(JournalStore(db), source) { now })
            }.start(wait = false)
            try {
                val port = runBlocking { server.engine.resolvedConnectors().single().port }
                HttpClient.newBuilder().cookieHandler(CookieManager()).build().use { client ->
                    test({ method, path, body, headers ->
                        val request = HttpRequest.newBuilder(URI("http://127.0.0.1:$port$path"))
                        headers.forEach(request::header)
                        request.method(method, body?.let(HttpRequest.BodyPublishers::ofString)
                            ?: HttpRequest.BodyPublishers.noBody())
                        client.send(request.build(), HttpResponse.BodyHandlers.ofString())
                    }, db)
                }
            } finally {
                server.stop(100, 1500)
            }
        }
    }

    private fun csrfFrom(html: String) = Regex("""name="csrf-token" content="([^"]+)"""").find(html)!!.groupValues[1]

    private companion object {
        val json = mapOf("Content-Type" to "application/json")
    }
}
