package terminal

import com.example.domain.starter.StarterCheckInput
import com.example.domain.starter.StarterRules
import com.google.gson.JsonObject
import com.google.gson.Strictness
import io.ktor.http.ContentType
import io.ktor.server.application.ApplicationCall
import io.ktor.server.request.contentType
import io.ktor.server.request.receiveText
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.route

private val strictStarterJson = gson.newBuilder().setStrictness(Strictness.STRICT).create()

fun Route.starterRoutes(service: StarterService) {
    route("/starter") {
        get("/rules") { call.json(StarterRules.definition()) }
        post("/check") { call.json(service.check(call.starterInput())) }
    }
}

private suspend fun ApplicationCall.starterInput(): StarterCheckInput {
    require(request.contentType().withoutParameters() == ContentType.Application.Json) { "需要 JSON 请求" }
    val body = requireNotNull(strictStarterJson.fromJson(receiveText(), JsonObject::class.java)) { "需要 JSON 对象" }
    require(body.keySet().all { it in starterFields }) { "请求含有不支持的字段" }
    fun text(key: String, max: Int): String {
        val value = body[key] ?: return ""
        require(value.isJsonPrimitive && value.asJsonPrimitive.isString) { "参数 $key 须为字符串" }
        return value.asString.trim().also { require(it.length <= max) { "参数 $key 过长" } }
    }
    fun confirmed(key: String): Boolean {
        val value = body[key] ?: return false
        require(value.isJsonPrimitive && value.asJsonPrimitive.isBoolean) { "参数 $key 须为布尔值" }
        return value.asBoolean
    }
    val symbol = text("symbol", 8)
    require(symbol.isNotEmpty()) { "请填写证券代码" }
    return StarterCheckInput(
        symbol = symbol, equity = text("equity", 60), cash = text("cash", 60),
        investedValue = text("investedValue", 60), sameStockValue = text("sameStockValue", 60),
        costBuffer = text("costBuffer", 60), fundamentalsConfirmed = confirmed("fundamentalsConfirmed"),
        tradabilityConfirmed = confirmed("tradabilityConfirmed"),
    )
}

private val starterFields = setOf(
    "symbol", "equity", "cash", "investedValue", "sameStockValue", "costBuffer",
    "fundamentalsConfirmed", "tradabilityConfirmed",
)
