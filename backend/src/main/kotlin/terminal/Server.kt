package terminal

import com.google.gson.JsonObject
import com.google.gson.JsonParseException
import com.google.gson.JsonParser
import io.ktor.http.*
import io.ktor.server.application.*
import io.ktor.server.engine.*
import io.ktor.server.netty.*
import io.ktor.server.plugins.statuspages.*
import io.ktor.server.request.*
import io.ktor.server.response.*
import io.ktor.server.routing.*
import kotlinx.coroutines.CancellationException
import java.nio.file.Files
import java.nio.file.Path

suspend fun ApplicationCall.json(value: Any) = respondText(gson.toJson(value), ContentType.Application.Json)
suspend fun ApplicationCall.input(): JsonObject {
    require(request.contentType().withoutParameters() == ContentType.Application.Json) { "需要 JSON 请求" }
    val json = JsonParser.parseString(receiveText())
    require(json.isJsonObject) { "需要 JSON 对象" }
    return json.asJsonObject
}

private class Denied(val status: HttpStatusCode, message: String): RuntimeException(message)
private const val sessionCookie = "terminal_session"
private fun ApplicationCall.token() = request.header(HttpHeaders.Authorization)?.takeIf { it.startsWith("Bearer ") }?.removePrefix("Bearer ")
internal fun csrf(token:String) = digest("csrf/" + token)
private fun ApplicationCall.id() = parameters["id"]?.toLongOrNull()?.takeIf { it > 0 } ?: throw IllegalArgumentException("无效编号")
private suspend fun ApplicationCall.err(status: HttpStatusCode, message: String) =
    respondText(gson.toJson(mapOf("error" to message)),ContentType.Application.Json,status)

fun main(args: Array<String>) {
    val path = Path.of(System.getenv("DB_PATH") ?: "data/terminal.db")
    if (args.isNotEmpty()) {
        require(args.size == 2 && args[0] in setOf("backup","restore")) { "用法：ashare-server backup|restore <快照路径>" }
        val snapshot = Path.of(args[1])
        if (args[0] == "backup") copyDatabase(path,snapshot) else copyDatabase(snapshot,path)
        println("数据库快照已校验并写入目标位置")
        return
    }
    val db = Store(path)
    val account = Account(db,System.getenv("ADMIN_USERNAME") ?: "admin") {
        System.getenv("ADMIN_PASSWORD_FILE")?.let { Files.readString(Path.of(it)).trimEnd('\r','\n') } ?: System.getenv("ADMIN_PASSWORD")
    }
    terminalEngine(System.getenv("BIND_HOST") ?: "0.0.0.0",(System.getenv("PORT") ?: "8080").toInt()) {
        terminalApplication(db,account,secureCookie=System.getenv("COOKIE_SECURE").toBoolean())
        monitor.subscribe(ApplicationStopped) { db.close() }
    }.start(wait=true)
}

// A 400-symbol quotes request can exceed Netty's default after URL encoding.
internal fun terminalEngine(host: String, port: Int, application: Application.() -> Unit) =
    embeddedServer(Netty,configure = {
        connector { this.host = host; this.port = port }
        maxInitialLineLength = 8192
    },module=application)

