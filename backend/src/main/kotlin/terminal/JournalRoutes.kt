package terminal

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

private val journalJson = gson.newBuilder().setStrictness(Strictness.STRICT).create()

private suspend fun ApplicationCall.journalInput(): JsonObject {
    require(request.contentType().withoutParameters() == ContentType.Application.Json) { "需要 JSON 请求" }
    return requireNotNull(journalJson.fromJson(receiveText(), JsonObject::class.java)) { "需要 JSON 对象" }
}

private fun ApplicationCall.journalId(field: String): Long {
    val id = parameters[field].orEmpty()
    return id.takeIf { it.all { digit -> digit in '0'..'9' } }?.toLongOrNull()?.takeIf { it > 0 }
        ?: throw IllegalArgumentException("无效编号")
}

fun Route.journalRoutes(journal: JournalStore) {
    route("/journal") {
        get {
            call.json(journal.snapshot(call.request.queryParameters["mode"] ?: "PAPER"))
        }
        route("/plans") {
            post {
                call.json(mapOf("id" to journal.createPlan(call.journalInput())))
            }
            route("/{id}") {
                post("/fills") {
                    call.json(mapOf("id" to journal.addFill(call.journalId("id"), call.journalInput())))
                }
                post("/fills/{fillId}/void") {
                    journal.voidFill(call.journalId("id"), call.journalId("fillId"), call.journalInput().journalReason())
                    call.json(JsonObject())
                }
                post("/fills/{fillId}/fees") {
                    journal.updateFees(call.journalId("id"), call.journalId("fillId"), call.journalInput())
                    call.json(JsonObject())
                }
                post("/review") {
                    journal.saveReview(call.journalId("id"), call.journalInput())
                    call.json(JsonObject())
                }
                post("/cancel") {
                    journal.cancelPlan(call.journalId("id"))
                    call.json(JsonObject())
                }
                post("/exclusion") {
                    journal.setExclusion(call.journalId("id"), call.journalInput().journalReason())
                    call.json(JsonObject())
                }
            }
        }
    }
}
