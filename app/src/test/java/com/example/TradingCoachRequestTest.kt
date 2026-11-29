package com.example

import com.example.data.server.ServerApi
import com.example.data.server.serverEndpoint
import com.example.domain.journal.TradeFeeInput
import com.example.domain.journal.TradeFillInput
import com.example.domain.journal.TradeReviewInput
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.util.concurrent.ConcurrentLinkedQueue
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TradingCoachRequestTest {
    @Test
    fun journalPreservesModeTimeUnknownFeesAndReviewVersionOnWire() = runBlocking {
        data class Request(val path: String, val bearer: String?, val body: String)
        val requests = ConcurrentLinkedQueue<Request>()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/api/v1/journal") { exchange ->
            exchange.use {
                requests += Request(exchange.requestURI.toString(),
                    exchange.requestHeaders.getFirst("Authorization"),
                    exchange.requestBody.bufferedReader().readText())
                val body = (if (exchange.requestMethod == "GET") """{"mode":"LIVE"}""" else "{}").toByteArray()
                exchange.sendResponseHeaders(200, body.size.toLong())
                exchange.responseBody.write(body)
            }
        }
        server.start()
        try {
            val api = ServerApi(serverEndpoint("http://127.0.0.1:${server.address.port}", true)!!, "token")
            assertEquals("LIVE", api.getJournal("LIVE").value.mode)
            api.addJournalFill(7, TradeFillInput("fill-retry", "BUY", 100, "10.25", null, 1795915800000L))
            api.setJournalFees(7, 8, TradeFeeInput("fee-retry", "0", "对账"))
            api.saveJournalReview(7, TradeReviewInput("UNSURE", "记录", "观察", 13))
            assertEquals(listOf(
                "/api/v1/journal?mode=LIVE",
                "/api/v1/journal/plans/7/fills",
                "/api/v1/journal/plans/7/fills/8/fees",
                "/api/v1/journal/plans/7/review",
            ), requests.map { it.path })
            assertTrue(requests.all { it.bearer == "Bearer token" })
            assertTrue(requests.elementAt(1).body.contains("\"fees\":null"))
            assertTrue(requests.elementAt(1).body.contains("\"executedAt\":1795915800000"))
            assertTrue(requests.elementAt(2).body.contains("\"fees\":\"0\""))
            assertTrue(requests.elementAt(3).body.contains("\"ledgerVersion\":13"))
        } finally {
            server.stop(0)
        }
    }
}