fun Application.terminalApplication(
    db: Store,
    account: Account,
    secureCookie: Boolean,
    schedule: Boolean = true,
    starter: StarterService? = null,
) {
    val market = MarketService(db)
    val journal = JournalStore(db)
    if (schedule) market.start(this)
    val logger = log
    install(StatusPages) {
        exception<Denied> { call,e -> call.err(e.status,e.message ?: "未授权") }
        exception<Missing> { call,e -> call.err(HttpStatusCode.NotFound,e.message ?: "不存在") }
        exception<Conflict> { call,e -> call.err(HttpStatusCode.Conflict,e.message ?: "数据已变更") }
        exception<IllegalArgumentException> { call,e -> call.err(HttpStatusCode.BadRequest,e.message ?: "请求参数无效") }
        exception<JsonParseException> { call,_ -> call.err(HttpStatusCode.BadRequest,"JSON 格式无效") }
        exception<Throwable> { call,e ->
            if (e is CancellationException) throw e
            logger.error("Request failed: ${call.request.path()}",e)
            call.err(HttpStatusCode.InternalServerError,"服务暂时无法完成请求")
        }
    }

    val access = createRouteScopedPlugin("TerminalAccess") {
        onCall { call ->
            call.response.header(HttpHeaders.CacheControl,"no-store")
            if (call.request.path() == "/api/v1/auth/login" && call.request.httpMethod == HttpMethod.Post) return@onCall
            val bearer = call.token()
            if (bearer != null) {
                if (!account.valid(bearer,false)) throw Denied(HttpStatusCode.Unauthorized,"请重新登录")
            } else {
                val token = call.request.cookies[sessionCookie]
                if (!account.valid(token,true)) throw Denied(HttpStatusCode.Unauthorized,"请登录")
                if (call.request.httpMethod !in listOf(HttpMethod.Get,HttpMethod.Head) &&
                    !secretsEqual(csrf(token!!),call.request.header("X-CSRF-Token").orEmpty()))
                    throw Denied(HttpStatusCode.Forbidden,"页面已过期，请刷新")
            }
        }
    }
    routing {
        get("/healthz") { db.read { it.query("SELECT 1") { row -> row.getInt(1) } }; call.json(mapOf("status" to "ok")) }
        get("/") { call.respondRedirect("/admin") }
        route("/api/v1") {
            install(access)
            post("/auth/login") {
                val input = call.input()
                val pass = input.get("password")?.asString.orEmpty()
                val token = account.login(input.str("username"),pass,false,input.str("deviceName","Android"))
                    ?: throw Denied(HttpStatusCode.Unauthorized,"账号或密码错误")
                call.json(mapOf("token" to token))
            }
            post("/auth/logout") {
                account.logout(call.token() ?: call.request.cookies[sessionCookie]!!)
                call.json(emptyMap<String,String>())
            }
            get("/state") { call.json(db.state()) }
            post("/watchlist") { db.saveWatchlist(call.input()); call.json(emptyMap<String,String>()) }
            delete("/watchlist/{symbol}") { db.removeWatchlist(call.parameters["symbol"]!!); call.json(emptyMap<String,String>()) }
            post("/holdings") { call.json(mapOf("id" to db.saveHolding(call.input()))) }
            delete("/holdings/{id}") { db.removeHolding(call.id()); call.json(emptyMap<String,String>()) }
            post("/alerts") { call.json(mapOf("id" to db.saveAlert(call.input()))) }
            patch("/alerts/{id}") {
                val input = call.input()
                require(input.has("isEnabled")) { "缺少 isEnabled" }
                db.toggleAlert(call.id(),input.flag("isEnabled",true)); call.json(emptyMap<String,String>())
            }
            delete("/alerts/{id}") { db.removeAlert(call.id()); call.json(emptyMap<String,String>()) }
            delete("/alert-logs") { db.clearLogs(); call.json(emptyMap<String,String>()) }
            patch("/settings") { db.updateSettings(call.input()); call.json(db.settings()) }
            get("/messages") {
                val raw = call.request.queryParameters["before"]
                val before = raw?.toLongOrNull()
                require(raw == null || (before != null && before > 0)) { "分页编号无效" }
                call.json(db.messages(before))
            }
            post("/messages/read-all") {
                val id = call.input().integer("throughId",-1)
                require(id >= 0) { "缺少当前消息上界" }
                db.markReadThrough(id); call.json(emptyMap<String,String>())
            }
            post("/messages/{id}/read") { db.markRead(call.id()); call.json(emptyMap<String,String>()) }
            post("/messages/test") {
                db.write { db.addMessage(it,"test:"+nonce(),"TEST","测试消息","消息中心已连接",null,System.currentTimeMillis()) }
                call.json(emptyMap<String,String>())
            }
            marketRoutes(market)
            journalRoutes(journal)
            starterRoutes(starter ?: StarterService(journal))
            tradingSystemRoutes(TradingSystemStore(db,journal))
            labRoutes(LabStore(db))
        }
        get("/admin/login") {
            val token = nonce()
            call.response.cookies.append(Cookie("terminal_login",token,path="/admin",httpOnly=true,secure=secureCookie,extensions=mapOf("SameSite" to "Strict")))
            call.adminHtml(loginPage(token))
        }
        post("/admin/login") {
            val form = call.receiveParameters()
            val token = call.request.cookies["terminal_login"]
            if (token == null || !secretsEqual(token,form["csrf"].orEmpty())) throw Denied(HttpStatusCode.Forbidden,"请刷新登录页")
            val session = account.login(form["username"].orEmpty(),form["password"].orEmpty(),true,"Web")
            if (session == null) call.adminHtml(loginPage(token,"账号或密码错误"),HttpStatusCode.Unauthorized)
            else {
                call.response.cookies.append(Cookie(sessionCookie,session,path="/",httpOnly=true,secure=secureCookie,extensions=mapOf("SameSite" to "Strict")))
                call.respondRedirect("/admin")
            }
        }
        get("/admin") {
            val session = call.request.cookies[sessionCookie]
            if (!account.valid(session,true)) return@get call.respondRedirect("/admin/login")
            call.adminHtml(adminPage(db,market,account,csrf(session!!),
                call.request.queryParameters["tab"] ?: "coach", call.request.queryParameters["mode"] ?: "PAPER",
                adminFilterDate(call.request.queryParameters["from"]),adminFilterDate(call.request.queryParameters["to"])))
        }
        get("/admin/ui.css") { call.respondText(resource("admin.css"),ContentType.Text.CSS) }
        get("/admin/ui.js") { call.respondText(resource("admin.js"),ContentType.Application.JavaScript) }
        get("/admin/starter.js") { call.respondText(resource("starter.js"),ContentType.Application.JavaScript) }
        get("/admin/system.js") { call.respondText(resource("system.js"),ContentType.Application.JavaScript) }
        post("/admin/devices/{id}/revoke") {
            val session = call.request.cookies[sessionCookie]
            if (!account.valid(session,true) || !secretsEqual(csrf(session!!), call.request.header("X-CSRF-Token").orEmpty()))
                throw Denied(HttpStatusCode.Forbidden,"请登录并刷新页面")
            account.revokeDevice(call.parameters["id"]!!); call.json(emptyMap<String,String>())
        }
    }
}

private fun resource(name: String) = Account::class.java.getResource("/" + name)!!.readText()
private fun adminFilterDate(value: String?): Long? {
    if(value.isNullOrBlank()) return null
    return try { java.time.LocalDate.parse(value).atStartOfDay(java.time.ZoneId.of("Asia/Shanghai")).toInstant().toEpochMilli() }
    catch (_: java.time.DateTimeException) { throw IllegalArgumentException("日期筛选无效") }
}
private suspend fun ApplicationCall.adminHtml(html: String, status: HttpStatusCode = HttpStatusCode.OK) {
    response.header(HttpHeaders.CacheControl,"no-store")
    response.header("Content-Security-Policy","default-src 'self'; frame-ancestors 'none'; object-src 'none'; base-uri 'none'; form-action 'self'")
    response.header("X-Content-Type-Options","nosniff")
    respondText(html,ContentType.Text.Html.withCharset(Charsets.UTF_8),status)
}
