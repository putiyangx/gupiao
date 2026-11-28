package com.example

import com.example.data.server.InboxPage
import com.example.data.server.ServerApi
import com.example.data.server.ServerMessage
import com.example.data.server.ServerResponseException
import com.example.data.server.serverEndpoint
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import java.net.InetSocketAddress
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicBoolean

class ServerClientPolicyTest {
    @Test
    fun endpointRequiresHttpsOutsideDebugLoopback() {
        assertNull(serverEndpoint("http://10.0.2.2:8080", allowDebugHttp = false))
        assertNull(serverEndpoint("http://192.168.0.20:8080", allowDebugHttp = true))
        assertNull(serverEndpoint("http://127.0.0.1.example.com", allowDebugHttp = true))
        assertEquals("http://10.0.2.2:8080/", serverEndpoint("http://10.0.2.2:8080", true).toString())
        assertEquals("https://stocks.example.com/", serverEndpoint(" https://stocks.example.com/ ", false).toString())
        assertNull(serverEndpoint("https://user:password@stocks.example.com/", false))
        assertNull(serverEndpoint("https://stocks.example.com/?target=other", false))
    }

    @Test
    fun olderInboxPageKeepsNewestReadBoundaryAndDeduplicatesItems() {
        fun item(id: Long) = ServerMessage(id, "TEST", "Title", "Body", createdAt = 42L)
        val newest = InboxPage(listOf(item(12), item(11)), unreadCount = 3, latestId = 12L)
        val older = InboxPage(listOf(item(11), item(10)), unreadCount = 4, latestId = 13L)
        val combined = newest.appendOlder(older)
        assertEquals(listOf(12L, 11L, 10L), combined.items.map { it.id })
        assertEquals(12L, combined.latestId)
        assertEquals(3, combined.unreadCount)
    }

    @Test
    fun refreshedInboxReconcilesReadStateAcrossLoadedPagesAndKeepsTheLoadedRange() = runBlocking {
        fun item(id: Long, readAt: Long? = null) =
            ServerMessage(id, "TEST", "Title", "Body", createdAt = 42L, readAt = readAt)
        val previous = InboxPage((150L downTo 51L).map { item(it) }, unreadCount = 3, latestId = 150L)
        val newest = InboxPage((151L downTo 102L).map { item(it) }, unreadCount = 3, latestId = 151L)
        val requested = mutableListOf<Long>()
        val refreshed = newest.refreshExpandedRange(previous, previouslyHadMore = true) { before ->
            requested += before
            InboxPage(((before - 1) downTo (before - 50).coerceAtLeast(1)).map {
                item(it, if (it == 65L) 100L else null)
            }, unreadCount = 2, latestId = 151L)
        }
        assertEquals(listOf(102L, 52L), requested)
        assertEquals((151L downTo 51L).toList(), refreshed.page.items.map { it.id })
        assertEquals(100L, refreshed.page.items.single { it.id == 65L }.readAt)
        assertEquals(151L, refreshed.page.latestId)
        assertEquals(3, refreshed.page.unreadCount)

        val unchanged = newest.refreshExpandedRange(refreshed.page, previouslyHadMore = true) {
            error("An unchanged first page must reuse the loaded older range")
        }
        assertEquals(refreshed, unchanged)
    }

    @Test
    fun accountAndInboxUseBearerAuthAndExplicitReadEndpoints() = runBlocking {
        data class Observed(val method: String, val path: String, val authorization: String?, val body: String)
        val requests = ConcurrentLinkedQueue<Observed>()
        val expired = AtomicBoolean(false)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/api/v1/") { exchange ->
            exchange.use {
                val route = exchange.requestURI.path
                requests += Observed(exchange.requestMethod, route, exchange.requestHeaders.getFirst("Authorization"),
                    exchange.requestBody.bufferedReader().use { it.readText() })
                val (status, body) = when (route) {
                    "/api/v1/auth/login" -> 200 to """{"token":"issued-token"}"""
                    "/api/v1/state" -> if (expired.get()) 401 to """{"error":"expired"}""" else 200 to
                        """{"watchlist":[],"holdings":[],"alerts":[],"alertLogs":[],"settings":{"backgroundPushEnabled":false}}"""
                    "/api/v1/messages" -> 200 to """{"items":[{"id":7,"kind":"TEST","title":"Title","body":"Body","createdAt":42}],"unreadCount":1,"latestId":7}"""
                    else -> 200 to "{}"
                }
                val bytes = body.toByteArray()
                exchange.sendResponseHeaders(status, bytes.size.toLong())
                exchange.responseBody.write(bytes)
            }
        }
        server.start()
        try {
            val target = serverEndpoint("http://127.0.0.1:${server.address.port}", true)!!
            val session = ServerApi.login(target, "tester", "secret")
            var invalidations = 0
            val api = ServerApi(target, session.token, onSessionExpired = { invalidations++ })
            assertFalse(api.getState().value.settings.backgroundPushEnabled)
            val page = api.getInbox().value
            assertEquals(1, page.unreadCount)
            assertEquals(2, requests.count { it.method == "GET" })
            assertEquals(3, requests.size)
            api.readMessage(page.items.single().id)
            api.readAllMessages(page.latestId!!)
            assertNull(requests.first().authorization)
            assertEquals("Bearer issued-token", requests.last().authorization)
            assertEquals("/api/v1/messages/7/read", requests.elementAt(3).path)
            assertEquals("/api/v1/messages/read-all", requests.last().path)
            assertEquals("""{"throughId":7}""", requests.last().body)

            expired.set(true)
            val error = runCatching { api.getState() }.exceptionOrNull() as ServerResponseException
            assertEquals(401, error.status)
            assertEquals(1, invalidations)
        } finally {
            server.stop(0)
        }
    }
}
