package terminal

import com.example.domain.lab.LabBar
import com.example.domain.lab.LabInput
import com.example.domain.lab.LabRules
import com.google.gson.Strictness
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.server.request.contentType
import io.ktor.server.request.receiveChannel
import io.ktor.server.response.respondText
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.route
import io.ktor.utils.io.readRemaining
import kotlinx.io.readByteArray
import java.io.IOException
import java.io.StringReader
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException

private const val maxLabBodyBytes = 256_000
private val labFlags = setOf("rawPricesConfirmed", "sessionsConfirmed")
private val labTexts = setOf("clientId", "instrument", "source", "signalDate", "equity", "cash",
    "riskBudget", "maxPositionValue", "feePerOrder", "slippageBps")
private val barFlags = setOf("tradable", "buyAllowed", "sellAllowed")
private val barTexts = setOf("date", "open", "high", "low", "close", "volume")

fun Route.labRoutes(store: LabStore) {
    route("/lab") {
        get { call.json(store.snapshot()) }
        post("/run") {
            require(call.request.contentType().withoutParameters() == ContentType.Application.Json) { "需要 JSON 请求" }
            val bytes = call.receiveChannel().readRemaining(maxLabBodyBytes.toLong() + 1).readByteArray()
            if (bytes.size > maxLabBodyBytes) {
                call.respondText(gson.toJson(mapOf("error" to "实验请求过大")), ContentType.Application.Json,
                    HttpStatusCode.PayloadTooLarge)
                return@post
            }
            val raw = try {
                Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString()
            } catch (_: CharacterCodingException) {
                throw IllegalArgumentException("实验请求须使用 UTF-8 编码")
            }
            call.json(store.run(readLabInput(raw)))
        }
    }
}

private fun readLabInput(raw: String): LabInput = try {
    JsonReader(StringReader(raw)).use { reader ->
        reader.strictness = Strictness.STRICT
        val texts = mutableMapOf<String, String>()
        val flags = mutableMapOf<String, Boolean>()
        var bars = emptyList<LabBar>()
        reader.readFields(labTexts + labFlags + "bars") { key ->
            when (key) {
                in labTexts -> texts[key] = reader.strictText(key)
                in labFlags -> flags[key] = reader.strictBoolean(key)
                "bars" -> {
                    require(reader.peek() == JsonToken.BEGIN_ARRAY) { "bars 须为数组" }
                    reader.beginArray()
                    bars = buildList {
                        while (reader.hasNext()) {
                            require(size < LabRules.maxBars) { "日线最多允许 ${LabRules.maxBars} 行" }
                            add(reader.labBar())
                        }
                    }
                    reader.endArray()
                }
            }
        }
        require(reader.peek() == JsonToken.END_DOCUMENT) { "请求须为单个 JSON 对象" }
        LabInput(
            clientId = texts.getValue("clientId"),
            instrument = texts.getValue("instrument"),
            source = texts.getValue("source"),
            signalDate = texts.getValue("signalDate"),
            rawPricesConfirmed = flags.getValue("rawPricesConfirmed"),
            sessionsConfirmed = flags.getValue("sessionsConfirmed"),
            equity = texts.getValue("equity"),
            cash = texts.getValue("cash"),
            riskBudget = texts.getValue("riskBudget"),
            maxPositionValue = texts.getValue("maxPositionValue"),
            feePerOrder = texts.getValue("feePerOrder"),
            slippageBps = texts.getValue("slippageBps"),
            bars = bars,
        )
    }
} catch (_: IOException) {
    throw IllegalArgumentException("JSON 格式无效")
}

private fun JsonReader.labBar(): LabBar {
    val texts = mutableMapOf<String, String>()
    val flags = mutableMapOf<String, Boolean>()
    readFields(barTexts + barFlags) { key ->
        if (key in barTexts) texts[key] = strictText(key)
        else flags[key] = strictBoolean(key)
    }
    return LabBar(
        date = texts.getValue("date"),
        open = texts.getValue("open"),
        high = texts.getValue("high"),
        low = texts.getValue("low"),
        close = texts.getValue("close"),
        volume = texts.getValue("volume"),
        tradable = flags.getValue("tradable"),
        buyAllowed = flags.getValue("buyAllowed"),
        sellAllowed = flags.getValue("sellAllowed"),
    )
}

private inline fun JsonReader.readFields(expected: Set<String>, readValue: (String) -> Unit) {
    require(peek() == JsonToken.BEGIN_OBJECT) { "需要 JSON 对象" }
    beginObject()
    val seen = mutableSetOf<String>()
    while (hasNext()) {
        val key = nextName()
        require(key in expected && seen.add(key)) { "请求含有不支持或重复的字段" }
        readValue(key)
    }
    endObject()
    require(seen == expected) { "实验数据缺少必填字段" }
}

private fun JsonReader.strictText(key: String): String {
    require(peek() == JsonToken.STRING) { "字段 $key 须为字符串" }
    return nextString()
}

private fun JsonReader.strictBoolean(key: String): Boolean {
    require(peek() == JsonToken.BOOLEAN) { "字段 $key 须为布尔值" }
    return nextBoolean()
}
