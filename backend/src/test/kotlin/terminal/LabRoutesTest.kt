package terminal

import com.example.domain.lab.LabRun
import com.example.domain.lab.LabSnapshot
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.net.CookieManager
import java.net.URI
import java.net.URLEncoder
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse

class LabRoutesTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun rejectsUnprotectedAndInvalidRunsAndPersistsAnAuthorizedRetryOnce() {
        Store(temporary.root.toPath().resolve("lab.db")).use { db ->
            val server = terminalEngine("127.0.0.1", 0) {
                terminalApplication(db, Account(db, "me") { "local-testing-password" }, secureCookie = false, schedule = false)
            }.start(wait = false)
            try {
                val port = runBlocking { server.engine.resolvedConnectors().single().port }
                HttpClient.newBuilder().cookieHandler(CookieManager()).build().use { client ->
                    fun request(
                        path: String,
                        body: String? = null,
                        csrf: String? = null,
                        contentType: String = "application/json",
                    ): HttpResponse<String> {
                        val request = HttpRequest.newBuilder(URI("http://127.0.0.1:$port$path"))
                        if (body != null) request.header("Content-Type", contentType).POST(HttpRequest.BodyPublishers.ofString(body))
                        if (csrf != null) request.header("X-CSRF-Token", csrf)
                        return client.send(request.build(), HttpResponse.BodyHandlers.ofString())
                    }
                    val body = gson.toJson(labInput(labBar(21)))
                    assertEquals(401, request("/api/v1/lab").statusCode())
                    assertEquals(401, request("/api/v1/lab/run", body).statusCode())
                    val page = request("/admin/login")
                    val login = "username=me&password=local-testing-password&csrf=" +
                        URLEncoder.encode(csrfFrom(page.body()), Charsets.UTF_8)
                    assertEquals(302, request("/admin/login", login, contentType = "application/x-www-form-urlencoded").statusCode())
                    assertEquals(403, request("/api/v1/lab/run", body).statusCode())
                    assertTrue(gson.fromJson(request("/api/v1/lab").body(), LabSnapshot::class.java).recentRuns.isEmpty())
                    val csrf = csrfFrom(request("/admin").body())
                    for (invalid in listOf(
                        body.replaceFirst("{", """{"mode":"LIVE","""),
                        body.replace("\"rawPricesConfirmed\":true", "\"rawPricesConfirmed\":\"true\""),
                        body.replace("\"volume\":\"100000\"", "\"volume\":100000"),
                        body.replaceFirst("{", """{"signalDate":"2024-01-22","""),
                    )) {
                        assertEquals(400, request("/api/v1/lab/run", invalid, csrf).statusCode())
                    }
                    assertEquals(413, request("/api/v1/lab/run", body + " ".repeat(300_000), csrf).statusCode())
                    val first = request("/api/v1/lab/run", body, csrf)
                    assertEquals(200, first.statusCode())
                    assertEquals(first.body(), request("/api/v1/lab/run", body, csrf).body())
                    val snapshot = gson.fromJson(request("/api/v1/lab").body(), LabSnapshot::class.java)
                    assertEquals(listOf(gson.fromJson(first.body(), LabRun::class.java)), snapshot.recentRuns)
                }
            } finally {
                server.stop(100, 1500)
            }
        }
    }

    private fun csrfFrom(html: String) = Regex("""name="csrf-token" content="([^"]+)"""").find(html)!!.groupValues[1]
}
