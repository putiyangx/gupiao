package terminal

import com.google.gson.JsonParser
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.net.CookieManager
import java.net.URI
import java.net.URLEncoder
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files

class ServerIntegrationTest {
    @Test fun adminAndPhoneShareDataAndReadStateSurvivesRestore() {
        val dir = Files.createTempDirectory("terminal-integration")
        val path = dir.resolve("terminal.db")
        val backup = dir.resolve("backup.sqlite")
        val password = "local-testing-password"
        Store(path).use { db ->
            val account = Account(db,"me") { password }
            val server = terminalEngine("127.0.0.1",0) {
                terminalApplication(db,account,false,schedule=false)
            }.start(wait=false)
            try {
                val port = runBlocking { server.engine.resolvedConnectors().single().port }
                val client = HttpClient.newBuilder().cookieHandler(CookieManager()).build()
                fun req(method:String,path:String,body:String?=null,headers:Map<String,String> = emptyMap()):HttpResponse<String> {
                    val request = HttpRequest.newBuilder(URI("http://127.0.0.1:$port$path"))
                    headers.forEach(request::header)
                    request.method(method,body?.let(HttpRequest.BodyPublishers::ofString) ?: HttpRequest.BodyPublishers.noBody())
                    return client.send(request.build(),HttpResponse.BodyHandlers.ofString())
                }
                fun csrf(html:String) = Regex("""name="csrf-token" content="([^"]+)"""").find(html)!!.groupValues[1]
                val json = mapOf("Content-Type" to "application/json")
                val api = "/api/v1"
                assertEquals(401,req("GET","$api/state").statusCode())
                val batch = (600000 until 600400).joinToString("%2C") { "sh$it" }
                assertEquals(401,req("GET","$api/market/quotes?symbols=$batch").statusCode())
                val token = csrf(req("GET","/admin/login").body())
                val login = req("POST","/admin/login","username=me&password=$password&csrf="+URLEncoder.encode(token,Charsets.UTF_8),
                    mapOf("Content-Type" to "application/x-www-form-urlencoded"))
                assertEquals(302,login.statusCode())
                val dashboard = req("GET","/admin")
                assertEquals(200,dashboard.statusCode())
                val watch = """{"symbol":"sh600519","name":"<script>商品</script>"}"""
                assertEquals(403,req("POST","$api/watchlist",watch,json).statusCode())
                assertEquals(200,req("POST","$api/watchlist",watch,json+("X-CSRF-Token" to csrf(dashboard.body()))).statusCode())
                assertTrue(req("GET","/admin?tab=watchlist").body().contains("&lt;script&gt;"))
                val device = req("POST","$api/auth/login",gson.toJson(mapOf("username" to "me","password" to password)),json)
                assertEquals(200,device.statusCode())
                val deviceToken = JsonParser.parseString(device.body()).asJsonObject["token"].asString
                val auth = json+("Authorization" to "Bearer $deviceToken")
                val state = JsonParser.parseString(req("GET","$api/state",headers=auth).body()).asJsonObject
                assertEquals("sh600519",state["watchlist"].asJsonArray.single().asJsonObject["symbol"].asString)
                val holding = """{"symbol":"sh600519","name":"贵州茅台","shares":100,"costPrice":12}"""
                assertEquals(200,req("POST","$api/holdings",holding,auth).statusCode())
                assertTrue(req("GET","/admin?tab=holdings").body().contains("贵州茅台"))
                for (tab in listOf("briefing","alerts","ops")) assertEquals(200,req("GET","/admin?tab=$tab").statusCode())
                repeat(2) { assertEquals(200,req("POST","$api/messages/test",headers=auth).statusCode()) }
                fun inbox() = JsonParser.parseString(req("GET","$api/messages",headers=auth).body()).asJsonObject
                assertEquals(2,inbox()["unreadCount"].asInt)
                val latest = inbox()["latestId"].asLong
                assertEquals(200,req("POST","$api/messages/$latest/read",headers=auth).statusCode())
                assertEquals(1,inbox()["unreadCount"].asInt)
                copyDatabase(path,backup)
                assertEquals(200,req("POST","$api/auth/logout",headers=auth).statusCode())
                assertEquals(401,req("GET","$api/state",headers=auth).statusCode())
            } finally { server.stop(100,1500) }
        }
        val restoredPath = dir.resolve("restored.db")
        copyDatabase(backup,restoredPath)
        Store(restoredPath).use { restored ->
            assertEquals(1,restored.messages(null).unreadCount)
            assertEquals(100,restored.holdings().single().shares)
            val restoredAccount = Account(restored,"unused") { error("凭据应从备份恢复") }
            assertNotNull(restoredAccount.login("me",password,false,"restored"))
        }
    }
}
