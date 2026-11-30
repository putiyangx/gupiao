package terminal

import com.example.domain.system.ResearchInput
import com.example.domain.system.TradingSystemSnapshot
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

class SystemRoutesTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun systemMutationsShareAuthenticatedModeRecordsAndRejectUnboundedOrMalformedInput() {
        val api = "/api/v1/system"
        val password = "system-system-password"
        val jsonHeader = mapOf("Content-Type" to "application/json")
        Store(temporary.root.toPath().resolve("terminal.db")).use { store ->
            val account = Account(store, "me") { password }
            val engine = terminalEngine("127.0.0.1", 0) {
                terminalApplication(store, account, secureCookie = false, schedule = false)
            }.start(wait = false)
            try {
                val port = runBlocking { engine.engine.resolvedConnectors().single().port }
                HttpClient.newBuilder().cookieHandler(CookieManager()).build().use { client ->
                    fun request(method: String, path: String, body: String? = null,
                        headers: Map<String, String> = emptyMap()): HttpResponse<String> {
                        val request = HttpRequest.newBuilder(URI("http://127.0.0.1:$port$path"))
                        headers.forEach(request::header)
                        request.method(method, body?.let(HttpRequest.BodyPublishers::ofString)
                            ?: HttpRequest.BodyPublishers.noBody())
                        return client.send(request.build(), HttpResponse.BodyHandlers.ofString())
                    }
                    val research = ResearchInput("new", "PAPER", "600519", "公司", "业务", "观察理由",
                        "反证", "失效条件", "https://example.com/disclosure", System.currentTimeMillis(),
                        "PUBLISHED", "ANNOUNCEMENT", "进场条件", "YES", "OBSERVE")
                    val body = gson.toJson(research)
                    assertEquals(401, request("GET", api).statusCode())
                    assertEquals(401, request("POST", "$api/research", body, jsonHeader).statusCode())

                    val login = request("GET", "/admin/login")
                    assertEquals(302, request("POST", "/admin/login",
                        "username=me&password=$password&csrf=" + URLEncoder.encode(csrf(login.body()), Charsets.UTF_8),
                        mapOf("Content-Type" to "application/x-www-form-urlencoded")).statusCode())
                    assertEquals(403, request("POST", "$api/research", body, jsonHeader).statusCode())
                    val home = request("GET", "/admin")
                    val webHeaders = jsonHeader + ("X-CSRF-Token" to csrf(home.body()))
                    val created = request("POST", "$api/research", body, webHeaders)
                    assertEquals(200, created.statusCode())
                    assertEquals(created.body(), request("POST", "$api/research", body, webHeaders).body())
                    assertEquals(409, request("POST", "$api/research", gson.toJson(research.copy(whyNow = "新理由")),
                        webHeaders).statusCode())

                    val auth = request("POST", "/api/v1/auth/login",
                        gson.toJson(mapOf("username" to "me", "password" to password)), jsonHeader)
                    assertEquals(200, auth.statusCode())
                    val token = JsonParser.parseString(auth.body()).asJsonObject["token"].asString
                    val bearer = jsonHeader + ("Authorization" to "Bearer $token")
                    val invalidBodies = listOf(
                        body.replace("\"mode\":\"PAPER\"", "\"mode\":false,\"mode\":\"PAPER\""),
                        body + " true",
                        " ".repeat(128 * 1024) + body,
                        body.replace("\"sourceAt\":${research.sourceAt}", "\"sourceAt\":${research.sourceAt}.0"),
                    )
                    invalidBodies.forEachIndexed { index, invalid ->
                        assertEquals("invalid request $index", 400,
                            request("POST", "$api/research", invalid, bearer).statusCode())
                    }
                    assertEquals(400, request("GET", "$api?from=100&to=100", headers = bearer).statusCode())
                    val snapshot = request("GET", "$api?mode=PAPER&from=0&to=100", headers = bearer)
                    assertEquals(200, snapshot.statusCode())
                    assertEquals("no-store", snapshot.headers().firstValue("Cache-Control").orElse(null))
                    assertEquals("sh600519", gson.fromJson(snapshot.body(), TradingSystemSnapshot::class.java)
                        .research.single().input.symbol)
                    val live = request("GET", "$api?mode=LIVE", headers = bearer)
                    assertTrue(gson.fromJson(live.body(), TradingSystemSnapshot::class.java).research.isEmpty())
                }
            } finally {
                engine.stop(100, 1500)
            }
        }
    }

    private fun csrf(html: String) = Regex("""name="csrf-token" content="([^"]+)"""").find(html)!!.groupValues[1]
}
