package terminal

import com.example.domain.model.AShareMarket
import com.example.domain.model.KlinePeriod
import com.example.domain.model.ScreenerPreset
import com.example.domain.premarket.MacroTheme
import com.google.gson.JsonObject
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.request.contentType
import io.ktor.server.response.header
import io.ktor.server.response.respondText
import io.ktor.server.routing.Route
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.put
import io.ktor.server.routing.route

private val marketSymbol = Regex("(?:sh|sz|bj)?[0-9]{6}")
private val industryCode = Regex("BK[0-9]{4,8}")

private fun symbol(raw: String?): String {
    val clean = raw.orEmpty().trim().lowercase()
    require(marketSymbol.matches(clean)) { "请输入有效的证券代码" }
    return AShareMarket.toSymbol(clean)
}

private inline fun <reified T : Enum<T>> option(raw: String?): T {
    val clean = raw.orEmpty().trim().uppercase()
    return enumValues<T>().firstOrNull { it.name == clean }
        ?: throw IllegalArgumentException("无效的数据选项")
}

private fun JsonObject.marketField(key: String, limit: Int): String {
    val value = get(key) ?: return ""
    if (value.isJsonNull) return ""
    require(value.isJsonPrimitive && value.asJsonPrimitive.isString) { "参数 $key 须为字符串" }
    return value.asString.trim().also { require(it.length <= limit) { "参数 $key 过长" } }
}

private fun JsonObject.eventThemes(): Set<MacroTheme> {
    val arr = get("themes")
    require(arr?.isJsonArray == true && arr.asJsonArray.size() <= MacroTheme.entries.size) { "请输入有效的关联主题" }
    return arr!!.asJsonArray.map {
        require(it.isJsonPrimitive && it.asJsonPrimitive.isString) { "请输入有效的关联主题" }
        option<MacroTheme>(it.asString)
    }.toSet()
}

private suspend fun ApplicationCall.marketData(load: suspend () -> MarketResponse) {
    try {
        val result = load()
        result.asOf?.let { response.header("X-Data-As-Of", it.toString()) }
        if (result.stale) response.header("X-Data-Stale", "true")
        json(result.payload)
    } catch (error: MarketUnavailable) {
        respondText(gson.toJson(mapOf("error" to error.message)), ContentType.Application.Json, HttpStatusCode.ServiceUnavailable)
    }
}

fun Route.marketRoutes(service: MarketService) {
    route("/market") {
        get("/indices") { call.marketData { service.indices() } }
        get("/quotes") {
            val raw = call.request.queryParameters["symbols"].orEmpty()
            require(raw.length <= 3599) { "最多查询 400 个证券" }
            val symbols = if (raw.isBlank()) emptyList() else raw.split(',').map(::symbol).distinct()
            require(symbols.size <= 400) { "最多查询 400 个证券" }
            call.marketData { service.quotes(symbols) }
        }
        get("/minute") {
            val sym = symbol(call.request.queryParameters["symbol"])
            call.marketData { service.minute(sym) }
        }
        get("/kline") {
            val sym = symbol(call.request.queryParameters["symbol"])
            val period = option<KlinePeriod>(call.request.queryParameters["period"] ?: "DAY")
            val count = (call.request.queryParameters["count"] ?: "90").toIntOrNull()
            require(count != null && count in 1..500) { "K 线条数应介于 1 至 500" }
            call.marketData { service.kline(sym, period, count) }
        }
        get("/replay") {
            val sym = symbol(call.request.queryParameters["symbol"])
            call.marketData { service.replay(sym) }
        }
        get("/search") {
            val query = call.request.queryParameters["q"].orEmpty().trim()
            require(query.length <= 100) { "搜索词过长" }
            call.marketData { service.search(query) }
        }
        get("/screener") {
            val preset = option<ScreenerPreset>(call.request.queryParameters["preset"] ?: "HOT_GAINERS")
            call.marketData { service.screener(preset) }
        }
        get("/news") {
            val sym = call.request.queryParameters["symbol"]?.let(::symbol)
            val name = call.request.queryParameters["name"]?.trim()
            require(name == null || name.length <= 160) { "证券名称过长" }
            call.marketData { service.news(sym, name) }
        }
    }
    route("/briefing") {
        get {
            call.marketData {
                val snapshot = service.snapshot()
                MarketResponse(gson.toJsonTree(snapshot), snapshot.lastRefreshedAtMillis, snapshot.lastRefreshedAtMillis != null)
            }
        }
        get("/industries") { call.json(service.industries()) }
        get("/events") { call.json(service.events()) }
        post("/refresh") {
            val forceCatalog = call.request.contentType().withoutParameters() == ContentType.Application.Json &&
                call.input().flag("forceCatalogRefresh", false)
            call.marketData { service.refreshBriefing(forceCatalog) }
        }
        post("/industry") {
            val input = call.input()
            val rawCode = input.marketField("bkCode", 12).uppercase()
            require(rawCode.isEmpty() || industryCode.matches(rawCode)) { "请输入有效的行业代码" }
            service.setIndustry(symbol(input.marketField("symbol", 12)), rawCode.ifEmpty { null },
                input.marketField("industryName", 160).ifEmpty { null })
            call.json(JsonObject())
        }
        post("/theme") {
            val input = call.input()
            service.toggleTheme(symbol(input.marketField("symbol", 12)), option(input.marketField("theme", 24)))
            call.json(JsonObject())
        }
        post("/event") {
            val input = call.input()
            service.manualEvent(input.marketField("title", 240), input.marketField("dateIso", 10),
                input.marketField("httpsUrl", 2048), input.eventThemes())
            call.json(JsonObject())
        }
        put("/event") {
            val input = call.input()
            val key = call.request.queryParameters["key"].orEmpty()
            require(key.isNotBlank() && key.length <= 350) { "缺少有效的事件标识" }
            service.editManualEvent(key, input.marketField("title", 240), input.marketField("dateIso", 10),
                input.marketField("httpsUrl", 2048), input.eventThemes())
            call.json(JsonObject())
        }
        delete("/event") {
            val key = call.request.queryParameters["key"].orEmpty()
            require(key.isNotBlank() && key.length <= 350) { "缺少有效的事件标识" }
            service.deleteManualEvent(key)
            call.json(JsonObject())
        }
    }
    route("/jobs") {
        get { call.json(service.status()) }
        post("/{name}/run") { call.json(service.runJob(call.parameters["name"].orEmpty())) }
    }
}
