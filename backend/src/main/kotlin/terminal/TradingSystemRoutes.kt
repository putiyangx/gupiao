package terminal

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonNull
import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive
import com.google.gson.Strictness
import com.google.gson.ToNumberPolicy
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import io.ktor.http.ContentType
import io.ktor.server.application.ApplicationCall
import io.ktor.server.request.contentType
import io.ktor.server.request.receiveChannel
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.route
import io.ktor.utils.io.readRemaining
import kotlinx.io.readByteArray
import java.io.IOException
import java.io.StringReader
import java.nio.charset.CharacterCodingException

private const val maxSystemRequestBytes = 128 * 1024

fun Route.tradingSystemRoutes(system: TradingSystemStore) {
    route("/system") {
        get {
            val query = call.request.queryParameters
            require(query.names().all { it in setOf("mode", "from", "to") && query.getAll(it)?.size == 1 }) {
                "请求含有不支持或重复的查询参数"
            }
            call.json(system.snapshot(query["mode"] ?: "PAPER", rangeBound(query["from"]), rangeBound(query["to"])))
        }
        val mutations = mapOf(
            "/research" to system::createResearch,
            "/decisions" to system::addDecision,
            "/orders" to system::annotateOrder,
            "/portfolios" to system::savePortfolio,
            "/rules" to system::createRule,
            "/signals" to system::recordSignal,
            "/signal-updates" to system::updateSignal,
            "/followups" to system::saveFollowup,
        )
        for ((path, mutate) in mutations) {
            post(path) {
                call.json(mapOf("id" to mutate(call.systemInput())))
            }
        }
    }
}

private fun rangeBound(raw: String?): Long? {
    if (raw == null) return null
    return raw.takeIf { it.isNotEmpty() && it.all { digit -> digit in '0'..'9' } }?.toLongOrNull()
        ?: throw IllegalArgumentException("频率统计应使用毫秒时间戳")
}

private suspend fun ApplicationCall.systemInput(): JsonObject {
    require(request.contentType().withoutParameters() == ContentType.Application.Json) { "需要 JSON 请求" }
    val bytes = receiveChannel().readRemaining(maxSystemRequestBytes.toLong() + 1).readByteArray()
    require(bytes.size <= maxSystemRequestBytes) { "JSON 请求过大" }
    val text = try {
        bytes.decodeToString(throwOnInvalidSequence = true)
    } catch (e: CharacterCodingException) {
        throw IllegalArgumentException("请求须使用有效的 UTF-8 编码", e)
    }
    return try {
        JsonReader(StringReader(text)).use { reader ->
            reader.strictness = Strictness.STRICT
            val input = reader.readSystemValue(0)
            require(input.isJsonObject && reader.peek() == JsonToken.END_DOCUMENT) { "需要单个 JSON 对象" }
            input.asJsonObject
        }
    } catch (e: IOException) {
        throw IllegalArgumentException("JSON 格式无效", e)
    }
}

private fun JsonReader.readSystemValue(depth: Int): JsonElement {
    require(depth <= 10) { "JSON 层级过深" }
    return when (peek()) {
        JsonToken.BEGIN_OBJECT -> JsonObject().also { result ->
            beginObject()
            while (hasNext()) {
                val key = nextName()
                require(!result.has(key)) { "JSON 包含重复字段" }
                result.add(key, readSystemValue(depth + 1))
            }
            endObject()
        }
        JsonToken.BEGIN_ARRAY -> JsonArray().also { result ->
            beginArray()
            while (hasNext()) result.add(readSystemValue(depth + 1))
            endArray()
        }
        JsonToken.STRING -> JsonPrimitive(nextString())
        JsonToken.NUMBER -> JsonPrimitive(ToNumberPolicy.LAZILY_PARSED_NUMBER.readNumber(this))
        JsonToken.BOOLEAN -> JsonPrimitive(nextBoolean())
        JsonToken.NULL -> JsonNull.INSTANCE.also { nextNull() }
        else -> throw IllegalArgumentException("JSON 格式无效")
    }
}
